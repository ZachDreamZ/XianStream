package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession

/**
 * Lifecycle-safe wrapper around Media3 [MediaSession] enabling lock-screen media controls,
 * Bluetooth AVRCP play/pause/skip buttons, and smoother Picture-in-Picture handoffs.
 */
class PlayerMediaSessionController {

    private var session: MediaSession? = null

    fun attach(context: Context, player: ExoPlayer) {
        release()
        session = runCatching {
            MediaSession.Builder(context.applicationContext, player)
                .setId("xianstream_${System.nanoTime()}")
                .build()
        }.getOrNull()
    }

    fun release() {
        runCatching { session?.release() }
        session = null
    }
}
