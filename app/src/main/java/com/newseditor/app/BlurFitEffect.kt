package com.newseditor.app

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.util.Size
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * ভিডিওকে আউটপুট মাপে (outW x outH) ফিট করে বসায়। ফাঁকা জায়গায় একই ভিডিওর
 * ঝাপসা (blur), একটু গাঢ় কপি ব্যাকগ্রাউন্ড হিসেবে বসে। ভিডিওর অনুপাত আউটপুটের সমান হলে
 * কোনো ফাঁকা জায়গা থাকে না।
 */
@UnstableApi
class BlurFitEffect(
    private val outW: Int,
    private val outH: Int,
    private val blur: Float,
    private val dim: Float,
    private val crop: Crop,
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        BlurFitProgram(outW, outH, blur, dim, crop, useHdr)
}

@UnstableApi
private class BlurFitProgram(
    private val outW: Int,
    private val outH: Int,
    private val blur: Float,
    private val dim: Float,
    private val crop: Crop,
    useHdr: Boolean,
) : BaseGlShaderProgram(useHdr, 1) {

    private val program: GlProgram = try {
        GlProgram(VERTEX, FRAGMENT)
    } catch (e: GlUtil.GlException) {
        throw VideoFrameProcessingException(e)
    }
    private var inW = 1
    private var inH = 1

    init {
        program.setBufferAttribute(
            "aFramePosition",
            GlUtil.getNormalizedCoordinateBounds(),
            GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE,
        )
    }

    override fun configure(inputWidth: Int, inputHeight: Int): Size {
        inW = inputWidth
        inH = inputHeight
        return Size(outW, outH)
    }

    override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
        try {
            program.use()
            program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            program.setFloatsUniform("uInSize", floatArrayOf(inW.toFloat(), inH.toFloat()))
            program.setFloatsUniform("uOutSize", floatArrayOf(outW.toFloat(), outH.toFloat()))
            program.setFloatsUniform("uCropMin", floatArrayOf(crop.l, 1f - crop.b))
            program.setFloatsUniform("uCropMax", floatArrayOf(crop.r, 1f - crop.t))
            program.setFloatUniform("uBlur", blur)
            program.setFloatUniform("uDim", dim)
            program.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GlUtil.checkGlError()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e, presentationTimeUs)
        }
    }

    override fun release() {
        super.release()
        try {
            program.delete()
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
    }

    private companion object {
        const val VERTEX = """
attribute vec4 aFramePosition;
varying vec2 vTexCoord;
void main() {
  gl_Position = aFramePosition;
  vTexCoord = aFramePosition.xy * 0.5 + 0.5;
}
"""
        const val FRAGMENT = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uInSize;
uniform vec2 uOutSize;
uniform vec2 uCropMin;
uniform vec2 uCropMax;
uniform float uBlur;
uniform float uDim;
varying vec2 vTexCoord;
void main() {
  vec2 cs = uCropMax - uCropMin;
  float inA = (uInSize.x * cs.x) / (uInSize.y * cs.y);
  float outA = uOutSize.x / uOutSize.y;

  // contain: ক্রপ করা ভিডিও পুরোটা দেখা যায়
  vec2 fit = inA > outA ? vec2(1.0, outA / inA) : vec2(inA / outA, 1.0);
  vec2 p = (vTexCoord - 0.5) / fit + 0.5;
  if (p.x >= 0.0 && p.x <= 1.0 && p.y >= 0.0 && p.y <= 1.0) {
    gl_FragColor = texture2D(uTexSampler, uCropMin + p * cs);
    return;
  }

  // cover + blur: ফাঁকা জায়গার ব্যাকগ্রাউন্ড
  vec2 cover = inA > outA ? vec2(outA / inA, 1.0) : vec2(1.0, inA / outA);
  vec2 q = uCropMin + ((vTexCoord - 0.5) * cover + 0.5) * cs;
  vec4 sum = vec4(0.0);
  for (int i = 0; i < 40; i++) {
    float fi = float(i);
    float r = sqrt((fi + 0.5) / 40.0);
    float a = fi * 2.39996;
    vec2 off = vec2(cos(a), sin(a)) * r * uBlur * cs;
    sum += texture2D(uTexSampler, clamp(q + off, uCropMin, uCropMax));
  }
  gl_FragColor = vec4((sum / 40.0).rgb * uDim, 1.0);
}
"""
    }
}
