package eu.kanade.tachiyomi.ui.player.engine

/**
 * Pure decision helper for XianStream v6.3–v6.5 resilient playback guards:
 * - Auto-reconnect when network drops mid-stream and recovers.
 * - Audio-becoming-noisy (Bluetooth/headphone disconnect) safety pause.
 * - Background audio-only playback persistence & PiP aspect-ratio bounds.
 */
object PlaybackResilienceController {

    const val MIN_RECONNECT_COOLDOWN_MS = 3_000L

    fun shouldAutoReconnect(
        isPlayingOffline: Boolean,
        hadNetworkFailure: Boolean,
        isCurrentlyPlaying: Boolean,
        elapsedSinceLastAttemptMs: Long,
    ): Boolean {
        if (isPlayingOffline || !hadNetworkFailure || isCurrentlyPlaying) return false
        return elapsedSinceLastAttemptMs >= MIN_RECONNECT_COOLDOWN_MS
    }

    fun shouldPauseOnBackground(
        isInPictureInPictureMode: Boolean,
        backgroundAudioEnabled: Boolean,
    ): Boolean {
        return !isInPictureInPictureMode && !backgroundAudioEnabled
    }

    /**
     * Clamps video dimensions to Android Picture-in-Picture's allowed aspect ratio
     * range `[0.4184, 2.39]` (returning `16 to 9` when dimensions are unavailable).
     */
    fun clampPipAspectRatio(videoWidth: Int, videoHeight: Int): Pair<Int, Int> {
        if (videoWidth <= 0 || videoHeight <= 0) return 16 to 9
        val ratio = videoWidth.toDouble() / videoHeight.toDouble()
        return when {
            ratio < 0.45 -> 9 to 20
            ratio > 2.35 -> 235 to 100
            else -> videoWidth to videoHeight
        }
    }

    /**
     * Canonical MediaItem ID shared by active playback and preloaded next-episode queueing
     * so gapless transitions never trigger a redundant player reload.
     */
    fun buildMediaId(
        episodeId: Long?,
        streamUrl: String,
        subtitleOffsetMs: Int = 0,
        extraSubtitleCount: Int = 0,
    ): String {
        return "${episodeId ?: 0L}:$streamUrl:$subtitleOffsetMs:$extraSubtitleCount"
    }

    /**
     * Canonical GPU shader effect key matching [FidelityPreset.name] and [CinemaColorPreset.name]
     * so initial startup with ORIGINAL + STANDARD never issues a redundant setVideoEffects reset.
     */
    fun buildEffectKey(fidelityPresetName: String, cinemaColorPresetName: String): String {
        return "$fidelityPresetName:$cinemaColorPresetName"
    }

    /**
     * Prevents the player controls overlay from auto-hiding while the user is actively scrubbing
     * the seekbar or while any bottom sheet is open.
     */
    fun shouldAutoHideControls(
        controlsVisible: Boolean,
        isPlaying: Boolean,
        anySheetOpen: Boolean,
        isScrubbing: Boolean,
        touchExplorationEnabled: Boolean = false,
    ): Boolean {
        return controlsVisible && isPlaying && !anySheetOpen && !isScrubbing && !touchExplorationEnabled
    }

    /**
     * Computes top padding (dp) for the dual-language secondary subtitle pill so it clears
     * the top controls bar and gesture toast banner when visible.
     */
    fun computeDualSubTopPaddingDp(
        controlsVisible: Boolean,
        isLocked: Boolean,
        hasGestureBanner: Boolean,
    ): Int {
        return when {
            controlsVisible && !isLocked && hasGestureBanner -> 104
            controlsVisible && !isLocked -> 96
            hasGestureBanner -> 104
            else -> 14
        }
    }
}

/**
 * Orientation preference for [eu.kanade.tachiyomi.ui.player.DonghuaPlayerActivity].
 * Defaults to [AUTO] so users can watch in portrait or landscape naturally, with 1-tap toggle.
 */
enum class PlayerOrientationMode(val prefValue: String, val label: String) {
    AUTO("auto", "Auto"),
    PORTRAIT("portrait", "Portrait"),
    LANDSCAPE("landscape", "Landscape"),
    ;

    companion object {
        fun fromPrefValue(value: String?): PlayerOrientationMode =
            entries.firstOrNull { it.prefValue == value } ?: AUTO

        fun toggleFromCurrent(isCurrentlyPortrait: Boolean): PlayerOrientationMode =
            if (isCurrentlyPortrait) LANDSCAPE else PORTRAIT
    }
}
