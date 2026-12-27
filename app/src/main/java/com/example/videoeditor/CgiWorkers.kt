package com.example.videoeditor

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.min

/** Runs slices of one job on a few threads, the caller being one of them. */
internal object CgiWorkers {
    /** How many threads work on a job at most. More would mostly add heat on small phones. */
    val lanes = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

    private val pool by lazy {
        Executors.newFixedThreadPool(max(1, lanes - 1)) { r -> Thread(r, "cgi-worker").apply { isDaemon = true } }
    }

    /**
     * Calls [slice] once for every index below [slices], using at most [width] threads. Two calls with the same
     * lane never run at once, so a lane can own its scratch buffers. Returns when every slice is done.
     */
    fun run(slices: Int, width: Int, slice: (index: Int, lane: Int) -> Unit) {
        val threads = min(width, min(slices, lanes))
        if (threads <= 1) {
            for (i in 0 until slices) slice(i, 0)
            return
        }
        val next = AtomicInteger()
        val left = CountDownLatch(slices)
        val failure = AtomicReference<Throwable?>(null)
        fun work(lane: Int) {
            // A thread that starts late finds nothing left and ends without touching anything
            while (true) {
                val i = next.getAndIncrement()
                if (i >= slices) return
                try {
                    slice(i, lane)
                } catch (e: Throwable) {
                    failure.compareAndSet(null, e)
                } finally {
                    left.countDown()
                }
            }
        }
        for (lane in 1 until threads) pool.execute { work(lane) }
        work(0)
        left.await()
        failure.get()?.let { throw it }
    }
}
