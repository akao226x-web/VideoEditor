package com.example.videoeditor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The animation timeline, drawn like the video editor's: a fixed white playhead in the middle and the lanes
 * move under it. Only items with keyframes have a lane. The gap between two keys is a bar: drag a bar to move
 * it, drag its ends to change its length, drag a key to move it. Cut, copy and delete act on the selected bar.
 */
internal class CgiTimeline(private val host: CgiActivity) : View(host) {

    var zoom = 1f
        private set

    /** The moment under the white line, in frames. It follows the playhead unless the finger moves the timeline. */
    private var focus = 0f
    private var scrollY = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()
    private val glyph = HashMap<Int, Drawable>()

    /** The selected bar: its lane id and the index of its first key. */
    private var segLane: Int? = null
    private var segIndex = -1

    private var mode = MODE_NONE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var changed = false
    private var grabLane = 0
    private var grabIndex = 0
    private var grabBar = 0
    private var grabDelta = 0
    private var barOrigin: List<CgiKey> = emptyList()

    private fun px(v: Float) = v * resources.displayMetrics.density
    private fun labelW() = px(34f)
    private fun rulerH() = px(22f)
    private fun rowH() = px(34f)
    private fun slop() = px(8f)
    private fun centreX(): Float = labelW() + (width - labelW()) / 2f
    private fun total(): Int = max(1, host.scene.totalFrames)
    private fun pxPerFrame(): Float = max(1f, width - labelW()) / total() * zoom
    private fun xOf(f: Float): Float = centreX() + (f - focus) * pxPerFrame()
    private fun frameAt(x: Float): Float = focus + (x - centreX()) / pxPerFrame()
    private fun rowTop(i: Int): Float = rulerH() + i * rowH() - scrollY

    /** Lanes from the top: the camera when it is keyed, then every item that has keys. */
    private fun lanes(): List<Int> {
        val s = host.scene
        val out = ArrayList<Int>()
        if (s.camKeys.isNotEmpty()) out.add(-2)
        for (o in s.ordered(false)) if (o.keys.isNotEmpty()) out.add(o.id)
        return out
    }

    private fun keysOf(id: Int): List<CgiKey> = if (id == -2) host.scene.camKeys else host.scene.byId(id)?.keys ?: emptyList()

    private fun setKeys(id: Int, keys: List<CgiKey>) {
        if (id == -2) host.scene.camKeys = keys else host.scene.byId(id)?.keys = keys
    }

    private fun baseOf(id: Int): CgiPose? = if (id == -2) host.scene.camBase else host.scene.byId(id)?.base

    private fun clampScroll() {
        val contentH = rulerH() + lanes().size * rowH()
        scrollY = scrollY.coerceIn(0f, max(0f, contentH - height + px(8f)))
    }

    fun zoomTo(z: Float) {
        zoom = z.coerceIn(1f, 8f)
        focus = focus.coerceIn(0f, total().toFloat())
        clampScroll()
        invalidate()
    }

    /** While playing, the playhead stays in view: the timeline moves with it. */
    fun follow() {
        if (!host.playing || width <= 0) return
        focus = host.frameNo.toFloat()
    }

    private fun icon(cv: Canvas, res: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val d = glyph.getOrPut(res) { context.getDrawable(res)!!.mutate() }
        val half = size / 2f
        d.setBounds((cx - half).roundToInt(), (cy - half).roundToInt(), (cx + half).roundToInt(), (cy + half).roundToInt())
        d.setTint(color)
        d.draw(cv)
    }

    private fun iconOf(id: Int): Int = if (id == -2) R.drawable.ic_camera else host.scene.byId(id)?.let { host.kindIcon(it.kind) } ?: R.drawable.ic_cgi_cube

    /** Bar colour per lane: camera blue, items purple. */
    private fun barColor(id: Int): Int = if (id == -2) 0xFF3E6FB0.toInt() else 0xFF6A4BC4.toInt()

    override fun onDraw(cv: Canvas) {
        val s = host.scene
        if (mode == MODE_NONE) focus = host.frameNo.toFloat()
        val fps = s.fps.coerceAtLeast(1)
        val ppf = pxPerFrame()
        val left = labelW()

        // Ruler: a label every step, with small ticks; the frames show when zoomed in close
        paint.style = Paint.Style.FILL
        paint.color = CgiTheme.PANEL
        cv.drawRect(0f, 0f, width.toFloat(), rulerH(), paint)
        val steps = floatArrayOf(0.5f, 1f, 2f, 5f, 10f, 15f, 30f, 60f)
        val stepSec = steps.firstOrNull { it * fps * ppf >= px(60f) } ?: steps.last()
        paint.textSize = px(9.5f)
        paint.textAlign = Paint.Align.CENTER
        if (ppf >= px(6f)) {
            paint.color = 0xFF6E608C.toInt()
            val from = max(0, frameAt(left).toInt())
            val to = minOf(s.totalFrames.toFloat(), frameAt(width.toFloat())).toInt()
            for (f in from..to) {
                val x = xOf(f.toFloat())
                cv.drawRect(x - px(0.25f), rulerH() - px(4f), x + px(0.25f), rulerH(), paint)
            }
        }
        val first = max(0f, frameAt(left) / (stepSec * fps)).toInt()
        val last = minOf(s.durSec.toFloat() / stepSec, frameAt(width.toFloat()) / (stepSec * fps)).toInt()
        for (n in first..last) {
            val seconds = n * stepSec
            val x = xOf(seconds * fps)
            if (x < left - px(20f) || x > width + px(20f)) continue
            paint.color = 0xFFAA9BC8.toInt()
            cv.drawText(clock(seconds), x, rulerH() - px(8f), paint)
            cv.drawRect(x - px(0.5f), rulerH() - px(6f), x + px(0.5f), rulerH(), paint)
        }
        paint.textAlign = Paint.Align.LEFT

        // Lanes: the bars between keys, then the keys themselves
        for ((i, id) in lanes().withIndex()) {
            val top = rowTop(i)
            if (top > height || top + rowH() < rulerH()) continue
            val keys = keysOf(id)
            val selected = id == host.selId
            box.set(left, top + px(3f), width.toFloat() - px(4f), top + rowH() - px(3f))
            paint.style = Paint.Style.FILL
            paint.color = if (selected) 0xFF2E2148.toInt() else 0xFF1F1830.toInt()
            cv.drawRoundRect(box, px(6f), px(6f), paint)
            icon(cv, iconOf(id), labelW() / 2f, top + rowH() / 2f, px(16f), if (selected) CgiTheme.ACCENT else CgiTheme.DIM)

            for (k in 0 until keys.size - 1) {
                val x1 = xOf(keys[k].frame.toFloat())
                val x2 = xOf(keys[k + 1].frame.toFloat())
                if (x2 < left || x1 > width) continue
                val bar = RectF(x1, top + px(9f), x2, top + rowH() - px(9f))
                paint.style = Paint.Style.FILL
                paint.color = barColor(id)
                paint.alpha = 200
                cv.drawRoundRect(bar, px(5f), px(5f), paint)
                paint.alpha = 255
                if (segLane == id && segIndex == k) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = px(2f)
                    paint.color = Color.WHITE
                    cv.drawRoundRect(bar, px(5f), px(5f), paint)
                    paint.style = Paint.Style.FILL
                }
            }
            for (key in keys) {
                val x = xOf(key.frame.toFloat())
                if (x < left - px(8f) || x > width + px(8f)) continue
                drawKey(cv, x, top + rowH() / 2f, key.frame == host.frameNo)
            }
            if (selected) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = px(2f)
                paint.color = Color.WHITE
                cv.drawRoundRect(box, px(6f), px(6f), paint)
                paint.style = Paint.Style.FILL
            }
        }

        // The white line stays in the middle; the red dot marks it on the ruler
        val playX = centreX()
        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        cv.drawRect(playX - px(1f), 0f, playX + px(1f), height.toFloat(), paint)
        paint.color = CgiTheme.RED
        cv.drawCircle(playX, px(4f), px(4f), paint)
    }

    private fun clock(seconds: Float): String {
        val whole = seconds.toInt()
        val us = java.util.Locale.US
        return if (seconds == whole.toFloat()) String.format(us, "%d:%02d", whole / 60, whole % 60)
        else String.format(us, "%d:%02d.%d", whole / 60, whole % 60, ((seconds - whole) * 10).toInt())
    }

    /** A keyframe: a purple diamond with a white edge; the one under the playhead is red. */
    private fun drawKey(cv: Canvas, x: Float, cy: Float, current: Boolean) {
        val r = px(if (current) 6.5f else 5.5f)
        path.rewind()
        path.moveTo(x, cy - r)
        path.lineTo(x + r, cy)
        path.lineTo(x, cy + r)
        path.lineTo(x - r, cy)
        path.close()
        paint.style = Paint.Style.FILL
        paint.color = if (current) CgiTheme.RED else 0xFF8E5CFF.toInt()
        cv.drawPath(path, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px(1.3f)
        paint.color = Color.WHITE
        cv.drawPath(path, paint)
        paint.style = Paint.Style.FILL
    }

    /** The key of [lane] under the finger, as its index, or -1. */
    private fun keyIndexAt(lane: Int, row: Int, x: Float, y: Float): Int {
        val cy = rowTop(row) + rowH() / 2f
        if (abs(y - cy) > px(13f)) return -1
        return keysOf(lane).indexOfFirst { abs(xOf(it.frame.toFloat()) - x) < px(11f) }
    }

    /** The bar of [lane] under x, as the index of its first key, or -1. */
    private fun barIndexAt(lane: Int, x: Float): Int {
        val keys = keysOf(lane)
        for (k in 0 until keys.size - 1) {
            if (x >= xOf(keys[k].frame.toFloat()) && x <= xOf(keys[k + 1].frame.toFloat())) return k
        }
        return -1
    }

    private fun rowAt(y: Float): Int {
        val i = ((y - rulerH() + scrollY) / rowH()).toInt()
        return if (i in lanes().indices) i else -1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(e)
            MotionEvent.ACTION_MOVE -> drag(e)
            MotionEvent.ACTION_UP -> finish(e)
            MotionEvent.ACTION_CANCEL -> mode = MODE_NONE
        }
        invalidate()
        return true
    }

    private fun begin(e: MotionEvent) {
        downX = e.x
        downY = e.y
        lastX = e.x
        lastY = e.y
        moved = false
        changed = false
        mode = MODE_PAN
        if (host.playing) host.pause()
        if (e.y < rulerH()) {
            mode = MODE_SCRUB
            host.seek(frameAt(e.x).roundToInt())
            return
        }
        val row = rowAt(e.y)
        val lane = lanes().getOrNull(row) ?: return
        val keys = keysOf(lane)
        val k = keyIndexAt(lane, row, e.x, e.y)
        if (k >= 0) {
            mode = MODE_KEY
            grabLane = lane
            grabIndex = k
            grabBar = -1
            host.beginGesture()
            return
        }
        val b = barIndexAt(lane, e.x)
        if (b < 0) return
        val x1 = xOf(keys[b].frame.toFloat())
        val x2 = xOf(keys[b + 1].frame.toFloat())
        grabLane = lane
        grabBar = b
        host.beginGesture()
        when {
            e.x - x1 < px(10f) -> {
                mode = MODE_KEY
                grabIndex = b
            }
            x2 - e.x < px(10f) -> {
                mode = MODE_KEY
                grabIndex = b + 1
            }
            else -> {
                mode = MODE_BAR
                grabIndex = b
                barOrigin = keys
                grabDelta = 0
            }
        }
    }

    private fun drag(e: MotionEvent) {
        if (!moved && (abs(e.x - downX) > slop() || abs(e.y - downY) > slop())) moved = true
        when (mode) {
            MODE_SCRUB -> {
                focus = frameAt(e.x).coerceIn(0f, total().toFloat())
                host.seek(focus.roundToInt())
            }
            MODE_PAN -> {
                // Dragging the lanes moves them under the playhead, so the time changes with the finger
                focus = (focus - (e.x - lastX) / pxPerFrame()).coerceIn(0f, total().toFloat())
                scrollY -= e.y - lastY
                clampScroll()
                host.seek(focus.roundToInt())
            }
            MODE_KEY -> if (moved) moveKey(frameAt(e.x).roundToInt())
            MODE_BAR -> if (moved) moveBar(((e.x - downX) / pxPerFrame()).roundToInt())
        }
        lastX = e.x
        lastY = e.y
    }

    private fun finish(e: MotionEvent) {
        when (mode) {
            MODE_SCRUB -> host.seek(frameAt(e.x).roundToInt())
            MODE_PAN -> if (!moved) selectLane(lanes().getOrNull(rowAt(e.y)) ?: -1)
            MODE_KEY -> if (!moved) {
                selectLane(grabLane)
                host.seek(keysOf(grabLane).getOrNull(grabIndex)?.frame ?: host.frameNo)
                if (grabBar >= 0) selectBar(grabBar)
            }
            MODE_BAR -> if (!moved) {
                selectLane(grabLane)
                selectBar(grabBar)
            }
        }
        mode = MODE_NONE
    }

    private fun selectLane(id: Int) {
        if (id == -1) return
        if (id != segLane) {
            segLane = null
            segIndex = -1
        }
        host.select(id)
    }

    private fun selectBar(index: Int) {
        segLane = grabLane
        segIndex = index
    }

    private fun snapshotOnce() {
        if (!changed) {
            host.snapshot()
            changed = true
        }
    }

    /** Moves the key at grabIndex, staying between its neighbours so keys never swap or stack. */
    private fun moveKey(to: Int) {
        val keys = keysOf(grabLane)
        val i = grabIndex
        if (i !in keys.indices) return
        val lo = if (i > 0) keys[i - 1].frame + 1 else 0
        val hi = if (i < keys.size - 1) keys[i + 1].frame - 1 else total()
        if (lo > hi) return
        val target = to.coerceIn(lo, hi)
        if (target == keys[i].frame) return
        snapshotOnce()
        val list = keys.toMutableList()
        list[i] = keys[i].copy(frame = target)
        setKeys(grabLane, list)
        host.seek(target)
        host.dirty = true
    }

    /** Moves the bar and its two keys together, as far as the keys beside it allow. */
    private fun moveBar(d0: Int) {
        val keys = barOrigin
        val i = grabIndex
        if (i < 0 || i + 1 >= keys.size) return
        val minD = (if (i > 0) keys[i - 1].frame + 1 else 0) - keys[i].frame
        val maxD = (if (i + 2 < keys.size) keys[i + 2].frame - 1 else total()) - keys[i + 1].frame
        if (minD > maxD) return
        val d = d0.coerceIn(minD, maxD)
        if (d == grabDelta) return
        snapshotOnce()
        grabDelta = d
        val list = keys.toMutableList()
        list[i] = keys[i].copy(frame = keys[i].frame + d)
        list[i + 1] = keys[i + 1].copy(frame = keys[i + 1].frame + d)
        setKeys(grabLane, list)
        host.seek(list[i].frame)
        host.dirty = true
    }

    /** Whether a bar is selected, so the cut, copy and delete buttons can act. */
    fun hasSegment(): Boolean {
        val lane = segLane ?: return false
        return segIndex >= 0 && keysOf(lane).size > segIndex + 1
    }

    /** Splits the selected bar at the playhead: a key is added there, so the motion stays the same. */
    fun cutSelected() {
        val lane = segLane ?: return
        val keys = keysOf(lane)
        val a = keys.getOrNull(segIndex) ?: return
        val b = keys.getOrNull(segIndex + 1) ?: return
        val f = host.frameNo
        if (f <= a.frame || f >= b.frame) return
        val base = baseOf(lane) ?: return
        host.edit { setKeys(lane, CgiEdit.addKey(keys, base, f, CgiPose.sample(keys, base, f.toFloat()))) }
        invalidate()
    }

    /** Copies the selected bar to the playhead: its first key lands there. */
    fun copySelected() {
        val lane = segLane ?: return
        val keys = keysOf(lane)
        val a = keys.getOrNull(segIndex) ?: return
        val b = keys.getOrNull(segIndex + 1) ?: return
        val len = b.frame - a.frame
        val start = host.frameNo
        if (start + len > total()) return
        // Copying a bar onto itself would remove the source
        if (start <= b.frame && start + len >= a.frame) return
        val copies = keys.filter { it.frame in a.frame..b.frame }.map { it.copy(frame = it.frame - a.frame + start) }
        val rest = keys.filter { it.frame < start || it.frame > start + len }
        host.edit { setKeys(lane, (rest + copies).sortedBy { it.frame }) }
        invalidate()
    }

    /** Deletes the selected bar with its two keys. */
    fun deleteSelected() {
        val lane = segLane ?: return
        val keys = keysOf(lane)
        val a = keys.getOrNull(segIndex) ?: return
        val b = keys.getOrNull(segIndex + 1) ?: return
        host.edit { setKeys(lane, keys.filter { it.frame != a.frame && it.frame != b.frame }) }
        segLane = null
        segIndex = -1
        invalidate()
    }

    private companion object {
        const val MODE_NONE = 0
        const val MODE_SCRUB = 1
        const val MODE_PAN = 2
        const val MODE_KEY = 3
        const val MODE_BAR = 4
    }
}
