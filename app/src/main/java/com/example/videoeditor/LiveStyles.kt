package com.example.videoeditor

import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.example.videoeditor.TextStyles.Style
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Moving looks. Each one draws its own animation from the time alone, so it does not use the
 * animations of the editor. The picture is drawn again for every moment of the video.
 */
object LiveStyles {
    private fun c(v: Long) = Deco.c(v)

    private fun live(name: String, font: Int, padX: Float, padY: Float, draw: TextStyles.Scene.() -> Unit) =
        Style(name, font, padX, padY, 0f, true, draw)

    private fun sec(t: Long) = t / 1000f

    /** Stars that grow and shrink at their own pace. */
    private fun twinkle(name: String, color: Long, top: Long, bottom: Long) = live(name, 6, 1.1f, 1.0f) {
        val paint = Deco.brush(c(color))
        val rnd = java.util.Random(11)
        for (i in 0 until 14) {
            val x = b.left - s * 0.5f + rnd.nextFloat() * (w + s)
            val y = b.top - s * 0.5f + rnd.nextFloat() * (h + s)
            val phase = rnd.nextFloat() * 6.28f
            val k = (0.5f + 0.5f * sin(sec(t) * 4f + phase)).coerceIn(0f, 1f)
            paint.alpha = (255 * k).toInt()
            canvas.drawPath(Deco.spark(x, y, s * (0.08f + 0.2f * k)), paint)
        }
        stroke(s * 0.14f, c(0x77000000), dy = s * 0.04f, blur = s * 0.04f)
        fillWith(linear(90f, 0f to c(top), 1f to c(bottom)))
    }

    /** Things that float up from under the text and fade. */
    private fun floaters(name: String, color: Long, text: Long, heart: Boolean) = live(name, 6, 1.0f, 1.4f) {
        val paint = Deco.brush(c(color))
        val rnd = java.util.Random(5)
        for (i in 0 until 9) {
            val x = b.left + rnd.nextFloat() * w
            val speed = 0.35f + rnd.nextFloat() * 0.4f
            val offset = rnd.nextFloat()
            val k = (sec(t) * speed + offset) % 1f
            val y = b.bottom + s * 0.2f - k * (h + s * 1.1f)
            paint.alpha = (255 * (1f - k)).toInt().coerceIn(0, 255)
            val r = s * (0.1f + 0.1f * rnd.nextFloat())
            val sway = sin(sec(t) * 2f + i) * s * 0.12f
            if (heart) canvas.drawPath(Deco.heart(x + sway, y, r * 1.3f), paint)
            else {
                canvas.drawCircle(x + sway, y, r, Deco.brush(c(color), true, s * 0.025f).apply { alpha = paint.alpha })
                canvas.drawCircle(x + sway - r * 0.3f, y - r * 0.3f, r * 0.2f, Deco.brush(c(0xFFFFFFFF)).apply { alpha = paint.alpha })
            }
        }
        stroke(s * 0.12f, c(0x66000000), dy = s * 0.04f)
        fill(c(text))
    }

    /** A bar that is drawn across the text again and again. */
    private fun drawOn(name: String, color: Long, text: Long) = live(name, 6, 0.8f, 0.6f) {
        val cycle = (sec(t) % 3.2f) / 3.2f
        val grow = (cycle / 0.3f).coerceIn(0f, 1f)
        val fade = if (cycle > 0.85f) 1f - (cycle - 0.85f) / 0.15f else 1f
        val r = RectF(b.left - s * 0.15f, b.top + h * 0.3f, b.left - s * 0.15f + (w + s * 0.35f) * grow, b.bottom + s * 0.05f)
        canvas.drawRoundRect(r, s * 0.12f, s * 0.12f, Deco.brush(c(color)).apply { alpha = (255 * fade).toInt() })
        fill(c(text))
    }

    /** A neon text that flickers and now and then is struck by a bolt. */
    private fun storm(name: String, tube: Long, core: Long) = live(name, 14, 1.0f, 1.0f) {
        val halo = c(tube) and 0x00FFFFFF
        val flick = if ((sec(t) * 14f).toInt() % 17 == 3) 0.35f else 1f
        stroke(s * 0.4f, halo or ((120 * flick).toInt() shl 24), blur = s * 0.5f)
        stroke(s * 0.08f, c(tube))
        fill(c(core))
        val slot = (sec(t) * 2f).toInt()
        val rnd = java.util.Random(slot.toLong() * 7919)
        if (sec(t) * 2f % 1f < 0.18f && rnd.nextInt(2) == 0) {
            val bolt = Path()
            var x = b.left + rnd.nextFloat() * w
            var y = b.top - s * 0.6f
            bolt.moveTo(x, y)
            while (y < b.bottom + s * 0.5f) {
                x += (rnd.nextFloat() - 0.5f) * s * 0.5f
                y += s * 0.25f
                bolt.lineTo(x, y)
            }
            canvas.drawPath(bolt, Deco.brush(halo or c(0x99000000), true, s * 0.16f).apply { maskFilter = BlurMaskFilter(s * 0.1f, BlurMaskFilter.Blur.NORMAL) })
            canvas.drawPath(bolt, Deco.brush(c(0xFFFFFFFF), true, s * 0.04f))
        }
    }

    /** Things that fall slowly down over the text. */
    private fun falling(name: String, color: Long, text: Long) = live(name, 6, 1.0f, 1.2f) {
        val paint = Deco.brush(c(color))
        val rnd = java.util.Random(23)
        for (i in 0 until 16) {
            val x0 = b.left - s * 0.3f + rnd.nextFloat() * (w + s * 0.6f)
            val speed = 0.25f + rnd.nextFloat() * 0.3f
            val k = (sec(t) * speed + rnd.nextFloat()) % 1f
            val y = b.top - s * 0.5f + k * (h + s * 1.1f)
            val x = x0 + sin(sec(t) * 1.5f + i) * s * 0.1f
            canvas.drawCircle(x, y, s * (0.035f + 0.04f * rnd.nextFloat()), paint)
        }
        stroke(s * 0.12f, c(0x77000000), dy = s * 0.04f)
        fill(c(text))
    }

    /** A gradient that keeps sliding through the letters. */
    private fun flow(name: String, vararg colors: Long) = live(name, 6, 0.6f, 0.6f) {
        val cols = IntArray(colors.size + 1) { c(colors[it % colors.size]) }
        val span = w.coerceAtLeast(s)
        val shader = LinearGradient(0f, 0f, span, 0f, cols, null, Shader.TileMode.REPEAT)
        shader.setLocalMatrix(Matrix().apply { setTranslate(b.left + ((sec(t) * 0.5f) % 1f) * span, 0f) })
        stroke(s * 0.16f, c(0x88000000), dy = s * 0.05f, blur = s * 0.03f)
        fillWith(shader)
    }

    /** A bright band that sweeps across the letters. */
    private fun shine(name: String, base: Long, band: Long) = live(name, 6, 0.6f, 0.6f) {
        stroke(s * 0.14f, c(0x88000000), dy = s * 0.05f)
        fill(c(base))
        val k = ((sec(t) % 2.2f) / 2.2f)
        val x = b.left - s + k * (w + s * 2f)
        clipped {
            val shader = LinearGradient(x - s * 0.5f, 0f, x + s * 0.5f, 0f, intArrayOf(c(band) and 0x00FFFFFF, c(band), c(band) and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            canvas.drawRect(b, Deco.brush(0xFF000000.toInt()).apply { this.shader = shader })
        }
    }

    /** A frame whose light runs around the text. */
    private fun chase(name: String, color: Long, text: Long) = live(name, 14, 0.9f, 0.7f) {
        val r = around(s * 0.45f, s * 0.2f)
        val bulbs = 22
        val perimeter = 2f * (r.width() + r.height())
        for (i in 0 until bulbs) {
            var d = perimeter * i / bulbs
            val x: Float
            val y: Float
            when {
                d < r.width() -> { x = r.left + d; y = r.top }
                d < r.width() + r.height() -> { d -= r.width(); x = r.right; y = r.top + d }
                d < 2f * r.width() + r.height() -> { d -= r.width() + r.height(); x = r.right - d; y = r.bottom }
                else -> { d -= 2f * r.width() + r.height(); x = r.left; y = r.bottom - d }
            }
            val on = ((i - (sec(t) * 10f).toInt()) % 4 + 4) % 4 == 0
            canvas.drawCircle(x, y, s * 0.075f, Deco.brush(if (on) c(color) else c(0x55FFFFFF)))
            if (on) canvas.drawCircle(x, y, s * 0.16f, Deco.brush(c(color) and 0x00FFFFFF or c(0x55000000)).apply { maskFilter = BlurMaskFilter(s * 0.12f, BlurMaskFilter.Blur.NORMAL) })
        }
        fill(c(0x66000000), dy = s * 0.04f, blur = s * 0.04f)
        fill(c(text))
    }

    /** Rings that spread out from behind the text. */
    private fun ripple(name: String, color: Long, text: Long) = live(name, 6, 1.2f, 1.2f) {
        for (i in 0 until 3) {
            val k = (sec(t) * 0.5f + i / 3f) % 1f
            val rx = w * 0.3f + k * (w * 0.5f + s)
            val ry = h * 0.4f + k * (h * 0.5f + s * 0.8f)
            canvas.drawOval(RectF(cx - rx, cy - ry, cx + rx, cy + ry), Deco.brush(c(color), true, s * 0.05f).apply { alpha = (200 * (1f - k)).toInt() })
        }
        stroke(s * 0.14f, c(0x77000000), dy = s * 0.04f)
        fill(c(text))
    }

    /** Embers that rise from a glowing text. */
    private fun embers(name: String, hot: Long, glow: Long) = live(name, 5, 1.0f, 1.5f) {
        val rnd = java.util.Random(31)
        val flick = 0.75f + 0.25f * sin(sec(t) * 9f)
        stroke(s * 0.45f, (c(glow) and 0x00FFFFFF) or ((110 * flick).toInt() shl 24), blur = s * 0.5f)
        for (i in 0 until 14) {
            val x = b.left + rnd.nextFloat() * w
            val k = (sec(t) * (0.3f + rnd.nextFloat() * 0.4f) + rnd.nextFloat()) % 1f
            val y = b.bottom - k * (h + s * 1.2f)
            canvas.drawCircle(x + sin(sec(t) * 3f + i) * s * 0.1f, y, s * 0.04f * (1f - k) + 1f, Deco.brush(c(hot)).apply { alpha = (255 * (1f - k)).toInt() })
        }
        fillWith(linear(90f, 0f to c(0xFFFFF59D), 0.5f to c(hot), 1f to c(glow)))
    }

    /** Letters that hop one after another. */
    private fun wave(name: String, color: Long, edge: Long) = live(name, 6, 0.8f, 1.0f) {
        val n = 12
        val span = w / n
        for (i in 0 until n) {
            val lift = (sin(sec(t) * 4f - i * 0.6f).coerceAtLeast(0f)) * s * 0.35f
            canvas.save()
            canvas.clipRect(RectF(b.left + i * span, b.top - s, b.left + (i + 1) * span + 0.5f, b.bottom + s))
            canvas.translate(0f, -lift)
            stroke(s * 0.16f, c(edge))
            fill(c(color))
            canvas.restore()
        }
    }

    val all: List<Style> = listOf(
        twinkle("ستاره‌های چشمک‌زن طلایی", 0xFFFFE082, 0xFFFFFFFF, 0xFFFFC107),
        twinkle("ستاره‌های چشمک‌زن صورتی", 0xFFFF80AB, 0xFFFFFFFF, 0xFFFF4081),
        twinkle("ستاره‌های چشمک‌زن آبی", 0xFF80D8FF, 0xFFFFFFFF, 0xFF29B6F6),
        floaters("قلب‌های شناور قرمز", 0xFFFF1744, 0xFFFFFFFF, true),
        floaters("قلب‌های شناور صورتی", 0xFFFF80AB, 0xFFFFFFFF, true),
        floaters("حباب‌های شناور", 0xFF80D8FF, 0xFFFFFFFF, false),
        drawOn("ماژیک کشیده‌شونده زرد", 0xFFFFEB3B, 0xFFFFFFFF),
        drawOn("ماژیک کشیده‌شونده صورتی", 0xFFFF4081, 0xFFFFFFFF),
        storm("رعد و برق آبی", 0xFF40C4FF, 0xFFE1F5FE), storm("رعد و برق بنفش", 0xFFB388FF, 0xFFF3E5FF),
        falling("برف", 0xFFFFFFFF, 0xFFE3F2FD), falling("خاکستر طلایی", 0xFFFFD54F, 0xFFFFFFFF),
        flow("موج رنگین‌کمانی", 0xFFFF1744, 0xFFFFEA00, 0xFF00E676, 0xFF00B0FF, 0xFFD500F9),
        flow("موج غروب", 0xFFFF9100, 0xFFFF4081, 0xFF7C4DFF), flow("موج اقیانوسی", 0xFF00E5FF, 0xFF2979FF, 0xFF1DE9B6),
        shine("درخشش عبوری سفید", 0xFFB0BEC5, 0xFFFFFFFF), shine("درخشش عبوری طلایی", 0xFFFFC107, 0xFFFFFFFF),
        chase("قاب چراغ‌دار زرد", 0xFFFFEB3B, 0xFFFFFFFF), chase("قاب چراغ‌دار صورتی", 0xFFFF4081, 0xFFFFFFFF),
        ripple("موج دایره‌ای آبی", 0xFF40C4FF, 0xFFFFFFFF), ripple("موج دایره‌ای قرمز", 0xFFFF5252, 0xFFFFFFFF),
        embers("آتشین", 0xFFFF6D00, 0xFFD50000), embers("آتشین آبی", 0xFF40C4FF, 0xFF1565C0),
        wave("حروف جهنده سفید", 0xFFFFFFFF, 0xFF111111), wave("حروف جهنده زرد", 0xFFFFEB3B, 0xFF4E342E)
    )
}
