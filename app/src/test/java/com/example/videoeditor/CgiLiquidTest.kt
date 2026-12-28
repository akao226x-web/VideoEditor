package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CgiLiquidTest {
    private fun total(a: FloatArray) = a.sum()

    @Test
    fun waterSpreadsFlatAndKeepsItsAmount() {
        val depth = FloatArray(64)
        depth[4 + 4 * 8] = 1f
        val sim = CgiSim(8, 8, 1f, 0f, 0f, FloatArray(64), depth)
        repeat(3000) { sim.step() }
        assertEquals(1f, total(depth), 1e-3f)
        assertTrue(depth.max() - depth.min() < 0.02f)
    }

    @Test
    fun waterFlowsOverAStepAndSettlesAtOneLevel() {
        // Ground at 0 on the left and 0.2 on the right: the water climbs over the step and levels out
        val base = floatArrayOf(0f, 0f, 0f, 0.2f, 0.2f, 0.2f)
        val depth = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f)
        val sim = CgiSim(6, 1, 1f, 0f, 0f, base, depth)
        repeat(3000) { sim.step() }
        assertEquals(1f, total(depth), 1e-3f)
        val level = (1f + 0.6f) / 6f
        for (c in 0 until 6) assertEquals(level, base[c] + depth[c], 0.02f)
    }

    @Test
    fun meshCoversOnlyWetCells() {
        val depth = FloatArray(16)
        depth[5] = 1f
        val sim = CgiSim(4, 4, 1f, 0f, 0f, FloatArray(16), depth)
        val m = sim.mesh()
        assertEquals(2, m.triCount)
        assertEquals(4, m.vertexCount)
    }

    @Test
    fun solidWaterLandsAndBecomesLiquid() {
        val s = CgiScene()
        val o = CgiObj(1, "آب", CgiKind.CUBE, CgiMaterial(0xFF8E5CFF.toInt()), CgiPose(CgiVec(0f, 3f, 0f), CgiVec.ZERO, CgiVec.ONE))
        o.water = true
        o.gravity = true
        o.dropFrame = 0
        s.objects.add(o)
        // Before it lands the water is still solid, with its own pose
        assertTrue(CgiLiquid.meshAt(s, o, 1f) == null)
        assertTrue(CgiLiquid.state(s, o).landing > 0)
        // After it has landed it is a sheet of water, with no pose of its own
        val m = CgiLiquid.meshAt(s, o, 200f)
        assertTrue(m != null && m.triCount > 0)
        assertEquals(0f, s.posed(o, 200f).pos.y, 1e-6f)
    }
}
