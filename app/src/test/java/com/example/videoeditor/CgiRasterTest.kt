package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CgiRasterTest {
    private val red = 0xFFFF0000.toInt()
    private val green = 0xFF00FF00.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val white = 0xFFFFFFFF.toInt()
    private val black = 0xFF000000.toInt()

    /** A square of 10 by 10 pixels at [depth] from the eye, in [colour]. */
    private fun square(f: CgiFrame, colour: Int, depth: Float, layer: Int = CgiFrame.MAIN) {
        val iz = 1f / depth
        f.add(0f, 0f, colour, 10f, 0f, colour, 10f, 10f, colour, depth, layer, iz, iz, iz)
        f.add(0f, 0f, colour, 10f, 10f, colour, 0f, 10f, colour, depth, layer, iz, iz, iz)
    }

    private fun centre(r: CgiRaster) = r.pix[5 * r.w + 5]

    @Test
    fun theNearerSurfaceWinsWhateverTheOrder() {
        val raster = CgiRaster()

        // Far first, then near
        raster.reset(10, 10)
        val both = CgiFrame()
        square(both, green, 10f)
        square(both, red, 2f)
        for (t in 0 until 4) raster.triangle(both, t, CgiRaster.MODE_OPAQUE, 1f)
        assertEquals(red, centre(raster))

        // Near first, then far: the far one must not overwrite it
        raster.reset(10, 10)
        val reversed = CgiFrame()
        square(reversed, red, 2f)
        square(reversed, green, 10f)
        for (t in 0 until 4) raster.triangle(reversed, t, CgiRaster.MODE_OPAQUE, 1f)
        assertEquals(red, centre(raster))
    }

    @Test
    fun aBlendLayerBehindAnOpaqueSurfaceStaysHidden() {
        val opaque = CgiFrame()
        square(opaque, red, 2f)
        val layer = CgiFrame()
        square(layer, blue, 5f, CgiFrame.BLEND_BASE)
        val raster = CgiRaster()
        raster.reset(10, 10)
        for (t in 0 until 2) raster.triangle(opaque, t, CgiRaster.MODE_OPAQUE, 1f)
        raster.clearLayerDepth()
        for (t in 0 until 2) raster.triangle(layer, t, CgiRaster.MODE_LAYER, 1f)
        assertEquals(red, centre(raster))
    }

    @Test
    fun aShadowBlendsOverTheGround() {
        val ground = CgiFrame()
        square(ground, white, 10f, CgiFrame.FLOOR)
        val shadow = CgiFrame()
        square(shadow, black, 10f, CgiFrame.SHADOW)
        val raster = CgiRaster()
        raster.reset(10, 10)
        for (t in 0 until 2) raster.triangle(ground, t, CgiRaster.MODE_OPAQUE, 1f)
        for (t in 0 until 2) raster.triangle(shadow, t, CgiRaster.MODE_SHADOW, 0.5f)
        val r = (centre(raster) shr 16) and 0xFF
        assertEquals("a shadow on a shared edge must be applied once", 128, r)
    }

    @Test
    fun aRightTriangleCoversAboutHalfTheSquare() {
        val f = CgiFrame()
        val iz = 0.1f
        f.add(0f, 0f, red, 10f, 0f, red, 0f, 10f, red, 10f, CgiFrame.MAIN, iz, iz, iz)
        val raster = CgiRaster()
        raster.reset(10, 10)
        raster.triangle(f, 0, CgiRaster.MODE_OPAQUE, 1f)
        // Pixels whose centre lies inside the triangle: x + y < 10 for a pixel's top-left corner, 45 in all
        val covered = raster.pix.take(100).count { it != 0 }
        assertEquals(45, covered)
    }

    @Test
    fun aFartherSurfaceDoesNotOverwriteANearerOne() {
        val f = CgiFrame()
        square(f, blue, 3f)
        square(f, green, 3.0001f)
        val raster = CgiRaster()
        raster.reset(10, 10)
        for (t in 0 until 4) raster.triangle(f, t, CgiRaster.MODE_OPAQUE, 1f)
        assertEquals(blue, centre(raster))
    }

    /**
     * The half-size path (used while the picture is busy) draws the same frame into a half-size raster.
     * A square in the bottom-right quarter of the full picture must cover a quarter of the half-size one.
     */
    @Test
    fun aHalfSizePictureCoversTheSameShareOfTheView() {
        val f = CgiFrame()
        val iz = 0.2f
        f.add(50f, 50f, red, 100f, 50f, red, 100f, 100f, red, 5f, CgiFrame.MAIN, iz, iz, iz)
        f.add(50f, 50f, red, 100f, 100f, red, 50f, 100f, red, 5f, CgiFrame.MAIN, iz, iz, iz)
        val full = CgiRaster()
        full.reset(100, 100)
        for (t in 0 until 2) full.triangle(f, t, CgiRaster.MODE_OPAQUE, 1f)
        val fullCount = full.pix.take(100 * 100).count { it != 0 }
        val half = CgiRaster()
        half.reset(50, 50, 0f, 0f, 0.5f, 0.5f)
        for (t in 0 until 2) half.triangle(f, t, CgiRaster.MODE_OPAQUE, 1f)
        val halfCount = half.pix.take(50 * 50).count { it != 0 }
        assertEquals(fullCount / 4.0, halfCount.toDouble(), fullCount / 4.0 * 0.05)
    }

    /** A picture whose view starts at (50, 50) keeps the square at the same place inside it. */
    @Test
    fun theViewOriginIsSubtractedFromEveryPoint() {
        val f = CgiFrame()
        val iz = 0.2f
        f.add(50f, 50f, red, 100f, 50f, red, 100f, 100f, red, 5f, CgiFrame.MAIN, iz, iz, iz)
        f.add(50f, 50f, red, 100f, 100f, red, 50f, 100f, red, 5f, CgiFrame.MAIN, iz, iz, iz)
        val raster = CgiRaster()
        raster.reset(50, 50, 50f, 50f, 1f, 1f)
        for (t in 0 until 2) raster.triangle(f, t, CgiRaster.MODE_OPAQUE, 1f)
        assertEquals(2500, raster.pix.take(50 * 50).count { it != 0 })
    }
}
