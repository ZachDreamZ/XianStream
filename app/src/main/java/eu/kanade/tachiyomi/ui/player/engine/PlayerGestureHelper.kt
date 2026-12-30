package eu.kanade.tachiyomi.ui.player.engine

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class WarmFilterPreset(
    val label: String,
    val badge: String,
    val overlayArgb: Long,
) {
    OFF("Off", "Eye: OFF", 0x00000000L),
    WARM_EYE_CARE("Warm Eye-Care", "Eye: Warm", 0x22FF9E2CL),
    AMBER_NIGHT("Deep Amber", "Eye: Amber", 0x38FF6D00L),
    ;

    fun next(): WarmFilterPreset {
        val all = entries
        return all[(ordinal + 1) % all.size]
    }

    companion object {
        fun fromOrdinalSafe(ordinal: Int): WarmFilterPreset {
            return entries.getOrElse(ordinal) { OFF }
        }
    }
}

enum class DragGestureAxis {
    NONE,
    HORIZONTAL_SEEK,
    LEFT_BRIGHTNESS,
    RIGHT_VOLUME,
}

/**
 * Pure Kotlin gesture, scrubbing, hold-speed, and live cinema status strip helpers
 * for XianStream v6.1 Flagship Gesture & Immersion Suite.
 */
object PlayerGestureHelper {

    const val DOUBLE_TAP_STEP_MS = 10_000L
    const val DOUBLE_TAP_WINDOW_MS = 850L
    const val FULL_SWIPE_SEEK_WINDOW_MS = 90_000L

    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun lockDragAxis(
        totalDx: Float,
        totalDy: Float,
        startX: Float,
        screenWidthPx: Float,
        slopPx: Float = 24f,
    ): DragGestureAxis {
        val absX = abs(totalDx)
        val absY = abs(totalDy)
        if (absX < slopPx && absY < slopPx) return DragGestureAxis.NONE
        return if (absX > absY * 1.15f) {
            DragGestureAxis.HORIZONTAL_SEEK
        } else if (startX < screenWidthPx / 2f) {
            DragGestureAxis.LEFT_BRIGHTNESS
        } else {
            DragGestureAxis.RIGHT_VOLUME
        }
    }

    fun computeHorizontalSeekTargetMs(
        startPosMs: Long,
        totalDx: Float,
        screenWidthPx: Float,
        durationMs: Long,
    ): Long {
        if (durationMs <= 0L || screenWidthPx <= 0f) return startPosMs.coerceAtLeast(0L)
        val fraction = (totalDx / screenWidthPx).coerceIn(-1.5f, 1.5f)
        val deltaMs = (fraction * FULL_SWIPE_SEEK_WINDOW_MS).roundToLong()
        return (startPosMs + deltaMs).coerceIn(0L, durationMs)
    }

    fun computeAccumulatedDoubleTapMs(
        currentAccumMs: Long,
        lastTapMs: Long,
        nowMs: Long,
        isForward: Boolean,
    ): Long {
        val step = if (isForward) DOUBLE_TAP_STEP_MS else -DOUBLE_TAP_STEP_MS
        val sameDirection = (currentAccumMs > 0L && isForward) || (currentAccumMs < 0L && !isForward)
        return if (sameDirection && (nowMs - lastTapMs) in 0L..DOUBLE_TAP_WINDOW_MS) {
            currentAccumMs + step
        } else {
            step
        }
    }

    fun resolveLongPressHoldSpeed(isLeftHalf: Boolean): Pair<Float, String> {
        return if (isLeftHalf) {
            0.5f to "0.5x Slow-Mo"
        } else {
            2.0f to "2.0x Hold"
        }
    }

    fun formatLiveStatusStrip(
        nowEpochMs: Long,
        batteryPercent: Int?,
        remainingMs: Long,
        playbackSpeed: Float,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val nowTime = Instant.ofEpochMilli(nowEpochMs).atZone(zoneId)
        val parts = mutableListOf(TIME_FMT.format(nowTime))
        if (batteryPercent != null && batteryPercent in 0..100) {
            parts += "$batteryPercent%"
        }
        if (remainingMs > 0L) {
            val safeSpeed = playbackSpeed.coerceIn(0.25f, 4.0f)
            val wallRemainingMs = (remainingMs / safeSpeed).roundToLong()
            val endTime = Instant.ofEpochMilli(nowEpochMs + wallRemainingMs).atZone(zoneId)
            parts += "Ends ${TIME_FMT.format(endTime)}"
        }
        return parts.joinToString(" · ")
    }
}
