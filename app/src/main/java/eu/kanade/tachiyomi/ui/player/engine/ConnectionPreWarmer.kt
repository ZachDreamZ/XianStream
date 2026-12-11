package eu.kanade.tachiyomi.ui.player.engine

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Eliminates cold-start latency before ExoPlayer even opens a stream:
 * 1. Pre-resolves DNS & warms TLS 1.3 / HTTP/2 sockets into the OkHttp connection pool.
 * 2. Caches resolved episode [Video] lists in memory (TTL 5 min) so switching/re-opening
 *    episodes skips redundant network scraping completely (0 ms resolution).
 */
@Inject
@SingleIn(AppScope::class)
class ConnectionPreWarmer(
    private val cacheManager: VideoCacheManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmedHosts = ConcurrentHashMap<String, Long>()
    private val videoListCache = ConcurrentHashMap<Long, CachedVideos>()

    fun prewarmUrl(url: String) {
        val httpUrl = url.toHttpUrlOrNull() ?: return
        val host = httpUrl.host
        val now = System.currentTimeMillis()
        if (warmedHosts.size >= MAX_WARMED_HOSTS) {
            warmedHosts.entries.removeIf { now - it.value >= HOST_WARM_TTL_MS }
            if (warmedHosts.size >= MAX_WARMED_HOSTS) warmedHosts.clear()
        }
        val lastWarmed = warmedHosts[host] ?: 0L
        if (now - lastWarmed < HOST_WARM_TTL_MS) return
        warmedHosts[host] = now

        scope.launch {
            runCatching {
                // 1. Prime OS & JVM DNS cache
                InetAddress.getAllByName(host)
                // 2. Establish warm TLS 1.3 + HTTP/2 keep-alive socket in VideoCacheManager pool
                val req = Request.Builder()
                    .url("${httpUrl.scheme}://$host/")
                    .head()
                    .build()
                cacheManager.videoOkHttpClient.newCall(req).execute().close()
            }
        }
    }

    fun getCachedVideos(episodeId: Long): List<Video>? {
        val entry = videoListCache[episodeId] ?: return null
        if (System.currentTimeMillis() - entry.timestampMs > VIDEO_CACHE_TTL_MS) {
            videoListCache.remove(episodeId)
            return null
        }
        return entry.videos
    }

    fun putCachedVideos(episodeId: Long, videos: List<Video>) {
        if (videos.isEmpty()) return
        val now = System.currentTimeMillis()
        if (videoListCache.size >= MAX_CACHED_EPISODES) {
            videoListCache.entries.removeIf { now - it.value.timestampMs > VIDEO_CACHE_TTL_MS }
            if (videoListCache.size >= MAX_CACHED_EPISODES) {
                val oldestKey = videoListCache.entries.minByOrNull { it.value.timestampMs }?.key
                if (oldestKey != null) videoListCache.remove(oldestKey)
            }
        }
        videoListCache[episodeId] = CachedVideos(videos, now)
        videos.firstOrNull()?.let { v ->
            prewarmUrl(v.videoUrl ?: v.url)
        }
    }

    private data class CachedVideos(
        val videos: List<Video>,
        val timestampMs: Long,
    )

    companion object {
        private const val HOST_WARM_TTL_MS = 3 * 60 * 1000L // 3 minutes
        private const val VIDEO_CACHE_TTL_MS = 5 * 60 * 1000L // 5 minutes
        private const val MAX_WARMED_HOSTS = 64
        private const val MAX_CACHED_EPISODES = 32
    }
}
