package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CgiPokeTest {
    private val identity = CgiXform(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f), CgiVec.ZERO)

    private fun cube(): CgiObj {
        val o = CgiObj(1, "کیوب", CgiKind.CUBE, CgiMaterial(0xFFFFFFFF.toInt()), CgiPose(CgiVec.ZERO, CgiVec.ZERO, CgiVec.ONE))
        o.edits = CgiEdits(FloatArray(CgiGeom.editMesh(o).pos.size), null)
        return o
    }

    /** The total of the sideways moves of the points, one axis at a time. */
    private fun sumY(o: CgiObj): Float {
        val off = o.edits!!.offsets!!
        var s = 0f
        for (v in 0 until off.size / 3) s += off[v * 3 + 1]
        return s
    }

    @Test
    fun aPointToolMovesOnlyTheTouchedSpotAndPressesOrPullsIt() {
        val top = CgiVec(0f, 0.5f, 0f)
        val pulled = cube()
        val n = pulled.edits!!.offsets!!.size / 3
        val touched = CgiBrush.sculpt(pulled, identity, top, 0.6f, 1f, CgiSculpt.POKE_OUT, CgiVec.ZERO)
        assertTrue("touched $touched", touched > 0)
        val off = pulled.edits!!.offsets!!
        val moved = (0 until n).count { v -> off[v * 3] != 0f || off[v * 3 + 1] != 0f || off[v * 3 + 2] != 0f }
        assertTrue("some points move", moved > 0)
        assertTrue("not the whole cube moves ($moved of $n)", moved < n)
        assertTrue("pulled out goes up", sumY(pulled) > 0f)

        val pressed = cube()
        CgiBrush.sculpt(pressed, identity, top, 0.6f, 1f, CgiSculpt.POKE_IN, CgiVec.ZERO)
        assertTrue("pressed in goes down", sumY(pressed) < 0f)
        assertEquals(1, 1)
    }
}
