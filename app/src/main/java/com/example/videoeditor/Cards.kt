package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** A small square that shows what a choice does, with its name under it. */
@SuppressLint("ViewConstructor")
class Card(
    context: Context,
    private val name: String,
    private val art: (Canvas, Float, Float, Paint) -> Unit
) : View(context) {

    var chosen = false
        set(value) { field = value; invalidate() }

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension((62 * dp).toInt(), (76 * dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val side = 56 * dp
        val box = RectF(3 * dp, 2 * dp, 3 * dp + side, 2 * dp + side)
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.rgb(30, 22, 46)
        canvas.drawRoundRect(box, 10 * dp, 10 * dp, paint)

        canvas.save()
        canvas.clipRect(box)
        canvas.translate(box.left, box.top)
        // One loop of the little animation takes 1.4 seconds, with a short rest at the end
        val phase = minOf(1f, (SystemClock.uptimeMillis() % 1400) / 1000f)
        art(canvas, side, phase, paint)
        canvas.restore()

        paint.reset()
        paint.isAntiAlias = true
        if (chosen) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = Color.rgb(255, 90, 120)
            canvas.drawRoundRect(box, 10 * dp, 10 * dp, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = if (chosen) Color.rgb(255, 120, 145) else Color.rgb(222, 210, 240)
        paint.textSize = 9.5f * dp
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(name, box.centerX(), box.bottom + 13 * dp, paint)
        if (isShown) postInvalidateDelayed(50)
    }

    companion object {
        private val BLUE = Color.rgb(205, 170, 255)
        private val DEEP = Color.rgb(112, 62, 196)

        private fun nothing(canvas: Canvas, side: Float, paint: Paint) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side / 18
            paint.color = Color.GRAY
            canvas.drawCircle(side / 2, side / 2, side / 4, paint)
            canvas.drawLine(side * 0.33f, side * 0.67f, side * 0.67f, side * 0.33f, paint)
        }

        /** Two pictures pushing each other. */
        fun transition(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            if (kind == 0) nothing(canvas, side, paint)
            else if (kind >= 5) {
                val bump = sin(phase.coerceAtMost(1f) * 3.14159f)
                val newer = phase >= 0.5f
                canvas.save()
                if (kind == 6) canvas.translate(sin(phase * 30) * side * 0.08f * bump, kotlin.math.cos(phase * 37) * side * 0.08f * bump)
                if (kind == 7) canvas.rotate(phase * phase * 360f, side / 2, side / 2)
                paint.color = if (newer) Color.rgb(214, 48, 92) else DEEP
                canvas.drawRect(0f, 0f, side, side, paint)
                paint.color = Color.WHITE
                paint.textSize = side / 3
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(if (newer) "۲" else "۱", side / 2, side * 0.62f, paint)
                if (kind == 5) {
                    paint.color = Color.argb((160 * bump).toInt(), 255, 255, 255)
                    for (i in 1..4) canvas.drawRect(0f, side * i / 5f - 1.5f, side, side * i / 5f + 1.5f, paint)
                }
                if (kind == 8) {
                    paint.color = Color.argb((200 * bump).toInt(), 230, 40, 110)
                    for (i in 0..2) canvas.drawRect(side * 0.15f * i, side * (0.15f + 0.3f * i), side, side * (0.22f + 0.3f * i), paint)
                }
                canvas.restore()
            } else {
                val (dx, dy) = Transitions.direction(kind)
                val p = phase * phase * (3 - 2 * phase)
                fun picture(shift: Float, color: Int, letter: String) {
                    val x = dx * shift * side
                    val y = dy * shift * side
                    paint.color = color
                    canvas.drawRect(x, y, x + side, y + side, paint)
                    paint.color = Color.WHITE
                    paint.textSize = side / 3
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText(letter, x + side / 2, y + side * 0.62f, paint)
                }
                picture(p, DEEP, "۱")
                picture(p - 1, Color.rgb(30, 160, 170), "۲")
            }
        }

        /** A text drawn in its style, on a grey backdrop that suits both light and dark texts. */
        fun style(sample: Bitmap): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, _, paint ->
            paint.color = Color.rgb(104, 112, 138)
            canvas.drawRect(0f, 0f, side, side, paint)
            val scale = minOf(side * 0.92f / sample.width, side * 0.7f / sample.height)
            val w = sample.width * scale
            val h = sample.height * scale
            paint.isFilterBitmap = true
            canvas.drawBitmap(sample, null, RectF((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2), paint)
        }

        fun none(): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, _, paint -> nothing(canvas, side, paint) }

        /** Bars show the speed of the video from the start to the end of the piece. */
        fun velocity(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            val profile = Velocity.profile(kind)
            val top = profile.max()
            val now = (phase.coerceAtMost(0.99f) * 16).toInt()
            for (i in 0 until 16) {
                val h = side * 0.78f * profile[i] / top
                val x = side * (0.06f + i * 0.055f)
                paint.color = if (i == now) BLUE else DEEP
                canvas.drawRect(x, side * 0.9f - h, x + side * 0.04f, side * 0.9f, paint)
            }
        }

        fun textMotion(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            val t = phase * 6.28f
            var x = side / 2
            var y = side / 2 + side * 0.1f
            var scale = 1f
            var alpha = 255
            var text = "متن نمونه"
            when (kind) {
                1 -> text = text.take(1 + (phase * 8).toInt())
                2 -> scale = 1 + 0.25f * (0.5f + 0.5f * sin(t))
                3 -> y += sin(t) * side * 0.08f
                4 -> {
                    x += sin(t * 7) * side * 0.04f
                    y += kotlin.math.cos(t * 9) * side * 0.04f
                }
                else -> alpha = (90 + 165 * (0.5f + 0.5f * sin(t * 2))).toInt()
            }
            paint.color = BLUE
            paint.alpha = alpha
            paint.textSize = side * 0.28f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.save()
            canvas.scale(scale, scale, x, y)
            canvas.drawText(text, x, y, paint)
            canvas.restore()
        }

        fun aspect(index: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, _, paint ->
            val pair = ASPECTS.getOrNull(index - 1)
            val ratio = if (pair == null) 0.8f else pair.first.toFloat() / pair.second
            val w = if (ratio >= 1) side * 0.7f else side * 0.7f * ratio
            val h = if (ratio >= 1) side * 0.7f / ratio else side * 0.7f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side / 20
            paint.color = BLUE
            canvas.drawRect((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2, paint)
        }

        fun textAnimation(kind: Int, leaving: Boolean): (Canvas, Float, Float, Paint) -> Unit =
            { canvas, side, phase, paint ->
                if (kind == 0) nothing(canvas, side, paint)
                else {
                    val start = TextLayer("", 0, 0, 2000, animIn = if (leaving) 0 else kind,
                        animOut = if (leaving) kind else 0, x = 0.5f, y = 0.5f)
                    val time = if (leaving) 2000 - ((1 - phase) * 500).toLong() else (phase * 500).toLong()
                    val pose = Animations.pose(start, time)
                    // Movement is exaggerated so it can be seen at this size
                    val x = side * (0.5f + (pose.x - 0.5f) * 2)
                    val y = side * (0.5f + (pose.y - 0.5f) * 2)
                    canvas.scale(pose.zoom, pose.zoom, x, y)
                    paint.color = BLUE
                    paint.alpha = (pose.alpha * 255).toInt()
                    paint.textSize = side * 0.42f
                    paint.textAlign = Paint.Align.CENTER
                    paint.isFakeBoldText = true
                    canvas.drawText("متن", x, y + side * 0.13f, paint)
                }
            }

        fun effect(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            fun scene(dx: Float, dy: Float, sky: Int, sun: Int, hill: Int) {
                paint.color = sky
                canvas.drawRect(dx, dy, dx + side, dy + side, paint)
                paint.color = sun
                canvas.drawCircle(dx + side * 0.68f, dy + side * 0.32f, side * 0.13f, paint)
                paint.color = hill
                val path = Path().apply {
                    moveTo(dx, dy + side)
                    lineTo(dx + side * 0.38f, dy + side * 0.48f)
                    lineTo(dx + side * 0.62f, dy + side * 0.75f)
                    lineTo(dx + side * 0.78f, dy + side * 0.62f)
                    lineTo(dx + side, dy + side)
                    close()
                }
                canvas.drawPath(path, paint)
            }
            val sky = Color.rgb(70, 130, 200)
            val sun = Color.rgb(255, 215, 80)
            val hill = Color.rgb(40, 150, 110)
            when (kind) {
                FX_GRAY -> scene(0f, 0f, Color.rgb(110, 110, 110), Color.rgb(220, 220, 220), Color.rgb(70, 70, 70))
                FX_SHAKE -> scene(sin(phase * 40) * side / 14, sin(phase * 53) * side / 14, sky, sun, hill)
                FX_VIGNETTE -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.shader = RadialGradient(
                        side / 2, side / 2, side * 0.72f, intArrayOf(0, 0, Color.BLACK),
                        floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, side, side, paint)
                }
                FX_GLOW -> {
                    scene(0f, 0f, DEEP, Color.WHITE, Color.rgb(30, 60, 90))
                    val radius = side * (0.25f + 0.15f * sin(phase * 3.14f))
                    paint.shader = RadialGradient(
                        side * 0.68f, side * 0.32f, radius, Color.argb(230, 255, 250, 200), 0, Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(side * 0.68f, side * 0.32f, radius, paint)
                }
                FX_CINEMA -> {
                    scene(0f, 0f, Color.rgb(40, 95, 120), Color.rgb(255, 170, 90), Color.rgb(20, 60, 70))
                    paint.color = Color.BLACK
                    canvas.drawRect(0f, 0f, side, side * 0.16f, paint)
                    canvas.drawRect(0f, side * 0.84f, side, side, paint)
                }
                FX_RGB -> {
                    scene(0f, 0f, Color.rgb(50, 60, 90), Color.WHITE, Color.rgb(30, 60, 90))
                    val o = side * 0.05f * (0.5f + 0.5f * sin(phase * 6))
                    paint.color = Color.argb(170, 255, 0, 0)
                    canvas.drawCircle(side * 0.68f - o, side * 0.32f, side * 0.13f, paint)
                    paint.color = Color.argb(170, 0, 255, 255)
                    canvas.drawCircle(side * 0.68f + o, side * 0.32f, side * 0.13f, paint)
                }
                FX_VELOCITY -> {
                    val w = 0.5 + 0.5 * sin(phase * 6.28)
                    val z = 1f + (w * w * w * w).toFloat() * 0.3f
                    canvas.save()
                    canvas.scale(z, z, side / 2, side / 2)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                FX_RADIAL -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 40
                    paint.color = Color.argb(150, 255, 255, 255)
                    for (i in 0 until 14) {
                        val a = i * 0.4488f
                        val near = side * (0.12f + 0.1f * phase)
                        canvas.drawLine(
                            side / 2 + kotlin.math.cos(a) * near, side / 2 + sin(a) * near,
                            side / 2 + kotlin.math.cos(a) * side, side / 2 + sin(a) * side, paint
                        )
                    }
                }
                FX_DIRECTIONAL -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 40
                    paint.color = Color.argb(150, 255, 255, 255)
                    for (i in 1..7) {
                        val shift = side * ((phase + i * 0.3f) % 1f)
                        canvas.drawLine(shift - side * 0.4f, side * i / 8f, shift, side * i / 8f, paint)
                    }
                }
                FX_DISPLACE -> for (i in 0 until 10) {
                    canvas.save()
                    canvas.clipRect(0f, side * i / 10f, side, side * (i + 1) / 10f)
                    scene(sin(i * 0.9f + phase * 6) * side * 0.07f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                else -> {
                    scene(0f, 0f, sky, sun, hill)
                    val step = (phase * 8).toInt()
                    for (i in 0..2) {
                        val top = side * ((step * 37 + i * 29) % 80) / 100
                        canvas.save()
                        canvas.clipRect(0f, top, side, top + side / 9)
                        val shift = side / 6 * (if ((step + i) % 2 == 0) 1 else -1)
                        scene(shift, 0f, Color.rgb(230, 40, 110), Color.CYAN, Color.rgb(40, 220, 230))
                        canvas.restore()
                    }
                }
            }
        }
    }
}
