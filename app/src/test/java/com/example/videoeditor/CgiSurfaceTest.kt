package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CgiSurfaceTest {
    private val red = 0xFFC04040.toInt()

    /** A triangle facing the camera that covers a whole 40 x 40 picture, in one colour. */
    private fun cover(f: CgiFrame, picture: Int) {
        val z = 0.2f
        f.add(-10f, -10f, red, 100f, -10f, red, -10f, 100f, red, 5f, CgiFrame.MAIN, z, z, z)
        if (picture != CgiSurface.NONE) f.texture(picture, 0f, 0f, 110f, 0f, 0f, 110f, -0.6f, -0.8f, 1.4f)
        f.sort()
    }

    private fun drawn(picture: Int, threads: Int = 1): IntArray {
        val f = CgiFrame()
        cover(f, picture)
        val r = CgiRaster(threads)
        r.reset(40, 40)
        r.objects(f, 0)
        return r.pix.copyOf(1600)
    }

    @Test
    fun aFlatColouredTriangleWithAPictureKeepsItsColourAndGainsDetail() {
        val plain = drawn(CgiSurface.NONE)
        val stone = drawn(CgiSurface.STONE)
        assertTrue(plain.all { it == red })
        assertTrue(stone.toSet().size > 20)
        // Still the same colour on the whole: red stays the strongest part, and none of it is lost to black
        val reds = stone.sumOf { (it shr 16) and 255 } / stone.size
        val greens = stone.sumOf { (it shr 8) and 255 } / stone.size
        assertTrue("red $reds", reds in 120..240)
        assertTrue("green $greens", greens < reds)
        assertTrue(stone.all { it ushr 24 == 255 })
    }

    @Test
    fun manyThreadsDrawTheSamePicture() {
        assertTrue(drawn(CgiSurface.BARK, 1).contentEquals(drawn(CgiSurface.BARK, 4)))
    }

    @Test
    fun everyItemHasASurfaceAndEveryPictureCanBeMade() {
        val material = CgiMaterial(red)
        for (kind in CgiKind.values().filter { it.hasMesh }) {
            val spec = CgiSurface.of(kind, 0, material, painted = false, upward = 0f, height = 0f)
            assertTrue("$kind", spec != null)
            assertEquals(CgiPicture.LEVELS, CgiSurface.picture(spec!!.picture).levels.size)
        }
    }

    @Test
    fun paintKeepsItsColoursAndAnImportedPictureIsLeftAlone() {
        val material = CgiMaterial(red)
        assertEquals(CgiSurface.GRAIN, CgiSurface.of(CgiKind.ROCK, 0, material, true, 0f, 0f)!!.picture)
        assertEquals(null, CgiSurface.of(CgiKind.IMPORTED, 0, material, true, 0f, 0f))
    }

    @Test
    fun hollowsAreDarkerThanSharpEdges() {
        val open = CgiSurface.openness(CgiMeshes.get(CgiKind.CUBE), CgiKind.CUBE)
        val mesh = CgiMeshes.get(CgiKind.CUBE)
        // A top corner of a box is more open than the middle of its bottom
        var corner = 0f
        var base = 1f
        for (v in 0 until mesh.vertexCount) {
            val x = mesh.pos[v * 3]; val y = mesh.pos[v * 3 + 1]; val z = mesh.pos[v * 3 + 2]
            if (y > 0.49f && x > 0.49f && z > 0.49f) corner = open[v]
            if (y < -0.49f && x > -0.1f && x < 0.1f) base = minOf(base, open[v])
        }
        assertTrue("corner $corner", corner > 1f)
        assertTrue("base $base", base < 0.8f)
    }

    @Test
    fun flatGroundIsNotDarkenedButTheGroundBehindAnItemIs() {
        val f = CgiFrame()
        val grey = 0xFF808080.toInt()
        // A floor that gets farther towards the top: one over depth changes evenly across it
        fun quad(left: Float, top: Float, right: Float, bottom: Float, zt: Float, zb: Float) {
            f.add(left, top, grey, right, top, grey, right, bottom, grey, 5f, CgiFrame.MAIN, zt, zt, zb)
            f.add(left, top, grey, right, bottom, grey, left, bottom, grey, 5f, CgiFrame.MAIN, zt, zb, zb)
        }
        quad(0f, 0f, 200f, 200f, 0.1f, 0.3f)
        f.sort()
        val r = CgiRaster(2)
        r.reset(200, 200)
        r.objects(f, 0)
        r.shadeDepth()
        assertTrue(r.pix.copyOf(40000).all { it == grey })
        // A near block in the middle
        quad(80f, 80f, 120f, 120f, 0.8f, 0.8f)
        f.sort()
        r.reset(200, 200)
        r.objects(f, 0)
        r.shadeDepth()
        assertNotEquals(grey, r.pix[100 * 200 + 75])
        assertEquals(grey, r.pix[100 * 200 + 20])
        assertEquals(grey, r.pix[100 * 200 + 100])
    }
}
