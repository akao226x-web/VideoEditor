package com.example.videoeditor

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Left and right volume, and a simple noise reduction: a filter against low rumble and a gate
 * that turns the sound down in the quiet moments, where hiss is heard most.
 * The same class is used by the preview players and by the export.
 */
@OptIn(UnstableApi::class)
class AudioFx(
    @Volatile var left: Float = 1f,
    @Volatile var right: Float = 1f,
    @Volatile var denoise: Float = 0f
) : BaseAudioProcessor() {
    private var channels = 2
    private var rate = 44100
    private val prevIn = FloatArray(2)
    private val prevOut = FloatArray(2)
    private var envelope = 0f
    private var gate = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // Anything but 16-bit mono or stereo passes untouched
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount !in 1..2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount
        rate = inputAudioFormat.sampleRate
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / (2 * channels)
        if (frames == 0) return
        val out = replaceOutputBuffer(frames * 2 * channels).order(ByteOrder.nativeOrder())
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val d = denoise
        val l = left
        val r = right
        val hp = exp(-2.0 * Math.PI * 80.0 / rate).toFloat()
        val threshold = 0.004f + 0.03f * d
        val closed = 1f - 0.88f * d
        for (f in 0 until frames) {
            val samples = FloatArray(2)
            for (c in 0 until channels) samples[c] = input.short / 32768f
            if (channels == 1) samples[1] = samples[0]
            if (d > 0f) {
                for (c in 0 until channels) {
                    val x = samples[c]
                    val y = hp * (prevOut[c] + x - prevIn[c])
                    prevIn[c] = x
                    prevOut[c] = y
                    samples[c] = y
                }
                if (channels == 1) samples[1] = samples[0]
                val peak = max(abs(samples[0]), abs(samples[1]))
                envelope += (peak - envelope) * (if (peak > envelope) 0.2f else 0.0004f)
                val target = if (envelope < threshold) closed else 1f
                gate += (target - gate) * (if (target > gate) 0.01f else 0.0015f)
                samples[0] *= gate
                samples[1] *= gate
            }
            if (channels == 1) {
                out.putShort(toShort(samples[0] * (l + r) / 2f))
            } else {
                out.putShort(toShort(samples[0] * l))
                out.putShort(toShort(samples[1] * r))
            }
        }
        out.flip()
    }

    private fun toShort(value: Float): Short = (value * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
}

/** Finds the beats of a song from its loudness: moments where the sound suddenly gets louder. */
object Beats {
    /** env is the loudness every bucketMs; the result is the time of each beat in the song, in ms. */
    fun detect(env: FloatArray, bucketMs: Int): List<Long> {
        val n = env.size
        if (n < 20) return emptyList()
        val smooth = FloatArray(n) { i ->
            (env[max(0, i - 1)] + 2 * env[i] + env[min(n - 1, i + 1)]) / 4f
        }
        val flux = FloatArray(n) { i -> if (i == 0) 0f else max(0f, smooth[i] - smooth[i - 1]) }
        val prefix = FloatArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + flux[i]
        val window = 1000 / bucketMs
        val beats = ArrayList<Long>()
        var last = -10_000L
        for (i in 2 until n - 2) {
            val f = flux[i]
            if (f < flux[i - 1] || f < flux[i + 1]) continue
            val from = max(0, i - window)
            val to = min(n, i + window)
            val mean = (prefix[to] - prefix[from]) / (to - from)
            val time = i.toLong() * bucketMs
            if (f > mean * 1.8f + 0.03f && time - last >= 280) {
                beats += time
                last = time
            }
        }
        return beats
    }
}

/** When there is talking or other loud sound in the video: the music is turned down then (audio ducking). */
object Speech {
    @Volatile private var key = ""
    @Volatile private var ranges: List<LongRange> = emptyList()

    private fun keyOf(project: Project) =
        project.clips.joinToString("|") { "${it.uri}:${it.startMs}:${it.endMs}:${it.speed}" }

    fun ready(project: Project) = key == keyOf(project)

    /** Reads the sound of the video; takes a while, so call it off the main thread. */
    fun analyze(context: Context, project: Project) {
        val found = ArrayList<LongRange>()
        project.clips.forEachIndexed { index, clip ->
            val env = runCatching { Media.envelope(context, clip.uri, 50, false) }.getOrNull() ?: return@forEachIndexed
            val first = (clip.startMs / 50).toInt().coerceIn(0, env.size)
            val last = (clip.endMs / 50).toInt().coerceIn(first, env.size)
            if (last - first < 2) return@forEachIndexed
            val sorted = env.copyOfRange(first, last).sorted()
            val loud = sorted[(sorted.size * 0.95f).toInt().coerceAtMost(sorted.size - 1)]
            val threshold = max(0.04f, loud * 0.3f)
            var start = -1
            var quiet = 0
            val pieces = ArrayList<IntRange>()
            for (i in first until last) {
                if (env[i] >= threshold) {
                    if (start < 0) start = i
                    quiet = 0
                } else if (start >= 0) {
                    quiet++
                    // A pause of less than 0.4 s is still the same sentence
                    if (quiet > 8) {
                        pieces += start..(i - quiet)
                        start = -1
                    }
                }
            }
            if (start >= 0) pieces += start until last
            val offset = project.startOf(index)
            for (piece in pieces) {
                if (piece.last - piece.first < 4) continue
                val a = offset + ((piece.first * 50L - clip.startMs) / clip.speed).toLong()
                val b = offset + (((piece.last + 1) * 50L - clip.startMs) / clip.speed).toLong()
                found += a..b
            }
        }
        ranges = found
        key = keyOf(project)
    }

    /** Volume factor for the music at a moment: it goes down fast when talking starts and comes back slowly. */
    fun duckAt(depth: Float, time: Long): Float {
        var cut = 0f
        for (r in ranges) {
            val reach = when {
                time < r.first -> 1f - (r.first - time) / 250f
                time > r.last -> 1f - (time - r.last) / 600f
                else -> 1f
            }
            if (reach > cut) cut = reach
            if (cut >= 1f) break
        }
        return 1f - depth * 0.85f * cut.coerceIn(0f, 1f)
    }
}
