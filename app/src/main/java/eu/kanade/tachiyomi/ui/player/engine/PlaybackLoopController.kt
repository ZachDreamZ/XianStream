package eu.kanade.tachiyomi.ui.player.engine

import java.util.Locale
import kotlin.math.roundToLong

/**
 * Pure-Kotlin state machine for A-B scene looping and frame-accurate stepping (-1f / +1f).
 */
sealed class AbLoopState {
    data object Inactive : AbLoopState()
    data class MarkingA(val startMs: Long) : AbLoopState()
    data class Active(val startMs: Long, val endMs: Long) : AbLoopState()
}

object PlaybackLoopController {

    const val MIN_LOOP_SPAN_MS = 500L
    const val DEFAULT_FRAME_STEP_MS = 42L // ~23.976 / 24 fps standard donghua cadence
    private const val MIN_FRAME_STEP_MS = 8L // 120 fps ceiling
    private const val MAX_FRAME_STEP_MS = 100L // 10 fps floor

    /**
     * Cycles A-B loop state: Inactive -> MarkingA(pos) -> Active(a, b) -> Inactive.
     * Auto-swaps if B < A and enforces [MIN_LOOP_SPAN_MS].
     */
    fun togglePoint(
        currentState: AbLoopState,
        currentPosMs: Long,
        durationMs: Long,
    ): AbLoopState {
        val safePos = currentPosMs.coerceAtLeast(0L)
        return when (currentState) {
            is AbLoopState.Inactive -> AbLoopState.MarkingA(safePos)
            is AbLoopState.MarkingA -> {
                val rawA = minOf(currentState.startMs, safePos)
                val rawB = maxOf(currentState.startMs, safePos)
                val enforcedB = if (rawB - rawA < MIN_LOOP_SPAN_MS) {
                    val target = rawA + MIN_LOOP_SPAN_MS
                    if (durationMs > 0L) target.coerceAtMost(durationMs) else target
                } else {
                    rawB
                }
                if (enforcedB - rawA < MIN_LOOP_SPAN_MS) {
                    AbLoopState.Inactive
                } else {
                    AbLoopState.Active(startMs = rawA, endMs = enforcedB)
                }
            }
            is AbLoopState.Active -> AbLoopState.Inactive
        }
    }

    /**
     * Returns the seek target (startMs) if playback has reached or passed the loop end point.
     */
    fun resolveLoopSeekTargetMs(state: AbLoopState, currentPosMs: Long): Long? {
        if (state !is AbLoopState.Active) return null
        return if (currentPosMs >= state.endMs) state.startMs else null
    }

    /**
     * Computes exact millisecond step for 1 video frame based on detected stream frame rate.
     */
    fun computeFrameStepMs(frameRateHz: Float): Long {
        if (!frameRateHz.isFinite() || frameRateHz <= 0f) return DEFAULT_FRAME_STEP_MS
        return (1000.0 / frameRateHz.toDouble())
            .roundToLong()
            .coerceIn(MIN_FRAME_STEP_MS, MAX_FRAME_STEP_MS)
    }

    /**
     * Returns the new clamped playback position when stepping forward or backward by one frame.
     */
    fun stepPositionMs(
        currentPosMs: Long,
        durationMs: Long,
        frameRateHz: Float,
        forward: Boolean,
    ): Long {
        val step = computeFrameStepMs(frameRateHz)
        val delta = if (forward) step else -step
        val raw = (currentPosMs + delta).coerceAtLeast(0L)
        return if (durationMs > 0L) raw.coerceAtMost(durationMs) else raw
    }

    fun formatBadge(state: AbLoopState): String = when (state) {
        is AbLoopState.Inactive -> "A-B"
        is AbLoopState.MarkingA -> "A: ${formatShortTime(state.startMs)} → ?"
        is AbLoopState.Active -> "LOOP ${formatShortTime(state.startMs)}-${formatShortTime(state.endMs)}"
    }

    private fun formatShortTime(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(Locale.US, "%d:%02d", min, sec)
    }
}
