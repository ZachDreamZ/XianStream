package eu.kanade.tachiyomi.ui.player.engine

import android.graphics.Color
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import java.util.Locale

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
 * Explicit resolution cap options for the in-player Quality Picker on HLS/DASH adaptive streams.
 */
data class MediaTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean,
    val trackType: Int,
)

enum class ResolutionCap(
    val label: String,
    val badge: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
) {
    AUTO("Auto ABR", "Auto", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE),
    FHD_1080P("1080p+ Hi-Fi", "1080p+", Int.MAX_VALUE, Int.MAX_VALUE, Int.MAX_VALUE),
    HD_720P("720p Smooth", "720p", 1280, 720, 2_500_000),
    SD_480P("480p Saver", "480p", 854, 480, 1_100_000),
    LITE_360P("360p Ultra-Lite", "360p", 640, 360, 650_000),
}

enum class SubtitleEdgeStyle(val label: String, val badge: String) {
    OUTLINE("Box Outline", "Outline"),
    DROP_SHADOW("Cinema Shadow", "Shadow"),
    CLEAN("Clean Float", "Clean"),
    ;

    fun next(): SubtitleEdgeStyle = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromOrdinalSafe(ordinal: Int): SubtitleEdgeStyle =
            entries.getOrElse(ordinal) { OUTLINE }
    }
}

/**
 * Helper for live StreamQualityMode / ResolutionCap profiles, codec telemetry formatting,
 * Night Dimmer levels, and XianStream Subtitle Studio caption styling.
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

    fun applyResolutionCap(player: Player, cap: ResolutionCap) {
        val builder = player.trackSelectionParameters.buildUpon()
            .setForceLowestBitrate(false)
            .setForceHighestSupportedBitrate(cap == ResolutionCap.FHD_1080P)
            .setMaxVideoSize(cap.maxWidth, cap.maxHeight)
            .setMaxVideoBitrate(cap.maxBitrateBps)
        player.trackSelectionParameters = builder.build()
    }

    /** Keeps ResolutionCap HUD state synchronized when the user cycles StreamQualityMode. */
    fun syncResolutionCapForMode(mode: StreamQualityMode): ResolutionCap = when (mode) {
        StreamQualityMode.CINEMA_HIFI -> ResolutionCap.FHD_1080P
        StreamQualityMode.SMOOTH_1MBPS -> ResolutionCap.SD_480P
        StreamQualityMode.AUTO -> ResolutionCap.AUTO
    }

    /** Keeps StreamQualityMode HUD state synchronized when the user picks a ResolutionCap. */
    fun syncModeForResolutionCap(cap: ResolutionCap): StreamQualityMode = when (cap) {
        ResolutionCap.FHD_1080P -> StreamQualityMode.CINEMA_HIFI
        ResolutionCap.SD_480P, ResolutionCap.LITE_360P -> StreamQualityMode.SMOOTH_1MBPS
        ResolutionCap.AUTO, ResolutionCap.HD_720P -> StreamQualityMode.AUTO
    }

    /** Cycles the Night Dimmer scrim percent (0% -> 25% -> 45% -> 65% -> 0%). */
    fun nextNightDimmerPercent(current: Int): Int = when {
        current < 25 -> 25
        current < 45 -> 45
        current < 65 -> 65
        else -> 0
    }

    /** Cycles subtitle bottom padding percent (8% -> 14% -> 20% -> 5% -> 8%). */
    fun nextSubtitlePaddingPercent(current: Int): Int = when {
        current < 8 -> 8
        current < 14 -> 14
        current < 20 -> 20
        else -> 5
    }

    /** Formats active Media3 [Format] into a crisp telemetry badge like "1080p · HEVC" or "720p · H.264". */
    fun formatVideoBadge(height: Int, sampleMimeType: String?, codecs: String?): String? {
        if (height <= 0) return null
        val resLabel = when {
            height >= 2100 -> "4K"
            height >= 1400 -> "1440p"
            height >= 1000 -> "1080p"
            height >= 700 -> "720p"
            height >= 460 -> "480p"
            else -> "${height}p"
        }
        val raw = (codecs ?: sampleMimeType).orEmpty().lowercase()
        val codecLabel = when {
            "av01" in raw || "av1" in raw -> "AV1"
            "hvc1" in raw || "hev1" in raw || "hevc" in raw -> "HEVC"
            "vp09" in raw || "vp9" in raw -> "VP9"
            "avc1" in raw || "avc" in raw || "h264" in raw -> "H.264"
            else -> null
        }
        return if (codecLabel != null) "$resLabel · $codecLabel" else resLabel
    }

    fun formatVideoBadge(format: Format?): String? {
        if (format == null) return null
        return formatVideoBadge(format.height, format.sampleMimeType, format.codecs)
    }

    fun listMediaTracks(player: Player, trackType: Int): List<MediaTrackOption> {
        val result = mutableListOf<MediaTrackOption>()
        val groups = player.currentTracks.groups
        for (gIdx in 0 until groups.size) {
            val group = groups[gIdx]
            if (group.type != trackType) continue
            for (tIdx in 0 until group.length) {
                if (!group.isTrackSupported(tIdx)) continue
                val fmt = group.getTrackFormat(tIdx)
                val lang = fmt.language
                    ?.takeIf { it.isNotBlank() && it != "und" }
                    ?.let { Locale.forLanguageTag(it).getDisplayLanguage(Locale.ENGLISH) }
                    ?.replaceFirstChar { it.uppercase() }
                val raw = fmt.label?.takeIf { it.isNotBlank() }
                val label = when {
                    raw != null && lang != null && !raw.contains(lang, ignoreCase = true) -> "$lang ($raw)"
                    raw != null -> raw
                    lang != null -> lang
                    else -> if (trackType == C.TRACK_TYPE_AUDIO) {
                        "Audio ${result.size + 1}"
                    } else {
                        "Sub ${result.size + 1}"
                    }
                }
                result.add(
                    MediaTrackOption(
                        groupIndex = gIdx,
                        trackIndex = tIdx,
                        label = label,
                        isSelected = group.isTrackSelected(tIdx),
                        trackType = trackType,
                    ),
                )
            }
        }
        return result
    }

    fun selectMediaTrack(player: Player, option: MediaTrackOption) {
        val groups = player.currentTracks.groups
        if (option.groupIndex !in 0 until groups.size) return
        val group = groups[option.groupIndex]
        val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex))
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(option.trackType, false)
            .clearOverridesOfType(option.trackType)
            .addOverride(override)
            .build()
    }

    /**
     * Builds a high-readability CaptionStyleCompat with configurable edge & box style
     * so subtitles remain crisp over bright Donghua cultivation & battle VFX.
     */
    fun buildCaptionStyle(
        goldAccent: Boolean,
        edgeStyle: SubtitleEdgeStyle = SubtitleEdgeStyle.OUTLINE,
    ): CaptionStyleCompat {
        val fgColor = if (goldAccent) Color.rgb(232, 192, 106) else Color.WHITE
        val bgColor = when (edgeStyle) {
            SubtitleEdgeStyle.OUTLINE -> Color.argb(115, 13, 18, 20)
            SubtitleEdgeStyle.DROP_SHADOW -> Color.TRANSPARENT
            SubtitleEdgeStyle.CLEAN -> Color.TRANSPARENT
        }
        val edgeType = when (edgeStyle) {
            SubtitleEdgeStyle.OUTLINE -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
            SubtitleEdgeStyle.DROP_SHADOW -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            SubtitleEdgeStyle.CLEAN -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
        }
        return CaptionStyleCompat(
            /* foregroundColor = */ fgColor,
            /* backgroundColor = */ bgColor,
            /* windowColor = */ Color.TRANSPARENT,
            /* edgeType = */ edgeType,
            /* edgeColor = */ Color.rgb(9, 14, 16),
            /* typeface = */ Typeface.SANS_SERIF,
        )
    }
}
