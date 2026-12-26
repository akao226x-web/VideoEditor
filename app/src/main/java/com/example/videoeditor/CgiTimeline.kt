package com.example.videoeditor

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The animation timeline, drawn like the video editor's: a fixed white playhead in the middle, and the
 * tracks move under it. Drag anywhere on the tracks to move through time, tap a track to select it,
 * drag a keyframe to move it. Camera, sound and objects each have a rounded lane.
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
    private val glyph = HashMap<Int, android.graphics.drawable.Drawable>()

    private var mode = 0 // 0 none, 1 scrub on the ruler, 2 move the timeline, 3 key
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false
    private var keyFrom = 0
    private var keyTarget = -2
    private var keyChanged = false

    private fun px(v: Float) = v * resources.displayMetrics.density
    private fun labelW() = px(34f)
    private fun rulerH() = px(22f)
    private fun rowH() = px(34f)
    private fun slop() = px(8f)
    private fun centreX(): Float = labelW() + (width - labelW()) / 2f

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

    private fun xOf(f: Float): Float = centreX() + (f - focus) * pxPerFrame()

    private fun frameAt(x: Float): Float = focus + (x - centreX()) / pxPerFrame()

    private fun clampFocus() {
        focus = focus.coerceIn(0f, total().toFloat())
        val contentH = rulerH() + tracks().size * rowH()
        scrollY = scrollY.coerceIn(0f, max(0f, contentH - height + px(8f)))
    }

    fun zoomTo(z: Float) {
        zoom = z.coerceIn(1f, 8f)
        clampFocus()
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

    /** Bar colour per track: camera blue, objects purple, sound green. */
    private fun barColor(id: Int): Int = when (id) {
        -2 -> 0xFF3E6FB0.toInt()
        -3 -> 0xFF1E4E32.toInt()
        else -> 0xFF6A4BC4.toInt()
    }

    override fun onDraw(cv: Canvas) {
        val s = host.scene
        if (mode == 0) focus = host.frameNo.toFloat()
        val fps = s.fps.coerceAtLeast(1)
        val ppf = pxPerFrame()
        val list = tracks()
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

        // Lanes and their bars
        for ((i, id) in list.withIndex()) {
            val top = rulerH() + i * rowH() - scrollY
            if (top > height || top + rowH() < rulerH()) continue
            val selected = id == host.selId
            box.set(left, top + px(3f), width.toFloat() - px(4f), top + rowH() - px(3f))
            paint.style = Paint.Style.FILL
            paint.color = if (selected) 0xFF2E2148.toInt() else 0xFF1F1830.toInt()
            cv.drawRoundRect(box, px(6f), px(6f), paint)
            icon(cv, iconOf(id), labelW() / 2f, top + rowH() / 2f, px(16f), if (selected) CgiTheme.ACCENT else CgiTheme.DIM)

            if (id == -3) drawSound(cv, top, box)
            val keys = keysOf(id)
            if (keys.isNotEmpty()) {
                val xs = keys.map { xOf(it.frame.toFloat()) }
                val span = RectF(xs.first() - px(3f), top + px(9f), xs.last() + px(3f), top + rowH() - px(9f))
                if (keys.size > 1 && span.width() > 0f) {
                    paint.color = barColor(id)
                    paint.alpha = 200
                    cv.drawRoundRect(span, px(5f), px(5f), paint)
                    paint.alpha = 255
                }
                for (k in keys) {
                    val x = xOf(k.frame.toFloat())
                    if (x < left - px(8f) || x > width + px(8f)) continue
                    drawKey(cv, x, top + rowH() / 2f, k.frame == host.frameNo)
                }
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

    /** The waveform of the sound, starting where the sound starts on the timeline. */
    private fun drawSound(cv: Canvas, top: Float, lane: RectF) {
        val audio = host.scene.audio ?: return
        val peaks = host.peaks ?: return
        val fps = host.scene.fps.toFloat()
        val bucketFrames = Media.BUCKET_MS / 1000f * fps
        val start = audio.offsetMs / 1000f * fps
        val cy = top + rowH() / 2f
        val half = px(10f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF96EB8C.toInt()
        paint.alpha = 200
        val w = max(1f, bucketFrames * pxPerFrame())
        for (i in peaks.indices) {
            val x = xOf(start + i * bucketFrames)
            if (x > width) break
            if (x + w < lane.left) continue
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
                if (mode == 1) host.seek(frameAt(e.x).roundToInt())
                if (mode == 3) host.beginGesture()
                if (host.playing) host.pause()
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && (abs(e.x - downX) > slop() || abs(e.y - downY) > slop())) moved = true
                when (mode) {
                    1 -> {
                        focus = frameAt(e.x).coerceIn(0f, total().toFloat())
                        host.seek(focus.roundToInt())
                    }
                    2 -> {
                        // Dragging the tracks moves them under the playhead, so the time changes with the finger
                        focus = (focus - (e.x - lastX) / pxPerFrame()).coerceIn(0f, total().toFloat())
                        scrollY -= e.y - lastY
                        clampFocus()
                        host.seek(focus.roundToInt())
                    }
                    3 -> if (moved) moveKey(frameAt(e.x).roundToInt())
                }
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_UP -> {
                when (mode) {
                    1 -> host.seek(frameAt(e.x).roundToInt())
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

    private fun keyAt(x: Float, y: Float): Pair<Int, Int>? {
        val i = rowAt(y)
        if (i < 0) return null
        val id = tracks()[i]
        val cy = rulerH() + i * rowH() - scrollY + rowH() / 2f
        if (abs(y - cy) > px(13f)) return null
        val k = keysOf(id).firstOrNull { abs(xOf(it.frame.toFloat()) - x) < px(11f) } ?: return null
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
