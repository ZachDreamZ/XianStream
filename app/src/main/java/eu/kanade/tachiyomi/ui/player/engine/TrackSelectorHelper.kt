package eu.kanade.tachiyomi.ui.player.engine

import android.graphics.Color
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import java.util.Locale

data class SelectableTrack(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean,
    val trackType: Int,
)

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
 * Helper for listing and switching Media3 Audio (Mandarin/Cantonese/JP/EN),
 * Subtitle (.srt/.ass/.vtt/embedded) tracks, live StreamQualityMode profiles,
 * and XianStream Jade & Gold caption styling.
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

    fun listTracks(player: Player, trackType: Int): List<SelectableTrack> {
        val result = mutableListOf<SelectableTrack>()
        val groups = player.currentTracks.groups
        for (gIdx in 0 until groups.size) {
            val group = groups[gIdx]
            if (group.type != trackType) continue
            for (tIdx in 0 until group.length) {
                if (!group.isTrackSupported(tIdx)) continue
                val fmt = group.getTrackFormat(tIdx)
                val langName = fmt.language
                    ?.takeIf { it.isNotBlank() && it != "und" }
                    ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
                    ?.replaceFirstChar { it.uppercase() }
                val rawLabel = fmt.label?.takeIf { it.isNotBlank() }
                val display = when {
                    rawLabel != null && langName != null && !rawLabel.contains(langName, ignoreCase = true) ->
                        "$langName ($rawLabel)"
                    rawLabel != null -> rawLabel
                    langName != null -> langName
                    else -> if (trackType == C.TRACK_TYPE_AUDIO) {
                        "Audio ${result.size + 1}"
                    } else {
                        "Subtitle ${result.size + 1}"
                    }
                }
                result.add(
                    SelectableTrack(
                        groupIndex = gIdx,
                        trackIndex = tIdx,
                        label = display,
                        isSelected = group.isTrackSelected(tIdx),
                        trackType = trackType,
                    ),
                )
            }
        }
        return result
    }

    fun selectTrack(player: Player, track: SelectableTrack) {
        val groups = player.currentTracks.groups
        if (track.groupIndex !in 0 until groups.size) return
        val group: Tracks.Group = groups[track.groupIndex]
        val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(track.trackIndex))
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(track.trackType, false)
            .clearOverridesOfType(track.trackType)
            .addOverride(override)
            .build()
    }

    fun disableSubtitles(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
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
