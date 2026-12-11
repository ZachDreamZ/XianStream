package eu.kanade.tachiyomi.ui.player.engine

/**
 * Pure decision helper for XianStream v6.3 resilient playback guards:
 * - Auto-reconnect when network drops mid-stream and recovers.
 * - Audio-becoming-noisy (Bluetooth/headphone disconnect) safety pause.
 * - Background audio-only playback persistence.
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
}
