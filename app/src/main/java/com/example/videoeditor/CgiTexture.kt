package com.example.videoeditor

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max

/**
 * Paints a picture onto an item from every side. Each point takes the picture from the plane that faces it,
 * so the picture wraps round the whole shape. The result is one colour per point, like paint.
 */
internal object CgiTexture {
    fun bake(mesh: CgiMesh, image: Bitmap): IntArray {
        val n = mesh.vertexCount
        val p = mesh.pos
        val tri = mesh.tri
        // The normal of each point is the sum of the faces around it
        val nrm = FloatArray(n * 3)
        for (t in 0 until mesh.triCount) {
            val a = tri[t * 3]
            val b = tri[t * 3 + 1]
            val c = tri[t * 3 + 2]
            val e1x = p[b * 3] - p[a * 3]
            val e1y = p[b * 3 + 1] - p[a * 3 + 1]
            val e1z = p[b * 3 + 2] - p[a * 3 + 2]
            val e2x = p[c * 3] - p[a * 3]
            val e2y = p[c * 3 + 1] - p[a * 3 + 1]
            val e2z = p[c * 3 + 2] - p[a * 3 + 2]
            val fx = e1y * e2z - e1z * e2y
            val fy = e1z * e2x - e1x * e2z
            val fz = e1x * e2y - e1y * e2x
            for (v in intArrayOf(a, b, c)) {
                nrm[v * 3] += fx
                nrm[v * 3 + 1] += fy
                nrm[v * 3 + 2] += fz
            }
        }
        val lo = mesh.min
        val hi = mesh.max
        val sx = max(1e-4f, hi.x - lo.x)
        val sy = max(1e-4f, hi.y - lo.y)
        val sz = max(1e-4f, hi.z - lo.z)
        val w = image.width
        val h = image.height
        val pix = IntArray(w * h)
        image.getPixels(pix, 0, w, 0, 0, w, h)
        val out = IntArray(n)
        for (v in 0 until n) {
            val x = (p[v * 3] - lo.x) / sx
            val y = (p[v * 3 + 1] - lo.y) / sy
            val z = (p[v * 3 + 2] - lo.z) / sz
            val ax = abs(nrm[v * 3])
            val ay = abs(nrm[v * 3 + 1])
            val az = abs(nrm[v * 3 + 2])
            // Walls facing x take z and y; the top and bottom take x and z; the front and back take x and y
            val u: Float
            val q: Float
            when {
                ax >= ay && ax >= az -> { u = z; q = y }
                ay >= az -> { u = x; q = z }
                else -> { u = x; q = y }
            }
            val fu = u - floor(u)
            val fq = q - floor(q)
            val ix = (fu * w).toInt().coerceIn(0, w - 1)
            val iy = ((1f - fq) * h).toInt().coerceIn(0, h - 1)
            out[v] = pix[iy * w + ix] or 0xFF000000.toInt()
        }
        return out
    }
}
