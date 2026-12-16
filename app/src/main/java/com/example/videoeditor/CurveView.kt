package com.example.videoeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * The graph of a speed curve: time runs to the right, how far the movement has come goes up. The two round
 * handles are dragged to change how the movement starts and how it ends. A ball runs along the curve so the
 * speed can be seen.
 */
class CurveView(context: Context, private val onChange: (Ease, Boolean) -> Unit) : View(context) {

    var ease: Ease = Ease.LINEAR
        set(value) {
            field = value
            invalidate()
        }

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val plot = RectF()
    private var dragging = 0
    private val yMin = -0.45f
    private val yMax = 1.45f

    private fun px(x: Float) = plot.left + x * plot.width()
    private fun py(y: Float) = plot.bottom - (y - yMin) / (yMax - yMin) * plot.height()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        plot.set(20 * dp, 12 * dp, w - 20 * dp, h - 36 * dp)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF1B1230.toInt()
        canvas.drawRoundRect(0f, 0f, w, h, 14 * dp, 14 * dp, paint)

        // Grid; the lines at 0 and 1 are where the movement starts and ends
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = 0x22FFFFFF
        for (i in 0..4) canvas.drawLine(px(i / 4f), plot.top, px(i / 4f), plot.bottom, paint)
        paint.color = 0x66C9A6FF
        for (y in listOf(0f, 1f)) canvas.drawLine(plot.left, py(y), plot.right, py(y), paint)

        val e = ease
        val path = Path()
        if (e.hold) {
            path.moveTo(px(0f), py(0f))
            path.lineTo(px(1f), py(0f))
            path.lineTo(px(1f), py(1f))
        } else {
            for (i in 0..60) {
                val (x, y) = e.point(i / 60f)
                if (i == 0) path.moveTo(px(x), py(y)) else path.lineTo(px(x), py(y))
            }
        }

        if (!e.hold) {
            paint.strokeWidth = 1.5f * dp
            paint.color = 0x99C9A6FF.toInt()
            canvas.drawLine(px(0f), py(0f), px(e.x1), py(e.y1), paint)
            canvas.drawLine(px(1f), py(1f), px(e.x2), py(e.y2), paint)
        }
        paint.strokeWidth = 3.5f * dp
        paint.color = Color.WHITE
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawPath(path, paint)

        if (!e.hold) {
            for ((i, spot) in listOf(e.x1 to e.y1, e.x2 to e.y2).withIndex()) {
                paint.style = Paint.Style.FILL
                paint.color = if (i == 0) CURVE_RED else CURVE_VIOLET
                canvas.drawCircle(px(spot.first), py(spot.second), 10 * dp, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2 * dp
                paint.color = Color.WHITE
                canvas.drawCircle(px(spot.first), py(spot.second), 10 * dp, paint)
            }
        }

        // The ball: its place on the track below is how far the movement has come
        val phase = ((SystemClock.uptimeMillis() % 2400) / 1500f).coerceAtMost(1f)
        val progress = e.at(phase)
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawCircle(px(phase), py(progress), 4.5f * dp, paint)
        val trackY = h - 16 * dp
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3 * dp
        paint.color = 0x44FFFFFF
        canvas.drawLine(px(0f), trackY, px(1f), trackY, paint)
        paint.style = Paint.Style.FILL
        paint.color = CURVE_RED
        canvas.drawCircle((px(0f) + progress * plot.width()).coerceIn(4 * dp, w - 4 * dp), trackY, 7 * dp, paint)
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val e = ease
        if (e.hold) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val first = hypot(event.x - px(e.x1), event.y - py(e.y1))
                val second = hypot(event.x - px(e.x2), event.y - py(e.y2))
                val reach = 40 * dp
                dragging = when {
                    first < reach && first <= second -> 1
                    second < reach -> 2
                    else -> 0
                }
                if (dragging == 0) return false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging == 0) return false
                val x = ((event.x - plot.left) / plot.width()).coerceIn(0f, 1f)
                val y = (yMin + (plot.bottom - event.y) / plot.height() * (yMax - yMin)).coerceIn(yMin, yMax)
                val rx = Math.round(x * 100) / 100f
                val ry = Math.round(y * 100) / 100f
                ease = if (dragging == 1) e.copy(x1 = rx, y1 = ry) else e.copy(x2 = rx, y2 = ry)
                onChange(ease, false)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging != 0) onChange(ease, true)
                dragging = 0
            }
        }
        return true
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), (170 * dp).toInt())
    }
}

/** A small card with a picture of one speed curve; the chosen one has a coloured frame. */
class CurveChip(context: Context, private val name: String, val ease: Ease, on: Boolean) : View(context) {

    var on: Boolean = on
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        setMeasuredDimension((74 * dp).toInt(), (70 * dp).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.style = Paint.Style.FILL
        paint.color = if (on) 0xFF3A2A5C.toInt() else 0xFF241A36.toInt()
        canvas.drawRoundRect(0f, 0f, w, h, 14 * dp, 14 * dp, paint)
        if (on) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = CURVE_VIOLET
            canvas.drawRoundRect(dp, dp, w - dp, h - dp, 14 * dp, 14 * dp, paint)
        }
        val box = RectF(14 * dp, 8 * dp, w - 14 * dp, h - 26 * dp)
        fun px(x: Float) = box.left + x * box.width()
        fun py(y: Float) = box.bottom - (y + 0.3f) / 1.6f * box.height()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f * dp
        paint.color = if (on) Color.WHITE else 0xFFC9B8E8.toInt()
        paint.strokeCap = Paint.Cap.ROUND
        val path = Path()
        if (ease.hold) {
            path.moveTo(px(0f), py(0f))
            path.lineTo(px(1f), py(0f))
            path.lineTo(px(1f), py(1f))
        } else {
            for (i in 0..24) {
                val (x, y) = ease.point(i / 24f)
                if (i == 0) path.moveTo(px(x), py(y)) else path.lineTo(px(x), py(y))
            }
        }
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 10f * dp
        paint.color = if (on) Color.WHITE else 0xFFC9B8E8.toInt()
        canvas.drawText(name, w / 2, h - 8 * dp, paint)
    }
}

private val CURVE_RED = 0xFFFF3B5C.toInt()
private val CURVE_VIOLET = 0xFF8E5CFF.toInt()
