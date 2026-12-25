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
    // Read by the export thread and the UI thread at once, so the cache is a concurrent map
    private val cache = java.util.concurrent.ConcurrentHashMap<Int, FloatArray>()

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

/** The cuts that join a clip to the one before it. Every cut is one entry of [specs]. */
object Transitions {
    class Spec(
        val id: Int, val name: String, val category: String,
        /** The cut has a direction the person can choose. */
        val direction: Boolean = false,
        /** A shader treats the picture in the export (blur, colour split, glitch ...). */
        val shader: Boolean = false
    )

    val categories = listOf("پایه", "دوربین", "فلش", "گلیچ", "تاری", "انیمه و سینمایی")

    val specs = listOf(
        Spec(101, "محو تدریجی", "پایه"),
        Spec(102, "زوم‌این", "پایه"),
        Spec(103, "اسلاید", "پایه", direction = true),
        Spec(104, "هل‌دادن", "پایه", direction = true),
        Spec(105, "ویپ‌پن", "دوربین", direction = true, shader = true),
        Spec(106, "لرزش دوربین", "دوربین"),
        Spec(121, "زوم و لرزش", "دوربین", shader = true),
        Spec(122, "لرزش ضربه‌ای", "دوربین", shader = true),
        Spec(107, "چرخش و زوم", "دوربین", direction = true, shader = true),
        Spec(108, "زوم ضربه‌ای", "دوربین", shader = true),
        Spec(109, "فلش سفید", "فلش"),
        Spec(110, "فلش RGB", "فلش", direction = true, shader = true),
        Spec(111, "فلش و لرزش", "فلش"),
        Spec(112, "گلیچ دیجیتال", "گلیچ", shader = true),
        Spec(113, "جدایی RGB", "گلیچ", direction = true, shader = true),
        Spec(114, "گلیچ پیکسلی", "گلیچ", shader = true),
        Spec(115, "زوم گلیچ", "گلیچ", shader = true),
        Spec(116, "زوم بلور", "تاری", shader = true),
        Spec(117, "بلور شعاعی", "تاری", direction = true, shader = true),
        Spec(118, "فلش مانگا", "انیمه و سینمایی", shader = true),
        Spec(119, "خطوط سرعت", "انیمه و سینمایی", shader = true),
        Spec(120, "انفجار انرژی", "انیمه و سینمایی", shader = true)
    )

    fun spec(id: Int): Spec? = specs.find { it.id == id }

    /** The cuts of the old versions (1..23) and the new cut with a direction that replaces each. */
    fun migrate(old: Int): Pair<Int, Int> = when (old) {
        1 -> 103 to 2
        2 -> 103 to 3
        3 -> 103 to 0
        4 -> 103 to 1
        5 -> 105 to 0
        6 -> 106 to 0
        7, 13, 16 -> 107 to 0
        8 -> 112 to 0
        9, 18 -> 101 to 0
        10 -> 102 to 0
        11, 14 -> 108 to 0
        12 -> 109 to 0
        15, 17 -> 104 to 0
        19 -> 104 to 1
        20 -> 104 to 0
        21 -> 104 to 2
        22 -> 104 to 3
        23 -> 111 to 0
        else -> 101 to 0
    }

    /**
     * How both pictures of a cut look at one moment. Rotation is clockwise degrees, moves are fractions of the frame.
     * The last fields are for the export shader; the preview shows the picture moves and the flash only.
     */
    class Look(
        val newScaleX: Float = 1f, val newScaleY: Float = 1f, val newRotation: Float = 0f,
        val newDx: Float = 0f, val newDy: Float = 0f,
        val oldScaleX: Float = 1f, val oldScaleY: Float = 1f, val oldRotation: Float = 0f,
        val oldDx: Float = 0f, val oldDy: Float = 0f, val oldAlpha: Float = 1f,
        /** A black or white sheet over everything, 0..1. */
        val cover: Float = 0f, val coverWhite: Boolean = false,
        val blur: Float = 0f, val spin: Float = 0f, val streak: Float = 0f, val rgb: Float = 0f,
        val glitch: Float = 0f, val pixel: Float = 0f, val manga: Float = 0f, val lines: Float = 0f,
        val burst: Float = -1f, val seed: Float = 0f, val dirX: Float = -1f, val dirY: Float = 0f
    )

    fun look(clip: Clip, p: Float) = look(clip.transition, p, clip.transitionAmount, clip.transitionDir)

    private fun noise(step: Int, salt: Int): Float {
        val v = kotlin.math.sin((step * 91.7 + salt * 13.3)) * 437.5
        return (v - kotlin.math.floor(v)).toFloat() - 0.5f
    }

    /** p is the progress of the cut (0 to 1). The old picture lies over the new one. amount 0..1 (0.5 is the usual), dir see Clip. */
    fun look(kind: Int, p: Float, amount: Float = 0.5f, dir: Int = 0): Look {
        val amt = amount * 2f
        val ux = when (dir) { 0 -> -1f; 1 -> 1f; else -> 0f }
        val uy = when (dir) { 2 -> -1f; 3 -> 1f; else -> 0f }
        val sign = if (ux + uy >= 0) 1f else -1f
        val bump = 1f - abs(2 * p - 1)
        return when (kind) {
            101 -> Look(oldAlpha = 1 - p)
            102 -> Look(
                newScaleX = 1 + 0.5f * amt * (1 - p), newScaleY = 1 + 0.5f * amt * (1 - p),
                oldScaleX = 1 + 1.5f * amt * p, oldScaleY = 1 + 1.5f * amt * p, oldAlpha = (1 - 1.3f * p).coerceAtLeast(0f)
            )
            // The old picture slides off while the new one drifts in more slowly beneath it
            103 -> Look(newDx = -ux * 0.3f * (1 - p), newDy = -uy * 0.3f * (1 - p), oldDx = ux * p, oldDy = uy * p)
            // The new picture pushes the old one out, both move the whole way
            104 -> Look(newDx = -ux * (1 - p), newDy = -uy * (1 - p), oldDx = ux * p, oldDy = uy * p)
            105 -> Look(
                newDx = -ux * (1 - p), newDy = -uy * (1 - p), oldDx = ux * p, oldDy = uy * p,
                streak = bump * 0.12f * amt, dirX = if (ux == 0f && uy == 0f) 1f else ux, dirY = uy
            )
            106 -> {
                val shake = (1 - p) * (1 - p) * 0.05f * amt
                val grow = 1 + 0.08f * amt * (1 - p)
                val sx = kotlin.math.sin(p * 120f) * shake
                val sy = kotlin.math.cos(p * 97f) * shake
                Look(
                    newScaleX = grow, newScaleY = grow, newDx = sx, newDy = sy,
                    oldScaleX = grow, oldScaleY = grow, oldDx = sx, oldDy = sy, oldAlpha = if (p < 0.25f) 1f else 0f
                )
            }
            107 -> Look(
                newScaleX = 1 + 0.6f * (1 - p), newScaleY = 1 + 0.6f * (1 - p), newRotation = -120f * (1 - p) * sign * amt / 1.0f,
                oldScaleX = 1 + 1.4f * amt * p, oldScaleY = 1 + 1.4f * amt * p, oldRotation = 180f * p * sign * amt,
                oldAlpha = (1 - p).coerceAtLeast(0f), spin = 0.25f * bump
            )
            108 -> if (p < 0.55f) {
                val t = p / 0.55f
                val s = 1 + 1.2f * amt * t * t * t
                Look(oldScaleX = s, oldScaleY = s, blur = 0.12f * amt * t * t)
            } else {
                val t = (p - 0.55f) / 0.45f
                val s = 1 + 0.35f * amt * (1 - t) * (1 - t) * (1 - t)
                Look(newScaleX = s, newScaleY = s, oldAlpha = 0f, blur = 0.08f * amt * (1 - t))
            }
            109 -> Look(
                oldAlpha = if (p < 0.5f) 1f else 0f,
                cover = (bump * (0.6f + 0.8f * amount)).coerceAtMost(1f), coverWhite = true
            )
            110 -> Look(
                oldAlpha = if (p < 0.5f) 1f else 0f, cover = bump * 0.6f, coverWhite = true,
                rgb = bump * 0.07f * amt, dirX = if (ux == 0f && uy == 0f) 1f else ux, dirY = uy
            )
            111 -> {
                val shake = bump * 0.035f * amt
                val sx = kotlin.math.sin(p * 95f) * shake
                val sy = kotlin.math.cos(p * 83f) * shake
                val grow = 1 + 0.3f * amt * p
                val settle = 1 + 0.3f * amt * (1 - p)
                Look(
                    newScaleX = settle, newScaleY = settle, newDx = sx, newDy = sy,
                    oldScaleX = grow, oldScaleY = grow, oldDx = sx, oldDy = sy,
                    oldAlpha = if (p < 0.5f) 1f else 0f, cover = bump.pow(0.7f), coverWhite = true
                )
            }
            112 -> Look(
                oldAlpha = if (p < 0.55f) 1f else 0f, glitch = (bump * (0.5f + 0.5f * amt)).coerceAtMost(1.5f),
                seed = (p * 14).toInt().toFloat(), newDx = noise((p * 14).toInt(), 1) * 0.04f * bump
            )
            113 -> Look(
                oldAlpha = 1 - p, rgb = bump * 0.07f * amt, dirX = if (ux == 0f && uy == 0f) 1f else ux, dirY = uy
            )
            114 -> Look(
                oldAlpha = if (p < 0.5f) 1f else 0f, pixel = bump * amt, glitch = 0.3f * bump,
                seed = (p * 10).toInt().toFloat()
            )
            115 -> {
                val step = (p * 14).toInt()
                val jx = noise(step, 3) * 0.05f * bump * amt
                val jy = noise(step, 7) * 0.03f * bump * amt
                Look(
                    newScaleX = 1 + 0.4f * (1 - p), newScaleY = 1 + 0.4f * (1 - p), newDx = jx, newDy = jy,
                    oldScaleX = 1 + 0.5f * p, oldScaleY = 1 + 0.5f * p, oldDx = jx, oldDy = jy,
                    oldAlpha = if (p < 0.5f) 1f else 0f, glitch = bump, rgb = 0.04f * bump * amt,
                    blur = 0.1f * bump, seed = step.toFloat()
                )
            }
            116 -> Look(
                newScaleX = 1 + 0.5f * (1 - p), newScaleY = 1 + 0.5f * (1 - p),
                oldScaleX = 1 + 0.8f * p, oldScaleY = 1 + 0.8f * p, oldAlpha = 1 - p, blur = bump * 0.35f * amt
            )
            117 -> Look(
                newRotation = -30f * (1 - p) * sign, oldRotation = 30f * p * sign, oldAlpha = 1 - p,
                spin = bump * 0.5f * amt
            )
            118 -> Look(
                oldAlpha = if (p < 0.5f) 1f else 0f, manga = bump.coerceAtMost(1f),
                cover = (((bump - 0.7f) / 0.3f).coerceAtLeast(0f) * amt * 0.5f).coerceAtMost(1f), coverWhite = true,
                newScaleX = 1 + 0.1f * (1 - p), newScaleY = 1 + 0.1f * (1 - p)
            )
            119 -> Look(
                oldAlpha = if (p < 0.5f) 1f else 0f, lines = (bump * (0.6f + 0.4f * amt)).coerceAtMost(1f),
                newScaleX = 1 + 0.2f * (1 - p), newScaleY = 1 + 0.2f * (1 - p),
                oldScaleX = 1 + 0.3f * p, oldScaleY = 1 + 0.3f * p, seed = (p * 18).toInt().toFloat()
            )
            120 -> {
                val flash = (1 - abs(p - 0.3f) / 0.3f).coerceAtLeast(0f)
                val shake = flash * 0.015f * amt
                Look(
                    oldAlpha = if (p < 0.35f) 1f else 0f, cover = flash * 0.7f, coverWhite = true,
                    burst = p, seed = (p * 12).toInt().toFloat(),
                    newDx = kotlin.math.sin(p * 80f) * shake, newDy = kotlin.math.cos(p * 70f) * shake,
                    newScaleX = 1 + 0.15f * amt * (1 - p), newScaleY = 1 + 0.15f * amt * (1 - p)
                )
            }
            // The picture pulses in and out several times while the camera shakes
            121 -> {
                val pulse = abs(kotlin.math.sin(p * 3.14159f * 3f))
                val s = 1 + 0.25f * amt * pulse
                val shake = bump * 0.02f * amt
                val sx = kotlin.math.sin(p * 140f) * shake
                val sy = kotlin.math.cos(p * 110f) * shake
                Look(
                    newScaleX = s, newScaleY = s, newDx = sx, newDy = sy,
                    oldScaleX = s, oldScaleY = s, oldDx = sx, oldDy = sy,
                    oldAlpha = if (p < 0.5f) 1f else 0f, blur = pulse * 0.1f * amt
                )
            }
            // A hard hit at the join: the shake is strongest at once and dies away quickly
            122 -> {
                val decay = kotlin.math.exp(-p * 6f)
                val shake = decay * 0.07f * amt
                val sx = kotlin.math.sin(p * 150f) * shake
                val sy = kotlin.math.cos(p * 130f) * shake
                val s = 1 + 0.12f * amt * decay
                Look(
                    newScaleX = s, newScaleY = s, newDx = sx, newDy = sy,
                    oldScaleX = s, oldScaleY = s, oldDx = sx, oldDy = sy,
                    oldAlpha = if (p < 0.08f) 1f else 0f,
                    cover = (1 - p * 8f).coerceAtLeast(0f) * 0.5f, coverWhite = true, blur = decay * 0.1f * amt
                )
            }
            else -> Look()
        }
    }

    /** Kept for the old drawing code; the new cuts move through [look]. */
    fun direction(kind: Int): Pair<Float, Float> = 0f to 0f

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
