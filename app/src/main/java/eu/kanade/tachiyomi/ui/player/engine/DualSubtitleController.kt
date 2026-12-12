package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import android.net.Uri

data class DualSubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
)

/**
 * Lightweight secondary subtitle track parser & binary-search cue resolver for
 * simultaneous Dual-Language Subtitles (e.g., English + Chinese) in XianStream.
 */
object DualSubtitleController {

    private val TIME_RANGE_REGEX = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})([,.])(\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})([,.])(\d{3})""",
    )
    private val HTML_TAG_REGEX = Regex("""<[^>]+>""")
    private val ASS_TAG_REGEX = Regex("""\{[^}]+\}""")

    fun loadCuesFromUri(context: Context, uri: Uri): List<DualSubtitleCue> {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull() ?: return emptyList()
        return parseSrtOrVtt(raw)
    }

    fun parseSrtOrVtt(rawText: String): List<DualSubtitleCue> {
        if (rawText.isBlank()) return emptyList()
        if (AssSubtitleParser.isAssContent(rawText)) {
            val assDoc = AssSubtitleParser.parse(rawText)
            if (assDoc.cues.isNotEmpty()) {
                return assDoc.cues.map { cue ->
                    DualSubtitleCue(
                        startMs = cue.startMs,
                        endMs = cue.endMs,
                        text = cue.text,
                    )
                }
            }
        }
        val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
        val blocks = normalized.split(Regex("""\n\s*\n"""))
        val cues = ArrayList<DualSubtitleCue>(blocks.size)

        for (block in blocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.isEmpty()) continue
            val timingIdx = lines.indexOfFirst { TIME_RANGE_REGEX.containsMatchIn(it) }
            if (timingIdx < 0 || timingIdx + 1 >= lines.size) continue

            val match = TIME_RANGE_REGEX.find(lines[timingIdx]) ?: continue
            val startMs = parseMatchTimeMs(
                hoursRaw = match.groupValues[1],
                mins = match.groupValues[2],
                secs = match.groupValues[3],
                millis = match.groupValues[5],
            )
            val endMs = parseMatchTimeMs(
                hoursRaw = match.groupValues[6],
                mins = match.groupValues[7],
                secs = match.groupValues[8],
                millis = match.groupValues[10],
            )
            if (endMs <= startMs) continue

            val cleanedText = lines.drop(timingIdx + 1)
                .joinToString("\n")
                .replace(HTML_TAG_REGEX, "")
                .replace(ASS_TAG_REGEX, "")
                .trim()
            if (cleanedText.isNotEmpty()) {
                cues.add(DualSubtitleCue(startMs = startMs, endMs = endMs, text = cleanedText))
            }
        }

        return cues.sortedBy { it.startMs }
    }

    /**
     * Resolves the active secondary subtitle text at [positionMs], applying [offsetMs]
     * (positive offset delays subtitles, negative advances them). Uses binary search.
     */
    fun findActiveCueText(
        cues: List<DualSubtitleCue>,
        positionMs: Long,
        offsetMs: Int = 0,
    ): String? {
        if (cues.isEmpty()) return null
        val adjustedPos = positionMs - offsetMs
        if (adjustedPos < 0L) return null

        var lo = 0
        var hi = cues.lastIndex
        var candidate = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= adjustedPos) {
                candidate = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        if (candidate < 0) return null

        // Check candidate and immediate predecessors in case of overlapping cues
        var idx = candidate
        while (idx >= 0 && candidate - idx <= 3) {
            val cue = cues[idx]
            if (adjustedPos in cue.startMs..cue.endMs) {
                return cue.text
            }
            idx--
        }
        return null
    }

    private fun parseMatchTimeMs(hoursRaw: String, mins: String, secs: String, millis: String): Long {
        val h = hoursRaw.removeSuffix(":").toLongOrNull() ?: 0L
        val m = mins.toLongOrNull() ?: 0L
        val s = secs.toLongOrNull() ?: 0L
        val ms = millis.toLongOrNull() ?: 0L
        return h * 3_600_000L + m * 60_000L + s * 1_000L + ms
    }
}
