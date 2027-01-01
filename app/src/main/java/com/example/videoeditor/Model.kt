package com.example.videoeditor

import android.net.Uri

/**
 * The shape that stays visible, as x,y pairs on the canvas (0..1) where it was drawn, the colour of the
 * rest, and how far the subject has moved since then (x,y of the keys, in source time).
 */
data class Cutout(
    val points: List<Float>, val color: Int, val track: List<Keyframe>,
    /** When set, the person was cut out picture by picture (see Segmenter) instead of using the line. */
    val maskId: String? = null, val maskFrom: Long = 0, val maskTo: Long = 0
) {
    fun offsetAt(sourceMs: Long): Pair<Float, Float> = Follow.between(track, sourceMs)
}

/**
 * The speed of the movement from one keyframe to the next: a cubic Bezier from (0,0) to (1,1) with two handles.
 * The first handle sets how the movement starts, the second how it ends. A handle above 1 or below 0 makes
 * the movement overshoot. With hold the value stays until the next keyframe and then jumps.
 */
data class Ease(
    val x1: Float, val y1: Float, val x2: Float, val y2: Float, val hold: Boolean = false
) {
    private fun bezier(s: Float, a: Float, b: Float): Float {
        val u = 1 - s
        return 3 * u * u * s * a + 3 * u * s * s * b + s * s * s
    }

    /** Point of the curve for the parameter s (0..1) as x, y. */
    fun point(s: Float) = bezier(s, x1, x2) to bezier(s, y1, y2)

    val isLinear: Boolean get() = !hold && x1 == y1 && x2 == y2

    /** How far the movement has come (0..1, or beyond when it overshoots) after t (0..1) of the time. */
    fun at(t: Float): Float {
        if (hold) return if (t >= 1f) 1f else 0f
        if (t <= 0f) return 0f
        if (t >= 1f || isLinear) return t.coerceAtMost(1f)
        var low = 0f
        var high = 1f
        repeat(18) {
            val mid = (low + high) / 2
            if (bezier(mid, x1, x2) < t) low = mid else high = mid
        }
        return bezier((low + high) / 2, y1, y2)
    }

    companion object {
        val LINEAR = Ease(0f, 0f, 1f, 1f)
        val HOLD = Ease(0f, 0f, 1f, 1f, hold = true)

        /** Ready-made curves, in the order shown. */
        val PRESETS = listOf(
            "خطی" to LINEAR,
            "نرم" to Ease(0.42f, 0f, 0.58f, 1f),
            "شروع آهسته" to Ease(0.55f, 0f, 1f, 0.45f),
            "پایان آهسته" to Ease(0f, 0.55f, 0.45f, 1f),
            "سینمایی" to Ease(0.7f, 0f, 0.3f, 1f),
            "ناگهانی" to Ease(0.05f, 0.9f, 0.2f, 1f),
            "ضربه‌ای" to Ease(0.85f, 0f, 0.95f, 0.1f),
            "جهشی" to Ease(0.34f, 1.56f, 0.64f, 1f),
            "ثابت" to HOLD
        )
    }
}

/** The list with this key put in place of any key within near ms of it; a key that is replaced keeps its curve. */
fun List<Keyframe>.withKey(value: Keyframe, near: Long = 100): List<Keyframe> {
    val old = firstOrNull { kotlin.math.abs(it.timeMs - value.timeMs) <= near }
    val ease = if (value.ease == Ease.LINEAR && old != null) old.ease else value.ease
    return (filter { kotlin.math.abs(it.timeMs - value.timeMs) > near } + value.copy(ease = ease)).sortedBy { it.timeMs }
}

/**
 * The values at this moment: between two keys they follow the curve of the first one; before the first key
 * the first key's values hold, after the last one the last key's.
 */
fun between(keys: List<Keyframe>, time: Long): Keyframe? {
    if (keys.isEmpty()) return null
    if (time <= keys.first().timeMs) return keys.first()
    val next = keys.indexOfFirst { it.timeMs >= time }
    if (next < 0) return keys.last()
    val a = keys[next - 1]
    val b = keys[next]
    val t = (time - a.timeMs).toFloat() / (b.timeMs - a.timeMs).coerceAtLeast(1)
    val e = a.ease.at(t)
    return Keyframe(
        time, a.zoom + (b.zoom - a.zoom) * e, a.x + (b.x - a.x) * e, a.y + (b.y - a.y) * e,
        a.angle + (b.angle - a.angle) * e, a.ease, a.alpha + (b.alpha - a.alpha) * e
    ).copy(
        stretchX = a.stretchX + (b.stretchX - a.stretchX) * e,
        stretchY = a.stretchY + (b.stretchY - a.stretchY) * e,
        skew = a.skew + (b.skew - a.skew) * e
    )
}

/**
 * Value between keyframes whose zoom holds the value; it follows the curve of the key it leaves from.
 * Before the first key the first key's value holds, after the last one the last key's.
 */
fun ramp(keys: List<Keyframe>, time: Long, base: Float): Float = between(keys, time)?.zoom ?: base

/** timeMs is measured in the source video, so keyframes survive splitting a clip. */
data class Keyframe(
    val timeMs: Long,
    val zoom: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val angle: Float = 0f,
    /** The speed curve from this key to the next one. */
    val ease: Ease = Ease.LINEAR,
    /** 1 is fully seen, 0 is gone; a picture or text fades away (a video fades to black). */
    val alpha: Float = 1f,
    /** Stretch across and up and down: 1 is the normal picture. */
    val stretchX: Float = 1f,
    val stretchY: Float = 1f,
    /** Lean to the side, in degrees. */
    val skew: Float = 0f
)

data class Clip(
    val uri: Uri,
    val sourceDurationMs: Long,
    val width: Int,
    val height: Int,
    val startMs: Long = 0,
    val endMs: Long = sourceDurationMs,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val rotation: Int = 0,
    val gray: Boolean = false,
    val keyframes: List<Keyframe> = emptyList(),
    /** Position and zoom before the first keyframe. */
    val base: Keyframe = Keyframe(0),
    /** Swipe from the previous clip into this one, see Transitions. */
    val transition: Int = 0,
    val transitionMs: Int = 300,
    /** 0..1: how sharply the swipe accelerates. */
    val transitionPower: Float = 0.35f,
    /** Speed ramp inside the piece, see Velocity. The length of the piece does not change. */
    val velocity: Int = 0,
    /** Volume keyframes: timeMs is source time, zoom holds the volume. */
    val volumeKeys: List<Keyframe> = emptyList(),
    /** Everything outside this shape is painted over. */
    val cutout: Cutout? = null,
    val chroma: Chroma? = null,
    /** A picture on the main line; it lasts from startMs to endMs and has no sound. */
    val photo: Boolean = false,
    val adjust: Adjust? = null,
    /** 0..1: how strong the cut is (zoom, shake, flash, blur ...), see Transitions.Spec. */
    val transitionAmount: Float = 0.5f,
    /** Where the old picture goes: 0 left, 1 right, 2 up, 3 down. */
    val transitionDir: Int = 0
) {
    fun volumeAt(sourceMs: Long): Float = ramp(volumeKeys, sourceMs, volume)

    fun withVolumeKey(value: Float, sourceMs: Long) = copy(
        volumeKeys = volumeKeys.withKey(Keyframe(sourceMs, zoom = value))
    )

    fun withoutVolumeKey(sourceMs: Long) =
        copy(volumeKeys = volumeKeys.filter { kotlin.math.abs(it.timeMs - sourceMs) > 150 })


    /** Length on the timeline, after the speed change. */
    val lengthMs: Long get() = ((endMs - startMs) / speed).toLong()

    /** Before the first keyframe the starting values hold; after that the values follow the keys and their curves. */
    fun transformAt(sourceMs: Long): Keyframe {
        if (keyframes.isEmpty() || sourceMs + 20 < keyframes.first().timeMs) return base
        return between(keyframes, sourceMs) ?: base
    }

    val isTransformed: Boolean get() = keyframes.isNotEmpty() || base != Keyframe(0)

    /** Source time, counted from startMs, that has been played after localMs of the piece. */
    fun srcFromLocal(localMs: Long): Long {
        if (velocity == 0 || endMs <= startMs) return (localMs * speed).toLong()
        val prof = Velocity.profile(velocity)
        val f = (localMs.toFloat() / lengthMs.coerceAtLeast(1)).coerceIn(0f, 1f) * 16
        val i = f.toInt().coerceAtMost(15)
        var acc = 0f
        for (j in 0 until i) acc += prof[j]
        acc += prof[i] * (f - i)
        return (acc / 16f * (endMs - startMs)).toLong()
    }

    /** The other way round: how far into the piece a source time (from startMs) is reached. */
    fun localFromSrc(srcMs: Long): Long {
        if (velocity == 0 || endMs <= startMs) return (srcMs / speed).toLong()
        val prof = Velocity.profile(velocity)
        val target = (srcMs.toFloat() / (endMs - startMs)).coerceIn(0f, 1f) * 16
        var j = 0
        var acc = 0f
        while (j < 15 && acc + prof[j] < target) {
            acc += prof[j]
            j++
        }
        val frac = ((target - acc) / prof[j]).coerceIn(0f, 1f)
        return ((j + frac) / 16f * lengthMs).toLong()
    }

    /** Playback speed of the source at this moment of the piece. */
    fun speedAt(localMs: Long): Float {
        if (velocity == 0) return speed
        val i = (localMs.toFloat() / lengthMs.coerceAtLeast(1) * 16).toInt().coerceIn(0, 15)
        return Velocity.profile(velocity)[i] * speed
    }
}

/** Something that sits on the timeline from atMs to endMs. */
/** What the person set on one bar of the timeline: its name and colour, and whether it is locked, hidden or in a group. */
data class Meta(
    val name: String = "",
    /** 0 keeps the colour of its kind. */
    val color: Int = 0,
    val locked: Boolean = false,
    val hidden: Boolean = false,
    /** Bars with the same non-zero group move together. */
    val group: Long = 0,
    /** The row of the timeline the person put the bar on; -1 lets the timeline choose. */
    val lane: Int = -1
)

sealed interface Timed {
    val id: Long
    val atMs: Long
    val endMs: Long
    /** Where playback starts inside the source file. */
    val fromMs: Long
    /** Length of the source file, or Long.MAX_VALUE for text and pictures. */
    val limitMs: Long

    fun retimed(at: Long, end: Long, from: Long, newId: Long = id): Timed

    /** Keyframes. For a song, zoom holds the volume. */
    val keys: List<Keyframe>

    /** A layer that follows a subject: the subject's place on the canvas over time, and the layer's offset from it. */
    val follow: List<Keyframe> get() = emptyList()
    val followDx: Float get() = 0f
    val followDy: Float get() = 0f

    fun withKeys(keys: List<Keyframe>): Timed

    val meta: Meta
    fun withMeta(meta: Meta): Timed

    fun visibleAt(time: Long) = time >= atMs && time < endMs

    /** Source seconds played per second of the timeline (a video that was sped up has more than 1). */
    val rate: Float get() = 1f

    /** The keyframe time that belongs to a moment on the timeline. */
    fun localTime(time: Long) = fromMs + time - atMs

    /** The moment on the timeline of a keyframe time. */
    fun timeOfLocal(local: Long): Long = atMs + ((local - fromMs) / rate).toLong()

    fun keyAt(time: Long): Keyframe? {
        val local = localTime(time)
        if (keys.isEmpty() || local + 20 < keys.first().timeMs) return null
        return between(keys, local)
    }

    /** Adds or replaces the keyframe at this moment. */
    fun keyed(value: Keyframe, time: Long): Timed = withKeys(keys.withKey(value.copy(timeMs = localTime(time))))
}

data class Sound(
    override val id: Long,
    val uri: Uri,
    override val limitMs: Long,
    override val atMs: Long,
    override val endMs: Long,
    override val fromMs: Long = 0,
    val volume: Float = 0.8f,
    override val keys: List<Keyframe> = emptyList(),
    override val meta: Meta = Meta(),
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    /** Beats found in the song, as times in the song (ms). */
    val beats: List<Long> = emptyList()
) : Timed {
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
    override fun withMeta(meta: Meta) = copy(meta = meta)
    fun volumeAt(time: Long): Float = ramp(keys, localTime(time), volume)

    /** 0 to 1: the fade in at the start and the fade out at the end of the bar. */
    fun fadeAt(time: Long): Float {
        var f = 1f
        if (fadeInMs > 0) f = minOf(f, ((time - atMs) / fadeInMs.toFloat()).coerceIn(0f, 1f))
        if (fadeOutMs > 0) f = minOf(f, ((endMs - time) / fadeOutMs.toFloat()).coerceIn(0f, 1f))
        return f
    }

    /** What the song really plays at a moment: its volume with the fades. */
    fun gainAt(time: Long): Float = volumeAt(time) * fadeAt(time)
    override fun retimed(at: Long, end: Long, from: Long, newId: Long) =
        copy(id = newId, atMs = at, endMs = end, fromMs = from)
}

/** x and y are the centre of the text as a fraction of the frame; size is in output pixels. */
data class TextLayer(
    val content: String,
    override val id: Long,
    override val atMs: Long,
    override val endMs: Long,
    val color: Int = -1,
    val background: Int = 0x99000000.toInt(),
    val x: Float = 0.5f,
    val y: Float = 0.82f,
    val size: Float = 56f,
    val font: Int = 0,
    val stroke: Int = 0,
    val glow: Boolean = false,
    val animIn: Int = 0,
    val animOut: Int = 0,
    override val fromMs: Long = 0,
    override val keys: List<Keyframe> = emptyList(),
    val inMs: Int = 500,
    val inPower: Float = 0.4f,
    val outMs: Int = 500,
    val outPower: Float = 0.4f,
    /** Looping text motion, see TextMotion. */
    val motion: Int = 0,
    val motionPower: Float = 0.5f,
    val motionSpeed: Float = 0.5f,
    /** Border thickness as a fraction of the text size. */
    val strokeWidth: Float = 0.14f,
    /** Shadow colour (0 is off), blur and offset as fractions of the text size. */
    val shadow: Int = 0,
    val shadowBlur: Float = 0.3f,
    val shadowX: Float = 0.05f,
    val shadowY: Float = 0.08f,
    /** Space between the text and the edge of its background, and how round the corners are. */
    val bgPadding: Float = 0.3f,
    val bgRadius: Float = 0.3f,
    override val follow: List<Keyframe> = emptyList(),
    override val followDx: Float = 0f,
    override val followDy: Float = 0f,
    override val meta: Meta = Meta(),
    /** One of the looks drawn by TextStyles (1 and up); 0 uses the colour, border, shadow and background settings. */
    val style: Int = 0,
    /** Thickness of the letters from 100 to 900 for fonts that can change it; 0 keeps the usual one. */
    val weight: Int = 0,
    /** Distance between lines as a multiple of the usual one. */
    val lineGap: Float = 1f,
    /** 0 left, 1 centre, 2 right. */
    val align: Int = 1
) : Timed {
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
    override fun withMeta(meta: Meta) = copy(meta = meta)
    override val limitMs: Long get() = Long.MAX_VALUE
    override fun retimed(at: Long, end: Long, from: Long, newId: Long) =
        copy(id = newId, atMs = at, endMs = end, fromMs = from)
}

/** A picture or video on top of the main video. scale is its width as a fraction of the frame. */
data class Overlay(
    override val id: Long,
    val uri: Uri,
    val isVideo: Boolean,
    val hasSound: Boolean,
    val width: Int,
    val height: Int,
    override val limitMs: Long,
    override val atMs: Long,
    override val endMs: Long,
    override val fromMs: Long = 0,
    val x: Float = 0.5f,
    val y: Float = 0.4f,
    val scale: Float = 0.5f,
    val volume: Float = 1f,
    override val keys: List<Keyframe> = emptyList(),
    /** Volume keyframes of a video with sound: timeMs like keys, zoom holds the volume. */
    val volumeKeys: List<Keyframe> = emptyList(),
    override val follow: List<Keyframe> = emptyList(),
    override val followDx: Float = 0f,
    override val followDy: Float = 0f,
    override val meta: Meta = Meta(),
    val chroma: Chroma? = null,
    /** Playback speed of a video that came from the main line. */
    val speed: Float = 1f,
    /** Kept only so that the speed ramp comes back when the video returns to the main line. */
    val velocity: Int = 0,
    /** Kept so that the background removal comes back when the video returns to the main line. */
    val cutout: Cutout? = null,
    val adjust: Adjust? = null
) : Timed {
    override val rate: Float get() = speed
    override fun localTime(time: Long) = fromMs + ((time - atMs) * speed).toLong()
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
    override fun withMeta(meta: Meta) = copy(meta = meta)
    fun volumeAt(time: Long): Float = ramp(volumeKeys, localTime(time), volume)

    fun withVolumeKey(value: Float, time: Long): Overlay {
        val local = localTime(time)
        return copy(volumeKeys = volumeKeys.withKey(Keyframe(local, zoom = value)))
    }

    fun withoutVolumeKey(time: Long): Overlay {
        val local = localTime(time)
        return copy(volumeKeys = volumeKeys.filter { kotlin.math.abs(it.timeMs - local) > 150 })
    }
    override fun retimed(at: Long, end: Long, from: Long, newId: Long) =
        copy(id = newId, atMs = at, endMs = end, fromMs = from)
}

/** A picture effect on the video for a stretch of time. kind is one of the FX_ constants. */
data class Fx(
    override val id: Long,
    val kind: Int,
    override val atMs: Long,
    override val endMs: Long,
    val intensity: Float = 0.6f,
    val speed: Float = 0.5f,
    override val fromMs: Long = 0,
    /** Keyframes: zoom holds the intensity. */
    override val keys: List<Keyframe> = emptyList(),
    override val meta: Meta = Meta(),
    /** A colour (aura, edge glow, rays) or, for tiles, 1 for the mirrored look. */
    val option: Int = 0,
    /** Size of the particles, 0..1. */
    val size: Float = 0.5f
) : Timed {
    override val limitMs: Long get() = Long.MAX_VALUE
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
    override fun withMeta(meta: Meta) = copy(meta = meta)
    fun intensityAt(time: Long): Float = ramp(keys, localTime(time), intensity)
    override fun retimed(at: Long, end: Long, from: Long, newId: Long) =
        copy(id = newId, atMs = at, endMs = end, fromMs = from)
}

data class Project(
    val clips: List<Clip> = emptyList(),
    val sounds: List<Sound> = emptyList(),
    val texts: List<TextLayer> = emptyList(),
    val overlays: List<Overlay> = emptyList(),
    val effects: List<Fx> = emptyList(),
    /** 0 keeps the size of the first video; otherwise an entry of ASPECTS. */
    val aspect: Int = 0,
    /** True: the video fills the frame (the edges are cut); false: all of it is shown, with black bars. */
    val fill: Boolean = true,
    /** Areas with effects that follow the picture; saved with the project. */
    val masks: List<TrackedMask> = emptyList(),
    /** The virtual camera over the whole picture: zoom, where it looks (x, y) and its roll; key times are project times. */
    val camera: List<Keyframe> = emptyList()
) {
    val videoMs: Long get() = clips.sumOf { it.lengthMs }

    val items: List<Timed> get() = sounds + texts + overlays + effects

    /** The project as it is shown and exported: hidden bars are left out. */
    fun withoutHidden(): Project = copy(
        sounds = sounds.filter { !it.meta.hidden }, texts = texts.filter { !it.meta.hidden },
        overlays = overlays.filter { !it.meta.hidden }, effects = effects.filter { !it.meta.hidden }
    )

    /** The whole result: songs and layers may run past the end of the main video. */
    val lengthMs: Long
        get() = if (clips.isEmpty()) 0 else maxOf(videoMs, items.filter { it !is Fx }.maxOfOrNull { it.endMs } ?: 0)

    fun find(id: Long): Timed? = items.find { it.id == id }

    fun replace(item: Timed): Project = when (item) {
        is Sound -> copy(sounds = sounds.map { if (it.id == item.id) item else it })
        is TextLayer -> copy(texts = texts.map { if (it.id == item.id) item else it })
        is Overlay -> copy(overlays = overlays.map { if (it.id == item.id) item else it })
        is Fx -> copy(effects = effects.map { if (it.id == item.id) item else it })
    }

    fun add(item: Timed): Project = when (item) {
        is Sound -> copy(sounds = sounds + item)
        is TextLayer -> copy(texts = texts + item)
        is Overlay -> copy(overlays = overlays + item)
        is Fx -> copy(effects = effects + item)
    }

    fun remove(id: Long): Project = copy(
        sounds = sounds.filter { it.id != id },
        texts = texts.filter { it.id != id },
        overlays = overlays.filter { it.id != id },
        effects = effects.filter { it.id != id }
    )

    fun startOf(index: Int): Long = clips.take(index).sumOf { it.lengthMs }

    fun indexAt(timeMs: Long): Int {
        var end = 0L
        clips.forEachIndexed { i, clip ->
            end += clip.lengthMs
            if (timeMs < end) return i
        }
        return clips.lastIndex
    }

    /** Output size, taken from the first clip with its short side set to 720. */
    fun canvasSize(shortSide: Int = 720): Pair<Int, Int> {
        ASPECTS.getOrNull(aspect - 1)?.let { (a, b) ->
            val w = if (a >= b) shortSide * a / b else shortSide
            val h = if (a >= b) shortSide else shortSide * b / a
            return w / 2 * 2 to h / 2 * 2
        }
        val first = clips.firstOrNull() ?: return 1280 to 720
        val turned = first.rotation % 180 != 0
        val w = if (turned) first.height else first.width
        val h = if (turned) first.width else first.height
        val scale = shortSide.toFloat() / minOf(w, h)
        return (w * scale / 2).toInt() * 2 to (h * scale / 2).toInt() * 2
    }
}

val ASPECTS = listOf(9 to 16, 16 to 9, 1 to 1, 4 to 5, 3 to 4)
val ASPECT_NAMES = listOf("اصلی", "9:16", "16:9", "1:1", "4:5", "3:4")

private var lastId = 0L

fun newId(): Long {
    lastId = maxOf(lastId + 1, System.currentTimeMillis())
    return lastId
}
