package com.example.videoeditor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The animation timeline: a ruler, the camera and sound tracks, then one track per object.
 * Drag the ruler to scrub, tap a track to select it, drag a key to move it, drag elsewhere to scroll.
 */
internal class CgiTimeline(private val host: CgiActivity) : View(host) {

    var zoom = 1f
        private set
    private var scrollX = 0f
    private var scrollY = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val diamond = Path()
    private val glyph = HashMap<Int, android.graphics.drawable.Drawable>()

    private var mode = 0 // 0 none, 1 scrub, 2 pan, 3 key
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var keyFrom = 0
    private var keyTarget = -2
    private var keyChanged = false

    private fun px(v: Float) = v * resources.displayMetrics.density
    private fun labelW() = px(38f)
    private fun rulerH() = px(20f)
    private fun rowH() = px(30f)
    private fun slop() = px(8f)

    /** Track ids from the top: -2 camera, -3 sound, then the objects as the layers list shows them. */
    private fun tracks(): List<Int> {
        val out = ArrayList<Int>()
        out.add(-2)
        out.add(-3)
        for (o in host.scene.ordered(false)) out.add(o.id)
        return out
    }

    private fun total(): Int = max(1, host.scene.totalFrames)

    private fun pxPerFrame(): Float = max(1f, width - labelW()) / total() * zoom

    private fun xOf(f: Float): Float = labelW() + f * pxPerFrame() - scrollX

    private fun frameAt(x: Float): Int = ((x - labelW() + scrollX) / pxPerFrame()).roundToInt().coerceIn(0, total())

    private fun clampScroll() {
        val contentW = pxPerFrame() * total()
        val maxX = max(0f, contentW - (width - labelW()) + px(12f))
        scrollX = scrollX.coerceIn(0f, maxX)
        val contentH = rulerH() + tracks().size * rowH()
        scrollY = scrollY.coerceIn(0f, max(0f, contentH - height + px(8f)))
    }

    fun zoomTo(z: Float) {
        zoom = z.coerceIn(1f, 8f)
        clampScroll()
        invalidate()
    }

    /** While playing, keeps the playhead in view. */
    fun follow() {
        if (!host.playing || width <= 0) return
        val x = xOf(host.frameNo.toFloat())
        if (x > width - px(24f) || x < labelW()) {
            scrollX += x - width * 0.5f
            clampScroll()
        }
    }

    private fun icon(cv: Canvas, res: Int, cx: Float, cy: Float, size: Float, color: Int) {
        val d = glyph.getOrPut(res) { context.getDrawable(res)!!.mutate() }
        val half = size / 2f
        d.setBounds((cx - half).roundToInt(), (cy - half).roundToInt(), (cx + half).roundToInt(), (cy + half).roundToInt())
        d.setTint(color)
        d.draw(cv)
    }

    private fun iconOf(id: Int): Int = when (id) {
        -2 -> R.drawable.ic_camera
        -3 -> R.drawable.ic_music
        else -> host.scene.byId(id)?.let { host.kindIcon(it.kind) } ?: R.drawable.ic_cgi_cube
    }

    private fun keysOf(id: Int) = when (id) {
        -2 -> host.scene.camKeys
        -3 -> emptyList()
        else -> host.scene.byId(id)?.keys ?: emptyList()
    }

    override fun onDraw(cv: Canvas) {
        val s = host.scene
        val fps = s.fps.coerceAtLeast(1)
        // Ruler labels every step that leaves room for them
        val ppf = pxPerFrame()
        var step = 1
        for (candidate in intArrayOf(1, 2, 5, 10)) {
            step = candidate
            if (candidate * fps * ppf >= px(46f)) break
        }
        paint.style = Paint.Style.FILL
        paint.color = CgiTheme.PANEL
        cv.drawRect(0f, 0f, width.toFloat(), rulerH(), paint)
        paint.textSize = px(9.5f)
        paint.color = CgiTheme.DIM
        var sec = 0
        while (sec <= s.durSec) {
            val x = xOf((sec * fps).toFloat())
            if (x >= labelW() - 1f && x <= width) {
                paint.strokeWidth = px(1f)
                paint.style = Paint.Style.STROKE
                cv.drawLine(x, rulerH() - px(6f), x, rulerH(), paint)
                paint.style = Paint.Style.FILL
                cv.drawText("${sec}s", x + px(2f), rulerH() - px(7f), paint)
            }
            sec += step
        }

        val list = tracks()
        for ((i, id) in list.withIndex()) {
            val top = rulerH() + i * rowH() - scrollY
            if (top > height || top + rowH() < rulerH()) continue
            val cy = top + rowH() / 2f
            val selected = id == host.selId
            if (selected) {
                paint.style = Paint.Style.FILL
                paint.color = CgiTheme.VIOLET_SOFT
                cv.drawRect(0f, top, width.toFloat(), top + rowH(), paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = if (i % 2 == 0) 0x00000000 else 0x14FFFFFF
            cv.drawRect(labelW(), top, width.toFloat(), top + rowH(), paint)
            icon(cv, iconOf(id), labelW() / 2f, cy, px(16f), if (selected) CgiTheme.ACCENT else CgiTheme.DIM)
            if (id == -3) drawSound(cv, top, cy)
            val keys = keysOf(id)
            if (keys.size > 1) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = px(1.5f)
                paint.color = CgiTheme.VIOLET_SOFT
                cv.drawLine(max(labelW(), xOf(keys.first().frame.toFloat())), cy, xOf(keys.last().frame.toFloat()), cy, paint)
            }
            for (k in keys) {
                val x = xOf(k.frame.toFloat())
                if (x < labelW() - px(6f) || x > width + px(6f)) continue
                paint.style = Paint.Style.FILL
                paint.color = if (k.frame == host.frameNo) Color.WHITE else CgiTheme.ACCENT
                diamond.rewind()
                val r = px(4.5f)
                diamond.moveTo(x, cy - r)
                diamond.lineTo(x + r, cy)
                diamond.lineTo(x, cy + r)
                diamond.lineTo(x - r, cy)
                diamond.close()
                cv.drawPath(diamond, paint)
            }
        }
        val playX = xOf(host.frameNo.toFloat())
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = px(1.5f)
        paint.color = CgiTheme.RED
        cv.drawLine(playX, 0f, playX, height.toFloat(), paint)
        paint.style = Paint.Style.FILL
        cv.drawCircle(playX, px(5f), px(4f), paint)
    }

    /** The waveform of the sound, placed where the sound starts on the timeline. */
    private fun drawSound(cv: Canvas, top: Float, cy: Float) {
        val audio = host.scene.audio ?: return
        val peaks = host.peaks ?: return
        val fps = host.scene.fps.toFloat()
        val bucketFrames = Media.BUCKET_MS / 1000f * fps
        val start = audio.offsetMs / 1000f * fps
        paint.style = Paint.Style.FILL
        paint.color = CgiTheme.ACCENT
        paint.alpha = 170
        val half = px(9f)
        for (i in peaks.indices) {
            val x = xOf(start + i * bucketFrames)
            if (x > width) break
            val w = max(1f, bucketFrames * pxPerFrame())
            if (x + w < labelW()) continue
            val h = max(1f, peaks[i] * half * (if (audio.muted) 0f else audio.volume.coerceIn(0f, 1.5f)))
            cv.drawRect(x, cy - h, x + w * 0.8f, cy + h, paint)
        }
        paint.alpha = 255
    }

    private fun rowAt(y: Float): Int {
        val i = ((y - rulerH() + scrollY) / rowH()).toInt()
        return if (i in tracks().indices) i else -1
    }

    /** The track id under a screen height, or -1 when there is none. */
    private fun trackAt(y: Float): Int = tracks().getOrNull(rowAt(y)) ?: -1

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                moved = false
                keyChanged = false
                mode = when {
                    e.y < rulerH() -> 1
                    else -> {
                        val hit = keyAt(e.x, e.y)
                        if (hit != null) {
                            keyFrom = hit.first
                            keyTarget = hit.second
                            3
                        } else 2
                    }
                }
                if (mode == 1) scrubTo(e.x)
                if (mode == 3) host.beginGesture()
                if (host.playing) host.pause()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && (abs(e.x - downX) > slop() || abs(e.y - downY) > slop())) moved = true
                when (mode) {
                    1 -> scrubTo(e.x)
                    2 -> {
                        scrollX -= e.x - lastX
                        scrollY -= e.y - lastY
                        clampScroll()
                        invalidate()
                    }
                    3 -> if (moved) moveKey(frameAt(e.x))
                }
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                when (mode) {
                    2 -> if (!moved) select(trackAt(e.y))
                    3 -> if (!moved) {
                        select(keyTarget)
                        host.seek(keyFrom)
                    } else select(keyTarget)
                }
                mode = 0
            }
            MotionEvent.ACTION_CANCEL -> mode = 0
        }
        invalidate()
        return true
    }

    private fun scrubTo(x: Float) {
        host.seek(frameAt(x))
    }

    private fun keyAt(x: Float, y: Float): Pair<Int, Int>? {
        val i = rowAt(y)
        if (i < 0) return null
        val id = tracks()[i]
        val cy = rulerH() + i * rowH() - scrollY + rowH() / 2f
        if (abs(y - cy) > px(12f)) return null
        val k = keysOf(id).firstOrNull { abs(xOf(it.frame.toFloat()) - x) < px(10f) } ?: return null
        return k.frame to id
    }

    private fun moveKey(to: Int) {
        if (to == keyFrom) return
        if (!keyChanged) {
            host.snapshot()
            keyChanged = true
        }
        val s = host.scene
        if (keyTarget == -2) s.camKeys = CgiEdit.moveKey(s.camKeys, keyFrom, to)
        else s.byId(keyTarget)?.let { it.keys = CgiEdit.moveKey(it.keys, keyFrom, to) }
        keyFrom = to
        host.seek(to)
        host.dirty = true
    }

    private fun select(id: Int) {
        if (id == -3) {
            if (host.scene.audio == null) host.chooseAudio() else host.openPanel(CgiPanel.AUDIO)
            return
        }
        if (id == -1 || id == -9) return
        host.select(id)
    }
}
