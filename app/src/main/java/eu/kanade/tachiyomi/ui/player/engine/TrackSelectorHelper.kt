package eu.kanade.tachiyomi.ui.player.engine

import android.graphics.Color
import android.graphics.Typeface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.CaptionStyleCompat
import eu.kanade.tachiyomi.source.model.Video
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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
 * Frame-rate & display refresh preference for smooth 60 FPS donghua playback.
 */
enum class FpsPreferenceMode(val label: String, val badge: String) {
    AUTO("Auto Match", "Auto FPS"),
    SMOOTH_60("60fps Priority", "60 FPS"),
    HIGH_REFRESH("Max Refresh Hz", "Max Hz"),
    ;

    fun next(): FpsPreferenceMode = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromOrdinalSafe(ordinal: Int): FpsPreferenceMode =
            entries.getOrElse(ordinal) { SMOOTH_60 }
    }
}

data class MediaTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val isSelected: Boolean,
    val trackType: Int,
)

data class VideoTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val bitrate: Int,
    val label: String,
    val isSelected: Boolean,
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
    HD_720P("720p Smooth", "720p", 1280, 720, 6_000_000),
    SD_480P("480p Saver", "480p", 854, 480, 2_500_000),
    LITE_360P("360p Ultra-Lite", "360p", 640, 360, 1_200_000),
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
 * Helper for live StreamQualityMode / ResolutionCap profiles, direct HLS/DASH video track
 * switching, 60 FPS preference & display refresh selection, codec telemetry formatting,
 * Night Dimmer levels, and XianStream Subtitle Studio caption styling.
 */
@OptIn(UnstableApi::class)
object TrackSelectorHelper {

    private const val LOW_BW_MAX_BITRATE_BPS = 1_500_000
    private const val LOW_BW_MAX_WIDTH = 1280
    private const val LOW_BW_MAX_HEIGHT = 720
    private val RESOLUTION_REGEX = Regex("(\\d{3,4})p", RegexOption.IGNORE_CASE)

    fun applyStreamQualityMode(player: Player, mode: StreamQualityMode) {
        val builder = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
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
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setForceLowestBitrate(false)
            .setForceHighestSupportedBitrate(cap == ResolutionCap.FHD_1080P)
            .setMaxVideoSize(cap.maxWidth, cap.maxHeight)
            .setMaxVideoBitrate(cap.maxBitrateBps)
        player.trackSelectionParameters = builder.build()
    }

    /**
     * Lists all supported adaptive HLS/DASH video variants from [player] sorted highest quality & FPS first.
     */
    fun listVideoTracks(player: Player): List<VideoTrackOption> {
        val result = mutableListOf<VideoTrackOption>()
        val groups = player.currentTracks.groups
        for (gIdx in 0 until groups.size) {
            val group = groups[gIdx]
            if (group.type != C.TRACK_TYPE_VIDEO) continue
            for (tIdx in 0 until group.length) {
                if (!group.isTrackSupported(tIdx)) continue
                val fmt = group.getTrackFormat(tIdx)
                val h = fmt.height.coerceAtLeast(0)
                val fps = fmt.frameRate.takeIf { it > 0f } ?: 0f
                val tier = displayHeight(fmt.width, h)
                val resText = when {
                    tier >= 2100 -> "4K"
                    tier > 0 -> "${tier}p"
                    else -> "Track ${result.size + 1}"
                }
                val fpsText = if (fps >= 45f) " ${fps.roundToInt()}fps" else ""
                result.add(
                    VideoTrackOption(
                        groupIndex = gIdx,
                        trackIndex = tIdx,
                        width = fmt.width.coerceAtLeast(0),
                        height = h,
                        frameRate = fps,
                        bitrate = fmt.bitrate.coerceAtLeast(0),
                        label = "$resText$fpsText",
                        isSelected = group.isTrackSelected(tIdx),
                    ),
                )
            }
        }
        return result.sortedWith(
            compareByDescending<VideoTrackOption> { it.height }
                .thenByDescending { it.frameRate }
                .thenByDescending { it.bitrate },
        )
    }

    /**
     * Forces ExoPlayer to switch immediately to the exact selected HLS/DASH [VideoTrackOption].
     */
    fun selectVideoTrack(player: Player, option: VideoTrackOption) {
        val groups = player.currentTracks.groups
        if (option.groupIndex !in 0 until groups.size) return
        val group = groups[option.groupIndex]
        val override = TrackSelectionOverride(group.mediaTrackGroup, listOf(option.trackIndex))
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setForceLowestBitrate(false)
            .setForceHighestSupportedBitrate(false)
            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .addOverride(override)
            .build()
    }

    /**
     * Clears any manual video track override and restores adaptive bitrate selection.
     */
    fun clearVideoTrackOverride(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
            .setForceLowestBitrate(false)
            .setForceHighestSupportedBitrate(false)
            .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .build()
    }

    /**
     * Pure selector for auto-picking a 60fps/HFR track without clobbering manual user track
     * overrides or exceeding an active [maxAllowedHeight] resolution cap.
     */
    fun pickAutoHfrTrack(
        tracks: List<VideoTrackOption>,
        currentHeight: Int?,
        hasManualVideoOverride: Boolean,
        maxAllowedHeight: Int = Int.MAX_VALUE,
    ): VideoTrackOption? {
        if (hasManualVideoOverride) return null
        val eligible = tracks.filter { it.frameRate >= 48f && it.height <= maxAllowedHeight }
        if (eligible.isEmpty()) return null
        return if (currentHeight != null && currentHeight <= maxAllowedHeight) {
            eligible.firstOrNull { it.height == currentHeight } ?: eligible.firstOrNull()
        } else {
            eligible.firstOrNull()
        }
    }

    /**
     * Applies 60 FPS / High-Refresh track & frame-rate pacing preferences to [ExoPlayer].
     * Respects manual user track overrides and any active [resolutionCap] so choosing a
     * quality track or cap is never silently overwritten on `onTracksChanged`.
     */
    fun applyFpsPreference(
        player: ExoPlayer,
        mode: FpsPreferenceMode,
        resolutionCap: ResolutionCap = ResolutionCap.AUTO,
    ) {
        val strategy = when (mode) {
            FpsPreferenceMode.AUTO -> C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS
            FpsPreferenceMode.SMOOTH_60, FpsPreferenceMode.HIGH_REFRESH -> C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
        }
        runCatching { player.setVideoChangeFrameRateStrategy(strategy) }

        if (mode == FpsPreferenceMode.SMOOTH_60 || mode == FpsPreferenceMode.HIGH_REFRESH) {
            val hasManualOverride = player.trackSelectionParameters.overrides.values
                .any { it.type == C.TRACK_TYPE_VIDEO }
            val tracks = listVideoTracks(player)
            val currentHeight = player.videoFormat?.height?.takeIf { it > 0 }
            val hfrCandidate = pickAutoHfrTrack(
                tracks = tracks,
                currentHeight = currentHeight,
                hasManualVideoOverride = hasManualOverride,
                maxAllowedHeight = resolutionCap.maxHeight,
            )
            if (hfrCandidate != null && !hfrCandidate.isSelected) {
                selectVideoTrack(player, hfrCandidate)
            }
        }
    }

    /**
     * Parses a height hint (e.g. 1080, 720, 480, 360) from an extension [Video.quality] label.
     */
    fun parseQualityHeight(label: String): Int {
        val lower = label.lowercase(Locale.US)
        if ("4k" in lower || "2160" in lower) return 2160
        if ("1440" in lower || "2k" in lower) return 1440
        RESOLUTION_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        return when {
            "fhd" in lower || "full hd" in lower -> 1080
            "hd" in lower -> 720
            "sd" in lower -> 480
            else -> 0
        }
    }

    fun isSixtyFpsLabel(label: String): Boolean {
        val lower = label.lowercase(Locale.US)
        return "60fps" in lower || "60 fps" in lower || "p60" in lower || "hfr" in lower
    }

    /**
     * When a source provides separate [Video] URLs per quality (non-adaptive MP4/single-variant HLS),
     * resolves the best index in [videos] matching the requested [cap] and [prefer60Fps] flag.
     */
    fun findBestVideoIndexForCap(
        videos: List<Video>,
        cap: ResolutionCap,
        prefer60Fps: Boolean = false,
    ): Int? {
        if (videos.size <= 1) return null
        val parsed = videos.mapIndexed { idx, video ->
            Triple(idx, parseQualityHeight(video.quality), isSixtyFpsLabel(video.quality))
        }
        val targetMaxHeight = when (cap) {
            ResolutionCap.AUTO, ResolutionCap.FHD_1080P -> Int.MAX_VALUE
            ResolutionCap.HD_720P -> 720
            ResolutionCap.SD_480P -> 480
            ResolutionCap.LITE_360P -> 360
        }
        val underCap = parsed.filter { (_, h, _) -> h > 0 && h <= targetMaxHeight }
        val pool = if (underCap.isNotEmpty()) underCap else parsed.filter { it.second > 0 }
        if (pool.isEmpty()) return null
        val best = pool.maxWithOrNull(
            compareBy<Triple<Int, Int, Boolean>> { it.second }
                .thenBy { if (prefer60Fps && it.third) 1 else 0 },
        )
        return best?.first
    }

    /**
     * Selects the optimal refresh rate (Hz) from [supportedRatesHz] for [mode]:
     * - [FpsPreferenceMode.SMOOTH_60]: prefers 60Hz (or 120Hz 2x multiple if 60Hz unavailable, else closest).
     * - [FpsPreferenceMode.HIGH_REFRESH]: picks the highest available refresh rate (90/120/144Hz).
     * - [FpsPreferenceMode.AUTO]: returns null (let system decide).
     */
    fun selectBestRefreshRateHz(supportedRatesHz: List<Float>, mode: FpsPreferenceMode): Float? {
        val valid = supportedRatesHz.filter { it > 0f }
        if (valid.isEmpty()) return null
        return when (mode) {
            FpsPreferenceMode.AUTO -> null
            FpsPreferenceMode.HIGH_REFRESH -> valid.maxOrNull()
            FpsPreferenceMode.SMOOTH_60 -> {
                valid.firstOrNull { abs(it - 60f) <= 1.5f }
                    ?: valid.firstOrNull { abs(it - 120f) <= 2.0f }
                    ?: valid.minByOrNull { abs(it - 60f) }
            }
        }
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

    // Cinemascope encodes omit the letterbox bars. Infer the tier only for standard
    // frame widths and plausible crops; keep actual dimensions for track selection.
    private fun displayHeight(width: Int, height: Int): Int {
        val tier = when (width) {
            3840 -> 2160
            2560 -> 1440
            1920 -> 1080
            1280 -> 720
            854 -> 480
            640 -> 360
            else -> return height
        }
        return if (height in (width * 2 / 5)..tier) tier else height
    }

    /** Formats active Media3 [Format] into a crisp telemetry badge like "1080p · 60fps · HEVC". */
    fun formatVideoBadge(
        height: Int,
        sampleMimeType: String?,
        codecs: String?,
        frameRate: Float = Format.NO_VALUE.toFloat(),
        width: Int = Format.NO_VALUE,
    ): String? {
        if (height <= 0) return null
        val resLabel = when (val tier = displayHeight(width, height)) {
            in 2100..Int.MAX_VALUE -> "4K"
            in 1400..2099 -> "1440p"
            in 1000..1399 -> "1080p"
            in 700..999 -> "720p"
            in 460..699 -> "480p"
            else -> "${tier}p"
        }
        val raw = (codecs ?: sampleMimeType).orEmpty().lowercase()
        val codecLabel = when {
            "av01" in raw || "av1" in raw -> "AV1"
            "hvc1" in raw || "hev1" in raw || "hevc" in raw -> "HEVC"
            "vp09" in raw || "vp9" in raw -> "VP9"
            "avc1" in raw || "avc" in raw || "h264" in raw -> "H.264"
            else -> null
        }
        val fpsLabel = if (frameRate > 1f) "${frameRate.roundToInt()}fps" else null
        return listOfNotNull(resLabel, fpsLabel, codecLabel).joinToString(" · ")
    }

    fun formatVideoBadge(format: Format?): String? {
        if (format == null) return null
        return formatVideoBadge(format.height, format.sampleMimeType, format.codecs, format.frameRate, format.width)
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
