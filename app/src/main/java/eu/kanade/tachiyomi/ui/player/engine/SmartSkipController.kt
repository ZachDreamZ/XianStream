package eu.kanade.tachiyomi.ui.player.engine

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
 * Smart Donghua OP/ED Skip & Sleep Timer logic for [eu.kanade.tachiyomi.ui.player.DonghuaPlayerActivity].
 */
object SmartSkipController {

    private const val OP_WINDOW_START_MS = 3_000L
    private const val OP_WINDOW_END_MS = 180_000L
    private const val ED_WINDOW_BEFORE_END_MS = 90_000L
    private const val FADE_OUT_WINDOW_MS = 5_000L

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
