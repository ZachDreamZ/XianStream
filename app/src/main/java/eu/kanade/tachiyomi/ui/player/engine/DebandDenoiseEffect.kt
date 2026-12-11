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
 * Lightweight 4-tap edge-preserving OpenGL ES de-banding & dark-scene denoise shader for Media3.
 *
 * Smooths 8-bit compression gradient banding and macroblocking in dark donghua night skies
 * and cultivation-aura gradients while strictly preserving high-contrast character lineart.
 */
@OptIn(UnstableApi::class)
class DebandDenoiseEffect(strength: Float = 0.6f) : GlEffect {

    val clampedStrength: Float = strength.coerceIn(0f, 1f)

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return DebandGlShaderProgram(useHdr = useHdr, strength = clampedStrength)
    }

    private class DebandGlShaderProgram(
        useHdr: Boolean,
        private val strength: Float,
    ) : BaseGlShaderProgram(useHdr, /* texturePoolCapacity = */ 1) {

        private val glProgram = GlProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        private var texelW = 1f / 1280f
        private var texelH = 1f / 720f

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
            val w = inputWidth.coerceAtLeast(1)
            val h = inputHeight.coerceAtLeast(1)
            texelW = 1f / w.toFloat()
            texelH = 1f / h.toFloat()
            return Size(w, h)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex = */ 0)
            glProgram.setFloatsUniform("uTexelSize", floatArrayOf(texelW, texelH))
            glProgram.setFloatUniform("uStrength", strength)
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
            uniform vec2 uTexelSize;
            uniform float uStrength;
            varying vec2 vTexSamplingCoord;

            void main() {
                vec4 center = texture2D(uTexSampler, vTexSamplingCoord);
                vec3 c = center.rgb;
                vec2 d = uTexelSize * 2.5;
                vec3 s1 = texture2D(uTexSampler, vTexSamplingCoord + vec2(-d.x, -d.y)).rgb;
                vec3 s2 = texture2D(uTexSampler, vTexSamplingCoord + vec2( d.x, -d.y)).rgb;
                vec3 s3 = texture2D(uTexSampler, vTexSamplingCoord + vec2(-d.x,  d.y)).rgb;
                vec3 s4 = texture2D(uTexSampler, vTexSamplingCoord + vec2( d.x,  d.y)).rgb;

                vec3 avg = (s1 + s2 + s3 + s4) * 0.25;
                vec3 diff = abs(c - avg);
                float maxDiff = max(diff.r, max(diff.g, diff.b));
                float luma = dot(c, vec3(0.299, 0.587, 0.114));
                float darkBoost = 1.0 + (1.0 - smoothstep(0.05, 0.45, luma)) * 0.45;
                float threshold = 0.032 * darkBoost;
                float blend = (1.0 - smoothstep(threshold * 0.35, threshold, maxDiff)) * uStrength;
                vec3 clean = mix(c, avg, clamp(blend, 0.0, 0.85));
                gl_FragColor = vec4(clamp(clean, 0.0, 1.0), center.a);
            }
        """
    }
}
