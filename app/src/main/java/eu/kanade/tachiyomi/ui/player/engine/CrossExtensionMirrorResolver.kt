package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.VideoSource
import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.source.service.SourceManager
import kotlin.math.abs

data class CrossExtensionMatch(
    val sourceName: String,
    val videos: List<Video>,
)

/**
 * Cross-Extension Mirror Fallback resolver for XianStream v6.5.
 * When a primary extension's mirrors all fail or return no playable streams, searches
 * other installed [VideoSource] extensions for the same donghua title and episode number,
 * returning tagged fallback [Video] mirrors.
 */
object CrossExtensionMirrorResolver {

    private const val PER_SOURCE_TIMEOUT_MS = 8_000L
    private const val MIN_TITLE_SCORE = 0.55
    private val EPISODE_NUMBER_REGEX = Regex("""(?:ep(?:isode)?\.?\s*|第\s*)(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val TRAILING_NUMBER_REGEX = Regex("""\b(\d+(?:\.\d+)?)\b""")
    private val NOISE_TOKENS = setOf(
        "donghua",
        "anime",
        "sub",
        "eng",
        "english",
        "indo",
        "raw",
        "hd",
        "4k",
        "uncensored",
        "multi",
    )

    fun normalizeSeriesTitle(title: String): String {
        val cleaned = title
            .lowercase()
            .replace(Regex("""\[[^\]]*]|\([^)]*\)"""), " ")
            .replace(Regex("""[^a-z0-9\u4e00-\u9fff\s]"""), " ")
            .trim()
        val tokens = cleaned.split(Regex("""\s+""")).filter { it.isNotBlank() && it !in NOISE_TOKENS }
        return tokens.joinToString(" ")
    }

    fun scoreTitleMatch(queryTitle: String, candidateTitle: String): Double {
        val normQuery = normalizeSeriesTitle(queryTitle)
        val normCandidate = normalizeSeriesTitle(candidateTitle)
        if (normQuery.isBlank() || normCandidate.isBlank()) return 0.0
        if (normQuery == normCandidate) return 1.0
        if (normCandidate.contains(normQuery) || normQuery.contains(normCandidate)) {
            val minLen = minOf(normQuery.length, normCandidate.length).toDouble()
            val maxLen = maxOf(normQuery.length, normCandidate.length).toDouble()
            return (0.75 + 0.20 * (minLen / maxLen)).coerceAtMost(0.95)
        }
        val queryTokens = normQuery.split(' ').toSet()
        val candidateTokens = normCandidate.split(' ').toSet()
        val intersection = queryTokens.intersect(candidateTokens).size.toDouble()
        val union = queryTokens.union(candidateTokens).size.toDouble()
        return if (union > 0.0) intersection / union else 0.0
    }

    fun extractEpisodeNumber(chapterName: String, chapterNumber: Float): Float? {
        if (chapterNumber > 0f) return chapterNumber
        val explicit = EPISODE_NUMBER_REGEX.find(chapterName)?.groupValues?.getOrNull(1)?.toFloatOrNull()
        if (explicit != null) return explicit
        return TRAILING_NUMBER_REGEX.findAll(chapterName).lastOrNull()?.groupValues?.getOrNull(1)?.toFloatOrNull()
    }

    fun matchesEpisode(
        targetEpNum: Float?,
        targetName: String,
        candidateNumber: Float,
        candidateName: String,
    ): Boolean {
        val candNum = extractEpisodeNumber(candidateName, candidateNumber)
        if (targetEpNum != null && candNum != null) {
            return abs(targetEpNum - candNum) <= 0.05f
        }
        val normTarget = normalizeSeriesTitle(targetName)
        val normCand = normalizeSeriesTitle(candidateName)
        return normTarget.isNotBlank() && normTarget == normCand
    }

    suspend fun findFallbackMirrors(
        sourceManager: SourceManager,
        currentSourceId: Long,
        donghuaTitle: String,
        episodeName: String,
        episodeNumber: Float,
        maxSources: Int = 5,
    ): List<CrossExtensionMatch> = withContext(Dispatchers.IO) {
        val query = normalizeSeriesTitle(donghuaTitle).ifBlank { donghuaTitle.trim() }
        if (query.isBlank()) return@withContext emptyList()

        val otherSources = sourceManager.getAll()
            .filterIsInstance<VideoSource>()
            .filter { it.id != currentSourceId }
            .take(maxSources)

        if (otherSources.isEmpty()) return@withContext emptyList()
        val targetEpNum = extractEpisodeNumber(episodeName, episodeNumber)

        coroutineScope {
            otherSources.map { source ->
                async {
                    withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                        runCatching {
                            val searchResult = source.getSearchManga(1, query, FilterList())
                            val bestManga = searchResult.mangas
                                .map { manga -> manga to scoreTitleMatch(donghuaTitle, manga.title) }
                                .filter { (_, score) -> score >= MIN_TITLE_SCORE }
                                .maxByOrNull { (_, score) -> score }
                                ?.first
                                ?: return@runCatching null

                            val update = source.getMangaUpdate(
                                manga = bestManga,
                                chapters = emptyList<SChapter>(),
                                fetchDetails = false,
                                fetchChapters = true,
                            )
                            val matchedChapter = update.chapters.firstOrNull { ch ->
                                matchesEpisode(
                                    targetEpNum = targetEpNum,
                                    targetName = episodeName,
                                    candidateNumber = ch.chapter_number,
                                    candidateName = ch.name,
                                )
                            } ?: return@runCatching null

                            val rawVideos = source.getVideoList(matchedChapter)
                            if (rawVideos.isEmpty()) return@runCatching null

                            val tagged = rawVideos.map { video ->
                                val baseQuality = video.quality.ifBlank { "Stream" }
                                video.copy(quality = "[${source.name}] $baseQuality")
                            }
                            CrossExtensionMatch(sourceName = source.name, videos = tagged)
                        }.onFailure { err ->
                            logcat(LogPriority.DEBUG, err) {
                                "Cross-extension fallback skipped ${source.name}: ${err.message}"
                            }
                        }.getOrNull()
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }
}
