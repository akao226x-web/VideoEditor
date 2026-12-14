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
    val keyframes: List<Keyframe> = emptyList(),
    /** Position and zoom before the first keyframe. */
    val base: Keyframe = Keyframe(0)
) {
    /** Length on the timeline, after the speed change. */
    val lengthMs: Long get() = ((endMs - startMs) / speed).toLong()

    /** Each keyframe holds its values until the next one. */
    fun transformAt(sourceMs: Long): Keyframe =
        keyframes.lastOrNull { it.timeMs <= sourceMs + 20 } ?: base

    val isTransformed: Boolean get() = keyframes.isNotEmpty() || base != Keyframe(0)
}

/** x and y are the centre of the text as a fraction of the frame; size is in output pixels. */
data class TextLayer(
    val content: String,
    val id: Long = 0,
    val color: Int = -1,
    val background: Int = 0x99000000.toInt(),
    val x: Float = 0.5f,
    val y: Float = 0.82f,
    val size: Float = 56f,
    val font: Int = 0
)

data class Project(
    val clips: List<Clip> = emptyList(),
    val music: Uri? = null,
    val musicDurationMs: Long = 0,
    val musicVolume: Float = 0.8f,
    val texts: List<TextLayer> = emptyList()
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
