package com.example.videoeditor

import android.net.Uri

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
    val keyframes: List<Keyframe> = emptyList()
) {
    /** Length on the timeline, after the speed change. */
    val lengthMs: Long get() = ((endMs - startMs) / speed).toLong()

    fun transformAt(sourceMs: Long): Keyframe {
        if (keyframes.isEmpty()) return Keyframe(sourceMs)
        val after = keyframes.indexOfFirst { it.timeMs >= sourceMs }
        if (after == 0) return keyframes.first()
        if (after < 0) return keyframes.last()
        val a = keyframes[after - 1]
        val b = keyframes[after]
        val f = (sourceMs - a.timeMs).toFloat() / (b.timeMs - a.timeMs)
        fun mix(from: Float, to: Float) = from + (to - from) * f
        return Keyframe(sourceMs, mix(a.zoom, b.zoom), mix(a.x, b.x), mix(a.y, b.y), mix(a.angle, b.angle))
    }
}

data class Project(
    val clips: List<Clip> = emptyList(),
    val music: Uri? = null,
    val musicDurationMs: Long = 0,
    val musicVolume: Float = 0.8f,
    val text: String = ""
) {
    val lengthMs: Long get() = clips.sumOf { it.lengthMs }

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
        val first = clips.firstOrNull() ?: return 1280 to 720
        val turned = first.rotation % 180 != 0
        val w = if (turned) first.height else first.width
        val h = if (turned) first.width else first.height
        val scale = 720f / minOf(w, h)
        return (w * scale / 2).toInt() * 2 to (h * scale / 2).toInt() * 2
    }
}
