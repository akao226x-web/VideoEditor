package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CgiTextureTest {
    private val size = CgiPicture.SIZE

    private fun solid(w: Int, h: Int, colour: Int) = IntArray(w * h) { colour }

    @Test
    fun aSolidPictureKeepsItsColourAndGivesAFlatHeight() {
        val base = CgiSurface.baseOf(40, 40, solid(40, 40, 0xFFFF0000.toInt()))
        assertEquals(size * size, base.size)
        // Red is the full colour (128 is 1.0), green and blue are none
        for (v in base.take(50)) {
            assertEquals(128, (v shr 16) and 255)
            assertEquals(1, (v shr 8) and 255)
            assertEquals(1, v and 255)
        }
        // The height is the same everywhere
        assertEquals(1, base.map { it ushr 24 }.toSet().size)
    }

    @Test
    fun aPictureThatIsNotSquareKeepsItsMiddle() {
        // Left half red, right half blue, in a 60 x 20 picture. The middle 20 x 20 is what is kept: its left
        // half is red and its right half blue. The tile is that square followed by its mirror image.
        val pixels = IntArray(60 * 20) { i -> if (i % 60 < 30) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val base = CgiSurface.baseOf(60, 20, pixels)
        val row = (size / 2) * size
        val early = base[row + 10]
        val late = base[row + 120]
        assertTrue("early ${(early shr 16) and 255} ${early and 255}", (early shr 16) and 255 > 100 && (early and 255) < 10)
        assertTrue("late ${(late shr 16) and 255} ${late and 255}", (late and 255) > 100 && ((late shr 16) and 255) < 10)
    }

    @Test
    fun theEdgesOfATextureMeetWithoutASeam() {
        // A ramp from black to white across the picture: the last texel column is folded back to the first
        val w = 512
        val pixels = IntArray(w * 8) { i -> val v = (i % w) * 255 / (w - 1); (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        val base = CgiSurface.baseOf(w, 8, pixels)
        val row = size / 2
        val first = (base[row * size] shr 16) and 255
        val last = (base[row * size + size - 1] shr 16) and 255
        assertTrue("first $first last $last", kotlin.math.abs(first - last) <= 2)
    }

    @Test
    fun aBaseLevelSurvivesPacking() {
        val noisy = IntArray(size * size) { i -> (i * 2654435761L).toInt() or 0x01010101 }
        assertTrue(noisy.contentEquals(CgiSurface.unpackBase(CgiSurface.packBase(noisy))!!))
        // A smooth picture, as a photo usually is, is much smaller than its raw size
        val smooth = IntArray(size * size) { 0xFF808080.toInt() }
        assertTrue(CgiSurface.packBase(smooth).length < 4000)
    }

    @Test
    fun aDamagedPackageIsRefused() {
        assertNull(CgiSurface.unpackBase("not a picture"))
        assertNull(CgiSurface.unpackBase(CgiSurface.packBase(IntArray(16))))
    }

    @Test
    fun aTextureIsNotThereUntilItIsPutIn() {
        CgiSurface.forgetGalleryTextures()
        assertNull(CgiSurface.textureSpec("u-never-loaded"))
        assertNull(CgiSurface.textureSpec(null))
        val base = CgiSurface.baseOf(8, 8, solid(8, 8, 0xFF203040.toInt()))
        assertTrue(CgiSurface.putTexture("u-test-one", base))
        val spec = CgiSurface.textureSpec("u-test-one")
        assertNotNull(spec)
        assertTrue(spec!!.picture >= CgiSurface.USER)
        // The same key keeps its number
        assertEquals(spec.picture, CgiSurface.textureSpec("u-test-one")!!.picture)
    }

    @Test
    fun readyTexturesHaveTheirOwnNumbers() {
        val pixels = solid(8, 8, 0xFF808080.toInt())
        assertTrue(CgiSurface.setReady(0, 8, 8, pixels))
        assertEquals(CgiSurface.READY, CgiSurface.textureSpec("r0")!!.picture)
        assertFalse(CgiSurface.setReady(CgiSurface.READY_COUNT, 8, 8, pixels))
    }

    @Test
    fun galleryTexturesRunOutAfterTheirSlots() {
        CgiSurface.forgetGalleryTextures()
        val base = CgiSurface.baseOf(4, 4, solid(4, 4, 0xFF000000.toInt()))
        var placed = 0
        for (i in 0 until CgiSurface.USER_COUNT + 1) {
            if (CgiSurface.putTexture("u-fill-$i", base)) placed++ else break
        }
        assertEquals(CgiSurface.USER_COUNT, placed)
        assertFalse(CgiSurface.putTexture("u-one-too-many", base))
        CgiSurface.forgetGalleryTextures()
    }
}
