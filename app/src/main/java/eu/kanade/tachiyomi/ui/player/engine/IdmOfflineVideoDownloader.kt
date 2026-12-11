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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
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

/**
 * IDM-Style Multi-Connection Offline Video Downloader for XianStream.
 *
 * Features:
 * - Splits direct MP4/MKV/WebM episodes into N parallel HTTP byte-range parts (default 8x)
 *   written directly into a pre-allocated RandomAccessFile for maximum throughput.
 * - Supports pause/resume and per-chunk retry on unstable mobile connections.
 * - Supports Lossless HLS (`.m3u8`) offline saving: locks onto the highest-BANDWIDTH variant,
 *   downloads all segments in parallel, and merges them into a local `.ts` stream.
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
            ?.firstOrNull { it.isFile && it.extension.lowercase() in VIDEO_EXTENSIONS && !it.name.endsWith(".part") }
            ?: return null

        val subtitles = epDir.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in SUBTITLE_EXTENSIONS }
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

    fun isDownloaded(episodeId: Long): Boolean = getDownloadedVideo(episodeId) != null

    fun startDownload(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        video: Video,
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
                    val url = video.videoUrl ?: video.url
                    val epDir = File(offlineRootDir, "ep_$episodeId").apply { mkdirs() }

                    // Download sidecar subtitles in parallel first
                    downloadSubtitles(epDir, video.subtitleTracks, video.headers)

                    val outputFile = if (url.contains(".m3u8", ignoreCase = true)) {
                        downloadHlsOffline(episodeId, donghuaTitle, episodeName, url, video.headers, epDir)
                    } else {
                        downloadDirectIdmOffline(episodeId, donghuaTitle, episodeName, url, video.headers, epDir)
                    }

                    updateTask(
                        OfflineDownloadTask(
                            episodeId = episodeId,
                            donghuaTitle = donghuaTitle,
                            episodeName = episodeName,
                            status = OfflineDownloadStatus.COMPLETED,
                            downloadedBytes = outputFile.length(),
                            totalBytes = outputFile.length(),
                            localFilePath = outputFile.toURI().toString(),
                        ),
                    )
                } catch (_: CancellationException) {
                    _tasks.update { map ->
                        val current = map[episodeId] ?: return@update map
                        map +
                            (
                                episodeId to
                                    current.copy(
                                        status = OfflineDownloadStatus.PAUSED,
                                        speedBytesPerSec = 0L,
                                        activeConnections = 0,
                                    )
                                )
                    }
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
                } finally {
                    activeJobs.remove(episodeId)
                }
            }
        }
        activeJobs[episodeId] = job
    }

    fun pauseDownload(episodeId: Long) {
        activeJobs.remove(episodeId)?.cancel()
    }

    fun deleteDownload(episodeId: Long) {
        activeJobs.remove(episodeId)?.cancel()
        File(offlineRootDir, "ep_$episodeId").deleteRecursively()
        _tasks.update { it - episodeId }
    }

    fun pauseAll() {
        activeJobs.values.forEach { it.cancel() }
        activeJobs.clear()
    }

    fun clearAllDownloads() {
        pauseAll()
        offlineRootDir.listFiles()?.forEach { it.deleteRecursively() }
        _tasks.value = emptyMap()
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
                    it.isFile && it.extension.lowercase() in VIDEO_EXTENSIONS && !it.name.endsWith(".part")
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
    ): File = coroutineScope {
        val ext = url.substringBefore('?').substringAfterLast('.', "mp4")
            .lowercase()
            .takeIf { it in VIDEO_EXTENSIONS } ?: "mp4"
        val partFile = File(epDir, "episode.$ext.part")
        val finalFile = File(epDir, "episode.$ext")

        val totalSize = probeContentLength(url, headers)
        val connections = preferences.idmParallelConnections.get().coerceIn(2, 16)
        val chunkSize = preferences.idmChunkSizeKb.get().coerceIn(512, 4096).toLong() * 1024L

        if (totalSize == null || totalSize <= chunkSize) {
            // Single-stream fallback for servers without byte-range support
            return@coroutineScope downloadSingleStream(
                episodeId,
                donghuaTitle,
                episodeName,
                url,
                headers,
                partFile,
                finalFile,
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
        val activeWorkers = java.util.concurrent.atomic.AtomicInteger(0)
        val semaphore = Semaphore(connections)
        val raf = RandomAccessFile(partFile, "rw")
        try {
            if (raf.length() != totalSize) raf.setLength(totalSize)
        } catch (t: Throwable) {
            runCatching { raf.close() }
            throw t
        }
        val fileChannel = raf.channel

        // Live throughput, peak speed, and ETA reporter loop
        val reporterJob = launch {
            var lastBytes = alreadyBytes
            var peakSpeed = 0L
            while (true) {
                delay(500L)
                val nowBytes = downloadedCounter.get()
                val speed = ((nowBytes - lastBytes) * 2L).coerceAtLeast(0L)
                if (speed > peakSpeed) peakSpeed = speed
                lastBytes = nowBytes
                updateTask(
                    OfflineDownloadTask(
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
                    ),
                )
            }
        }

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
                            // POSIX pwrite via FileChannel is thread-safe for disjoint byte ranges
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
        } finally {
            reporterJob.cancel()
            runCatching { fileChannel.close() }
            runCatching { raf.close() }
        }
        doneChunksFile.delete()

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
    ): File = coroutineScope {
        val segments = resolveHighestQualityHlsSegments(playlistUrl, headers)
        if (segments.isEmpty()) throw IOException("No HLS segments found for offline download")

        val connections = preferences.idmParallelConnections.get().coerceIn(2, 16)
        val semaphore = Semaphore(connections)
        val downloadedCount = AtomicLong(0L)
        val downloadedBytes = AtomicLong(0L)
        val activeWorkers = java.util.concurrent.atomic.AtomicInteger(0)
        val segmentDir = File(epDir, "segments").apply { mkdirs() }

        val reporterJob = launch {
            var lastBytes = 0L
            while (true) {
                delay(500L)
                val nowBytes = downloadedBytes.get()
                val speed = (nowBytes - lastBytes) * 2L
                lastBytes = nowBytes
                updateTask(
                    OfflineDownloadTask(
                        episodeId = episodeId,
                        donghuaTitle = donghuaTitle,
                        episodeName = episodeName,
                        status = OfflineDownloadStatus.DOWNLOADING,
                        downloadedBytes = downloadedCount.get(),
                        totalBytes = segments.size.toLong(),
                        speedBytesPerSec = speed.coerceAtLeast(0L),
                        activeConnections = activeWorkers.get(),
                    ),
                )
            }
        }

        try {
            segments.mapIndexed { idx, segUrl ->
                async {
                    val segFile = File(segmentDir, String.format(Locale.US, "%06d.ts", idx))
                    if (segFile.exists() && segFile.length() > 0L) {
                        downloadedCount.incrementAndGet()
                        return@async
                    }
                    semaphore.withPermit {
                        activeWorkers.incrementAndGet()
                        try {
                            val data = fetchUrlBytesWithRetry(segUrl, headers)
                            segFile.writeBytes(data)
                            downloadedBytes.addAndGet(data.size.toLong())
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

        // Merge segments sequentially into a single playable .ts file
        val mergedFile = File(epDir, "episode.ts")
        mergedFile.outputStream().buffered(256 * 1024).use { out ->
            for (idx in segments.indices) {
                val segFile = File(segmentDir, String.format(Locale.US, "%06d.ts", idx))
                if (segFile.exists()) {
                    segFile.inputStream().use { it.copyTo(out) }
                }
            }
        }
        segmentDir.deleteRecursively()
        mergedFile
    }

    private suspend fun downloadSingleStream(
        episodeId: Long,
        donghuaTitle: String,
        episodeName: String,
        url: String,
        headers: Headers?,
        partFile: File,
        finalFile: File,
    ): File {
        val reqBuilder = Request.Builder().url(url)
        headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
        val call = cacheManager.videoOkHttpClient.newCall(reqBuilder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                val total = resp.body.contentLength().coerceAtLeast(0L)
                var downloaded = 0L
                var lastReportMs = 0L
                val buffer = ByteArray(64 * 1024)
                partFile.outputStream().use { out ->
                    resp.body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 250L) {
                                lastReportMs = now
                                updateTask(
                                    OfflineDownloadTask(
                                        episodeId = episodeId,
                                        donghuaTitle = donghuaTitle,
                                        episodeName = episodeName,
                                        status = OfflineDownloadStatus.DOWNLOADING,
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        activeConnections = 1,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
            currentCoroutineContext().ensureActive()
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
                        .takeIf { it in SUBTITLE_EXTENSIONS } ?: "srt"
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

    private fun probeContentLength(url: String, headers: Headers?): Long? {
        return runCatching {
            val reqBuilder = Request.Builder().url(url).header("Range", "bytes=0-0")
            headers?.forEach { (k, v) ->
                if (!k.equals("Range", ignoreCase = true)) reqBuilder.header(k, v)
            }
            cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code != 206) return@use null
                resp.header("Content-Range")?.substringAfter('/', "")?.toLongOrNull()
            }
        }.getOrNull()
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
                        val expectedLen = end - start + 1L
                        val isBounded200 = resp.code == 200 && start == 0L &&
                            resp.body.contentLength() in 1L..expectedLen
                        if (resp.code == 206 || isBounded200) {
                            return resp.body.bytes()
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
                headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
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

    private fun resolveHighestQualityHlsSegments(
        playlistUrl: String,
        headers: Headers?,
        depth: Int = 0,
    ): List<String> {
        if (depth >= 3) return emptyList()
        val reqBuilder = Request.Builder().url(playlistUrl)
        headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
        val text = cacheManager.videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (resp.isSuccessful) resp.body.string() else return emptyList()
        }
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            var bestBw = -1L
            var bestUrl: String? = null
            for (i in lines.indices) {
                if (lines[i].startsWith("#EXT-X-STREAM-INF")) {
                    val bw = BANDWIDTH_REGEX.find(lines[i])?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val next = lines.getOrNull(i + 1)
                    if (next != null && !next.startsWith("#") && bw >= bestBw) {
                        bestBw = bw
                        bestUrl = resolveRelative(playlistUrl, next)
                    }
                }
            }
            return bestUrl?.let { resolveHighestQualityHlsSegments(it, headers, depth + 1) }.orEmpty()
        }
        return lines.filterNot { it.startsWith("#") }.mapNotNull { resolveRelative(playlistUrl, it) }
    }

    private fun resolveRelative(base: String, rel: String): String? {
        if (rel.startsWith("http://") || rel.startsWith("https://")) return rel
        return base.toHttpUrlOrNull()?.resolve(rel)?.toString()
    }

    private fun updateTask(task: OfflineDownloadTask) {
        _tasks.update { it + (task.episodeId to task) }
    }

    companion object {
        private const val OFFLINE_DIR_NAME = "xianstream_offline_episodes"
        private const val MAX_RETRIES = 4
        private const val MAX_CONCURRENT_EPISODES = 2
        private val BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""")
        private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "m4v", "ts", "avi")
        private val SUBTITLE_EXTENSIONS = setOf("srt", "vtt", "ass", "ssa")
    }
}
