package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.media.MediaMetadataRetriever
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Where a point of the source video lands on the canvas, the same way the preview and the export place it. */
object Mapping {
    private fun turn(x: Float, y: Float, degrees: Float): Pair<Float, Float> {
        val a = Math.toRadians(degrees.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return (x * c - y * s) to (x * s + y * c)
    }

    fun fit(clip: Clip, w: Int, h: Int): Float {
        val turned = clip.rotation % 180 != 0
        return min(
            w.toFloat() / (if (turned) clip.height else clip.width),
            h.toFloat() / (if (turned) clip.width else clip.height)
        )
    }

    /** u,v are fractions of the upright source picture; the result is a fraction of the canvas. */
    fun toCanvas(clip: Clip, key: Keyframe, w: Int, h: Int, u: Float, v: Float): Pair<Float, Float> {
        val f = fit(clip, w, h)
        var p = turn((u - 0.5f) * clip.width * f, (v - 0.5f) * clip.height * f, clip.rotation.toFloat())
        p = turn(p.first * key.zoom, p.second * key.zoom, key.angle)
        return (0.5f + (p.first + key.x * w) / w) to (0.5f + (p.second + key.y * h) / h)
    }

    /** The other way round: a place on the canvas to a place on the source picture. */
    fun fromCanvas(clip: Clip, key: Keyframe, w: Int, h: Int, cx: Float, cy: Float): Pair<Float, Float> {
        val f = fit(clip, w, h)
        var p = (cx - 0.5f) * w - key.x * w to (cy - 0.5f) * h - key.y * h
        p = turn(p.first, p.second, -key.angle)
        p = turn(p.first / key.zoom, p.second / key.zoom, -clip.rotation.toFloat())
        return (0.5f + p.first / (clip.width * f)) to (0.5f + p.second / (clip.height * f))
    }
}

/** One place of the followed spot: source time and the spot as fractions of the upright source picture. */
data class TrackPoint(val timeMs: Long, val u: Float, val v: Float)

/** Follows a small patch of picture from frame to frame by comparing brightness. */
object Tracker {

    private class Gray(val w: Int, val h: Int, val v: IntArray)

    private fun gray(retriever: MediaMetadataRetriever, ms: Long, w: Int, h: Int): Gray? {
        val bitmap = Media.frame(retriever, ms, w, h) ?: return null
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val result = Gray(bitmap.width, bitmap.height, IntArray(pixels.size) {
            val c = pixels[it]
            (Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100
        })
        bitmap.recycle()
        return result
    }

    private fun at(g: Gray, x: Int, y: Int) = g.v[y.coerceIn(0, g.h - 1) * g.w + x.coerceIn(0, g.w - 1)]

    /**
     * Follows the spot (u0, v0) of the picture at fromMs towards toMs, which may be earlier or later.
     * radius is the size of the followed patch as a fraction of the picture width.
     */
    fun track(
        context: Context, clip: Clip, fromMs: Long, toMs: Long, u0: Float, v0: Float, radius: Float,
        progress: (Float) -> Unit, cancelled: () -> Boolean, quality: Int = 1
    ): List<TrackPoint> {
        val WIDTH = when (quality) { 0 -> 112; 2 -> 224; else -> 160 }
        val STEP_MS = when (quality) { 0 -> 200L; 2 -> 66L; else -> 100L }
        val SEARCH = when (quality) { 0 -> 10; 2 -> 18; else -> 14 }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, clip.uri)
            val h = (WIDTH * clip.height / clip.width.toFloat()).toInt().coerceIn(48, 400)
            val first = gray(retriever, fromMs, WIDTH, h) ?: return emptyList()
            val r = (radius * first.w).toInt().coerceIn(6, 22)
            val side = 2 * r + 1
            var cx = (u0 * first.w).toInt().coerceIn(0, first.w - 1)
            var cy = (v0 * first.h).toInt().coerceIn(0, first.h - 1)
            val template = FloatArray(side * side)
            for (y in 0 until side) for (x in 0 until side) template[y * side + x] = at(first, cx - r + x, cy - r + y).toFloat()

            val result = mutableListOf(TrackPoint(fromMs, u0, v0))
            val direction = if (toMs >= fromMs) 1 else -1
            val total = abs(toMs - fromMs).coerceAtLeast(1)
            var time = fromMs + direction * STEP_MS
            var lost = 0
            while ((direction > 0 && time <= toMs) || (direction < 0 && time >= toMs)) {
                if (cancelled()) break
                val frame = gray(retriever, time.coerceAtLeast(0), WIDTH, h) ?: break
                var best = Float.MAX_VALUE
                var bx = cx
                var by = cy
                val stride = if (r > 12) 2 else 1
                for (dy in -SEARCH..SEARCH) {
                    for (dx in -SEARCH..SEARCH) {
                        var sum = 0f
                        var y = 0
                        while (y < side && sum < best) {
                            var x = 0
                            while (x < side) {
                                sum += abs(at(frame, cx + dx - r + x, cy + dy - r + y) - template[y * side + x])
                                x += stride
                            }
                            y += stride
                        }
                        if (sum < best) {
                            best = sum
                            bx = cx + dx
                            by = cy + dy
                        }
                    }
                }
                val perPixel = best / ((side / stride + 1) * (side / stride + 1))
                if (perPixel > 38f) {
                    // The subject cannot be found here: stay where it was
                    lost++
                    if (lost >= 6) break
                } else {
                    lost = 0
                    cx = bx
                    cy = by
                    // The patch changes slowly with the subject's pose
                    for (y in 0 until side) for (x in 0 until side) {
                        template[y * side + x] = template[y * side + x] * 0.9f + at(frame, cx - r + x, cy - r + y) * 0.1f
                    }
                }
                result += TrackPoint(time, cx.toFloat() / frame.w, cy.toFloat() / frame.h)
                progress(abs(time - fromMs).toFloat() / total)
                time += direction * STEP_MS
            }
            return result.sortedBy { it.timeMs }
        } finally {
            runCatching { retriever.release() }
        }
    }
}

/** Shows only what is inside the shape; the rest of the picture is painted with the background colour. */
class MaskFrame(context: Context) : FrameLayout(context) {
    private var shape: Path? = null

    private var shown = Color.TRANSPARENT

    fun setShape(path: Path?, color: Int) {
        shape = path
        val wanted = if (path == null) Color.TRANSPARENT else color
        if (wanted != shown) {
            shown = wanted
            setBackgroundColor(wanted)
        }
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val path = shape
        if (path == null) {
            super.dispatchDraw(canvas)
            return
        }
        canvas.save()
        canvas.clipPath(path)
        super.dispatchDraw(canvas)
        canvas.restore()
    }
}

/**
 * A layer over the frame that takes the touches: a tap picks a subject (a circle), or a finger
 * draws a line round it (a shape). Points are fractions of the frame.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PickView(context: Context, private val onChange: () -> Unit) : View(context) {
    enum class Mode { SUBJECT, SHAPE }

    var mode = Mode.SUBJECT
    var frame = android.graphics.RectF()
    var subject: Pair<Float, Float>? = null
    var outline = mutableListOf<Pair<Float, Float>>()
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun clear() {
        subject = null
        outline = mutableListOf()
        invalidate()
        onChange()
    }

    private fun fraction(e: MotionEvent) = ((e.x - frame.left) / frame.width()).coerceIn(0f, 1f) to
        ((e.y - frame.top) / frame.height()).coerceIn(0f, 1f)

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN && !frame.contains(e.x, e.y)) return true
        when (mode) {
            Mode.SUBJECT -> if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                subject = fraction(e)
                invalidate()
                if (e.actionMasked == MotionEvent.ACTION_DOWN) onChange()
            }
            Mode.SHAPE -> when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    outline = mutableListOf(fraction(e))
                    invalidate()
                    onChange()
                }
                MotionEvent.ACTION_MOVE -> {
                    val p = fraction(e)
                    val last = outline.lastOrNull()
                    if (last == null || abs(p.first - last.first) * frame.width() + abs(p.second - last.second) * frame.height() > 6 * dp) {
                        outline.add(p)
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> onChange()
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        subject?.let { (u, v) ->
            val x = frame.left + u * frame.width()
            val y = frame.top + v * frame.height()
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3 * dp
            paint.color = Color.WHITE
            canvas.drawCircle(x, y, 28 * dp, paint)
            paint.color = Color.rgb(255, 59, 92)
            canvas.drawCircle(x, y, 33 * dp, paint)
            paint.style = Paint.Style.FILL
            canvas.drawCircle(x, y, 4 * dp, paint)
        }
        if (outline.size > 1) {
            val path = Path()
            outline.forEachIndexed { i, (u, v) ->
                val x = frame.left + u * frame.width()
                val y = frame.top + v * frame.height()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3 * dp
            paint.color = Color.WHITE
            canvas.drawPath(path, paint)
            paint.color = Color.rgb(142, 92, 255)
            paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(14 * dp, 10 * dp), 0f)
            canvas.drawPath(path, paint)
            paint.pathEffect = null
        }
    }
}
