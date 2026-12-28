package com.example.videoeditor

import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Writes the reconstructed points as a PLY model for the CGI studio. Each point becomes a small tetrahedron
 * in the colour of the photo it was first seen in. It is a rough point cloud, not a surface yet.
 */
internal object ScanExport {
    const val OUTPUT = "scan.ply"
    private const val MAX_POINTS = 4000
    private const val SIZE_SHARE = 0.006

    fun write(dir: File): Boolean {
        val sparse = runCatching { JSONObject(File(dir, ScanReconstruct.OUTPUT).readText()) }.getOrNull() ?: return false
        val matches = runCatching { JSONObject(File(dir, ScanMatcher.OUTPUT).readText()) }.getOrNull() ?: return false
        val frames = matches.getJSONArray("frames")
        val pts = sparse.getJSONArray("points")
        val obs = sparse.getJSONArray("observations")
        val n = pts.length()
        if (n == 0) return false

        // The first photo that saw each point gives its colour
        val firstObs = arrayOfNulls<JSONArray>(n)
        for (i in 0 until obs.length()) {
            val o = obs.getJSONArray(i)
            val id = o.getInt(0)
            if (firstObs[id] == null) firstObs[id] = o
        }
        val stride = max(1, n / MAX_POINTS)
        val chosen = (0 until n step stride).filter { firstObs[it] != null }
        if (chosen.isEmpty()) return false

        val colours = IntArray(n) { 0xFFB0B0B0.toInt() }
        val byFrame = HashMap<Int, MutableList<Int>>()
        for (id in chosen) byFrame.getOrPut(firstObs[id]!!.getInt(1)) { mutableListOf() }.add(id)
        for ((frame, ids) in byFrame) {
            val info = frames.getJSONObject(frame)
            val img = Imgcodecs.imread(File(dir, info.getString("name")).absolutePath, Imgcodecs.IMREAD_REDUCED_COLOR_4)
            if (img.empty()) continue
            for (id in ids) {
                val o = firstObs[id]!!
                val x = ((o.getDouble(2) / info.getInt("width")) * img.cols()).toInt().coerceIn(0, img.cols() - 1)
                val y = ((o.getDouble(3) / info.getInt("height")) * img.rows()).toInt().coerceIn(0, img.rows() - 1)
                val px: DoubleArray = img.get(y, x) ?: continue
                colours[id] = (0xFF shl 24) or (px[2].toInt() shl 16) or (px[1].toInt() shl 8) or px[0].toInt()
            }
            img.release()
        }

        // A tetrahedron around each point, sized by the extent of the cloud
        var lo = doubleArrayOf(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE)
        var hi = doubleArrayOf(-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE)
        for (id in chosen) for (k in 0..2) {
            lo[k] = minOf(lo[k], pts.getJSONArray(id).getDouble(k))
            hi[k] = maxOf(hi[k], pts.getJSONArray(id).getDouble(k))
        }
        val diag = sqrt((0..2).sumOf { (hi[it] - lo[it]) * (hi[it] - lo[it]) })
        val s = max(diag * SIZE_SHARE, 1e-6)

        val body = StringBuilder()
        var vertices = 0
        val faces = StringBuilder()
        for (id in chosen) {
            val p = pts.getJSONArray(id)
            val x = p.getDouble(0); val y = p.getDouble(1); val z = p.getDouble(2)
            val corners = arrayOf(
                doubleArrayOf(x + s, y + s, z + s), doubleArrayOf(x + s, y - s, z - s),
                doubleArrayOf(x - s, y + s, z - s), doubleArrayOf(x - s, y - s, z + s)
            )
            val c = colours[id]
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            for (q in corners) body.append(q[0]).append(' ').append(q[1]).append(' ').append(q[2]).append(' ')
                .append(r).append(' ').append(g).append(' ').append(b).append('\n')
            val base = vertices
            // Each face is turned to point away from the centre of the tetrahedron
            val centre = doubleArrayOf(x, y, z)
            val tris = listOf(intArrayOf(0, 1, 2), intArrayOf(0, 3, 1), intArrayOf(0, 2, 3), intArrayOf(1, 3, 2))
            for (t in tris) {
                val a = corners[t[0]]; val bb = corners[t[1]]; val cc = corners[t[2]]
                val nrm = cross(sub(bb, a), sub(cc, a))
                val mid = DoubleArray(3) { (a[it] + bb[it] + cc[it]) / 3.0 - centre[it] }
                val order = if (nrm[0] * mid[0] + nrm[1] * mid[1] + nrm[2] * mid[2] < 0) intArrayOf(t[0], t[2], t[1]) else t
                faces.append("3 ").append(base + order[0]).append(' ').append(base + order[1]).append(' ').append(base + order[2]).append('\n')
            }
            vertices += 4
        }

        val header = "ply\nformat ascii 1.0\nelement vertex $vertices\n" +
            "property float x\nproperty float y\nproperty float z\n" +
            "property uchar red\nproperty uchar green\nproperty uchar blue\n" +
            "element face ${vertices / 4 * 4}\nproperty list uchar int vertex_indices\nend_header\n"
        val target = File(dir, OUTPUT)
        val temp = File(dir, "$OUTPUT.tmp")
        temp.writeText(header + body.toString() + faces.toString())
        return temp.renameTo(target)
    }

    private fun sub(a: DoubleArray, b: DoubleArray) = DoubleArray(3) { a[it] - b[it] }

    private fun cross(a: DoubleArray, b: DoubleArray) = doubleArrayOf(
        a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]
    )
}
