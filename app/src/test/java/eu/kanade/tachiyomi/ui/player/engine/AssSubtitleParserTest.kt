package eu.kanade.tachiyomi.ui.player.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale
import kotlin.system.measureNanoTime

class AssSubtitleParserTest {

    @Test
    fun `parses styles overrides overlapping cues and CRLF line endings identically`() {
        val ass = buildString {
            append("[Script Info]\r\n")
            append("PlayResX: 1920\r\n")
            append("PlayResY: 1080\r\n")
            append("[V4+ Styles]\r\n")
            append(
                "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, " +
                    "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, " +
                    "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\r\n",
            )
            append(
                "Style: Default,Arial,48,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0," +
                    "100,100,0,0,1,2,0,2,20,20,24,1\r\n",
            )
            append("[Events]\r\n")
            append("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\r\n")
            append("Dialogue: 0,0:00:01.00,0:01:00.00,Default,,0,0,0,,{\\an8\\pos(960,120)}Long sign\r\n")
            append("Dialogue: 0,0:00:05.00,0:00:08.50,Default,,0,0,0,,Plain line\\NSecond line\r\n")
            append("Dialogue: 0,0:00:06.00,0:00:07.00,Default,,0,0,0,,{\\b1\\i1\\c&H0000FF&}Styled\r\n")
            append("Dialogue: 0,0:00:06.00,0:00:07.00,Default,,0,0,0,,{\\p1}m 0 0 l 10 10\r\n")
        }

        val doc = AssSubtitleParser.parse(ass)
        assertEquals(3, doc.cues.size)
        assertEquals(1920, doc.playResX)
        assertEquals(1080, doc.playResY)
        assertEquals("Long sign", doc.cues[0].text)
        assertEquals(8, doc.cues[0].alignment)
        assertEquals(0.5f, doc.cues[0].posXFraction)
        assertEquals("Plain line\nSecond line", doc.cues[1].text)
        assertTrue(doc.cues[2].bold)
        assertTrue(doc.cues[2].italic)
        assertEquals(0xFFFF0000L, doc.cues[2].primaryColorArgb)

        // Binary-search prefix-max lookup matches legacy linear scan across overlapping long sign.
        val sampleTimes = listOf(0L, 1_000L, 5_500L, 6_500L, 8_500L, 30_000L, 60_000L, 60_001L)
        for (timeMs in sampleTimes) {
            val fast = AssSubtitleParser.resolveActiveCues(doc, timeMs)
            val linear = AssSubtitleParser.resolveActiveCues(doc.cues, timeMs)
            assertEquals(linear, fast, "mismatch at $timeMs ms")
        }

        // Offset shifting
        val shifted = AssSubtitleParser.resolveActiveCues(doc, positionMs = 7_500L, offsetMs = 1_000L)
        assertEquals(AssSubtitleParser.resolveActiveCues(doc.cues, 7_500L, 1_000L), shifted)
    }

    @Test
    fun `matches linear scan on 5000 cues including overlapping long sign and prints timing`() {
        val cueCount = 5_000
        val ass = buildString(cueCount * 72) {
            appendLine("[Script Info]")
            appendLine("PlayResX: 1920")
            appendLine("PlayResY: 1080")
            appendLine("[V4+ Styles]")
            appendLine(
                "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, " +
                    "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, " +
                    "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            )
            appendLine(
                "Style: Default,Arial,48,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0," +
                    "100,100,0,0,1,2,0,2,20,20,24,1",
            )
            appendLine("[Events]")
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            appendLine("Dialogue: 0,0:00:00.00,1:30:00.00,Default,,0,0,0,,Persistent title sign")
            for (i in 0 until cueCount) {
                val startMs = i * 1_000L
                val endMs = startMs + 900L
                append("Dialogue: 0,")
                append(formatAssTs(startMs))
                append(',')
                append(formatAssTs(endMs))
                append(",Default,,0,0,0,,Line ")
                append(i)
                appendLine()
            }
        }

        lateinit var doc: AssDocument
        val parseNs = measureNanoTime { doc = AssSubtitleParser.parse(ass) }
        assertEquals(cueCount + 1, doc.cues.size)

        val positionMs = (cueCount - 10L) * 1_000L + 100L
        val expected = AssSubtitleParser.resolveActiveCues(doc.cues, positionMs)
        val actual = AssSubtitleParser.resolveActiveCues(doc, positionMs)
        assertEquals(expected, actual)
        assertEquals(2, actual.size)

        val iters = 2_000
        val linearNs = measureNanoTime {
            repeat(iters) { AssSubtitleParser.resolveActiveCues(doc.cues, positionMs) }
        }
        val fastNs = measureNanoTime {
            repeat(iters) { AssSubtitleParser.resolveActiveCues(doc, positionMs) }
        }
        println(
            "ASS_BENCH parse_ms=${nsToMs(parseNs)} linear_us=${nsToUs(linearNs / iters)} " +
                "fast_us=${nsToUs(fastNs / iters)}",
        )
    }

    @Test
    fun `fast timestamp parser matches edge cases`() {
        assertEquals(3_661_250L, AssSubtitleParser.parseAssTimestampMs("1:01:01.25"))
        assertEquals(3_661_255L, AssSubtitleParser.parseAssTimestampMs("01:01:01:255"))
        assertEquals(1_000L, AssSubtitleParser.parseAssTimestampMs("  0:00:01.00  "))
        assertEquals(12_340L, AssSubtitleParser.parseAssTimestampMs("prefix 0:00:12.34 suffix"))
        assertEquals(null, AssSubtitleParser.parseAssTimestampMs("bad"))
    }

    private fun formatAssTs(totalMs: Long): String {
        val h = totalMs / 3_600_000L
        val m = (totalMs % 3_600_000L) / 60_000L
        val s = (totalMs % 60_000L) / 1_000L
        val cs = (totalMs % 1_000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
    }

    private fun nsToMs(ns: Long): String = String.format(Locale.US, "%.2f", ns / 1_000_000.0)

    private fun nsToUs(ns: Long): String = String.format(Locale.US, "%.2f", ns / 1_000.0)
}
