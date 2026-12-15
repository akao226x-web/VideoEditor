package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.media.MediaMetadataRetriever
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the person inside the line the user drew and follows him through the video: every few
 * frames the person is cut out again, and the next cut-out may only grow out of the previous one.
 * The result is one small picture per step, kept in a folder of the app.
 */
object Segmenter {
    /** Milliseconds of source video between two cut-outs. */
    const val STEP = 200L
    private const val WIDTH = 256
    private const val REACH = 14

    fun folder(context: Context, id: String) = File(context.filesDir, "masks/$id")

    fun remove(context: Context, id: String?) {
        if (id != null) folder(context, id).deleteRecursively()
    }

    private class Plane(val w: Int, val h: Int, val v: FloatArray)

    /** Spreads every filled value by `reach` pixels in each direction. */
    private fun grow(a: Plane, reach: Int): Plane {
        val horizontal = FloatArray(a.v.size)
        for (y in 0 until a.h) for (x in 0 until a.w) {
            var best = 0f
            for (k in max(0, x - reach)..min(a.w - 1, x + reach)) best = max(best, a.v[y * a.w + k])
            horizontal[y * a.w + x] = best
        }
        val result = FloatArray(a.v.size)
        for (y in 0 until a.h) for (x in 0 until a.w) {
            var best = 0f
            for (k in max(0, y - reach)..min(a.h - 1, y + reach)) best = max(best, horizontal[k * a.w + x])
            result[y * a.w + x] = best
        }
        return Plane(a.w, a.h, result)
    }

    private fun sum(a: Plane): Float {
        var total = 0f
        for (x in a.v) total += x
        return total
    }

    /** The line the user drew, filled in. points are fractions of the upright source picture. */
    private fun lasso(w: Int, h: Int, points: List<Pair<Float, Float>>): Plane {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val path = Path()
        points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.first * w, p.second * h) else path.lineTo(p.first * w, p.second * h) }
        path.close()
        Canvas(bitmap).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.recycle()
        return Plane(w, h, FloatArray(w * h) { Color.alpha(pixels[it]) / 255f })
    }

    private fun save(context: Context, id: String, step: Long, a: Plane) {
        val pixels = IntArray(a.v.size) { (((a.v[it] * 255f).toInt().coerceIn(0, 255)) shl 24) or 0xFFFFFF }
        val bitmap = Bitmap.createBitmap(pixels, a.w, a.h, Bitmap.Config.ARGB_8888)
        File(folder(context, id), "$step.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }

    /**
     * Returns the first and last step that were cut out, or null when no person is inside the line.
     * lasso is the drawn line as fractions of the upright source picture, at refMs.
     */
    fun build(
        context: Context, clip: Clip, refMs: Long, lasso: List<Pair<Float, Float>>, id: String,
        progress: (Float) -> Unit, cancelled: () -> Boolean
    ): Pair<Long, Long>? {
        val retriever = MediaMetadataRetriever()
        val segmenter = Segmentation.getClient(
            SelfieSegmenterOptions.Builder().setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE).build()
        )
        try {
            retriever.setDataSource(context, clip.uri)
            val h = (WIDTH * clip.height / clip.width.toFloat()).toInt().coerceIn(64, 512)
            folder(context, id).apply { deleteRecursively(); mkdirs() }

            fun person(ms: Long): Plane? {
                val bitmap = Media.frame(retriever, ms.coerceAtLeast(0), WIDTH, h) ?: return null
                val result = Tasks.await(segmenter.process(InputImage.fromBitmap(bitmap, 0)))
                val buffer = result.buffer
                buffer.rewind()
                val values = FloatArray(result.width * result.height) { buffer.getFloat() }
                bitmap.recycle()
                // Make the edge crisper: weak guesses count for nothing, strong ones for everything
                for (i in values.indices) values[i] = ((values[i] - 0.35f) / 0.3f).coerceIn(0f, 1f)
                return Plane(result.width, result.height, values)
            }

            val refStep = refMs / STEP
            val first = person(refStep * STEP) ?: return null
            val region = grow(lasso(first.w, first.h, lasso), 4)
            var subject = Plane(first.w, first.h, FloatArray(first.v.size) { min(first.v[it], region.v[it]) })
            if (sum(subject) < first.v.size * 0.004f) return null
            save(context, id, refStep, subject)

            val lowStep = max(clip.startMs / STEP, refStep - 50)
            val highStep = min(clip.endMs / STEP, refStep + 50)
            val total = (highStep - lowStep).coerceAtLeast(1)
            var done = 0

            fun sweep(range: IntProgression) {
                var last = subject
                for (s in range) {
                    if (cancelled()) return
                    val step = s.toLong()
                    val now = person(step * STEP)
                    if (now != null) {
                        val allowed = grow(last, REACH)
                        val next = Plane(now.w, now.h, FloatArray(now.v.size) { min(now.v[it], allowed.v[it]) })
                        // When he is lost for a moment the last cut-out stays
                        if (sum(next) > last.v.size * 0.002f) last = next
                    }
                    save(context, id, step, last)
                    done++
                    progress(done.toFloat() / total)
                }
            }
            sweep((refStep + 1).toInt()..highStep.toInt())
            subject = Plane(first.w, first.h, FloatArray(first.v.size) { min(first.v[it], region.v[it]) })
            sweep((refStep - 1).toInt() downTo lowStep.toInt())
            return if (cancelled()) null else lowStep to highStep
        } finally {
            runCatching { retriever.release() }
            segmenter.close()
        }
    }
}

/** Draws the cut-out of one moment onto the canvas: background colour everywhere but on the person. */
object MaskRender {
    private val cache = object : LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 12
    }

    private fun plane(context: Context, id: String, step: Long): Bitmap? = synchronized(cache) {
        cache.getOrPut("$id/$step") {
            BitmapFactory.decodeFile(File(Segmenter.folder(context, id), "$step.png").path) ?: return null
        }
    }

    fun inverse(context: Context, clip: Clip, key: Keyframe, sourceMs: Long, w: Int, h: Int): Bitmap? {
        val cut = clip.cutout ?: return null
        val id = cut.maskId ?: return null
        val step = (sourceMs / Segmenter.STEP).coerceIn(cut.maskFrom, cut.maskTo)
        val mask = plane(context, id, step) ?: return null
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(cut.color)
        val fit = Mapping.fit(clip, w, h)
        val m = Matrix()
        m.postTranslate(-mask.width / 2f, -mask.height / 2f)
        m.postScale(clip.width * fit / mask.width, clip.height * fit / mask.height)
        m.postRotate(clip.rotation.toFloat())
        m.postScale(key.zoom, key.zoom)
        m.postRotate(key.angle)
        m.postTranslate(w / 2f + key.x * w, h / 2f + key.y * h)
        canvas.drawBitmap(mask, m, Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        })
        return out
    }
}
