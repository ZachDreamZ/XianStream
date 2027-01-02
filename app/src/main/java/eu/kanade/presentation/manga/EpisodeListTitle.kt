package eu.kanade.presentation.manga

import eu.kanade.presentation.util.formatChapterNumber
import tachiyomi.domain.chapter.model.Chapter
import kotlin.time.Duration.Companion.seconds

private val numberedEpisode = Regex("""^(?:episode|ep)[.]?\s*#?\s*\d""", RegexOption.IGNORE_CASE)
private val episodePath =
    Regex("""(?:^|[-_/])(?:episode|ep)[-_.]?(\d+(?:\.\d+)?)(?=[-_/]|$)""", RegexOption.IGNORE_CASE)

private val watchPath = Regex("""/watch/[^/]+/(\d+(?:\.\d+)?)/?$""", RegexOption.IGNORE_CASE)

internal fun Chapter.hasMissingEpisodeTitle(series: String): Boolean {
    val label = name.trim { it.isWhitespace() || it.category == CharCategory.FORMAT }
    return label.isEmpty() || label.equals(series.trim(), true) || label.equals("Episode", true)
}

internal fun Chapter.episodeLabelNumber(): String? {
    val path = url.substringBefore('?').substringBefore('#')
    return watchPath.find(path)?.groupValues?.get(1)
        ?: episodePath.findAll(path).lastOrNull()?.groupValues?.get(1)
        ?: chapterNumber.takeIf { it.isFinite() && it >= 0 }?.let(::formatChapterNumber)
}

// Sync substitutes the fetch time for undated entries and offsets each fetch by milliseconds.
internal fun Chapter.hasEstimatedEpisodeDate(): Boolean {
    val uploaded = dateUpload ?: return true
    return (dateFetch - uploaded) in kotlin.time.Duration.ZERO..5.seconds
}

internal fun episodeListTitle(series: String, title: String): String {
    if (series.isBlank() || !title.startsWith(series, ignoreCase = true)) return title

    val suffix = title.drop(series.length).trimStart { it.isWhitespace() || it in "-–—:|" }
    return if (numberedEpisode.containsMatchIn(suffix)) suffix else title
}
