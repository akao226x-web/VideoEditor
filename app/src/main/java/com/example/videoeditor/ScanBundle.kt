package com.example.videoeditor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bundle adjustment for the 3D scan: moves the camera poses and the 3D points together so the points land where
 * they were seen. Levenberg-Marquardt with the Schur complement: the points are eliminated one at a time, and only
 * the camera system is solved densely. The focal length and principal point stay fixed; one camera is fixed as well,
 * so the scene keeps its place and scale. Pure Kotlin, tested on the JVM with synthetic scenes.
 */
internal object ScanBundle {
    /** One observation: point [point] was seen by camera [cam] at pixel (u, v). */
    class Obs(val point: Int, val cam: Int, val u: Double, val v: Double)

    /** Refined poses (row-major 3x3 rotations and translations per camera index), points and the RMS error in pixels. */
    class Result(val rot: Array<DoubleArray?>, val tr: Array<DoubleArray?>, val points: List<DoubleArray>, val rms: Double)

    fun refine(
        rot: Array<DoubleArray?>, tr: Array<DoubleArray?>, points: List<DoubleArray>, obs: List<Obs>,
        f: Double, cx: Double, cy: Double, fixedCam: Int, iterations: Int = 30
    ): Result {
        val nCam = rot.size
        val np = points.size
        val used = obs.filter { it.cam in 0 until nCam && rot[it.cam] != null && it.point in 0 until np }
        // Camera parameters: rotation vector and translation, 6 per registered camera
        val slot = IntArray(nCam) { -1 }
        var nCamSlots = 0
        for (c in 0 until nCam) if (rot[c] != null) slot[c] = nCamSlots++
        val uslot = IntArray(nCam) { -1 }
        var nu = 0
        for (c in 0 until nCam) if (slot[c] >= 0 && c != fixedCam) uslot[c] = nu++
        val cp = DoubleArray(6 * nCamSlots)
        for (c in 0 until nCam) {
            val s = slot[c]
            if (s < 0) continue
            val w = rotToVec(rot[c]!!)
            for (k in 0..2) cp[s * 6 + k] = w[k]
            for (k in 0..2) cp[s * 6 + 3 + k] = tr[c]!![k]
        }
        val pp = DoubleArray(3 * np)
        for (p in 0 until np) for (k in 0..2) pp[p * 3 + k] = points[p][k]

        val r0 = DoubleArray(2)
        val r1 = DoubleArray(2)
        val jc = DoubleArray(12)
        val jp = DoubleArray(6)

        fun cost(): Double {
            var sum = 0.0
            for (ob in used) {
                residual(ob, cp, slot[ob.cam] * 6, pp, ob.point * 3, f, cx, cy, r0)
                sum += r0[0] * r0[0] + r0[1] * r0[1]
            }
            return sum
        }

        var lambda = 1e-3
        var current = cost()
        for (iter in 0 until iterations) {
            val mc = 6 * nu
            val u = DoubleArray(mc * mc)
            val gc = DoubleArray(mc)
            val v = DoubleArray(9 * np)
            val gp = DoubleArray(3 * np)
            val w = arrayOfNulls<HashMap<Int, DoubleArray>>(np)

            for (ob in used) {
                val p = ob.point
                val ci = uslot[ob.cam]
                residual(ob, cp, slot[ob.cam] * 6, pp, p * 3, f, cx, cy, r0)
                numericJacobians(ob, cp, slot[ob.cam] * 6, pp, p * 3, ci >= 0, f, cx, cy, r0, r1, jc, jp)
                // Point block
                for (a in 0..2) for (b in 0..2) {
                    var s = 0.0
                    for (row in 0..1) s += jp[row * 3 + a] * jp[row * 3 + b]
                    v[p * 9 + a * 3 + b] += s
                }
                for (a in 0..2) {
                    var s = 0.0
                    for (row in 0..1) s += jp[row * 3 + a] * r0[row]
                    gp[p * 3 + a] += s
                }
                if (ci < 0) continue
                // Camera block
                for (a in 0..5) {
                    var s = 0.0
                    for (row in 0..1) s += jc[row * 6 + a] * r0[row]
                    gc[ci * 6 + a] += s
                    for (b in 0..5) {
                        var t = 0.0
                        for (row in 0..1) t += jc[row * 6 + a] * jc[row * 6 + b]
                        u[(ci * 6 + a) * mc + ci * 6 + b] += t
                    }
                }
                // Camera-point block, summed per point and camera
                val map = w[p] ?: HashMap<Int, DoubleArray>().also { w[p] = it }
                val block = map.getOrPut(ci) { DoubleArray(18) }
                for (a in 0..5) for (b in 0..2) {
                    var s = 0.0
                    for (row in 0..1) s += jc[row * 6 + a] * jp[row * 3 + b]
                    block[a * 3 + b] += s
                }
            }

            var accepted = false
            var attempts = 0
            while (!accepted && attempts < 8) {
                attempts++
                val s = u.copyOf()
                for (i in 0 until mc) s[i * mc + i] += lambda * (1.0 + s[i * mc + i])
                val rhs = DoubleArray(mc) { -gc[it] }
                val inv = arrayOfNulls<DoubleArray>(np)
                val vdamp = v.copyOf()
                for (p in 0 until np) {
                    for (k in 0..2) vdamp[p * 9 + k * 3 + k] += lambda * (1.0 + vdamp[p * 9 + k * 3 + k])
                    inv[p] = inverse3(vdamp, p * 9)
                }
                for (p in 0 until np) {
                    val iv = inv[p] ?: continue
                    val map = w[p] ?: continue
                    val tmp = DoubleArray(3) { a -> (0..2).sumOf { b -> iv[a * 3 + b] * gp[p * 3 + b] } }
                    for ((ci, wb) in map) {
                        for (a in 0..5) rhs[ci * 6 + a] += (0..2).sumOf { b -> wb[a * 3 + b] * tmp[b] }
                    }
                    for ((ci, wi) in map) {
                        // M = Wi * inv
                        val m = DoubleArray(18)
                        for (a in 0..5) for (c in 0..2) m[a * 3 + c] = (0..2).sumOf { b -> wi[a * 3 + b] * iv[b * 3 + c] }
                        for ((cj, wj) in map) {
                            for (a in 0..5) for (d in 0..5) {
                                var t = 0.0
                                for (c in 0..2) t += m[a * 3 + c] * wj[d * 3 + c]
                                s[(ci * 6 + a) * mc + cj * 6 + d] -= t
                            }
                        }
                    }
                }
                val dc = if (mc > 0) solveSpd(s, rhs, mc) else DoubleArray(0)
                if (mc > 0 && dc == null) {
                    lambda *= 10.0
                    continue
                }
                val dcv = dc ?: DoubleArray(0)
                val dp = DoubleArray(3 * np)
                for (p in 0 until np) {
                    val iv = inv[p] ?: continue
                    val map = w[p]
                    val tmp = DoubleArray(3)
                    for (b in 0..2) {
                        var t = -gp[p * 3 + b]
                        if (map != null) for ((ci, wb) in map) for (a in 0..5) t -= wb[a * 3 + b] * dcv[ci * 6 + a]
                        tmp[b] = t
                    }
                    for (a in 0..2) dp[p * 3 + a] = (0..2).sumOf { b -> iv[a * 3 + b] * tmp[b] }
                }
                // Try the step; keep it only when the error goes down
                val savedC = cp.copyOf()
                val savedP = pp.copyOf()
                for (c in 0 until nCam) {
                    val k = uslot[c]
                    if (k < 0) continue
                    for (a in 0..5) cp[slot[c] * 6 + a] += dcv[k * 6 + a]
                }
                for (i in pp.indices) pp[i] += dp[i]
                val next = cost()
                if (next < current) {
                    current = next
                    lambda = max(lambda / 3.0, 1e-9)
                    accepted = true
                } else {
                    savedC.copyInto(cp)
                    savedP.copyInto(pp)
                    lambda *= 4.0
                }
            }
            if (!accepted) break
        }

        val outRot = arrayOfNulls<DoubleArray>(nCam)
        val outTr = arrayOfNulls<DoubleArray>(nCam)
        for (c in 0 until nCam) {
            val s = slot[c]
            if (s < 0) continue
            outRot[c] = vecToRot(cp, s * 6)
            outTr[c] = DoubleArray(3) { cp[s * 6 + 3 + it] }
        }
        val outPoints = List(np) { p -> DoubleArray(3) { pp[p * 3 + it] } }
        val rms = if (used.isNotEmpty()) sqrt(current / (2.0 * used.size)) else 0.0
        return Result(outRot, outTr, outPoints, rms)
    }

    /** Pixel residual (observed minus predicted) of one observation. */
    private fun residual(ob: Obs, cp: DoubleArray, camOff: Int, pp: DoubleArray, ptOff: Int, f: Double, cx: Double, cy: Double, out: DoubleArray) {
        val r = vecToRot(cp, camOff)
        val x = pp[ptOff]; val y = pp[ptOff + 1]; val z = pp[ptOff + 2]
        val xc = r[0] * x + r[1] * y + r[2] * z + cp[camOff + 3]
        val yc = r[3] * x + r[4] * y + r[5] * z + cp[camOff + 4]
        val zc = r[6] * x + r[7] * y + r[8] * z + cp[camOff + 5]
        if (zc <= 1e-9) {
            out[0] = 1e4
            out[1] = 1e4
            return
        }
        out[0] = ob.u - (f * xc / zc + cx)
        out[1] = ob.v - (f * yc / zc + cy)
    }

    /** Numerical derivatives of the residual with respect to the camera (when [needCam]) and the point. */
    private fun numericJacobians(
        ob: Obs, cp: DoubleArray, camOff: Int, pp: DoubleArray, ptOff: Int, needCam: Boolean,
        f: Double, cx: Double, cy: Double, r0: DoubleArray, r1: DoubleArray, jc: DoubleArray, jp: DoubleArray
    ) {
        val eps = 1e-6
        for (k in 0..2) {
            val keep = pp[ptOff + k]
            pp[ptOff + k] = keep + eps
            residual(ob, cp, camOff, pp, ptOff, f, cx, cy, r1)
            pp[ptOff + k] = keep
            for (row in 0..1) jp[row * 3 + k] = (r1[row] - r0[row]) / eps
        }
        if (!needCam) return
        for (k in 0..5) {
            val keep = cp[camOff + k]
            cp[camOff + k] = keep + eps
            residual(ob, cp, camOff, pp, ptOff, f, cx, cy, r1)
            cp[camOff + k] = keep
            for (row in 0..1) jc[row * 6 + k] = (r1[row] - r0[row]) / eps
        }
    }

    /** Inverse of the 3x3 block at [off] (row-major), or null when it is singular. */
    private fun inverse3(m: DoubleArray, off: Int): DoubleArray? {
        val a = m[off]; val b = m[off + 1]; val c = m[off + 2]
        val d = m[off + 3]; val e = m[off + 4]; val f = m[off + 5]
        val g = m[off + 6]; val h = m[off + 7]; val i = m[off + 8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (abs(det) < 1e-18) return null
        val k = 1.0 / det
        return doubleArrayOf(
            (e * i - f * h) * k, (c * h - b * i) * k, (b * f - c * e) * k,
            (f * g - d * i) * k, (a * i - c * g) * k, (c * d - a * f) * k,
            (d * h - e * g) * k, (b * g - a * h) * k, (a * e - b * d) * k
        )
    }

    /** Solves s x = rhs for a symmetric positive definite n x n matrix by Cholesky; null when it is not positive definite. */
    private fun solveSpd(s: DoubleArray, rhs: DoubleArray, n: Int): DoubleArray? {
        val l = DoubleArray(n * n)
        for (i in 0 until n) {
            for (j in 0..i) {
                var sum = s[i * n + j]
                for (k in 0 until j) sum -= l[i * n + k] * l[j * n + k]
                if (i == j) {
                    if (sum <= 0.0) return null
                    l[i * n + i] = sqrt(sum)
                } else {
                    l[i * n + j] = sum / l[j * n + j]
                }
            }
        }
        val y = DoubleArray(n)
        for (i in 0 until n) {
            var sum = rhs[i]
            for (k in 0 until i) sum -= l[i * n + k] * y[k]
            y[i] = sum / l[i * n + i]
        }
        val x = DoubleArray(n)
        for (i in n - 1 downTo 0) {
            var sum = y[i]
            for (k in i + 1 until n) sum -= l[k * n + i] * x[k]
            x[i] = sum / l[i * n + i]
        }
        return x
    }

    /** Rotation matrix (row-major) of the rotation vector stored at [off]. */
    fun vecToRot(w: DoubleArray, off: Int): DoubleArray {
        val x = w[off]; val y = w[off + 1]; val z = w[off + 2]
        val theta = sqrt(x * x + y * y + z * z)
        if (theta < 1e-12) return doubleArrayOf(1.0, -z, y, z, 1.0, -x, -y, x, 1.0)
        val kx = x / theta; val ky = y / theta; val kz = z / theta
        val s = sin(theta); val c = 1.0 - cos(theta)
        return doubleArrayOf(
            1.0 - c * (ky * ky + kz * kz), -s * kz + c * kx * ky, s * ky + c * kx * kz,
            s * kz + c * kx * ky, 1.0 - c * (kx * kx + kz * kz), -s * kx + c * ky * kz,
            -s * ky + c * kx * kz, s * kx + c * ky * kz, 1.0 - c * (kx * kx + ky * ky)
        )
    }

    /** Rotation vector of a rotation matrix (row-major). */
    fun rotToVec(r: DoubleArray): DoubleArray {
        val cosT = ((r[0] + r[4] + r[8] - 1.0) / 2.0).coerceIn(-1.0, 1.0)
        val theta = acos(cosT)
        if (theta < 1e-9) return DoubleArray(3)
        if (abs(PI - theta) < 1e-4) {
            // Near a half turn the axis comes from the diagonal
            val x = sqrt(max(0.0, (r[0] + 1.0) / 2.0))
            val y = sqrt(max(0.0, (r[4] + 1.0) / 2.0))
            val z = sqrt(max(0.0, (r[8] + 1.0) / 2.0))
            val sx = if (r[1] + r[3] < 0) -1.0 else 1.0
            val sy = if (r[2] + r[6] < 0) -1.0 else 1.0
            return doubleArrayOf(theta * x, theta * y * sx, theta * z * sy)
        }
        val s = 2.0 * sin(theta)
        return doubleArrayOf(
            (r[7] - r[5]) / s * theta,
            (r[2] - r[6]) / s * theta,
            (r[3] - r[1]) / s * theta
        )
    }
}
