package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Test

class CgiCullTest {
    /** The picture of [s] from [f], as the raster draws it. */
    private fun drawn(s: CgiScene, pipeline: CgiPipeline, cull: Boolean, w: Int, h: Int): IntArray {
        pipeline.cullObjects = cull
        val frame = CgiFrame()
        val cam = CgiCamera(s.camPose(0f), s.fov, w / 2f, h / 2f, w.toFloat(), h.toFloat())
        pipeline.build(s, 0f, cam, false, frame, coarseFar = false)
        val raster = CgiRaster(1)
        raster.reset(w, h)
        val out = IntArray(w * h) { 0xFF000000.toInt() }
        val first = raster.ground(frame, 72)
        for (i in 0 until w * h) if (raster.pix[i] ushr 24 != 0) out[i] = raster.pix[i]
        raster.clearColor()
        var k = raster.objects(frame, first)
        for (i in 0 until w * h) if (raster.pix[i] ushr 24 != 0) out[i] = raster.pix[i]
        while (k < frame.count) {
            k = raster.blendLayer(frame, k)
            for (i in 0 until w * h) if (raster.pix[i] ushr 24 != 0) out[i] = raster.pix[i]
        }
        return out
    }

    @Test
    fun cullingItemsOutOfViewChangesNoPixel() {
        val s = CgiDemo.full()
        val pipeline = CgiPipeline()
        val all = drawn(s, pipeline, false, 320, 180)
        val culled = drawn(s, pipeline, true, 320, 180)
        assertEquals(all.toList(), culled.toList())
    }
}
