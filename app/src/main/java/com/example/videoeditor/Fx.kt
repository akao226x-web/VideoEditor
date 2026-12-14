package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.opengl.GLES20
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

const val FX_GRAY = 0
const val FX_SHAKE = 1
const val FX_VIGNETTE = 2
const val FX_GLOW = 3
const val FX_GLITCH = 4
val FX_NAMES = listOf("سیاه‌وسفید", "لرزش", "هاله‌ی سیاه", "درخشش", "گلیچ")

/** The strength of every effect at one moment. 0 means off. */
data class FxState(
    val gray: Float = 0f,
    val shake: Float = 0f,
    val shakeSpeed: Float = 0.5f,
    val vignette: Float = 0f,
    val glow: Float = 0f,
    val glitch: Float = 0f,
    val glitchSpeed: Float = 0.5f
) {
    /** Offset as fractions of the frame, and the small zoom that hides the edges. */
    fun shakeAt(time: Long): Triple<Float, Float, Float> {
        if (shake <= 0f) return Triple(0f, 0f, 1f)
        val amount = shake * 0.04f
        val turns = time / 1000.0 * (3 + shakeSpeed * 12) * 2 * PI
        return Triple(
            (sin(turns) * amount).toFloat(), (sin(turns * 1.37 + 1.7) * amount).toFloat(), 1 + 2 * amount
        )
    }

    /** Sideways jump of eight horizontal strips, as fractions of the width. */
    fun bandsAt(time: Long): FloatArray {
        val random = Random(time / (200 - (glitchSpeed * 150).toLong()))
        return FloatArray(8) {
            val jumps = random.nextFloat() < 0.4f
            val amount = (random.nextFloat() - 0.5f) * 0.25f * glitch
            if (jumps) amount else 0f
        }
    }

    val split: Float get() = glitch * 0.02f
}

fun Project.fxAt(time: Long): FxState {
    val active = effects.filter { it.visibleAt(time) }
    if (active.isEmpty()) return FxState()
    fun of(kind: Int) = active.filter { it.kind == kind }.maxByOrNull { it.intensity }
    return FxState(
        of(FX_GRAY)?.intensity ?: 0f,
        of(FX_SHAKE)?.intensity ?: 0f, of(FX_SHAKE)?.speed ?: 0.5f,
        of(FX_VIGNETTE)?.intensity ?: 0f,
        of(FX_GLOW)?.intensity ?: 0f,
        of(FX_GLITCH)?.intensity ?: 0f, of(FX_GLITCH)?.speed ?: 0.5f
    )
}

/** The effects in the exported video. timelineStart is where the clip being processed begins. */
@OptIn(UnstableApi::class)
class FxEffect(private val project: Project, private val timelineStart: Long) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(false, 1) {
            private val program = try {
                GlProgram(VERTEX, FRAGMENT).apply {
                    setBufferAttribute(
                        "aPosition", GlUtil.getNormalizedCoordinateBounds(),
                        GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                    )
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
            private var firstUs = -1L

            override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                if (firstUs < 0) firstUs = presentationTimeUs
                val time = timelineStart + (presentationTimeUs - firstUs) / 1000
                val state = project.fxAt(time)
                val (dx, dy, zoom) = state.shakeAt(time)
                val bands = state.bandsAt(time)
                try {
                    program.use()
                    program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    program.setFloatUniform("uGray", state.gray)
                    program.setFloatUniform("uVignette", state.vignette)
                    program.setFloatUniform("uGlow", state.glow)
                    program.setFloatUniform("uDx", dx)
                    program.setFloatUniform("uDy", dy)
                    program.setFloatUniform("uZoom", zoom)
                    program.setFloatUniform("uSplit", state.split)
                    program.setFloatsUniform("uBandsA", bands.copyOfRange(0, 4))
                    program.setFloatsUniform("uBandsB", bands.copyOfRange(4, 8))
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

    private companion object {
        const val VERTEX = """
attribute vec4 aPosition;
varying vec2 vTex;
void main() {
  gl_Position = aPosition;
  vTex = aPosition.xy * 0.5 + 0.5;
}
"""
        const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uGray, uVignette, uGlow, uDx, uDy, uZoom, uSplit;
uniform vec4 uBandsA, uBandsB;
varying vec2 vTex;

vec3 pick(vec2 p) {
  if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) return vec3(0.0);
  return texture2D(uTex, p).rgb;
}

float band(float i) {
  if (i < 0.5) return uBandsA.x;
  if (i < 1.5) return uBandsA.y;
  if (i < 2.5) return uBandsA.z;
  if (i < 3.5) return uBandsA.w;
  if (i < 4.5) return uBandsB.x;
  if (i < 5.5) return uBandsB.y;
  if (i < 6.5) return uBandsB.z;
  return uBandsB.w;
}

void main() {
  vec2 p = (vTex - 0.5 - vec2(uDx, -uDy)) / uZoom + 0.5;
  p.x -= band(clamp(floor((1.0 - vTex.y) * 8.0), 0.0, 7.0));
  vec3 c = vec3(pick(p - vec2(uSplit, 0.0)).r, pick(p).g, pick(p + vec2(uSplit, 0.0)).b);
  if (uGlow > 0.0) {
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 12; i++) {
      float a = float(i) * 0.5236;
      vec2 d = vec2(cos(a), sin(a));
      sum += max(pick(p + d * 0.008) - 0.5, 0.0) + max(pick(p + d * 0.022) - 0.5, 0.0);
    }
    c += sum / 24.0 * 3.0 * uGlow;
  }
  c = mix(c, vec3(dot(c, vec3(0.213, 0.715, 0.072))), uGray);
  c *= 1.0 - uVignette * smoothstep(0.3, 0.72, distance(vTex, vec2(0.5)));
  gl_FragColor = vec4(c, 1.0);
}
"""
    }
}

/** Preview of glow and glitch, drawn from a small copy of the video picture. */
class FxLayer(context: Context) : View(context) {
    private var picture: Bitmap? = null
    private var state = FxState()
    private var time = 0L
    private var gray: ColorFilter? = null

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val channelPaints = listOf(0, 1, 2).map { channel ->
        Paint(Paint.FILTER_BITMAP_FLAG).apply {
            val keep = ColorMatrix(FloatArray(20))
            keep.array[channel * 6] = 1f
            keep.array[18] = 1f
            colorFilter = ColorMatrixColorFilter(keep)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
    }
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // Keep only the bright parts
        colorFilter = ColorMatrixColorFilter(
            floatArrayOf(
                2f, 0f, 0f, 0f, -255f,
                0f, 2f, 0f, 0f, -255f,
                0f, 0f, 2f, 0f, -255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }

    fun show(picture: Bitmap?, state: FxState, time: Long, gray: ColorFilter?) {
        this.picture = picture
        this.state = state
        this.time = time
        this.gray = gray
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val source = picture ?: return
        val all = RectF(0f, 0f, width.toFloat(), height.toFloat())
        if (state.glitch > 0f) {
            canvas.drawColor(Color.BLACK)
            val bands = state.bandsAt(time)
            paint.colorFilter = gray
            for (i in 0 until 8) {
                val part = Rect(0, source.height * i / 8, source.width, source.height * (i + 1) / 8)
                if (gray != null) {
                    // Black and white leaves no colours to split
                    val shift = bands[i] * width
                    canvas.drawBitmap(source, part, RectF(shift, height * i / 8f, width + shift, height * (i + 1) / 8f), paint)
                    continue
                }
                channelPaints.forEachIndexed { channel, channelPaint ->
                    val shift = (bands[i] + (channel - 1) * state.split) * width
                    canvas.drawBitmap(
                        source, part, RectF(shift, height * i / 8f, width + shift, height * (i + 1) / 8f), channelPaint
                    )
                }
            }
        }
        if (state.glow > 0f) {
            glowPaint.alpha = (state.glow * 255).toInt()
            for (spread in listOf(0f, width * 0.012f, width * 0.025f)) {
                canvas.drawBitmap(source, null, RectF(all).apply { inset(-spread, -spread) }, glowPaint)
            }
        }
    }
}

/** Dark corners, the same shape as in the export. */
class VignetteView(context: Context) : View(context) {
    var strength = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        if (strength <= 0f) return
        val dark = Color.argb((strength * 255).toInt(), 0, 0, 0)
        paint.shader = RadialGradient(
            0.5f, 0.5f, 0.72f, intArrayOf(0, 0, dark), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        canvas.scale(width.toFloat(), height.toFloat())
        canvas.drawRect(0f, 0f, 1f, 1f, paint)
    }
}
