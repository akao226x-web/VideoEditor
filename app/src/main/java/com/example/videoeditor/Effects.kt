package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.media.MediaMetadataRetriever
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/** Where a text or overlay is drawn at one moment. */
data class Pose(
    val x: Float, val y: Float, val zoom: Float, val alpha: Float = 1f,
    /** Clockwise degrees. */
    val rotation: Float = 0f,
    /** Extra width compared with the height (1 is none). */
    val stretch: Float = 1f
)

/** Entrance and exit animations of texts. Preview and export both use this. */
object Animations {
    private val more = listOf(
        "چرخش", "زوم شدید", "ورق‌خوردن", "فنری", "کشیده", "سقوط", "لغزش‌چرخان", "تاب‌خوردن", "لرزش", "چشمک",
        "گلیچ", "گلیچ و کلمه‌به‌کلمه"
    )
    val inNames = listOf("بدون", "محو", "از پایین", "از بالا", "از چپ", "از راست", "بزرگ‌شدن", "پرش") + more
    val outNames = listOf("بدون", "محو", "به پایین", "به بالا", "به چپ", "به راست", "کوچک‌شدن", "پرش") + more
    /** The animations as shown on the animation page, grouped by kind. */
    val categories = listOf(
        "بدون" to listOf(0), "محو" to listOf(1), "حرکت" to listOf(2, 3, 4, 5, 14),
        "مقیاس" to listOf(6, 7, 9, 11), "چرخش" to listOf(8, 15),
        "کشش و ورق" to listOf(10, 12), "فیزیکی و جلوه" to listOf(13, 16, 17), "گلیچ" to listOf(18, 19)
    )
    /** The position set by the user, without any animation. */
    fun rest(item: Timed, time: Long): Pose {
        if (item.follow.isNotEmpty()) {
            val spot = Follow.between(item.follow, time)
            return Pose(spot.first + item.followDx, spot.second + item.followDy, 1f)
        }
        val key = item.keyAt(time)
        return when {
            key != null -> Pose(key.x, key.y, key.zoom, key.alpha)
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
            8 -> faded.copy(
                rotation = pose.rotation - (1 - eased) * (180f + 540f * power),
                zoom = pose.zoom * (0.3f + 0.7f * eased)
            )
            9 -> pose.copy(zoom = pose.zoom * (1 + (1 - eased) * (1.5f + 3f * power)), alpha = pose.alpha * eased)
            10 -> pose.copy(stretch = eased.coerceAtLeast(0.02f), alpha = pose.alpha * minOf(1f, p * 3))
            11 -> {
                val spring = 1 - exp(-6f * p) * cos(14f * p * (0.6f + power))
                pose.copy(zoom = pose.zoom * spring.coerceAtLeast(0.02f), alpha = pose.alpha * minOf(1f, p * 6))
            }
            12 -> faded.copy(stretch = 1 + (1 - eased) * (2f + 4f * power))
            13 -> pose.copy(
                y = pose.y - (1 - bounceOut(p)) * (0.25f + 0.4f * power), alpha = pose.alpha * minOf(1f, p * 6)
            )
            14 -> faded.copy(x = pose.x - away * 2f, rotation = pose.rotation - (1 - eased) * 25f)
            15 -> pose.copy(
                rotation = pose.rotation + (1 - p) * (30f + 60f * power) * cos(p * 12f),
                alpha = pose.alpha * minOf(1f, p * 4)
            )
            16 -> pose.copy(
                x = pose.x + sin(p * 60f) * (1 - p) * (0.01f + 0.05f * power), alpha = pose.alpha * minOf(1f, p * 5)
            )
            18, 19 -> glitch(pose, p, power)
            17 -> {
                val step = (p * 16).toInt()
                val blink = if (p > 0.85f) 1f else if (step % 3 != 0) 0.1f + 0.9f * p else 0.05f
                pose.copy(alpha = pose.alpha * blink)
            }
            else -> faded.copy(zoom = pose.zoom * (1 - (0.2f + 0.8f * power) * (1 - eased)).coerceAtLeast(0.05f))
        }
    }

    /** Jumps sideways, stretches and flickers in steps, and settles as the progress reaches 1. */
    private fun glitch(pose: Pose, p: Float, power: Float): Pose {
        val frame = (p * 26).toInt()
        val random = kotlin.random.Random(frame * 7919 + 13)
        val strength = (1 - p) * (0.4f + power)
        val gone = random.nextFloat() < 0.32f * (1 - p) + (if (p < 0.12f) 0.35f else 0f)
        val sideways = (random.nextFloat() - 0.5f) * 0.16f * strength
        val up = (random.nextFloat() - 0.5f) * 0.03f * strength * (if (frame % 3 == 0) 1f else 0f)
        val wide = 1 + (random.nextFloat() - 0.3f) * 0.9f * strength * (if (frame % 2 == 0) 1f else 0.3f)
        val tilt = (random.nextFloat() - 0.5f) * 8f * strength
        return pose.copy(
            x = pose.x + sideways, y = pose.y + up, stretch = wide.coerceAtLeast(0.1f), rotation = pose.rotation + tilt,
            alpha = pose.alpha * (if (gone) 0f else 0.55f + 0.45f * p)
        )
    }

    private fun bounceOut(t: Float): Float {
        val n = 7.5625f
        val d = 2.75f
        return when {
            t < 1 / d -> n * t * t
            t < 2 / d -> (t - 1.5f / d).let { n * it * it + 0.75f }
            t < 2.5f / d -> (t - 2.25f / d).let { n * it * it + 0.9375f }
            else -> (t - 2.625f / d).let { n * it * it + 0.984375f }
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
    val names = listOf(
        "بدون", "تایپ", "ضربان", "موج", "لرزش", "چشمک",
        "تاب", "چرخان", "پرش", "لرزش زاویه", "قلب", "کشسان", "مدار", "فلاشر", "کلمه‌کلمه", "گلیچ"
    )

    /** The part of the text that is visible; the typing motions show it letter by letter or word by word. */
    fun shown(layer: TextLayer, time: Long): String {
        val typed = typed(layer, time)
        if (layer.animIn != 19 && layer.animOut != 19) return typed
        // The glitch animations that write the words one by one while the text comes and goes
        fun length(ms: Int) = minOf(ms.toLong(), (layer.endMs - layer.atMs) / 2).coerceAtLeast(1)
        var share = 1f
        if (layer.animIn == 19) share = minOf(share, ((time - layer.atMs).toFloat() / length(layer.inMs)).coerceIn(0f, 1f))
        if (layer.animOut == 19) share = minOf(share, ((layer.endMs - time).toFloat() / length(layer.outMs)).coerceIn(0f, 1f))
        if (share >= 1f) return typed
        val words = typed.split(" ")
        if (words.size > 1) return words.take(kotlin.math.ceil(words.size * share).toInt().coerceIn(1, words.size)).joinToString(" ")
        return typed.take(kotlin.math.ceil(typed.length * share).toInt().coerceIn(1, typed.length.coerceAtLeast(1)))
    }

    private fun typed(layer: TextLayer, time: Long): String {
        if (layer.motion == 14) {
            val words = layer.content.split(" ")
            val count = ((time - layer.atMs) / 1000f * (1 + layer.motionSpeed * 5)).toInt() + 1
            return words.take(count.coerceIn(1, words.size)).joinToString(" ")
        }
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
            5 -> pose.copy(alpha = pose.alpha * (0.35f + 0.65f * (0.5f + 0.5f * sin(t * 2))))
            6 -> pose.copy(rotation = pose.rotation + sin(t) * power * 18f)
            7 -> pose.copy(rotation = pose.rotation + (time - layer.atMs) / 1000f * (40f + 320f * layer.motionSpeed) * power)
            8 -> pose.copy(y = pose.y - kotlin.math.abs(sin(t * 0.5f)) * power * 0.08f)
            9 -> pose.copy(rotation = pose.rotation + sin(t * 3) * power * 8f)
            10 -> {
                val a = sin(t).coerceAtLeast(0f)
                val b = sin(t + 0.8f).coerceAtLeast(0f)
                val beat = (a * a * a * a * a * a * a * a + b * b * b * b * b * b * b * b) * 0.7f
                pose.copy(zoom = pose.zoom * (1 + power * 0.3f * beat))
            }
            11 -> pose.copy(
                stretch = 1 + sin(t) * power * 0.35f, zoom = pose.zoom * (1 - sin(t) * power * 0.12f)
            )
            12 -> pose.copy(x = pose.x + kotlin.math.cos(t * 0.5f) * power * 0.04f, y = pose.y + sin(t * 0.5f) * power * 0.04f)
            13 -> pose.copy(alpha = pose.alpha * (if (sin(t * 2) > 0f) 1f else 0.1f))
            15 -> {
                val random = kotlin.random.Random((time - layer.atMs) / 60)
                if (random.nextFloat() < 0.35f) pose.copy(
                    x = pose.x + (random.nextFloat() - 0.5f) * 0.05f * power,
                    alpha = pose.alpha * (if (random.nextFloat() < 0.3f) 0.3f else 1f)
                ) else pose
            }
            else -> pose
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
        "بلور سوایپ", "لرزش", "چرخش", "گلیچ",
        "محو", "زوم‌این", "زوم‌اوت", "فلش سفید", "چرخش‌محو", "پاپ", "ورق‌زدن", "مارپیچ", "مورب", "سیاه‌شدن",
        "وایپ چپ", "وایپ راست", "وایپ بالا", "وایپ پایین", "فلش و لرزش"
    )

    /** How both pictures of a cut look at one moment, for the cuts from kind 9 on. Rotation is clockwise degrees. */
    class Look(
        val newScaleX: Float = 1f, val newScaleY: Float = 1f, val newRotation: Float = 0f,
        val newDx: Float = 0f, val newDy: Float = 0f,
        val oldScaleX: Float = 1f, val oldScaleY: Float = 1f, val oldRotation: Float = 0f,
        val oldDx: Float = 0f, val oldDy: Float = 0f, val oldAlpha: Float = 1f,
        /** A black or white sheet over everything, 0..1. */
        val cover: Float = 0f, val coverWhite: Boolean = false
    )

    /** p is the progress of the cut (0 to 1). The old picture lies over the new one. */
    fun look(kind: Int, p: Float): Look {
        val back = p - 1
        return when (kind) {
            9 -> Look(oldAlpha = 1 - p)
            10 -> Look(
                newScaleX = 0.85f + 0.15f * p, newScaleY = 0.85f + 0.15f * p,
                oldScaleX = 1 + 1.6f * p, oldScaleY = 1 + 1.6f * p, oldAlpha = 1 - p
            )
            11 -> Look(
                newScaleX = 1.25f - 0.25f * p, newScaleY = 1.25f - 0.25f * p,
                oldScaleX = 1 - 0.5f * p, oldScaleY = 1 - 0.5f * p, oldAlpha = 1 - p
            )
            12, 18 -> Look(
                oldAlpha = if (p < 0.5f) 1f else 0f,
                cover = if (p < 0.5f) 2 * p else 2 - 2 * p, coverWhite = kind == 12
            )
            13 -> Look(
                newScaleX = 1 + 0.3f * (1 - p), newScaleY = 1 + 0.3f * (1 - p), newRotation = 20 * (1 - p),
                oldScaleX = 1 + 0.6f * p, oldScaleY = 1 + 0.6f * p, oldRotation = -30 * p, oldAlpha = 1 - p
            )
            14 -> {
                // The new picture pops in a little too big and settles
                val pop = (1 + 2.70158f * back * back * back + 1.70158f * back * back).coerceAtLeast(0.02f)
                Look(newScaleX = pop, newScaleY = pop, oldAlpha = (1 - p * 3f).coerceAtLeast(0f))
            }
            15 -> if (p < 0.5f) Look(newScaleX = 0.001f, oldScaleX = (1 - 2 * p).coerceAtLeast(0.001f))
            else Look(newScaleX = (2 * p - 1).coerceAtLeast(0.001f), oldAlpha = 0f)
            16 -> Look(
                oldScaleX = (1 - p).coerceAtLeast(0.01f), oldScaleY = (1 - p).coerceAtLeast(0.01f),
                oldRotation = 270 * p, oldAlpha = if (p >= 0.99f) 0f else 1f
            )
            17 -> Look(
                newDx = 0.25f * (1 - p), newDy = 0.25f * (1 - p),
                oldDx = -p, oldDy = -p, oldAlpha = 1 - 0.4f * p
            )
            // Wipe: the new picture comes in from one side and pushes the old one out
            19 -> Look(newDx = -(1 - p), oldDx = p)
            20 -> Look(newDx = 1 - p, oldDx = -p)
            21 -> Look(newDy = 1 - p, oldDy = -p)
            22 -> Look(newDy = -(1 - p), oldDy = p)
            // A shaking, zooming picture runs into a white flash, and the new one settles out of the shake
            23 -> {
                val flash = (1 - abs(2 * p - 1)).pow(0.7f)
                val shake = (1 - abs(2 * p - 1)) * 0.035f
                val sx = kotlin.math.sin(p * 95f) * shake
                val sy = kotlin.math.cos(p * 83f) * shake
                val grow = 1 + 0.3f * p
                val settle = 1 + 0.3f * (1 - p)
                Look(
                    newScaleX = settle, newScaleY = settle, newDx = sx, newDy = sy,
                    oldScaleX = grow, oldScaleY = grow, oldDx = sx, oldDy = sy,
                    oldAlpha = if (p < 0.5f) 1f else 0f, cover = flash, coverWhite = true
                )
            }
            else -> Look()
        }
    }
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
    fun lastFrame(context: Context, clip: Clip, width: Int, height: Int, gray: Float, fill: Boolean = false): Bitmap {
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawColor(Color.BLACK)
        val retriever = MediaMetadataRetriever()
        val frame = runCatching {
            retriever.setDataSource(context, clip.uri)
            val side = maxOf(width, height)
            // The very last moment of a video sometimes has no picture, so earlier ones are tried too
            var found: Bitmap? = null
            for (back in longArrayOf(60, 250, 700, 1500)) {
                found = Media.frame(retriever, maxOf(clip.startMs, clip.endMs - back), side, side)
                if (found != null) break
            }
            found
        }.getOrNull()
        runCatching { retriever.release() }
        if (frame == null) return result

        val turned = clip.rotation % 180 != 0
        val fitW = width.toFloat() / (if (turned) frame.height else frame.width)
        val fitH = height.toFloat() / (if (turned) frame.width else frame.height)
        val fit = if (fill) maxOf(fitW, fitH) else minOf(fitW, fitH)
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
