package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import logcat.LogPriority
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * IDM-style parallel HLS (`.m3u8`) segment prefetcher.
 *
 * When a donghua source serves HLS streams instead of single MP4/MKV files:
 * 1. Resolves the master playlist and locks onto the highest-BANDWIDTH variant (zero quality loss).
 * 2. Downloads upcoming `.ts` / `.m4s` segments across [parallelConnections] concurrent HTTP sockets
 *    directly into Media3's shared [SimpleCache].
 * 3. When ExoPlayer advances to the next segment, it reads straight from local disk cache at
 *    SSD/UFS speed — eliminating mid-episode stalls even on slow or fluctuating connections.
 */
@OptIn(UnstableApi::class)
class HlsSegmentPrefetcher(
    private val okHttpClient: OkHttpClient,
    private val cache: SimpleCache,
    private val parallelConnections: Int = 8,
    private val telemetryFlow: MutableStateFlow<IdmStreamTelemetry>? = null,
    private val mayPrefetch: (() -> Boolean)? = null,
    private val mayCacheBytes: ((Long) -> Boolean)? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefetchedUrls = ConcurrentHashMap.newKeySet<String>()
    private val activeDownloads = AtomicInteger(0)
    private val bytesDownloadedWindow = AtomicLong(0L)
    private val lastSampleMs = AtomicLong(System.currentTimeMillis())
    private var activeJob: Job? = null

    fun startPrefetching(
        playlistUrl: String,
        headers: Headers? = null,
        maxSegmentsAhead: Int = 18,
        startPositionMs: Long = 0L,
    ) {
        activeJob?.cancel()
        activeJob = scope.launch {
            runCatching {
                val segmentUrls = resolveMediaSegments(
                    playlistUrl = playlistUrl,
                    headers = headers,
                    startPositionMs = startPositionMs.coerceAtLeast(0L),
                )
                if (segmentUrls.isEmpty()) return@launch
                downloadSegmentsInParallel(
                    segmentUrls = segmentUrls.take(maxSegmentsAhead),
                    headers = headers,
                )
            }.onFailure {
                logcat(LogPriority.WARN, it) { "HLS parallel prefetcher stopped for $playlistUrl" }
            }
        }
    }

    suspend fun prefetchInitialSegments(
        playlistUrl: String,
        headers: Headers? = null,
        segmentCount: Int = 6,
    ) {
        val segmentUrls = resolveMediaSegments(playlistUrl, headers)
        if (segmentUrls.isEmpty()) return
        downloadSegmentsInParallel(
            segmentUrls = segmentUrls.take(segmentCount),
            headers = headers,
        )
    }

    fun release() {
        activeJob?.cancel()
        scope.cancel()
        prefetchedUrls.clear()
    }

    private fun resolveMediaSegments(
        playlistUrl: String,
        headers: Headers?,
        depth: Int = 0,
        startPositionMs: Long = 0L,
    ): List<String> {
        if (mayPrefetch?.invoke() == false || depth >= MAX_PLAYLIST_DEPTH) return emptyList()
        val content = fetchText(playlistUrl, headers) ?: return emptyList()
        val lines = content.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

        // If master playlist, pick the highest-BANDWIDTH variant to guarantee lossless quality
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF") }) {
            var bestBandwidth = -1L
            var bestVariantUrl: String? = null
            for (i in lines.indices) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-STREAM-INF")) {
                    val bw = BANDWIDTH_REGEX.find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val nextLine = lines.getOrNull(i + 1)
                    if (nextLine != null && !nextLine.startsWith("#") && bw >= bestBandwidth) {
                        bestBandwidth = bw
                        bestVariantUrl = resolveRelativeUrl(playlistUrl, nextLine)
                    }
                }
            }
            val variantUrl = bestVariantUrl ?: return emptyList()
            return resolveMediaSegments(variantUrl, headers, depth + 1, startPositionMs)
        }

        // Media playlist: skip segments that end before startPositionMs when EXTINF durations are present
        val segments = ArrayList<String>()
        var elapsedSec = 0.0
        var pendingDurationSec: Double? = null
        for (line in lines) {
            if (line.startsWith("#EXTINF:")) {
                pendingDurationSec = EXTINF_REGEX.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
                continue
            }
            if (line.startsWith("#")) continue
            val durationSec = pendingDurationSec
            pendingDurationSec = null
            val include = if (startPositionMs > 0L && durationSec != null) {
                val endMs = ((elapsedSec + durationSec) * 1000.0).toLong()
                elapsedSec += durationSec
                endMs > startPositionMs
            } else {
                true
            }
            if (include) {
                resolveRelativeUrl(playlistUrl, line)?.let(segments::add)
            }
        }
        return segments
    }

    private suspend fun downloadSegmentsInParallel(
        segmentUrls: List<String>,
        headers: Headers?,
    ) {
        val semaphore = Semaphore(parallelConnections.coerceIn(2, 16))
        lastSampleMs.set(System.currentTimeMillis())
        bytesDownloadedWindow.set(0L)

        segmentUrls.map { segUrl ->
            scope.async {
                if (!prefetchedUrls.add(segUrl)) return@async
                if (cache.isCached(segUrl, 0L, 1L)) return@async

                semaphore.withPermit {
                    if (mayPrefetch?.invoke() == false) {
                        prefetchedUrls.remove(segUrl)
                        return@withPermit
                    }
                    activeDownloads.incrementAndGet()
                    try {
                        val reqBuilder = Request.Builder().url(segUrl)
                        headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
                        okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            if (!resp.isSuccessful) return@use
                            val predicate = mayPrefetch
                            val bytes = if (predicate == null) {
                                resp.body.bytes()
                            } else {
                                readGuardedPrefetch(
                                    input = resp.body.byteStream(),
                                    mayRead = throttledGuard(guard = predicate),
                                    maxBytes = 32 * 1024 * 1024,
                                    expectedBytes = resp.body.contentLength(),
                                )
                                    ?: return@use
                            }
                            if (bytes.isNotEmpty() && mayPrefetch?.invoke() != false &&
                                mayCacheBytes?.invoke(bytes.size.toLong()) != false
                            ) {
                                writeToSimpleCache(segUrl, bytes)
                                bytesDownloadedWindow.addAndGet(bytes.size.toLong())
                                updateTelemetry()
                            }
                        }
                    } catch (e: CancellationException) {
                        prefetchedUrls.remove(segUrl)
                        throw e
                    } catch (_: Throwable) {
                        prefetchedUrls.remove(segUrl)
                    } finally {
                        activeDownloads.decrementAndGet()
                        updateTelemetry()
                    }
                }
            }
        }.awaitAll()
    }

    private fun writeToSimpleCache(url: String, data: ByteArray) {
        runCatching {
            val sink = CacheDataSink.Factory()
                .setCache(cache)
                .setFragmentSize(2 * 1024 * 1024L)
                .createDataSink()
            val spec = DataSpec.Builder()
                .setUri(url)
                .setKey(url)
                .setPosition(0L)
                .setLength(data.size.toLong())
                .build()
            sink.open(spec)
            try {
                sink.write(data, 0, data.size)
            } finally {
                runCatching { sink.close() }
            }
        }
    }

    private fun fetchText(url: String, headers: Headers?): String? {
        return runCatching {
            val reqBuilder = Request.Builder().url(url)
            headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val predicate = mayPrefetch
                if (predicate == null) {
                    resp.body.string()
                } else {
                    readGuardedPrefetch(
                        input = resp.body.byteStream(),
                        mayRead = throttledGuard(guard = predicate),
                        maxBytes = 2 * 1024 * 1024,
                        expectedBytes = resp.body.contentLength(),
                    )?.decodeToString()
                }
            }
        }.getOrNull()
    }

    private fun resolveRelativeUrl(baseUrl: String, relative: String): String? {
        if (relative.startsWith("http://") || relative.startsWith("https://")) return relative
        return baseUrl.toHttpUrlOrNull()?.resolve(relative)?.toString()
    }

    private fun updateTelemetry() {
        val flow = telemetryFlow ?: return
        val now = System.currentTimeMillis()
        val prev = lastSampleMs.get()
        val elapsed = (now - prev).coerceAtLeast(1L)
        val speed = if (elapsed >= 400L && lastSampleMs.compareAndSet(prev, now)) {
            val bytes = bytesDownloadedWindow.getAndSet(0L)
            (bytes * 1000L) / elapsed
        } else {
            flow.value.speedBytesPerSec
        }
        flow.value = IdmStreamTelemetry(
            activeConnections = activeDownloads.get(),
            maxConnections = parallelConnections,
            speedBytesPerSec = speed,
            bufferedAheadBytes = cache.cacheSpace,
            isIdmActive = true,
            modeLabel = "IDM ${parallelConnections}x HLS",
        )
    }

    companion object {
        private const val MAX_PLAYLIST_DEPTH = 3
        private val BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""")
        private val EXTINF_REGEX = Regex("""#EXTINF:([\d.]+)""")
    }
}
