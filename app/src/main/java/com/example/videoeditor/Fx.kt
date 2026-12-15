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
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

const val FX_GRAY = 0
const val FX_SHAKE = 1
const val FX_VIGNETTE = 2
const val FX_GLOW = 3
const val FX_GLITCH = 4
const val FX_RGB = 5
const val FX_RADIAL = 6
const val FX_DIRECTIONAL = 7
const val FX_DISPLACE = 8
const val FX_VELOCITY = 9
const val FX_CINEMA = 10
val FX_NAMES = listOf(
    "سیاه‌وسفید", "لرزش", "هاله‌ی سیاه", "درخشش", "گلیچ",
    "RGB Split", "بلور شعاعی", "بلور جهت‌دار", "دیسپلیس", "ولاسیتی", "سینمایی"
)

/** The strength of every effect at one moment. 0 means off. */
data class FxState(
    val gray: Float = 0f,
    val shake: Float = 0f,
    val shakeSpeed: Float = 0.5f,
    val vignette: Float = 0f,
    val glow: Float = 0f,
    val glitch: Float = 0f,
    val glitchSpeed: Float = 0.5f,
    val rgb: Float = 0f,
    val radial: Float = 0f,
    val directional: Float = 0f,
    /** 0..1 is a turn of half a circle. */
    val dirAngle: Float = 0f,
    val displace: Float = 0f,
    val displaceSpeed: Float = 0.5f,
    /** A rhythmic zoom punch with blur. It only changes the picture, never the speed or the sound. */
    val velocity: Float = 0f,
    val velocitySpeed: Float = 0.5f,
    /** Film look: black bars, teal and orange grade and darker corners. */
    val cinema: Float = 0f
) {
    /** Corners get a little darker with the film look. */
    val vignetteTotal: Float get() = (vignette + cinema * 0.35f).coerceAtMost(1f)

    /** Height of each black bar as a fraction of the frame: the picture is cut to about 2.39:1, but never more than 14%. */
    fun barFraction(aspect: Float): Float =
        if (cinema <= 0f || aspect <= 0f) 0f else ((1f - aspect / 2.39f) / 2f).coerceIn(0f, 0.14f) * cinema

    /** The colours of the picture: black and white and the film grade together. */
    fun colorMatrix(): ColorMatrix {
        val m = ColorMatrix()
        m.setSaturation((1f - gray - cinema * 0.15f).coerceIn(0f, 1f))
        if (cinema > 0f) {
            val s = 1f + cinema * 0.12f
            val shift = 128f * (1f - s)
            val warm = 0.05f * cinema
            m.postConcat(ColorMatrix(floatArrayOf(
                s * (1f + warm), 0f, 0f, 0f, shift,
                0f, s, 0f, 0f, shift,
                0f, 0f, s * (1f - warm), 0f, shift,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        return m
    }

    private fun punch(time: Long): Float {
        if (velocity <= 0f) return 0f
        val wave = 0.5 + 0.5 * sin(time / 1000.0 * (0.6 + velocitySpeed * 2.4) * 2 * PI)
        return (wave * wave * wave * wave).toFloat() * velocity
    }

    fun radialAt(time: Long): Float = radial + punch(time) * 0.9f

    /** Offset as fractions of the frame, and the small zoom that hides the edges. */
    fun shakeAt(time: Long): Triple<Float, Float, Float> {
        val punchZoom = 1 + punch(time) * 0.2f
        if (shake <= 0f) return Triple(0f, 0f, punchZoom)
        val amount = shake * 0.04f
        val turns = time / 1000.0 * (3 + shakeSpeed * 12) * 2 * PI
        return Triple(
            (sin(turns) * amount).toFloat(), (sin(turns * 1.37 + 1.7) * amount).toFloat(), (1 + 2 * amount) * punchZoom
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

    val split: Float get() = glitch * 0.02f + rgb * 0.03f

    /** Direction and length of the straight blur, as fractions of the frame. */
    val blurX: Float get() = cos(dirAngle * PI).toFloat() * directional * 0.08f
    val blurY: Float get() = sin(dirAngle * PI).toFloat() * directional * 0.08f

    fun warpPhase(time: Long): Float = (time % 100000) / 1000f * (1 + displaceSpeed * 8)

    val needsPicture: Boolean
        get() = glow > 0f || glitch > 0f || rgb > 0f || radial > 0f || directional > 0f || displace > 0f || velocity > 0f
}

fun Project.fxAt(time: Long): FxState {
    val active = effects.filter { it.visibleAt(time) }
    if (active.isEmpty()) return FxState()
    fun of(kind: Int) = active.filter { it.kind == kind }.maxByOrNull { it.intensityAt(time) }
    fun power(kind: Int) = of(kind)?.intensityAt(time) ?: 0f
    return FxState(
        power(FX_GRAY),
        power(FX_SHAKE), of(FX_SHAKE)?.speed ?: 0.5f,
        power(FX_VIGNETTE),
        power(FX_GLOW),
        power(FX_GLITCH), of(FX_GLITCH)?.speed ?: 0.5f,
        power(FX_RGB),
        power(FX_RADIAL),
        power(FX_DIRECTIONAL), of(FX_DIRECTIONAL)?.speed ?: 0f,
        power(FX_DISPLACE), of(FX_DISPLACE)?.speed ?: 0.5f,
        power(FX_VELOCITY), of(FX_VELOCITY)?.speed ?: 0.5f,
        power(FX_CINEMA)
    )
}

/** One full-screen shader pass. setUniforms runs for every frame with the time since the first frame. */
@OptIn(UnstableApi::class)
open class PassEffect(
    private val vertex: String,
    private val fragment: String,
    private val setUniforms: (GlProgram, Long, Float) -> Unit
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(false, 1) {
            private val program = try {
                GlProgram(vertex, fragment).apply {
                    setBufferAttribute(
                        "aPosition", GlUtil.getNormalizedCoordinateBounds(),
                        GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                    )
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
            private var firstUs = -1L
            private var aspect = 1f

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                aspect = inputWidth.toFloat() / inputHeight
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                if (firstUs < 0) firstUs = presentationTimeUs
                try {
                    program.use()
                    program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    setUniforms(program, (presentationTimeUs - firstUs) / 1000, aspect)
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

private const val VERTEX = """
attribute vec4 aPosition;
varying vec2 vTex;
void main() {
  gl_Position = aPosition;
  vTex = aPosition.xy * 0.5 + 0.5;
}
"""

private const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uGray, uVignette, uGlow, uDx, uDy, uZoom, uSplit, uRadial, uWarp, uPhase, uCinema, uBar;
uniform vec2 uDir;
uniform vec4 uBandsA, uBandsB;
varying vec2 vTex;

vec3 pick(vec2 p) {
  if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) return vec3(0.0);
  return texture2D(uTex, p).rgb;
}

vec3 split(vec2 p) {
  return vec3(pick(p - vec2(uSplit, 0.0)).r, pick(p).g, pick(p + vec2(uSplit, 0.0)).b);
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
  if (uWarp > 0.0) {
    p += uWarp * 0.03 * vec2(
      sin(p.y * 23.0 + uPhase) + sin(p.y * 57.0 - uPhase * 1.7) * 0.4,
      cos(p.x * 19.0 + uPhase * 1.3) + cos(p.x * 43.0 - uPhase) * 0.4);
  }
  vec3 c = split(p);
  if (uRadial > 0.0 || dot(uDir, uDir) > 0.0) {
    vec3 sum = c;
    for (int i = 1; i <= 8; i++) {
      float k = float(i) / 8.0;
      sum += split(0.5 + (p - 0.5) * (1.0 - k * uRadial * 0.18) + uDir * (k - 0.5));
    }
    c = sum / 9.0;
  }
  if (uGlow > 0.0) {
    vec3 sum = vec3(0.0);
    for (int i = 0; i < 12; i++) {
      float a = float(i) * 0.5236;
      vec2 d = vec2(cos(a), sin(a));
      sum += max(pick(p + d * 0.008) - 0.5, 0.0) + max(pick(p + d * 0.022) - 0.5, 0.0);
    }
    c += sum / 24.0 * 3.0 * uGlow;
  }
  if (uCinema > 0.0) {
    float l = dot(c, vec3(0.213, 0.715, 0.072));
    c = mix(vec3(l), c, 1.0 - uCinema * 0.15);
    float s = 1.0 + uCinema * 0.12;
    c = c * vec3(s * (1.0 + 0.05 * uCinema), s, s * (1.0 - 0.05 * uCinema)) + (1.0 - s) * 0.5;
  }
  c = mix(c, vec3(dot(c, vec3(0.213, 0.715, 0.072))), uGray);
  c *= 1.0 - uVignette * smoothstep(0.3, 0.72, distance(vTex, vec2(0.5)));
  if (vTex.y < uBar || vTex.y > 1.0 - uBar) c = vec3(0.0);
  gl_FragColor = vec4(c, 1.0);
}
"""

private const val TRANSITION_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uKind, uP, uAspect;
varying vec2 vTex;

vec3 pick(vec2 p) {
  if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) return vec3(0.0);
  return texture2D(uTex, p).rgb;
}

void main() {
  float bump = sin(uP * 3.14159);
  vec2 p = vTex;
  vec3 c = vec3(0.0);
  if (uKind < 5.5) {
    for (int i = 0; i < 9; i++) c += pick(p + vec2((float(i) - 4.0) * 0.03 * bump, 0.0));
    c /= 9.0;
  } else if (uKind < 6.5) {
    vec2 q = (p - 0.5) / (1.0 + 0.2 * bump) + 0.5 + vec2(sin(uP * 47.0), cos(uP * 61.0)) * 0.05 * bump;
    c = pick(q);
  } else if (uKind < 7.5) {
    float angle = uP < 0.5 ? uP * uP * 12.566 : -(1.0 - uP) * (1.0 - uP) * 12.566;
    float zoom = 1.0 + 1.2 * bump;
    for (int i = 0; i < 5; i++) {
      float a = angle + (float(i) - 2.0) * 0.05 * bump;
      vec2 q = (p - 0.5) * vec2(uAspect, 1.0) / zoom;
      q = vec2(q.x * cos(a) - q.y * sin(a), q.x * sin(a) + q.y * cos(a));
      c += pick(q / vec2(uAspect, 1.0) + 0.5);
    }
    c /= 5.0;
  } else {
    float strip = floor((1.0 - p.y) * 8.0);
    float jump = (fract(sin(strip * 91.7 + floor(uP * 9.0) * 13.3) * 437.5) - 0.5) * 0.45 * bump;
    float s = 0.05 * bump;
    vec2 q = vec2(fract(p.x + jump), p.y);
    c = vec3(pick(q - vec2(s, 0.0)).r, pick(q).g, pick(q + vec2(s, 0.0)).b);
  }
  gl_FragColor = vec4(c, 1.0);
}
"""

/** The effects in the exported video. timelineStart is where the clip being processed begins. */
@OptIn(UnstableApi::class)
class FxEffect(project: Project, timelineStart: Long) : PassEffect(VERTEX, FRAGMENT, { program, since, aspect ->
    val time = timelineStart + since
    val state = project.fxAt(time)
    val (dx, dy, zoom) = state.shakeAt(time)
    val bands = state.bandsAt(time)
    program.setFloatUniform("uGray", state.gray)
    program.setFloatUniform("uVignette", state.vignetteTotal)
    program.setFloatUniform("uCinema", state.cinema)
    program.setFloatUniform("uBar", state.barFraction(aspect))
    program.setFloatUniform("uGlow", state.glow)
    program.setFloatUniform("uDx", dx)
    program.setFloatUniform("uDy", dy)
    program.setFloatUniform("uZoom", zoom)
    program.setFloatUniform("uSplit", state.split)
    program.setFloatUniform("uRadial", state.radialAt(time))
    program.setFloatUniform("uWarp", state.displace)
    program.setFloatUniform("uPhase", state.warpPhase(time))
    program.setFloatsUniform("uDir", floatArrayOf(state.blurX, state.blurY))
    program.setFloatsUniform("uBandsA", bands.copyOfRange(0, 4))
    program.setFloatsUniform("uBandsB", bands.copyOfRange(4, 8))
})

/** Blur swipe, shake, spin and glitch cuts; the old picture has already been laid over the new one. */
@OptIn(UnstableApi::class)
class TransitionEffect(clip: Clip) : PassEffect(VERTEX, TRANSITION_FRAGMENT, { program, since, aspect ->
    program.setFloatUniform("uKind", clip.transition.toFloat())
    program.setFloatUniform("uP", Transitions.progress(clip, since) ?: 0f)
    program.setFloatUniform("uAspect", aspect)
})

/** Preview of the picture effects, drawn from a small copy of the video picture. */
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
        val w = width.toFloat()
        val h = height.toFloat()
        val all = RectF(0f, 0f, w, h)
        paint.colorFilter = gray
        when {
            state.radialAt(time) > 0f || state.directional > 0f -> {
                canvas.drawColor(Color.BLACK)
                // Copies with weight 1/(n+1) add up to an average, which is a blur
                for (j in 0 until 7) {
                    val k = j / 6f
                    paint.alpha = 255 / (j + 1)
                    canvas.save()
                    val grow = 1 + k * state.radialAt(time) * 0.18f
                    canvas.scale(grow, grow, w / 2, h / 2)
                    canvas.translate(state.blurX * w * (k - 0.5f), state.blurY * h * (k - 0.5f))
                    canvas.drawBitmap(source, null, all, paint)
                    canvas.restore()
                }
                paint.alpha = 255
            }
            state.displace > 0f -> {
                canvas.drawColor(Color.BLACK)
                val n = 12
                val phase = state.warpPhase(time)
                val verts = FloatArray((n + 1) * (n + 1) * 2)
                for (j in 0..n) for (i in 0..n) {
                    val at = (j * (n + 1) + i) * 2
                    verts[at] = i * w / n + sin(j * 0.9f + phase) * state.displace * 0.03f * w
                    verts[at + 1] = j * h / n + cos(i * 0.8f + phase * 1.3f) * state.displace * 0.03f * h
                }
                canvas.drawBitmapMesh(source, n, n, verts, 0, null, 0, paint)
            }
            state.glitch > 0f || state.rgb > 0f -> {
                canvas.drawColor(Color.BLACK)
                val bands = state.bandsAt(time)
                for (i in 0 until 8) {
                    val part = Rect(0, source.height * i / 8, source.width, source.height * (i + 1) / 8)
                    if (gray != null) {
                        // Black and white leaves no colours to split
                        val shift = bands[i] * w
                        canvas.drawBitmap(source, part, RectF(shift, h * i / 8f, w + shift, h * (i + 1) / 8f), paint)
                        continue
                    }
                    channelPaints.forEachIndexed { channel, channelPaint ->
                        val shift = (bands[i] + (channel - 1) * state.split) * w
                        canvas.drawBitmap(
                            source, part, RectF(shift, h * i / 8f, w + shift, h * (i + 1) / 8f), channelPaint
                        )
                    }
                }
            }
        }
        if (state.glow > 0f) {
            glowPaint.alpha = (state.glow * 255).toInt()
            for (spread in listOf(0f, w * 0.012f, w * 0.025f)) {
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
    /** Strength of the film look; it adds the black bars at the top and bottom. */
    var cinema = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        if (cinema > 0f && height > 0) {
            val bar = FxState(cinema = cinema).barFraction(width.toFloat() / height) * height
            paint.shader = null
            paint.color = Color.BLACK
            canvas.drawRect(0f, 0f, width.toFloat(), bar, paint)
            canvas.drawRect(0f, height - bar, width.toFloat(), height.toFloat(), paint)
        }
        if (strength <= 0f) return
        val dark = Color.argb((strength * 255).toInt(), 0, 0, 0)
        paint.shader = RadialGradient(
            0.5f, 0.5f, 0.72f, intArrayOf(0, 0, dark), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        canvas.scale(width.toFloat(), height.toFloat())
        canvas.drawRect(0f, 0f, 1f, 1f, paint)
    }
}
