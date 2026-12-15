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
 * Value between keyframes whose zoom holds the value: it moves in a straight line from one key to the next.
 * Before the first key the first key's value holds, after the last one the last key's.
 */
fun ramp(keys: List<Keyframe>, time: Long, base: Float): Float {
    if (keys.isEmpty()) return base
    if (time <= keys.first().timeMs) return keys.first().zoom
    val next = keys.indexOfFirst { it.timeMs >= time }
    if (next < 0) return keys.last().zoom
    val a = keys[next - 1]
    val b = keys[next]
    val t = (time - a.timeMs).toFloat() / (b.timeMs - a.timeMs).coerceAtLeast(1)
    return a.zoom + (b.zoom - a.zoom) * t
}

/** timeMs is measured in the source video, so keyframes survive splitting a clip. */
data class Keyframe(
    val timeMs: Long,
    val zoom: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
    val angle: Float = 0f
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
    val cutout: Cutout? = null
) {
    fun volumeAt(sourceMs: Long): Float = ramp(volumeKeys, sourceMs, volume)

    fun withVolumeKey(value: Float, sourceMs: Long) = copy(
        volumeKeys = (volumeKeys.filter { kotlin.math.abs(it.timeMs - sourceMs) > 100 } +
            Keyframe(sourceMs, zoom = value)).sortedBy { it.timeMs }
    )

    fun withoutVolumeKey(sourceMs: Long) =
        copy(volumeKeys = volumeKeys.filter { kotlin.math.abs(it.timeMs - sourceMs) > 150 })


    /** Length on the timeline, after the speed change. */
    val lengthMs: Long get() = ((endMs - startMs) / speed).toLong()

    /** Each keyframe holds its values until the next one. */
    fun transformAt(sourceMs: Long): Keyframe =
        keyframes.lastOrNull { it.timeMs <= sourceMs + 20 } ?: base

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

    fun visibleAt(time: Long) = time >= atMs && time < endMs

    /** The keyframe time that belongs to a moment on the timeline. */
    fun localTime(time: Long) = fromMs + time - atMs

    fun keyAt(time: Long): Keyframe? = keys.lastOrNull { it.timeMs <= localTime(time) + 20 }

    /** Adds or replaces the keyframe at this moment. */
    fun keyed(value: Keyframe, time: Long): Timed {
        val local = localTime(time)
        val others = keys.filter { kotlin.math.abs(it.timeMs - local) > 100 }
        return withKeys((others + value.copy(timeMs = local)).sortedBy { it.timeMs })
    }
}

data class Sound(
    override val id: Long,
    val uri: Uri,
    override val limitMs: Long,
    override val atMs: Long,
    override val endMs: Long,
    override val fromMs: Long = 0,
    val volume: Float = 0.8f,
    override val keys: List<Keyframe> = emptyList()
) : Timed {
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
    fun volumeAt(time: Long): Float = ramp(keys, localTime(time), volume)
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
    /** True for the lines made by the automatic subtitles, so a new style can be given to all of them. */
    val subtitle: Boolean = false
) : Timed {
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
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
    override val followDy: Float = 0f
) : Timed {
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
    fun volumeAt(time: Long): Float = ramp(volumeKeys, localTime(time), volume)

    fun withVolumeKey(value: Float, time: Long): Overlay {
        val local = localTime(time)
        return copy(
            volumeKeys = (volumeKeys.filter { kotlin.math.abs(it.timeMs - local) > 100 } +
                Keyframe(local, zoom = value)).sortedBy { it.timeMs }
        )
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
    override val keys: List<Keyframe> = emptyList()
) : Timed {
    override val limitMs: Long get() = Long.MAX_VALUE
    override fun withKeys(keys: List<Keyframe>) = copy(keys = keys)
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
    val aspect: Int = 0
) {
    val videoMs: Long get() = clips.sumOf { it.lengthMs }

    val items: List<Timed> get() = sounds + texts + overlays + effects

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
    fun canvasSize(): Pair<Int, Int> {
        ASPECTS.getOrNull(aspect - 1)?.let { (a, b) ->
            val w = if (a >= b) 720 * a / b else 720
            val h = if (a >= b) 720 else 720 * b / a
            return w / 2 * 2 to h / 2 * 2
        }
        val first = clips.firstOrNull() ?: return 1280 to 720
        val turned = first.rotation % 180 != 0
        val w = if (turned) first.height else first.width
        val h = if (turned) first.width else first.height
        val scale = 720f / minOf(w, h)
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
