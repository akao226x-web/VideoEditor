package com.example.videoeditor

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** A square where a finger draws a closed shape. */
class ShapePad(context: Context) : View(context) {
    val pts = mutableListOf<Pair<Float, Float>>()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFC9A6FF.toInt(); style = Paint.Style.STROKE; strokeWidth = 5f
    }
    private val fill = Paint().apply { color = 0x33C9A6FF }
    var tapMode = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!tapMode) pts.clear()
                pts += e.x to e.y
            }
            MotionEvent.ACTION_MOVE -> if (!tapMode) pts += e.x to e.y
        }
        invalidate()
        return true
    }

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF120C1E.toInt())
        if (pts.size < 2) {
            pts.forEach { c.drawCircle(it.first, it.second, 8f, line) }
            return
        }
        val p = Path()
        pts.forEachIndexed { i, q -> if (i == 0) p.moveTo(q.first, q.second) else p.lineTo(q.first, q.second) }
        p.close()
        c.drawPath(p, fill)
        c.drawPath(p, line)
        if (tapMode) pts.forEach { c.drawCircle(it.first, it.second, 8f, line) }
    }

    /** Result: centre, size and the points around the centre from -1 to 1 (null when too few). */
    fun result(): Triple<Pair<Float, Float>, Pair<Float, Float>, List<Float>>? {
        if (pts.size < 3) return null
        val step = max(1, pts.size / 60)
        val use = pts.filterIndexed { i, _ -> i % step == 0 }
        val x0 = use.minOf { it.first }; val x1 = use.maxOf { it.first }
        val y0 = use.minOf { it.second }; val y1 = use.maxOf { it.second }
        val w = max(x1 - x0, 1f); val h = max(y1 - y0, 1f)
        val out = use.flatMap { listOf((it.first - x0) / w * 2 - 1, (it.second - y0) / h * 2 - 1) }
        return Triple((x0 + w / 2) / width to (y0 + h / 2) / height, (w / width) to (h / height), out)
    }
}

object MaskUi {
    fun draw(context: Context, tap: Boolean, done: (cx: Float, cy: Float, rw: Float, rh: Float, pts: List<Float>) -> Unit) {
        val pad = ShapePad(context).apply { tapMode = tap }
        val size = (context.resources.displayMetrics.density * 280).toInt()
        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(if (tap) "روی نقطه‌ها بزن" else "دور ناحیه خط بکش")
            .setView(android.widget.FrameLayout(context).apply {
                setPadding(24, 24, 24, 24)
                addView(pad, android.widget.FrameLayout.LayoutParams(size, size))
            })
            .setPositiveButton("تأیید") { _, _ ->
                pad.result()?.let { (c, s, p) -> done(c.first, c.second, s.first, s.second, p) }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }
}

/** Shows the outline of the chosen mask on the picture: one finger moves it, two fingers resize it. */
class MaskEditView(context: Context) : View(context) {
    var onMove: (Float, Float) -> Unit = { _, _ -> }
    var onScale: (Float) -> Unit = {}
    private var pose: MaskMath.Pose? = null
    private var kind = 0
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 3f
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF3B5C.toInt() }
    private var lastX = 0f
    private var lastY = 0f
    private var lastDist = 0f

    fun show(kind: Int, pose: MaskMath.Pose) {
        this.kind = kind
        this.pose = pose
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val p = pose ?: return
        c.save()
        c.translate(p.cx * width, p.cy * height)
        c.rotate(p.angle)
        val r = android.graphics.RectF(-p.hx * width, -p.hy * height, p.hx * width, p.hy * height)
        if (kind == 0) c.drawOval(r, line) else c.drawRect(r, line)
        c.restore()
        c.drawCircle(p.cx * width, p.cy * height, 8f, dot)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width == 0 || height == 0) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; lastDist = 0f }
            MotionEvent.ACTION_POINTER_DOWN -> lastDist = dist(e)
            MotionEvent.ACTION_MOVE -> if (e.pointerCount >= 2) {
                val d = dist(e)
                if (lastDist > 0f && d > 0f) onScale(d / lastDist)
                lastDist = d
                lastX = e.x; lastY = e.y
            } else {
                onMove((e.x - lastX) / width, (e.y - lastY) / height)
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_POINTER_UP -> { lastDist = 0f; lastX = e.getX(0); lastY = e.getY(0) }
        }
        return true
    }

    private fun dist(e: MotionEvent) = Math.hypot((e.getX(0) - e.getX(1)).toDouble(), (e.getY(0) - e.getY(1)).toDouble()).toFloat()
}
