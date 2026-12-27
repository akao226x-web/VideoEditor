package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CgiWaterTest {
    private val mesh = CgiMeshes.get(CgiKind.WATER, false)
    private val n = mesh.vertexCount

    /** A surface that falls toward +x: its height drops 0.2 for every unit of x. */
    private fun falling(): FloatArray = FloatArray(n * 3).also { off ->
        for (v in 0 until n) off[v * 3 + 1] = -0.2f * mesh.pos[v * 3]
    }

    @Test
    fun flatPaintedWaterDoesNotRun() {
        assertNull(CgiWater.analyse(mesh, null, IntArray(n) { 1 }))
    }

    @Test
    fun unpaintedWaterDoesNotRun() {
        assertNull(CgiWater.analyse(mesh, falling(), IntArray(n)))
    }

    @Test
    fun paintedWaterRunsDownhill() {
        val f = CgiWater.analyse(mesh, falling(), IntArray(n) { 1 })
        assertTrue(f != null)
        var checked = 0
        for (v in 0 until n) {
            if (f!!.weight[v] < 0.99f) continue
            assertEquals(1f, f.dirX[v], 1e-3f)
            assertEquals(0f, f.dirZ[v], 1e-3f)
            checked++
        }
        assertTrue(checked > 0)
    }

    @Test
    fun unpaintedPartStaysStillAndPaintedPartMoves() {
        val paint = IntArray(n) { if (mesh.pos[it * 3] > 0f) 1 else 0 }
        val f = CgiWater.analyse(mesh, falling(), paint)
        assertTrue(f != null)
        var moved = false
        for (v in 0 until n) {
            val x = mesh.pos[v * 3]
            val z = mesh.pos[v * 3 + 2]
            if (x < -0.3f) {
                for (t in listOf(0f, 1f, 7.3f)) assertEquals(0f, CgiWater.wave(f!!, v, x, z, t), 0f)
            }
            if (x > 0.3f && abs(CgiWater.wave(f!!, v, x, z, 0.5f) - CgiWater.wave(f, v, x, z, 3f)) > 1e-4f) moved = true
        }
        assertTrue(moved)
    }

    @Test
    fun rippleStaysWithinItsAmplitude() {
        val f = CgiWater.analyse(mesh, falling(), IntArray(n) { 1 })!!
        for (v in 0 until n) for (t in listOf(0f, 2.5f, 40f)) {
            val h = CgiWater.wave(f, v, mesh.pos[v * 3], mesh.pos[v * 3 + 2], t)
            assertTrue(abs(h) <= CgiWater.AMP + 1e-6f)
        }
    }
}
