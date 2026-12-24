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
 * A gear at the corner of the tool strip. Each tooth carries one group of tools, and each group's icon
 * sits on the ring. Turning the gear (a tap or a drag) brings the next group under the top mark; the group
 * in use shows large in the hollow centre, and its tools fill the strip beside the gear.
 * Sizes are drawn for a gear of 180 dp and scaled to the view.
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
    private var ring: RadialGradient? = null
    private var ringWidth = -1

    init {
        contentDescription = "گروه ابزارها"
        isClickable = true
    }

    /** One unit of the 180 dp design, in pixels. */
    private fun s(v: Float): Float = v * dp * min(width, height) / (180f * dp)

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
        val outer = min(width, height) / 2f - s(14f)
        val body = outer * 0.84f
        val hole = outer * 0.5f
        val ringRadius = (body + hole) / 2

        // Fixed mark at the top: the group under it is the one in use
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFF3B5C.toInt()
        path.reset()
        path.moveTo(cx, cy - outer - s(2f))
        path.lineTo(cx - s(5f), cy - outer - s(11f))
        path.lineTo(cx + s(5f), cy - outer - s(11f))
        path.close()
        canvas.drawPath(path, paint)

        // The body: a dark disc with a violet edge, turning as one piece with the teeth
        canvas.save()
        canvas.rotate(turned, cx, cy)
        paint.color = 0xFF8E5CFF.toInt()
        for (i in icons.indices) {
            canvas.save()
            canvas.rotate(i * step, cx, cy)
            canvas.drawRoundRect(cx - s(7f), cy - outer, cx + s(7f), cy - body + s(4f), s(4f), s(4f), paint)
            canvas.restore()
        }
        if (ringWidth != width || ring == null) {
            ringWidth = width
            ring = RadialGradient(cx, cy, body, intArrayOf(0xFF3A2A5C.toInt(), 0xFF1C1428.toInt(), 0xFF120F1D.toInt()),
                floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)
        }
        paint.shader = ring
        canvas.drawCircle(cx, cy, body, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(2.5f)
        paint.color = 0xFF8E5CFF.toInt()
        canvas.drawCircle(cx, cy, body - s(1.5f), paint)
        paint.style = Paint.Style.FILL
        canvas.restore()

        // Each group's icon on the ring; the one in use is red and upright
        val icon = s(22f)
        for (i in icons.indices) {
            val angle = Math.toRadians((i * step + turned).toDouble())
            val x = cx + ringRadius * sin(angle).toFloat()
            val y = cy - ringRadius * cos(angle).toFloat()
            val picture = picture(icons[i])
            picture.setTint(if (i == index) 0xFFFF3B5C.toInt() else 0xFFC9A6FF.toInt())
            picture.setBounds((x - icon / 2).toInt(), (y - icon / 2).toInt(), (x + icon / 2).toInt(), (y + icon / 2).toInt())
            picture.draw(canvas)
        }

        // The hollow centre shows the group that is in use, large
        paint.color = 0xFF07050B.toInt()
        canvas.drawCircle(cx, cy, hole, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = s(2f)
        paint.color = 0xFF8E5CFF.toInt()
        canvas.drawCircle(cx, cy, hole, paint)
        paint.style = Paint.Style.FILL
        val size = hole * 1.2f
        val picture = picture(icons[index])
        picture.setTint(0xFFFFFFFF.toInt())
        picture.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
        picture.draw(canvas)
    }
}
