package com.example.videoeditor

import org.junit.Assert.assertTrue
import org.junit.Test

class CgiNatureTest {
    @Test
    fun stumpTopFacesUp() {
        val m = CgiMeshes.get(CgiKind.STUMP, false)
        var up = 0
        for (t in 0 until m.triCount) {
            if (m.part[t] != 2) continue
            val a = m.tri[t * 3] * 3; val b = m.tri[t * 3 + 1] * 3; val c = m.tri[t * 3 + 2] * 3
            val u = CgiVec(m.pos[b] - m.pos[a], m.pos[b + 1] - m.pos[a + 1], m.pos[b + 2] - m.pos[a + 2])
            val v = CgiVec(m.pos[c] - m.pos[a], m.pos[c + 1] - m.pos[a + 1], m.pos[c + 2] - m.pos[a + 2])
            if (u.cross(v).y > 0f) up++
        }
        assertTrue("stump top faces down", up > 0)
    }

    @Test
    fun logEndsFaceAwayFromTheMiddle() {
        val m = CgiMeshes.get(CgiKind.LOG, false)
        var checked = 0
        for (t in 0 until m.triCount) {
            if (m.part[t] != 2) continue
            val idx = intArrayOf(m.tri[t * 3], m.tri[t * 3 + 1], m.tri[t * 3 + 2])
            val p = idx.map { CgiVec(m.pos[it * 3], m.pos[it * 3 + 1], m.pos[it * 3 + 2]) }
            val n = (p[1] - p[0]).cross(p[2] - p[0])
            val endX = (p[0].x + p[1].x + p[2].x) / 3f
            assertTrue("log end faces inward", n.x * endX >= 0f)
            checked++
        }
        assertTrue(checked > 0)
    }
}
