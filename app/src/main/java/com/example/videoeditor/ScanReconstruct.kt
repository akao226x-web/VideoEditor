package com.example.videoeditor

import org.json.JSONArray
import org.json.JSONObject
import org.opencv.android.OpenCVLoader
import org.opencv.calib3d.Calib3d
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.MatOfPoint2f
import org.opencv.core.MatOfPoint3f
import org.opencv.core.Point
import org.opencv.core.Point3
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Stage 3 of the 3D scan: where each photo was taken, and where the matched points are in space.
 * It starts from the pair with the most matches, adds the other photos one by one (PnP), and triangulates new points.
 * The focal length is a guess (1.2 × the long side) and there is no bundle adjustment yet, so the result is rough.
 */
internal object ScanReconstruct {
    const val OUTPUT = "sparse.json"
    private const val MIN_INLIERS = 12

    /** Focal lengths tried, as a share of the long side. A phone camera with a 65 to 75 degree view is about 0.65 to 0.8. */
    private val FOCAL_FACTORS = doubleArrayOf(0.6, 0.7, 0.8, 0.95, 1.2)

    private class Solution(
        val focal: Double,
        val error: Double,
        val rot: Array<DoubleArray?>,
        val tr: Array<DoubleArray?>,
        val points: List<DoubleArray>,
        val obs: List<ScanBundle.Obs>,
        val fixedCam: Int,
        val cameraCount: Int
    )

    /** Matched points of photos [a] and [b]: pa and pb hold u, v pairs; the count is the number of pairs. */
    private class Link(val a: Int, val b: Int, val pa: DoubleArray, val pb: DoubleArray) {
        val count: Int get() = pa.size / 2
    }

    /** Reconstructs the scan for each focal length tried and keeps the one with the smallest reprojection error. */
    fun run(dir: File): Boolean {
        if (!OpenCVLoader.initLocal()) return false
        val json = runCatching { JSONObject(File(dir, ScanMatcher.OUTPUT).readText()) }.getOrNull() ?: return false
        val frames = json.getJSONArray("frames")
        if (frames.length() < 2) return false
        val w = frames.getJSONObject(0).getInt("width")
        val h = frames.getJSONObject(0).getInt("height")
        var best: Solution? = null
        for (factor in FOCAL_FACTORS) {
            val sol = solve(json, w, h, factor * max(w, h)) ?: continue
            if (sol.cameraCount < 2) continue
            if (best == null || sol.error < best.error) best = sol
        }
        val b = best ?: return false
        val res = ScanBundle.refine(b.rot, b.tr, b.points, b.obs, b.focal, w / 2.0, h / 2.0, b.fixedCam)
        val cameras = JSONArray()
        for (c in res.rot.indices) {
            val r = res.rot[c] ?: continue
            cameras.put(JSONObject().put("frame", c).put("R", JSONArray(r.toList())).put("t", JSONArray(res.tr[c]!!.toList())))
        }
        val pts = JSONArray()
        for (p in res.points) pts.put(JSONArray(p.toList()))
        val obs = JSONArray()
        for (ob in b.obs) obs.put(JSONArray(listOf(ob.point, ob.cam, ob.u, ob.v)))
        File(dir, OUTPUT).writeText(
            JSONObject()
                .put("focal", b.focal)
                .put("error", res.rms)
                .put("error_before_adjustment", b.error)
                .put("cameras", cameras).put("points", pts).put("observations", obs)
                .toString()
        )
        val ok = cameras.length() >= 2
        if (ok) ScanExport.write(dir)
        return ok
    }

    /** One reconstruction with the focal length [f]. */
    private fun solve(json: JSONObject, w: Int, h: Int, f: Double): Solution? {
        val n = json.getJSONArray("frames").length()
        val k = doubleArrayOf(f, 0.0, w / 2.0, 0.0, f, h / 2.0, 0.0, 0.0, 1.0)
        val km = Mat(3, 3, CvType.CV_64F).apply { put(0, 0, *k) }

        val links = ArrayList<Link>()
        val all = json.getJSONArray("pairs")
        for (i in 0 until all.length()) {
            val p = all.getJSONObject(i)
            val pts = p.getJSONArray("points")
            val a = DoubleArray(pts.length() / 2 * 2)
            val b = DoubleArray(a.size)
            for (j in 0 until pts.length() / 4) {
                a[j * 2] = pts.getDouble(j * 4); a[j * 2 + 1] = pts.getDouble(j * 4 + 1)
                b[j * 2] = pts.getDouble(j * 4 + 2); b[j * 2 + 1] = pts.getDouble(j * 4 + 3)
            }
            links.add(Link(p.getInt("a"), p.getInt("b"), a, b))
        }
        if (links.isEmpty()) return null

        // Start from the pair with the most matches; its camera poses come from the essential matrix
        val first = links.indices.maxBy { links[it].count }
        val p0 = links[first]
        val a0 = MatOfPoint2f(*points(p0.pa))
        val b0 = MatOfPoint2f(*points(p0.pb))
        // Essential matrix from the points (RANSAC); the inliers are the points that pass the epipolar check
        val e = Calib3d.findEssentialMat(a0, b0, km, Calib3d.RANSAC, 0.999, 1.0, 1000)
        if (e.empty()) return null
        val ed = matToArray(e, 3, 3)
        val rRel = Mat()
        val tRel = Mat()
        val mask0 = Mat()
        Calib3d.recoverPose(e, a0, b0, km, rRel, tRel, mask0)
        if (mask0.rows() != p0.count) return null
        // Keep only the inliers of the initial pair: in front of both cameras and within about a pixel of the epipolar line
        val keepA = ArrayList<Double>(); val keepB = ArrayList<Double>()
        for (i in 0 until p0.count) {
            val a = Point(p0.pa[i * 2], p0.pa[i * 2 + 1])
            val b = Point(p0.pb[i * 2], p0.pb[i * 2 + 1])
            val inFront = (mask0.get(i, 0)?.get(0) ?: 0.0) != 0.0
            if (inFront && sampson(ed, w / 2.0, h / 2.0, f, a, b) < 1.0 / f) {
                keepA.add(a.x); keepA.add(a.y)
                keepB.add(b.x); keepB.add(b.y)
            }
        }
        if (keepA.size / 2 < MIN_INLIERS) return null
        links[first] = Link(p0.a, p0.b, keepA.toDoubleArray(), keepB.toDoubleArray())

        val rot = arrayOfNulls<DoubleArray>(n)
        val tr = arrayOfNulls<DoubleArray>(n)
        rot[p0.a] = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        tr[p0.a] = DoubleArray(3)
        rot[p0.b] = matToArray(rRel, 3, 3)
        tr[p0.b] = matToArray(tRel, 3, 1)

        val index = Array(n) { HashMap<Pair<Double, Double>, Int>() }
        val points3d = ArrayList<DoubleArray>()
        val observations = ArrayList<ScanBundle.Obs>()
        val done = BooleanArray(links.size)

        var progress = true
        while (progress) {
            progress = false
            for (c in 0 until n) {
                if (rot[c] != null) continue
                val x = links.firstOrNull { (it.a == c && rot[it.b] != null) || (it.b == c && rot[it.a] != null) }
                    ?.let { if (it.a == c) it.b else it.a } ?: continue
                if (register(c, x, links, index, points3d, km, k, rot, tr)) progress = true
            }
            for ((i, link) in links.withIndex()) {
                if (done[i] || rot[link.a] == null || rot[link.b] == null) continue
                done[i] = true
                addPoints(link, rot, tr, k, index, points3d, observations)
            }
        }

        // Reprojection error: how far each recorded point lands from where it was seen, in pixels
        var sum = 0.0
        var count = 0
        for (ob in observations) {
            val r = rot[ob.cam] ?: continue
            val t = tr[ob.cam] ?: continue
            val x = points3d[ob.point]
            val zc = r[6] * x[0] + r[7] * x[1] + r[8] * x[2] + t[2]
            if (zc <= 1e-9) {
                sum += 1e4
                count++
                continue
            }
            val xc = r[0] * x[0] + r[1] * x[1] + r[2] * x[2] + t[0]
            val yc = r[3] * x[0] + r[4] * x[1] + r[5] * x[2] + t[1]
            sum += hypot(f * xc / zc + w / 2.0 - ob.u, f * yc / zc + h / 2.0 - ob.v)
            count++
        }
        val error = if (count > 0) sum / count else Double.MAX_VALUE
        return Solution(f, error, rot, tr, points3d, observations, p0.a, rot.count { it != null })
    }

    /** Places photo [c] with PnP from the points it shares with the placed photo [x]. */
    private fun register(
        c: Int, x: Int, links: List<Link>, index: Array<HashMap<Pair<Double, Double>, Int>>,
        points3d: List<DoubleArray>, km: Mat, k: DoubleArray, rot: Array<DoubleArray?>, tr: Array<DoubleArray?>
    ): Boolean {
        val objects = ArrayList<Point3>()
        val image = ArrayList<Point>()
        for (link in links) {
            if (!((link.a == x && link.b == c) || (link.a == c && link.b == x))) continue
            val xs = if (link.a == x) link.pa else link.pb
            val cs = if (link.a == x) link.pb else link.pa
            for (i in 0 until link.count) {
                val id = index[x][Pair(xs[i * 2], xs[i * 2 + 1])] ?: continue
                val p = points3d[id]
                objects.add(Point3(p[0], p[1], p[2]))
                image.add(Point(cs[i * 2], cs[i * 2 + 1]))
            }
        }
        if (objects.size < MIN_INLIERS) return false
        val rvec = Mat()
        val tvec = Mat()
        val inliers = Mat()
        val ok = Calib3d.solvePnPRansac(
            MatOfPoint3f(*objects.toTypedArray()), MatOfPoint2f(*image.toTypedArray()), km, MatOfDouble(),
            rvec, tvec, false, 300, 4.0f, 0.999, inliers
        )
        if (!ok || inliers.rows() < MIN_INLIERS) return false
        val rm = Mat()
        Calib3d.Rodrigues(rvec, rm)
        rot[c] = matToArray(rm, 3, 3)
        tr[c] = matToArray(tvec, 3, 1)
        return true
    }

    /** Points seen by both photos of [link] become 3D points; points already known keep their place. */
    private fun addPoints(
        link: Link, rot: Array<DoubleArray?>, tr: Array<DoubleArray?>, k: DoubleArray,
        index: Array<HashMap<Pair<Double, Double>, Int>>, points3d: MutableList<DoubleArray>, observations: MutableList<ScanBundle.Obs>
    ) {
        val a = link.a
        val b = link.b
        val fresh = ArrayList<Int>()
        for (i in 0 until link.count) {
            val ka = Pair(link.pa[i * 2], link.pa[i * 2 + 1])
            val kb = Pair(link.pb[i * 2], link.pb[i * 2 + 1])
            val ia = index[a][ka]
            val ib = index[b][kb]
            when {
                ia != null && ib == null -> index[b][kb] = ia
                ib != null && ia == null -> index[a][ka] = ib
                ia == null && ib == null -> fresh.add(i)
            }
        }
        if (fresh.isEmpty()) return
        val pa = projection(k, rot[a]!!, tr[a]!!)
        val pb = projection(k, rot[b]!!, tr[b]!!)
        val a2 = fresh.map { Point(link.pa[it * 2], link.pa[it * 2 + 1]) }
        val b2 = fresh.map { Point(link.pb[it * 2], link.pb[it * 2 + 1]) }
        val xs = triangulate(pa, pb, a2, b2)
        for ((j, i) in fresh.withIndex()) {
            val x = xs[j]
            if (!inFront(rot[a]!!, tr[a]!!, x) || !inFront(rot[b]!!, tr[b]!!, x)) continue
            val id = points3d.size
            points3d.add(x)
            val ka = Pair(link.pa[i * 2], link.pa[i * 2 + 1])
            val kb = Pair(link.pb[i * 2], link.pb[i * 2 + 1])
            index[a][ka] = id
            index[b][kb] = id
            observations.add(ScanBundle.Obs(id, a, ka.first, ka.second))
            observations.add(ScanBundle.Obs(id, b, kb.first, kb.second))
        }
    }

    /** Distance of a match from the epipolar constraint (Sampson error), in normalised image units. */
    private fun sampson(e: DoubleArray, cx: Double, cy: Double, f: Double, a: Point, b: Point): Double {
        val x1 = (a.x - cx) / f
        val y1 = (a.y - cy) / f
        val x2 = (b.x - cx) / f
        val y2 = (b.y - cy) / f
        val ex1 = doubleArrayOf(e[0] * x1 + e[1] * y1 + e[2], e[3] * x1 + e[4] * y1 + e[5], e[6] * x1 + e[7] * y1 + e[8])
        val etx2 = doubleArrayOf(e[0] * x2 + e[3] * y2 + e[6], e[1] * x2 + e[4] * y2 + e[7])
        val num = x2 * ex1[0] + y2 * ex1[1] + ex1[2]
        val den = sqrt(ex1[0] * ex1[0] + ex1[1] * ex1[1] + etx2[0] * etx2[0] + etx2[1] * etx2[1])
        return if (den > 1e-12) abs(num) / den else Double.MAX_VALUE
    }

    private fun inFront(r: DoubleArray, t: DoubleArray, x: DoubleArray): Boolean =
        r[6] * x[0] + r[7] * x[1] + r[8] * x[2] + t[2] > 0.0

    /** K [R | t], a 3 × 4 projection matrix. */
    private fun projection(k: DoubleArray, r: DoubleArray, t: DoubleArray): Mat {
        val p = DoubleArray(12)
        for (i in 0..2) for (j in 0..3) {
            var s = 0.0
            for (m in 0..2) s += k[i * 3 + m] * (if (j < 3) r[m * 3 + j] else t[m])
            p[i * 4 + j] = s
        }
        return Mat(3, 4, CvType.CV_64F).apply { put(0, 0, *p) }
    }

    private fun triangulate(p1: Mat, p2: Mat, a: List<Point>, b: List<Point>): List<DoubleArray> {
        val n = a.size
        val x1 = Mat(2, n, CvType.CV_64F)
        val x2 = Mat(2, n, CvType.CV_64F)
        for (i in 0 until n) {
            x1.put(0, i, a[i].x); x1.put(1, i, a[i].y)
            x2.put(0, i, b[i].x); x2.put(1, i, b[i].y)
        }
        val out = Mat()
        Calib3d.triangulatePoints(p1, p2, x1, x2, out)
        return (0 until n).map { i ->
            val w = out.get(3, i)[0]
            doubleArrayOf(out.get(0, i)[0] / w, out.get(1, i)[0] / w, out.get(2, i)[0] / w)
        }
    }

    private fun points(flat: DoubleArray): Array<Point> = Array(flat.size / 2) { Point(flat[it * 2], flat[it * 2 + 1]) }

    private fun matToArray(m: Mat, rows: Int, cols: Int): DoubleArray =
        DoubleArray(rows * cols) { m.get(it / cols, it % cols)[0] }
}
