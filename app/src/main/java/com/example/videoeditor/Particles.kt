package com.example.videoeditor

import android.graphics.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

const val FX_LIGHT = 40
const val FX_FIRE = 41
const val FX_SMOKE = 42
const val FX_LIGHTNING = 43
const val FX_ENERGY = 44
const val FX_FLOAT = 45

fun isParticle(kind: Int) = kind in FX_LIGHT..FX_FLOAT

/** Colour (index into FX_COLORS) a particle effect starts with. */
fun particleColor(kind: Int) = when (kind) {
    FX_LIGHT -> 4
    FX_FIRE -> 5
    FX_SMOKE -> 7
    FX_LIGHTNING -> 2
    FX_ENERGY -> 0
    else -> 7
}

/** Particles drawn from the time alone, so the preview and the export show the same picture. */
object Particles {
    private val dot: Bitmap by lazy {
        val size = 64
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                size / 2f, size / 2f, size / 2f, intArrayOf(Color.WHITE, 0x88FFFFFF.toInt(), 0),
                floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
            )
        }
        Canvas(bitmap).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        bitmap
    }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val add = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val filters = HashMap<Int, ColorFilter>()
    private val src = Rect(0, 0, 64, 64)
    private val dst = RectF()

    private fun rnd(i: Int, k: Int): Float {
        val v = sin(i * 12.9898 + k * 78.233) * 43758.5453
        return (v - floor(v)).toFloat()
    }

    private fun fract(v: Float) = v - floor(v)

    private fun blob(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int, alpha: Float, additive: Boolean) {
        if (alpha <= 0.01f) return
        paint.colorFilter = filters.getOrPut(color) { PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
        paint.xfermode = if (additive) add else null
        dst.set(x - radius, y - radius, x + radius, y + radius)
        canvas.drawBitmap(dot, src, dst, paint)
        paint.xfermode = null
    }

    fun draw(canvas: Canvas, w: Float, h: Float, fx: Fx, seconds: Float) {
        val speed = 0.3f + fx.speed * 1.7f
        val count = (8 + fx.intensity * 110).toInt()
        val unit = minOf(w, h) * 0.02f * (0.3f + fx.size * 1.7f)
        val color = FX_COLORS[fx.option.coerceIn(0, FX_COLORS.size - 1)]
        val t = seconds * speed
        when (fx.kind) {
            FX_LIGHT -> for (i in 0 until count) {
                val p = fract(t * (0.2f + rnd(i, 1) * 0.4f) + rnd(i, 2))
                val x = rnd(i, 3) * w + sin(t + i) * unit
                val y = rnd(i, 4) * h - p * unit * 4
                val tw = sin(p * PI.toFloat())
                blob(canvas, x, y, unit * (0.7f + rnd(i, 5) * 1.6f), color, tw * tw, true)
            }
            FX_FIRE -> for (i in 0 until count * 2) {
                val p = fract(t * (0.5f + rnd(i, 1) * 0.6f) + rnd(i, 2))
                val x = w * (0.08f + 0.84f * rnd(i, 3)) + sin(p * 6f + rnd(i, 4) * 6f) * w * 0.03f
                val y = h * 1.02f - p * h * (0.25f + 0.4f * rnd(i, 5))
                val glow = if (p < 0.35f) Color.WHITE else color
                blob(canvas, x, y, unit * (1.6f - p) * (1f + rnd(i, 6)), glow, (1f - p) * 0.9f, true)
            }
            FX_SMOKE -> for (i in 0 until count / 2 + 4) {
                val p = fract(t * (0.12f + rnd(i, 1) * 0.15f) + rnd(i, 2))
                val x = w * (0.15f + 0.7f * rnd(i, 3)) + sin(p * 5f + i) * w * 0.05f
                val y = h * 0.98f - p * h * 0.8f
                val grow = unit * (3f + p * 8f)
                val fade = minOf(p * 6f, 1f) * (1f - p)
                blob(canvas, x, y, grow, color, fade * 0.35f, false)
            }
            FX_LIGHTNING -> {
                val bolts = 1 + count / 40
                var flash = 0f
                for (b in 0 until bolts) {
                    val cycle = t * 0.9f + rnd(b, 9) * 5f
                    val frac = fract(cycle)
                    if (frac > 0.2f) continue
                    val n = floor(cycle).toInt() * 7 + b * 31
                    flash = maxOf(flash, 1f - frac / 0.2f)
                    val path = Path()
                    var x = w * (0.15f + 0.7f * rnd(n, 1))
                    path.moveTo(x, 0f)
                    val steps = 14
                    for (s in 1..steps) {
                        x += (rnd(n, 10 + s) - 0.5f) * w * 0.16f
                        path.lineTo(x.coerceIn(0f, w), h * s / steps)
                    }
                    val fade = 1f - frac / 0.2f
                    line.xfermode = add
                    line.strokeWidth = unit * 1.8f
                    line.color = Color.argb((fade * 110).toInt(), Color.red(color), Color.green(color), Color.blue(color))
                    canvas.drawPath(path, line)
                    line.strokeWidth = unit * 0.5f
                    line.color = Color.argb((fade * 255).toInt(), 255, 255, 255)
                    canvas.drawPath(path, line)
                    line.xfermode = null
                }
                if (flash > 0f) {
                    paint.colorFilter = null
                    paint.xfermode = add
                    paint.color = Color.argb((flash * 40).toInt(), Color.red(color), Color.green(color), Color.blue(color))
                    canvas.drawRect(0f, 0f, w, h, paint)
                    paint.xfermode = null
                }
            }
            FX_ENERGY -> {
                val cx = w / 2
                val cy = h / 2
                val reach = minOf(w, h) * 0.5f
                for (i in 0 until count) {
                    for (tail in 0 until 3) {
                        val tt = t - tail * 0.04f
                        val life = fract(tt * (0.15f + rnd(i, 1) * 0.2f) + rnd(i, 2))
                        val angle = rnd(i, 3) * 2 * PI.toFloat() + tt * (0.8f + rnd(i, 4)) + life * 4f
                        val r = (0.1f + life * 0.9f) * reach
                        blob(
                            canvas, cx + cos(angle) * r, cy + sin(angle) * r * 1.2f, unit * (1.2f - tail * 0.3f) * (1f - life * 0.5f),
                            color, (1f - life) * (1f - tail * 0.35f), true
                        )
                    }
                }
            }
            else -> for (i in 0 until count / 2 + 4) {
                val p = fract(rnd(i, 3) + t * 0.05f * (0.5f + rnd(i, 4)))
                val x = (rnd(i, 2) + sin(t * 0.3f + rnd(i, 5) * 6f) * 0.04f) * w
                val y = h * (1f - p)
                val edge = sin(p * PI.toFloat())
                blob(canvas, x, y, unit * (1f + rnd(i, 6) * 2.5f), color, edge * 0.55f, false)
            }
        }
    }
}
