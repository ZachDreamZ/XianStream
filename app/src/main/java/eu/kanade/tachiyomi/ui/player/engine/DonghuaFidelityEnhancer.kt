package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Contrast
import androidx.media3.effect.HslAdjustment
import androidx.media3.exoplayer.ExoPlayer

/**
 * Hardware GPU video fidelity profiles powered by Media3 [Effect] (OpenGL ES 2.0/3.0).
 * Combines 4-tap edge-preserving De-Banding & Dark-Scene Denoise, 5-tap CAS
 * Contrast-Adaptive Sharpening, and real-time Cinema Color Grading without CPU load.
 */
enum class FidelityPreset(val label: String, val badge: String) {
    ORIGINAL("Original", "Orig"),
    CRISP_360P("Crisp 360p+", "Crisp"),
    CINEMA_VIVID("Cinema Vivid", "Vivid"),
    DEBAND_CLEAN("De-Band Clean", "DeBand"),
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

    fun buildEffects(
        preset: FidelityPreset,
        colorPreset: CinemaColorPreset = CinemaColorPreset.STANDARD,
    ): List<Effect> {
        val base = when (preset) {
            FidelityPreset.ORIGINAL -> emptyList()
            FidelityPreset.CRISP_360P -> listOf(
                DebandDenoiseEffect(strength = 0.35f),
                CasSharpenEffect(sharpness = 0.55f),
                Contrast(0.08f),
                HslAdjustment.Builder()
                    .adjustSaturation(8f)
                    .build(),
            )
            FidelityPreset.CINEMA_VIVID -> listOf(
                DebandDenoiseEffect(strength = 0.30f),
                CasSharpenEffect(sharpness = 0.35f),
                Contrast(0.14f),
                HslAdjustment.Builder()
                    .adjustSaturation(16f)
                    .adjustLightness(2f)
                    .build(),
            )
            FidelityPreset.DEBAND_CLEAN -> listOf(
                DebandDenoiseEffect(strength = 0.70f),
                CasSharpenEffect(sharpness = 0.25f),
            )
        }
        val colorEffect = if (colorPreset != CinemaColorPreset.STANDARD) {
            listOf(
                CinemaColorEffect(
                    shadowLift = colorPreset.shadowLift,
                    contrast = colorPreset.contrast,
                    saturation = colorPreset.saturation,
                    warmth = colorPreset.warmth,
                ),
            )
        } else {
            emptyList()
        }
        return base + colorEffect
    }

    /**
     * Applies GPU video fidelity & cinema color effects safely; returns false and falls back cleanly on
     * devices whose GPU/emulator lacks OpenGL ES video-effect support.
     */
    fun apply(
        player: ExoPlayer,
        preset: FidelityPreset,
        colorPreset: CinemaColorPreset = CinemaColorPreset.STANDARD,
    ): Boolean = runCatching {
        player.setVideoEffects(buildEffects(preset, colorPreset))
        true
    }.getOrDefault(false)
}
