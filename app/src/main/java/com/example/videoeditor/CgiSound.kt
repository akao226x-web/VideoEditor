package com.example.videoeditor

import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.io.File
import kotlin.math.abs

/** Plays the project's sound along with the animation and keeps it within about 150 ms of the picture. */
internal class CgiSound {
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var late: Runnable? = null

    var durationMs = 0L
        private set

    fun load(file: File?) {
        release()
        if (file == null || !file.exists()) return
        try {
            val p = MediaPlayer()
            p.setDataSource(file.absolutePath)
            p.prepare()
            durationMs = p.duration.toLong()
            player = p
        } catch (e: Exception) {
            durationMs = 0L
        }
    }

    /** Starts the sound at [timeMs] of the animation. A sound that begins later waits for its offset. */
    fun start(timeMs: Long, audio: CgiAudio) {
        val p = player ?: return
        stop()
        if (audio.muted) return
        val inSound = timeMs - audio.offsetMs
        if (inSound >= 0) {
            seekAndPlay(p, inSound, audio.volume)
        } else {
            val r = Runnable { player?.let { seekAndPlay(it, 0L, audio.volume) } }
            late = r
            handler.postDelayed(r, -inSound)
        }
    }

    private fun seekAndPlay(p: MediaPlayer, at: Long, volume: Float) {
        try {
            val v = volume.coerceIn(0f, 1f)
            p.setVolume(v, v)
            p.seekTo(at.toInt())
            p.start()
        } catch (e: Exception) {
            // The sound is only a helper; the picture keeps playing without it
        }
    }

    fun stop() {
        late?.let { handler.removeCallbacks(it) }
        late = null
        player?.let { p -> runCatching { if (p.isPlaying) p.pause() } }
    }

    /** Moves the sound back into step when the picture has drifted. */
    fun sync(timeMs: Long, audio: CgiAudio) {
        val p = player ?: return
        if (!runCatching { p.isPlaying }.getOrDefault(false)) return
        val want = timeMs - audio.offsetMs
        if (want < 0 || want > durationMs) return
        if (abs(p.currentPosition - want) > 150) runCatching { p.seekTo(want.toInt()) }
    }

    fun release() {
        stop()
        runCatching { player?.release() }
        player = null
        durationMs = 0L
    }
}
