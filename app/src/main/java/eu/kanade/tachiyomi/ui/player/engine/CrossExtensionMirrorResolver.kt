package eu.kanade.tachiyomi.ui.player.engine

import kotlin.math.abs

object CrossExtensionMirrorResolver {
    private val part = Regex("""\b(?:part|pt)\.?\s*0*(\d+)\b""", RegexOption.IGNORE_CASE)
    private val season = Regex("""\b(?:season\s*|s)0*(\d+)(?=\b|e\d)|\b0*(\d+)(?:st|nd|rd|th)\s+season\b""")
    private val year = Regex("""\b(?:19|20)\d{2}\b""")
    private val release = Regex("""\bep(?:isode)?\.?\s*\d+(?:\.\d+)?\b""")
    private val annotations = Regex("""\[[^]]*]|\([^)]*\)""")
    private val punctuation = Regex("""[^\p{L}\p{N}]+""")
    private val numbers = Regex("""\b\d+\b""")
    private val specials = Regex("""\b(?:ova|special|trailer|preview|pv|movie|recap)\b""", RegexOption.IGNORE_CASE)
    private val episode = Regex("""(?:\bep(?:isode)?\.?\s*|第\s*|\bs\d+e)(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
    private val trailing = Regex("""(?:^|\s)(\d+(?:\.\d+)?)\s*$""")
    private val noise = setOf(
        "donghua", "anime", "sub", "subs", "subtitles", "eng", "english", "indo",
        "raw", "hd", "4k", "uncensored", "multi",
    )

    private fun seasonNumber(match: MatchResult) = match.groupValues.drop(1).first { it.isNotEmpty() }

    fun normalizeSeriesTitle(title: String): String {
        val clean = title.lowercase().replace(annotations) { note ->
            val label = note.value
            val tags =
                listOfNotNull(
                    part.find(label)?.value,
                    season.find(label)?.value,
                    specials.find(label)?.value,
                    year.find(label)?.value,
                )
            tags.joinToString(" ", prefix = " ", postfix = " ")
        }.replace(part) { " part " + it.groupValues[1] + " " }
            .replace(season) { match -> " season ${seasonNumber(match)} " }
            .replace(release, " ")
        return clean.split(punctuation).filter { it.isNotBlank() && it !in noise }.joinToString(" ")
    }

    fun scoreTitleMatch(queryTitle: String, candidateTitle: String): Double {
        val a = normalizeSeriesTitle(queryTitle)
        val b = normalizeSeriesTitle(candidateTitle)
        if (a.isBlank() || b.isBlank()) return 0.0
        if (season.find(a)?.value != season.find(b)?.value || part.find(a)?.value != part.find(b)?.value) return 0.0
        if (a == b) return 1.0
        if (numbers.findAll(a).map { it.value }.toList() != numbers.findAll(b).map { it.value }.toList() ||
            specials.find(a)?.value != specials.find(b)?.value
        ) {
            return 0.0
        }
        val shorter = if (a.length < b.length) a else b
        val longer = if (a.length < b.length) b else a
        if (' ' in shorter && longer.startsWith("$shorter ")) {
            return 0.75 + 0.20 * shorter.length / longer.length
        }
        val left = a.split(' ').toSet()
        val right = b.split(' ').toSet()
        return left.intersect(right).size.toDouble() / left.union(right).size
    }

    fun extractEpisodeNumber(chapterName: String, chapterNumber: Float): Float? {
        val explicit = episode.find(chapterName)?.groupValues?.get(1)?.toFloatOrNull()
        return explicit ?: chapterNumber.takeIf { it.isFinite() && it > 0f }
            ?: trailing.find(chapterName)?.groupValues?.get(1)?.toFloatOrNull()
    }

    fun matchesEpisode(
        targetEpNum: Float?,
        targetName: String,
        candidateNumber: Float,
        candidateName: String,
    ): Boolean {
        val targetSpecial = specials.find(targetName)?.value?.lowercase()
        if (targetSpecial != specials.find(candidateName)?.value?.lowercase()) return false
        val a = season.find(targetName.lowercase())?.let(::seasonNumber)
        val b = season.find(candidateName.lowercase())?.let(::seasonNumber)
        if (a != null && b != null && a != b) return false
        if (part.find(targetName)?.groupValues?.get(1) != part.find(candidateName)?.groupValues?.get(1)) return false
        val candidate = extractEpisodeNumber(candidateName, candidateNumber)
        if (targetEpNum != null || candidate != null) {
            return targetEpNum != null && candidate != null && abs(targetEpNum - candidate) < 0.001f
        }
        val target = normalizeSeriesTitle(targetName)
        return target.isNotBlank() && target == normalizeSeriesTitle(candidateName)
    }
}
