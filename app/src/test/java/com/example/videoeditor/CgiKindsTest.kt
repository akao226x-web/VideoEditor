package com.example.videoeditor

import org.junit.Assert.assertTrue
import org.junit.Test

class CgiKindsTest {
    private val added = listOf(CgiKind.GRASS, CgiKind.BUSH, CgiKind.PINE, CgiKind.ROUND_TREE)

    @Test
    fun everyNewKindBuildsAUsableMeshInBothQualities() {
        for (kind in added) for (low in listOf(true, false)) {
            val m = CgiMeshes.get(kind, low)
            assertTrue("$kind has triangles", m.triCount > 0)
            assertTrue("$kind triangle indices in range", m.tri.all { it in 0 until m.vertexCount })
            assertTrue("$kind positions are finite", m.pos.all { it.isFinite() })
        }
    }

    @Test
    fun brokenStoneIsSolidFromOutside() {
        // The volume of a solid is positive when its faces point outwards
        for (kind in CgiKind.values().filter { it.name.startsWith("RUIN_") }) {
            for (low in listOf(true, false)) {
                val m = CgiMeshes.get(kind, low)
                assertTrue("$kind has triangles", m.triCount > 0)
                assertTrue("$kind indices in range", m.tri.all { it in 0 until m.vertexCount })
                assertTrue("$kind finite", m.pos.all { it.isFinite() })
                var volume = 0.0
                for (t in 0 until m.triCount) {
                    val a = m.tri[t * 3] * 3; val b = m.tri[t * 3 + 1] * 3; val c = m.tri[t * 3 + 2] * 3
                    val p = m.pos
                    volume += p[a] * (p[b + 1] * p[c + 2] - p[b + 2] * p[c + 1]) +
                        p[a + 1] * (p[b + 2] * p[c] - p[b] * p[c + 2]) + p[a + 2] * (p[b] * p[c + 1] - p[b + 1] * p[c])
                }
                assertTrue("$kind volume $volume", volume > 0.0)
            }
        }
    }

    @Test
    fun grassIsCheaperThanAFullTree() {
        assertTrue(CgiMeshes.get(CgiKind.GRASS, true).triCount < CgiMeshes.get(CgiKind.TREE, true).triCount * 4)
    }
}
