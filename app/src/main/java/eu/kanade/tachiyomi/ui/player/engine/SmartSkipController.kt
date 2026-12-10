package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context

/**
 * Learned per-series intro/OP window recorded when a user skips an opening on any episode.
 */
data class LearnedOpWindow(
    val startMs: Long,
    val skipSeconds: Int,
)

/**
 * Sleep timer presets for binge-watching Donghua at night without draining battery.
 */
enum class SleepTimerPreset(val label: String, val durationMs: Long) {
    OFF("Off", 0L),
    MIN_15("15 min", 15 * 60_000L),
    MIN_30("30 min", 30 * 60_000L),
    MIN_45("45 min", 45 * 60_000L),
    MIN_60("60 min", 60 * 60_000L),
    END_OF_EPISODE("End of Episode", -1L),
    ;

    fun next(): SleepTimerPreset {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }
}

/**
 * Universal Donghua OP/ED Skip & Sleep Timer engine for [eu.kanade.tachiyomi.ui.player.DonghuaPlayerActivity].
 *
 * Works across any source or local video without requiring external databases:
 * 1. Per-series learned OP memory: tapping "Skip OP" on Episode 1 stores the series' exact
 *    OP start timestamp & skip duration so Episodes 2+ auto-skip cleanly.
 * 2. Universal episode-length gated heuristic fallback ([3s..180s] on episodes >= 4 min).
 */
object SmartSkipController {

    private const val PREFS_NAME = "xianstream_series_intro_memory"
    private const val OP_WINDOW_START_MS = 3_000L
    private const val OP_WINDOW_END_MS = 180_000L
    private const val ED_WINDOW_BEFORE_END_MS = 90_000L
    private const val FADE_OUT_WINDOW_MS = 5_000L
    private const val LEARNED_WINDOW_TOLERANCE_MS = 12_000L

    fun recordSeriesOp(
        context: Context,
        mangaId: Long?,
        startMs: Long,
        skipSeconds: Int,
    ) {
        if (mangaId == null || mangaId <= 0L) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong("op_start_$mangaId", startMs.coerceIn(0L, OP_WINDOW_END_MS))
            .putInt("op_skip_$mangaId", skipSeconds.coerceIn(15, 180))
            .apply()
    }

    fun getLearnedSeriesOp(context: Context, mangaId: Long?): LearnedOpWindow? {
        if (mangaId == null || mangaId <= 0L) return null
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val start = prefs.getLong("op_start_$mangaId", -1L)
        if (start < 0L) return null
        val skip = prefs.getInt("op_skip_$mangaId", 85).coerceIn(15, 180)
        return LearnedOpWindow(startMs = start, skipSeconds = skip)
    }

    /** Returns true when auto-skip should fire automatically for the current playback position. */
    fun shouldAutoSkipOp(
        positionMs: Long,
        durationMs: Long,
        opAlreadySkipped: Boolean,
        learnedWindow: LearnedOpWindow?,
    ): Boolean {
        if (opAlreadySkipped || durationMs < 240_000L) return false
        return if (learnedWindow != null) {
            val low = (learnedWindow.startMs - 1_500L).coerceAtLeast(1_500L)
            val high = learnedWindow.startMs + LEARNED_WINDOW_TOLERANCE_MS
            positionMs in low..high
        } else {
            positionMs in OP_WINDOW_START_MS..OP_WINDOW_END_MS
        }
    }

    /** Returns true when the floating "Skip OP (+Xs)" pill should be displayed. */
    fun shouldShowSkipOpPill(
        positionMs: Long,
        durationMs: Long,
        opAlreadySkipped: Boolean,
    ): Boolean {
        if (opAlreadySkipped || durationMs < 240_000L) return false
        return positionMs in OP_WINDOW_START_MS..OP_WINDOW_END_MS
    }

    /** Returns true when the floating "Skip ED → Next Episode" pill should be displayed. */
    fun shouldShowSkipEdPill(
        positionMs: Long,
        durationMs: Long,
        hasNextEpisode: Boolean,
    ): Boolean {
        if (!hasNextEpisode || durationMs < 240_000L) return false
        val remaining = durationMs - positionMs
        return remaining in 6_000L..ED_WINDOW_BEFORE_END_MS
    }

    /**
     * Computes smooth volume attenuation (1.0f → 0.05f) during the final 5 seconds
     * of an active sleep timer before playback pauses cleanly.
     */
    fun computeSleepFadeVolume(remainingSleepMs: Long): Float {
        if (remainingSleepMs <= 0L) return 0.05f
        if (remainingSleepMs >= FADE_OUT_WINDOW_MS) return 1.0f
        return (remainingSleepMs.toFloat() / FADE_OUT_WINDOW_MS.toFloat()).coerceIn(0.05f, 1.0f)
    }

    fun formatSleepCountdown(preset: SleepTimerPreset, remainingMs: Long): String = when (preset) {
        SleepTimerPreset.OFF -> "Sleep"
        SleepTimerPreset.END_OF_EPISODE -> "Sleep: Ep End"
        else -> {
            val totalSec = (remainingMs.coerceAtLeast(0L) / 1_000L)
            val mins = totalSec / 60L
            val secs = totalSec % 60L
            "Sleep: %d:%02d".format(mins, secs)
        }
    }
}
