package com.example.videoeditor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.Random

class CgiExportTest {
    @Test
    fun aDrainAfterTheEndOfStreamReturnsAtOnce() {
        val drain = CgiDrain(patience = 3)
        assertFalse(drain.done())
        drain.got(endOfStream = true)
        // Asked again after the end: nothing is waited for, so no "stopped answering" error
        assertTrue(drain.done())
    }

    @Test
    fun silenceIsOnlyAnErrorAfterThePatienceRunsOut() {
        val drain = CgiDrain(patience = 3)
        assertTrue(drain.silent())
        assertTrue(drain.silent())
        assertTrue(drain.silent())
        assertFalse(drain.silent())
        drain.got(endOfStream = false)
        assertTrue("a buffer resets the silence", drain.silent())
    }

    /** The parallel conversion must give the same bytes as the plain loop, for padded planes too. */
    @Test
    fun parallelYuvMatchesTheSerialLoop() {
        val w = 66
        val h = 40
        val random = Random(3)
        val argb = IntArray(w * h) { 0xFF000000.toInt() or random.nextInt(0xFFFFFF) }

        val yRow = w + 5
        val uvRow = w / 2 + 3
        val yParallel = ByteBuffer.allocate(yRow * h)
        val uParallel = ByteBuffer.allocate(uvRow * (h / 2))
        val vParallel = ByteBuffer.allocate(uvRow * (h / 2))
        CgiYuv.convert(
            argb, w, h,
            CgiYuv.Plane(yParallel, yRow, 1), CgiYuv.Plane(uParallel, uvRow, 1), CgiYuv.Plane(vParallel, uvRow, 1)
        )

        val ySerial = ByteArray(yRow * h)
        val uSerial = ByteArray(uvRow * (h / 2))
        val vSerial = ByteArray(uvRow * (h / 2))
        serial(argb, w, h, yRow, uvRow, ySerial, uSerial, vSerial)

        assertArrayEquals(ySerial, yParallel.array())
        assertArrayEquals(uSerial, uParallel.array())
        assertArrayEquals(vSerial, vParallel.array())
    }

    @Test
    fun whiteIsFullLumaAndNeutralChroma() {
        val argb = IntArray(4 * 4) { 0xFFFFFFFF.toInt() }
        val y = ByteBuffer.allocate(16)
        val u = ByteBuffer.allocate(4)
        val v = ByteBuffer.allocate(4)
        CgiYuv.convert(argb, 4, 4, CgiYuv.Plane(y, 4, 1), CgiYuv.Plane(u, 2, 1), CgiYuv.Plane(v, 2, 1))
        assertEquals(235, y.get(0).toInt() and 0xFF)
        assertEquals(128, u.get(0).toInt() and 0xFF)
        assertEquals(128, v.get(0).toInt() and 0xFF)
    }

    /** The loop the encoder used before the conversion was split into bands. */
    private fun serial(argb: IntArray, w: Int, h: Int, yRow: Int, uvRow: Int, y: ByteArray, u: ByteArray, v: ByteArray) {
        for (row in 0 until h) for (x in 0 until w) {
            val c = argb[row * w + x]
            val r = (c shr 16) and 255
            val g = (c shr 8) and 255
            val b = c and 255
            y[row * yRow + x] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255).toByte()
        }
        for (row in 0 until h / 2) for (x in 0 until w / 2) {
            var sr = 0; var sg = 0; var sb = 0
            for (dy in 0..1) for (dx in 0..1) {
                val c = argb[(row * 2 + dy) * w + x * 2 + dx]
                sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255
            }
            val r = sr / 4; val g = sg / 4; val b = sb / 4
            u[row * uvRow + x] = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
            v[row * uvRow + x] = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255).toByte()
        }
    }
}
