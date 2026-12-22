package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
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
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What an area of the picture looks like after the effects of its mask. Every value 0 changes nothing. */
data class MaskFx(
    val hue: Float = 0f,
    val saturation: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val tint: Int = 0xFFFF1744.toInt(),
    val tintAmount: Float = 0f,
    val glow: Int = 0xFFFF1744.toInt(),
    val glowAmount: Float = 0f,
    val glowSize: Float = 0.5f,
    val blur: Float = 0f,
    val rgbSplit: Float = 0f,
    val glitch: Float = 0f,
    /** The glow flickers like electricity. */
    val energy: Boolean = false
)

/**
 * An area of the picture with its own effects. The shape lives in the picture (fractions of its width and
 * height) and follows the subject through [keys]: x and y move it, zoom grows it, angle turns it and
 * alpha is how strong the effects are. Key times are source times of the video.
 */
data class TrackedMask(
    val id: Long,
    val name: String,
    val uri: String,
    /** 0 ellipse, 1 rectangle, 2 free shape. */
    val kind: Int,
    val cx: Float = 0.5f,
    val cy: Float = 0.5f,
    /** Whole width and height as fractions of the picture. */
    val rw: Float = 0.25f,
    val rh: Float = 0.25f,
    val angle: Float = 0f,
    /** The free shape as x,y pairs from -1 to 1 around its centre. */
    val points: List<Float> = emptyList(),
    val feather: Float = 0.2f,
    val expand: Float = 0f,
    val invert: Boolean = false,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val fx: MaskFx = MaskFx(),
    val keys: List<Keyframe> = emptyList(),
    val fromMs: Long = 0,
    val toMs: Long = Long.MAX_VALUE
)

object MaskMath {
    class Pose(val cx: Float, val cy: Float, val hx: Float, val hy: Float, val angle: Float, val intensity: Float)

    fun pose(m: TrackedMask, sourceMs: Long): Pose {
        val k = between(m.keys, sourceMs)
        val grow = ((k?.zoom ?: 1f) * (1f + m.expand * 0.6f)).coerceAtLeast(0.05f)
        return Pose(
            m.cx + (k?.x ?: 0f), m.cy + (k?.y ?: 0f), m.rw / 2f * grow, m.rh / 2f * grow,
            m.angle + (k?.angle ?: 0f), (k?.alpha ?: 1f).coerceIn(0f, 1f)
        )
    }

    fun active(m: TrackedMask, uri: String, sourceMs: Long) = !m.hidden && m.uri == uri && sourceMs in m.fromMs..m.toMs

    /** The colour part of the effects as one 4x5 matrix: the preview and the export shader both use it. */
    fun colorMatrix(fx: MaskFx): ColorMatrix {
        val m = Adjust(brightness = fx.brightness, contrast = fx.contrast, saturation = fx.saturation, hue = fx.hue).matrix()
        if (fx.tintAmount > 0f) {
            val a = fx.tintAmount
            val r = Color.red(fx.tint) / 255f * 1.6f
            val g = Color.green(fx.tint) / 255f * 1.6f
            val b = Color.blue(fx.tint) / 255f * 1.6f
            val lr = 0.3f
            val lg = 0.59f
            val lb = 0.11f
            m.postConcat(ColorMatrix(floatArrayOf(
                1 - a + a * r * lr, a * r * lg, a * r * lb, 0f, 0f,
                a * g * lr, 1 - a + a * g * lg, a * g * lb, 0f, 0f,
                a * b * lr, a * b * lg, 1 - a + a * b * lb, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        return m
    }

    const val TEX = 288
    private const val UNIT = 96f
    private val baked = HashMap<List<Any>, Bitmap>()

    /** The shape on its own square: it fills the middle two thirds, so a soft edge has room outside. */
    fun bake(m: TrackedMask): Bitmap = baked.getOrPut(listOf(m.kind, m.points, (m.feather * 20).toInt())) {
        val bmp = Bitmap.createBitmap(TEX, TEX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val c = TEX / 2f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            val radius = (m.feather * 45f).coerceAtMost(46f)
            if (radius > 0.5f) maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
        }
        when (m.kind) {
            0 -> canvas.drawOval(RectF(c - UNIT, c - UNIT, c + UNIT, c + UNIT), paint)
            1 -> canvas.drawRect(RectF(c - UNIT, c - UNIT, c + UNIT, c + UNIT), paint)
            else -> {
                val path = Path()
                m.points.chunked(2).forEachIndexed { i, p ->
                    val x = c + p[0] * UNIT
                    val y = c + p[1] * UNIT
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                canvas.drawPath(path, paint)
            }
        }
        bmp
    }

    /** Maps the baked square onto a picture of w x h pixels. */
    fun matrix(p: Pose, w: Int, h: Int): Matrix = Matrix().apply {
        postTranslate(-TEX / 2f, -TEX / 2f)
        postScale(3f / TEX * p.hx * w, 3f / TEX * p.hy * h)
        postRotate(p.angle)
        postTranslate(p.cx * w, p.cy * h)
    }
}

/** Saves the masks of a project apart from the project itself. */
object MaskStore {
    private fun prefs(context: Context) = context.getSharedPreferences("creative_masks", Context.MODE_PRIVATE)

    private fun key(context: Context) = "m_" + (Store.currentId(context) ?: "none")

    fun load(context: Context): List<TrackedMask> = runCatching {
        val arr = JSONArray(prefs(context).getString(key(context), "[]"))
        (0 until arr.length()).map { read(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun save(context: Context, masks: List<TrackedMask>) {
        val arr = JSONArray()
        masks.forEach { arr.put(write(it)) }
        prefs(context).edit().putString(key(context), arr.toString()).apply()
    }

    private fun write(m: TrackedMask) = JSONObject()
        .put("id", m.id).put("name", m.name).put("uri", m.uri).put("kind", m.kind)
        .put("cx", m.cx.toDouble()).put("cy", m.cy.toDouble()).put("rw", m.rw.toDouble()).put("rh", m.rh.toDouble())
        .put("angle", m.angle.toDouble()).put("points", JSONArray(m.points.map { it.toDouble() }))
        .put("feather", m.feather.toDouble()).put("expand", m.expand.toDouble()).put("invert", m.invert)
        .put("hidden", m.hidden).put("locked", m.locked).put("from", m.fromMs).put("to", m.toMs)
        .put("keys", JSONArray().apply {
            m.keys.forEach {
                put(JSONObject().put("t", it.timeMs).put("x", it.x.toDouble()).put("y", it.y.toDouble())
                    .put("z", it.zoom.toDouble()).put("a", it.angle.toDouble()).put("o", it.alpha.toDouble()))
            }
        })
        .put("fx", JSONObject().put("hue", m.fx.hue.toDouble()).put("sat", m.fx.saturation.toDouble())
            .put("bri", m.fx.brightness.toDouble()).put("con", m.fx.contrast.toDouble()).put("tint", m.fx.tint)
            .put("tintA", m.fx.tintAmount.toDouble()).put("glow", m.fx.glow).put("glowA", m.fx.glowAmount.toDouble())
            .put("glowS", m.fx.glowSize.toDouble()).put("blur", m.fx.blur.toDouble()).put("rgb", m.fx.rgbSplit.toDouble())
            .put("glitch", m.fx.glitch.toDouble()).put("energy", m.fx.energy))

    private fun read(o: JSONObject): TrackedMask {
        val f = o.getJSONObject("fx")
        fun JSONObject.fl(name: String, d: Double = 0.0) = optDouble(name, d).toFloat()
        val pts = o.getJSONArray("points")
        val ks = o.getJSONArray("keys")
        return TrackedMask(
            o.getLong("id"), o.optString("name"), o.getString("uri"), o.getInt("kind"),
            o.fl("cx", 0.5), o.fl("cy", 0.5), o.fl("rw", 0.25), o.fl("rh", 0.25), o.fl("angle"),
            (0 until pts.length()).map { pts.getDouble(it).toFloat() },
            o.fl("feather", 0.2), o.fl("expand"), o.optBoolean("invert"), o.optBoolean("hidden"), o.optBoolean("locked"),
            MaskFx(
                f.fl("hue"), f.fl("sat"), f.fl("bri"), f.fl("con"), f.optInt("tint", 0xFFFF1744.toInt()), f.fl("tintA"),
                f.optInt("glow", 0xFFFF1744.toInt()), f.fl("glowA"), f.fl("glowS", 0.5), f.fl("blur"), f.fl("rgb"), f.fl("glitch"),
                f.optBoolean("energy")
            ),
            (0 until ks.length()).map {
                val k = ks.getJSONObject(it)
                Keyframe(k.getLong("t"), k.fl("z", 1.0), k.fl("x"), k.fl("y"), k.fl("a"), Ease.LINEAR, k.fl("o", 1.0))
            },
            o.optLong("from"), o.optLong("to", Long.MAX_VALUE)
        )
    }
}

/** Draws the effects of masks over a picture for the preview. Only the masked areas are returned, the rest is transparent. */
object MaskPreview {
    private val channel = listOf(0, 1, 2).map { ch ->
        Paint(Paint.FILTER_BITMAP_FLAG).apply {
            val keep = ColorMatrix(FloatArray(20))
            keep.array[ch * 6] = 1f
            keep.array[18] = 1f
            colorFilter = ColorMatrixColorFilter(keep)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
    }

    private fun soft(src: Bitmap, factor: Float): Bitmap {
        val w = src.width
        val h = src.height
        val small = Bitmap.createScaledBitmap(src, (w / factor).toInt().coerceAtLeast(2), (h / factor).toInt().coerceAtLeast(2), true)
        return Bitmap.createScaledBitmap(small, w, h, true)
    }

    fun render(picture: Bitmap, masks: List<TrackedMask>, sourceMs: Long, timeMs: Long): Bitmap {
        val w = picture.width
        val h = picture.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        for (m in masks) {
            val p = MaskMath.pose(m, sourceMs)
            if (p.intensity <= 0f) continue
            val fx = m.fx
            // The mask in picture size
            val shape = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            Canvas(shape).drawBitmap(MaskMath.bake(m), MaskMath.matrix(p, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
            val coverage = if (m.invert) {
                val inv = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(inv)
                c.drawColor(Color.WHITE)
                c.drawBitmap(shape, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) })
                inv
            } else shape
            // Glow around the shape, under the changed picture
            if (fx.glowAmount > 0f && !m.invert) {
                val halo = soft(shape, 2f + fx.glowSize * 14f)
                val pulse = if (fx.energy) 0.6f + 0.4f * ((timeMs / 50) % 5) / 4f else 1f
                canvas.drawBitmap(halo, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply {
                    colorFilter = PorterDuffColorFilter(fx.glow, PorterDuff.Mode.SRC_IN)
                    alpha = (255 * (fx.glowAmount * pulse * p.intensity).coerceIn(0f, 1f)).toInt()
                })
            }
            // The changed picture
            var src = if (fx.blur > 0f) soft(picture, 1f + fx.blur * 10f) else picture
            if (fx.glitch > 0f) {
                src = src.copy(Bitmap.Config.ARGB_8888, true)
                val c = Canvas(src)
                val rnd = java.util.Random(timeMs / 90)
                repeat(6) {
                    val y = rnd.nextInt(h - 2)
                    val bandH = 2 + rnd.nextInt((h / 12).coerceAtLeast(3))
                    val shift = ((rnd.nextFloat() - 0.5f) * w * 0.12f * fx.glitch)
                    val band = Bitmap.createBitmap(picture, 0, y, w, minOf(bandH, h - y))
                    c.drawBitmap(band, shift, y.toFloat(), null)
                }
            }
            val changed = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cc = Canvas(changed)
            val colorPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(MaskMath.colorMatrix(fx)) }
            if (fx.rgbSplit > 0f) {
                val off = fx.rgbSplit * 0.02f * w
                cc.drawBitmap(src, -off, 0f, channel[0])
                cc.drawBitmap(src, 0f, 0f, channel[1])
                cc.drawBitmap(src, off, 0f, channel[2])
                val tmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(tmp).drawBitmap(changed, 0f, 0f, colorPaint)
                cc.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
                cc.drawBitmap(tmp, 0f, 0f, null)
            } else cc.drawBitmap(src, 0f, 0f, colorPaint)
            cc.drawBitmap(coverage, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            canvas.drawBitmap(changed, 0f, 0f, Paint().apply { alpha = (255 * p.intensity).toInt() })
        }
        return out
    }
}

private const val MASK_VERTEX = """
attribute vec4 aPosition;
varying vec2 vTex;
void main() {
  gl_Position = aPosition;
  vTex = aPosition.xy * 0.5 + 0.5;
}
"""

private const val MASK_FRAGMENT = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uTex;
uniform sampler2D uMask;
uniform vec4 uR;
uniform vec4 uG;
uniform vec4 uB;
uniform vec4 uGeom;
uniform vec4 uRot;
uniform vec4 uAmt;
uniform vec4 uFx;
uniform vec3 uGlow;
varying vec2 vTex;

float hash(float n) { return fract(sin(n * 91.345) * 47453.5453); }

float maskAt(vec2 p) {
  vec2 q = vec2((p.x - uGeom.x) * uRot.z, p.y - uGeom.y);
  vec2 r = vec2(uRot.x * q.x + uRot.y * q.y, -uRot.y * q.x + uRot.x * q.y);
  vec2 uv = (r / uGeom.zw) / 3.0 + 0.5;
  if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) return 0.0;
  return texture2D(uMask, uv).a;
}

void main() {
  vec2 p = vec2(vTex.x, 1.0 - vTex.y);
  float a = maskAt(p);
  if (uRot.w > 0.5) a = 1.0 - a;
  a *= uAmt.x;
  vec2 st = vTex;
  if (uFx.y > 0.0) {
    float row = floor(p.y * 16.0);
    float slot = floor(uFx.z * 12.0);
    if (hash(row + slot * 17.0) > 0.82) st.x += (hash(row * 3.0 + slot) - 0.5) * 0.12 * uFx.y;
  }
  vec3 c;
  if (uAmt.w > 0.0) {
    vec3 s = vec3(0.0);
    float rr = uAmt.w * 0.03;
    for (int i = -1; i <= 1; i++) {
      for (int j = -1; j <= 1; j++) {
        s += texture2D(uTex, st + vec2(float(i) * rr, float(j) * rr)).rgb;
      }
    }
    c = s / 9.0;
  } else {
    c = texture2D(uTex, st).rgb;
  }
  float off = uFx.x * 0.02;
  if (off > 0.0) {
    c.r = texture2D(uTex, st + vec2(off, 0.0)).r;
    c.b = texture2D(uTex, st - vec2(off, 0.0)).b;
  }
  vec3 fx = vec3(dot(c, uR.rgb) + uR.a, dot(c, uG.rgb) + uG.a, dot(c, uB.rgb) + uB.a);
  vec3 base = texture2D(uTex, vTex).rgb;
  vec3 col = mix(base, clamp(fx, 0.0, 1.0), a);
  if (uAmt.y > 0.0 && uRot.w < 0.5) {
    float g = 0.0;
    float rad = uAmt.z * 0.15 + 0.01;
    for (int k = 0; k < 8; k++) {
      float ang = float(k) * 0.785398;
      vec2 d = vec2(cos(ang) / uRot.z, sin(ang));
      g += maskAt(p + d * rad) + maskAt(p + d * rad * 0.5);
    }
    g /= 16.0;
    float pulse = 1.0;
    if (uFx.w > 0.5) pulse = 0.6 + 0.4 * hash(floor(uFx.z * 20.0));
    col += uGlow * uAmt.y * g * pulse * uAmt.x * (1.0 - a * 0.6);
  }
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

/** The export version of one mask: the same shape and effects as [MaskPreview], computed on the video card. */
@OptIn(UnstableApi::class)
class MaskEffect(private val mask: TrackedMask, private val clip: Clip) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(false, 1) {
            private val program = try {
                GlProgram(MASK_VERTEX, MASK_FRAGMENT).apply {
                    setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
            private var texture = 0
            private var aspect = 1f
            private var firstUs = -1L
            private val uri = clip.uri.toString()
            private val rows = MaskMath.colorMatrix(mask.fx).array.let { v ->
                Triple(
                    floatArrayOf(v[0], v[1], v[2], v[4] / 255f),
                    floatArrayOf(v[5], v[6], v[7], v[9] / 255f),
                    floatArrayOf(v[10], v[11], v[12], v[14] / 255f)
                )
            }

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                aspect = inputWidth.toFloat() / inputHeight
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                texture = ids[0]
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, MaskMath.bake(mask), 0)
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                if (firstUs < 0) firstUs = presentationTimeUs
                val since = (presentationTimeUs - firstUs) / 1000
                val source = clip.startMs + clip.srcFromLocal(since)
                val on = MaskMath.active(mask, uri, source)
                val p = MaskMath.pose(mask, source)
                val a = Math.toRadians(p.angle.toDouble())
                val fx = mask.fx
                try {
                    program.use()
                    program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    program.setSamplerTexIdUniform("uMask", texture, 1)
                    program.setFloatsUniform("uR", rows.first)
                    program.setFloatsUniform("uG", rows.second)
                    program.setFloatsUniform("uB", rows.third)
                    program.setFloatsUniform("uGeom", floatArrayOf(p.cx, p.cy, p.hx * aspect, p.hy))
                    program.setFloatsUniform("uRot", floatArrayOf(cos(a).toFloat(), sin(a).toFloat(), aspect, if (mask.invert) 1f else 0f))
                    program.setFloatsUniform("uAmt", floatArrayOf(if (on) p.intensity else 0f, fx.glowAmount, fx.glowSize, fx.blur))
                    program.setFloatsUniform("uFx", floatArrayOf(fx.rgbSplit, fx.glitch, since / 1000f, if (fx.energy) 1f else 0f))
                    program.setFloatsUniform("uGlow", floatArrayOf(Color.red(fx.glow) / 255f, Color.green(fx.glow) / 255f, Color.blue(fx.glow) / 255f))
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
