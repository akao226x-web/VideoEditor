package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class CgiClayTest {
    @Test
    fun emptyPathMakesNothing() {
        assertNull(CgiClay.mesh(emptyList(), 1f))
    }

    @Test
    fun touchMakesAClosedBall() {
        val m = CgiClay.mesh(listOf(CgiVec.ZERO), 1f)!!
        assertTrue(m.triCount > 40)
        assertTrue("surface must have no holes", m.closed)
        for (v in 0 until m.vertexCount) {
            val x = m.pos[v * 3]; val y = m.pos[v * 3 + 1]; val z = m.pos[v * 3 + 2]
            assertEquals(1f, sqrt(x * x + y * y + z * z), 0.5f)
        }
        // Faces point outward: the enclosed volume is positive, close to a ball of radius 1 (4/3 pi)
        var volume = 0.0
        for (t in 0 until m.triCount) {
            val a = m.tri[t * 3] * 3; val b = m.tri[t * 3 + 1] * 3; val c = m.tri[t * 3 + 2] * 3
            volume += (m.pos[a] * (m.pos[b + 1] * m.pos[c + 2] - m.pos[b + 2] * m.pos[c + 1]) +
                m.pos[a + 1] * (m.pos[b + 2] * m.pos[c] - m.pos[b] * m.pos[c + 2]) +
                m.pos[a + 2] * (m.pos[b] * m.pos[c + 1] - m.pos[b + 1] * m.pos[c])) / 6.0
        }
        assertEquals(4.19, volume, 0.8)
    }

    @Test
    fun strokeMakesOneLongMass() {
        val path = (0..20).map { CgiVec(it * 0.5f, 0f, 0f) }
        val m = CgiClay.mesh(path, 0.5f)!!
        assertTrue("closed", m.closed)
        assertTrue(m.min.x < -0.2f)
        assertTrue(m.max.x > 10.2f)
        assertTrue(m.max.y - m.min.y < 1.6f)
    }
}
