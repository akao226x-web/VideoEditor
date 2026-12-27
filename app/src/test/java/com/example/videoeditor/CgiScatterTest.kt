package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

class CgiScatterTest {
    private fun unit(v: CgiVec): CgiVec {
        val l = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        return CgiVec(v.x / l, v.y / l, v.z / l)
    }

    @Test
    fun orientedCopyStandsOnTheNormal() {
        val normals = listOf(
            CgiVec(0f, 1f, 0f), CgiVec(1f, 0f, 0f), CgiVec(0.3f, 0.8f, -0.5f),
            CgiVec(-0.7f, -0.2f, 0.4f), CgiVec(0f, -1f, 0f)
        )
        for (n in normals) for (yaw in listOf(0f, 77f, 250f)) {
            val rot = CgiScatter.orient(n, yaw)
            val up = CgiXform.of(CgiPose(CgiVec.ZERO, rot, CgiVec.ONE)).vector(CgiVec(0f, 1f, 0f))
            val want = unit(n)
            assertEquals(want.x, up.x, 1e-3f)
            assertEquals(want.y, up.y, 1e-3f)
            assertEquals(want.z, up.z, 1e-3f)
        }
    }

    @Test
    fun copiesOnAFlatGroundFaceUp() {
        val mesh = CgiMeshes.get(CgiKind.PLANE, false)
        val spots = CgiScatter.spots(mesh, mesh.pos.copyOf(), 50, Random(1))
        assertEquals(50, spots.size)
        for (s in spots) assertTrue(s.normal.y > 0.99f)
    }

    @Test
    fun copiesOnASphereFaceOutward() {
        val mesh = CgiMeshes.get(CgiKind.SPHERE, false)
        val spots = CgiScatter.spots(mesh, mesh.pos.copyOf(), 200, Random(2))
        assertEquals(200, spots.size)
        for (s in spots) {
            // A point on the sphere: its normal is the direction from the middle to the point
            val d = s.pos.x * s.normal.x + s.pos.y * s.normal.y + s.pos.z * s.normal.z
            assertTrue("normal points inward", d > 0f)
        }
    }

    @Test
    fun noMeshNoCopies() {
        val mesh = CgiMeshes.get(CgiKind.PLANE, false)
        assertTrue(CgiScatter.spots(mesh, mesh.pos.copyOf(), 0, Random(3)).isEmpty())
    }
}
