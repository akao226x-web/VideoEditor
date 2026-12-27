package com.example.videoeditor

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Random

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

    /** Draws the objects of [f] (all on the MAIN layer) onto a picture of [w] by [h]. */
    private fun objects(f: CgiFrame, w: Int = 10, h: Int = 10, threads: Int = 1): CgiRaster {
        f.sort()
        val raster = CgiRaster(threads)
        raster.reset(w, h)
        raster.objects(f, 0)
        return raster
    }

    @Test
    fun theNearerSurfaceWinsWhateverTheOrder() {
        val both = CgiFrame()
        square(both, green, 10f)
        square(both, red, 2f)
        assertEquals(red, centre(objects(both)))

        val reversed = CgiFrame()
        square(reversed, red, 2f)
        square(reversed, green, 10f)
        assertEquals(red, centre(objects(reversed)))
    }

    @Test
    fun aFartherSurfaceDoesNotOverwriteANearerOne() {
        val f = CgiFrame()
        square(f, blue, 3f)
        square(f, green, 3.0001f)
        assertEquals(blue, centre(objects(f)))
    }

    @Test
    fun aBlendLayerBehindAnOpaqueSurfaceStaysHidden() {
        val f = CgiFrame()
        square(f, red, 2f)
        square(f, blue, 5f, CgiFrame.BLEND_BASE)
        f.sort()
        val raster = CgiRaster()
        raster.reset(10, 10)
        val end = raster.objects(f, 0)
        raster.blendLayer(f, end)
        assertEquals("nothing of the layer may show behind the surface", 0, centre(raster))
    }

    @Test
    fun aBlendLayerInFrontShows() {
        val f = CgiFrame()
        square(f, red, 5f)
        square(f, blue, 2f, CgiFrame.BLEND_BASE)
        f.sort()
        val raster = CgiRaster()
        raster.reset(10, 10)
        val end = raster.objects(f, 0)
        raster.blendLayer(f, end)
        assertEquals(blue, centre(raster))
    }

    @Test
    fun aShadowIsOneTintOnTheGroundAndNotStackedOnSharedEdges() {
        val f = CgiFrame()
        square(f, white, 10f, CgiFrame.FLOOR)
        square(f, black, 10f, CgiFrame.SHADOW)
        f.sort()
        val raster = CgiRaster()
        raster.reset(10, 10)
        raster.ground(f, 128)
        val r = (centre(raster) shr 16) and 0xFF
        // White under a black tint of alpha 128/255 is about 127, applied once although two triangles share the edge
        assertEquals(127.0, r.toDouble(), 1.0)
    }

    @Test
    fun aRightTriangleCoversAboutHalfTheSquare() {
        val f = CgiFrame()
        val iz = 0.1f
        f.add(0f, 0f, red, 10f, 0f, red, 0f, 10f, red, 10f, CgiFrame.MAIN, iz, iz, iz)
        val covered = objects(f).pix.take(100).count { it != 0 }
        // Pixels whose centre lies inside the triangle: 45 in all
        assertEquals(45, covered)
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
        val fullCount = objects(f, 100, 100).pix.take(100 * 100).count { it != 0 }
        f.sort()
        val half = CgiRaster()
        half.reset(50, 50, 0f, 0f, 0.5f, 0.5f)
        half.objects(f, 0)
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
        f.sort()
        val raster = CgiRaster()
        raster.reset(50, 50, 50f, 50f, 1f, 1f)
        raster.objects(f, 0)
        assertEquals(2500, raster.pix.take(50 * 50).count { it != 0 })
    }

    /** Several threads must give exactly the picture one thread gives, for any mix of solid and see-through items. */
    @Test
    fun threadCountDoesNotChangeThePicture() {
        val random = Random(7)
        val f = CgiFrame()
        repeat(300) {
            val x = random.nextFloat() * 180f
            val y = random.nextFloat() * 120f
            val d = 1f + random.nextFloat() * 20f
            val iz = 1f / d
            val colour = (random.nextInt(256) shl 24) or (random.nextInt(0xFFFFFF))
            val solid = if (random.nextBoolean()) colour or (0xFF shl 24) else (colour and 0x00FFFFFF) or (0x90 shl 24)
            val layer = if (random.nextInt(10) == 0) CgiFrame.BLEND_BASE else CgiFrame.MAIN
            f.add(x, y, solid, x + 30f, y + 5f, solid, x + 8f, y + 40f, solid, d, layer, iz, iz * 1.01f, iz * 0.99f)
        }
        f.sort()
        fun picture(threads: Int): IntArray {
            val raster = CgiRaster(threads)
            raster.reset(200, 150)
            val end = raster.objects(f, 0)
            raster.blendLayer(f, end)
            return raster.pix.copyOf(200 * 150)
        }
        assertArrayEquals(picture(1), picture(4))
    }

    @Test
    fun workersRunEverySliceOnce() {
        val counts = IntArray(50)
        CgiWorkers.run(50, 4) { i, _ -> synchronized(counts) { counts[i]++ } }
        assertArrayEquals(IntArray(50) { 1 }, counts)
    }
}
