package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import java.util.Locale
import java.util.concurrent.Executors
import android.view.HapticFeedbackConstants
import kotlin.math.abs

/** Id used when the selection is a piece of the main video. */
const val VIDEO = -1L

/**
 * Scrolling timeline with a fixed playhead in the middle. Under the video there is one bar for
 * every song, text and overlay; a selected bar can be moved and its ends dragged.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class TimelineView(context: Context, private val listener: Listener) : View(context) {

    interface Listener {
        fun onScrub(time: Long)
        /** VIDEO, the id of a bar, or null when the selection is cleared. */
        fun onSelect(id: Long?)
        fun onEditStart()
        fun onEdit(item: Timed)
        fun onEditEnd()
        /** The arrow above the cut before clip number index. */
        fun onTransition(index: Int)
        /** A bar was held down: select it without moving the playhead. */
        fun onHold(id: Long)
        /** A piece of the main video was dragged to a new place. */
        fun onReorder(from: Int, to: Int)
        /** A keyframe marker was tapped; clipIndex is the piece of the video when owner is VIDEO. */
        fun onKeyTap(owner: Long, clipIndex: Int, timeMs: Long)
    }

    var project = Project()
        set(value) { field = value; invalidate() }
    var positionMs = 0L
        set(value) { field = value; invalidate() }
    var selected: Long? = null
        set(value) { field = value; invalidate() }
    /** While on, tapping a bar adds it to or takes it out of the chosen bars. */
    var multiMode = false
    var multi: Set<Long> = emptySet()
        set(value) { field = value; invalidate() }
    var waveforms: Map<Uri, FloatArray> = emptyMap()
        set(value) { field = value; invalidate() }

    private val dp = resources.displayMetrics.density
    /** 1 is 60 dp for a second; pinching or the + and - buttons change it. */
    private var zoom = 1f
    private val pxPerMs: Float get() = 60 * dp / 1000f * zoom

    private val scaler = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            setZoom(zoom * detector.scaleFactor)
            return true
        }
    })
    private var pinching = false

    private fun setZoom(value: Float) {
        zoom = value.coerceIn(0.2f, 30f)
        invalidate()
    }

    /** Used by the zoom buttons in the control row. */
    fun zoomStep(plus: Boolean) = setZoom(zoom * if (plus) 1.6f else 1 / 1.6f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbs = HashMap<String, Bitmap?>()
    private val loader = Executors.newSingleThreadExecutor()
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    private val videoTop = 46 * dp
    private val videoBottom = 94 * dp
    private val cutY = 34 * dp
    private var scroll = 0f
    private var rows = emptyList<Pair<Timed, RectF>>()

    /** The keyframe being edited: the owner (VIDEO or the id of a bar) and the time of the key. */
    var selectedKey: Pair<Long, Long>? = null
        set(value) {
            field = value
            invalidate()
        }

    /** One keyframe marker: a diamond, red when it is the one being edited. */
    private fun drawKey(canvas: Canvas, x: Float, y: Float, chosen: Boolean) {
        val r = (if (chosen) 8.5f else 7f) * dp
        val diamond = Path().apply {
            moveTo(x, y - r)
            lineTo(x + r, y)
            lineTo(x, y + r)
            lineTo(x - r, y)
            close()
        }
        paint.style = Paint.Style.FILL
        paint.color = if (chosen) 0xFFFF3B5C.toInt() else 0xFF8E5CFF.toInt()
        canvas.drawPath(diamond, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (chosen) 2f else 1.5f) * dp
        paint.color = Color.WHITE
        canvas.drawPath(diamond, paint)
        paint.style = Paint.Style.FILL
    }

    /** A thin line joins the markers of one bar, so the span that moves can be seen. */
    private fun drawKeySpan(canvas: Canvas, xs: List<Float>, y: Float) {
        if (xs.size < 2) return
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * dp
        paint.color = 0xAAC9A6FF.toInt()
        canvas.drawLine(xs.first(), y, xs.last(), y, paint)
        paint.style = Paint.Style.FILL
    }

    private enum class Mode { SCROLL, MOVE, LEFT, RIGHT, REORDER }
    private var mode = Mode.SCROLL
    private var downX = 0f
    private var downY = 0f
    private var downPosition = 0L
    private var downScroll = 0f
    private var dragged = false
    private var target: Timed? = null
    private var holdTimer: Runnable? = null
    private var reorderFrom = -1
    private var reorderDrop = -1
    private var reorderX = 0f

    private fun cancelHold() {
        holdTimer?.let { removeCallbacks(it) }
        holdTimer = null
    }

    /** Holding a bar picks it up so it can be dragged; holding the video picks up that piece. */
    private fun holdFired() {
        holdTimer = null
        if (dragged) return
        val bar = rows.find { it.second.contains(downX, downY) }
        if (bar != null) {
            val item = project.find(bar.first.id) ?: return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            listener.onHold(item.id)
            mode = Mode.MOVE
            target = item
            dragged = true
            listener.onEditStart()
            return
        }
        val time = timeAt(downX)
        if (downY in videoTop..videoBottom && time in 0 until project.videoMs && project.clips.size > 1) {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            mode = Mode.REORDER
            reorderFrom = project.indexAt(time)
            reorderDrop = reorderFrom
            reorderX = downX
            dragged = true
            listener.onEditStart()
            invalidate()
        }
    }

    private fun xOf(time: Long) = width / 2f + (time - positionMs) * pxPerMs
    private fun timeAt(x: Float) = positionMs + ((x - width / 2f) / pxPerMs).toLong()

    /** The row each bar is drawn on, from the last layout. */
    private val rowOf = HashMap<Long, Int>()
    private var downRow = 0

    /**
     * Every bar sits on a row. A bar the person moved up or down keeps its row (a busy row pushes it down);
     * the others go effects, songs, overlays, texts, and bars that do not overlap share a row.
     */
    private fun layoutRows(): List<Pair<Timed, RectF>> {
        val rowHeight = 34 * dp
        val step = rowHeight + 4 * dp
        val top = videoBottom + 6 * dp - scroll
        val busy = ArrayList<MutableList<Timed>>()
        fun free(row: Int, item: Timed): Boolean {
            while (busy.size <= row) busy.add(mutableListOf())
            return busy[row].none { it.atMs < item.endMs && it.endMs > item.atMs }
        }
        rowOf.clear()
        for (item in project.items.filter { it.meta.lane >= 0 }.sortedWith(compareBy({ it.meta.lane }, { it.atMs }))) {
            var row = item.meta.lane
            while (!free(row, item)) row++
            busy[row].add(item)
            rowOf[item.id] = row
        }
        var start = 0
        for (group in listOf(project.effects, project.sounds, project.overlays, project.texts)) {
            var last = start - 1
            for (item in group.filter { it.meta.lane < 0 }.sortedBy { it.atMs }) {
                var row = start
                while (!free(row, item)) row++
                busy[row].add(item)
                rowOf[item.id] = row
                last = maxOf(last, row)
            }
            start = last + 1
        }
        return project.items.map { item ->
            val y = top + (rowOf[item.id] ?: 0) * step
            item to RectF(xOf(item.atMs), y, xOf(item.endMs), y + rowHeight)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaler.onTouchEvent(event)
        if (scaler.isInProgress || event.pointerCount > 1) {
            if (!pinching) {
                // Two fingers change the zoom; whatever one finger was doing stops
                cancelHold()
                if (mode == Mode.REORDER) {
                    reorderFrom = -1
                    mode = Mode.SCROLL
                } else if (dragged && target != null) listener.onEditEnd()
                target = null
                dragged = true
                pinching = true
                invalidate()
            }
            return true
        }
        if (pinching) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) pinching = false
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                downPosition = positionMs
                downScroll = scroll
                dragged = false
                mode = Mode.SCROLL
                target = null
                rows.find { it.first.id == selected }?.let { (_, rect) ->
                    val item = selected?.let { project.find(it) } ?: return@let
                    if (item.meta.locked) return@let
                    val reach = 18 * dp
                    if (event.y in rect.top - 4 * dp..rect.bottom + 4 * dp) {
                        mode = when {
                            abs(event.x - rect.left) < reach -> Mode.LEFT
                            abs(event.x - rect.right) < reach -> Mode.RIGHT
                            event.x in rect.left..rect.right -> Mode.MOVE
                            else -> Mode.SCROLL
                        }
                        if (mode != Mode.SCROLL) target = item
                        downRow = rowOf[item.id] ?: 0
                    }
                }
                cancelHold()
                holdTimer = Runnable { holdFired() }.also { postDelayed(it, 380) }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (mode == Mode.REORDER) {
                    reorderX = event.x
                    reorderDrop = project.indexAt(timeAt(event.x).coerceIn(0, maxOf(0, project.videoMs - 1)))
                    invalidate()
                    return true
                }
                if (!dragged && abs(dx) < slop && abs(dy) < slop) return true
                cancelHold()
                if (!dragged) {
                    dragged = true
                    if (target != null) listener.onEditStart()
                }
                val item = target
                if (item == null) {
                    val lowest = (rows.maxOfOrNull { it.second.bottom } ?: 0f) + scroll
                    scroll = (downScroll - dy).coerceIn(0f, maxOf(0f, lowest - height + 4 * dp))
                    listener.onScrub((downPosition - (dx / pxPerMs).toLong()).coerceIn(0, project.lengthMs))
                    invalidate()
                } else {
                    var edited = adjust(item, (dx / pxPerMs).toLong())
                    if (mode == Mode.MOVE) {
                        // Dragging up or down puts the bar on another row
                        val lane = (downRow + Math.round(dy / (34 * dp))).coerceIn(0, 39)
                        if ((lane != downRow || item.meta.lane >= 0) && lane != edited.meta.lane) {
                            edited = edited.withMeta(edited.meta.copy(lane = lane))
                        }
                    }
                    listener.onEdit(edited)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelHold()
                if (mode == Mode.REORDER) {
                    val from = reorderFrom
                    val to = reorderDrop
                    reorderFrom = -1
                    mode = Mode.SCROLL
                    invalidate()
                    if (event.actionMasked == MotionEvent.ACTION_UP && from >= 0 && to >= 0) listener.onReorder(from, to)
                    return true
                }
                if (dragged) {
                    if (target != null) listener.onEditEnd()
                } else if (event.actionMasked == MotionEvent.ACTION_UP) tap(event.x, event.y)
            }
        }
        return true
    }

    private fun adjust(item: Timed, delta: Long): Timed {
        val shortest = 200L
        return when (mode) {
            Mode.MOVE -> {
                val at = (item.atMs + delta).coerceAtLeast(0)
                item.retimed(at, at + item.endMs - item.atMs, item.fromMs)
            }
            Mode.LEFT -> {
                // A song or video cannot start before the beginning of its file
                val earliest = if (item.limitMs == Long.MAX_VALUE) -item.atMs
                else maxOf(-item.atMs, (-item.fromMs / item.rate).toLong())
                val d = delta.coerceIn(earliest, maxOf(earliest, item.endMs - item.atMs - shortest))
                item.retimed(item.atMs + d, item.endMs, item.fromMs + (d * item.rate).toLong())
            }
            else -> {
                val latest = if (item.limitMs == Long.MAX_VALUE) Long.MAX_VALUE
                else item.atMs + ((item.limitMs - item.fromMs) / item.rate).toLong()
                val end = (item.endMs + delta).coerceIn(item.atMs + shortest, maxOf(item.atMs + shortest, latest))
                item.retimed(item.atMs, end, item.fromMs)
            }
        }
    }

    private fun tap(x: Float, y: Float) {
        // A keyframe marker opens the keyframe for editing
        for (index in project.clips.indices) {
            val clip = project.clips[index]
            val left = xOf(project.startOf(index))
            for (key in clip.keyframes) {
                if (key.timeMs < clip.startMs || key.timeMs > clip.endMs) continue
                val kx = left + clip.localFromSrc(key.timeMs - clip.startMs) * pxPerMs
                if (abs(x - kx) < 15 * dp && abs(y - (videoBottom - 11 * dp)) < 15 * dp) {
                    listener.onKeyTap(VIDEO, index, key.timeMs)
                    return
                }
            }
        }
        for ((item, rect) in rows) {
            for (key in item.keys) {
                val kx = xOf(item.timeOfLocal(key.timeMs))
                if (abs(x - kx) < 15 * dp && abs(y - (rect.bottom - 8 * dp)) < 14 * dp) {
                    listener.onKeyTap(item.id, 0, key.timeMs)
                    return
                }
            }
        }
        for (index in 1 until project.clips.size) {
            if (abs(x - xOf(project.startOf(index))) < 20 * dp && abs(y - cutY) < 16 * dp) {
                listener.onTransition(index)
                return
            }
        }
        val bar = rows.find { it.second.contains(x, y) }
        val onVideo = y in videoTop..videoBottom && timeAt(x) in 0 until project.videoMs
        when {
            bar != null -> listener.onSelect(if (!multiMode && bar.first.id == selected) null else bar.first.id)
            onVideo -> {
                listener.onScrub(timeAt(x))
                listener.onSelect(VIDEO)
            }
            else -> {
                listener.onSelect(null)
                listener.onScrub(timeAt(x).coerceIn(0, project.lengthMs))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        rows = layoutRows()

        canvas.save()
        canvas.clipRect(0f, videoBottom + 2 * dp, width.toFloat(), height.toFloat())
        rows.forEach { (item, rect) -> drawBar(canvas, item, rect) }
        canvas.restore()

        drawVideo(canvas)
        drawCuts(canvas)
        drawHeldClip(canvas)
        drawRuler(canvas)

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawRect(width / 2f - dp, 0f, width / 2f + dp, height.toFloat(), paint)
        paint.color = Color.rgb(255, 59, 92)
        canvas.drawCircle(width / 2f, 3 * dp, 4 * dp, paint)
    }

    private val palette = intArrayOf(
        0xFF6A4BC4.toInt(), 0xFF3E6FB0.toInt(), 0xFF2E8F95.toInt(), 0xFFB5683A.toInt(), 0xFF8E4FA8.toInt()
    )

    private fun number(v: Float) = if (v == v.toInt().toFloat()) v.toInt().toString() else String.format(Locale.US, "%.1f", v)

    private fun volumeSign(volume: Float, normal: Float, keyed: Boolean): String {
        val sb = StringBuilder()
        if (volume <= 0.001f) sb.append("🔇") else if (volume < normal - 0.02f) sb.append("🔉") else if (volume > normal + 0.02f) sb.append("🔊")
        if (keyed) sb.append("📈")
        return sb.toString()
    }

    private fun speedSign(speed: Float, ramp: Boolean): String {
        val sb = StringBuilder()
        if (speed != 1f) sb.append(if (speed > 1f) "⏩" else "🐢").append(number(speed)).append("x")
        if (ramp) sb.append("〰")
        return sb.toString()
    }

    /** Little signs that say what was changed on a piece of the main video. */
    private fun clipBadges(c: Clip): String = buildString {
        if (c.photo) append("🖼")
        else {
            append(speedSign(c.speed, c.velocity != 0))
            append(volumeSign(c.volume, 1f, c.volumeKeys.isNotEmpty()))
        }
        if (c.keyframes.isNotEmpty() || c.base != Keyframe(0)) append("◆")
        if (c.chroma != null) append("🎨")
        if (c.cutout != null) append("✂")
        if (c.transition != 0) append("⇄")
        if (c.gray) append("◐")
        if (c.rotation != 0) append("⟳")
    }

    /** The same for songs, layers, texts and effects. */
    private fun badges(item: Timed): String = when (item) {
        is Overlay -> buildString {
            if (item.isVideo) {
                append(speedSign(item.speed, item.velocity != 0))
                if (item.hasSound) append(volumeSign(item.volume, 1f, item.volumeKeys.isNotEmpty()))
            }
            if (item.keys.isNotEmpty()) append("◆")
            if (item.chroma != null) append("🎨")
            if (item.cutout != null) append("✂")
        }
        is Sound -> buildString {
            append(volumeSign(item.volume, 0.8f, item.keys.isNotEmpty()))
            if (item.fadeInMs > 0) append("↗")
            if (item.fadeOutMs > 0) append("↘")
            if (item.beats.isNotEmpty()) append("♪")
        }
        is TextLayer -> buildString {
            if (item.animIn != 0 || item.animOut != 0) append("✨")
            if (item.motion != 0) append("〰")
            if (item.keys.isNotEmpty()) append("◆")
        }
        is Fx -> if (item.keys.isNotEmpty()) "◆" else ""
    }

    private fun seconds(ms: Long) = String.format(Locale.US, "%.2f", ms / 1000f)

    private fun drawVideo(canvas: Canvas) {
        val current = project.indexAt(positionMs)
        var start = 0L
        project.clips.forEachIndexed { index, clip ->
            val left = xOf(start)
            val right = left + clip.lengthMs * pxPerMs
            start += clip.lengthMs
            if (right < 0 || left > width) return@forEachIndexed

            val rect = RectF(left + dp, videoTop, right - dp, videoBottom)
            val tint = palette[index % palette.size]
            paint.style = Paint.Style.FILL
            paint.color = tint
            canvas.drawRoundRect(rect, 7 * dp, 7 * dp, paint)

            val tile = videoBottom - videoTop
            canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(rect, 7 * dp, 7 * dp, Path.Direction.CW) })
            var x = left
            while (x < right) {
                if (x + tile > 0 && x < width) {
                    val sourceMs = clip.startMs + ((x - left) / pxPerMs * clip.speed).toLong()
                    thumbnail(clip, sourceMs / 1000)?.let {
                        canvas.drawBitmap(it, null, RectF(x, videoTop, x + tile, videoBottom), null)
                    }
                }
                x += tile
            }
            // A coloured ribbon with the length and the signs of what was changed, like the bars of the layers
            paint.style = Paint.Style.FILL
            paint.color = (tint and 0xFFFFFF) or 0xD0000000.toInt()
            canvas.drawRect(rect.left, rect.top, rect.right, rect.top + 15 * dp, paint)
            paint.color = tint
            canvas.drawRect(rect.left, rect.bottom - 3 * dp, rect.right, rect.bottom, paint)
            paint.color = Color.WHITE
            paint.textSize = 10 * dp
            paint.textAlign = Paint.Align.LEFT
            val signs = clipBadges(clip)
            canvas.drawText(
                seconds(clip.lengthMs) + (if (signs.isNotEmpty()) "  $signs" else ""),
                maxOf(rect.left, 0f) + 7 * dp, rect.top + 11 * dp, paint
            )
            canvas.restore()

            val visibleKeys = clip.keyframes.filter { it.timeMs in clip.startMs..clip.endMs }
            val keyXs = visibleKeys.map { left + clip.localFromSrc(it.timeMs - clip.startMs) * pxPerMs }
            drawKeySpan(canvas, keyXs, videoBottom - 11 * dp)
            visibleKeys.forEachIndexed { i, key ->
                drawKey(canvas, keyXs[i], videoBottom - 11 * dp, selectedKey == (VIDEO to key.timeMs))
            }

            if (index == reorderFrom) {
                paint.style = Paint.Style.FILL
                paint.color = Color.argb(170, 7, 5, 11)
                canvas.drawRect(rect, paint)
            }

            if (index == current && (selected == null || selected == VIDEO)) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = (if (selected == VIDEO) 3 else 1) * dp
                paint.color = if (selected == VIDEO) Color.WHITE else Color.GRAY
                canvas.drawRoundRect(rect, 7 * dp, 7 * dp, paint)
            }
        }
    }

    /** The piece being moved follows the finger, and a red line shows where it will land. */
    private fun drawHeldClip(canvas: Canvas) {
        if (reorderFrom < 0 || reorderFrom > project.clips.lastIndex) return
        val clip = project.clips[reorderFrom]
        val half = clip.lengthMs * pxPerMs / 2
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(150, 142, 92, 255)
        canvas.drawRoundRect(reorderX - half, videoTop - 6 * dp, reorderX + half, videoBottom + 6 * dp, 8 * dp, 8 * dp, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2 * dp
        paint.color = Color.WHITE
        canvas.drawRoundRect(reorderX - half, videoTop - 6 * dp, reorderX + half, videoBottom + 6 * dp, 8 * dp, 8 * dp, paint)
        val drop = reorderDrop.coerceIn(0, project.clips.lastIndex)
        val edge = if (drop > reorderFrom) project.startOf(drop) + project.clips[drop].lengthMs else project.startOf(drop)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(255, 59, 92)
        canvas.drawRect(xOf(edge) - 2 * dp, videoTop - 10 * dp, xOf(edge) + 2 * dp, videoBottom + 10 * dp, paint)
    }

    /** A round arrow button above every cut; filled once a swipe is chosen. */
    private fun drawCuts(canvas: Canvas) {
        for (index in 1 until project.clips.size) {
            val x = xOf(project.startOf(index))
            if (x < -20 * dp || x > width + 20 * dp) continue
            val active = project.clips[index].transition != 0
            paint.style = Paint.Style.FILL
            paint.color = if (active) Color.rgb(255, 59, 92) else Color.rgb(58, 44, 82)
            canvas.drawCircle(x, cutY, 11 * dp, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = Color.WHITE
            canvas.drawLine(x - 6 * dp, cutY, x + 6 * dp, cutY, paint)
            canvas.drawLine(x + 6 * dp, cutY, x + 2 * dp, cutY - 4 * dp, paint)
            canvas.drawLine(x + 6 * dp, cutY, x + 2 * dp, cutY + 4 * dp, paint)
        }
    }

    private fun drawBar(canvas: Canvas, item: Timed, rect: RectF) {
        if (rect.right < 0 || rect.left > width) return
        paint.style = Paint.Style.FILL
        paint.color = if (item.meta.color != 0) item.meta.color else when (item) {
            is Sound -> Color.rgb(30, 78, 50)
            is Overlay -> Color.rgb(52, 98, 160)
            is TextLayer -> Color.rgb(112, 62, 170)
            is Fx -> Color.rgb(158, 40, 56)
        }
        canvas.drawRoundRect(rect, 6 * dp, 6 * dp, paint)

        canvas.save()
        canvas.clipRect(rect)
        if (item is Sound) {
            drawWave(canvas, item, rect)
            if (item.beats.isNotEmpty()) {
                paint.style = Paint.Style.FILL
                paint.color = 0xCCFFFFFF.toInt()
                val length = item.endMs - item.atMs
                for (beat in item.beats) {
                    if (beat < item.fromMs || beat > item.fromMs + length) continue
                    val x = rect.left + (beat - item.fromMs) * pxPerMs
                    if (x < 0 || x > width) continue
                    canvas.drawRect(x - dp / 2, rect.top, x + dp / 2, rect.bottom, paint)
                }
            }
            if (item.meta.name.isNotEmpty()) {
                paint.color = Color.WHITE
                paint.textSize = 10 * dp
                paint.textAlign = Paint.Align.LEFT
                canvas.drawText(seconds(item.endMs - item.atMs) + "  " + item.meta.name, maxOf(rect.left, 0f) + 12 * dp, rect.top + 12 * dp, paint)
            }
        } else {
            paint.color = Color.WHITE
            paint.textSize = 11 * dp
            paint.textAlign = Paint.Align.LEFT
            val label = item.meta.name.ifEmpty { when (item) {
                is TextLayer -> item.content.replace('\n', ' ')
                is Overlay -> if (item.isVideo) "ویدیو" else "عکس"
                is Fx -> "✦ " + FX_NAMES[item.kind]
                else -> ""
            } }
            canvas.drawText(seconds(item.endMs - item.atMs) + "  " + label, maxOf(rect.left, 0f) + 12 * dp, rect.top + 13 * dp, paint)
        }
        val marks = badges(item)
        if (marks.isNotEmpty() && rect.height() > 24 * dp) {
            paint.style = Paint.Style.FILL
            paint.color = 0xF0FFFFFF.toInt()
            paint.textSize = 10 * dp
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(marks, maxOf(rect.left, 0f) + 12 * dp, rect.top + 26 * dp, paint)
        }
        paint.style = Paint.Style.FILL
        val itemXs = item.keys.map { xOf(item.timeOfLocal(it.timeMs)) }
        drawKeySpan(canvas, itemXs, rect.bottom - 8 * dp)
        item.keys.forEachIndexed { i, key ->
            drawKey(canvas, itemXs[i], rect.bottom - 8 * dp, selectedKey == (item.id to key.timeMs))
        }
        canvas.restore()

        // Hidden bars are dimmed; the little signs show a lock, a group or a hidden bar
        if (item.meta.hidden) {
            paint.style = Paint.Style.FILL
            paint.color = 0xAA0B0812.toInt()
            canvas.drawRoundRect(rect, 5 * dp, 5 * dp, paint)
        }
        val signs = (if (item.meta.locked) "🔒" else "") + (if (item.meta.group != 0L) "🔗" else "") +
            (if (item.meta.hidden) "🚫" else "")
        if (signs.isNotEmpty()) {
            canvas.save()
            canvas.clipRect(rect)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            paint.textSize = 10 * dp
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(signs, minOf(rect.right, width.toFloat()) - 6 * dp, rect.top + 13 * dp, paint)
            canvas.restore()
        }
        if (item.id in multi) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = Color.rgb(255, 200, 87)
            canvas.drawRoundRect(rect, 5 * dp, 5 * dp, paint)
            paint.style = Paint.Style.FILL
        }

        if (item.id == selected) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = Color.WHITE
            canvas.drawRoundRect(rect, 5 * dp, 5 * dp, paint)
            paint.style = Paint.Style.FILL
            for (x in listOf(rect.left, rect.right)) {
                canvas.drawRoundRect(x - 5 * dp, rect.top, x + 5 * dp, rect.bottom, 3 * dp, 3 * dp, paint)
            }
        }
    }

    private fun drawWave(canvas: Canvas, sound: Sound, rect: RectF) {
        paint.color = Color.rgb(150, 235, 140)
        val peaks = waveforms[sound.uri]
        if (peaks == null) {
            paint.textSize = 11 * dp
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText("در حال خواندن موج صدا…", maxOf(rect.left, 0f) + 12 * dp, rect.centerY() + 4 * dp, paint)
            return
        }
        val step = 3 * dp
        val count = (step / pxPerMs / Media.BUCKET_MS).toInt().coerceAtLeast(1)
        // Bars stay attached to the song while scrolling
        var x = rect.left + (maxOf(0f, -rect.left) / step).toInt() * step
        while (x < minOf(rect.right, width.toFloat())) {
            val bucket = ((sound.fromMs + (x - rect.left) / pxPerMs) / Media.BUCKET_MS).toInt()
            var peak = 0f
            for (i in bucket until minOf(bucket + count, peaks.size)) peak = maxOf(peak, peaks[i])
            val volume = sound.gainAt(sound.atMs + ((x - rect.left) / pxPerMs).toLong())
            val half = maxOf(dp / 2, peak * volume * rect.height() / 2)
            canvas.drawRect(x, rect.centerY() - half, x + 2 * dp, rect.centerY() + half, paint)
            x += step
        }
    }

    private fun drawRuler(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.textSize = 10 * dp
        paint.textAlign = Paint.Align.CENTER
        val total = project.lengthMs
        // The numbers are about 64 dp apart, whatever the zoom
        val step = listOf(10L, 20, 50, 100, 200, 500, 1000, 2000, 5000, 10000, 30000, 60000, 120000, 300000, 600000)
            .firstOrNull { it * pxPerMs >= 64 * dp } ?: 600000L
        val first = (timeAt(0f) / step).coerceAtLeast(0)
        val last = (timeAt(width.toFloat()) / step).coerceAtMost(total / step)
        // Close up, every frame (at 30 per second) gets a small mark
        val frame = 1000f / 30
        if (frame * pxPerMs >= 6 * dp) {
            paint.color = Color.rgb(110, 96, 140)
            var f = (timeAt(0f).coerceAtLeast(0) / frame).toLong()
            while (f * frame <= minOf(timeAt(width.toFloat()), total)) {
                val x = xOf((f * frame).toLong())
                canvas.drawRect(x - dp / 4, 18 * dp, x + dp / 4, 21 * dp, paint)
                f++
            }
        }
        for (n in first..last) {
            val ms = n * step
            val x = xOf(ms)
            paint.color = Color.rgb(170, 155, 200)
            val seconds = ms / 1000
            val label = when {
                step >= 1000 -> String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
                step >= 100 -> String.format(Locale.US, "%d:%02d.%d", seconds / 60, seconds % 60, ms % 1000 / 100)
                else -> String.format(Locale.US, "%d:%02d.%02d", seconds / 60, seconds % 60, ms % 1000 / 10)
            }
            canvas.drawText(label, x, 12 * dp, paint)
            canvas.drawRect(x - dp / 2, 15 * dp, x + dp / 2, 21 * dp, paint)
            if (ms + step / 2 <= total) canvas.drawCircle(x + step / 2 * pxPerMs, 18 * dp, 1.5f * dp, paint)
        }
    }

    /** One reader per video, used only on the loader thread. */
    private val readers = HashMap<Uri, MediaMetadataRetriever>()
    /** The last picture that arrived for a video, shown while the right one is still coming. */
    private val lastThumb = HashMap<Uri, Bitmap>()

    private fun thumbnail(clip: Clip, second: Long): Bitmap? {
        val key = "${clip.uri}@$second"
        if (!thumbs.containsKey(key)) {
            thumbs[key] = null
            loader.execute {
                val bitmap = runCatching {
                    if (clip.photo) return@runCatching Media.picture(context, clip.uri, 160)
                    val reader = readers.getOrPut(clip.uri) {
                        MediaMetadataRetriever().apply { setDataSource(context, clip.uri) }
                    }
                    val at = second * 1_000_000
                    reader.getScaledFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160)
                        ?: reader.getFrameAtTime(at, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let {
                            Bitmap.createScaledBitmap(it, 160, maxOf(1, 160 * it.height / it.width), true)
                        }
                }.getOrNull()
                post {
                    thumbs[key] = bitmap
                    if (bitmap != null) lastThumb[clip.uri] = bitmap
                    invalidate()
                }
            }
        }
        return thumbs[key] ?: lastThumb[clip.uri]
    }

    fun release() {
        loader.shutdownNow()
        readers.values.forEach { runCatching { it.release() } }
        readers.clear()
    }
}
