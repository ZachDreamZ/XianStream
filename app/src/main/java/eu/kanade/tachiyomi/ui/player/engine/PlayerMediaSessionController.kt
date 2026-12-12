package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * Lifecycle-safe wrapper around Android's native [MediaSession] enabling lock-screen controls,
 * Bluetooth AVRCP play/pause/seek/next/prev buttons, metadata display, and smooth Picture-in-Picture
 * handoffs without pulling in legacy support-library transitive dependencies.
 */
class PlayerMediaSessionController {

    private var session: MediaSession? = null
    private var attachedPlayer: ExoPlayer? = null
    private var playerListener: Player.Listener? = null

    fun attach(
        context: Context,
        player: ExoPlayer,
        onSkipNext: (() -> Unit)? = null,
        onSkipPrevious: (() -> Unit)? = null,
    ) {
        release()
        try {
            val mediaSession = MediaSession(context.applicationContext, SESSION_TAG).apply {
                setCallback(
                    object : MediaSession.Callback() {
                        override fun onPlay() {
                            player.play()
                        }

                        override fun onPause() {
                            player.pause()
                        }

                        override fun onStop() {
                            player.pause()
                        }

                        override fun onSeekTo(pos: Long) {
                            player.seekTo(pos.coerceAtLeast(0L))
                        }

                        override fun onFastForward() {
                            val dur = player.duration.coerceAtLeast(0L)
                            player.seekTo((player.currentPosition + 10_000L).coerceAtMost(dur))
                        }

                        override fun onRewind() {
                            player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                        }

                        override fun onSkipToNext() {
                            onSkipNext?.invoke()
                        }

                        override fun onSkipToPrevious() {
                            onSkipPrevious?.invoke()
                        }
                    },
                )
                isActive = true
            }
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    syncState(mediaSession, player)
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    syncState(mediaSession, player)
                }
            }
            player.addListener(listener)
            session = mediaSession
            attachedPlayer = player
            playerListener = listener
            syncState(mediaSession, player)
        } catch (_: Throwable) {
            release()
        }
    }

    fun updateMetadata(
        seriesTitle: String,
        episodeTitle: String,
        durationMs: Long,
    ) {
        val mediaSession = session ?: return
        try {
            val builder = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, episodeTitle.ifBlank { seriesTitle })
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, episodeTitle.ifBlank { seriesTitle })
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, seriesTitle)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, seriesTitle)
            if (durationMs > 0L) {
                builder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            }
            mediaSession.setMetadata(builder.build())
        } catch (_: Throwable) {
            // Ignore transient metadata update errors.
        }
    }

    private fun syncState(mediaSession: MediaSession, player: ExoPlayer) {
        try {
            val state = when {
                player.playbackState == Player.STATE_BUFFERING -> PlaybackState.STATE_BUFFERING
                player.isPlaying -> PlaybackState.STATE_PLAYING
                player.playbackState == Player.STATE_ENDED -> PlaybackState.STATE_STOPPED
                else -> PlaybackState.STATE_PAUSED
            }
            val playbackState = PlaybackState.Builder()
                .setActions(SUPPORTED_ACTIONS)
                .setState(
                    state,
                    player.currentPosition.coerceAtLeast(0L),
                    player.playbackParameters.speed,
                )
                .build()
            mediaSession.setPlaybackState(playbackState)
        } catch (_: Throwable) {
            // Ignore transient session state errors during teardown.
        }
    }

    fun release() {
        val listener = playerListener
        if (listener != null) {
            try {
                attachedPlayer?.removeListener(listener)
            } catch (_: Throwable) {
                // Ignore cleanup errors.
            }
        }
        playerListener = null
        attachedPlayer = null
        try {
            session?.isActive = false
            session?.release()
        } catch (_: Throwable) {
            // Ignore cleanup errors.
        }
        session = null
    }

    private companion object {
        const val SESSION_TAG = "XianStreamPlayerSession"
        const val SUPPORTED_ACTIONS =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_FAST_FORWARD or
                PlaybackState.ACTION_REWIND or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS
    }
}
