package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Locale

/**
 * Precision Bluetooth audio lip-sync offset (±500 ms in 25 ms steps) and
 * live SRT/VTT subtitle timing offset (±5.0 s in 100 ms steps) utilities.
 */
object SyncOffsetController {

    const val MIN_AUDIO_OFFSET_MS = -500
    const val MAX_AUDIO_OFFSET_MS = 500
    const val AUDIO_STEP_MS = 25

    const val MIN_SUB_OFFSET_MS = -5_000
    const val MAX_SUB_OFFSET_MS = 5_000
    const val SUB_STEP_MS = 100

    private val SRT_VTT_LINE_REGEX = Regex(
        """(\d{1,2}:)?(\d{2}):(\d{2})([,.])(\d{3})\s*-->\s*(\d{1,2}:)?(\d{2}):(\d{2})([,.])(\d{3})""",
    )

    fun clampAudioOffsetMs(offsetMs: Int): Int =
        offsetMs.coerceIn(MIN_AUDIO_OFFSET_MS, MAX_AUDIO_OFFSET_MS)

    fun stepAudioOffsetMs(currentMs: Int, deltaSteps: Int): Int =
        clampAudioOffsetMs(currentMs + deltaSteps * AUDIO_STEP_MS)

    fun clampSubtitleOffsetMs(offsetMs: Int): Int =
        offsetMs.coerceIn(MIN_SUB_OFFSET_MS, MAX_SUB_OFFSET_MS)

    fun stepSubtitleOffsetMs(currentMs: Int, deltaSteps: Int): Int =
        clampSubtitleOffsetMs(currentMs + deltaSteps * SUB_STEP_MS)

    fun formatOffsetBadge(prefix: String, offsetMs: Int): String {
        if (offsetMs == 0) return "$prefix: 0ms"
        val sign = if (offsetMs > 0) "+" else "-"
        val absMs = kotlin.math.abs(offsetMs)
        return if (absMs >= 1000 && absMs % 100 == 0) {
            String.format(Locale.US, "%s: %s%.1fs", prefix, sign, absMs / 1000.0)
        } else {
            "$prefix: $sign${absMs}ms"
        }
    }

    /**
     * Shifts every SRT (`00:01:23,450 --> 00:01:25,000`) or WebVTT (`00:01:23.450 --> 00:01:25.000`)
     * cue timestamp in [raw] by [offsetMs], clamping cleanly to 0ms so cues never go negative.
     */
    fun shiftSrtOrVttContent(raw: String, offsetMs: Int): String {
        if (offsetMs == 0 || raw.isBlank()) return raw
        return SRT_VTT_LINE_REGEX.replace(raw) { m ->
            val startHasHours = m.groupValues[1].isNotEmpty()
            val startH = m.groupValues[1].removeSuffix(":").toLongOrNull() ?: 0L
            val startM = m.groupValues[2].toLong()
            val startS = m.groupValues[3].toLong()
            val startSep = m.groupValues[4]
            val startMs = m.groupValues[5].toLong()

            val endHasHours = m.groupValues[6].isNotEmpty()
            val endH = m.groupValues[6].removeSuffix(":").toLongOrNull() ?: 0L
            val endM = m.groupValues[7].toLong()
            val endS = m.groupValues[8].toLong()
            val endSep = m.groupValues[9]
            val endMs = m.groupValues[10].toLong()

            val startTotal = (startH * 3600_000L + startM * 60_000L + startS * 1000L + startMs + offsetMs)
                .coerceAtLeast(0L)
            val endTotal = (endH * 3600_000L + endM * 60_000L + endS * 1000L + endMs + offsetMs)
                .coerceAtLeast(startTotal)

            val formattedStart = formatCueTimestamp(startTotal, startSep, forceHours = startHasHours)
            val formattedEnd = formatCueTimestamp(endTotal, endSep, forceHours = endHasHours)
            "$formattedStart --> $formattedEnd"
        }
    }

    private fun formatCueTimestamp(totalMs: Long, decimalSep: String, forceHours: Boolean): String {
        val clamped = totalMs.coerceAtLeast(0L)
        val hours = clamped / 3600_000L
        val minutes = (clamped % 3600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1000L
        val millis = clamped % 1000L
        return if (forceHours || hours > 0L) {
            String.format(Locale.US, "%02d:%02d:%02d%s%03d", hours, minutes, seconds, decimalSep, millis)
        } else {
            String.format(Locale.US, "%02d:%02d%s%03d", minutes, seconds, decimalSep, millis)
        }
    }

    private val ASS_DIALOGUE_LINE_REGEX = Regex(
        """(?m)^(Dialogue:\s*\d+,)(\d+:\d{2}:\d{2}\.\d{2,3}),(\d+:\d{2}:\d{2}\.\d{2,3})(,.*)$""",
    )

    /**
     * Shifts every ASS/SSA `Dialogue:` start and end timestamp in [raw] by [offsetMs],
     * clamping cleanly to 0ms so cues never go negative.
     */
    fun shiftAssContent(raw: String, offsetMs: Int): String {
        if (offsetMs == 0 || raw.isBlank()) return raw
        return ASS_DIALOGUE_LINE_REGEX.replace(raw) { m ->
            val startMs = AssSubtitleParser.parseAssTimestampMs(m.groupValues[2]) ?: return@replace m.value
            val endMs = AssSubtitleParser.parseAssTimestampMs(m.groupValues[3]) ?: return@replace m.value
            val shiftedStart = (startMs + offsetMs).coerceAtLeast(0L)
            val shiftedEnd = (endMs + offsetMs).coerceAtLeast(shiftedStart)
            val startStr = formatAssTimestamp(shiftedStart)
            val endStr = formatAssTimestamp(shiftedEnd)
            "${m.groupValues[1]}$startStr,$endStr${m.groupValues[4]}"
        }
    }

    private fun formatAssTimestamp(totalMs: Long): String {
        val clamped = totalMs.coerceAtLeast(0L)
        val hours = clamped / 3600_000L
        val minutes = (clamped % 3600_000L) / 60_000L
        val seconds = (clamped % 60_000L) / 1000L
        val centis = (clamped % 1000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", hours, minutes, seconds, centis)
    }

    /**
     * Reads a local, content://, or remote http(s):// SRT/VTT/ASS subtitle file, applies [offsetMs],
     * and writes a cached shifted copy that Media3 can load immediately without mutating the source.
     */
    fun writeShiftedSubtitleFile(
        context: Context,
        sourceUri: Uri,
        offsetMs: Int,
        extensionHint: String = "srt",
        okHttpClient: OkHttpClient? = null,
        headers: Headers? = null,
    ): Uri? {
        if (offsetMs == 0) return sourceUri
        return runCatching {
            val scheme = sourceUri.scheme?.lowercase(Locale.US).orEmpty()
            val rawText = if (scheme == "http" || scheme == "https") {
                val client = okHttpClient ?: return null
                val reqBuilder = Request.Builder().url(sourceUri.toString())
                headers?.forEach { (k, v) -> reqBuilder.header(k, v) }
                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return null
                    resp.body.string()
                }
            } else {
                context.contentResolver.openInputStream(sourceUri)?.use { stream ->
                    stream.bufferedReader(Charsets.UTF_8).readText()
                } ?: return null
            }
            val ext = extensionHint.lowercase(Locale.US).takeIf { it in setOf("srt", "vtt", "ass", "ssa") } ?: "srt"
            val shifted = if (ext == "ass" || ext == "ssa" || AssSubtitleParser.isAssContent(rawText)) {
                shiftAssContent(rawText, offsetMs)
            } else {
                shiftSrtOrVttContent(rawText, offsetMs)
            }
            val dir = File(context.cacheDir, "xianstream_shifted_subs").apply { mkdirs() }
            val outFile = File(dir, "sub_${sourceUri.toString().hashCode()}_$offsetMs.$ext")
            outFile.writeText(shifted, Charsets.UTF_8)
            outFile.toUri()
        }.getOrNull()
    }
}
