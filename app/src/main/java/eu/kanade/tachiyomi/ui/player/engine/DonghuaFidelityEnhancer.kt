package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.exoplayer.ExoPlayer

/**
 * Hardware GPU video fidelity profiles powered by Media3 [Effect] (OpenGL ES 2.0/3.0).
 * Works across Android 8 (API 26) through Android 16 (API 36) to lift low-bitrate 360p/480p
 * compression haze and restore crisp ink outlines & vibrant donghua colors without CPU overhead.
 */
enum class FidelityPreset(val label: String, val badge: String) {
    ORIGINAL("Original", "Orig"),
    CRISP_360P("Crisp 360p+", "Crisp"),
    CINEMA_VIVID("Cinema Vivid", "Vivid"),
    ;

    fun next(): FidelityPreset {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }

    companion object {
        fun fromOrdinalSafe(ordinal: Int): FidelityPreset =
            entries.getOrElse(ordinal) { ORIGINAL }
    }
}

@OptIn(UnstableApi::class)
object DonghuaFidelityEnhancer {

    fun buildEffects(preset: FidelityPreset): List<Effect> = when (preset) {
        FidelityPreset.ORIGINAL -> emptyList()
        FidelityPreset.CRISP_360P -> listOf(
            Contrast(0.10f),
            HslAdjustment.Builder()
                .adjustSaturation(8f)
                .build(),
        )
        FidelityPreset.CINEMA_VIVID -> listOf(
            Contrast(0.16f),
            HslAdjustment.Builder()
                .adjustSaturation(16f)
                .adjustLightness(2f)
                .build(),
        )
    }

    /**
     * Applies GPU video fidelity effects safely; returns false and falls back cleanly on
     * devices whose GPU/emulator lacks OpenGL ES video-effect support.
     */
    fun apply(player: ExoPlayer, preset: FidelityPreset): Boolean = runCatching {
        player.setVideoEffects(buildEffects(preset))
        true
    }.getOrDefault(false)
}
