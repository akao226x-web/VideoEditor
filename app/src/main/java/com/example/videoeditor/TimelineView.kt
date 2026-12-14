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
        val top = 8 * dp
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

        if (project.music != null && project.clips.isNotEmpty()) {
            paint.style = Paint.Style.FILL
            paint.color = Color.rgb(70, 130, 180)
            val left = middle - positionMs * pxPerMs
            canvas.drawRect(left, bottom + 6 * dp, left + project.lengthMs * pxPerMs, bottom + 22 * dp, paint)
        }

        paint.style = Paint.Style.FILL
        paint.color = Color.WHITE
        canvas.drawRect(middle - dp, 0f, middle + dp, height.toFloat(), paint)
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
