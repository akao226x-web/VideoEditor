package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.sqrt

/** Background removal: pixels near [color] are replaced by [background] (or made transparent / black). */
data class Chroma(
    val color: Int = 0xFF00B140.toInt(),
    /** 0..1: how far from the colour still counts as background. */
    val tolerance: Float = 0.4f,
    /** 0..1: soft edge. */
    val softness: Float = 0.3f,
    val background: Uri? = null
) {
    fun key(): FloatArray {
        val r = (color shr 16 and 255) / 255f
        val g = (color shr 8 and 255) / 255f
        val b = (color and 255) / 255f
        return floatArrayOf(-0.169f * r - 0.331f * g + 0.5f * b, 0.5f * r - 0.419f * g - 0.081f * b)
    }

    val low get() = tolerance * 0.5f
    val high get() = tolerance * 0.5f + softness * 0.3f + 0.001f
}

object ChromaKey {
    /** Keys the picture; the cleared part shows [background] (cropped to fill) or turns transparent when there is none. */
    fun apply(source: Bitmap, chroma: Chroma, background: Bitmap?): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)
        val back = background?.let { fill(it, w, h) }?.let { b -> IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) } }
        val (kcb, kcr) = chroma.key().let { it[0] to it[1] }
        val lo = chroma.low
        val hi = chroma.high
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16 and 255) / 255f
            val g = (p shr 8 and 255) / 255f
            val b = (p and 255) / 255f
            val cb = -0.169f * r - 0.331f * g + 0.5f * b - kcb
            val cr = 0.5f * r - 0.419f * g - 0.081f * b - kcr
            val d = sqrt(cb * cb + cr * cr)
            var a = ((d - lo) / (hi - lo)).coerceIn(0f, 1f)
            a = a * a * (3 - 2 * a)
            if (back == null) {
                pixels[i] = ((a * (p ushr 24)).toInt() shl 24) or (p and 0xFFFFFF)
            } else {
                val q = back[i]
                val mr = (p shr 16 and 255) * a + (q shr 16 and 255) * (1 - a)
                val mg = (p shr 8 and 255) * a + (q shr 8 and 255) * (1 - a)
                val mb = (p and 255) * a + (q and 255) * (1 - a)
                pixels[i] = (255 shl 24) or (mr.toInt() shl 16) or (mg.toInt() shl 8) or mb.toInt()
            }
        }
        return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
    }

    /** The picture scaled so it covers w x h, the overflow cropped. */
    fun fill(picture: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val scale = maxOf(w.toFloat() / picture.width, h.toFloat() / picture.height)
        val matrix = Matrix().apply {
            postScale(scale, scale)
            postTranslate((w - picture.width * scale) / 2, (h - picture.height * scale) / 2)
        }
        Canvas(out).drawBitmap(picture, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    fun load(context: Context, uri: Uri?, maxSide: Int): Bitmap? =
        uri?.let { runCatching { Media.picture(context, it, maxSide) }.getOrNull() }
}

private const val CHROMA_VERTEX = """
attribute vec4 aPosition;
varying vec2 vTex;
void main() {
  gl_Position = aPosition;
  vTex = aPosition.xy * 0.5 + 0.5;
}
"""

private const val CHROMA_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform sampler2D uBg;
uniform vec2 uKey;
uniform vec2 uRange;
varying vec2 vTex;
void main() {
  vec4 c = texture2D(uTex, vTex);
  float cb = -0.169 * c.r - 0.331 * c.g + 0.5 * c.b;
  float cr = 0.5 * c.r - 0.419 * c.g - 0.081 * c.b;
  float d = distance(vec2(cb, cr), uKey);
  float a = smoothstep(uRange.x, uRange.y, d);
  vec3 back = texture2D(uBg, vTex).rgb;
  gl_FragColor = vec4(mix(back, c.rgb, a), 1.0);
}
"""

/** Replaces the keyed colour of the main video by a picture (black when there is none). */
@OptIn(UnstableApi::class)
class ChromaEffect(private val chroma: Chroma, private val background: Bitmap?) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(false, 1) {
            private val program = try {
                GlProgram(CHROMA_VERTEX, CHROMA_FRAGMENT).apply {
                    setBufferAttribute(
                        "aPosition", GlUtil.getNormalizedCoordinateBounds(),
                        GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                    )
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
            private var bgTexture = 0

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                bgTexture = ids[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, bgTexture)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                val base = background?.let { ChromaKey.fill(it, inputWidth, inputHeight) }
                    ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF000000.toInt()) }
                // The texture coordinates of the frame run bottom to top, a bitmap runs top to bottom
                val flipped = Bitmap.createBitmap(base, 0, 0, base.width, base.height, Matrix().apply { preScale(1f, -1f) }, false)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, flipped, 0)
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                try {
                    program.use()
                    program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    program.setSamplerTexIdUniform("uBg", bgTexture, 1)
                    program.setFloatsUniform("uKey", chroma.key())
                    program.setFloatsUniform("uRange", floatArrayOf(chroma.low, chroma.high))
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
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
        }
}
