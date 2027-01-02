package com.example.videoeditor

import android.content.ContentValues
import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val INK = 0xFF07050B.toInt()
private const val SURFACE = 0xFF1C1428.toInt()
private const val ACCENT = 0xFFC9A6FF.toInt()
private const val VIOLET = 0xFF8E5CFF.toInt()
private const val RED = 0xFFFF3B5C.toInt()

/** The picture with everything laid on it; touches move layers, draw lines, retouch and crop. */
class PhotoView(context: Context) : View(context) {
    enum class Mode { NONE, LAYERS, DRAW, RETOUCH, CROP, TEXTPICK }

    /** The colour picker of the drawing panel: the next tap takes the colour under the finger. */
    var sampling = false
    var onSample: (Int) -> Unit = {}

    private val dp = resources.displayMetrics.density
    var state: PState? = null
        set(value) { field = value; invalidate() }
    var processed: Processed? = null
        set(value) { field = value; invalidate() }
    var mode = Mode.NONE
        set(value) { field = value; live.clear(); invalidate() }
    var selectedId: Long? = null
        set(value) { field = value; invalidate() }
    var brushColor = Color.WHITE
    var brushSize = 0.02f
    var brushAlpha = 1f
    var eraser = false
    var brush = 0
    var shape = 0
    var fill = false
    var onLayer: ((PLayer) -> Unit)? = null
    var onLayerDone: (() -> Unit)? = null
    var onSelect: ((Long?) -> Unit)? = null
    var onStroke: ((Stroke) -> Unit)? = null
    var cropRatio = 0f
    val crop = RectF(0f, 0f, 1f, 1f)

    private val live = ArrayList<PointF>()
    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var zooming = false
    private var forceZoom = false
    private var zoomDist = 0f
    private var zoomCx = 0f
    private var zoomCy = 0f
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var multi = false
    private var tapCount = 0
    private var lastTap = 0L
    private var panning = false
    private var panLastX = 0f
    private var panLastY = 0f

    private fun trackTaps(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downTime = e.eventTime; downX = e.x; downY = e.y; multi = false }
            MotionEvent.ACTION_POINTER_DOWN -> multi = true
            MotionEvent.ACTION_UP -> if (!multi && e.eventTime - downTime < 300 && hypot(e.x - downX, e.y - downY) < 20 * dp) {
                tapCount = if (e.eventTime - lastTap < 450) tapCount + 1 else 1
                lastTap = e.eventTime
                if (tapCount >= 3 && mode != Mode.CROP) {
                    tapCount = 0
                    zoom = 1f; panX = 0f; panY = 0f
                    invalidate()
                }
            }
        }
    }

    private fun zoomTouch(e: MotionEvent): Boolean {
        val n = e.pointerCount
        if (e.actionMasked == MotionEvent.ACTION_POINTER_UP || n < 2) zoomDist = 0f
        if (n >= 2 && e.actionMasked != MotionEvent.ACTION_POINTER_UP) {
            val dist = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
            val cx = (e.getX(0) + e.getX(1)) / 2
            val cy = (e.getY(0) + e.getY(1)) / 2
            if (!zooming) {
                zooming = true
                live.clear()
            } else if (zoomDist > 0f) {
                val l = lay
                if (l != null) {
                    val ux = (zoomCx - ox) / k
                    val uy = (zoomCy - oy) / k
                    val fit = k / zoom
                    zoom = (zoom * dist / zoomDist).coerceIn(1f, 6f)
                    val nk = fit * zoom
                    panX = cx - ux * nk - (width - l.cw * nk) / 2
                    panY = cy - uy * nk - (height - l.ch * nk) / 2
                    invalidate()
                }
            }
            zoomDist = dist; zoomCx = cx; zoomCy = cy
        }
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) zooming = false
        return true
    }
    private var k = 1f
    private var ox = 0f
    private var oy = 0f
    private var lay: PhotoPainter.Lay? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun resetCrop(ratio: Float) {
        cropRatio = ratio
        val st = state ?: return
        val iw = st.base.width.toFloat()
        val ih = st.base.height.toFloat()
        crop.set(0f, 0f, 1f, 1f)
        if (ratio > 0f) {
            val wantedH = iw / ratio / ih
            if (wantedH <= 1f) {
                crop.top = (1f - wantedH) / 2
                crop.bottom = crop.top + wantedH
            } else {
                val wantedW = ih * ratio / iw
                crop.left = (1f - wantedW) / 2
                crop.right = crop.left + wantedW
            }
        }
        invalidate()
    }

    private fun geometry(st: PState): PhotoPainter.Lay {
        val l = if (mode == Mode.CROP) {
            val w = st.base.width.toFloat()
            val h = st.base.height.toFloat()
            PhotoPainter.Lay(w, h, RectF(0f, 0f, w, h), null)
        } else PhotoPainter.layout(st)
        val pad = 10 * dp
        val fit = min((width - 2 * pad) / l.cw, (height - 2 * pad) / l.ch)
        if (mode == Mode.CROP) {
            k = fit
            ox = (width - l.cw * k) / 2
            oy = (height - l.ch * k) / 2
        } else {
            k = fit * zoom
            val mx = l.cw * k / 2
            val my = l.ch * k / 2
            if (zoom <= 1.001f) { panX = 0f; panY = 0f }
            panX = panX.coerceIn(-mx, mx)
            panY = panY.coerceIn(-my, my)
            ox = (width - l.cw * k) / 2 + panX
            oy = (height - l.ch * k) / 2 + panY
        }
        lay = l
        return l
    }

    override fun onDraw(canvas: Canvas) {
        val st = state ?: return
        val pr = processed ?: return
        canvas.drawColor(0xFF120D1C.toInt())
        val l = geometry(st)
        canvas.save()
        canvas.translate(ox, oy)
        canvas.scale(k, k)
        canvas.save()
        canvas.clipRect(0f, 0f, l.cw, l.ch)
        PhotoPainter.draw(canvas, st, pr, l, true, plain = mode == Mode.CROP)
        canvas.restore()
        if (live.size > 1 || live.size == 1) {
            if (mode == Mode.DRAW) {
                PhotoPainter.drawStroke(canvas, Stroke(live.toList(), if (eraser) 0x66FFFFFF else brushColor, brushSize, brushAlpha, false, brush, shape, fill), l.cw, l.ch)
            } else if (mode == Mode.RETOUCH) {
                canvas.save()
                canvas.translate(l.img.left, l.img.top)
                PhotoPainter.drawStroke(canvas, Stroke(live.toList(), 0x66FFFFFF, brushSize, 1f), l.img.width(), l.img.height())
                canvas.restore()
            }
        }
        if (mode == Mode.LAYERS) {
            val sel = st.layers.find { it.id == selectedId }
            if (sel != null) {
                val (w, h) = PhotoPainter.layerSize(sel, l)
                canvas.save()
                canvas.translate(sel.x * l.cw, sel.y * l.ch)
                canvas.rotate(sel.rotation)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2 * dp / k
                paint.color = Color.WHITE
                paint.pathEffect = DashPathEffect(floatArrayOf(8 * dp / k, 6 * dp / k), 0f)
                canvas.drawRect(-w / 2, -h / 2, w / 2, h / 2, paint)
                paint.pathEffect = null
                paint.style = Paint.Style.FILL
                paint.color = VIOLET
                for (cx in floatArrayOf(-w / 2, w / 2)) for (cy in floatArrayOf(-h / 2, h / 2)) canvas.drawCircle(cx, cy, 6 * dp / k, paint)
                canvas.restore()
            }
        }
        canvas.restore()
        if (mode == Mode.TEXTPICK) drawPick(canvas, st)
        if (mode == Mode.CROP) {
            val r = cropOnScreen(st)
            paint.style = Paint.Style.FILL
            paint.color = 0xAA000000.toInt()
            val top = oy
            val bottom = oy + l.ch * k
            val left = ox
            val right = ox + l.cw * k
            canvas.drawRect(left, top, right, r.top, paint)
            canvas.drawRect(left, r.bottom, right, bottom, paint)
            canvas.drawRect(left, r.top, r.left, r.bottom, paint)
            canvas.drawRect(r.right, r.top, right, r.bottom, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f * dp
            paint.color = Color.WHITE
            canvas.drawRect(r, paint)
            paint.strokeWidth = 0.8f * dp
            paint.color = 0x88FFFFFF.toInt()
            for (i in 1..2) {
                canvas.drawLine(r.left + r.width() * i / 3, r.top, r.left + r.width() * i / 3, r.bottom, paint)
                canvas.drawLine(r.left, r.top + r.height() * i / 3, r.right, r.top + r.height() * i / 3, paint)
            }
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            for (cx in floatArrayOf(r.left, r.right)) for (cy in floatArrayOf(r.top, r.bottom)) canvas.drawCircle(cx, cy, 7 * dp, paint)
        }
    }

    private fun cropOnScreen(st: PState): RectF {
        val iw = st.base.width * k
        val ih = st.base.height * k
        return RectF(ox + crop.left * iw, oy + crop.top * ih, ox + crop.right * iw, oy + crop.bottom * ih)
    }

    // ---------- touches ----------

    private var lastX = 0f
    private var lastY = 0f
    private var startDist = 1f
    private var startAngle = 0f
    private var startSize = 0.4f
    private var startRot = 0f
    private var grab = 0


    // ----- the smart text tool: the words found in the picture, drawn on it and picked by touch -----

    var ocr: OcrResult? = null
        set(value) { field = value; invalidate() }
    var picked: List<Int> = emptyList()
        set(value) { field = value; invalidate() }
    /** 0 a word, 1 a line, 2 a paragraph. */
    var pickUnit = 0
    var manualMode = false
        set(value) { field = value; manualFrom = null; manualTo = null; invalidate() }
    var onPick: (List<Int>) -> Unit = {}
    var onManual: (Box) -> Unit = {}
    /** 0 nothing, 1 the start handle, 2 the end handle, 3 a drag that began on a word, 4 a marked region, 5 an empty touch. */
    private var pickGrab = 0
    private var pickAnchor = -1
    private var manualFrom: PointF? = null
    private var manualTo: PointF? = null

    private fun toImage(x: Float, y: Float, st: PState): PointF? {
        val l = lay ?: return null
        val cx = (x - ox) / k
        val cy = (y - oy) / k
        return PointF((cx - l.img.left) / l.img.width() * st.base.width, (cy - l.img.top) / l.img.height() * st.base.height)
    }

    private fun toScreen(b: Box, st: PState): RectF? {
        val l = lay ?: return null
        val sx = l.img.width() / st.base.width
        val sy = l.img.height() / st.base.height
        return RectF(
            ox + (l.img.left + b.l * sx) * k, oy + (l.img.top + b.t * sy) * k,
            ox + (l.img.left + b.r * sx) * k, oy + (l.img.top + b.b * sy) * k
        )
    }

    /** Where the two handles at the ends of the picked words are on the screen. */
    private fun handles(st: PState): Pair<PointF, PointF>? {
        val r = ocr ?: return null
        if (picked.isEmpty()) return null
        val first = r.words[picked.first()]
        val last = r.words[picked.last()]
        val a = toScreen(first.box, st) ?: return null
        val b = toScreen(last.box, st) ?: return null
        val startRight = OcrResult.script(first.text) == 1
        val endLeft = OcrResult.script(last.text) == 1
        return PointF(if (startRight) a.right else a.left, a.bottom) to PointF(if (endLeft) b.left else b.right, b.bottom)
    }

    /** The picked words grown to whole lines or paragraphs when that is the unit. */
    fun expand(ids: List<Int>): List<Int> {
        val r = ocr ?: return ids
        return when (pickUnit) {
            1 -> ids.flatMap { r.lineOf(it) }.distinct().sorted()
            2 -> ids.flatMap { r.paragraphOf(it) }.distinct().sorted()
            else -> ids.sorted()
        }
    }

    private fun drawPick(canvas: Canvas, st: PState) {
        val result = ocr ?: return
        paint.pathEffect = null
        for ((i, word) in result.words.withIndex()) {
            val r = toScreen(word.box, st) ?: continue
            val on = i in picked
            paint.style = Paint.Style.FILL
            paint.color = if (on) 0x668E5CFF else if (word.manual) 0x33FFB300 else 0x1AFFFFFF
            canvas.drawRoundRect(r, 4 * dp, 4 * dp, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (on) 2 * dp else 1 * dp
            paint.color = if (on) Color.WHITE else if (word.manual) 0xCCFFB300.toInt() else 0x99FFFFFF.toInt()
            canvas.drawRoundRect(r, 4 * dp, 4 * dp, paint)
        }
        handles(st)?.let { (a, b) ->
            for (p in listOf(a, b)) {
                paint.style = Paint.Style.FILL
                paint.color = VIOLET
                canvas.drawCircle(p.x, p.y + 6 * dp, 8 * dp, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2 * dp
                paint.color = Color.WHITE
                canvas.drawCircle(p.x, p.y + 6 * dp, 8 * dp, paint)
            }
        }
        val from = manualFrom
        val to = manualTo
        if (from != null && to != null) {
            val a = toScreen(Box(from.x.toInt(), from.y.toInt(), from.x.toInt() + 1, from.y.toInt() + 1), st)
            val b = toScreen(Box(to.x.toInt(), to.y.toInt(), to.x.toInt() + 1, to.y.toInt() + 1), st)
            if (a != null && b != null) {
                val rect = RectF(min(a.left, b.left), min(a.top, b.top), max(a.left, b.left), max(a.top, b.top))
                paint.style = Paint.Style.FILL
                paint.color = 0x33FFB300
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2 * dp
                paint.color = 0xFFFFB300.toInt()
                canvas.drawRect(rect, paint)
            }
        }
        paint.style = Paint.Style.FILL
    }

    private fun pickTouch(e: MotionEvent, st: PState): Boolean {
        val result = ocr ?: return false
        val p = toImage(e.x, e.y, st) ?: return false
        val l = lay ?: return false
        val slop = 14 * dp / k * st.base.width / l.img.width()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pickGrab = 0
                if (manualMode) {
                    manualFrom = p
                    manualTo = p
                    pickGrab = 4
                    invalidate()
                    return true
                }
                val h = handles(st)
                if (h != null) {
                    val reach = 26 * dp
                    if (Math.hypot((e.x - h.first.x).toDouble(), (e.y - h.first.y).toDouble()) < reach) pickGrab = 1
                    else if (Math.hypot((e.x - h.second.x).toDouble(), (e.y - h.second.y).toDouble()) < reach) pickGrab = 2
                    if (pickGrab != 0) return true
                }
                val w = result.wordAt(p.x, p.y, slop)
                if (w >= 0) {
                    pickAnchor = w
                    pickGrab = 3
                    picked = expand(listOf(w))
                    onPick(picked)
                } else pickGrab = 5
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                when (pickGrab) {
                    4 -> {
                        manualTo = p
                        invalidate()
                    }
                    3 -> {
                        val w = result.wordAt(p.x, p.y, slop * 2)
                        if (w >= 0) {
                            picked = expand(result.range(pickAnchor, w))
                            onPick(picked)
                        }
                    }
                    1, 2 -> {
                        val w = result.wordAt(p.x, p.y, slop * 2)
                        if (w >= 0 && picked.isNotEmpty()) {
                            val other = if (pickGrab == 1) picked.last() else picked.first()
                            picked = expand(result.range(other, w))
                            onPick(picked)
                        }
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                when (pickGrab) {
                    4 -> {
                        val a = manualFrom
                        val b = manualTo
                        manualFrom = null
                        manualTo = null
                        if (a != null && b != null && abs(a.x - b.x) > 6 && abs(a.y - b.y) > 6) {
                            onManual(
                                Box(min(a.x, b.x).toInt(), min(a.y, b.y).toInt(), max(a.x, b.x).toInt(), max(a.y, b.y).toInt())
                                    .clip(st.base.width, st.base.height)
                            )
                        }
                        invalidate()
                    }
                    5 -> {
                        picked = emptyList()
                        onPick(picked)
                    }
                }
                pickGrab = 0
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pickGrab = 0
                manualFrom = null
                manualTo = null
                invalidate()
                return true
            }
        }
        return true
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val st = state ?: return false
        geometry(st)
        trackTaps(e)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) forceZoom = false
        if (mode == Mode.LAYERS && selectedId != null && e.actionMasked == MotionEvent.ACTION_POINTER_DOWN && e.pointerCount == 2) {
            val sel = st.layers.find { it.id == selectedId }
            val mx = (e.getX(0) + e.getX(1)) / 2
            val my = (e.getY(0) + e.getY(1)) / 2
            if (sel == null || hit(mx, my, st)?.id != sel.id) forceZoom = true
        }
        val canZoom = mode != Mode.CROP && (mode != Mode.LAYERS || selectedId == null || forceZoom)
        if (canZoom && (zooming || e.pointerCount >= 2)) {
            if (mode == Mode.TEXTPICK) { pickGrab = 0; manualFrom = null; manualTo = null }
            return zoomTouch(e)
        }
        val emptyDown = mode == Mode.LAYERS && e.actionMasked == MotionEvent.ACTION_DOWN && hit(e.x, e.y, st) == null
        if (mode == Mode.LAYERS && zoom > 1f && (panning || emptyDown)) {
            if (emptyDown) { selectedId = null; onSelect?.invoke(null) }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { panning = true; panLastX = e.x; panLastY = e.y }
                MotionEvent.ACTION_MOVE -> if (panning) { panX += e.x - panLastX; panY += e.y - panLastY; panLastX = e.x; panLastY = e.y; invalidate() }
                else -> panning = false
            }
            return true
        }
        if (mode == Mode.NONE && zoom > 1f) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { panning = true; panLastX = e.x; panLastY = e.y }
                MotionEvent.ACTION_MOVE -> if (panning) { panX += e.x - panLastX; panY += e.y - panLastY; panLastX = e.x; panLastY = e.y; invalidate() }
                else -> panning = false
            }
            return true
        }
        return when (mode) {
            Mode.LAYERS -> layerTouch(e, st)
            Mode.DRAW, Mode.RETOUCH -> if (sampling && mode == Mode.DRAW) sampleTouch(e, st) else brushTouch(e)
            Mode.CROP -> cropTouch(e, st)
            Mode.TEXTPICK -> pickTouch(e, st)
            else -> true
        }
    }

    private fun hit(x: Float, y: Float, st: PState): PLayer? {
        val l = lay ?: return null
        val cx = (x - ox) / k
        val cy = (y - oy) / k
        for (layer in st.layers.asReversed()) {
            if (layer.hidden || layer.locked) continue
            val (w, h) = PhotoPainter.layerSize(layer, l)
            val dx = cx - layer.x * l.cw
            val dy = cy - layer.y * l.ch
            val a = Math.toRadians(layer.rotation.toDouble())
            val lx = dx * cos(a) + dy * sin(a)
            val ly = -dx * sin(a) + dy * cos(a)
            val slack = 12 * dp / k
            if (abs(lx) <= w / 2 + slack && abs(ly) <= h / 2 + slack) return layer
        }
        return null
    }

    private fun layerTouch(e: MotionEvent, st: PState): Boolean {
        val l = lay ?: return false
        fun selected() = st.layers.find { it.id == selectedId }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val found = hit(e.x, e.y, st)
                selectedId = found?.id
                onSelect?.invoke(found?.id)
                lastX = e.x
                lastY = e.y
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                selected()?.let {
                    startDist = max(1f, hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)))
                    startAngle = Math.toDegrees(atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                    startSize = it.size
                    startRot = it.rotation
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val rest = if (e.actionIndex == 0) 1 else 0
                lastX = e.getX(rest)
                lastY = e.getY(rest)
            }
            MotionEvent.ACTION_MOVE -> selected()?.let { layer ->
                if (e.pointerCount >= 2) {
                    val dist = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
                    val angle = Math.toDegrees(atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                    onLayer?.invoke(layer.copy(size = (startSize * dist / startDist).coerceIn(0.04f, 3f), rotation = startRot + angle - startAngle))
                } else {
                    val dx = (e.x - lastX) / k / l.cw
                    val dy = (e.y - lastY) / k / l.ch
                    lastX = e.x
                    lastY = e.y
                    onLayer?.invoke(layer.copy(x = layer.x + dx, y = layer.y + dy))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onLayerDone?.invoke()
        }
        return true
    }

    private fun sampleTouch(e: MotionEvent, st: PState): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val p = toImage(e.x, e.y, st)
            if (p != null) {
                val x = p.x.toInt().coerceIn(0, st.base.width - 1)
                val y = p.y.toInt().coerceIn(0, st.base.height - 1)
                sampling = false
                onSample(st.base.getPixel(x, y) or 0xFF000000.toInt())
            }
        }
        return true
    }

    private fun brushTouch(e: MotionEvent): Boolean {
        val l = lay ?: return false
        fun point(): PointF {
            val x = (e.x - ox) / k
            val y = (e.y - oy) / k
            return if (mode == Mode.DRAW) PointF(x / l.cw, y / l.ch)
            else PointF((x - l.img.left) / l.img.width(), (y - l.img.top) / l.img.height())
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { live.clear(); live.add(point()) }
            MotionEvent.ACTION_MOVE -> { live.add(point()) }
            MotionEvent.ACTION_UP -> {
                if (live.isNotEmpty()) {
                    val s = Stroke(live.toList(), brushColor, brushSize, brushAlpha, eraser, brush, shape, fill)
                    live.clear()
                    onStroke?.invoke(s)
                }
            }
            MotionEvent.ACTION_CANCEL -> live.clear()
        }
        invalidate()
        return true
    }

    private fun cropTouch(e: MotionEvent, st: PState): Boolean {
        val r = cropOnScreen(st)
        val reach = 34 * dp
        val iw = st.base.width.toFloat()
        val ih = st.base.height.toFloat()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = e.x
                lastY = e.y
                grab = 0
                if (abs(e.x - r.left) < reach) grab = grab or 1
                if (abs(e.x - r.right) < reach) grab = grab or 2
                if (abs(e.y - r.top) < reach) grab = grab or 4
                if (abs(e.y - r.bottom) < reach) grab = grab or 8
                if (grab == 0 && r.contains(e.x, e.y)) grab = 16
                if (grab and 3 == 3) grab = grab and 2.inv()
                if (grab and 12 == 12) grab = grab and 8.inv()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (e.x - lastX) / (iw * k)
                val dy = (e.y - lastY) / (ih * k)
                lastX = e.x
                lastY = e.y
                if (grab == 16) {
                    val w = crop.width()
                    val h = crop.height()
                    crop.left = (crop.left + dx).coerceIn(0f, 1f - w)
                    crop.top = (crop.top + dy).coerceIn(0f, 1f - h)
                    crop.right = crop.left + w
                    crop.bottom = crop.top + h
                } else if (grab != 0) {
                    val minSize = 0.08f
                    if (grab and 1 != 0) crop.left = (crop.left + dx).coerceIn(0f, crop.right - minSize)
                    if (grab and 2 != 0) crop.right = (crop.right + dx).coerceIn(crop.left + minSize, 1f)
                    if (grab and 4 != 0) crop.top = (crop.top + dy).coerceIn(0f, crop.bottom - minSize)
                    if (grab and 8 != 0) crop.bottom = (crop.bottom + dy).coerceIn(crop.top + minSize, 1f)
                    if (cropRatio > 0f) keepRatio(iw, ih)
                }
                invalidate()
            }
        }
        return true
    }

    /** With a fixed shape the side that was not dragged follows the one that was. */
    private fun keepRatio(iw: Float, ih: Float) {
        val horizontal = grab and 3 != 0
        if (horizontal) {
            val h = crop.width() * iw / cropRatio / ih
            if (grab and 8 != 0 || grab and 4 == 0) crop.bottom = (crop.top + h).coerceAtMost(1f) else crop.top = (crop.bottom - h).coerceAtLeast(0f)
            if (crop.height() < h - 0.001f) {
                val w = crop.height() * ih * cropRatio / iw
                if (grab and 1 != 0) crop.left = crop.right - w else crop.right = crop.left + w
            }
        } else {
            val w = crop.height() * ih * cropRatio / iw
            val cx = (crop.left + crop.right) / 2
            crop.left = (cx - w / 2).coerceAtLeast(0f)
            crop.right = (cx + w / 2).coerceAtMost(1f)
        }
    }
}

/** A thumbnail of the user's own picture seen through a filter. */
class LookTile(context: Context, private val name: String, private val thumb: Bitmap, matrix: ColorMatrix, var chosen: Boolean) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val filter = ColorMatrixColorFilter(matrix)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension((76 * dp).toInt(), (98 * dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val side = 68 * dp
        val box = RectF(4 * dp, 2 * dp, 4 * dp + side, 2 * dp + side)
        canvas.save()
        canvas.clipPath(Path().apply { addRoundRect(box, 14 * dp, 14 * dp, Path.Direction.CW) })
        paint.colorFilter = filter
        val s = max(side / thumb.width, side / thumb.height)
        val w = thumb.width * s
        val h = thumb.height * s
        canvas.drawBitmap(thumb, null, RectF(box.centerX() - w / 2, box.centerY() - h / 2, box.centerX() + w / 2, box.centerY() + h / 2), paint)
        paint.colorFilter = null
        canvas.restore()
        if (chosen) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f * dp
            paint.color = Color.WHITE
            canvas.drawRoundRect(box, 14 * dp, 14 * dp, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = if (chosen) Color.WHITE else 0xFFC9B8E8.toInt()
        paint.textSize = 11 * dp
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(name, box.centerX(), box.bottom + 17 * dp, paint)
    }
}

class PhotoEditorActivity : AppCompatActivity() {
    private val dp get() = resources.displayMetrics.density
    private fun dp(v: Int) = (v * dp).toInt()

    private lateinit var state: PState
    private lateinit var original: Bitmap
    private lateinit var thumb: Bitmap
    private val history = ArrayList<PState>()
    private val redo = ArrayList<PState>()
    private lateinit var view: PhotoView
    private var processed: Processed? = null
    private var lastKey: List<Any>? = null
    private var generation = 0
    private val worker = Executors.newSingleThreadExecutor()
    private var busy = false

    private lateinit var root: LinearLayout
    private lateinit var bottomHost: FrameLayout
    private lateinit var toolbar: View
    private lateinit var undoButton: ImageView
    private lateinit var redoButton: ImageView
    private lateinit var saveButton: TextView
    private var panelOpen = false
    private var before: PState? = null
    private var nextId = 1L
    private var addingPhoto = false

    private val photoGallery = GalleryPicker(this)
    private val voiceTools by lazy { VoiceTools(this) { } }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }
        original = runCatching { Media.picture(this, uri, 1600) }.getOrNull() ?: run { finish(); return }
        state = PState(base = original)
        thumb = Bitmap.createScaledBitmap(original, 120, max(1, 120 * original.height / original.width), true)
        view = PhotoView(this)
        buildUi()
        AssistantOverlay.attach(this) { "photo" }
        processed = Processed(original, Bitmap.createScaledBitmap(original, max(1, original.width / 24), max(1, original.height / 24), true))
        view.state = state
        view.processed = processed
        lastKey = state.lookKey()
        syncHistoryButtons()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (panelOpen) closePanel(true)
        buildUi()
        view.state = state
        view.processed = processed
    }

    override fun onDestroy() {
        worker.shutdownNow()
        OcrEngine.release()
        super.onDestroy()
    }

    // ---------- helpers ----------

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    private fun chip(text: String, on: Boolean, click: () -> Unit) = TextView(this).apply {
        textSize = 13f
        setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
        IconLabels.set(this, text, if (on) Color.WHITE else 0xFFC9B8E8.toInt())
        background = rounded(if (on) 0xFF5B3BA8.toInt() else SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
        setPadding(dp(13), dp(7), dp(13), dp(7))
        setOnClickListener { click() }
    }

    /** A button with a picture above its name: an icon from the resources or a small drawn bitmap. */
    private fun tile(icon: Any, text: String, on: Boolean, click: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setOnClickListener { click() }
        val face = ImageView(this@PhotoEditorActivity).apply {
            if (icon is Int) { setImageResource(icon); setPadding(dp(11), dp(11), dp(11), dp(11)) }
            else { setImageBitmap(icon as Bitmap); setPadding(dp(4), dp(4), dp(4), dp(4)) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = rounded(if (on) 0xFF5B3BA8.toInt() else SURFACE, 14).apply { if (on) setStroke(dp(2), 0xFFC9A6FF.toInt()) }
        }
        addView(face, LinearLayout.LayoutParams(dp(if (icon is Int) 48 else 64), dp(48)))
        addView(TextView(this@PhotoEditorActivity).apply {
            this.text = text; textSize = 10f; maxLines = 1; gravity = Gravity.CENTER
            setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
            setPadding(0, dp(3), 0, 0)
        })
    }

    /** A little drawing of a brush or shape, so the choices can be told apart by sight. */
    private fun strokeIcon(brush: Int, shape: Int): Bitmap {
        val w = 160
        val h = 96
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFF2A2038.toInt())
        val points = if (shape != 0) listOf(PointF(0.18f, 0.25f), PointF(0.82f, 0.75f))
        else (0..16).map { PointF(0.12f + 0.76f * it / 16f, 0.5f + 0.25f * Math.sin(it / 16.0 * Math.PI * 2).toFloat()) }
        PhotoPainter.drawStroke(canvas, Stroke(points, 0xFFE9DDFF.toInt(), if (brush == 4) 0.09f else 0.06f, 1f, false, brush, shape, false), w.toFloat(), h.toFloat())
        return bmp
    }

    private val effectPreviews = HashMap<Int, Bitmap>()

    private fun strip(views: List<View>): View = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(LinearLayout(context).apply {
            views.forEach {
                addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6); topMargin = dp(4); bottomMargin = dp(4) })
            }
        })
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(ACCENT)
        setPadding(dp(2), dp(8), 0, dp(2))
    }

    /** A slider from 0 to 100 with its name and number. */
    private fun slider(name: String, value: Int, min: Int = 0, max: Int = 100, onChange: (Int) -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(4), dp(2), 0) }
        val shown = TextView(this).apply { textSize = 12f; setTextColor(ACCENT); text = value.toString() }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply { text = name; textSize = 13f; setTextColor(Color.WHITE) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(shown)
        box.addView(head)
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            progressTintList = android.content.res.ColorStateList.valueOf(VIOLET)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    shown.text = (p + min).toString()
                    onChange(p + min)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        box.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return box
    }

    private val palette = intArrayOf(
        Color.WHITE, Color.BLACK, 0xFFFF3B5C.toInt(), 0xFFFF9A3D.toInt(), 0xFFFFE04A.toInt(), 0xFF5CFF8A.toInt(),
        0xFF3DDCFF.toInt(), 0xFF3D7BFF.toInt(), 0xFF8E5CFF.toInt(), 0xFFFF5CD6.toInt(), 0xFFC9A6FF.toInt(), 0xFF8A8A8A.toInt()
    )

    private fun swatches(current: Int, pick: (Int) -> Unit): View {
        val items = palette.map { c ->
            View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(c)
                    setStroke(dp(if (c == current) 3 else 1), if (c == current) VIOLET else 0x66FFFFFF)
                }
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
                setOnClickListener { pick(c) }
            }
        }
        return strip(items)
    }

    /** A rainbow slider for any colour. */
    private fun hueRow(current: Int, pick: (Int) -> Unit): View {
        val hsv = FloatArray(3)
        Color.colorToHSV(current, hsv)
        return gradientSlider(
            this, "رنگ دلخواه", (hsv[0] / 1.8f).roundToInt() - 100,
            intArrayOf(0xFFFF3B5C.toInt(), 0xFFFFE04A.toInt(), 0xFF5CFF8A.toInt(), 0xFF3DDCFF.toInt(), 0xFF3D7BFF.toInt(), 0xFFFF5CD6.toInt(), 0xFFFF3B5C.toInt()),
            { v -> pick(Color.HSVToColor(floatArrayOf((v + 100) * 1.8f, 0.85f, 0.95f))) }, {}
        )
    }

    private fun iconButton(icon: Int, click: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = rounded(SURFACE, 20)
        setOnClickListener { click() }
    }

    // ---------- layout ----------

    private fun buildUi() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        root = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            setBackgroundColor(INK)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(6))
        }
        top.addView(iconButton(R.drawable.ic_chevron) { finish() }.apply { contentDescription = "برگشت" },
            LinearLayout.LayoutParams(dp(40), dp(40)))
        undoButton = iconButton(R.drawable.ic_undo) { undo() }
        redoButton = iconButton(R.drawable.ic_redo) { redo() }
        top.addView(undoButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) })
        top.addView(redoButton, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(6) })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        saveButton = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, RED)).apply { cornerRadius = dp(20).toFloat() }
            setPadding(dp(20), dp(9), dp(20), dp(9))
            IconLabels.show(this, R.drawable.ic_download, "ذخیره", Color.WHITE)
            setOnClickListener { save() }
        }
        top.addView(saveButton)
        top.addView(iconButton(R.drawable.ic_layers) { openLayers() }, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(8) })

        bottomHost = FrameLayout(this)
        toolbar = buildToolbar(landscape)
        bottomHost.addView(toolbar)
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        stage = FrameLayout(this)
        stage.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        if (landscape) {
            root.addView(stage, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            side.addView(top)
            side.addView(View(this), LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            side.addView(bottomHost, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            root.addView(side, LinearLayout.LayoutParams(dp(330), MATCH_PARENT))
        } else {
            root.addView(top)
            root.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            root.addView(bottomHost, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        setContentView(root)
        view.onLayer = { layer -> recordChange(); state = state.copy(layers = state.layers.map { if (it.id == layer.id) layer else it }); view.state = state }
        view.onLayerDone = { }
        view.onSelect = { id -> selectionChanged(id) }
        view.onStroke = { stroke -> strokeDone(stroke) }
        syncHistoryButtons()
    }

    private data class Tool(val icon: Int, val name: String, val open: () -> Unit)

    private fun buildToolbar(landscape: Boolean): View {
        val tools = listOf(
            Tool(R.drawable.ic_crop, "ابزار") { openTools() },
            Tool(R.drawable.ic_effect, "فیلتر و افکت") { openLook() },
            Tool(R.drawable.ic_retouch, "روتوش") { openRetouch() },
            Tool(R.drawable.ic_cutout, "حذف زمینه") { openRemoveBackground() },
            Tool(R.drawable.ic_shapes, "شکل‌ها") { openShapes() },
            Tool(R.drawable.ic_text, "متن") { openText() },
            Tool(R.drawable.ic_smarttext, "متن هوشمند") { openSmartText() },
            Tool(R.drawable.ic_photo, "افزودن عکس") { openAddPhoto() },
            Tool(R.drawable.ic_adjust, "تنظیم") { openAdjust() },
            Tool(R.drawable.ic_draw, "نقاشی") { openDraw() }
        )
        val row = LinearLayout(this).apply { setPadding(dp(6), dp(4), dp(6), dp(10)) }
        tools.forEach { tool ->
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(4), dp(4), dp(2))
                addView(ImageView(this@PhotoEditorActivity).apply {
                    setImageResource(tool.icon)
                    setPadding(dp(11), dp(11), dp(11), dp(11))
                    background = rounded(SURFACE, 16).also { (it as GradientDrawable).setStroke(dp(1), 0x33C9A6FF) }
                }, LinearLayout.LayoutParams(dp(50), dp(50)))
                addView(TextView(this@PhotoEditorActivity).apply {
                    text = tool.name
                    textSize = 10.5f
                    gravity = Gravity.CENTER
                    setTextColor(0xFFD9CCF2.toInt())
                    maxLines = 1
                    setPadding(0, dp(3), 0, 0)
                })
                setOnClickListener { tool.open() }
            }, LinearLayout.LayoutParams(dp(64), WRAP_CONTENT))
        }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    // ---------- state, history, processing ----------

    private fun syncHistoryButtons() {
        undoButton.alpha = if (history.isEmpty()) 0.35f else 1f
        redoButton.alpha = if (redo.isEmpty()) 0.35f else 1f
    }

    /** Every change is kept for undo; changes in a row (a drag, a slider) count as one step. */
    private var recording = true
    private var lastChangeAt = 0L
    private var panelMark = 0

    private fun recordChange() {
        if (!recording) return
        val now = System.currentTimeMillis()
        if (now - lastChangeAt > 700) commit(state)
        lastChangeAt = now
    }

    private fun apply(new: PState) {
        if (new != state) recordChange()
        state = new
        view.state = new
        requestProcess()
        layersRefresh?.invoke()
    }

    private fun commit(old: PState) {
        history.add(old)
        if (history.size > 14) history.removeAt(0)
        redo.clear()
        syncHistoryButtons()
    }

    private fun undo() {
        if (panelOpen) closePanel(true)
        if (history.isEmpty()) return
        redo.add(state)
        recording = false
        apply(history.removeAt(history.lastIndex))
        recording = true
        lastChangeAt = 0
        syncHistoryButtons()
    }

    private fun redo() {
        if (panelOpen) closePanel(true)
        if (redo.isEmpty()) return
        history.add(state)
        recording = false
        apply(redo.removeAt(redo.lastIndex))
        recording = true
        lastChangeAt = 0
        syncHistoryButtons()
    }

    /** Colour, effects and retouching are computed away from the screen; the rest is drawn live. */
    private fun requestProcess() {
        val key = state.lookKey()
        if (key == lastKey) return
        lastKey = key
        val wanted = ++generation
        val snapshot = state
        if (busy) return
        busy = true
        worker.execute {
            val result = runCatching { PhotoProcessor.process(snapshot) }.getOrNull()
            runOnUiThread {
                busy = false
                if (result != null && wanted == generation) {
                    processed = result
                    view.processed = result
                } else if (wanted != generation) {
                    lastKey = null
                    requestProcess()
                }
            }
        }
    }

    // ---------- panels ----------

    private lateinit var content: LinearLayout

    /** Opens a tool: its controls replace the toolbar, with a cross to throw the changes away and a tick to keep them. */
    private fun openPanel(title: String, mode: PhotoView.Mode, build: (LinearLayout) -> Unit, onApply: () -> Unit = {}) {
        panelOpen = true
        panelMark = history.size
        before = state
        view.mode = mode
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(iconButton(R.drawable.ic_close) { closePanel(false) }.apply { contentDescription = "انصراف" },
            LinearLayout.LayoutParams(dp(38), dp(38)))
        head.addView(TextView(this).apply {
            text = title
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(iconButton(R.drawable.ic_check) {
            onApply()
            closePanel(true)
        }.apply {
            contentDescription = "تأیید"
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, RED)).apply { cornerRadius = dp(18).toFloat() }
        }, LinearLayout.LayoutParams(dp(38), dp(38)))
        content.addView(head)
        build(content)
        val limit = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        val scroller = object : ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
        }.apply {
            isVerticalScrollBarEnabled = false
            addView(content)
            setBackgroundColor(0xFF110B1B.toInt())
        }
        bottomHost.removeAllViews()
        bottomHost.addView(scroller)
    }

    private fun closePanel(keep: Boolean) {
        if (!panelOpen) return
        panelOpen = false
        val old = before
        if (!keep && old != null) {
            while (history.size > panelMark) history.removeAt(history.lastIndex)
            recording = false
            apply(old)
            recording = true
        }
        before = null
        layerPanel = null
        view.mode = PhotoView.Mode.NONE
        view.selectedId = null
        bottomHost.removeAllViews()
        toolbar = buildToolbar(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        bottomHost.addView(toolbar)
        syncHistoryButtons()
    }

    /** Rebuilds the controls of the open panel after a change that shows in them. */
    private fun rebuild(build: (LinearLayout) -> Unit) {
        while (content.childCount > 1) content.removeViewAt(content.childCount - 1)
        build(content)
    }

    private fun borderControls(box: LinearLayout, again: () -> Unit) {
        box.addView(slider("ضخامت قاب", (state.borderWidth * 400).roundToInt(), 0, 100) { v -> apply(state.copy(borderWidth = v / 400f)) })
        box.addView(slider("گردی گوشه", (state.borderRadius * 100).roundToInt()) { v -> apply(state.copy(borderRadius = v / 100f)) })
        box.addView(label("رنگ قاب"))
        box.addView(swatches(state.borderColor) { c ->
            apply(state.copy(borderColor = c))
            again()
        })
        box.addView(hueRow(state.borderColor) { c -> apply(state.copy(borderColor = c)) })
    }

    private fun fitControls(box: LinearLayout, again: () -> Unit) {
        box.addView(label("شکل بوم"))
        box.addView(strip(PhotoPainter.ratioNames.mapIndexed { i, name ->
            chip(name, state.fitRatio == i) {
                apply(state.copy(fitRatio = i))
                again()
            }
        }))
        if (state.fitRatio != 0) {
            box.addView(label("پس‌زمینه"))
            box.addView(strip(listOf(
                chip("رنگ", !state.fitBlur) { apply(state.copy(fitBlur = false)); again() },
                chip("تار", state.fitBlur) { apply(state.copy(fitBlur = true)); again() }
            )))
            if (!state.fitBlur) {
                box.addView(swatches(state.fitColor) { c ->
                    apply(state.copy(fitColor = c))
                    again()
                })
                box.addView(hueRow(state.fitColor) { c -> apply(state.copy(fitColor = c)) })
            }
            box.addView(slider("فاصله از لبه", (state.fitPad * 400).roundToInt(), 0, 100) { v -> apply(state.copy(fitPad = v / 400f)) })
        }
    }

    private fun openTools() {
        var ratioIndex = 0
        // 0 the tools, 1 crop, 2 frame, 3 fit
        var section = 0
        lateinit var build: (LinearLayout) -> Unit
        fun back(box: LinearLayout) = box.addView(chip("‹ ابزارها", false) {
            section = 0
            view.mode = PhotoView.Mode.NONE
            rebuild(build)
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(4) })
        build = { box ->
            when (section) {
                0 -> box.addView(strip(listOf(
                    tile(R.drawable.ic_crop, "برش", false) {
                        section = 1
                        view.mode = PhotoView.Mode.CROP
                        view.resetCrop(0f)
                        rebuild(build)
                    },
                    tile(R.drawable.ic_border, "قاب", false) { section = 2; rebuild(build) },
                    tile(R.drawable.ic_fit, "فیت", false) { section = 3; rebuild(build) },
                    tile(R.drawable.ic_rotate, "چرخش", false) { transformBase { Matrix().apply { postRotate(90f) } } },
                    tile(R.drawable.ic_flip_h, "قرینه افقی", false) { transformBase { Matrix().apply { postScale(-1f, 1f) } } },
                    tile(R.drawable.ic_flip_v, "قرینه عمودی", false) { transformBase { Matrix().apply { postScale(1f, -1f) } } }
                )))
                1 -> {
                    back(box)
                    box.addView(label("شکل برش"))
                    box.addView(strip(PhotoPainter.ratioNames.mapIndexed { i, name ->
                        chip(if (i == 0) "آزاد" else name, i == ratioIndex) {
                            ratioIndex = i
                            view.resetCrop(PhotoPainter.ratios[i])
                            rebuild(build)
                        }
                    }))
                    box.addView(chip("اعمال برش", true) {
                        val c = view.crop
                        val b = state.bakedBase()
                        val x = (c.left * b.width).roundToInt().coerceIn(0, b.width - 2)
                        val y = (c.top * b.height).roundToInt().coerceIn(0, b.height - 2)
                        val w = (c.width() * b.width).roundToInt().coerceIn(2, b.width - x)
                        val h = (c.height() * b.height).roundToInt().coerceIn(2, b.height - y)
                        apply(state.copy(base = Bitmap.createBitmap(b, x, y, w, h), patches = emptyList(), retouch = emptyList()))
                        section = 0
                        view.mode = PhotoView.Mode.NONE
                        rebuild(build)
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(6) })
                }
                2 -> { back(box); borderControls(box) { rebuild(build) } }
                else -> { back(box); fitControls(box) { rebuild(build) } }
            }
        }
        openPanel("ابزار", PhotoView.Mode.NONE, build)
    }

    private fun transformBase(matrix: () -> Matrix) {
        val b = state.bakedBase()
        val out = Bitmap.createBitmap(b, 0, 0, b.width, b.height, matrix(), true)
        apply(state.copy(base = out, patches = emptyList(), retouch = emptyList()))
    }

    private val effectNames = listOf("بدون", "وینیت", "دانه", "بلور", "پیکسل", "جدایی RGB", "درخشش", "گلیچ")

    private fun openLook() {
        var tab = 0
        lateinit var build: (LinearLayout) -> Unit
        build = { box ->
            box.addView(strip(listOf(
                tile(R.drawable.ic_filter, "فیلتر", tab == 0) { tab = 0; rebuild(build) },
                tile(R.drawable.ic_effect, "افکت", tab == 1) { tab = 1; rebuild(build) }
            )))
            if (tab == 0) {
                val tiles = (0..PhotoFilters.specs.size).map { i ->
                    LookTile(this, if (i == 0) "بدون" else PhotoFilters.specs[i - 1].name, thumb, PhotoFilters.matrix(i, 1f), state.filter == i).apply {
                        setOnClickListener {
                            apply(state.copy(filter = i))
                            rebuild(build)
                        }
                    }
                }
                box.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(LinearLayout(context).apply { tiles.forEach { addView(it) } })
                })
                if (state.filter != 0) box.addView(slider("میزان فیلتر", (state.filterAmount * 100).roundToInt()) { v ->
                    apply(state.copy(filterAmount = v / 100f))
                })
            } else {
                box.addView(HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    addView(LinearLayout(context).apply {
                        effectNames.forEachIndexed { i, name ->
                            addView(LookTile(this@PhotoEditorActivity, name,
                                effectPreviews[i] ?: thumb, ColorMatrix(), state.effect == i).apply {
                                setOnClickListener {
                                    apply(state.copy(effect = i))
                                    rebuild(build)
                                }
                            })
                        }
                    })
                })
                if (effectPreviews.isEmpty()) worker.execute {
                    effectNames.indices.forEach { i ->
                        val shown = runCatching { PhotoProcessor.process(PState(thumb).copy(effect = i, effectAmount = 0.6f)).image }.getOrNull()
                        if (shown != null) effectPreviews[i] = shown
                    }
                    runOnUiThread { if (panelOpen) rebuild(build) }
                }
                if (state.effect != 0) box.addView(slider("شدت", (state.effectAmount * 100).roundToInt()) { v ->
                    apply(state.copy(effectAmount = v / 100f))
                })
            }
        }
        openPanel("فیلتر و افکت", PhotoView.Mode.NONE, build)
    }

    private fun openRetouch() {
        var brush = false
        var size = 4
        lateinit var build: (LinearLayout) -> Unit
        build = { box ->
            box.addView(slider("نرمی پوست", (state.smooth * 100).roundToInt()) { v -> apply(state.copy(smooth = v / 100f)) })
            box.addView(slider("وضوح", (state.sharpen * 100).roundToInt()) { v -> apply(state.copy(sharpen = v / 100f)) })
            box.addView(label("قلم نرم‌کننده؛ روی جاهایی که می‌خواهی نرم شود بکش"))
            box.addView(strip(listOf(
                tile(R.drawable.ic_retouch, if (brush) "قلم روشن" else "قلم", brush) {
                    brush = !brush
                    view.mode = if (brush) PhotoView.Mode.RETOUCH else PhotoView.Mode.NONE
                    view.brushSize = size / 100f
                    rebuild(build)
                },
                tile(R.drawable.ic_delete, "پاک کردن خط‌ها", false) {
                    apply(state.copy(retouch = emptyList()))
                }
            )))
            if (brush) box.addView(slider("اندازه قلم", size, 1, 15) { v ->
                size = v
                view.brushSize = v / 100f
            })
        }
        openPanel("روتوش", PhotoView.Mode.NONE, build)
    }

    private fun openRemoveBackground() {
        var running = false
        lateinit var build: (LinearLayout) -> Unit
        build = { box ->
            box.addView(label("آدم یا سوژه روشن و واضح را نگه می‌دارد و پس‌زمینه را شفاف می‌کند. رنگ پشت آن را از بخش «فیت» می‌توانی عوض کنی."))
            box.addView(strip(listOf(
                tile(R.drawable.ic_cutout, if (running) "در حال انجام…" else "حذف خودکار", true) {
                    if (running) return@tile
                    running = true
                    rebuild(build)
                    val source = state.bakedBase()
                    worker.execute {
                        val result = runCatching { removeBackground(source) }.getOrNull()
                        runOnUiThread {
                            running = false
                            if (result != null && panelOpen) apply(state.copy(base = result, patches = emptyList(), retouch = emptyList()))
                            if (panelOpen) rebuild(build)
                        }
                    }
                },
                tile(R.drawable.ic_reset, "عکس اصلی", false) { apply(state.copy(base = original, patches = emptyList(), retouch = emptyList())) }
            )))
        }
        openPanel("حذف زمینه", PhotoView.Mode.NONE, build)
    }

    private fun removeBackground(source: Bitmap): Bitmap {
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()
        )
        val small = Bitmap.createScaledBitmap(source, 256, max(64, 256 * source.height / source.width), true)
        val result = Tasks.await(segmenter.process(InputImage.fromBitmap(small, 0)))
        val buffer = result.buffer
        buffer.rewind()
        val pixels = IntArray(result.width * result.height) {
            val v = ((buffer.getFloat() - 0.35f) / 0.3f).coerceIn(0f, 1f)
            Color.argb((v * 255).toInt(), 255, 255, 255)
        }
        val mask = Bitmap.createScaledBitmap(
            Bitmap.createBitmap(pixels, result.width, result.height, Bitmap.Config.ARGB_8888), source.width, source.height, true
        )
        val out = source.copy(Bitmap.Config.ARGB_8888, true)
        Canvas(out).drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        return out
    }

    // ----- layers: stickers, text and photos -----

    private fun selectionChanged(id: Long?) {
        if (panelOpen && layerPanel != null) layerPanel?.invoke()
        layersRefresh?.invoke()
    }

    private var layerPanel: (() -> Unit)? = null

    private fun selectedLayer() = state.layers.find { it.id == view.selectedId }

    private var layerTab = 0

    private fun layerActions(box: LinearLayout) {
        val sel = selectedLayer() ?: return
        box.addView(strip(listOf(R.drawable.ic_layer to "کنترل", R.drawable.ic_filter to "فیلتر", R.drawable.ic_adjust to "رنگ").mapIndexed { i, (icon, name) ->
            tile(icon, name, layerTab == i) { layerTab = i; layerPanel?.invoke() }
        }))
        fun edit(change: (PLayer) -> PLayer) = apply(state.copy(layers = state.layers.map { if (it.id == sel.id) change(it) else it }))
        if (layerTab == 1) {
            box.addView(strip((0..PhotoFilters.specs.size).map { i ->
                chip(if (i == 0) "بدون" else PhotoFilters.specs[i - 1].name, sel.filter == i) { edit { it.copy(filter = i) }; layerPanel?.invoke() }
            }))
            if (sel.filter != 0) box.addView(slider("میزان فیلتر", (sel.filterAmount * 100).roundToInt()) { v -> edit { it.copy(filterAmount = v / 100f) } })
            return
        }
        if (layerTab == 2) {
            box.addView(slider("روشنایی", (sel.bright * 100).roundToInt(), -50, 50) { v -> edit { it.copy(bright = v / 100f) } })
            box.addView(slider("کنتراست", (sel.contrast * 100).roundToInt(), -50, 100) { v -> edit { it.copy(contrast = v / 100f) } })
            box.addView(slider("اشباع", (sel.sat * 100).roundToInt(), -100, 100) { v -> edit { it.copy(sat = v / 100f) } })
            return
        }
        box.addView(strip(listOf(
            tile(R.drawable.ic_copy, "تکثیر", false) {
                val copy = sel.copy(id = nextId++, x = (sel.x + 0.05f).coerceAtMost(1f), y = (sel.y + 0.05f).coerceAtMost(1f))
                apply(state.copy(layers = state.layers + copy))
                view.selectedId = copy.id
            },
            tile(R.drawable.ic_swap, "جایگزین", false) {
                if (sel.kind == PLayer.PHOTO) photoGallery.open { uris -> val uri = uris.first()
                    val bmp = runCatching { Media.picture(this, uri, 1024) }.getOrNull() ?: return@open
                    apply(state.copy(layers = state.layers.map { if (it.id == sel.id) it.copy(bitmap = bmp) else it }))
                }
            },
            tile(R.drawable.ic_flip_h, "قرینه", false) {
                apply(state.copy(layers = state.layers.map { if (it.id == sel.id) it.copy(flip = !it.flip) else it }))
            },
            tile(R.drawable.ic_up, "بالاتر", false) {
                val list = state.layers.toMutableList()
                list.remove(sel)
                list.add(sel)
                apply(state.copy(layers = list))
            },
            tile(R.drawable.ic_delete, "حذف", false) {
                apply(state.copy(layers = state.layers.filter { it.id != sel.id }))
                view.selectedId = null
                layerPanel?.invoke()
            }
        )))
        box.addView(slider("شفافیت", (sel.alpha * 100).roundToInt()) { v ->
            apply(state.copy(layers = state.layers.map { if (it.id == sel.id) it.copy(alpha = v / 100f) else it }))
        })
    }

    private lateinit var stage: FrameLayout
    private var layersRefresh: (() -> Unit)? = null
    private var layersOverlay: View? = null

    private fun hideLayersOverlay() {
        layersOverlay?.let { stage.removeView(it) }
        layersOverlay = null
        layersRefresh = null
    }

    /** The layers list floats over the top right of the picture, like in Picsart. */
    private fun openLayers() {
        if (layersOverlay != null) { if (panelOpen) closePanel(true); hideLayersOverlay(); return }
        if (panelOpen) return
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(4), dp(6), dp(6)) }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xEE1C1C1E.toInt(), 16)
            addView(LinearLayout(this@PhotoEditorActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(6))
                addView(ImageView(this@PhotoEditorActivity).apply { setImageResource(R.drawable.ic_layers) }, LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(TextView(this@PhotoEditorActivity).apply { text = "لایه‌ها"; textSize = 13f; setTextColor(Color.WHITE); setPadding(dp(8), 0, 0, 0) })
            })
            addView(ScrollView(this@PhotoEditorActivity).apply { addView(list) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        fun icon(picture: Int, on: Boolean, click: () -> Unit) = ImageView(this).apply {
            setImageResource(picture)
            setColorFilter(if (on) Color.WHITE else 0x99FFFFFF.toInt())
            setPadding(dp(5), dp(5), dp(5), dp(5))
            background = rounded(0x88000000.toInt(), 10)
            setOnClickListener { click() }
        }
        fun refresh() {
            list.removeAllViews()
            state.layers.asReversed().forEach { l ->
                val sel = l.id == view.selectedId
                val cell = FrameLayout(this).apply {
                    background = rounded(0xFF2C2C2E.toInt(), 12).apply { if (sel) setStroke(dp(2), 0xFF3DE0D0.toInt()) }
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    setOnClickListener { view.selectedId = l.id; selectionChanged(l.id) }
                }
                cell.addView(ImageView(this).apply {
                    setImageBitmap(l.bitmap); scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(0xFF3A3A3C.toInt()); alpha = if (l.hidden) 0.35f else 1f
                }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                cell.addView(icon(if (l.hidden) R.drawable.ic_eye_off else R.drawable.ic_eye, true) {
                    apply(state.copy(layers = state.layers.map { if (it.id == l.id) it.copy(hidden = !it.hidden) else it }))
                }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.LEFT))
                cell.addView(icon(if (l.locked) R.drawable.ic_lock else R.drawable.ic_unlock, l.locked) {
                    apply(state.copy(layers = state.layers.map { if (it.id == l.id) it.copy(locked = !it.locked) else it }))
                    if (view.selectedId == l.id && !l.locked) { view.selectedId = null }
                }, FrameLayout.LayoutParams(dp(30), dp(30), Gravity.TOP or Gravity.RIGHT))
                list.addView(cell, LinearLayout.LayoutParams(dp(84), dp(84)).apply { bottomMargin = dp(5) })
            }
            val bg = FrameLayout(this).apply { background = rounded(0xFF2C2C2E.toInt(), 12); setPadding(dp(3), dp(3), dp(3), dp(3)); setOnClickListener { if (panelOpen) closePanel(true); hideLayersOverlay(); openLook() } }
            bg.addView(ImageView(this).apply { setImageBitmap(state.base); scaleType = ImageView.ScaleType.CENTER_CROP }, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            bg.addView(TextView(this).apply {
                text = "پس‌زمینه"; textSize = 10f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setBackgroundColor(0x88000000.toInt())
            }, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            list.addView(bg, LinearLayout.LayoutParams(dp(84), dp(84)))
        }
        refresh()
        layersRefresh = { refresh() }
        layersOverlay = card
        stage.addView(card, FrameLayout.LayoutParams(dp(100), WRAP_CONTENT, Gravity.TOP or Gravity.RIGHT).apply { topMargin = dp(8); rightMargin = dp(6) })
        lateinit var build: (LinearLayout) -> Unit
        build = { box -> layerActions(box) }
        layerPanel = { rebuild(build) }
        openPanel("لایه", PhotoView.Mode.LAYERS, build) { layerPanel = null; hideLayersOverlay() }
    }

    private var lastShape = ShapeSpec()

    private fun openShapes() {
        // 0 colour, 1 outline, 2 form, 3 three dimensions
        var tab = 0
        lateinit var build: (LinearLayout) -> Unit
        fun update(change: (ShapeSpec) -> ShapeSpec) {
            val sel = selectedLayer()?.takeIf { it.kind == PLayer.SHAPE } ?: return
            val spec = change(sel.shape ?: return)
            lastShape = spec
            apply(state.copy(layers = state.layers.map { if (it.id == sel.id) it.copy(shape = spec, bitmap = Shapes.render(spec)) else it }))
        }
        build = { box ->
            val sel = selectedLayer()?.takeIf { it.kind == PLayer.SHAPE }
            val spec = sel?.shape
            box.addView(strip(listOf(tile(R.drawable.ic_add, "کش دادن عکس", false) {
                photoGallery.open { addPhotoInShape(it.first()) }
            })))
            box.addView(strip(Shapes.names.indices.map { i ->
                ImageView(this).apply {
                    setImageBitmap(Shapes.icon(i))
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = rounded(if (spec?.kind == i) 0xFF3A2A5C.toInt() else SURFACE, 14)
                    layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
                    setOnClickListener {
                        if (sel != null && spec != null && sel.kind == PLayer.SHAPE && false) return@setOnClickListener
                        val made = lastShape.copy(kind = i)
                        lastShape = made
                        val layer = PLayer(nextId++, PLayer.SHAPE, Shapes.render(made), size = 0.45f, shape = made, ref = Shapes.SIDE)
                        apply(state.copy(layers = state.layers + layer))
                        view.selectedId = layer.id
                        rebuild(build)
                    }
                }
            }))
            if (spec != null) {
                box.addView(strip(listOf(R.drawable.ic_adjust to "رنگ", R.drawable.ic_border to "خط دور", R.drawable.ic_resize to "حالت", R.drawable.ic_layers to "سه‌بعدی").mapIndexed { i, (icon, name) ->
                    tile(icon, name, tab == i) { tab = i; rebuild(build) }
                }))
                when (tab) {
                    0 -> {
                        box.addView(swatches(spec.color) { c -> update { it.copy(color = c) }; rebuild(build) })
                        box.addView(hueRow(spec.color) { c -> update { it.copy(color = c) } })
                        box.addView(strip(listOf(
                            chip(if (spec.gradient) "گرادیان روشن ✓" else "گرادیان", spec.gradient) { update { it.copy(gradient = !it.gradient) }; rebuild(build) },
                            chip(if (spec.fill) "پر" else "توخالی", spec.fill) { update { it.copy(fill = !it.fill) }; rebuild(build) }
                        )))
                        if (spec.gradient) {
                            box.addView(label("رنگ دوم"))
                            box.addView(swatches(spec.color2) { c -> update { it.copy(color2 = c) }; rebuild(build) })
                            box.addView(hueRow(spec.color2) { c -> update { it.copy(color2 = c) } })
                        }
                    }
                    1 -> {
                        box.addView(strip(listOf(chip("بدون خط", spec.outline == 0) { update { it.copy(outline = 0) }; rebuild(build) })))
                        box.addView(swatches(spec.outline) { c -> update { it.copy(outline = c) }; rebuild(build) })
                        box.addView(hueRow(if (spec.outline == 0) Color.WHITE else spec.outline) { c -> update { it.copy(outline = c) } })
                        box.addView(slider("ضخامت خط", (spec.outlineWidth * 100).roundToInt(), 2, 100) { v -> update { it.copy(outlineWidth = v / 100f) } })
                    }
                    2 -> {
                        box.addView(slider("نسبت پهنا به بلندی", (spec.aspect * 100).roundToInt(), 30, 300) { v -> update { it.copy(aspect = v / 100f) } })
                        box.addView(slider("گردی گوشه‌ها", (spec.corner * 100).roundToInt()) { v -> update { it.copy(corner = v / 100f) } })
                        if (spec.kind == 3 || spec.kind == 4) box.addView(slider(if (spec.kind == 3) "تعداد ضلع" else "تعداد نوک", spec.sides, 3, 14) { v -> update { it.copy(sides = v) } })
                        if (spec.kind == 4 || spec.kind == 7) box.addView(slider(if (spec.kind == 4) "عمق نوک‌ها" else "اندازه سوراخ", (spec.inner * 100).roundToInt(), 10, 90) { v -> update { it.copy(inner = v / 100f) } })
                    }
                    else -> {
                        box.addView(slider("ضخامت سه‌بعدی", (spec.depth * 100).roundToInt()) { v -> update { it.copy(depth = v / 100f) } })
                        box.addView(slider("جهت ضخامت", spec.depthAngle.roundToInt(), 0, 359) { v -> update { it.copy(depthAngle = v.toFloat()) } })
                        box.addView(slider("چرخش افقی (دید از کنار)", spec.tiltY.roundToInt(), -70, 70) { v -> update { it.copy(tiltY = v.toFloat()) } })
                        box.addView(slider("چرخش عمودی (دید از بالا)", spec.tiltX.roundToInt(), -70, 70) { v -> update { it.copy(tiltX = v.toFloat()) } })
                        box.addView(slider("سایه", (spec.shadow * 100).roundToInt()) { v -> update { it.copy(shadow = v / 100f) } })
                    }
                }
            }
            layerActions(box)
        }
        layerPanel = { rebuild(build) }
        openPanel("شکل‌ها", PhotoView.Mode.LAYERS, build) { layerPanel = null }
    }

    private fun renderText(layer: TextLayer, wrap: Int = 1080) = TextRender.bitmap(this, layer, wrap)

    /**
     * The layer with its text drawn again. A layer's size is the width of its picture, so it follows the
     * picture: otherwise a longer text would come out in smaller letters and a shorter one in huge ones.
     */
    private fun redrawn(layer: PLayer, text: TextLayer): PLayer {
        val picture = renderText(text, layer.wrap)
        return layer.copy(text = text, bitmap = picture, size = layer.size * picture.width / layer.bitmap.width)
    }

    // ---------- smart text: find, pick, rewrite and take away the writing in the picture ----------

    private var ocrResult: OcrResult? = null
    private var ocrFor: Any? = null
    private var modelCode = ""
    private var modelDone: (() -> Unit)? = null
    /** A font picked from the gallery; done redraws the tab that asked for it. */
    private var fontDone: (() -> Unit)? = null
    private val fontPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && UserFonts.add(this, uri)) fontDone?.invoke()
    }
    private val modelPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && modelCode.isNotEmpty()) {
            val ok = OcrLanguages.importFile(this, modelCode, uri)
            Toast.makeText(this, if (ok) "زبان نصب شد" else "فایل زبان درست نبود", Toast.LENGTH_SHORT).show()
            modelDone?.invoke()
        }
    }

    /** What the recognised words belong to: the base and the patches on it. */
    private fun sourceKey(): Any = state.base to state.patches

    /** One box for every line of the picked words, in reading order. */
    private fun lineBoxes(result: OcrResult, ids: List<Int>): List<Box> =
        ids.sorted().groupBy { result.words[it].para to result.words[it].line }.values.map { group ->
            group.map { result.words[it].box }.reduce { a, b -> a.union(b) }
        }

    private fun openSmartText() {
        var scanning = false
        var working = false
        var percent = 0
        var message = ""
        var picked: List<Int> = emptyList()
        lateinit var build: (LinearLayout) -> Unit

        view.pickUnit = 0
        view.manualMode = false
        view.picked = emptyList()
        val cached = ocrResult?.takeIf { ocrFor == sourceKey() }
        view.ocr = cached

        fun scan() {
            if (scanning || working) return
            val key = sourceKey()
            val keep = state.base
            val source = state.bakedBase()
            scanning = true
            percent = 0
            message = ""
            rebuild(build)
            worker.execute {
                var found: OcrResult? = null
                var failure = ""
                try {
                    found = OcrEngine.recognize(this, source) { p ->
                        if (p / 10 != percent / 10) runOnUiThread {
                            percent = p
                            if (panelOpen && scanning) rebuild(build)
                        }
                    }
                    if (found == null) failure = "هیچ زبانی نصب نیست. از «زبان‌ها» یکی نصب کن."
                } catch (e: OutOfMemoryError) {
                    failure = "حافظه‌ی گوشی برای خواندن این عکس کافی نیست."
                } catch (e: Exception) {
                    failure = "خواندن نوشته‌ها انجام نشد."
                }
                if (source !== keep) source.recycle()
                val finished = found
                runOnUiThread {
                    scanning = false
                    if (!panelOpen) return@runOnUiThread
                    ocrResult = finished
                    ocrFor = key
                    message = failure
                    view.ocr = finished
                    view.picked = emptyList()
                    picked = emptyList()
                    if (finished != null && finished.words.isEmpty()) message = "نوشته‌ای پیدا نشد. با «انتخاب دستی» ناحیه رو مشخص کن."
                    rebuild(build)
                }
            }
        }

        /** Rewrites the picked words as newText (empty takes them away); add keeps them and only adds a text. */
        fun applyEdit(ids: List<Int>, newText: String, script: Int, add: Boolean) {
            val result = ocrResult ?: return
            if (ids.isEmpty() || scanning || working) return
            val lines = lineBoxes(result, ids)
            val oldText = result.textOf(ids)
            // The widest line of the old words says which font they were written in
            val widest = ids.sorted().groupBy { result.words[it].para to result.words[it].line }.values
                .maxByOrNull { group -> result.box(group)?.w ?: 0 }
            val oldLine = widest?.let { result.textOf(it) }.orEmpty()
            val key = sourceKey()
            val keep = state.base
            val source = state.bakedBase()
            working = true
            rebuild(build)
            worker.execute {
                var outcome: SmartEdit.Removal? = null
                var failure = ""
                try {
                    outcome = SmartEdit.removeText(source, lines, !add)
                } catch (e: OutOfMemoryError) {
                    failure = "حافظه‌ی گوشی کافی نیست."
                } catch (e: Exception) {
                    failure = "کار انجام نشد."
                }
                if (source !== keep) source.recycle()
                val done = outcome
                val shape = done?.look?.shape
                val font = if (shape != null && oldLine.isNotBlank()) {
                    runCatching { FontMatch.match(this, shape, oldLine) }.getOrNull()
                } else null
                runOnUiThread {
                    working = false
                    if (!panelOpen) return@runOnUiThread
                    if (done == null || sourceKey() != key) {
                        message = failure.ifEmpty { "عکس عوض شد؛ دوباره انتخاب کن." }
                        rebuild(build)
                        return@runOnUiThread
                    }
                    val lay = PhotoPainter.layout(state)
                    val fit = if (add) SmartPlace.Fit(result.width * 0.95f, done.look.align)
                    else SmartPlace.fit(result, ids, done.look.align)
                    val layer = SmartEdit.textLayer(this, nextId, done.look, newText, script, lay, state.base.width, oldText, fit, add, font)
                    var next = state.copy(patches = state.patches + done.patches)
                    if (layer != null) {
                        nextId++
                        next = next.copy(layers = next.layers + layer)
                    }
                    apply(next)
                    // The words that were rewritten are gone from the picture, so they leave the list
                    if (!add) {
                        val remaining = result.words.filterIndexed { i, _ -> i !in ids }
                        ocrResult = OcrResult(result.width, result.height, remaining)
                    }
                    ocrFor = sourceKey()
                    view.ocr = ocrResult
                    view.picked = emptyList()
                    picked = emptyList()
                    if (layer != null) {
                        closePanel(true)
                        view.selectedId = layer.id
                        openText()
                    } else {
                        message = "نوشته برداشته شد."
                        rebuild(build)
                    }
                }
            }
        }

        fun editDialog(initial: String, add: Boolean) {
            val ids = picked
            val input = EditText(this).apply {
                setText(initial)
                setTextColor(Color.WHITE)
                setHintTextColor(0xFF9D93B5.toInt())
                hint = if (add) "متن تازه" else "متن جایگزین"
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = rounded(SURFACE, 14)
            }
            var script = -1
            val names = listOf("خودکار" to -1, "فارسی و عربی" to 1, "English" to 0, "日本語" to 2)
            val row = LinearLayout(this)
            val chips = ArrayList<TextView>()
            fun paintChips() = chips.forEachIndexed { i, c ->
                val on = names[i].second == script
                c.setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
                c.background = rounded(if (on) VIOLET else SURFACE, 16)
            }
            names.forEachIndexed { i, (name, value) ->
                val c = TextView(this).apply {
                    text = name
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    setOnClickListener {
                        script = value
                        paintChips()
                    }
                }
                chips.add(c)
                row.addView(c, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6) })
            }
            paintChips()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(10), dp(20), 0)
                addView(input)
                addView(TextView(context).apply {
                    text = "زبان نوشته (برای انتخاب فونت)"
                    textSize = 12f
                    setTextColor(0xFFC9B8E8.toInt())
                    setPadding(0, dp(10), 0, dp(4))
                })
                addView(HorizontalScrollView(context).apply { addView(row) })
            }
            androidx.appcompat.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(if (add) "افزودن متن" else "ویرایش متن")
                .setView(box)
                .setPositiveButton("اعمال") { _, _ ->
                    val text = input.text.toString().trim()
                    // Emptying the box of a rewrite takes the writing away
                    if (text.isNotEmpty()) applyEdit(ids, text, if (script >= 0) script else OcrResult.script(text), add)
                    else if (!add) applyEdit(ids, "", 0, false)
                }
                .setNegativeButton("لغو", null)
                .show()
            input.setSelection(input.text.length)
        }

        fun unit(value: Int) {
            view.pickUnit = value
            view.manualMode = false
            picked = view.expand(picked)
            view.picked = picked
            rebuild(build)
        }

        view.onPick = { ids ->
            picked = ids
            if (panelOpen) rebuild(build)
        }
        view.onManual = { box ->
            val result = ocrResult
            val source = state.bakedBase()
            val keep = state.base
            val key = sourceKey()
            worker.execute {
                val text = try {
                    OcrEngine.recognizeRegion(this, source, box)
                } catch (e: Exception) {
                    ""
                }
                if (source !== keep) source.recycle()
                runOnUiThread {
                    val current = ocrResult ?: result
                    if (!panelOpen || current == null || sourceKey() != key) return@runOnUiThread
                    val line = (current.words.maxOfOrNull { it.line } ?: -1) + 1
                    val paragraph = (current.words.maxOfOrNull { it.para } ?: -1) + 1
                    val marked = OcrWord(text.replace('\n', ' '), box, 100f, line, paragraph, true)
                    // The marked region stands for whatever was found inside it
                    val rest = current.words.filterNot { box.contains(it.box.cx, it.box.cy) }
                    val words = SmartLayout.arrange(rest + marked)
                    ocrResult = OcrResult(current.width, current.height, words)
                    ocrFor = key
                    view.ocr = ocrResult
                    view.manualMode = false
                    picked = listOf(words.indexOfFirst { it.manual && it.box == box })
                    view.picked = picked
                    rebuild(build)
                }
            }
        }

        build = { box ->
            val result = ocrResult?.takeIf { ocrFor == sourceKey() }
            when {
                scanning -> {
                    box.addView(label("در حال خواندن نوشته‌ها… $percent٪"))
                    box.addView(strip(listOf(chip("لغو", false) { OcrEngine.cancel() })))
                }
                working -> box.addView(label("در حال برداشتن نوشته و ساختن متن تازه…"))
                result == null -> {
                    box.addView(label(message.ifEmpty { "نوشته‌های داخل عکس پیدا می‌شن و می‌تونی بخونی، عوض کنی یا برداری. همه‌ی کار روی خود گوشی انجام می‌شه." }))
                    box.addView(strip(listOf(
                        chip("تشخیص نوشته‌ها", true) { scan() },
                        chip("زبان‌ها", false) { languageDialog { rebuild(build) } }
                    )))
                }
                else -> {
                    box.addView(label(if (message.isNotEmpty()) message else "${result.words.size} کلمه پیدا شد؛ روی کلمه بزن یا انگشتت رو روی چند کلمه بکش."))
                    box.addView(strip(listOf(
                        chip("کلمه", view.pickUnit == 0 && !view.manualMode) { unit(0) },
                        chip("خط", view.pickUnit == 1 && !view.manualMode) { unit(1) },
                        chip("پاراگراف", view.pickUnit == 2 && !view.manualMode) { unit(2) },
                        chip(if (view.manualMode) "انتخاب دستی ✓" else "انتخاب دستی", view.manualMode) { view.manualMode = !view.manualMode; rebuild(build) },
                        chip("همه", false) {
                            picked = result.words.indices.toList()
                            view.picked = picked
                            rebuild(build)
                        }
                    )))
                    if (view.manualMode) box.addView(label("روی عکس یه کادر دور نوشته بکش."))
                    if (picked.isNotEmpty() && picked.all { it < result.words.size }) {
                        val text = result.textOf(picked)
                        box.addView(label(if (text.length > 140) text.take(140) + "…" else text.ifEmpty { "(ناحیه‌ی دستی بدون متن)" }))
                        box.addView(strip(listOf(
                            chip("ویرایش متن", true) { editDialog(text, false) },
                            chip("برداشتن نوشته", false) { applyEdit(picked, "", 0, false) },
                            chip("افزودن متن", false) { editDialog("", true) }
                        )))
                    }
                    box.addView(strip(listOf(
                        chip("زبان‌ها", false) { languageDialog { rebuild(build) } },
                        chip("خواندن دوباره", false) { ocrResult = null; scan() }
                    )))
                }
            }
        }
        openPanel("متن هوشمند", PhotoView.Mode.TEXTPICK, build)
        if (cached == null) scan()
    }

    /** The languages the recogniser can read: installed ones work at once, the others are optional. */
    private fun languageDialog(changed: () -> Unit) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(4))
        }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        lateinit var fill: () -> Unit
        var downloading = ""
        var percent = 0
        var cancelled = false
        fill = {
            box.removeAllViews()
            for (lang in OcrLanguages.all) {
                val installed = OcrLanguages.isInstalled(this, lang.code)
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply {
                    text = lang.name + "\n" + when {
                        downloading == lang.code -> "در حال دانلود… $percent٪"
                        installed -> "نصب شده"
                        else -> "نصب نشده · حدود ${lang.megabytes} مگابایت"
                    }
                    textSize = 13f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                if (!installed && downloading.isEmpty()) {
                    row.addView(chip("دانلود", true) {
                        downloading = lang.code
                        percent = 0
                        cancelled = false
                        fill()
                        worker.execute {
                            val ok = OcrLanguages.download(this, lang.code, { p ->
                                if (p / 5 != percent / 5) runOnUiThread { percent = p; if (dialog.isShowing) fill() }
                            }, { cancelled || !dialog.isShowing })
                            runOnUiThread {
                                downloading = ""
                                if (!ok && !cancelled) Toast.makeText(this, "دانلود انجام نشد؛ اینترنت رو بررسی کن یا فایل رو وارد کن.", Toast.LENGTH_LONG).show()
                                OcrEngine.release()
                                if (dialog.isShowing) fill()
                                changed()
                            }
                        }
                    })
                    row.addView(chip("وارد کردن فایل", false) {
                        modelCode = lang.code
                        modelDone = {
                            OcrEngine.release()
                            if (dialog.isShowing) fill()
                            changed()
                        }
                        modelPicker.launch(arrayOf("*/*"))
                    })
                } else if (installed && !lang.bundled) {
                    row.addView(chip("حذف", false) {
                        OcrLanguages.remove(this, lang.code)
                        OcrEngine.release()
                        fill()
                        changed()
                    })
                }
                box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
            }
            box.addView(TextView(this).apply {
                text = "انگلیسی و فارسی همراه برنامه‌ان و بدون اینترنت کار می‌کنن. فقط دانلود زبان‌های دیگه اینترنت می‌خواد."
                textSize = 11f
                setTextColor(0xFFC9B8E8.toInt())
            })
        }
        fill()
        OcrLanguages.prepare(this)
        dialog = androidx.appcompat.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("زبان‌های تشخیص نوشته")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("بستن") { _, _ -> cancelled = true }
            .show()
    }


    private fun askText(initial: String, done: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF9D93B5.toInt())
            hint = "متن"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(16), dp(12), dp(16), dp(12))
            background = rounded(SURFACE, 14)
        }
        val box = FrameLayout(this).apply {
            setPadding(dp(20), dp(10), dp(20), 0)
            addView(input)
        }
        androidx.appcompat.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setView(box)
            .setPositiveButton("تأیید") { _, _ -> input.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done) }
            .setNegativeButton("لغو", null)
            .show()
    }

    private val textSamples = HashMap<String, Bitmap>()

    private fun openText() {
        var tab = 0
        var sub = 0
        lateinit var build: (LinearLayout) -> Unit
        fun updateText(change: (TextLayer) -> TextLayer) {
            val sel = selectedLayer()?.takeIf { it.kind == PLayer.TEXT } ?: return
            val text = change(sel.text ?: return)
            apply(state.copy(layers = state.layers.map { if (it.id == sel.id) redrawn(it, text) else it }))
        }
        /** The settings below work on a plain text, so a drawn style is put away first. */
        fun plainEdit(change: (TextLayer) -> TextLayer) = updateText { change(if (it.style > 0) TextStyles.plain(it) else it) }
        build = { box ->
            val sel = selectedLayer()?.takeIf { it.kind == PLayer.TEXT }
            box.addView(strip(listOf(
                chip("متن تازه", true) {
                    askText("") { content ->
                        val text = TextLayer(content, nextId, 0, 1000, size = 80f, background = 0, color = Color.WHITE)
                        val layer = PLayer(nextId++, PLayer.TEXT, renderText(text), size = 0.6f, text = text)
                        apply(state.copy(layers = state.layers + layer))
                        view.selectedId = layer.id
                        rebuild(build)
                    }
                },
                chip("ویرایش نوشته", false) {
                    sel?.text?.let { current -> askText(current.content) { content -> updateText { it.copy(content = content) } } }
                }
            )))
            val text = sel?.text
            if (text != null) {
                val base = TextLayer("متن", 0, 0, 1000, size = 52f)
                box.addView(strip(listOf(R.drawable.ic_style to "استایل", R.drawable.ic_font to "فونت", R.drawable.ic_adjust to "تنظیمات").mapIndexed { i, (icon, name) ->
                    tile(icon, name, tab == i) { tab = i; rebuild(build) }
                }))
                fun tile(picture: Bitmap?, caption: String, on: Boolean, action: () -> Unit): View {
                    val cell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                    val face: View = if (picture == null) TextView(this).apply {
                        this.text = "⊘"; textSize = 26f; setTextColor(0xFFC9B8E8.toInt()); gravity = Gravity.CENTER
                    } else ImageView(this).apply {
                        setImageBitmap(picture); scaleType = ImageView.ScaleType.FIT_CENTER
                        setPadding(dp(6), dp(6), dp(6), dp(6))
                    }
                    face.background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat(); setColor(0xFF2A2236.toInt())
                        if (on) setStroke(dp(2), 0xFF3DE0D0.toInt())
                    }
                    cell.addView(face, LinearLayout.LayoutParams(MATCH_PARENT, dp(72)))
                    cell.addView(TextView(this).apply {
                        this.text = caption
                        textSize = 10f; maxLines = 1
                        setTextColor(if (on) Color.WHITE else 0xFFB9AED0.toInt())
                        gravity = Gravity.CENTER
                        setPadding(0, dp(2), 0, 0)
                    })
                    cell.setOnClickListener { action() }
                    return cell
                }
                fun grid(views: List<View>) {
                    for (rowViews in views.chunked(3)) {
                        val row = LinearLayout(this)
                        rowViews.forEach { row.addView(it, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }) }
                        repeat(3 - rowViews.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
                        box.addView(row)
                    }
                }
                when (tab) {
                    0 -> grid(listOf(tile(null, "بدون", text.style == 0) {
                        updateText { TextStyles.plain(it) }
                        rebuild(build)
                    }) + TextStyles.styles.withIndex().filter { !it.value.live && TextStyles.listed(it.index) }.map { (i, look) ->
                        tile(textSamples.getOrPut("style$i") { TextRender.bitmap(this, TextStyles.apply(base, i), 360) },
                            look.name, text.style == i + 1) {
                            updateText { TextStyles.apply(it, i) }
                            rebuild(build)
                        }
                    })
                    1 -> grid(listOf(this@PhotoEditorActivity.tile(R.drawable.ic_add, "افزودن فونت", false) {
                        fontDone = { rebuild(build) }
                        fontPicker.launch(UserFonts.MIME)
                    }) + TextRender.fontChoices(this).map { (i, name) ->
                        tile(textSamples.getOrPut("font$i") { TextRender.bitmap(this, base.copy(font = i), 360) },
                            name, text.font == i) {
                            updateText { it.copy(font = i) }
                            rebuild(build)
                        }
                    })
                    else -> {
                        box.addView(strip(listOf("اندازه", "رنگ", "حاشیه", "بک‌گراند", "سایه", "ظاهر").mapIndexed { i, name ->
                            chip(name, sub == i) { sub = i; rebuild(build) }
                        }))
                        if (text.style != 0 && sub in 1..4) {
                            box.addView(label("این متن یک استایل آماده دارد و رنگ، حاشیه، سایه و پس‌زمینه‌اش از خود استایل می‌آید. برای تنظیم دستی، استایل را بردار."))
                            box.addView(strip(listOf(chip("برداشتن استایل", true) { updateText { TextStyles.plain(it) }; rebuild(build) })))
                        } else when (sub) {
                            0 -> box.addView(slider("اندازه", text.size.roundToInt(), 24, maxOf(220, text.size.roundToInt())) { v -> updateText { it.copy(size = v.toFloat()) } })
                            1 -> {
                                box.addView(label("رنگ متن"))
                                box.addView(swatches(text.color) { c -> updateText { it.copy(color = c) }; rebuild(build) })
                                box.addView(hueRow(text.color) { c -> updateText { it.copy(color = c) } })
                            }
                            2 -> {
                                box.addView(label("رنگ حاشیه"))
                                box.addView(strip(listOf(chip("بدون حاشیه", text.stroke == 0) { updateText { it.copy(stroke = 0) }; rebuild(build) })))
                                box.addView(swatches(text.stroke) { c -> updateText { it.copy(stroke = c) }; rebuild(build) })
                                box.addView(hueRow(if (text.stroke == 0) Color.BLACK else text.stroke) { c -> updateText { it.copy(stroke = c) } })
                                box.addView(slider("ضخامت حاشیه", (text.strokeWidth * 100).roundToInt(), 2, 40) { v -> updateText { it.copy(strokeWidth = v / 100f) } })
                            }
                            3 -> {
                                box.addView(label("رنگ پس‌زمینه"))
                                box.addView(strip(listOf(chip("بدون", text.background == 0) { updateText { it.copy(background = 0) }; rebuild(build) })))
                                box.addView(swatches(text.background) { c -> updateText { it.copy(background = c) }; rebuild(build) })
                                box.addView(hueRow(if (text.background == 0) Color.BLACK else text.background) { c -> updateText { it.copy(background = c) } })
                                box.addView(slider("فاصله از متن", (text.bgPadding * 100).roundToInt(), 5, 80) { v -> updateText { it.copy(bgPadding = v / 100f) } })
                                box.addView(slider("گردی گوشه‌ها", (text.bgRadius * 100).roundToInt()) { v -> updateText { it.copy(bgRadius = v / 100f) } })
                            }
                            5 -> {
                                box.addView(slider("ضخامت حروف", if (text.weight > 0) text.weight / 10 else 60, 10, 90) { v -> updateText { it.copy(weight = v * 10) } })
                                box.addView(slider("فاصله‌ی خطوط", (text.lineGap * 100).roundToInt(), 50, 250) { v -> updateText { it.copy(lineGap = v / 100f) } })
                                box.addView(slider("زاویه", sel.rotation.roundToInt(), -90, 90) { v ->
                                    apply(state.copy(layers = state.layers.map { if (it.id == sel.id) it.copy(rotation = v.toFloat()) else it }))
                                })
                                box.addView(strip(listOf("چپ" to 0, "وسط" to 1, "راست" to 2).map { (name, value) ->
                                    chip(name, text.align == value) {
                                        updateText { it.copy(align = value) }
                                        rebuild(build)
                                    }
                                }))
                            }
                            else -> {
                                box.addView(label("رنگ سایه"))
                                box.addView(strip(listOf(chip("بدون سایه", text.shadow == 0) { updateText { it.copy(shadow = 0) }; rebuild(build) })))
                                box.addView(swatches(text.shadow) { c -> updateText { it.copy(shadow = c) }; rebuild(build) })
                                box.addView(slider("نرمی سایه", (text.shadowBlur * 100).roundToInt()) { v -> updateText { it.copy(shadowBlur = v / 100f) } })
                                box.addView(slider("جابه‌جایی افقی", (text.shadowX * 100).roundToInt(), -30, 30) { v -> updateText { it.copy(shadowX = v / 100f) } })
                                box.addView(slider("جابه‌جایی عمودی", (text.shadowY * 100).roundToInt(), -30, 30) { v -> updateText { it.copy(shadowY = v / 100f) } })
                            }
                        }
                    }
                }
            }
            layerActions(box)
        }
        layerPanel = { rebuild(build) }
        openPanel("متن", PhotoView.Mode.LAYERS, build) { layerPanel = null }
    }

    private val aiHandle: (String) -> String? = { aiRun(it) }

    override fun onResume() {
        super.onResume()
        AiBridge.control = aiHandle
    }

    override fun onPause() {
        super.onPause()
        if (AiBridge.control === aiHandle) AiBridge.control = null
    }

    /** What the assistant can do in the photo editor. */
    private fun aiRun(q: String): String? {
        val n = Lang.normalize(q)
        fun direct(change: (PState) -> PState) {
            if (panelOpen) closePanel(true)
            val old = state
            apply(change(old))
        }
        when {
            Lang.has(q, "ذخیره") -> { save(); return "عکس را ذخیره می‌کنم." }
            Lang.has(q, "برگرد", "برگردون", "لغو کن") -> { undo(); return "یک مرحله برگشتم." }
            Lang.has(q, "فیلتر") && PhotoFilters.specs.any { n.contains(Lang.normalize(it.name)) } -> {
                val i = PhotoFilters.specs.indices.filter { n.contains(Lang.normalize(PhotoFilters.specs[it].name)) }.maxByOrNull { PhotoFilters.specs[it].name.length }!!
                direct { it.copy(filter = i + 1) }
                return "فیلتر «${PhotoFilters.specs[i].name}» را روی عکس گذاشتم."
            }
            Lang.has(q, "افکت") && effectNames.drop(1).any { n.contains(Lang.normalize(it)) } -> {
                val i = effectNames.indices.drop(1).filter { n.contains(Lang.normalize(effectNames[it])) }.maxByOrNull { effectNames[it].length }!!
                direct { it.copy(effect = i) }
                return "افکت «${effectNames[i]}» را گذاشتم."
            }
            Lang.has(q, "متن", "بنویس") && Lang.has(q, "بنویس", "بذار", "بزار", "اضافه", "بگذار") -> {
                val t = AiBridge.textToWrite(q) ?: return "چه متنی بنویسم؟ مثلاً بگو «متن سلام بنویس»."
                if (panelOpen) closePanel(true)
                val old = state
                val text = TextLayer(t, nextId, 0, 1000, size = 80f, background = 0, color = Color.WHITE)
                val layer = PLayer(nextId++, PLayer.TEXT, renderText(text), size = 0.6f, text = text)
                apply(old.copy(layers = old.layers + layer))
                return "متن «$t» را روی عکس گذاشتم؛ با «متن» می‌توانی استایل و فونتش را عوض کنی."
            }
            Lang.has(q, "افزودن عکس", "عکس اضافه", "عکس بذار", "عکس بزار") -> { if (!panelOpen) openAddPhoto(); return "گالری را باز کردم." }
            Lang.has(q, "فیلتر", "افکت") -> { if (!panelOpen) openLook(); return "فیلتر و افکت را باز کردم." }
            Lang.has(q, "روتوش") -> { if (!panelOpen) openRetouch(); return "روتوش را باز کردم." }
            Lang.has(q, "حذف زمینه", "حذف بک") -> { if (!panelOpen) openRemoveBackground(); return "حذف زمینه را باز کردم." }
            Lang.has(q, "شکل") -> { if (!panelOpen) openShapes(); return "شکل‌ها را باز کردم." }
            Lang.has(q, "تنظیم") -> { if (!panelOpen) openAdjust(); return "تنظیم را باز کردم." }
            Lang.has(q, "نقاشی") -> { if (!panelOpen) openDraw(); return "نقاشی را باز کردم." }
            Lang.has(q, "لایه") -> { if (!panelOpen) openLayers(); return "لایه‌ها را باز کردم." }
            Lang.has(q, "متن") -> { if (!panelOpen) openText(); return "بخش متن را باز کردم." }
        }
        return null
    }

    private fun openAddPhoto() {
        lateinit var build: (LinearLayout) -> Unit
        build = { box ->
            box.addView(strip(listOf(chip("انتخاب عکس از گالری", true) {
                photoGallery.open { addPhotoLayer(it.first()) }
            })))
            layerActions(box)
        }
        layerPanel = { rebuild(build) }
        addingPhoto = true
        openPanel("افزودن عکس", PhotoView.Mode.LAYERS, build) { layerPanel = null }
    }

    /**
     * A photo stretched to fill a shape: the picture covers the shape's whole box, whatever its own
     * proportions are, and only the inside of the shape is kept.
     */
    private fun addPhotoInShape(uri: Uri) {
        if (!panelOpen) return
        val photo = runCatching { Media.picture(this, uri, 1024) }.getOrNull() ?: return
        val spec = lastShape.copy(color = Color.WHITE, gradient = false, fill = true, outline = 0, depth = 0f, tiltX = 0f, tiltY = 0f, shadow = 0f)
        val side = 1024
        val s = side.toFloat()
        val base = s * 0.5f
        val w = if (spec.aspect >= 1f) base else base * spec.aspect
        val h = if (spec.aspect >= 1f) base / spec.aspect else base
        val mask = Shapes.render(spec, side)
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(photo, null, RectF(s / 2 - w / 2, s / 2 - h / 2, s / 2 + w / 2, s / 2 + h / 2), Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true })
        canvas.drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        val layer = PLayer(nextId++, PLayer.PHOTO, out, size = 0.45f)
        apply(state.copy(layers = state.layers + layer))
        view.selectedId = layer.id
        layerPanel?.invoke()
    }

    private fun addPhotoLayer(uri: Uri) {
        if (!panelOpen) return
        val bitmap = runCatching { Media.picture(this, uri, 1024) }.getOrNull() ?: return
        val layer = PLayer(nextId++, PLayer.PHOTO, bitmap, size = 0.5f)
        apply(state.copy(layers = state.layers + layer))
        view.selectedId = layer.id
        layerPanel?.invoke()
    }

    // ----- colour -----

    private fun openAdjust() {
        openPanel("تنظیم", PhotoView.Mode.NONE, { box -> buildAdjust(box) })
    }

    private fun buildAdjust(box: LinearLayout) {
        val a = state.adjust
        fun row(name: String, value: Float, vararg colors: Long, change: (Adjust, Float) -> Adjust) {
            box.addView(gradientSlider(this, name, (value * 100).roundToInt(), colors.map { it.toInt() }.toIntArray(),
                { v -> apply(state.copy(adjust = change(state.adjust, v / 100f))) },
                {
                    apply(state.copy(adjust = change(state.adjust, 0f)))
                    rebuild { b -> buildAdjust(b) }
                }))
        }
        row("نور", a.brightness, 0xFF0B0B10, 0xFFFFFFFF) { x, v -> x.copy(brightness = v) }
        row("نوردهی", a.exposure, 0xFF1B1B2E, 0xFFFFF2B0) { x, v -> x.copy(exposure = v) }
        row("کنتراست", a.contrast, 0xFF8A8A8A, 0xFF111111, 0xFFFFFFFF) { x, v -> x.copy(contrast = v) }
        row("شدت رنگ", a.saturation, 0xFF8A8A8A, 0xFFFF3B5C, 0xFFFFB02E) { x, v -> x.copy(saturation = v) }
        row("دما", a.warmth, 0xFF3DA5FF, 0xFFFFFFFF, 0xFFFF9A3D) { x, v -> x.copy(warmth = v) }
        row("تینت", a.tint, 0xFF5CFF8A, 0xFFFFFFFF, 0xFFC04DFF) { x, v -> x.copy(tint = v) }
        row("محو شدن سیاهی", a.fade, 0xFF000000, 0xFF8A8AA0) { x, v -> x.copy(fade = v) }
        row("چرخش رنگ", a.hue, 0xFFFF3B5C, 0xFFFFE04A, 0xFF5CFF8A, 0xFF3DDCFF, 0xFF8E5CFF, 0xFFFF3B5C) { x, v -> x.copy(hue = v) }
    }

    // ----- draw, border, fit -----

    private fun strokeDone(stroke: Stroke) {
        if (view.mode == PhotoView.Mode.DRAW) apply(state.copy(strokes = state.strokes + stroke))
        else if (view.mode == PhotoView.Mode.RETOUCH) apply(state.copy(retouch = state.retouch + stroke))
    }

    private fun openDraw() {
        lateinit var build: (LinearLayout) -> Unit
        build = { box ->
            box.addView(label("قلم"))
            box.addView(strip(listOf("قلم", "ماژیک", "نئون", "خط‌چین", "اسپری").mapIndexed { i, name ->
                tile(strokeIcon(i, 0), name, !view.eraser && view.brush == i && view.shape == 0) {
                    view.brush = i
                    view.shape = 0
                    view.eraser = false
                    rebuild(build)
                }
            } + tile(R.drawable.ic_eraser, "پاک‌کن", view.eraser) { view.eraser = true; view.shape = 0; rebuild(build) }))
            box.addView(label("شکل با کشیدن"))
            box.addView(strip(listOf("آزاد", "خط", "مستطیل", "دایره", "فلش").mapIndexed { i, name ->
                tile(strokeIcon(view.brush, i), name, view.shape == i && !view.eraser) {
                    view.shape = i
                    view.eraser = false
                    rebuild(build)
                }
            } + tile(if (view.fill) R.drawable.ic_fill else R.drawable.ic_outline, if (view.fill) "پر" else "توخالی", view.fill) { view.fill = !view.fill; rebuild(build) }))
            box.addView(strip(listOf(tile(R.drawable.ic_fill, "انتخاب رنگ از تصویر", view.sampling) {
                view.sampling = !view.sampling
                view.eraser = false
                rebuild(build)
            })))
            box.addView(swatches(view.brushColor) { c ->
                view.brushColor = c
                view.eraser = false
                rebuild(build)
            })
            box.addView(hueRow(view.brushColor) { c -> view.brushColor = c; view.eraser = false })
            box.addView(slider("اندازه", (view.brushSize * 1000).roundToInt().coerceIn(2, 100), 2, 100) { v -> view.brushSize = v / 1000f })
            box.addView(slider("شفافیت", (view.brushAlpha * 100).roundToInt(), 10, 100) { v -> view.brushAlpha = v / 100f })
            box.addView(strip(listOf(
                tile(R.drawable.ic_undo, "آخرین خط", false) {
                    if (state.strokes.isNotEmpty()) apply(state.copy(strokes = state.strokes.dropLast(1)))
                },
                tile(R.drawable.ic_delete, "پاک کردن همه", false) { apply(state.copy(strokes = emptyList())) }
            )))
        }
        view.brushSize = 0.012f
        view.brushAlpha = 1f
        view.eraser = false
        view.brush = 0
        view.shape = 0
        view.fill = false
        view.onSample = { c ->
            view.brushColor = c
            view.eraser = false
            rebuild(build)
        }
        view.sampling = false
        openPanel("نقاشی", PhotoView.Mode.DRAW, build)
    }

    // ---------- save ----------

    private fun save() {
        if (panelOpen) closePanel(true)
        val st = state
        val pr = processed ?: return
        saveButton.text = "…"
        worker.execute {
            val ok = runCatching {
                // The saved picture is worked out again from the full-size original so nothing is lost to the screen copy
                val full = PhotoProcessor.process(st)
                val bitmap = PhotoPainter.render(st, full)
                val transparent = st.base.hasAlpha() && st.fitRatio == 0 && st.borderWidth == 0f
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "Creative_${System.currentTimeMillis()}.${if (transparent) "png" else "jpg"}")
                    put(MediaStore.Images.Media.MIME_TYPE, if (transparent) "image/png" else "image/jpeg")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Creative")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!
                contentResolver.openOutputStream(uri)!!.use {
                    if (transparent) bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) else {
                        val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                        Canvas(flat).apply { drawColor(Color.WHITE); drawBitmap(bitmap, 0f, 0f, null) }
                        flat.compress(Bitmap.CompressFormat.JPEG, 95, it)
                    }
                }
            }.isSuccess
            runOnUiThread {
                IconLabels.show(saveButton, if (ok) R.drawable.ic_check else R.drawable.ic_close, if (ok) "ذخیره شد" else "ناموفق", Color.WHITE)
                saveButton.postDelayed({ IconLabels.show(saveButton, R.drawable.ic_download, "ذخیره", Color.WHITE) }, 2200)
            }
        }
    }
}
