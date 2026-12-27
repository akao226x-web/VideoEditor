package com.example.videoeditor

import java.nio.ByteBuffer

/**
 * Converts ARGB pixels to the YUV 4:2:0 planes an encoder asks for. Rows are shared between threads, so a
 * big frame takes a fraction of the time. No Android types here, so it is tested on the JVM.
 */
internal object CgiYuv {
    /** One plane: its buffer, the bytes from one row to the next, and the bytes from one pixel to the next. */
    class Plane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

    fun convert(argb: IntArray, w: Int, h: Int, y: Plane, u: Plane, v: Plane) {
        val lumaBands = bands(h)
        CgiWorkers.run(lumaBands, CgiWorkers.lanes) { i, _ ->
            val from = h * i / lumaBands
            val to = h * (i + 1) / lumaBands
            luma(argb, w, from, to, y, y.buffer.duplicate())
        }
        val half = h / 2
        val chromaBands = bands(half)
        CgiWorkers.run(chromaBands, CgiWorkers.lanes) { i, _ ->
            val from = half * i / chromaBands
            val to = half * (i + 1) / chromaBands
            chroma(argb, w, from, to, u, v, u.buffer.duplicate(), v.buffer.duplicate())
        }
    }

    private fun bands(rows: Int): Int = if (rows < 64) 1 else minOf(rows / 16, CgiWorkers.lanes * 4)

    private fun luma(argb: IntArray, w: Int, from: Int, to: Int, p: Plane, buf: ByteBuffer) {
        for (y in from until to) {
            val row = y * p.rowStride
            for (x in 0 until w) {
                val c = argb[y * w + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                val luma = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                buf.put(row + x * p.pixelStride, luma.coerceIn(0, 255).toByte())
            }
        }
    }

    private fun chroma(argb: IntArray, w: Int, from: Int, to: Int, up: Plane, vp: Plane, ub: ByteBuffer, vb: ByteBuffer) {
        for (y in from until to) for (x in 0 until w / 2) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (dy in 0..1) for (dx in 0..1) {
                val c = argb[(y * 2 + dy) * w + x * 2 + dx]
                sr += (c shr 16) and 255
                sg += (c shr 8) and 255
                sb += c and 255
            }
            val r = sr / 4
            val g = sg / 4
            val b = sb / 4
            val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
            val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
            ub.put(y * up.rowStride + x * up.pixelStride, u.coerceIn(0, 255).toByte())
            vb.put(y * vp.rowStride + x * vp.pixelStride, v.coerceIn(0, 255).toByte())
        }
    }
}
