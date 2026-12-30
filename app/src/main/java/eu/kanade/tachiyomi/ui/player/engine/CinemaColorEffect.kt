package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import android.opengl.GLES20
import androidx.annotation.OptIn
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Real-time GPU color grading presets tuned for 3D xianxia donghua & OLED/LCD mobile displays.
 */
enum class CinemaColorPreset(
    val label: String,
    val badge: String,
    val shadowLift: Float,
    val contrast: Float,
    val saturation: Float,
    val warmth: Float,
) {
    STANDARD("Standard", "Color: Std", 0.0f, 1.0f, 1.0f, 0.0f),
    XIANXIA_VIVID("Xianxia Vivid", "Xianxia", 0.06f, 1.12f, 1.22f, 0.03f),
    OLED_DEEP("OLED Deep", "OLED", -0.04f, 1.18f, 1.10f, 0.0f),
    SHADOW_LIFT("Shadow Lift", "Night+", 0.18f, 1.04f, 1.06f, 0.04f),
    ;

    fun next(): CinemaColorPreset {
        val values = entries
        return values[(ordinal + 1) % values.size]
    }

    companion object {
        fun fromOrdinalSafe(ordinal: Int): CinemaColorPreset =
            entries.getOrElse(ordinal) { STANDARD }
    }
}

/**
 * Single-pass OpenGL ES 2.0 real-time cinema color grading & HDR-like shadow-lift shader.
 * Chains directly with [DebandDenoiseEffect] and [CasSharpenEffect] in [DonghuaFidelityEnhancer].
 */
@OptIn(UnstableApi::class)
class CinemaColorEffect(
    shadowLift: Float = 0.0f,
    contrast: Float = 1.0f,
    saturation: Float = 1.0f,
    warmth: Float = 0.0f,
) : GlEffect {

    val clampedShadowLift: Float = shadowLift.coerceIn(-0.25f, 0.35f)
    val clampedContrast: Float = contrast.coerceIn(0.75f, 1.40f)
    val clampedSaturation: Float = saturation.coerceIn(0.60f, 1.50f)
    val clampedWarmth: Float = warmth.coerceIn(-0.15f, 0.15f)

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return CinemaColorGlShaderProgram(
            useHdr = useHdr,
            shadowLift = clampedShadowLift,
            contrast = clampedContrast,
            saturation = clampedSaturation,
            warmth = clampedWarmth,
        )
    }

    private class CinemaColorGlShaderProgram(
        useHdr: Boolean,
        private val shadowLift: Float,
        private val contrast: Float,
        private val saturation: Float,
        private val warmth: Float,
    ) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {

        private val glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)

        init {
            glProgram.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
            )
            glProgram.setFloatsUniform("uTransformationMatrix", GlUtil.create4x4IdentityMatrix())
            glProgram.setFloatsUniform("uTexTransformationMatrix", GlUtil.create4x4IdentityMatrix())
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            return Size(inputWidth.coerceAtLeast(1), inputHeight.coerceAtLeast(1))
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex = */ 0)
            glProgram.setFloatUniform("uShadowLift", shadowLift)
            glProgram.setFloatUniform("uContrast", contrast)
            glProgram.setFloatUniform("uSaturation", saturation)
            glProgram.setFloatUniform("uWarmth", warmth)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        }

        override fun release() {
            super.release()
            runCatching { glProgram.delete() }
        }
    }

    companion object {
        private const val VERTEX_SHADER = """
            attribute vec4 aFramePosition;
            uniform mat4 uTransformationMatrix;
            uniform mat4 uTexTransformationMatrix;
            varying vec2 vTexSamplingCoord;
            void main() {
                gl_Position = uTransformationMatrix * aFramePosition;
                vec4 texCoord = vec4(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
                vTexSamplingCoord = (uTexTransformationMatrix * texCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTexSampler;
            uniform float uShadowLift;
            uniform float uContrast;
            uniform float uSaturation;
            uniform float uWarmth;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec4 px = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 c = px.rgb;

                // Luma-masked shadow lift (reveals dark cave/night fight detail without blowing out highlights)
                float luma = dot(c, vec3(0.299, 0.587, 0.114));
                float shadowMask = pow(clamp(1.0 - luma, 0.0, 1.0), 2.0);
                c = c + vec3(uShadowLift * shadowMask);

                // Midtone-centered contrast
                c = (c - 0.5) * uContrast + 0.5;

                // Luma-preserving saturation boost
                float newLuma = dot(c, vec3(0.299, 0.587, 0.114));
                c = mix(vec3(newLuma), c, uSaturation);

                // Subtle cinema warmth tint
                c.r += uWarmth;
                c.b -= uWarmth * 0.85;

                gl_FragColor = vec4(clamp(c, 0.0, 1.0), px.a);
            }
        """
    }
}
