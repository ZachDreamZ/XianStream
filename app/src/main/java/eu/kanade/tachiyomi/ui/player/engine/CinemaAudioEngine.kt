package eu.kanade.tachiyomi.ui.player.engine

import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import kotlin.math.roundToInt

/**
 * Cinema Audio DSP presets tuned for 3D Donghua mixes (Mandarin dialogue + orchestral OSTs).
 */
enum class CinemaAudioPreset(
    val label: String,
    val badge: String,
    val baseLoudnessGainMb: Int,
) {
    STANDARD("Standard Flat", "Flat", 0),
    VOICE("Dialogue Clarity", "Voice", 300),
    NIGHT("Night Mode", "Night", 650),
    EPIC_OST("Cinema OST", "OST", 200),
    ;

    fun next(): CinemaAudioPreset {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }

    companion object {
        fun fromOrdinalSafe(ordinal: Int): CinemaAudioPreset =
            entries.getOrElse(ordinal) { STANDARD }
    }
}

/**
 * Lifecycle-safe native Android audio DSP engine combining [Equalizer] and [LoudnessEnhancer].
 * Always call [release] from Activity.onDestroy() to avoid native AudioEffect leaks.
 */
@OptIn(UnstableApi::class)
class CinemaAudioEngine {

    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var boundSessionId: Int = C.AUDIO_SESSION_ID_UNSET

    fun apply(
        audioSessionId: Int,
        preset: CinemaAudioPreset,
        extraBoostEnabled: Boolean,
    ): Boolean {
        if (audioSessionId <= 0 || audioSessionId == C.AUDIO_SESSION_ID_UNSET) return false

        return runCatching {
            if (boundSessionId != audioSessionId) {
                releaseEffectsOnly()
                boundSessionId = audioSessionId
            }

            // 1. LoudnessEnhancer (preset base + optional +900 mB boost, capped at +1100 mB)
            val totalGainMb = computeLoudnessGainMb(preset, extraBoostEnabled)
            if (totalGainMb > 0 || loudnessEnhancer != null) {
                val enhancer = loudnessEnhancer ?: LoudnessEnhancer(audioSessionId).also {
                    loudnessEnhancer = it
                }
                enhancer.setTargetGain(totalGainMb)
                enhancer.enabled = totalGainMb > 0
            }

            // 2. Multi-band Equalizer mapped dynamically to device hardware bands
            val eqEnabled = preset != CinemaAudioPreset.STANDARD
            if (eqEnabled || equalizer != null) {
                val eq = equalizer ?: Equalizer(0, audioSessionId).also { equalizer = it }
                val range = eq.bandLevelRange
                val minMb = range.getOrElse(0) { -1500 }.toInt()
                val maxMb = range.getOrElse(1) { 1500 }.toInt()
                val bands = eq.numberOfBands.toInt()
                for (band in 0 until bands) {
                    val centerFreqHz = eq.getCenterFreq(band.toShort()) / 1000
                    val targetMb = computeBandLevelMb(centerFreqHz, preset, minMb, maxMb)
                    eq.setBandLevel(band.toShort(), targetMb.toShort())
                }
                eq.enabled = eqEnabled
            }
            true
        }.getOrDefault(false)
    }

    fun release() {
        releaseEffectsOnly()
        boundSessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun releaseEffectsOnly() {
        runCatching { equalizer?.release() }
        equalizer = null
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
    }

    companion object {
        private const val EXTRA_BOOST_MB = 900
        private const val MAX_SAFE_LOUDNESS_MB = 1100

        fun computeLoudnessGainMb(
            preset: CinemaAudioPreset,
            extraBoostEnabled: Boolean,
        ): Int {
            val extra = if (extraBoostEnabled) EXTRA_BOOST_MB else 0
            return (preset.baseLoudnessGainMb + extra).coerceIn(0, MAX_SAFE_LOUDNESS_MB)
        }

        /**
         * Pure-Kotlin frequency-band gain curve mapper supporting any device EQ band layout.
         */
        fun computeBandLevelMb(
            centerFreqHz: Int,
            preset: CinemaAudioPreset,
            minLevelMb: Int = -1500,
            maxLevelMb: Int = 1500,
        ): Int {
            val rawMb = when (preset) {
                CinemaAudioPreset.STANDARD -> 0
                CinemaAudioPreset.VOICE -> when {
                    centerFreqHz < 250 -> -250
                    centerFreqHz in 250..799 -> 50
                    centerFreqHz in 800..4200 -> 350
                    else -> 100
                }
                CinemaAudioPreset.NIGHT -> when {
                    centerFreqHz < 250 -> -400
                    centerFreqHz in 250..799 -> 100
                    centerFreqHz in 800..3600 -> 300
                    else -> -150
                }
                CinemaAudioPreset.EPIC_OST -> when {
                    centerFreqHz < 200 -> 350
                    centerFreqHz in 200..699 -> 100
                    centerFreqHz in 700..3999 -> 150
                    else -> 300
                }
            }
            return rawMb.toFloat().roundToInt().coerceIn(minLevelMb, maxLevelMb)
        }
    }
}
