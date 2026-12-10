package eu.kanade.tachiyomi.ui.player.engine

import android.graphics.Color
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat

/**
 * Live bandwidth & visual fidelity profiles switchable inside the Jade & Ink player HUD.
 */
enum class StreamQualityMode(val label: String, val badge: String) {
    AUTO("Auto ABR", "Auto"),
    SMOOTH_1MBPS("1 Mbps Smooth", "1M Smooth"),
    CINEMA_HIFI("Cinema Hi-Fi", "Hi-Fi"),
    ;

    fun next(): StreamQualityMode {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }
}

/**
 * Helper for live StreamQualityMode profiles and XianStream Jade & Gold caption styling.
 */
@OptIn(UnstableApi::class)
object TrackSelectorHelper {

    private const val LOW_BW_MAX_BITRATE_BPS = 1_100_000
    private const val LOW_BW_MAX_WIDTH = 1280
    private const val LOW_BW_MAX_HEIGHT = 720

    fun applyStreamQualityMode(player: Player, mode: StreamQualityMode) {
        val builder = player.trackSelectionParameters.buildUpon()
        when (mode) {
            StreamQualityMode.AUTO -> {
                builder
                    .setForceHighestSupportedBitrate(false)
                    .setForceLowestBitrate(false)
                    .setMaxVideoBitrate(Int.MAX_VALUE)
                    .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            }
            StreamQualityMode.SMOOTH_1MBPS -> {
                builder
                    .setForceHighestSupportedBitrate(false)
                    .setForceLowestBitrate(false)
                    .setMaxVideoBitrate(LOW_BW_MAX_BITRATE_BPS)
                    .setMaxVideoSize(LOW_BW_MAX_WIDTH, LOW_BW_MAX_HEIGHT)
            }
            StreamQualityMode.CINEMA_HIFI -> {
                builder
                    .setForceHighestSupportedBitrate(true)
                    .setForceLowestBitrate(false)
                    .setMaxVideoBitrate(Int.MAX_VALUE)
                    .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            }
        }
        player.trackSelectionParameters = builder.build()
    }

    /**
     * Builds a high-readability CaptionStyleCompat with thick dark drop-outline so
     * subtitles remain crisp over bright Donghua cultivation & battle VFX.
     */
    fun buildCaptionStyle(goldAccent: Boolean): CaptionStyleCompat {
        val fgColor = if (goldAccent) Color.rgb(232, 192, 106) else Color.WHITE
        return CaptionStyleCompat(
            /* foregroundColor = */ fgColor,
            /* backgroundColor = */ Color.argb(115, 13, 18, 20),
            /* windowColor = */ Color.TRANSPARENT,
            /* edgeType = */ CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            /* edgeColor = */ Color.rgb(9, 14, 16),
            /* typeface = */ Typeface.SANS_SERIF,
        )
    }
}
