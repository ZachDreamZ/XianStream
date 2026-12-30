package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import android.net.Uri

data class AssStyle(
    val name: String,
    val primaryColorArgb: Long = 0xFFFFFFFFL,
    val outlineColorArgb: Long = 0xFF000000L,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val alignment: Int = 2, // ASS numpad alignment 1..9 (2 = bottom-center)
    val outlineWidth: Float = 2f,
    val marginV: Int = 24,
)

data class AssStyledCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val alignment: Int = 2,
    val primaryColorArgb: Long = 0xFFFFFFFFL,
    val outlineColorArgb: Long = 0xFF000000L,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val posXFraction: Float? = null,
    val posYFraction: Float? = null,
    val styleName: String = "Default",
)

data class AssDocument(
    val playResX: Int = 1280,
    val playResY: Int = 720,
    val styles: Map<String, AssStyle> = emptyMap(),
    val cues: List<AssStyledCue> = emptyList(),
)

/**
 * Pure-Kotlin ASS/SSA v4+ subtitle parser supporting `[Script Info]` (`PlayResX`/`PlayResY`),
 * `[V4+ Styles]` (BGR hex colors, bold/italic, 9-point alignment), and `[Events]` (`Dialogue:`)
 * with inline override tags (`\an1`..`\an9`, `\pos(x,y)`, `\c&HBBGGRR&`, `\1c`, `\i1`, `\b1`, `\N`).
 *
 * Strips unsupported karaoke/vector-drawing tags cleanly so raw `{...}` codes never leak onto screen.
 */
object AssSubtitleParser {

    private val ASS_TIME_REGEX = Regex("""(\d+):(\d{2}):(\d{2})[.:](\d{2,3})""")
    private val OVERRIDE_BLOCK_REGEX = Regex("""\{([^}]*)\}""")
    private val ALIGN_TAG_REGEX = Regex("""\\an([1-9])""")
    private val POS_TAG_REGEX = Regex("""\\pos\(\s*([0-9.+-]+)\s*,\s*([0-9.+-]+)\s*\)""")
    private val COLOR_TAG_REGEX = Regex("""\\(?:1c|c)&H([0-9A-Fa-f]{6,8})&?""")
    private val BOLD_TAG_REGEX = Regex("""\\b([01])""")
    private val ITALIC_TAG_REGEX = Regex("""\\i([01])""")
    private val DRAWING_TAG_REGEX = Regex("""\\p([1-9])""")

    fun isAssContent(rawText: String): Boolean {
        val head = rawText.take(2048)
        return head.contains("[Script Info]", ignoreCase = true) ||
            head.contains("[V4+ Styles]", ignoreCase = true) ||
            head.contains("[Events]", ignoreCase = true) ||
            head.contains("Dialogue:", ignoreCase = true)
    }

    fun loadFromUri(context: Context, uri: Uri): AssDocument? {
        val raw = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull() ?: return null
        if (!isAssContent(raw)) return null
        val doc = parse(raw)
        return doc.takeIf { it.cues.isNotEmpty() }
    }

    fun parse(rawText: String): AssDocument {
        if (rawText.isBlank()) return AssDocument()
        val lines = rawText.replace("\r\n", "\n").replace('\r', '\n').lines()

        var section = ""
        var playResX = 1280
        var playResY = 720
        var styleFormat: List<String> = emptyList()
        var eventFormat: List<String> = emptyList()
        val styles = LinkedHashMap<String, AssStyle>()
        val cues = ArrayList<AssStyledCue>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith(";")) continue

            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim().lowercase()
                continue
            }

            when (section) {
                "script info" -> {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim().lowercase()
                        val value = line.substring(colon + 1).trim()
                        when (key) {
                            "playresx" -> value.toIntOrNull()?.takeIf { it > 0 }?.let { playResX = it }
                            "playresy" -> value.toIntOrNull()?.takeIf { it > 0 }?.let { playResY = it }
                        }
                    }
                }
                "v4+ styles", "v4 styles" -> {
                    if (line.startsWith("Format:", ignoreCase = true)) {
                        styleFormat = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                    } else if (line.startsWith("Style:", ignoreCase = true)) {
                        val values = line.substringAfter(':').split(',').map { it.trim() }
                        val parsedStyle = parseStyleRow(styleFormat, values)
                        if (parsedStyle != null) {
                            styles[parsedStyle.name] = parsedStyle
                        }
                    }
                }
                "events" -> {
                    if (line.startsWith("Format:", ignoreCase = true)) {
                        eventFormat = line.substringAfter(':').split(',').map { it.trim().lowercase() }
                    } else if (line.startsWith("Dialogue:", ignoreCase = true)) {
                        val cue = parseDialogueRow(
                            payload = line.substringAfter(':').trimStart(),
                            format = eventFormat,
                            styles = styles,
                            playResX = playResX,
                            playResY = playResY,
                        )
                        if (cue != null) {
                            cues.add(cue)
                        }
                    }
                }
            }
        }

        cues.sortWith(compareBy<AssStyledCue> { it.startMs }.thenBy { it.endMs })
        return AssDocument(
            playResX = playResX,
            playResY = playResY,
            styles = styles,
            cues = cues,
        )
    }

    /**
     * Resolves all active ASS cues at [positionMs] shifted by [offsetMs].
     * Multiple overlapping cues are returned (e.g., simultaneous bottom dialogue + top sign translation).
     */
    fun resolveActiveCues(
        cues: List<AssStyledCue>,
        positionMs: Long,
        offsetMs: Long = 0L,
    ): List<AssStyledCue> {
        if (cues.isEmpty()) return emptyList()
        val effectiveMs = positionMs - offsetMs
        if (effectiveMs < 0L) return emptyList()
        val active = ArrayList<AssStyledCue>(4)
        for (cue in cues) {
            if (cue.startMs > effectiveMs) break
            if (effectiveMs <= cue.endMs) {
                active.add(cue)
            }
        }
        return active
    }

    /**
     * Converts ASS `&HAABBGGRR` or `&HBBGGRR` color format into standard Android ARGB `0xAARRGGBB`.
     * Note: ASS alpha `00` = opaque, `FF` = fully transparent (inverted from Android ARGB).
     */
    fun parseAssColorToArgb(raw: String, fallback: Long = 0xFFFFFFFFL): Long {
        val hex = raw.trim()
            .removePrefix("&H")
            .removePrefix("&h")
            .removeSuffix("&")
            .trim()
        if (hex.length != 6 && hex.length != 8) return fallback
        val parsed = hex.toLongOrNull(16) ?: return fallback
        return if (hex.length == 6) {
            val b = (parsed shr 16) and 0xFF
            val g = (parsed shr 8) and 0xFF
            val r = parsed and 0xFF
            (0xFFL shl 24) or (r shl 16) or (g shl 8) or b
        } else {
            val assAlpha = (parsed shr 24) and 0xFF
            val argbAlpha = (0xFFL - assAlpha).coerceIn(0x20L, 0xFFL)
            val b = (parsed shr 16) and 0xFF
            val g = (parsed shr 8) and 0xFF
            val r = parsed and 0xFF
            (argbAlpha shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    fun parseAssTimestampMs(raw: String): Long? {
        val match = ASS_TIME_REGEX.find(raw.trim()) ?: return null
        val h = match.groupValues[1].toLongOrNull() ?: return null
        val m = match.groupValues[2].toLongOrNull() ?: return null
        val s = match.groupValues[3].toLongOrNull() ?: return null
        val frac = match.groupValues[4]
        val ms = when (frac.length) {
            2 -> (frac.toLongOrNull() ?: 0L) * 10L
            3 -> frac.toLongOrNull() ?: 0L
            else -> 0L
        }
        return ((h * 3600L) + (m * 60L) + s) * 1000L + ms
    }

    private fun parseStyleRow(format: List<String>, values: List<String>): AssStyle? {
        if (values.isEmpty()) return null
        val idx = format.withIndex().associate { (i, name) -> name to i }
        fun field(name: String, defaultIdx: Int): String? {
            val i = idx[name] ?: defaultIdx
            return values.getOrNull(i)
        }
        val name = field("name", 0)?.takeIf { it.isNotBlank() } ?: return null
        val primary = field("primarycolour", 3)?.let { parseAssColorToArgb(it, 0xFFFFFFFFL) } ?: 0xFFFFFFFFL
        val outline = field("outlinecolour", 5)?.let { parseAssColorToArgb(it, 0xFF000000L) } ?: 0xFF000000L
        val bold = (field("bold", 7)?.toIntOrNull() ?: 0) != 0
        val italic = (field("italic", 8)?.toIntOrNull() ?: 0) != 0
        val outlineWidth = field("outline", 16)?.toFloatOrNull()?.coerceIn(0f, 6f) ?: 2f
        val alignment = field("alignment", 18)?.toIntOrNull()?.coerceIn(1, 9) ?: 2
        val marginV = field("marginv", 21)?.toIntOrNull()?.coerceAtLeast(0) ?: 24
        return AssStyle(
            name = name,
            primaryColorArgb = primary,
            outlineColorArgb = outline,
            bold = bold,
            italic = italic,
            alignment = alignment,
            outlineWidth = outlineWidth,
            marginV = marginV,
        )
    }

    private fun parseDialogueRow(
        payload: String,
        format: List<String>,
        styles: Map<String, AssStyle>,
        playResX: Int,
        playResY: Int,
    ): AssStyledCue? {
        val defaultColumns =
            listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
        val cols = if (format.isNotEmpty()) format else defaultColumns
        val parts = payload.split(',', limit = cols.size)
        if (parts.size < 4) return null

        val idx = cols.withIndex().associate { (i, name) -> name to i }
        val startRaw = parts.getOrNull(idx["start"] ?: 1) ?: return null
        val endRaw = parts.getOrNull(idx["end"] ?: 2) ?: return null
        val styleName = parts.getOrNull(idx["style"] ?: 3)?.trim().orEmpty().ifBlank { "Default" }
        val rawText = parts.getOrNull(idx["text"] ?: (parts.size - 1)) ?: return null

        val startMs = parseAssTimestampMs(startRaw) ?: return null
        val endMs = parseAssTimestampMs(endRaw) ?: return null
        if (endMs <= startMs) return null

        val style = styles[styleName] ?: styles["Default"] ?: AssStyle(name = styleName)
        var alignment = style.alignment
        var colorArgb = style.primaryColorArgb
        var bold = style.bold
        var italic = style.italic
        var posXFraction: Float? = null
        var posYFraction: Float? = null
        var isVectorDrawing = false

        for (blockMatch in OVERRIDE_BLOCK_REGEX.findAll(rawText)) {
            val tags = blockMatch.groupValues[1]
            if (DRAWING_TAG_REGEX.containsMatchIn(tags)) {
                isVectorDrawing = true
                break
            }
            ALIGN_TAG_REGEX.find(tags)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let {
                alignment = it.coerceIn(1, 9)
            }
            POS_TAG_REGEX.find(tags)?.let { posMatch ->
                val x = posMatch.groupValues[1].toFloatOrNull()
                val y = posMatch.groupValues[2].toFloatOrNull()
                if (x != null && y != null && playResX > 0 && playResY > 0) {
                    posXFraction = (x / playResX.toFloat()).coerceIn(0.05f, 0.95f)
                    posYFraction = (y / playResY.toFloat()).coerceIn(0.05f, 0.95f)
                }
            }
            COLOR_TAG_REGEX.find(tags)?.groupValues?.getOrNull(1)?.let { hex ->
                colorArgb = parseAssColorToArgb("&H$hex&", colorArgb)
            }
            BOLD_TAG_REGEX.find(tags)?.groupValues?.getOrNull(1)?.let { b ->
                bold = b == "1"
            }
            ITALIC_TAG_REGEX.find(tags)?.groupValues?.getOrNull(1)?.let { i ->
                italic = i == "1"
            }
        }

        // Skip pure vector-drawing shapes (`\p1`) so coordinates aren't printed as text.
        if (isVectorDrawing) return null

        val cleanedText = rawText
            .replace(OVERRIDE_BLOCK_REGEX, "")
            .replace("\\N", "\n")
            .replace("\\n", "\n")
            .replace("\\h", " ")
            .trim()
        if (cleanedText.isBlank()) return null

        return AssStyledCue(
            startMs = startMs,
            endMs = endMs,
            text = cleanedText,
            alignment = alignment,
            primaryColorArgb = colorArgb,
            outlineColorArgb = style.outlineColorArgb,
            bold = bold,
            italic = italic,
            posXFraction = posXFraction,
            posYFraction = posYFraction,
            styleName = styleName,
        )
    }
}
