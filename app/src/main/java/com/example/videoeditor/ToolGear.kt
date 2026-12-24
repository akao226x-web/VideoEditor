package com.example.videoeditor

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.*

/**
 * A gear at the corner of the tool strip. Each tooth stands for one group of tools; turning the gear
 * (a tap or a drag) brings the next group to the top mark, and the group's icon shows in the hollow centre.
 */
@SuppressLint("ViewConstructor")
class ToolGear(context: Context, private val icons: List<Int>, private val onChange: (Int) -> Unit) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val step = 360f / icons.size
    /** Turned angle in degrees; the group at the top is the one that fits -turned / step. */
    private var turned = 0f
    private var index = 0
    private var last = 0f
    private var dragging = false
    private var travelled = 0f
    private var spinner: ValueAnimator? = null
    private val pictures = HashMap<Int, Drawable>()

    init {
        contentDescription = "گروه ابزارها"
        isClickable = true
    }

    private fun groupAt(turn: Float): Int {
        val n = icons.size
        return (((-turn / step).roundToInt() % n) + n) % n
    }

    /** The nearest turn that puts a tooth at the top, so the gear never spins a full turn back. */
    private fun snapped(turn: Float): Float = -(-turn / step).roundToInt() * step

    private fun angleOf(x: Float, y: Float): Float =
        Math.toDegrees(atan2((y - height / 2f).toDouble(), (x - width / 2f).toDouble())).toFloat()

    private fun settle(target: Float) {
        spinner?.cancel()
        spinner = ValueAnimator.ofFloat(turned, target).apply {
            duration = 420
            interpolator = OvershootInterpolator(1.4f)
            addUpdateListener {
                turned = it.animatedValue as Float
                invalidate()
            }
            start()
        }
        val now = groupAt(target)
        if (now != index) {
            index = now
            onChange(index)
        }
    }

    /** Turns the gear to the given group, as if it had been tapped. */
    fun select(group: Int) {
        if (group !in icons.indices || group == index) return
        val turns = Math.floorMod(group - groupAt(turned), icons.size)
        settle(turned - (if (turns > icons.size / 2) turns - icons.size else turns) * step)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                spinner?.cancel()
                last = angleOf(event.x, event.y)
                travelled = 0f
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val now = angleOf(event.x, event.y)
                var delta = now - last
                if (delta > 180f) delta -= 360f
                if (delta < -180f) delta += 360f
                last = now
                travelled += abs(delta)
                if (travelled > 8f) dragging = true
                if (dragging) {
                    turned += delta
                    val before = index
                    index = groupAt(turned)
                    if (index != before) onChange(index)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                // A tap turns the gear on to the next group; a drag settles on the nearest one
                if (!dragging) {
                    settle(snapped(turned) - step)
                    performClick()
                } else settle(snapped(turned))
            }
            MotionEvent.ACTION_CANCEL -> settle(snapped(turned))
        }
        return true
    }

    private fun picture(id: Int): Drawable = pictures.getOrPut(id) { context.getDrawable(id)!!.mutate() }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val outer = min(width, height) / 2f - 5 * dp
        val body = outer * 0.8f
        val hole = outer * 0.42f

        // Fixed mark at the top: the group under it is the one in use
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFF3B5C.toInt()
        path.reset()
        path.moveTo(cx, cy - outer - 1 * dp)
        path.lineTo(cx - 3 * dp, cy - outer - 6 * dp)
        path.lineTo(cx + 3 * dp, cy - outer - 6 * dp)
        path.close()
        canvas.drawPath(path, paint)

        canvas.save()
        canvas.rotate(turned, cx, cy)
        // The teeth: one for each group
        paint.color = 0xFF8E5CFF.toInt()
        for (i in icons.indices) {
            canvas.save()
            canvas.rotate(i * step, cx, cy)
            canvas.drawRoundRect(cx - 4.5f * dp, cy - outer, cx + 4.5f * dp, cy - body + 3 * dp, 2.5f * dp, 2.5f * dp, paint)
            canvas.restore()
        }
        paint.color = 0xFF2A1F45.toInt()
        canvas.drawCircle(cx, cy, body, paint)
        // Each group as a dot on the wheel, the one in use lit
        for (i in icons.indices) {
            canvas.save()
            canvas.rotate(i * step, cx, cy)
            paint.color = if (i == index) 0xFFFF3B5C.toInt() else 0xFFC9A6FF.toInt()
            canvas.drawCircle(cx, cy - (body + hole) / 2, if (i == index) 3.4f * dp else 2.4f * dp, paint)
            canvas.restore()
        }
        canvas.restore()

        // The hollow centre shows the group that is in use
        paint.color = 0xFF120F1D.toInt()
        canvas.drawCircle(cx, cy, hole, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * dp
        paint.color = 0x558E5CFF
        canvas.drawCircle(cx, cy, hole, paint)
        paint.style = Paint.Style.FILL
        val size = hole * 1.15f
        val picture = picture(icons[index])
        picture.setTint(0xFFC9A6FF.toInt())
        picture.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
        picture.draw(canvas)
    }
}
