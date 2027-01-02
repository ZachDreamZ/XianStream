package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.data.rsi.RsiEventType
import eu.kanade.tachiyomi.data.rsi.RsiSignalClient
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
import java.util.concurrent.TimeUnit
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
    private val nexus: NexusSources,
    private val rsiSignalClient: RsiSignalClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeJobs = ConcurrentHashMap<Long, Job>()
    private val episodeLocks = ConcurrentHashMap<Long, Mutex>()
    private val diskWriteLock = Any()
    private val episodeQueueSemaphore = Semaphore(MAX_CONCURRENT_EPISODES)

    // All episodes share a connection budget: one slow CDN must not saturate the link.
    private val hlsRequests = Semaphore(4)
    private val hlsClient by lazy {
        cacheManager.videoOkHttpClient.newBuilder()
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .build()
    }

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

    private fun mirrorStreams(url: String, gate: TransferGate): OkVideoMirror.Streams? {
        val id = OkVideoMirror.embedId(url) ?: return null
        return try {
            val (_, html) = fetchHlsPlaylist(url, null, gate)
            OkVideoMirror.parse(html, id)
        } catch (_: IOException) {
            null
        }
    }

    suspend fun availableQualities(videos: List<Video>): List<Int> = coroutineScope {
        val explicit = videos.filterNot { WebViewStreamSniffer.isLikelyEmbedOrPageUrl(it) }
            .mapNotNull { OfflineDownloadHelpers.sourceQuality(it.quality) }
        val adaptive = videos.distinctBy { it.videoUrl ?: it.url }.filter {
            OkVideoMirror.embedId(it.videoUrl ?: it.url) != null ||
                it.quality.contains("HLS", ignoreCase = true) ||
                OfflineDownloadHelpers.isHlsPlaylist(it.videoUrl ?: it.url, null, byteArrayOf())
        }.take(4).map { video ->
            async(Dispatchers.IO) {
                try {
                    val gate = TransferGate(offlineRootDir, automatic = false)
                    val raw = video.videoUrl ?: video.url
                    val mirror = mirrorStreams(raw, gate)?.playlist
                    val (url, text) = fetchHlsPlaylist(mirror ?: raw, if (mirror == null) video.headers else null, gate)
                    OfflineDownloadHelpers.hlsQualities(url, text)
                } catch (_: IOException) {
                    emptyList()
                }
            }
        }.awaitAll().flatten()
        (explicit + adaptive).distinct().sortedDescending()
    }

    data class RecoveryEpisode(val sourceId: Long, val number: Float)

    @Synchronized
    fun startDownload(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        video: Video,
        fallbackVideos: List<Video> = emptyList(),
        automatic: Boolean = false,
        quality: Int? = null,
        recovery: RecoveryEpisode? = null,
    ) {
        if (activeJobs.containsKey(episodeId)) return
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

        val startedAtMs = System.currentTimeMillis()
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
                        quality = quality,
                        recovery = recovery,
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
        quality: Int? = null,
        recovery: RecoveryEpisode? = null,
    ): File = episodeLocks.computeIfAbsent(episodeId) { Mutex() }.withLock {
        downloadEpisodeLocked(episodeId, donghuaTitle, episodeName, videos, onProgress, automatic, quality, recovery)
    }

    private suspend fun downloadEpisodeLocked(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        videos: List<Video>,
        onProgress: (Int) -> Unit,
        automatic: Boolean,
        quality: Int?,
        recovery: RecoveryEpisode?,
    ): File {
        var searchPending = recovery != null && preferences.nexusRecovery.get() && !automatic
        if (videos.isEmpty() && !searchPending) {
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

        val startedAtMs = System.currentTimeMillis()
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
            // Prefer a resolvable mirror over WebView-only pages (including deleted embeds).
            val queue = videos.sortedBy {
                WebViewStreamSniffer.isLikelyEmbedOrPageUrl(it) && OkVideoMirror.embedId(it.videoUrl ?: it.url) == null
            }.toMutableList()
            while (queue.isNotEmpty() || searchPending) {
                currentCoroutineContext().ensureActive()
                gate.checkNetwork()
                if (queue.isEmpty()) {
                    searchPending = false
                    val target = recovery ?: break
                    queue += nexus.findFallbackMirrors(target.sourceId, donghuaTitle, episodeName, target.number)
                        .fallbackVideos().freshMirrors(videos, quality ?: 0)
                    currentCoroutineContext().ensureActive()
                    gate.checkNetwork()
                    if (queue.isEmpty()) break
                }
                val candidate = queue.removeAt(0)
                val sourceQuality = OfflineDownloadHelpers.sourceQuality(candidate.quality)
                if (quality != null && sourceQuality != null && sourceQuality != quality) continue
                val rawUrl = (candidate.videoUrl ?: candidate.url).trim()
                if (rawUrl.isBlank()) continue
                try {
                    val streams = mirrorStreams(rawUrl, gate)
                    val mirror = streams?.playlist
                    if (streams != null) {
                        try {
                            val (_, master) = fetchHlsPlaylist(streams.playlist, null, gate)
                            val file = streams.direct(master, quality)
                            if (file != null) {
                                outputFile = downloadSingleCandidate(
                                    episodeId, donghuaTitle, episodeName, file, null, quality, quality,
                                    epDir, onProgress, gate,
                                )
                                break
                            }
                        } catch (e: OfflineTransferPaused) {
                            throw e
                        } catch (_: IOException) {
                            // Fall back to the same quality on the adaptive stream.
                        }
                    }
                    var resolvedUrl = mirror ?: rawUrl
                    var resolvedHeaders = if (mirror == null) candidate.headers else null
                    if (mirror == null && WebViewStreamSniffer.isLikelyEmbedOrPageUrl(candidate)) {
                        val sniffed = WebViewStreamSniffer.sniffStream(context, rawUrl, candidate.headers)
                            ?: throw IOException("Mirror did not return playable media")
                        resolvedUrl = sniffed.streamUrl
                        resolvedHeaders = sniffed.headers ?: candidate.headers
                    }
                    // Download sidecar subtitles in parallel first (best-effort)
                    downloadSubtitles(epDir, candidate.subtitleTracks, resolvedHeaders, gate)
                    outputFile = downloadSingleCandidate(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        url = resolvedUrl,
                        headers = resolvedHeaders,
                        quality = quality,
                        sourceQuality = sourceQuality,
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
            val elapsedSec = ((System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L) / 1000L).toInt()
            val sizeMb = (finalFile.length() / (1024L * 1024L)).toInt()
            rsiSignalClient.record(
                type = RsiEventType.DL_OK,
                props = mapOf(
                    "mb" to sizeMb,
                    "secs" to elapsedSec,
                    "hls" to finalFile.extension.equals("ts", ignoreCase = true),
                ),
            )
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
            val errMsg = e.message.orEmpty().lowercase()
            val cat = when {
                "integrity" in errMsg -> "integrity"
                "403" in errMsg || "404" in errMsg || "410" in errMsg || "http" in errMsg -> "http"
                e is IOException -> "io"
                else -> "other"
            }
            val httpCode = Regex("""\b(4\d\d|5\d\d)\b""").find(errMsg)?.groupValues?.getOrNull(1)?.toIntOrNull()
            rsiSignalClient.record(
                type = RsiEventType.DL_FAIL,
                props = buildMap {
                    put("cat", cat)
                    if (httpCode != null) put("http", httpCode)
                },
                flushImmediately = true,
            )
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
        quality: Int?,
        sourceQuality: Int?,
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
                quality = quality,
                sourceQuality = sourceQuality,
                headers = headers,
                epDir = epDir,
                onProgress = onProgress,
                gate = gate,
            )
        }
        probe.rejectionReason?.let { throw IOException(it) }
        if (quality != null && sourceQuality != quality) throw IOException("${quality}p is unavailable on this stream")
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
        quality: Int?,
        sourceQuality: Int?,
        headers: Headers?,
        epDir: File,
        onProgress: (Int) -> Unit,
        gate: TransferGate,
    ): File = coroutineScope {
        fun resolvePlan() = OfflineDownloadHelpers.resolveHls(playlistUrl, quality, sourceQuality) {
            fetchHlsPlaylist(it, headers, gate)
        }
        val plan = resolvePlan()
        val segments = plan.segments
        val connections = preferences.idmParallelConnections.get().coerceIn(2, 3)
        val downloadedCount = AtomicLong(0L)
        val downloadedBytes = AtomicLong(0L)
        val activeWorkers = AtomicInteger(0)
        val segmentDir = File(epDir, "segments").apply { mkdirs() }
        val identityFile = File(segmentDir, "identity")
        val identity = plan.checkpointIdentity()
        if (!identityFile.isFile || identityFile.readText() != identity) {
            segmentDir.listFiles()?.forEach {
                if (!it.delete()) throw IOException("Could not reset HLS checkpoint")
            }
            gate.writeAtomically(identityFile, identity.toByteArray())
        }
        val keyCache = ConcurrentHashMap<String, ByteArray>()
        val startMs = System.currentTimeMillis()

        suspend fun fetchInit(url: String?, name: String): File? = url?.let { initUrl ->
            val file = File(segmentDir, name)
            if (file.length() == 0L) {
                gate.writeAtomically(file, fetchUrlBytesWithRetry(initUrl, headers, gate))
            }
            file
        }

        val videoInit = fetchInit(plan.video.initSegmentUrl, "init.mp4")
        val audioInit = fetchInit(plan.audio?.initSegmentUrl, "audio-init.mp4")
        val segmentFiles = segments.indices.map { File(segmentDir, String.format(Locale.US, "%06d.seg", it)) }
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
            val pending = segmentFiles.indices.filter { segmentFiles[it].length() == 0L }
            downloadedCount.set((segments.size - pending.size).toLong())
            plan.downloadPending(pending, connections, ::resolvePlan) { idx, segment ->
                activeWorkers.incrementAndGet()
                try {
                    val rawData = fetchUrlBytesWithRetry(segment.url, headers, gate)
                    val decrypted = decryptSegmentIfNeeded(segment, rawData, headers, keyCache, gate)
                    gate.writeAtomically(segmentFiles[idx], decrypted)
                    downloadedBytes.addAndGet(decrypted.size.toLong())
                    downloadedCount.incrementAndGet()
                } finally {
                    activeWorkers.decrementAndGet()
                }
            }
        } finally {
            reporterJob.cancel()
        }

        val outExt = if (videoInit != null || plan.audio != null) "mp4" else "ts"
        val partFile = File(epDir, "episode.$outExt.part")
        val finalFile = File(epDir, "episode.$outExt")
        try {
            partFile.delete()
            val videoFiles = listOfNotNull(videoInit) + segmentFiles.take(plan.video.segments.size)
            val audioFiles = listOfNotNull(audioInit) + segmentFiles.drop(plan.video.segments.size)
            val mergeBytes = videoFiles.sumOf { it.length() } + audioFiles.sumOf { it.length() }
            if (plan.audio != null) {
                val mergeContext = currentCoroutineContext()
                gate.write(mergeBytes) {
                    OfflineTrackMuxer.merge(videoFiles, audioFiles, partFile) { mergeContext.ensureActive() }
                }
            } else {
                gate.checkSpace(mergeBytes)
                partFile.outputStream().buffered(256 * 1024).use { out ->
                    videoFiles.forEachIndexed { idx, file ->
                        currentCoroutineContext().ensureActive()
                        if (file.length() == 0L) throw IOException("Missing HLS segment $idx during merge")
                        gate.write(file.length()) { file.inputStream().use { it.copyTo(out) } }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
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
            keyCache[keyUri] ?: fetchUrlBytesWithRetry(keyUri, headers, gate, isKey = true).also { fetched ->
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
        val usedTokens = HashSet<String>()
        val planned = subtitles.mapIndexed { idx, sub ->
            val meta = TrackSelectorHelper.normalizeSubtitleMeta(sub.lang, fallbackIndex = idx + 1)
            val baseToken = when {
                meta.languageCode != null && meta.isAutoGenerated -> "${meta.languageCode}-auto"
                meta.languageCode != null -> meta.languageCode
                else -> meta.label.replace(Regex("[^a-zA-Z0-9_-]"), "").ifBlank { "sub${idx + 1}" }
            }
            var token = baseToken
            var suffix = 2
            while (!usedTokens.add(token.lowercase(Locale.US))) {
                token = "${baseToken}_$suffix"
                suffix += 1
            }
            sub to token
        }
        planned.map { (sub, safeLang) ->
            async {
                try {
                    gate.checkNetwork()
                    val ext = sub.url.substringBefore('?').substringAfterLast('.', "srt")
                        .lowercase()
                        .takeIf { it in OfflineDownloadHelpers.SUBTITLE_EXTENSIONS } ?: "srt"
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
        isKey: Boolean = false,
    ): ByteArray {
        val request = Request.Builder().url(url)
        headers?.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) request.header(k, v)
        }
        val resource = if (isKey) "key" else "segment"
        repeat(MAX_RETRIES) { attempt ->
            try {
                return hlsRequests.withPermit {
                    currentCoroutineContext().ensureActive()
                    gate.checkNetwork()
                    gate.checkSpace()
                    val call = hlsClient.newCall(request.build())
                    val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
                        if (cause != null) call.cancel()
                    }
                    try {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful) throw HlsHttpError(resp.code)
                            val limit = if (isKey) 16L else 64L * 1024L * 1024L
                            val data = gate.readBytes(resp.body.byteStream(), limit)
                            if (!isKey) OfflineDownloadHelpers.requireHlsMediaPayload(resp.header("Content-Type"), data)
                            data
                        }
                    } finally {
                        cancelHandle.dispose()
                    }
                }
            } catch (e: IOException) {
                if (e is OfflineTransferPaused) throw e
                currentCoroutineContext().ensureActive()
                val code = (e as? HlsHttpError)?.code
                if (attempt == MAX_RETRIES - 1 || code in listOf(401, 403, 404, 410)) {
                    val reason = if (code != null) "HTTP $code" else e.javaClass.simpleName
                    throw HlsFetchFailure("Failed to download HLS $resource ($reason)", e)
                }
                delay((if (code == 429) 3000L else 1000L) shl attempt)
            }
        }
        error("Unreachable")
    }

    private class HlsHttpError(val code: Int) : IOException("HTTP $code")

    private fun fetchHlsPlaylist(
        playlistUrl: String,
        headers: Headers?,
        gate: TransferGate,
    ): Pair<String, String> {
        gate.checkNetwork()
        val reqBuilder = Request.Builder().url(playlistUrl)
        headers?.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
        }
        return cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HLS playlist HTTP ${resp.code}")
            val text = gate.readBytes(resp.body.byteStream(), 4L * 1024L * 1024L).toString(Charsets.UTF_8)
            resp.request.url.toString() to text
        }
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
