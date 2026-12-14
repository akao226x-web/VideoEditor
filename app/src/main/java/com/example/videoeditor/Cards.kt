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
        paint.color = Color.rgb(24, 32, 44)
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
            paint.color = Color.rgb(159, 216, 255)
            canvas.drawRoundRect(box, 10 * dp, 10 * dp, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = if (chosen) Color.rgb(159, 216, 255) else Color.rgb(200, 215, 230)
        paint.textSize = 9.5f * dp
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(name, box.centerX(), box.bottom + 13 * dp, paint)
        if (isShown) postInvalidateDelayed(50)
    }

    companion object {
        private val BLUE = Color.rgb(159, 216, 255)
        private val DEEP = Color.rgb(52, 92, 140)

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
            else {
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
