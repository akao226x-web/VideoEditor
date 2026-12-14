package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import java.util.concurrent.Executors

/** Scrolling timeline with a fixed playhead in the middle. */
@SuppressLint("ViewConstructor")
class TimelineView(
    context: Context,
    private val onScrub: (Long) -> Unit
) : View(context) {

    var project = Project()
        set(value) { field = value; invalidate() }
    var positionMs = 0L
        set(value) { field = value; invalidate() }

    var waveform: FloatArray? = null
        set(value) { field = value; invalidate() }

    private val dp = resources.displayMetrics.density
    private val pxPerMs = 60 * dp / 1000f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbs = HashMap<String, Bitmap?>()
    private val loader = Executors.newSingleThreadExecutor()
    private var scrubPosition = 0f

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            scrubPosition = positionMs.toFloat()
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            scrubPosition = (scrubPosition + dx / pxPerMs).coerceIn(0f, project.lengthMs.toFloat())
            onScrub(scrubPosition.toLong())
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val time = positionMs + ((e.x - width / 2f) / pxPerMs).toLong()
            onScrub(time.coerceIn(0, project.lengthMs))
            return true
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event)

    override fun onDraw(canvas: Canvas) {
        val middle = width / 2f
        val top = 24 * dp
        val bottom = top + 56 * dp
        val current = project.indexAt(positionMs)
        var start = 0L

        project.clips.forEachIndexed { index, clip ->
            val left = middle + (start - positionMs) * pxPerMs
            val right = left + clip.lengthMs * pxPerMs
            start += clip.lengthMs
            if (right < 0 || left > width) return@forEachIndexed

            val rect = RectF(left + dp, top, right - dp, bottom)
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(30, 40, 54)
            canvas.drawRect(rect, paint)

            val tile = bottom - top
            canvas.save()
            canvas.clipRect(rect)
            var x = left
            while (x < right) {
                if (x + tile > 0 && x < width) {
                    val sourceMs = clip.startMs + ((x - left) / pxPerMs * clip.speed).toLong()
                    thumbnail(clip, sourceMs / 1000)?.let {
                        canvas.drawBitmap(it, null, RectF(x, top, x + tile, bottom), null)
                    }
                }
                x += tile
            }
            canvas.restore()

            paint.color = Color.rgb(159, 216, 255)
            for (key in clip.keyframes) {
                if (key.timeMs < clip.startMs || key.timeMs > clip.endMs) continue
                val kx = left + (key.timeMs - clip.startMs) / clip.speed * pxPerMs
                canvas.save()
                canvas.rotate(45f, kx, bottom - 10 * dp)
                canvas.drawRect(kx - 5 * dp, bottom - 15 * dp, kx + 5 * dp, bottom - 5 * dp, paint)
                canvas.restore()
            }

            if (index == current) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 3 * dp
                paint.color = Color.WHITE
                canvas.drawRect(rect, paint)
            }
        }

        drawRuler(canvas, middle)
        if (project.music != null && project.clips.isNotEmpty()) {
            drawSong(canvas, middle, bottom + 6 * dp, bottom + 50 * dp)
        }

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawRect(middle - dp, 0f, middle + dp, height.toFloat(), paint)
    }

    private fun drawRuler(canvas: Canvas, middle: Float) {
        paint.style = Paint.Style.FILL
        paint.textSize = 10 * dp
        paint.textAlign = Paint.Align.CENTER
        val total = project.lengthMs
        val first = ((positionMs - middle / pxPerMs) / 1000).toLong().coerceAtLeast(0)
        val last = ((positionMs + (width - middle) / pxPerMs) / 1000).toLong().coerceAtMost(total / 1000)
        for (second in first..last) {
            val x = middle + (second * 1000 - positionMs) * pxPerMs
            paint.color = Color.rgb(150, 170, 190)
            canvas.drawText("%d:%02d".format(second / 60, second % 60), x, 12 * dp, paint)
            canvas.drawRect(x - dp / 2, 15 * dp, x + dp / 2, 21 * dp, paint)
            val half = x + 500 * pxPerMs
            if (second * 1000 + 500 <= total) canvas.drawCircle(half, 18 * dp, 1.5f * dp, paint)
        }
    }

    private fun drawSong(canvas: Canvas, middle: Float, top: Float, bottom: Float) {
        val start = middle - positionMs * pxPerMs
        val end = start + project.lengthMs * pxPerMs
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(18, 44, 66)
        canvas.drawRect(start, top, end, bottom, paint)

        val peaks = waveform
        val length = project.musicDurationMs
        if (peaks == null || length <= 0) {
            paint.color = Color.rgb(159, 216, 255)
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText("در حال خواندن موج صدا…", middle, (top + bottom) / 2 + 4 * dp, paint)
            return
        }
        paint.color = Color.rgb(159, 216, 255)
        val step = 3 * dp
        val centre = (top + bottom) / 2
        val bucketsPerStep = (step / pxPerMs / Media.BUCKET_MS).toInt().coerceAtLeast(1)
        // Bars stay attached to the song while scrolling
        var x = start + (maxOf(0f, -start) / step).toInt() * step
        while (x < minOf(end, width.toFloat())) {
            val time = ((x - start) / pxPerMs).toLong() % length
            val bucket = (time / Media.BUCKET_MS).toInt()
            var peak = 0f
            for (i in bucket until minOf(bucket + bucketsPerStep, peaks.size)) peak = maxOf(peak, peaks[i])
            val half = maxOf(dp / 2, peak * project.musicVolume * (bottom - top) / 2)
            canvas.drawRect(x, centre - half, x + 2 * dp, centre + half, paint)
            x += step
        }
    }

    private fun thumbnail(clip: Clip, second: Long): Bitmap? {
        val key = "${clip.uri}@$second"
        if (!thumbs.containsKey(key)) {
            thumbs[key] = null
            loader.execute {
                val retriever = MediaMetadataRetriever()
                val bitmap = runCatching {
                    retriever.setDataSource(context, clip.uri)
                    retriever.getScaledFrameAtTime(
                        second * 1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 160, 160
                    )
                }.getOrNull()
                runCatching { retriever.release() }
                post { thumbs[key] = bitmap; invalidate() }
            }
        }
        return thumbs[key]
    }

    fun release() {
        loader.shutdownNow()
    }
}
