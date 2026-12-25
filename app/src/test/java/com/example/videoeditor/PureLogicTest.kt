package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Logic that does not need a phone: the same rules the editor relies on when it saves, cuts and exports. */
class PacingTest {
    @Test
    fun withoutRampTimeIsScaledBySpeed() {
        // a 2-second piece at double speed plays 1 second of the source per second of the piece
        assertEquals(1000L, Pacing.srcFromLocal(500, 1000, 2000, 2f, 0))
        assertEquals(500L, Pacing.localFromSrc(1000, 1000, 2000, 2f, 0))
    }

    @Test
    fun rampRoundTripsAndStaysMonotonic() {
        val length = 10_000L
        val span = 20_000L
        for (velocity in 1..5) {
            var previous = -1L
            for (local in listOf(0L, 1000L, 2500L, 5000L, 9000L, 10_000L)) {
                val src = Pacing.srcFromLocal(local, length, span, 1f, velocity)
                assertTrue("velocity $velocity not increasing at $local", src >= previous)
                previous = src
                val back = Pacing.localFromSrc(src, length, span, 1f, velocity)
                // one percent of the piece is the allowed error
                assertTrue("velocity $velocity: $local came back as $back", kotlin.math.abs(back - local) <= length / 100)
            }
            val end = Pacing.srcFromLocal(length, length, span, 1f, velocity)
            assertTrue("velocity $velocity ends at $end", kotlin.math.abs(end - span) <= span / 100)
        }
    }
}

class ClampTrimTest {
    @Test
    fun reversedBoundsDoNotThrow() {
        // This was a crash: coerceIn throws when the high bound is below the low one
        assertEquals(10L, clampTrim(5, 10, 3))
    }

    @Test
    fun normalClampKeepsTheRange() {
        assertEquals(5L, clampTrim(5, 0, 100))
        assertEquals(0L, clampTrim(-1, 0, 100))
        assertEquals(100L, clampTrim(200, 0, 100))
    }
}

class StepCurveTest {
    @Test
    fun curveIsReadOncePerStep() {
        val curve = StepCurve(10) { it.toFloat() }
        assertEquals(0f, curve.at(0), 0f)
        assertEquals(0f, curve.at(3), 0f)
        assertEquals(0f, curve.at(9), 0f)
        assertEquals(10f, curve.at(10), 0f)
        assertEquals(10f, curve.at(19), 0f)
        assertEquals(2, curve.reads)
    }
}

class UnusedMediaTest {
    @Test
    fun keepsUsedAndRecentFilesAndRemovesOldUnusedOnes() {
        val now = 10_000_000L
        val recent = 3_600_000L
        val files = mapOf(
            "used-old" to 0L,
            "unused-old" to 0L,
            "unused-recent" to now - 1000,
            "used-recent" to 0L
        )
        val removed = unusedMedia(files, setOf("used-old", "used-recent"), now, recent)
        assertEquals(listOf("unused-old"), removed)
    }
}

class BoundedCacheTest {
    @Test
    fun keepsOnlyTheMostRecentEntries() {
        val cache = BoundedCache<Int, String>(2)
        cache[1] = "a"
        cache[2] = "b"
        cache.getOrPut(3) { "c" }
        assertTrue(1 !in cache)
        assertEquals("b", cache[2])
        assertEquals("c", cache[3])
    }

    @Test
    fun getOrPutMakesOnlyOnce() {
        val cache = BoundedCache<String, Int>(4)
        var made = 0
        cache.getOrPut("k") { ++made }
        cache.getOrPut("k") { ++made }
        assertEquals(1, made)
    }
}
