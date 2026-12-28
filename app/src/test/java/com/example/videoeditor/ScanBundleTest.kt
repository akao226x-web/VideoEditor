package com.example.videoeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.sqrt

class ScanBundleTest {
    private val f = 500.0

    private fun normalize(v: DoubleArray): DoubleArray {
        val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])
        return doubleArrayOf(v[0] / l, v[1] / l, v[2] / l)
    }

    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
    )

    /** A camera at [c] looking at the origin: rotation (rows x, y, z) and translation -R c. */
    private fun lookAt(c: DoubleArray): Pair<DoubleArray, DoubleArray> {
        val z = normalize(doubleArrayOf(-c[0], -c[1], -c[2]))
        val x = normalize(cross(z, doubleArrayOf(0.0, 1.0, 0.0)))
        val y = cross(z, x)
        val r = doubleArrayOf(x[0], x[1], x[2], y[0], y[1], y[2], z[0], z[1], z[2])
        val t = doubleArrayOf(
            -(r[0] * c[0] + r[1] * c[1] + r[2] * c[2]),
            -(r[3] * c[0] + r[4] * c[1] + r[5] * c[2]),
            -(r[6] * c[0] + r[7] * c[1] + r[8] * c[2])
        )
        return r to t
    }

    private class Scene(
        val rot: Array<DoubleArray?>, val tr: Array<DoubleArray?>,
        val points: List<DoubleArray>, val obs: List<ScanBundle.Obs>
    )

    private fun scene(cams: Int, points: Int, noisePx: Double, seed: Long): Scene {
        val rnd = Random(seed)
        val pts = List(points) { doubleArrayOf(rnd.nextDouble() - 0.5, rnd.nextDouble() - 0.5, rnd.nextDouble() - 0.5) }
        val rot = arrayOfNulls<DoubleArray>(cams)
        val tr = arrayOfNulls<DoubleArray>(cams)
        for (c in 0 until cams) {
            val a = 2 * Math.PI * c / cams
            val (r, t) = lookAt(doubleArrayOf(3 * Math.cos(a), 1.0, 3 * Math.sin(a)))
            rot[c] = r
            tr[c] = t
        }
        val obs = ArrayList<ScanBundle.Obs>()
        for (c in 0 until cams) for ((p, x) in pts.withIndex()) {
            val r = rot[c]!!
            val t = tr[c]!!
            val xc = r[0] * x[0] + r[1] * x[1] + r[2] * x[2] + t[0]
            val yc = r[3] * x[0] + r[4] * x[1] + r[5] * x[2] + t[1]
            val zc = r[6] * x[0] + r[7] * x[1] + r[8] * x[2] + t[2]
            obs.add(ScanBundle.Obs(p, c, f * xc / zc + noisePx * rnd.nextGaussian(), f * yc / zc + noisePx * rnd.nextGaussian()))
        }
        return Scene(rot, tr, pts, obs)
    }

    /** The same scene with the cameras (except camera 0) and the points moved away from the truth. */
    private fun disturb(s: Scene, seed: Long, camNoise: Double, pointNoise: Double): Scene {
        val rnd = Random(seed)
        val rot = arrayOfNulls<DoubleArray>(s.rot.size)
        val tr = arrayOfNulls<DoubleArray>(s.tr.size)
        for (c in s.rot.indices) {
            if (c == 0) {
                rot[c] = s.rot[c]; tr[c] = s.tr[c]
                continue
            }
            val w = ScanBundle.rotToVec(s.rot[c]!!)
            val nw = DoubleArray(3) { w[it] + camNoise * rnd.nextGaussian() }
            rot[c] = ScanBundle.vecToRot(nw, 0)
            tr[c] = DoubleArray(3) { s.tr[c]!![it] + camNoise * rnd.nextGaussian() }
        }
        val pts = s.points.map { p -> DoubleArray(3) { p[it] + pointNoise * rnd.nextGaussian() } }
        return Scene(rot, tr, pts, s.obs)
    }

    @Test
    fun rotationVectorRoundTrips() {
        val w = doubleArrayOf(0.3, -0.2, 0.5)
        val back = ScanBundle.rotToVec(ScanBundle.vecToRot(w, 0))
        for (k in 0..2) assertEquals(w[k], back[k], 1e-9)
    }

    @Test
    fun noiselessScenesAreRecovered() {
        val truth = scene(cams = 6, points = 60, noisePx = 0.0, seed = 1)
        val start = disturb(truth, seed = 2, camNoise = 0.02, pointNoise = 0.03)
        val before = ScanBundle.refine(start.rot, start.tr, start.points, start.obs, f, 0.0, 0.0, fixedCam = 0, iterations = 0)
        val after = ScanBundle.refine(start.rot, start.tr, start.points, start.obs, f, 0.0, 0.0, fixedCam = 0)
        assertTrue("error did not fall: ${before.rms} -> ${after.rms}", after.rms < before.rms)
        assertTrue("noiseless error still ${after.rms} px", after.rms < 0.05)
        var worst = 0.0
        for ((p, x) in truth.points.withIndex()) for (k in 0..2) worst = maxOf(worst, Math.abs(after.points[p][k] - x[k]))
        assertTrue("points off by $worst", worst < 0.02)
    }

    @Test
    fun noisyScenesImproveAndStayNearTheNoise() {
        val truth = scene(cams = 8, points = 80, noisePx = 0.5, seed = 3)
        val start = disturb(truth, seed = 4, camNoise = 0.02, pointNoise = 0.03)
        val before = ScanBundle.refine(start.rot, start.tr, start.points, start.obs, f, 0.0, 0.0, fixedCam = 0, iterations = 0)
        val after = ScanBundle.refine(start.rot, start.tr, start.points, start.obs, f, 0.0, 0.0, fixedCam = 0)
        assertTrue("error did not fall: ${before.rms} -> ${after.rms}", after.rms < before.rms)
        assertTrue("error ${after.rms} px is far above the 0.5 px noise", after.rms < 1.0)
    }
}
