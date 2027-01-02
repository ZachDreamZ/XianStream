package eu.kanade.tachiyomi.ui.player.engine

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.VideoSource
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.domain.source.service.SourceManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.TimeSource

data class NexusEdition(val source: VideoSource, val manga: SManga)

// Different providers can require different Referers for the same CDN URL.
internal val Video.streamKey get() = (videoUrl ?: url) to headers

// Try playable streams before asking a WebView to resolve a page. The sort is stable
// so provider health and quality ordering are preserved within each group.
internal fun List<NexusMatch>.fallbackVideos(): List<Video> = flatMap { it.videos }
    .freshMirrors(emptyList())

private val dailyMotion =
    Regex("""^https?://(?:(?:www\.)?dailymotion\.com/(?:embed/)?video/|dai\.ly/)([a-zA-Z0-9]+)(?:[/?#_].*)?$""")

internal val Video.providerId get() = dailyMotion.matchEntire(url)?.groupValues?.get(1)

internal fun List<Video>.freshMirrors(existing: List<Video>, preferred: Int = 0): List<Video> {
    val streams = existing.mapTo(mutableSetOf()) { it.streamKey }
    val providers = existing.mapNotNullTo(mutableSetOf()) { it.providerId }
    return sortedWith(
        compareBy<Video> { WebViewStreamSniffer.isLikelyEmbedOrPageUrl(it) }
            .thenByDescending { preferred > 0 && TrackSelectorHelper.parseQualityHeight(it.quality) == preferred },
    ).filter { video ->
        video.providerId !in providers && streams.add(video.streamKey)
    }.distinctBy { video ->
        video.providerId?.let { it to TrackSelectorHelper.parseQualityHeight(video.quality) } ?: video.streamKey
    }
}

internal val Video.nexusSourceName: String
    get() = quality.substringAfter('[').substringBefore(']')

data class NexusMatch(
    val sourceName: String,
    val episodeName: String,
    val videos: List<Video>,
    val elapsedMs: Long,
) {
    fun score(health: Int): Int {
        val quality = TrackSelectorHelper.parseQualityHeight(videos.first().quality).coerceIn(0, 2160)
        return quality + health * 300 - (elapsedMs / 10).coerceAtMost(800).toInt()
    }
}

@Inject
@SingleIn(AppScope::class)
class NexusSources(manager: SourceManager, preferences: SourcePreferences) {
    val enabled = combine(
        manager.sources,
        preferences.enabledLanguages.changes(),
        preferences.disabledSources.changes(),
        preferences.pinnedSources.changes(),
    ) { sources, languages, hidden, pins ->
        sources.filterIsInstance<VideoSource>()
            .filter { it.lang in languages && it.id.toString() !in hidden }
            .sortedWith(compareBy({ it.id.toString() !in pins }, { it.name }))
    }

    private val health = ConcurrentHashMap<String, Int>()

    fun recordPlayback(quality: String, success: Boolean) {
        if (!quality.startsWith("[")) return
        val source = quality.substringAfter('[').substringBefore(']')
        health.compute(source) { _, score -> ((score ?: 0) + if (success) 1 else -2).coerceIn(-3, 3) }
    }

    suspend fun editions(currentSourceId: Long, title: String): List<NexusEdition> =
        search(currentSourceId, title) { edition, _ -> edition }

    suspend fun findFallbackMirrors(
        currentSourceId: Long,
        donghuaTitle: String,
        episodeName: String,
        episodeNumber: Float,
        overrideNumber: Float? = null,
    ): List<NexusMatch> {
        val target = overrideNumber ?: CrossExtensionMirrorResolver.extractEpisodeNumber(episodeName, episodeNumber)
        val matches = search(currentSourceId, donghuaTitle) { (source, manga), start ->
            val update = source.getMangaUpdate(manga, emptyList(), fetchDetails = false, fetchChapters = true)
            val chapter = update.chapters.singleOrNull { ch ->
                CrossExtensionMirrorResolver.matchesEpisode(target, episodeName, ch.chapter_number, ch.name)
            } ?: return@search null
            val videos = source.getVideoList(chapter)
                .map { if (it.videoUrl.isNullOrBlank()) it.copy(videoUrl = it.url) else it }
                .filter {
                    it.videoUrl.orEmpty().startsWith("https://", true) ||
                        it.videoUrl.orEmpty().startsWith("http://", true)
                }
                .distinctBy { it.streamKey }
                .sortedByDescending { TrackSelectorHelper.parseQualityHeight(it.quality) }
                .map { it.copy(quality = "[${source.name}] ${it.quality.ifBlank { "Stream" }}") }
            if (videos.isEmpty()) return@search null
            NexusMatch(source.name, chapter.name, videos, start.elapsedNow().inWholeMilliseconds)
        }
        val scores = health.toMap()
        return matches.sortedByDescending { it.score(scores[it.sourceName] ?: 0) }
    }

    private suspend fun <T : Any> search(
        currentSourceId: Long,
        title: String,
        resolve: suspend (NexusEdition, kotlin.time.TimeMark) -> T?,
    ): List<T> = withContext(Dispatchers.IO) {
        val query = CrossExtensionMirrorResolver.normalizeSeriesTitle(title)
        if (query.isBlank()) return@withContext emptyList()
        val slots = Semaphore(5)
        enabled.first().filter { it.id != currentSourceId }.map { source ->
            async {
                slots.withPermit {
                    withTimeoutOrNull(8_000) {
                        val start = TimeSource.Monotonic.markNow()
                        try {
                            val candidates = source.getSearchManga(1, query, source.getFilterList()).mangas
                                .distinctBy { it.url }
                                .map { it to CrossExtensionMirrorResolver.scoreTitleMatch(title, it.title) }
                                .filter { it.second >= 0.80 }
                                .sortedByDescending { it.second }
                            val best = candidates.firstOrNull() ?: return@withTimeoutOrNull null
                            if (candidates.getOrNull(1)?.second == best.second) return@withTimeoutOrNull null
                            resolve(NexusEdition(source, best.first), start)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        }.awaitAll().filterNotNull()
    }
}
