package com.example.videoeditor

/**
 * Keeps track of draining an encoder: how long it has been silent, and whether the end of the stream was
 * already read. Once the end is read, further drains return at once; nothing more will come out.
 * No Android types here, so it is tested on the JVM.
 */
internal class CgiDrain(private val patience: Int = 600) {
    /** True after the buffer marked as the last one has come out. */
    var finished = false
        private set

    private var quiet = 0

    /** True when the stream has ended: a drain must return without asking the encoder again. */
    fun done(): Boolean = finished

    /** Call when the encoder had nothing to give. Returns false once it has been silent for too long. */
    fun silent(): Boolean = ++quiet <= patience

    /** Call when a buffer came out, with whether it was the last one. */
    fun got(endOfStream: Boolean) {
        quiet = 0
        if (endOfStream) finished = true
    }
}
