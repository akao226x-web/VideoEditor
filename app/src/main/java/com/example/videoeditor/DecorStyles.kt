package com.example.videoeditor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.example.videoeditor.TextStyles.Scene
import com.example.videoeditor.TextStyles.Style
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Small drawings that decorate a text: stars, hearts, sparks, ribbons. Shared by the still and the moving looks. */
object Deco {
    fun c(v: Long) = v.toInt()

    fun brush(color: Int, stroke: Boolean = false, width: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        if (stroke) { style = Paint.Style.STROKE; strokeWidth = width; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    }

    fun star(cx: Float, cy: Float, r: Float, points: Int = 5, inner: Float = 0.45f, turn: Float = -90f): Path {
        val p = Path()
        for (i in 0 until points * 2) {
            val rr = if (i % 2 == 0) r else r * inner
            val a = (turn + i * 180f / points) * PI.toFloat() / 180f
            val x = cx + rr * cos(a)
            val y = cy + rr * sin(a)
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        return p
    }

    /** A four-pointed spark. */
    fun spark(cx: Float, cy: Float, r: Float): Path = star(cx, cy, r, 4, 0.22f)

    fun heart(cx: Float, cy: Float, r: Float): Path {
        val p = Path()
        p.moveTo(cx, cy + r * 0.9f)
        p.cubicTo(cx - r * 1.6f, cy - r * 0.2f, cx - r * 0.7f, cy - r * 1.3f, cx, cy - r * 0.45f)
        p.cubicTo(cx + r * 0.7f, cy - r * 1.3f, cx + r * 1.6f, cy - r * 0.2f, cx, cy + r * 0.9f)
        p.close()
        return p
    }

    fun drawAround(canvas: Canvas, box: RectF, s: Float, seed: Long, count: Int, color: Int, make: (Float, Float, Float) -> Path) {
        val rnd = java.util.Random(seed)
        val paint = brush(color)
        for (i in 0 until count) {
            val side = rnd.nextInt(4)
            val x = when (side) { 0 -> box.left - s * 0.3f; 1 -> box.right + s * 0.3f; else -> box.left + rnd.nextFloat() * box.width() }
            val y = when (side) { 2 -> box.top - s * 0.3f; 3 -> box.bottom + s * 0.3f; else -> box.top + rnd.nextFloat() * box.height() }
            canvas.drawPath(make(x + (rnd.nextFloat() - 0.5f) * s * 0.4f, y + (rnd.nextFloat() - 0.5f) * s * 0.4f, s * (0.12f + rnd.nextFloat() * 0.2f)), paint)
        }
    }
}

object DecorStyles {
    private fun c(v: Long) = Deco.c(v)

    private fun ribbon(name: String, body: Long, fold: Long, text: Long) = Style(name, 6, 1.1f, 0.7f) {
        val r = RectF(b.left - s * 0.45f, b.top - s * 0.05f, b.right + s * 0.45f, b.bottom + s * 0.05f)
        val notch = s * 0.3f
        val foldPaint = Deco.brush(c(fold))
        canvas.drawPath(Path().apply {
            moveTo(r.left - s * 0.35f, r.top + s * 0.18f); lineTo(r.left + s * 0.05f, r.top + s * 0.18f)
            lineTo(r.left + s * 0.05f, r.bottom + s * 0.18f); lineTo(r.left - s * 0.35f, r.bottom + s * 0.18f)
            lineTo(r.left - s * 0.35f + notch, (r.top + r.bottom) / 2f + s * 0.18f); close()
        }, foldPaint)
        canvas.drawPath(Path().apply {
            moveTo(r.right + s * 0.35f, r.top + s * 0.18f); lineTo(r.right - s * 0.05f, r.top + s * 0.18f)
            lineTo(r.right - s * 0.05f, r.bottom + s * 0.18f); lineTo(r.right + s * 0.35f, r.bottom + s * 0.18f)
            lineTo(r.right + s * 0.35f - notch, (r.top + r.bottom) / 2f + s * 0.18f); close()
        }, foldPaint)
        canvas.drawRect(r, Deco.brush(c(body)))
        canvas.drawRect(r.left, r.top, r.right, r.top + s * 0.05f, Deco.brush(c(0x55FFFFFF)))
        fill(c(0x55000000), dy = s * 0.04f)
        fill(c(text))
    }

    private fun bubble(name: String, body: Long, edge: Long, text: Long) = Style(name, 6, 0.9f, 0.95f) {
        val r = around(s * 0.5f, s * 0.22f)
        val tail = Path().apply {
            moveTo(r.left + r.width() * 0.2f, r.bottom - s * 0.02f)
            lineTo(r.left + r.width() * 0.12f, r.bottom + s * 0.55f)
            lineTo(r.left + r.width() * 0.36f, r.bottom - s * 0.02f); close()
        }
        canvas.drawRoundRect(r, s * 0.5f, s * 0.5f, Deco.brush(c(edge)).apply { alpha = 255 })
        canvas.drawPath(tail, Deco.brush(c(edge), true, s * 0.09f))
        val inset = RectF(r.left + s * 0.05f, r.top + s * 0.05f, r.right - s * 0.05f, r.bottom - s * 0.05f)
        canvas.drawRoundRect(inset, s * 0.45f, s * 0.45f, Deco.brush(c(body)))
        canvas.drawPath(tail, Deco.brush(c(body)))
        fill(c(text))
    }

    private fun burst(name: String, body: Long, edge: Long, text: Long, stroke: Long) = Style(name, 5, 1.0f, 1.0f) {
        val rx = w * 0.62f + s * 0.55f
        val ry = h * 0.9f + s * 0.2f
        val spikes = 16
        val p = Path()
        for (i in 0 until spikes * 2) {
            val a = i * PI.toFloat() / spikes
            val k = if (i % 2 == 0) 1f else 0.74f + rnd.nextFloat() * 0.08f
            val x = cx + rx * k * cos(a)
            val y = cy + ry * k * sin(a)
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        canvas.save(); canvas.translate(s * 0.05f, s * 0.07f); canvas.drawPath(p, Deco.brush(c(0x66000000))); canvas.restore()
        canvas.drawPath(p, Deco.brush(c(body)))
        canvas.drawPath(p, Deco.brush(c(edge), true, s * 0.08f))
        stroke(s * 0.16f, c(stroke))
        fill(c(text))
    }

    private fun swipe(name: String, color: Long, text: Long) = Style(name, 6, 1.0f, 0.55f) {
        val top = Path()
        val n = 14
        val left = b.left - s * 0.5f
        val right = b.right + s * 0.5f
        for (i in 0..n) {
            val x = left + (right - left) * i / n
            val jt = b.top - s * 0.05f - rnd.nextFloat() * s * 0.2f
            if (i == 0) top.moveTo(x, jt) else top.lineTo(x, jt)
        }
        for (i in n downTo 0) {
            val x = left + (right - left) * i / n
            top.lineTo(x, b.bottom + s * 0.05f + rnd.nextFloat() * s * 0.2f)
        }
        top.close()
        canvas.drawPath(top, Deco.brush(c(color)))
        canvas.drawPath(top, Deco.brush(c(0x33FFFFFF), true, s * 0.03f))
        fill(c(text))
    }

    private fun marker(name: String, color: Long, text: Long) = Style(name, 6, 0.6f, 0.5f) {
        canvas.save()
        canvas.rotate(-2f, cx, cy)
        val r = RectF(b.left - s * 0.15f, b.top + h * 0.38f, b.right + s * 0.2f, b.bottom + s * 0.05f)
        canvas.drawRoundRect(r, s * 0.12f, s * 0.12f, Deco.brush(c(color)))
        canvas.restore()
        fill(c(text))
    }

    private fun ticket(name: String, body: Long, dash: Long, text: Long) = Style(name, 6, 0.9f, 0.5f) {
        val r = around(s * 0.55f, s * 0.2f)
        val p = Path().apply { addRoundRect(r, s * 0.15f, s * 0.15f, Path.Direction.CW) }
        val holes = Path().apply {
            addCircle(r.left, r.centerY(), s * 0.2f, Path.Direction.CW)
            addCircle(r.right, r.centerY(), s * 0.2f, Path.Direction.CW)
        }
        p.op(holes, Path.Op.DIFFERENCE)
        canvas.drawPath(p, Deco.brush(c(body)))
        val dashed = Deco.brush(c(dash), true, s * 0.04f).apply { pathEffect = android.graphics.DashPathEffect(floatArrayOf(s * 0.16f, s * 0.1f), 0f) }
        canvas.drawRoundRect(RectF(r.left + s * 0.12f, r.top + s * 0.1f, r.right - s * 0.12f, r.bottom - s * 0.1f), s * 0.1f, s * 0.1f, dashed)
        fill(c(text))
    }

    private fun brackets(name: String, color: Long, text: Long) = Style(name, 11, 0.9f, 0.7f) {
        val r = around(s * 0.4f, s * 0.2f)
        val len = s * 0.4f
        val paint = Deco.brush(c(color), true, s * 0.07f)
        val p = Path().apply {
            moveTo(r.left, r.top + len); lineTo(r.left, r.top); lineTo(r.left + len, r.top)
            moveTo(r.right - len, r.top); lineTo(r.right, r.top); lineTo(r.right, r.top + len)
            moveTo(r.right, r.bottom - len); lineTo(r.right, r.bottom); lineTo(r.right - len, r.bottom)
            moveTo(r.left + len, r.bottom); lineTo(r.left, r.bottom); lineTo(r.left, r.bottom - len)
        }
        canvas.drawPath(p, paint)
        canvas.drawCircle(r.right - s * 0.16f, r.top - s * 0.2f, s * 0.06f, Deco.brush(c(0xFFFF3B3B)))
        fill(c(0x66000000), dy = s * 0.04f, blur = s * 0.04f)
        fill(c(text))
    }

    private fun sparkles(name: String, color: Long, top: Long, bottom: Long) = Style(name, 6, 1.0f, 0.9f) {
        Deco.drawAround(canvas, b, s, 7, 11, c(color)) { x, y, r -> Deco.spark(x, y, r * 1.6f) }
        Deco.drawAround(canvas, b, s, 19, 8, c(0xAAFFFFFF)) { x, y, r -> Deco.spark(x, y, r) }
        stroke(s * 0.14f, c(0x88000000), dy = s * 0.04f, blur = s * 0.04f)
        fillWith(linear(90f, 0f to c(top), 1f to c(bottom)))
    }

    private fun hearts(name: String, color: Long, text: Long) = Style(name, 6, 1.0f, 0.9f) {
        Deco.drawAround(canvas, b, s, 3, 9, c(color)) { x, y, r -> Deco.heart(x, y, r * 1.2f) }
        stroke(s * 0.12f, c(0x66000000))
        fill(c(text))
    }

    private fun torn(name: String, paper: Long, text: Long) = Style(name, 6, 0.8f, 0.6f) {
        val r = around(s * 0.45f, s * 0.2f)
        val p = Path()
        val step = s * 0.16f
        var x = r.left
        p.moveTo(r.left, r.top)
        while (x < r.right) { x += step; p.lineTo(x.coerceAtMost(r.right), r.top + (if ((x / step).toInt() % 2 == 0) -1f else 1f) * s * 0.07f * (0.5f + rnd.nextFloat())) }
        var y = r.top
        while (y < r.bottom) { y += step; p.lineTo(r.right, y.coerceAtMost(r.bottom)) }
        x = r.right
        while (x > r.left) { x -= step; p.lineTo(x.coerceAtLeast(r.left), r.bottom + (if ((x / step).toInt() % 2 == 0) 1f else -1f) * s * 0.07f * (0.5f + rnd.nextFloat())) }
        p.close()
        canvas.save(); canvas.translate(s * 0.04f, s * 0.07f); canvas.drawPath(p, Deco.brush(c(0x55000000))); canvas.restore()
        canvas.drawPath(p, Deco.brush(c(paper)))
        fill(c(text))
    }

    private fun neonBox(name: String, tube: Long, core: Long) = Style(name, 14, 0.9f, 0.7f) {
        val r = around(s * 0.45f, s * 0.2f)
        val halo = c(tube) and 0x00FFFFFF
        canvas.drawRoundRect(r, s * 0.35f, s * 0.35f, Deco.brush(halo or c(0x77000000), true, s * 0.22f).apply { maskFilter = android.graphics.BlurMaskFilter(s * 0.25f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
        canvas.drawRoundRect(r, s * 0.35f, s * 0.35f, Deco.brush(c(tube), true, s * 0.07f))
        canvas.drawRoundRect(r, s * 0.35f, s * 0.35f, Deco.brush(c(core), true, s * 0.025f))
        stroke(s * 0.3f, halo or c(0x44000000), blur = s * 0.35f)
        stroke(s * 0.06f, c(tube))
        fill(c(core))
    }

    private fun stampLabel(name: String, color: Long) = Style(name, 5, 0.9f, 0.7f) {
        val r = around(s * 0.4f, s * 0.15f)
        canvas.save()
        canvas.rotate(-4f, cx, cy)
        canvas.drawRoundRect(r, s * 0.12f, s * 0.12f, Deco.brush(c(color), true, s * 0.1f))
        val inner = RectF(r.left + s * 0.14f, r.top + s * 0.14f, r.right - s * 0.14f, r.bottom - s * 0.14f)
        canvas.drawRoundRect(inner, s * 0.06f, s * 0.06f, Deco.brush(c(color), true, s * 0.04f))
        fill(c(color))
        canvas.restore()
    }

    private fun starFrame(name: String, color: Long, text: Long) = Style(name, 6, 1.3f, 0.7f) {
        val r = s * 0.28f
        val paint = Deco.brush(c(color))
        canvas.drawPath(Deco.star(b.left - s * 0.5f, cy, r, 5), paint)
        canvas.drawPath(Deco.star(b.right + s * 0.5f, cy, r, 5), paint)
        canvas.drawPath(Deco.star(cx, b.top - s * 0.3f, r * 0.7f, 5), paint)
        canvas.drawPath(Deco.star(cx, b.bottom + s * 0.3f, r * 0.7f, 5), paint)
        stroke(s * 0.16f, c(0x77000000), dy = s * 0.05f)
        fill(c(text))
    }

    val all: List<Style> = listOf(
        ribbon("روبان قرمز", 0xFFD32F2F, 0xFF8E1B1B, 0xFFFFFFFF), ribbon("روبان آبی", 0xFF1976D2, 0xFF0D3C75, 0xFFFFFFFF),
        ribbon("روبان طلایی", 0xFFFFC107, 0xFFB78103, 0xFF3A2A00), ribbon("روبان مشکی", 0xFF212121, 0xFF000000, 0xFFFFD54F),
        bubble("حباب گفتگوی سفید", 0xFFFFFFFF, 0xFF111111, 0xFF111111), bubble("حباب گفتگوی زرد", 0xFFFFEE58, 0xFF111111, 0xFF111111),
        bubble("حباب گفتگوی صورتی", 0xFFFF80AB, 0xFF111111, 0xFFFFFFFF), bubble("حباب گفتگوی آبی", 0xFF40C4FF, 0xFF0D3C75, 0xFFFFFFFF),
        burst("انفجار کمیک", 0xFFFFEB3B, 0xFF111111, 0xFFD50000, 0xFFFFFFFF), burst("انفجار آبی", 0xFF29B6F6, 0xFF0D3C75, 0xFFFFFFFF, 0xFF0D3C75),
        burst("انفجار صورتی", 0xFFFF4081, 0xFF111111, 0xFFFFFFFF, 0xFF880E4F), burst("انفجار سبز", 0xFF76FF03, 0xFF1B5E20, 0xFF1B5E20, 0xFFFFFFFF),
        swipe("قلم‌مو سیاه", 0xFF1B1B1B, 0xFFFFFFFF), swipe("قلم‌مو قرمز", 0xFFE53935, 0xFFFFFFFF),
        swipe("قلم‌مو آبی", 0xFF1E88E5, 0xFFFFFFFF), swipe("قلم‌مو زرد", 0xFFFFD600, 0xFF111111),
        marker("ماژیک زرد", 0xCCFFEB3B.toLong(), 0xFFFFFFFF), marker("ماژیک صورتی", 0xCCFF80AB.toLong(), 0xFFFFFFFF),
        marker("ماژیک سبز", 0xCC69F0AE.toLong(), 0xFFFFFFFF), marker("ماژیک آبی", 0xCC40C4FF.toLong(), 0xFFFFFFFF),
        ticket("بلیت نارنجی", 0xFFFF9800, 0xFFFFFFFF, 0xFFFFFFFF), ticket("بلیت بنفش", 0xFF7E57C2, 0xFFFFFFFF, 0xFFFFFFFF),
        ticket("بلیت کرم", 0xFFFFF3D6, 0xFF8D6E63, 0xFF4E342E),
        brackets("چارچوب دوربین", 0xFFFFFFFF, 0xFFFFFFFF), brackets("چارچوب زرد", 0xFFFFD600, 0xFFFFFFFF), brackets("چارچوب سبز", 0xFF00E676, 0xFFFFFFFF),
        sparkles("جرقه طلایی", 0xFFFFE082, 0xFFFFFFFF, 0xFFFFC107), sparkles("جرقه صورتی", 0xFFFF80AB, 0xFFFFFFFF, 0xFFFF4081),
        sparkles("جرقه آبی", 0xFF80D8FF, 0xFFFFFFFF, 0xFF29B6F6), sparkles("جرقه بنفش", 0xFFD1C4E9, 0xFFFFFFFF, 0xFF7E57C2),
        hearts("قلب‌دار قرمز", 0xFFFF1744, 0xFFFFFFFF), hearts("قلب‌دار صورتی", 0xFFFF80AB, 0xFFFFFFFF), hearts("قلب‌دار بنفش", 0xFFB388FF, 0xFFFFFFFF),
        torn("کاغذ پاره سفید", 0xFFFFFFFF, 0xFF111111), torn("کاغذ پاره کرافت", 0xFFD7B98E, 0xFF3E2A14), torn("کاغذ پاره زرد", 0xFFFFF176, 0xFF111111),
        neonBox("قاب نئون صورتی", 0xFFFF2D95, 0xFFFFE0F0), neonBox("قاب نئون آبی", 0xFF40C4FF, 0xFFE1F5FE), neonBox("قاب نئون سبز", 0xFF69F0AE, 0xFFE0FFF6),
        stampLabel("مهر قرمز", 0xFFD32F2F), stampLabel("مهر آبی", 0xFF1565C0), stampLabel("مهر سبز", 0xFF2E7D32),
        starFrame("ستاره‌دار طلایی", 0xFFFFD740, 0xFFFFFFFF), starFrame("ستاره‌دار سفید", 0xFFFFFFFF, 0xFFFFE082)
    )
}
