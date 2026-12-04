package com.dik.videoedit.videoprocessing

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Chroma key (layar hijau/biru): piksel yang warnanya mirip [keyColor] dibuat transparan.
 *
 * @param similarity jarak warna (ruang Cb/Cr) yang sepenuhnya dibuang, kira-kira 0,05..0,6.
 * @param smoothness lebar transisi tepi dari transparan ke tampil penuh, 0..0,3.
 * @param premultiply true untuk preview di TextureView (butuh alpha ter-premultiply); false untuk export
 *   karena compositor Media3 memakai blending alpha biasa.
 */
@UnstableApi
class ChromaKeyEffect(
    private val keyColor: Int,
    private val similarity: Float,
    private val smoothness: Float,
    private val premultiply: Boolean,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        ChromaKeyShaderProgram(keyColor, similarity, smoothness, premultiply)
}

@UnstableApi
private class ChromaKeyShaderProgram(
    keyColor: Int,
    similarity: Float,
    smoothness: Float,
    premultiply: Boolean,
) : BaseGlShaderProgram(/* useHighPrecisionColorComponents= */ false, /* texturePoolCapacity= */ 1) {

    private val glProgram: GlProgram

    init {
        try {
            glProgram = GlProgram(VERTEX, FRAGMENT)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        glProgram.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
        val identity = GlUtil.create4x4IdentityMatrix()
        glProgram.setFloatsUniform("uTransformationMatrix", identity)
        glProgram.setFloatsUniform("uTexTransformationMatrix", identity)
        val r = ((keyColor shr 16) and 0xFF) / 255f
        val g = ((keyColor shr 8) and 0xFF) / 255f
        val b = (keyColor and 0xFF) / 255f
        glProgram.setFloatsUniform("uKey", floatArrayOf(r, g, b))
        glProgram.setFloatUniform("uSimilarity", similarity)
        glProgram.setFloatUniform("uSmooth", smoothness)
        glProgram.setFloatUniform("uPremult", if (premultiply) 1f else 0f)
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size = Size(inputWidth, inputHeight)

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            glProgram.use()
            glProgram.setSamplerTexIdUniform("uTexSampler", inputTexId, /* texUnitIndex= */ 0)
            glProgram.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            glProgram.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val VERTEX = """#version 100
attribute vec4 aFramePosition;
uniform mat4 uTransformationMatrix;
uniform mat4 uTexTransformationMatrix;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = uTransformationMatrix * aFramePosition;
  vec4 texturePosition = vec4(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5, 0.0, 1.0);
  vTexSamplingCoord = (uTexTransformationMatrix * texturePosition).xy;
}
"""
        const val FRAGMENT = """#version 100
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec3 uKey;
uniform float uSimilarity;
uniform float uSmooth;
uniform float uPremult;
varying vec2 vTexSamplingCoord;

vec2 cbcr(vec3 c) {
  return vec2(-0.168736 * c.r - 0.331264 * c.g + 0.5 * c.b,
               0.5 * c.r - 0.418688 * c.g - 0.081312 * c.b);
}

void main() {
  vec4 src = texture2D(uTexSampler, vTexSamplingCoord);
  float d = distance(cbcr(src.rgb), cbcr(uKey));
  float a = smoothstep(uSimilarity, uSimilarity + uSmooth + 0.0001, d);
  float luma = dot(src.rgb, vec3(0.299, 0.587, 0.114));
  float spill = 1.0 - smoothstep(uSimilarity, uSimilarity + uSmooth + 0.25, d);
  vec3 rgb = mix(src.rgb, vec3(luma), spill * 0.5);
  float alpha = a * src.a;
  if (uPremult > 0.5) {
    gl_FragColor = vec4(rgb * alpha, alpha);
  } else {
    gl_FragColor = vec4(rgb, alpha);
  }
}
"""
    }
}
