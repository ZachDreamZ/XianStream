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
    val prefixMaxEndMs: LongArray = LongArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AssDocument) return false
        return playResX == other.playResX &&
            playResY == other.playResY &&
            styles == other.styles &&
            cues == other.cues
    }

    override fun hashCode(): Int {
        var result = playResX
        result = 31 * result + playResY
        result = 31 * result + styles.hashCode()
        result = 31 * result + cues.hashCode()
        return result
    }
}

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

    private val DEFAULT_EVENT_COLUMNS =
        listOf("layer", "start", "end", "style", "name", "marginl", "marginr", "marginv", "effect", "text")
    private val DEFAULT_EVENT_INDICES = EventColumnIndices(
        columnCount = DEFAULT_EVENT_COLUMNS.size,
        start = 1,
        end = 2,
        style = 3,
        text = 9,
    )
    private val DEFAULT_STYLE_INDICES = StyleColumnIndices()

    private class StyleColumnIndices(
        val name: Int = 0,
        val primaryColour: Int = 3,
        val outlineColour: Int = 5,
        val bold: Int = 7,
        val italic: Int = 8,
        val outline: Int = 16,
        val alignment: Int = 18,
        val marginV: Int = 21,
    )

    private class EventColumnIndices(
        val columnCount: Int,
        val start: Int,
        val end: Int,
        val style: Int,
        val text: Int,
    )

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

        var section = ""
        var playResX = 1280
        var playResY = 720
        var styleIndices = DEFAULT_STYLE_INDICES
        var eventIndices = DEFAULT_EVENT_INDICES
        val styles = LinkedHashMap<String, AssStyle>()
        val cues = ArrayList<AssStyledCue>()

        for (rawLine in rawText.lineSequence()) {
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
                        val formatMap = parseFormatIndexMap(line.substringAfter(':'))
                        styleIndices = StyleColumnIndices(
                            name = formatMap["name"] ?: 0,
                            primaryColour = formatMap["primarycolour"] ?: 3,
                            outlineColour = formatMap["outlinecolour"] ?: 5,
                            bold = formatMap["bold"] ?: 7,
                            italic = formatMap["italic"] ?: 8,
                            outline = formatMap["outline"] ?: 16,
                            alignment = formatMap["alignment"] ?: 18,
                            marginV = formatMap["marginv"] ?: 21,
                        )
                    } else if (line.startsWith("Style:", ignoreCase = true)) {
                        val values = line.substringAfter(':').split(',').map { it.trim() }
                        val parsedStyle = parseStyleRow(styleIndices, values)
                        if (parsedStyle != null) {
                            styles[parsedStyle.name] = parsedStyle
                        }
                    }
                }
                "events" -> {
                    if (line.startsWith("Format:", ignoreCase = true)) {
                        val formatMap = parseFormatIndexMap(line.substringAfter(':'))
                        eventIndices = EventColumnIndices(
                            columnCount = formatMap.size.coerceAtLeast(1),
                            start = formatMap["start"] ?: 1,
                            end = formatMap["end"] ?: 2,
                            style = formatMap["style"] ?: 3,
                            text = formatMap["text"] ?: -1,
                        )
                    } else if (line.startsWith("Dialogue:", ignoreCase = true)) {
                        val cue = parseDialogueRow(
                            payload = line.substringAfter(':').trimStart(),
                            eventIndices = eventIndices,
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
        val prefixMaxEndMs = LongArray(cues.size)
        var maxEnd = Long.MIN_VALUE
        for (i in cues.indices) {
            val end = cues[i].endMs
            if (end > maxEnd) maxEnd = end
            prefixMaxEndMs[i] = maxEnd
        }
        return AssDocument(
            playResX = playResX,
            playResY = playResY,
            styles = styles,
            cues = cues,
            prefixMaxEndMs = prefixMaxEndMs,
        )
    }

    /**
     * Resolves all active ASS cues at [positionMs] shifted by [offsetMs] in O(log N + K)
     * using [AssDocument.prefixMaxEndMs], keeping overlapping cues exact.
     */
    fun resolveActiveCues(
        document: AssDocument,
        positionMs: Long,
        offsetMs: Long = 0L,
    ): List<AssStyledCue> = resolveActiveCues(
        cues = document.cues,
        positionMs = positionMs,
        offsetMs = offsetMs,
        prefixMaxEndMs = document.prefixMaxEndMs,
    )

    /**
     * Resolves all active ASS cues at [positionMs] shifted by [offsetMs].
     * Multiple overlapping cues are returned (e.g., simultaneous bottom dialogue + top sign translation).
     */
    fun resolveActiveCues(
        cues: List<AssStyledCue>,
        positionMs: Long,
        offsetMs: Long = 0L,
        prefixMaxEndMs: LongArray? = null,
    ): List<AssStyledCue> {
        if (cues.isEmpty()) return emptyList()
        val effectiveMs = positionMs - offsetMs
        if (effectiveMs < 0L) return emptyList()

        if (prefixMaxEndMs != null && prefixMaxEndMs.size == cues.size) {
            var low = 0
            var high = cues.size - 1
            var lastStartIdx = -1
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (cues[mid].startMs <= effectiveMs) {
                    lastStartIdx = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
            if (lastStartIdx < 0 || prefixMaxEndMs[lastStartIdx] < effectiveMs) return emptyList()

            val active = ArrayList<AssStyledCue>(4)
            var idx = lastStartIdx
            while (idx >= 0 && prefixMaxEndMs[idx] >= effectiveMs) {
                val cue = cues[idx]
                if (effectiveMs <= cue.endMs) {
                    active.add(cue)
                }
                idx--
            }
            if (active.size > 1) {
                active.reverse()
            }
            return active
        }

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
        val trimmed = raw.trim()
        parseAssTimestampFast(trimmed)?.let { return it }
        val match = ASS_TIME_REGEX.find(trimmed) ?: return null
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

    private fun parseAssTimestampFast(s: String): Long? {
        val len = s.length
        val firstColon = s.indexOf(':')
        if (firstColon <= 0 || firstColon + 6 >= len) return null
        val secondColon = s.indexOf(':', firstColon + 1)
        if (secondColon != firstColon + 3) return null
        val sep = s[secondColon + 3]
        if (sep != '.' && sep != ':') return null
        val fracLen = len - (secondColon + 4)
        if (fracLen != 2 && fracLen != 3) return null

        val h = parseDigits(s, 0, firstColon) ?: return null
        val m = parseDigits(s, firstColon + 1, secondColon) ?: return null
        val sec = parseDigits(s, secondColon + 1, secondColon + 3) ?: return null
        val frac = parseDigits(s, secondColon + 4, len) ?: return null
        val ms = if (fracLen == 2) frac * 10L else frac
        return ((h * 3600L) + (m * 60L) + sec) * 1000L + ms
    }

    private fun parseDigits(s: String, start: Int, end: Int): Long? {
        if (start >= end) return null
        var value = 0L
        for (i in start until end) {
            val digit = s[i] - '0'
            if (digit !in 0..9) return null
            value = value * 10L + digit
        }
        return value
    }

    private fun parseFormatIndexMap(formatPayload: String): Map<String, Int> {
        val map = HashMap<String, Int>()
        formatPayload.split(',').forEachIndexed { index, rawName ->
            map[rawName.trim().lowercase()] = index
        }
        return map
    }

    private fun parseStyleRow(indices: StyleColumnIndices, values: List<String>): AssStyle? {
        if (values.isEmpty()) return null
        val name = values.getOrNull(indices.name)?.takeIf { it.isNotBlank() } ?: return null
        val primary = values.getOrNull(indices.primaryColour)?.let { parseAssColorToArgb(it, 0xFFFFFFFFL) }
            ?: 0xFFFFFFFFL
        val outline = values.getOrNull(indices.outlineColour)?.let { parseAssColorToArgb(it, 0xFF000000L) }
            ?: 0xFF000000L
        val bold = (values.getOrNull(indices.bold)?.toIntOrNull() ?: 0) != 0
        val italic = (values.getOrNull(indices.italic)?.toIntOrNull() ?: 0) != 0
        val outlineWidth = values.getOrNull(indices.outline)?.toFloatOrNull()?.coerceIn(0f, 6f) ?: 2f
        val alignment = values.getOrNull(indices.alignment)?.toIntOrNull()?.coerceIn(1, 9) ?: 2
        val marginV = values.getOrNull(indices.marginV)?.toIntOrNull()?.coerceAtLeast(0) ?: 24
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
        eventIndices: EventColumnIndices,
        styles: Map<String, AssStyle>,
        playResX: Int,
        playResY: Int,
    ): AssStyledCue? {
        val parts = payload.split(',', limit = eventIndices.columnCount)
        if (parts.size < 4) return null

        val startRaw = parts.getOrNull(eventIndices.start) ?: return null
        val endRaw = parts.getOrNull(eventIndices.end) ?: return null
        val styleName = parts.getOrNull(eventIndices.style)?.trim().orEmpty().ifBlank { "Default" }
        val textIdx = if (eventIndices.text >= 0) eventIndices.text else parts.size - 1
        val rawText = parts.getOrNull(textIdx) ?: return null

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

        val hasOverrideBlocks = rawText.indexOf('{') >= 0
        if (hasOverrideBlocks) {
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
        }

        // Skip pure vector-drawing shapes (`\p1`) so coordinates aren't printed as text.
        if (isVectorDrawing) return null

        val withoutTags = if (hasOverrideBlocks) rawText.replace(OVERRIDE_BLOCK_REGEX, "") else rawText
        val cleanedText = withoutTags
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
