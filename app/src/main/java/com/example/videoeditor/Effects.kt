package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** Where a text or overlay is drawn at one moment. */
data class Pose(val x: Float, val y: Float, val zoom: Float, val alpha: Float = 1f)

/** Entrance and exit animations of texts. Preview and export both use this. */
object Animations {
    val inNames = listOf("بدون", "محو", "از پایین", "از بالا", "از چپ", "از راست", "بزرگ‌شدن", "پرش")
    val outNames = listOf("بدون", "محو", "به پایین", "به بالا", "به چپ", "به راست", "کوچک‌شدن", "پرش")
    /** The animations as shown on the animation page, grouped by kind. */
    val categories = listOf(
        "بدون" to listOf(0), "محو" to listOf(1), "حرکت" to listOf(2, 3, 4, 5), "مقیاس" to listOf(6, 7)
    )
    /** The position set by the user, without any animation. */
    fun rest(item: Timed, time: Long): Pose {
        if (item.follow.isNotEmpty()) {
            val spot = Follow.between(item.follow, time)
            return Pose(spot.first + item.followDx, spot.second + item.followDy, 1f)
        }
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
        fun length(ms: Int) = minOf(ms.toLong(), (item.endMs - item.atMs) / 2).coerceAtLeast(1)
        pose = apply(pose, item.animIn, (time - item.atMs).toFloat() / length(item.inMs), item.inPower)
        pose = apply(pose, item.animOut, (item.endMs - time).toFloat() / length(item.outMs), item.outPower)
        return TextMotion.apply(item, time, pose)
    }

    /** progress is 0 when the text is fully gone and 1 when it has arrived. */
    private fun apply(pose: Pose, kind: Int, progress: Float, power: Float): Pose {
        if (kind == 0 || progress >= 1f) return pose
        val p = progress.coerceIn(0f, 1f)
        val eased = 1 - (1 - p) * (1 - p)
        val away = (1 - eased) * (0.04f + power * 0.4f)
        val faded = pose.copy(alpha = pose.alpha * eased)
        return when (kind) {
            1 -> faded
            2 -> faded.copy(y = pose.y + away)
            3 -> faded.copy(y = pose.y - away)
            4 -> faded.copy(x = pose.x - away)
            5 -> faded.copy(x = pose.x + away)
            7 -> {
                // Grows past its size and settles back
                val back = p - 1
                val bounce = 1 + (1 + 4 * power) * 1.7f * back * back * back + (1 + 4 * power) * back * back
                pose.copy(zoom = pose.zoom * bounce.coerceAtLeast(0.05f), alpha = pose.alpha * minOf(1f, p * 4))
            }
            else -> faded.copy(zoom = pose.zoom * (1 - (0.2f + 0.8f * power) * (1 - eased)).coerceAtLeast(0.05f))
        }
    }
}

/** Positions that move in a straight line from one keyframe to the next (x and y of the keys). */
object Follow {
    fun between(keys: List<Keyframe>, time: Long): Pair<Float, Float> {
        if (keys.isEmpty()) return 0f to 0f
        if (time <= keys.first().timeMs) return keys.first().x to keys.first().y
        val next = keys.indexOfFirst { it.timeMs >= time }
        if (next < 0) return keys.last().x to keys.last().y
        val a = keys[next - 1]
        val b = keys[next]
        val t = (time - a.timeMs).toFloat() / (b.timeMs - a.timeMs).coerceAtLeast(1)
        return (a.x + (b.x - a.x) * t) to (a.y + (b.y - a.y) * t)
    }
}

/** Looping motions of a text. Preview and export both use this. */
object TextMotion {
    val names = listOf("بدون", "تایپ", "ضربان", "موج", "لرزش", "چشمک")

    /** The part of the text that is visible; the typing motion shows it letter by letter. */
    fun shown(layer: TextLayer, time: Long): String {
        if (layer.motion != 1) return layer.content
        val count = ((time - layer.atMs) / 1000f * (3 + layer.motionSpeed * 20)).toInt() + 1
        return layer.content.take(count.coerceAtLeast(1))
    }

    fun apply(layer: TextLayer, time: Long, pose: Pose): Pose {
        if (layer.motion < 2) return pose
        val t = (time - layer.atMs) / 1000f * (1 + layer.motionSpeed * 5) * 2 * PI.toFloat()
        val power = layer.motionPower
        return when (layer.motion) {
            2 -> pose.copy(zoom = pose.zoom * (1 + power * 0.25f * (0.5f + 0.5f * sin(t))))
            3 -> pose.copy(y = pose.y + sin(t) * power * 0.03f)
            4 -> pose.copy(
                x = pose.x + sin(t * 7) * power * 0.012f,
                y = pose.y + kotlin.math.cos(t * 9 + 1) * power * 0.012f
            )
            else -> pose.copy(alpha = pose.alpha * (0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2))))
        }
    }
}

/** Speed ramps inside a piece of video. Every curve has an average of 1, so the length stays the same. */
object Velocity {
    val names = listOf("بدون", "آرام-سریع", "سریع-آرام", "شروع آرام", "پایان آرام", "ضربه‌ای")
    private val cache = HashMap<Int, FloatArray>()

    fun profile(kind: Int): FloatArray = cache.getOrPut(kind) {
        val raw = FloatArray(16) { i ->
            val t = (i + 0.5f) / 16
            val s = sin(PI.toFloat() * t)
            when (kind) {
                1 -> 0.3f + 2.8f * s * s
                2 -> 3.1f - 2.8f * s * s
                3 -> 0.3f + 2.8f * t
                4 -> 3.1f - 2.8f * t
                5 -> if (i % 4 < 2) 0.3f else 2.2f
                else -> 1f
            }
        }
        val mean = raw.average().toFloat()
        FloatArray(16) { raw[it] / mean }
    }
}

/** A quick swipe that joins a clip to the one before it. */
object Transitions {
    val names = listOf(
        "بدون", "کشیدن به بالا", "کشیدن به پایین", "کشیدن به چپ", "کشیدن به راست",
        "بلور سوایپ", "لرزش", "چرخش", "گلیچ"
    )
    /** Movement of the old picture, as fractions of the frame (y grows downwards). */
    fun direction(kind: Int): Pair<Float, Float> = when (kind) {
        1 -> 0f to -1f
        2 -> 0f to 1f
        3 -> -1f to 0f
        4 -> 1f to 0f
        5 -> -1f to 0f
        else -> 0f to 0f
    }

    /** 0..1 while the swipe runs, null otherwise. sinceCut is measured from the start of the new clip. */
    fun progress(clip: Clip, sinceCut: Long): Float? {
        val length = minOf(clip.transitionMs.toLong(), clip.lengthMs)
        if (clip.transition == 0 || sinceCut < 0 || sinceCut >= length) return null
        val p = sinceCut.toFloat() / length
        val sharp = 1 + clip.transitionPower * 3
        return if (p < 0.5f) 0.5f * (2 * p).pow(sharp) else 1 - 0.5f * (2 - 2 * p).pow(sharp)
    }

    /** The final picture of a clip, exactly as it looks in the frame. */
    fun lastFrame(context: Context, clip: Clip, width: Int, height: Int, gray: Float): Bitmap {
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
        if (gray > 0) paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1 - gray) })
        canvas.translate(width * (0.5f + key.x), height * (0.5f + key.y))
        canvas.rotate(key.angle)
        canvas.scale(key.zoom, key.zoom)
        canvas.rotate(clip.rotation.toFloat())
        canvas.scale(fit, fit)
        canvas.drawBitmap(frame, -frame.width / 2f, -frame.height / 2f, paint)
        return result
    }
}
