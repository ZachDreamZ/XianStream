package eu.kanade.tachiyomi.ui.player.engine

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

internal class HlsFetchFailure(message: String, cause: IOException) : IOException(message, cause)

internal val HlsDownloadPlan.segments: List<HlsSegment>
    get() = video.segments + audio?.segments.orEmpty()

// Dailymotion rotates the edge host and /sec2(...)/ signature on every resolution.
// Keep the actual asset, rendition, revision, segment and query in the checkpoint.
private val signedFragment = Regex("""^/sec2\([^/]+\)(/video/fmp4/[0-9]+/[^/]+/[0-9]+/(?:init\.mp4|[0-9]+\.m4s))$""")

private fun checkpointUrl(raw: String?): String {
    val url = raw?.toHttpUrlOrNull() ?: return raw.orEmpty()
    if (!url.isHttps || !url.host.endsWith(".dmcdn.net") || url.port != 443) return raw
    val path = signedFragment.matchEntire(url.encodedPath)?.groupValues?.get(1) ?: return raw
    return url.newBuilder().host("dmcdn.net").encodedPath(path).build().toString()
}

internal fun HlsDownloadPlan.checkpointIdentity(): String {
    val tracks = if (audio == null) {
        checkpointUrl(video.initSegmentUrl)
    } else {
        listOf(checkpointUrl(video.initSegmentUrl), video.segments.size, checkpointUrl(audio.initSegmentUrl))
            .joinToString("\n")
    }
    return OfflineTransferPolicy.checkpointIdentity(
        tracks,
        segments.joinToString("\n") { segment ->
            val key = segment.key
            val url = checkpointUrl(segment.url)
            "$url ${segment.sequenceNumber} ${key?.method} ${key?.uri} ${key?.iv?.contentToString()}"
        },
    )
}

// Finish healthy requests before refreshing expired links. Limit the number of
// failed requests during an outage; storage errors, pauses and cancellation propagate.
internal suspend fun HlsDownloadPlan.downloadPending(
    pending: List<Int>,
    connections: Int,
    refresh: () -> HlsDownloadPlan,
    transfer: suspend (Int, HlsSegment) -> Unit,
) = coroutineScope {
    if (pending.isEmpty()) return@coroutineScope
    val initial = segments
    val next = AtomicInteger()
    val failures = AtomicInteger()
    val gaps = List(minOf(connections, pending.size)) {
        async {
            val missed = mutableListOf<Int>()
            while (failures.get() < connections) {
                currentCoroutineContext().ensureActive()
                val index = pending.getOrNull(next.getAndIncrement()) ?: break
                try {
                    transfer(index, initial[index])
                } catch (_: HlsFetchFailure) {
                    missed.add(index)
                    failures.incrementAndGet()
                }
            }
            missed
        }
    }.awaitAll().flatten()
    if (gaps.isEmpty()) return@coroutineScope

    currentCoroutineContext().ensureActive()
    val renewed = refresh()
    if (renewed.checkpointIdentity() != checkpointIdentity()) {
        throw IOException("HLS stream changed during download. Retry the episode.")
    }
    val fresh = renewed.segments
    for (index in gaps + pending.drop(next.get())) {
        currentCoroutineContext().ensureActive()
        transfer(index, fresh[index])
    }
}
