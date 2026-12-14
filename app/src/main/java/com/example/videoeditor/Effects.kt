package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever

/** Where a text or overlay is drawn at one moment. */
data class Pose(val x: Float, val y: Float, val zoom: Float, val alpha: Float = 1f)

/** Entrance and exit animations of texts. Preview and export both use this. */
object Animations {
    val inNames = listOf("بدون", "محو", "از پایین", "از بالا", "از چپ", "از راست", "بزرگ‌شدن")
    val outNames = listOf("بدون", "محو", "به پایین", "به بالا", "به چپ", "به راست", "کوچک‌شدن")
    private const val DURATION = 500L

    /** The position set by the user, without any animation. */
    fun rest(item: Timed, time: Long): Pose {
        val key = item.keyAt(time)
        return when {
            key != null -> Pose(key.x, key.y, key.zoom)
            item is TextLayer -> Pose(item.x, item.y, 1f)
            item is Overlay -> Pose(item.x, item.y, 1f)
            else -> Pose(0.5f, 0.5f, 1f)
        }
    }

    fun pose(item: Timed, time: Long): Pose {
        var pose = rest(item, time)
        if (item !is TextLayer) return pose
        val length = minOf(DURATION, (item.endMs - item.atMs) / 2).coerceAtLeast(1)
        pose = apply(pose, item.animIn, (time - item.atMs).toFloat() / length)
        return apply(pose, item.animOut, (item.endMs - time).toFloat() / length)
    }

    /** progress is 0 when the text is fully gone and 1 when it has arrived. */
    private fun apply(pose: Pose, kind: Int, progress: Float): Pose {
        if (kind == 0 || progress >= 1f) return pose
        val p = progress.coerceIn(0f, 1f)
        val eased = 1 - (1 - p) * (1 - p)
        val away = (1 - eased) * 0.2f
        val faded = pose.copy(alpha = pose.alpha * eased)
        return when (kind) {
            1 -> faded
            2 -> faded.copy(y = pose.y + away)
            3 -> faded.copy(y = pose.y - away)
            4 -> faded.copy(x = pose.x - away)
            5 -> faded.copy(x = pose.x + away)
            else -> faded.copy(zoom = pose.zoom * (0.2f + 0.8f * eased))
        }
    }
}

/** A quick swipe that joins a clip to the one before it. */
object Transitions {
    val names = listOf("بدون", "کشیدن به بالا", "کشیدن به پایین", "کشیدن به چپ", "کشیدن به راست")
    private const val DURATION = 300L

    /** Movement of the old picture, as fractions of the frame (y grows downwards). */
    fun direction(kind: Int): Pair<Float, Float> = when (kind) {
        1 -> 0f to -1f
        2 -> 0f to 1f
        3 -> -1f to 0f
        else -> 1f to 0f
    }

    /** 0..1 while the swipe runs, null otherwise. sinceCut is measured from the start of the new clip. */
    fun progress(clip: Clip, sinceCut: Long): Float? {
        val length = minOf(DURATION, clip.lengthMs)
        if (clip.transition == 0 || sinceCut < 0 || sinceCut >= length) return null
        val p = sinceCut.toFloat() / length
        return p * p * (3 - 2 * p)
    }

    /** The final picture of a clip, exactly as it looks in the frame. */
    fun lastFrame(context: Context, clip: Clip, width: Int, height: Int): Bitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.BLACK)
        val retriever = MediaMetadataRetriever()
        val frame = runCatching {
            retriever.setDataSource(context, clip.uri)
            val side = maxOf(width, height)
            Media.frame(retriever, maxOf(clip.startMs, clip.endMs - 60), side, side)
        }.getOrNull()
        runCatching { retriever.release() }
        if (frame == null) return result

        val turned = clip.rotation % 180 != 0
        val fit = minOf(
            width.toFloat() / (if (turned) frame.height else frame.width),
            height.toFloat() / (if (turned) frame.width else frame.height)
        )
        val key = clip.transformAt(clip.endMs)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        if (clip.gray) paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        canvas.translate(width * (0.5f + key.x), height * (0.5f + key.y))
        canvas.rotate(key.angle)
        canvas.scale(key.zoom, key.zoom)
        canvas.rotate(clip.rotation.toFloat())
        canvas.scale(fit, fit)
        canvas.drawBitmap(frame, -frame.width / 2f, -frame.height / 2f, paint)
        return result
    }
}
