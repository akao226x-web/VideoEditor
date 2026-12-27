package com.example.videoeditor

import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Where painted water runs and how fast, for each vertex of the water mesh. */
internal class CgiWaterFlow(n: Int) {
    /** Unit direction the water runs in, on the flat plane of the object. */
    val dirX = FloatArray(n)
    val dirZ = FloatArray(n)

    /** Speed in object units per second. Zero on flat water. */
    val speed = FloatArray(n)

    /** 0 where the water is not painted, 1 inside a painted part, and a fade across its edge. */
    val weight = FloatArray(n)
}

/**
 * Water that runs. Sculpting sets the slope, so the water runs the way the surface falls.
 * Painting sets where it runs: only painted water moves, and unpainted water keeps its usual waves.
 * Flat water has no slope, so nothing runs on it.
 */
internal object CgiWater {
    /** Length of one flowing ripple, in object units. Long enough for the mesh to draw it smoothly. */
    const val RIPPLE = 0.25f

    /** Height of a flowing ripple, in world units. */
    const val AMP = 0.03f

    /** Speed on a steep enough slope, in object units per second. */
    const val RUN = 0.02f

    private val k = 2f * PI.toFloat() / RIPPLE

    /**
     * Works out where the painted water runs, from the sculpted surface. Returns null when no water is painted,
     * the paint does not fit the mesh, or nothing on the painted water slopes.
     */
    fun analyse(mesh: CgiMesh, off: FloatArray?, paint: IntArray?): CgiWaterFlow? {
        val n = mesh.vertexCount
        if (paint == null || paint.size != n || paint.none { it != 0 }) return null
        val p = FloatArray(n * 3) { mesh.pos[it] + (off?.get(it) ?: 0f) }
        // Sum of the face normals at each vertex, all turned to face up
        val nx = FloatArray(n)
        val ny = FloatArray(n)
        val nz = FloatArray(n)
        // How much of each vertex's faces are painted, and how many faces it has
        val share = FloatArray(n)
        val count = FloatArray(n)
        for (t in 0 until mesh.triCount) {
            val a = mesh.tri[t * 3]
            val b = mesh.tri[t * 3 + 1]
            val c = mesh.tri[t * 3 + 2]
            val e1x = p[b * 3] - p[a * 3]
            val e1y = p[b * 3 + 1] - p[a * 3 + 1]
            val e1z = p[b * 3 + 2] - p[a * 3 + 2]
            val e2x = p[c * 3] - p[a * 3]
            val e2y = p[c * 3 + 1] - p[a * 3 + 1]
            val e2z = p[c * 3 + 2] - p[a * 3 + 2]
            var fx = e1y * e2z - e1z * e2y
            var fy = e1z * e2x - e1x * e2z
            var fz = e1x * e2y - e1y * e2x
            if (fy < 0f) {
                fx = -fx; fy = -fy; fz = -fz
            }
            val painted = ((if (paint[a] != 0) 1 else 0) + (if (paint[b] != 0) 1 else 0) + (if (paint[c] != 0) 1 else 0)) / 3f
            for (j in 0..2) {
                val v = when (j) {
                    0 -> a
                    1 -> b
                    else -> c
                }
                nx[v] += fx
                ny[v] += fy
                nz[v] += fz
                share[v] += painted
                count[v] += 1f
            }
        }
        val f = CgiWaterFlow(n)
        var any = false
        for (v in 0 until n) {
            if (count[v] <= 0f) continue
            val w = share[v] / count[v]
            // Water runs downhill, and a surface that faces up has its downhill side in the horizontal part of its normal
            val hl = sqrt(nx[v] * nx[v] + nz[v] * nz[v])
            val len = sqrt(hl * hl + ny[v] * ny[v])
            if (hl < 1e-6f || len < 1e-9f) continue
            f.dirX[v] = nx[v] / hl
            f.dirZ[v] = nz[v] / hl
            f.speed[v] = RUN * min(1f, hl / len * 2f)
            f.weight[v] = w
            if (w > 0f) any = true
        }
        return if (any) f else null
    }

    /** Height that flowing water adds at vertex v, at local position (x, z), at this time. */
    fun wave(f: CgiWaterFlow, v: Int, x: Float, z: Float, time: Float): Float {
        val w = f.weight[v]
        if (w <= 0f || f.speed[v] <= 0f) return 0f
        val along = x * f.dirX[v] + z * f.dirZ[v]
        return w * AMP * sin(k * (along - f.speed[v] * time))
    }
}
