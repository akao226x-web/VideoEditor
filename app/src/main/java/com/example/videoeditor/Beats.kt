package com.example.videoeditor

import kotlin.math.max
import kotlin.math.min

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
