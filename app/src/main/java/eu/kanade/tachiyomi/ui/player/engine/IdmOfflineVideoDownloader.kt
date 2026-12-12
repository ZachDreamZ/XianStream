package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.SubtitleTrack
import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import logcat.LogPriority
import okhttp3.Headers
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min

enum class OfflineDownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED,
}

data class OfflineDownloadTask(
    val episodeId: Long,
    val donghuaTitle: String,
    val episodeName: String,
    val status: OfflineDownloadStatus = OfflineDownloadStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val peakSpeedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val activeConnections: Int = 0,
    val localFilePath: String? = null,
    val errorMessage: String? = null,
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val progressPercent: Int
        get() = (progressFraction * 100f).toInt().coerceIn(0, 100)

    companion object {
        fun computeEtaSeconds(downloadedBytes: Long, totalBytes: Long, speedBytesPerSec: Long): Long {
            if (totalBytes <= 0L || speedBytesPerSec <= 0L) return -1L
            val remaining = (totalBytes - downloadedBytes).coerceAtLeast(0L)
            return remaining / speedBytesPerSec
        }
    }
}

private data class StreamProbeResult(
    val isHls: Boolean,
    val supportsRanges: Boolean,
    val totalSize: Long?,
    val contentType: String?,
    val rejectionReason: String?,
)

/**
 * IDM-Style Multi-Connection Offline Video Downloader for XianStream.
 *
 * Features:
 * - Splits direct MP4/MKV/WebM episodes into N parallel HTTP byte-range parts (default 8x)
 *   written directly into a pre-allocated RandomAccessFile with strict byte-length verification.
 * - Probes stream headers & magic bytes so opaque HLS proxy URLs (without `.m3u8` in the path)
 *   are routed to the HLS engine and HTML/JSON error pages are rejected instead of saved as corrupt MP4s.
 * - Supports full Lossless HLS offline saving: highest-BANDWIDTH variant lock, AES-128-CBC segment
 *   decryption (`#EXT-X-KEY`), fMP4 init segments (`#EXT-X-MAP`), and atomic `.part` -> final rename.
 * - Automatically falls back across available mirror [Video] sources when a primary mirror fails.
 * - Automatically downloads sidecar subtitle tracks (`.srt`, `.vtt`, `.ass`) alongside the video.
 */
@Inject
@SingleIn(AppScope::class)
class IdmOfflineVideoDownloader(
    private val context: Context,
    private val cacheManager: VideoCacheManager,
    private val preferences: VideoOptimizationPreferences,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val episodeQueueSemaphore = Semaphore(MAX_CONCURRENT_EPISODES)

    private val _tasks = MutableStateFlow<Map<Long, OfflineDownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<Long, OfflineDownloadTask>> = _tasks.asStateFlow()

    private val _completedVersion = MutableStateFlow(0L)
    val completedVersion: StateFlow<Long> = _completedVersion.asStateFlow()

    private val offlineRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, OFFLINE_DIR_NAME).apply { mkdirs() }

    /**
     * Checks if an episode has already been downloaded offline and returns a ready-to-play [Video]
     * pointing to the local file (with any downloaded sidecar subtitles).
     */
    fun getDownloadedVideo(episodeId: Long): Video? {
        val epDir = File(offlineRootDir, "ep_$episodeId")
        if (!epDir.exists()) return null
        val videoFile = epDir.listFiles()
            ?.firstOrNull { OfflineDownloadHelpers.isValidDownloadedVideoFile(it) }
            ?: return null

        val subtitles = epDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in OfflineDownloadHelpers.SUBTITLE_EXTENSIONS }
            ?.map { sub ->
                SubtitleTrack(
                    url = sub.toURI().toString(),
                    lang = sub.nameWithoutExtension.substringAfterLast('.', "Sub"),
                )
            }
            .orEmpty()

        return Video(
            url = videoFile.toURI().toString(),
            quality = "Offline (${videoFile.extension.uppercase()})",
            videoUrl = videoFile.toURI().toString(),
            subtitleTracks = subtitles,
        )
    }

    fun getDownloadedFile(episodeId: Long): File? {
        val dir = File(offlineRootDir, "ep_$episodeId")
        val mp4 = File(dir, "episode.mp4")
        val ts = File(dir, "episode.ts")
        return when {
            OfflineDownloadHelpers.isValidDownloadedVideoFile(mp4) -> mp4
            OfflineDownloadHelpers.isValidDownloadedVideoFile(ts) -> ts
            else -> null
        }
    }

    fun isDownloaded(episodeId: Long): Boolean = getDownloadedVideo(episodeId) != null

    fun startDownload(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        video: Video,
        fallbackVideos: List<Video> = emptyList(),
    ) {
        if (activeJobs[episodeId]?.isActive == true) return
        if (isDownloaded(episodeId)) {
            val existing = getDownloadedVideo(episodeId)
            updateTask(
                OfflineDownloadTask(
                    episodeId = episodeId,
                    donghuaTitle = donghuaTitle,
                    episodeName = episodeName,
                    status = OfflineDownloadStatus.COMPLETED,
                    localFilePath = existing?.videoUrl,
                ),
            )
            return
        }

        val candidates = buildList {
            add(video)
            fallbackVideos.forEach { v ->
                if ((v.videoUrl ?: v.url) != (video.videoUrl ?: video.url)) add(v)
            }
        }

        val initialTask = OfflineDownloadTask(
            episodeId = episodeId,
            donghuaTitle = donghuaTitle,
            episodeName = episodeName,
            status = OfflineDownloadStatus.QUEUED,
        )
        updateTask(initialTask)
        OfflineDownloadService.start(context)

        val job = scope.launch {
            episodeQueueSemaphore.withPermit {
                try {
                    downloadEpisodeBlocking(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        videos = candidates,
                    )
                } catch (_: CancellationException) {
                    // Status already updated to PAUSED inside downloadEpisodeBlocking
                } catch (_: Throwable) {
                    // Status already updated to FAILED inside downloadEpisodeBlocking
                } finally {
                    activeJobs.remove(episodeId)
                }
            }
        }
        activeJobs[episodeId] = job
    }

    /**
     * Suspends until the episode is downloaded offline (trying fallback mirrors on failure),
     * updating [tasks] live and forwarding 0..100 progress ticks to [onProgress].
     * Used by both [startDownload] (player) and Mihon's [Downloader] (detail/updates screen).
     */
    suspend fun downloadEpisodeBlocking(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        videos: List<Video>,
        onProgress: (Int) -> Unit = {},
    ): File {
        if (videos.isEmpty()) {
            throw IOException("No playable video stream available for $episodeName")
        }
        val existing = getDownloadedVideo(episodeId)
        if (existing != null) {
            val existingFile = File(offlineRootDir, "ep_$episodeId").listFiles()
                ?.firstOrNull { OfflineDownloadHelpers.isValidDownloadedVideoFile(it) }
            if (existingFile != null) {
                updateTask(
                    OfflineDownloadTask(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        status = OfflineDownloadStatus.COMPLETED,
                        downloadedBytes = existingFile.length(),
                        totalBytes = existingFile.length(),
                        localFilePath = existingFile.toURI().toString(),
                    ),
                )
                onProgress(100)
                return existingFile
            }
        }

        val initialTask = OfflineDownloadTask(
            episodeId = episodeId,
            donghuaTitle = donghuaTitle,
            episodeName = episodeName,
            status = OfflineDownloadStatus.DOWNLOADING,
        )
        updateTask(initialTask)

        try {
            val epDir = File(offlineRootDir, "ep_$episodeId").apply { mkdirs() }
            // Clean any invalid/corrupt leftover video files from earlier failed attempts
            epDir.listFiles()?.forEach { file ->
                if (file.isFile &&
                    file.extension.lowercase() in OfflineDownloadHelpers.VIDEO_EXTENSIONS &&
                    !OfflineDownloadHelpers.isValidDownloadedVideoFile(file)
                ) {
                    file.delete()
                }
            }

            var lastError: Throwable? = null
            var outputFile: File? = null
            for (candidate in videos) {
                currentCoroutineContext().ensureActive()
                val rawUrl = (candidate.videoUrl ?: candidate.url).trim()
                if (rawUrl.isBlank()) continue
                try {
                    var resolvedUrl = rawUrl
                    var resolvedHeaders = candidate.headers
                    if (WebViewStreamSniffer.isLikelyEmbedOrPageUrl(candidate)) {
                        val sniffed = WebViewStreamSniffer.sniffStream(context, rawUrl, candidate.headers)
                        if (sniffed != null) {
                            resolvedUrl = sniffed.streamUrl
                            resolvedHeaders = sniffed.headers ?: candidate.headers
                        }
                    }
                    // Download sidecar subtitles in parallel first (best-effort)
                    downloadSubtitles(epDir, candidate.subtitleTracks, resolvedHeaders)
                    outputFile = downloadSingleCandidate(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        url = resolvedUrl,
                        headers = resolvedHeaders,
                        epDir = epDir,
                        onProgress = onProgress,
                    )
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    logcat(LogPriority.WARN, e) {
                        "Offline download mirror failed for episode $episodeId (${candidate.quality}): ${e.message}"
                    }
                    lastError = e
                }
            }

            val finalFile = outputFile ?: throw (lastError ?: IOException("All mirrors failed for $episodeName"))
            if (!OfflineDownloadHelpers.isValidDownloadedVideoFile(finalFile)) {
                finalFile.delete()
                throw IOException("Downloaded file failed integrity verification")
            }

            updateTask(
                OfflineDownloadTask(
                    episodeId = episodeId,
                    donghuaTitle = donghuaTitle,
                    episodeName = episodeName,
                    status = OfflineDownloadStatus.COMPLETED,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length(),
                    localFilePath = finalFile.toURI().toString(),
                ),
            )
            _completedVersion.update { it + 1L }
            onProgress(100)
            return finalFile
        } catch (e: CancellationException) {
            _tasks.update { map ->
                val current = map[episodeId] ?: return@update map
                map + (
                    episodeId to current.copy(
                        status = OfflineDownloadStatus.PAUSED,
                        speedBytesPerSec = 0L,
                        activeConnections = 0,
                    )
                    )
            }
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.ERROR, e) { "IDM offline download failed for episode $episodeId" }
            _tasks.update { map ->
                val current = map[episodeId] ?: initialTask
                map + (
                    episodeId to current.copy(
                        status = OfflineDownloadStatus.FAILED,
                        speedBytesPerSec = 0L,
                        activeConnections = 0,
                        errorMessage = e.message ?: "Download failed",
                    )
                    )
            }
            throw e
        }
    }

    private suspend fun downloadSingleCandidate(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        url: String,
        headers: Headers?,
        epDir: File,
        onProgress: (Int) -> Unit,
    ): File {
        val probe = probeStream(url, headers)
        if (probe.isHls) {
            return downloadHlsOffline(
                episodeId = episodeId,
                donghuaTitle = donghuaTitle,
                episodeName = episodeName,
                playlistUrl = url,
                headers = headers,
                epDir = epDir,
                onProgress = onProgress,
            )
        }
        probe.rejectionReason?.let { throw IOException(it) }
        return downloadDirectIdmOffline(
            episodeId = episodeId,
            donghuaTitle = donghuaTitle,
            episodeName = episodeName,
            url = url,
            headers = headers,
            epDir = epDir,
            probe = probe,
            onProgress = onProgress,
        )
    }

    fun pauseDownload(episodeId: Long) {
        activeJobs.remove(episodeId)?.cancel()
    }

    fun deleteDownload(episodeId: Long) {
        activeJobs.remove(episodeId)?.cancel()
        val epDir = File(offlineRootDir, "ep_$episodeId")
        val existed = epDir.exists()
        epDir.deleteRecursively()
        _tasks.update { it - episodeId }
        if (existed) {
            _completedVersion.update { it + 1L }
        }
    }

    fun pauseAll() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }

    fun clearAllDownloads() {
        pauseAll()
        offlineRootDir.listFiles()?.forEach { it.deleteRecursively() }
        _tasks.value = emptyMap()
        _completedVersion.update { it + 1L }
    }

    fun getTotalOfflineStorageBytes(): Long {
        return offlineRootDir.walkTopDown()
            .filter { it.isFile }
            .sumOf { it.length() }
    }

    fun listDownloadedEpisodeIds(): Set<Long> {
        return offlineRootDir.listFiles()
            ?.mapNotNull { dir ->
                if (!dir.isDirectory || !dir.name.startsWith("ep_")) return@mapNotNull null
                val epId = dir.name.removePrefix("ep_").toLongOrNull() ?: return@mapNotNull null
                val hasVideo = dir.listFiles()?.any {
                    OfflineDownloadHelpers.isValidDownloadedVideoFile(it)
                } == true
                epId.takeIf { hasVideo }
            }
            ?.toSet()
            .orEmpty()
    }

    private suspend fun downloadDirectIdmOffline(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        url: String,
        headers: Headers?,
        epDir: File,
        probe: StreamProbeResult,
        onProgress: (Int) -> Unit,
    ): File = coroutineScope {
        val ext = url.substringBefore('?').substringAfterLast('.', "mp4")
            .lowercase()
            .takeIf { it in OfflineDownloadHelpers.VIDEO_EXTENSIONS } ?: "mp4"
        val partFile = File(epDir, "episode.$ext.part")
        val finalFile = File(epDir, "episode.$ext")

        val totalSize = probe.totalSize
        val connections = preferences.idmParallelConnections.get().coerceIn(2, 16)
        val chunkSize = preferences.idmChunkSizeKb.get().coerceIn(512, 4096).toLong() * 1024L

        if (!probe.supportsRanges || totalSize == null || totalSize <= chunkSize) {
            return@coroutineScope downloadSingleStream(
                episodeId = episodeId,
                donghuaTitle = donghuaTitle,
                episodeName = episodeName,
                url = url,
                headers = headers,
                partFile = partFile,
                finalFile = finalFile,
                onProgress = onProgress,
            )
        }

        val totalChunks = ((totalSize + chunkSize - 1) / chunkSize).toInt()
        val doneChunksFile = File(epDir, "episode.done")
        val completedChunks = ConcurrentHashMap.newKeySet<Int>().apply {
            if (partFile.exists() && partFile.length() == totalSize && doneChunksFile.exists()) {
                doneChunksFile.readLines().mapNotNull { it.toIntOrNull() }.forEach { add(it) }
            } else {
                doneChunksFile.delete()
            }
        }
        val alreadyBytes = completedChunks.sumOf { idx ->
            val s = idx * chunkSize
            min(s + chunkSize - 1, totalSize - 1) - s + 1
        }
        val downloadedCounter = AtomicLong(alreadyBytes)
        val emaChunkMs = AtomicLong(900L)
        val activeWorkers = AtomicInteger(0)
        val semaphore = Semaphore(connections)
        val raf = RandomAccessFile(partFile, "rw")
        try {
            if (raf.length() != totalSize) raf.setLength(totalSize)
        } catch (t: Throwable) {
            runCatching { raf.close() }
            throw t
        }
        val fileChannel = raf.channel

        val reporterJob = launch {
            var lastBytes = alreadyBytes
            var peakSpeed = 0L
            while (true) {
                delay(500L)
                val nowBytes = downloadedCounter.get()
                val speed = ((nowBytes - lastBytes) * 2L).coerceAtLeast(0L)
                if (speed > peakSpeed) peakSpeed = speed
                lastBytes = nowBytes
                val task = OfflineDownloadTask(
                    episodeId = episodeId,
                    donghuaTitle = donghuaTitle,
                    episodeName = episodeName,
                    status = OfflineDownloadStatus.DOWNLOADING,
                    downloadedBytes = nowBytes,
                    totalBytes = totalSize,
                    speedBytesPerSec = speed,
                    peakSpeedBytesPerSec = peakSpeed,
                    etaSeconds = OfflineDownloadTask.computeEtaSeconds(nowBytes, totalSize, speed),
                    activeConnections = activeWorkers.get(),
                )
                updateTask(task)
                onProgress(task.progressPercent)
            }
        }

        var rangeFailed = false
        try {
            (0 until totalChunks).map { idx ->
                async {
                    if (completedChunks.contains(idx)) return@async
                    val start = idx * chunkSize
                    val end = min(start + chunkSize - 1, totalSize - 1)
                    semaphore.withPermit {
                        activeWorkers.incrementAndGet()
                        try {
                            val t0 = System.currentTimeMillis()
                            val bytes = fetchRangeWithHedge(url, headers, start, end, emaChunkMs)
                            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(15L)
                            emaChunkMs.updateAndGet { prev -> ((prev * 3L) + elapsed) / 4L }
                            val buf = ByteBuffer.wrap(bytes)
                            var writePos = start
                            while (buf.hasRemaining()) {
                                writePos += fileChannel.write(buf, writePos)
                            }
                            completedChunks.add(idx)
                            synchronized(doneChunksFile) {
                                doneChunksFile.appendText("$idx\n")
                            }
                            downloadedCounter.addAndGet(bytes.size.toLong())
                        } finally {
                            activeWorkers.decrementAndGet()
                        }
                    }
                }
            }.awaitAll()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logcat(LogPriority.WARN, e) {
                "IDM range download failed for episode $episodeId, falling back to single stream"
            }
            rangeFailed = true
        } finally {
            reporterJob.cancel()
            runCatching { fileChannel.close() }
            runCatching { raf.close() }
        }

        if (rangeFailed) {
            doneChunksFile.delete()
            partFile.delete()
            return@coroutineScope downloadSingleStream(
                episodeId = episodeId,
                donghuaTitle = donghuaTitle,
                episodeName = episodeName,
                url = url,
                headers = headers,
                partFile = partFile,
                finalFile = finalFile,
                onProgress = onProgress,
            )
        }

        doneChunksFile.delete()
        if (partFile.length() != totalSize) {
            partFile.delete()
            throw IOException("Incomplete download (${partFile.length()} / $totalSize bytes)")
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        finalFile
    }

    private suspend fun downloadHlsOffline(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        playlistUrl: String,
        headers: Headers?,
        epDir: File,
        onProgress: (Int) -> Unit,
    ): File = coroutineScope {
        val parsed = resolveHighestQualityHlsPlaylist(playlistUrl, headers)
        val segments = parsed.segments
        if (segments.isEmpty()) throw IOException("No HLS segments found for offline download")

        val connections = preferences.idmParallelConnections.get().coerceIn(2, 16)
        val semaphore = Semaphore(connections)
        val downloadedCount = AtomicLong(0L)
        val downloadedBytes = AtomicLong(0L)
        val activeWorkers = AtomicInteger(0)
        val segmentDir = File(epDir, "segments").apply { mkdirs() }
        val keyCache = ConcurrentHashMap<String, ByteArray>()
        val startMs = System.currentTimeMillis()

        // Download fMP4 initialization segment (#EXT-X-MAP) if present
        val initFile = parsed.initSegmentUrl?.let { initUrl ->
            val file = File(segmentDir, "init.mp4")
            if (!file.exists() || file.length() == 0L) {
                val initBytes = fetchUrlBytesWithRetry(initUrl, headers)
                file.writeBytes(initBytes)
            }
            file
        }

        val reporterJob = launch {
            var lastBytes = 0L
            var peakSpeed = 0L
            while (true) {
                delay(500L)
                val nowBytes = downloadedBytes.get()
                val speed = ((nowBytes - lastBytes) * 2L).coerceAtLeast(0L)
                if (speed > peakSpeed) peakSpeed = speed
                lastBytes = nowBytes
                val completed = downloadedCount.get()
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                val task = OfflineDownloadTask(
                    episodeId = episodeId,
                    donghuaTitle = donghuaTitle,
                    episodeName = episodeName,
                    status = OfflineDownloadStatus.DOWNLOADING,
                    downloadedBytes = completed,
                    totalBytes = segments.size.toLong(),
                    speedBytesPerSec = speed,
                    peakSpeedBytesPerSec = peakSpeed,
                    etaSeconds = OfflineDownloadHelpers.computeHlsEtaSeconds(completed, segments.size, elapsed),
                    activeConnections = activeWorkers.get(),
                )
                updateTask(task)
                onProgress(task.progressPercent)
            }
        }

        try {
            segments.mapIndexed { idx, segment ->
                async {
                    val segFile = File(segmentDir, String.format(Locale.US, "%06d.seg", idx))
                    if (segFile.exists() && segFile.length() > 0L) {
                        downloadedCount.incrementAndGet()
                        return@async
                    }
                    semaphore.withPermit {
                        activeWorkers.incrementAndGet()
                        try {
                            val rawData = fetchUrlBytesWithRetry(segment.url, headers)
                            val decrypted = decryptSegmentIfNeeded(segment, rawData, headers, keyCache)
                            segFile.writeBytes(decrypted)
                            downloadedBytes.addAndGet(decrypted.size.toLong())
                            downloadedCount.incrementAndGet()
                        } finally {
                            activeWorkers.decrementAndGet()
                        }
                    }
                }
            }.awaitAll()
        } finally {
            reporterJob.cancel()
        }

        // Merge init segment (if fMP4) + all segments atomically into .part -> final file
        val outExt = if (initFile != null) "mp4" else "ts"
        val partFile = File(epDir, "episode.$outExt.part")
        val finalFile = File(epDir, "episode.$outExt")
        try {
            partFile.outputStream().buffered(256 * 1024).use { out ->
                if (initFile != null && initFile.exists()) {
                    initFile.inputStream().use { it.copyTo(out) }
                }
                for (idx in segments.indices) {
                    currentCoroutineContext().ensureActive()
                    val segFile = File(segmentDir, String.format(Locale.US, "%06d.seg", idx))
                    if (!segFile.exists() || segFile.length() == 0L) {
                        throw IOException("Missing HLS segment $idx during merge")
                    }
                    segFile.inputStream().use { it.copyTo(out) }
                }
            }
            if (partFile.length() < OfflineDownloadHelpers.MIN_VALID_VIDEO_BYTES) {
                throw IOException("Merged HLS video is too small (${partFile.length()} bytes)")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                partFile.copyTo(finalFile, overwrite = true)
                partFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            throw t
        }
        segmentDir.deleteRecursively()
        finalFile
    }

    private suspend fun decryptSegmentIfNeeded(
        segment: HlsSegment,
        rawData: ByteArray,
        headers: Headers?,
        keyCache: ConcurrentHashMap<String, ByteArray>,
    ): ByteArray {
        val key = segment.key ?: return rawData
        if (key.method == "NONE") return rawData
        if (key.method != "AES-128") {
            throw IOException("Unsupported HLS encryption method: ${key.method}")
        }
        val keyUri = key.uri ?: throw IOException("Missing AES-128 key URI in HLS playlist")
        val keyBytes = keyCache[keyUri] ?: fetchUrlBytesWithRetry(keyUri, headers).also { fetched ->
            if (fetched.size != 16) {
                throw IOException("Invalid AES-128 key length (${fetched.size} bytes)")
            }
            keyCache[keyUri] = fetched
        }
        val iv = key.iv ?: OfflineDownloadHelpers.buildSequenceIv(segment.sequenceNumber)
        return OfflineDownloadHelpers.decryptAes128Segment(rawData, keyBytes, iv)
    }

    private suspend fun downloadSingleStream(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        url: String,
        headers: Headers?,
        partFile: File,
        finalFile: File,
        onProgress: (Int) -> Unit,
    ): File {
        val reqBuilder = Request.Builder().url(url)
        headers?.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
        }
        val call = cacheManager.videoOkHttpClient.newCall(reqBuilder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        var downloaded = 0L
        var expectedTotal = 0L
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val contentType = resp.header("Content-Type")
                expectedTotal = resp.body.contentLength().coerceAtLeast(0L)
                var lastReportMs = System.currentTimeMillis()
                var lastBytes = 0L
                var peakSpeed = 0L
                val buffer = ByteArray(64 * 1024)
                var validatedHeader = false

                partFile.outputStream().use { out ->
                    resp.body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            if (!validatedHeader) {
                                validatedHeader = true
                                val headSlice = buffer.copyOf(min(read, 512))
                                if (OfflineDownloadHelpers.isHlsPlaylist(url, contentType, headSlice)) {
                                    throw IOException("Stream is an HLS playlist; retry via HLS downloader")
                                }
                                OfflineDownloadHelpers.isRejectedNonMediaPayload(contentType, headSlice)?.let {
                                    throw IOException(it)
                                }
                            }
                            out.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            val dtMs = now - lastReportMs
                            if (dtMs >= 300L) {
                                val speed = (((downloaded - lastBytes) * 1000L) / dtMs.coerceAtLeast(1L))
                                    .coerceAtLeast(0L)
                                if (speed > peakSpeed) peakSpeed = speed
                                lastReportMs = now
                                lastBytes = downloaded
                                val task = OfflineDownloadTask(
                                    episodeId = episodeId,
                                    donghuaTitle = donghuaTitle,
                                    episodeName = episodeName,
                                    status = OfflineDownloadStatus.DOWNLOADING,
                                    downloadedBytes = downloaded,
                                    totalBytes = expectedTotal,
                                    speedBytesPerSec = speed,
                                    peakSpeedBytesPerSec = peakSpeed,
                                    etaSeconds = OfflineDownloadTask.computeEtaSeconds(
                                        downloaded,
                                        expectedTotal,
                                        speed,
                                    ),
                                    activeConnections = 1,
                                )
                                updateTask(task)
                                onProgress(task.progressPercent)
                            }
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
            if (downloaded < OfflineDownloadHelpers.MIN_VALID_VIDEO_BYTES) {
                throw IOException("Downloaded stream too small ($downloaded bytes)")
            }
            if (expectedTotal > 0L && downloaded < expectedTotal) {
                throw IOException("Incomplete stream ($downloaded / $expectedTotal bytes)")
            }
        } catch (t: Throwable) {
            runCatching { partFile.delete() }
            throw t
        } finally {
            cancelHandle.dispose()
        }
        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }
        return finalFile
    }

    private suspend fun downloadSubtitles(
        epDir: File,
        subtitles: List<SubtitleTrack>,
        headers: Headers?,
    ) = coroutineScope {
        subtitles.mapIndexed { idx, sub ->
            async {
                runCatching {
                    val ext = sub.url.substringBefore('?').substringAfterLast('.', "srt")
                        .lowercase()
                        .takeIf { it in OfflineDownloadHelpers.SUBTITLE_EXTENSIONS } ?: "srt"
                    val safeLang = sub.lang.replace(Regex("[^a-zA-Z0-9_-]"), "").ifBlank { "sub$idx" }
                    val subFile = File(epDir, "subtitle.$safeLang.$ext")
                    val reqBuilder = Request.Builder().url(sub.url)
                    headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
                    cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            subFile.writeBytes(resp.body.bytes())
                        }
                    }
                }
            }
        }.awaitAll()
    }

    private fun probeStream(url: String, headers: Headers?): StreamProbeResult {
        if (OfflineDownloadHelpers.isHlsPlaylist(url, null, ByteArray(0))) {
            return StreamProbeResult(
                isHls = true,
                supportsRanges = false,
                totalSize = null,
                contentType = "application/vnd.apple.mpegurl",
                rejectionReason = null,
            )
        }
        return runCatching {
            val reqBuilder = Request.Builder().url(url).header("Range", "bytes=0-511")
            headers?.forEach { (k, v) ->
                if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
            }
            cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@use StreamProbeResult(
                        isHls = false,
                        supportsRanges = false,
                        totalSize = null,
                        contentType = resp.header("Content-Type"),
                        rejectionReason = null,
                    )
                }
                val contentType = resp.header("Content-Type")
                val headBuf = ByteArray(512)
                val read = resp.body.byteStream().use { stream ->
                    var offset = 0
                    while (offset < headBuf.size) {
                        val n = stream.read(headBuf, offset, headBuf.size - offset)
                        if (n <= 0) break
                        offset += n
                    }
                    offset
                }
                val leadingBytes = headBuf.copyOf(read)
                val isHls = OfflineDownloadHelpers.isHlsPlaylist(url, contentType, leadingBytes)
                val rejection = if (isHls) {
                    null
                } else {
                    OfflineDownloadHelpers.isRejectedNonMediaPayload(contentType, leadingBytes)
                }
                val rangeTotal = if (resp.code == 206) {
                    OfflineDownloadHelpers.parseContentRangeTotal(resp.header("Content-Range"))
                } else {
                    null
                }
                val totalSize = rangeTotal
                    ?: resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                StreamProbeResult(
                    isHls = isHls,
                    supportsRanges = resp.code == 206 && rangeTotal != null,
                    totalSize = totalSize,
                    contentType = contentType,
                    rejectionReason = rejection,
                )
            }
        }.getOrElse {
            StreamProbeResult(
                isHls = false,
                supportsRanges = false,
                totalSize = null,
                contentType = null,
                rejectionReason = null,
            )
        }
    }

    private suspend fun fetchRangeWithHedge(
        url: String,
        headers: Headers?,
        start: Long,
        end: Long,
        emaChunkMs: AtomicLong,
    ): ByteArray = coroutineScope {
        val primary = async { fetchRangeBytesWithRetry(url, headers, start, end) }
        val hedgeDelayMs = ((emaChunkMs.get() * 9L) / 5L).coerceIn(700L, 3_000L)
        val timer = async {
            delay(hedgeDelayMs)
            Unit
        }
        val fast: ByteArray? = select {
            primary.onAwait { it }
            timer.onAwait { null }
        }
        timer.cancel()
        if (fast != null) return@coroutineScope fast

        val hedge = async { fetchRangeBytesWithRetry(url, headers, start, end) }
        select {
            primary.onAwait { bytes ->
                hedge.cancel()
                bytes
            }
            hedge.onAwait { bytes ->
                primary.cancel()
                bytes
            }
        }
    }

    private suspend fun fetchRangeBytesWithRetry(url: String, headers: Headers?, start: Long, end: Long): ByteArray {
        val expectedLen = end - start + 1L
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < MAX_RETRIES) {
            try {
                val reqBuilder = Request.Builder().url(url).header("Range", "bytes=$start-$end")
                headers?.forEach { (k, v) ->
                    if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
                }
                val call = cacheManager.videoOkHttpClient.newCall(reqBuilder.build())
                val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                    if (cause != null) call.cancel()
                }
                try {
                    call.execute().use { resp ->
                        val isBounded200 = resp.code == 200 && start == 0L &&
                            resp.body.contentLength() in 1L..expectedLen
                        if (resp.code == 206 || isBounded200) {
                            val bytes = resp.body.bytes()
                            if (bytes.size.toLong() != expectedLen) {
                                throw IOException("Short range read: got ${bytes.size}, expected $expectedLen")
                            }
                            return bytes
                        }
                        throw IOException("HTTP ${resp.code}")
                    }
                } finally {
                    cancelHandle.dispose()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                lastError = t
                attempt++
                if (attempt < MAX_RETRIES) delay(250L * (1L shl attempt))
            }
        }
        throw IOException("Failed range $start-$end", lastError)
    }

    private suspend fun fetchUrlBytesWithRetry(url: String, headers: Headers?): ByteArray {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < MAX_RETRIES) {
            try {
                val reqBuilder = Request.Builder().url(url)
                headers?.forEach { (k, v) ->
                    if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
                }
                val call = cacheManager.videoOkHttpClient.newCall(reqBuilder.build())
                val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                    if (cause != null) call.cancel()
                }
                try {
                    call.execute().use { resp ->
                        if (resp.isSuccessful) return resp.body.bytes()
                        throw IOException("HTTP ${resp.code}")
                    }
                } finally {
                    cancelHandle.dispose()
                }
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                lastError = t
                attempt++
                if (attempt < MAX_RETRIES) delay(250L * (1L shl attempt))
            }
        }
        throw IOException("Failed segment $url", lastError)
    }

    private fun resolveHighestQualityHlsPlaylist(
        playlistUrl: String,
        headers: Headers?,
        depth: Int = 0,
    ): ParsedHlsMediaPlaylist {
        if (depth >= 4) return ParsedHlsMediaPlaylist(emptyList())
        val reqBuilder = Request.Builder().url(playlistUrl)
        headers?.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
        }
        val text = cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else return ParsedHlsMediaPlaylist(emptyList())
        }
        val bestVariant = OfflineDownloadHelpers.pickBestVariantUrl(playlistUrl, text)
        if (bestVariant != null) {
            return resolveHighestQualityHlsPlaylist(bestVariant, headers, depth + 1)
        }
        return OfflineDownloadHelpers.parseMediaPlaylist(playlistUrl, text)
    }

    private fun updateTask(task: OfflineDownloadTask) {
        _tasks.update { it + (task.episodeId to task) }
    }

    companion object {
        private const val OFFLINE_DIR_NAME = "xianstream_offline_episodes"
        private const val MAX_RETRIES = 4
        private const val MAX_CONCURRENT_EPISODES = 2
    }
}
