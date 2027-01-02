package eu.kanade.presentation.manga

private val numberedEpisode = Regex("""^(?:episode|ep)[.]?\s*#?\s*\d""", RegexOption.IGNORE_CASE)

internal fun episodeListTitle(series: String, title: String): String {
    if (series.isBlank() || !title.startsWith(series, ignoreCase = true)) return title

    val suffix = title.drop(series.length).trimStart { it.isWhitespace() || it in "-–—:|" }
    return if (numberedEpisode.containsMatchIn(suffix)) suffix else title
}
