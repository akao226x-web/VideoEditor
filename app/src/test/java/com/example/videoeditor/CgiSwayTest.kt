package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CgiSwayTest {
    private val out = FloatArray(3)

    @Test
    fun stillAirMovesNothing() {
        CgiGeom.sway(0.3f, 2f, 0.1f, 1.5f, 0f, 0.7f, out)
        assertEquals(0f, out[0], 0f)
        assertEquals(0f, out[2], 0f)
    }

    @Test
    fun theBaseOfATreeStaysPut() {
        CgiGeom.sway(0.3f, 0f, 0.1f, 1.5f, 1f, 0.7f, out)
        assertEquals(0f, out[0], 0f)
        assertEquals(0f, out[2], 0f)
    }

    @Test
    fun higherPointsBendMoreThanLowerOnes() {
        val low = FloatArray(3)
        CgiGeom.sway(0.3f, 1f, 0.1f, 1.5f, 1f, 0f, low)
        CgiGeom.sway(0.3f, 2f, 0.1f, 1.5f, 1f, 0f, out)
        // The bend grows with the square of the height
        assertEquals(4.0, (out[0] / low[0]).toDouble(), 1e-3)
    }

    @Test
    fun theCrownBendsTowardTheWind() {
        CgiGeom.sway(0f, 2f, 0f, 0f, 1f, 0f, out)
        assertTrue("wind from the +x direction pushes +x", out[0] > 0f)
        assertEquals(0f, out[2], 1e-6f)
        CgiGeom.sway(0f, 2f, 0f, 0f, 1f, Math.PI.toFloat() / 2f, out)
        assertTrue("turned wind pushes +z", out[2] > 0f)
        assertTrue(abs(out[0]) < 1e-5f)
    }
}
