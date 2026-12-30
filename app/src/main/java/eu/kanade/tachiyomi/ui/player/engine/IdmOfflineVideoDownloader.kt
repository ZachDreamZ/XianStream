package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.SubtitleTrack
import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import logcat.LogPriority
import okhttp3.Headers
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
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
    val validator: String? = null,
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
    private val transferGuard: OfflineTransferGuard,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val episodeLocks = ConcurrentHashMap<Long, Mutex>()
    private val diskWriteLock = Any()
    private val episodeQueueSemaphore = Semaphore(MAX_CONCURRENT_EPISODES)

    private val _tasks = MutableStateFlow<Map<Long, OfflineDownloadTask>>(emptyMap())
    val tasks: StateFlow<Map<Long, OfflineDownloadTask>> = _tasks.asStateFlow()

    private val _completedVersion = MutableStateFlow(0L)
    val completedVersion: StateFlow<Long> = _completedVersion.asStateFlow()

    @Volatile
    private var cachedDownloadedIds: Pair<Long, Set<Long>>? = null

    private val offlineRootDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, OFFLINE_DIR_NAME).apply { mkdirs() }

    /**
     * Checks if an episode has already been downloaded offline and returns a ready-to-play [Video]
     * pointing to the local file (with any downloaded sidecar subtitles).
     */
    fun getDownloadedVideo(episodeId: Long): Video? {
        val epDir = File(offlineRootDir, "ep_$episodeId")
        val files = epDir.listFiles() ?: return null
        val videoFile = files.firstOrNull { OfflineDownloadHelpers.isValidDownloadedVideoFile(it) } ?: return null

        val subtitles = files
            .filter { it.isFile && it.extension.lowercase() in OfflineDownloadHelpers.SUBTITLE_EXTENSIONS }
            .map { sub ->
                SubtitleTrack(
                    url = sub.toURI().toString(),
                    lang = sub.nameWithoutExtension.substringAfterLast('.', "Sub"),
                )
            }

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

    @Synchronized
    fun startDownload(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        video: Video,
        fallbackVideos: List<Video> = emptyList(),
        automatic: Boolean = false,
    ) {
        if (activeJobs.containsKey(episodeId)) return
        val existing = getDownloadedVideo(episodeId)
        if (existing != null) {
            updateTask(
                OfflineDownloadTask(
                    episodeId = episodeId,
                    donghuaTitle = donghuaTitle,
                    episodeName = episodeName,
                    status = OfflineDownloadStatus.COMPLETED,
                    localFilePath = existing.videoUrl,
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

        val job = scope.launch(start = CoroutineStart.LAZY) {
            episodeQueueSemaphore.withPermit {
                try {
                    downloadEpisodeBlocking(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        videos = candidates,
                        automatic = automatic,
                    )
                } catch (_: CancellationException) {
                    // Status already updated to PAUSED inside downloadEpisodeBlocking
                } catch (_: Throwable) {
                    // Status already updated to FAILED inside downloadEpisodeBlocking
                }
            }
        }
        activeJobs[episodeId] = job
        job.invokeOnCompletion {
            _tasks.update { map ->
                val task = map[episodeId]
                if (task?.status == OfflineDownloadStatus.QUEUED) {
                    map + (episodeId to task.copy(status = OfflineDownloadStatus.PAUSED))
                } else {
                    map
                }
            }
            activeJobs.remove(episodeId, job)
        }
        job.start()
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
        automatic: Boolean = false,
    ): File = episodeLocks.computeIfAbsent(episodeId) { Mutex() }.withLock {
        downloadEpisodeLocked(episodeId, donghuaTitle, episodeName, videos, onProgress, automatic)
    }

    private suspend fun downloadEpisodeLocked(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        videos: List<Video>,
        onProgress: (Int) -> Unit,
        automatic: Boolean,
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
            val gate = TransferGate(epDir, automatic)
            gate.checkNetwork()
            gate.checkSpace()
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
                gate.checkNetwork()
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
                    downloadSubtitles(epDir, candidate.subtitleTracks, resolvedHeaders, gate)
                    outputFile = downloadSingleCandidate(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        url = resolvedUrl,
                        headers = resolvedHeaders,
                        epDir = epDir,
                        onProgress = onProgress,
                        gate = gate,
                    )
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OfflineTransferPaused) {
                    throw e
                } catch (e: Throwable) {
                    gate.checkSpace()
                    gate.checkNetwork()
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
        } catch (e: OfflineTransferPaused) {
            _tasks.update { map ->
                val current = map[episodeId] ?: initialTask
                map + (
                    episodeId to current.copy(
                        status = OfflineDownloadStatus.PAUSED,
                        speedBytesPerSec = 0L,
                        activeConnections = 0,
                        errorMessage = e.reason.message,
                    )
                    )
            }
            throw e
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
        gate: TransferGate,
    ): File {
        val probe = probeStream(url, headers, gate)
        if (probe.isHls) {
            return downloadHlsOffline(
                episodeId = episodeId,
                donghuaTitle = donghuaTitle,
                episodeName = episodeName,
                playlistUrl = url,
                headers = headers,
                epDir = epDir,
                onProgress = onProgress,
                gate = gate,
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
            gate = gate,
        )
    }

    fun pauseDownload(episodeId: Long) {
        activeJobs[episodeId]?.cancel()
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
        val version = _completedVersion.value
        cachedDownloadedIds?.let { (cachedVersion, ids) ->
            if (cachedVersion == version) return ids
        }
        val scanned = offlineRootDir.listFiles()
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
        if (_completedVersion.value == version) {
            cachedDownloadedIds = version to scanned
        }
        return scanned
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
        gate: TransferGate,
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
                gate = gate,
            )
        }

        val chunkCount = (totalSize - 1) / chunkSize + 1
        if (chunkCount > Int.MAX_VALUE) throw IOException("Download exceeds range limits")
        val totalChunks = chunkCount.toInt()
        val doneChunksFile = File(epDir, "episode.done")
        val identity = OfflineTransferPolicy.checkpointIdentity(
            url,
            probe.validator.orEmpty(),
            totalSize.toString(),
            chunkSize.toString(),
        )
        // Without a strong validator the same URL can now return different bytes.
        // Keep the paused partial on disk, but safely restart instead of mixing versions.
        val canReuseCheckpoint = probe.validator?.let { it.isNotBlank() && !it.startsWith("W/") } == true
        val completedChunks = ConcurrentHashMap.newKeySet<Int>().apply {
            val checkpoint = if (doneChunksFile.isFile) doneChunksFile.readLines() else emptyList()
            val completed = OfflineTransferPolicy.completedChunkIndices(
                checkpoint,
                identity,
                if (partFile.isFile) partFile.length() else -1L,
                totalSize,
                totalChunks,
            )
            if (canReuseCheckpoint && completed != null) {
                addAll(completed)
            } else {
                partFile.delete()
                doneChunksFile.writeText("$identity\n")
            }
        }
        val alreadyBytes = completedChunks.sumOf { idx ->
            val s = idx * chunkSize
            min(s + chunkSize - 1, totalSize - 1) - s + 1
        }
        gate.checkSpace(totalSize - alreadyBytes)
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
                            val bytes =
                                fetchRangeWithHedge(
                                    url,
                                    headers,
                                    start,
                                    end,
                                    totalSize,
                                    probe.validator,
                                    emaChunkMs,
                                    gate,
                                )
                            val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(15L)
                            emaChunkMs.updateAndGet { prev -> ((prev * 3L) + elapsed) / 4L }
                            gate.checkNetwork()
                            gate.write(bytes.size.toLong()) {
                                val buf = ByteBuffer.wrap(bytes)
                                var writePos = start
                                while (buf.hasRemaining()) {
                                    val written = fileChannel.write(buf, writePos)
                                    if (written <= 0) throw IOException("Could not write download chunk")
                                    writePos += written
                                }
                                // Checkpoint only once the corresponding bytes are durable.
                                fileChannel.force(false)
                                doneChunksFile.appendText("$idx\n")
                                completedChunks.add(idx)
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
        } catch (e: OfflineTransferPaused) {
            throw e
        } catch (e: Throwable) {
            gate.checkSpace()
            gate.checkNetwork()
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
                gate = gate,
            )
        }

        if (partFile.length() != totalSize) {
            doneChunksFile.delete()
            partFile.delete()
            throw IOException("Incomplete download (${partFile.length()} / $totalSize bytes)")
        }

        if (finalFile.exists()) finalFile.delete()
        if (!partFile.renameTo(finalFile)) {
            throw IOException("Could not finalize download")
        }
        doneChunksFile.delete()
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
        gate: TransferGate,
    ): File = coroutineScope {
        val parsed = resolveHighestQualityHlsPlaylist(playlistUrl, headers, gate)
        val segments = parsed.segments
        if (segments.isEmpty()) throw IOException("No HLS segments found for offline download")

        val connections = preferences.idmParallelConnections.get().coerceIn(2, 16)
        val semaphore = Semaphore(connections)
        val downloadedCount = AtomicLong(0L)
        val downloadedBytes = AtomicLong(0L)
        val activeWorkers = AtomicInteger(0)
        val segmentDir = File(epDir, "segments").apply { mkdirs() }
        val identityFile = File(segmentDir, "identity")
        val identity = OfflineTransferPolicy.checkpointIdentity(
            parsed.initSegmentUrl.orEmpty(),
            parsed.segments.joinToString("\n") { segment ->
                "${segment.url} ${segment.sequenceNumber} ${segment.key?.method} ${segment.key?.uri} ${segment.key?.iv?.contentToString()}"
            },
        )
        if (!identityFile.isFile || identityFile.readText() != identity) {
            segmentDir.listFiles()?.forEach { it.delete() }
            identityFile.writeText(identity)
        }
        val keyCache = ConcurrentHashMap<String, ByteArray>()
        val startMs = System.currentTimeMillis()

        // Download fMP4 initialization segment (#EXT-X-MAP) if present
        val initFile = parsed.initSegmentUrl?.let { initUrl ->
            val file = File(segmentDir, "init.mp4")
            if (!file.exists() || file.length() == 0L) {
                val initBytes = fetchUrlBytesWithRetry(initUrl, headers, gate)
                gate.writeAtomically(file, initBytes)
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
                            val rawData = fetchUrlBytesWithRetry(segment.url, headers, gate)
                            val decrypted = decryptSegmentIfNeeded(segment, rawData, headers, keyCache, gate)
                            gate.writeAtomically(segFile, decrypted)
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
            partFile.delete()
            val mergeBytes = (initFile?.length() ?: 0L) + segments.indices.sumOf { idx ->
                File(segmentDir, String.format(Locale.US, "%06d.seg", idx)).length()
            }
            gate.checkSpace(mergeBytes)
            partFile.outputStream().buffered(256 * 1024).use { out ->
                if (initFile != null && initFile.exists()) {
                    gate.write(initFile.length()) { initFile.inputStream().use { it.copyTo(out) } }
                }
                for (idx in segments.indices) {
                    currentCoroutineContext().ensureActive()
                    val segFile = File(segmentDir, String.format(Locale.US, "%06d.seg", idx))
                    if (!segFile.exists() || segFile.length() == 0L) {
                        throw IOException("Missing HLS segment $idx during merge")
                    }
                    gate.write(segFile.length()) { segFile.inputStream().use { it.copyTo(out) } }
                }
            }
            if (partFile.length() < OfflineDownloadHelpers.MIN_VALID_VIDEO_BYTES) {
                throw IOException("Merged HLS video is too small (${partFile.length()} bytes)")
            }
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                throw IOException("Could not finalize download")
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
        gate: TransferGate,
    ): ByteArray {
        val key = segment.key ?: return rawData
        if (key.method == "NONE") return rawData
        if (key.method != "AES-128") {
            throw IOException("Unsupported HLS encryption method: ${key.method}")
        }
        val keyUri = key.uri ?: throw IOException("Missing AES-128 key URI in HLS playlist")
        val keyBytes =
            keyCache[keyUri] ?: fetchUrlBytesWithRetry(keyUri, headers, gate, maxBytes = 16L).also { fetched ->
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
        gate: TransferGate,
    ): File {
        gate.checkNetwork()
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
                partFile.delete()
                gate.checkSpace(expectedTotal)
                var lastReportMs = System.currentTimeMillis()
                var lastBytes = 0L
                var peakSpeed = 0L
                val buffer = ByteArray(64 * 1024)
                var validatedHeader = false

                partFile.outputStream().use { out ->
                    resp.body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            gate.checkNetwork()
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
                            gate.checkNetwork()
                            gate.write(read.toLong()) { out.write(buffer, 0, read) }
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
            throw IOException("Could not finalize download")
        }
        return finalFile
    }

    private suspend fun downloadSubtitles(
        epDir: File,
        subtitles: List<SubtitleTrack>,
        headers: Headers?,
        gate: TransferGate,
    ) = coroutineScope {
        subtitles.mapIndexed { idx, sub ->
            async {
                try {
                    gate.checkNetwork()
                    val ext = sub.url.substringBefore('?').substringAfterLast('.', "srt")
                        .lowercase()
                        .takeIf { it in OfflineDownloadHelpers.SUBTITLE_EXTENSIONS } ?: "srt"
                    val safeLang = sub.lang.replace(Regex("[^a-zA-Z0-9_-]"), "").ifBlank { "sub$idx" }
                    val subFile = File(epDir, "subtitle.$safeLang.$ext")
                    val reqBuilder = Request.Builder().url(sub.url)
                    headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
                    cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.isSuccessful) {
                            gate.writeAtomically(subFile, gate.readBytes(resp.body.byteStream(), 8L * 1024L * 1024L))
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: OfflineTransferPaused) {
                    throw e
                } catch (_: Exception) {
                    // Optional subtitles should not stop the video download.
                }
            }
        }.awaitAll()
    }

    private fun probeStream(url: String, headers: Headers?, gate: TransferGate): StreamProbeResult {
        gate.checkNetwork()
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
                        gate.checkNetwork()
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
                    validator = resp.header("ETag")?.takeUnless { it.startsWith("W/") } ?: resp.header("Last-Modified"),
                )
            }
        }.getOrElse {
            if (it is OfflineTransferPaused || it is CancellationException) throw it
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
        totalSize: Long,
        validator: String?,
        emaChunkMs: AtomicLong,
        gate: TransferGate,
    ): ByteArray = coroutineScope {
        val primary = async { fetchRangeBytesWithRetry(url, headers, start, end, totalSize, validator, gate) }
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

        val hedge = async { fetchRangeBytesWithRetry(url, headers, start, end, totalSize, validator, gate) }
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

    private suspend fun fetchRangeBytesWithRetry(
        url: String,
        headers: Headers?,
        start: Long,
        end: Long,
        totalSize: Long,
        validator: String?,
        gate: TransferGate,
    ): ByteArray {
        val expectedLen = end - start + 1L
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < MAX_RETRIES) {
            gate.checkNetwork()
            gate.checkSpace()
            try {
                val reqBuilder = Request.Builder().url(url).header("Range", "bytes=$start-$end")
                headers?.forEach { (k, v) ->
                    if (!k.equals("Range", ignoreCase = true) && !k.equals("If-Range", ignoreCase = true)) {
                        reqBuilder.header(k, v)
                    }
                }
                validator?.takeUnless { it.startsWith("W/") }?.let { reqBuilder.header("If-Range", it) }
                val call = cacheManager.videoOkHttpClient.newCall(reqBuilder.build())
                val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                    if (cause != null) call.cancel()
                }
                try {
                    call.execute().use { resp ->
                        if (resp.code == 206 && OfflineTransferPolicy.matchesContentRange(
                                resp.header("Content-Range"),
                                start,
                                end,
                                totalSize,
                            )
                        ) {
                            val responseValidator =
                                resp.header("ETag")?.takeUnless { it.startsWith("W/") } ?: resp.header("Last-Modified")
                            if (validator != null && responseValidator != null && validator != responseValidator) {
                                throw IOException("Download representation changed")
                            }
                            val bytes = gate.readBytes(resp.body.byteStream(), expectedLen)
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
                if (t is CancellationException || t is OfflineTransferPaused) throw t
                lastError = t
                attempt++
                if (attempt < MAX_RETRIES) delay(250L * (1L shl attempt))
            }
        }
        throw IOException("Failed range $start-$end", lastError)
    }

    private suspend fun fetchUrlBytesWithRetry(
        url: String,
        headers: Headers?,
        gate: TransferGate,
        maxBytes: Long = 64L * 1024L * 1024L,
    ): ByteArray {
        var attempt = 0
        var lastError: Throwable? = null
        while (attempt < MAX_RETRIES) {
            gate.checkNetwork()
            gate.checkSpace()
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
                        if (resp.isSuccessful) return gate.readBytes(resp.body.byteStream(), maxBytes)
                        throw IOException("HTTP ${resp.code}")
                    }
                } finally {
                    cancelHandle.dispose()
                }
            } catch (t: Throwable) {
                if (t is CancellationException || t is OfflineTransferPaused) throw t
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
        gate: TransferGate,
        depth: Int = 0,
    ): ParsedHlsMediaPlaylist {
        gate.checkNetwork()
        if (depth >= 4) return ParsedHlsMediaPlaylist(emptyList())
        val reqBuilder = Request.Builder().url(playlistUrl)
        headers?.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
        }
        val text = cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.isSuccessful) {
                gate.readBytes(
                    resp.body.byteStream(),
                    4L * 1024L * 1024L,
                ).toString(Charsets.UTF_8)
            } else {
                return ParsedHlsMediaPlaylist(emptyList())
            }
        }
        val bestVariant = OfflineDownloadHelpers.pickBestVariantUrl(playlistUrl, text)
        if (bestVariant != null) {
            return resolveHighestQualityHlsPlaylist(bestVariant, headers, gate, depth + 1)
        }
        return OfflineDownloadHelpers.parseMediaPlaylist(playlistUrl, text)
    }

    private inner class TransferGate(
        private val directory: File,
        private val automatic: Boolean,
    ) {
        fun checkNetwork() = transferGuard.requireNetwork(automatic)

        fun checkSpace(additionalBytes: Long = 0L) = transferGuard.requireSpace(directory, additionalBytes)

        fun <T> write(additionalBytes: Long, block: () -> T): T = synchronized(diskWriteLock) {
            OfflineTransferPolicy.writeWithReserve({ directory.usableSpace }, additionalBytes, block)
        }

        fun writeAtomically(file: File, data: ByteArray) {
            checkNetwork()
            write(data.size.toLong()) {
                val temporary = File(file.parentFile, "${file.name}.part")
                try {
                    java.io.FileOutputStream(temporary).use { out ->
                        out.write(data)
                        out.fd.sync()
                    }
                    if (!temporary.renameTo(file)) throw IOException("Could not save download segment")
                } finally {
                    temporary.delete()
                }
            }
        }

        fun readBytes(input: InputStream, limit: Long): ByteArray {
            val buffer = ByteArray(64 * 1024)
            val out = ByteArrayOutputStream()
            while (true) {
                checkNetwork()
                val read = input.read(buffer)
                if (read == -1) break
                if (out.size().toLong() + read > limit) throw IOException("Unexpected response length")
                checkSpace(out.size().toLong() + read)
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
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
