package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import logcat.LogPriority
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Manages XianStream's persistent Media3 LRU disk cache, dedicated high-concurrency
 * OkHttp pool (bypassing the default 5-per-host bottleneck), and background
 * next-episode pre-buffering.
 */
@OptIn(UnstableApi::class)
@Inject
@SingleIn(AppScope::class)
class VideoCacheManager(
    private val context: Context,
    private val networkHelper: NetworkHelper,
    private val preferences: VideoOptimizationPreferences,
    private val transferGuard: OfflineTransferGuard,
) {
    private val prebufferScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activePrebufferJob = AtomicReference<Job?>(null)

    /**
     * Dedicated OkHttpClient tuned for IDM-style parallel video streaming:
     * - Up to 16 simultaneous sockets per CDN host (vs OkHttp's default 5)
     * - Persistent keep-alive connection pool to eliminate TLS/TCP handshake stalls
     * - Aggressive retry on transient mobile/Wi-Fi drops
     */
    val videoOkHttpClient: OkHttpClient by lazy {
        val dispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        }
        networkHelper.client.newBuilder()
            .dispatcher(dispatcher)
            .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .fastFallback(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    val simpleCache: SimpleCache by lazy {
        val cacheDir = File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val maxBytes = preferences.diskCacheSizeMb.get().coerceIn(256, 8192).toLong() * 1024L * 1024L
        val evictor = LeastRecentlyUsedCacheEvictor(maxBytes)
        val dbProvider = StandaloneDatabaseProvider(context)
        SimpleCache(cacheDir, evictor, dbProvider)
    }

    fun getCacheSizeBytes(): Long = simpleCache.cacheSpace

    fun clearCache() {
        runCatching {
            simpleCache.keys.toList().forEach { key ->
                simpleCache.removeResource(key)
            }
        }.onFailure {
            logcat(LogPriority.ERROR, it) { "Failed to clear XianStream video cache" }
        }
    }

    /**
     * Pre-warms the first [prebufferBytes] of the next episode (or initial HLS segments)
     * into [simpleCache] so switching to the next episode starts instantly with 0 ms buffering.
     */
    fun prebufferNextEpisode(video: Video, prebufferBytes: Long = DEFAULT_NEXT_EP_PREBUFFER_BYTES) {
        if (!preferences.nextEpisodePrebuffer.get() || !mayPrebuffer()) return
        val url = video.videoUrl ?: video.url
        if (url.startsWith("content://") || url.startsWith("file://")) return

        val newJob = prebufferScope.launch {
            runCatching {
                if (url.contains(".m3u8", ignoreCase = true)) {
                    val prefetcher = HlsSegmentPrefetcher(
                        okHttpClient = videoOkHttpClient,
                        cache = simpleCache,
                        parallelConnections = preferences.idmParallelConnections.get().coerceIn(2, 8),
                        mayPrefetch = ::mayPrebuffer,
                        mayCacheBytes = { bytes ->
                            OfflineTransferPolicy.storageBlock(context.cacheDir.usableSpace, bytes) ==
                                null
                        },
                    )
                    try {
                        prefetcher.prefetchInitialSegments(
                            playlistUrl = url,
                            headers = video.headers,
                            segmentCount = 6,
                        )
                    } finally {
                        prefetcher.release()
                    }
                } else {
                    // Range pre-warm first N megabytes directly into SimpleCache
                    val chunkSize = 1024 * 1024L
                    var offset = 0L
                    while (offset < prebufferBytes && mayPrebuffer()) {
                        val end = (offset + chunkSize - 1).coerceAtMost(prebufferBytes - 1)
                        val reqBuilder = Request.Builder()
                            .url(url)
                            .header("Range", "bytes=$offset-$end")
                        video.headers?.forEach { (k, v) ->
                            if (!k.equals("Range", ignoreCase = true)) {
                                reqBuilder.header(k, v)
                            }
                        }
                        videoOkHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            if (resp.code != 206) return@launch
                            val bytes =
                                readGuardedPrefetch(
                                    input = resp.body.byteStream(),
                                    mayRead = throttledGuard(guard = ::mayPrebuffer),
                                    maxBytes = chunkSize.toInt(),
                                    expectedBytes = resp.body.contentLength(),
                                )
                                    ?: return@launch
                            if (bytes.isEmpty() || !mayPrebuffer()) return@launch
                            transferGuard.requireSpace(context.cacheDir, bytes.size.toLong())
                            writeChunkToCache(url, offset, bytes)
                            if (bytes.size < chunkSize) return@launch
                        }
                        offset += chunkSize
                    }
                }
            }.onFailure {
                logcat(LogPriority.WARN, it) { "Next-episode prebuffer skipped for $url" }
            }
        }
        activePrebufferJob.getAndSet(newJob)?.cancel()
    }

    private fun mayPrebuffer(): Boolean = transferGuard.networkBlock(automatic = true) == null &&
        OfflineTransferPolicy.storageBlock(context.cacheDir.usableSpace) == null

    internal fun writeChunkToCache(cacheKey: String, position: Long, data: ByteArray) {
        if (data.isEmpty()) return
        runCatching {
            val sink = androidx.media3.datasource.cache.CacheDataSink.Factory()
                .setCache(simpleCache)
                .setFragmentSize(2 * 1024 * 1024L)
                .createDataSink()
            val spec = androidx.media3.datasource.DataSpec.Builder()
                .setUri(cacheKey)
                .setKey(cacheKey)
                .setPosition(position)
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

    companion object {
        private const val CACHE_DIR_NAME = "xianstream_video_cache"
        private const val DEFAULT_NEXT_EP_PREBUFFER_BYTES = 6L * 1024L * 1024L // 6 MB (1 Mbps friendly)
    }
}
