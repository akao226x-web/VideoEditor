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
