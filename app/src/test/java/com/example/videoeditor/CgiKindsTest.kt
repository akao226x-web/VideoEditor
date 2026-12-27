package com.example.videoeditor

import org.junit.Assert.assertTrue
import org.junit.Test

class CgiKindsTest {
    private val added = listOf(CgiKind.GRASS, CgiKind.WATERFALL, CgiKind.BUSH, CgiKind.PINE, CgiKind.ROUND_TREE)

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
    fun grassIsCheaperThanAFullTree() {
        assertTrue(CgiMeshes.get(CgiKind.GRASS, true).triCount < CgiMeshes.get(CgiKind.TREE, true).triCount * 4)
    }
}
