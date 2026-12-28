package com.example.videoeditor

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Clay: a soft mass made by dragging a brush. The mass is every point within [radius] of the path the finger
 * drew. It is turned into a surface with surface nets, so it takes any shape, with no seams between touches.
 */
internal object CgiClay {
    /** Most grid cells along the longest side of the clay's box. */
    const val CELLS = 96

    /** Distance given to grid points no part of the path reaches: they are certainly outside. */
    private const val FAR = 1000f

    // The eight corners of a cell, and the twelve edges between them
    private val CX = intArrayOf(0, 1, 0, 1, 0, 1, 0, 1)
    private val CY = intArrayOf(0, 0, 1, 1, 0, 0, 1, 1)
    private val CZ = intArrayOf(0, 0, 0, 0, 1, 1, 1, 1)
    private val EDGE_A = intArrayOf(0, 2, 4, 6, 0, 1, 4, 5, 0, 1, 2, 3)
    private val EDGE_B = intArrayOf(1, 3, 5, 7, 2, 3, 6, 7, 4, 5, 6, 7)

    /** The surface of the clay drawn along [path] with [radius], in local coordinates. Null when the path is empty. */
    fun mesh(path: List<CgiVec>, radius: Float, floor: Float? = null): CgiMesh? {
        if (path.isEmpty()) return null
        val r = max(radius, 0.01f)
        var lo = path[0]
        var hi = path[0]
        for (p in path) {
            lo = CgiVec(min(lo.x, p.x), min(lo.y, p.y), min(lo.z, p.z))
            hi = CgiVec(max(hi.x, p.x), max(hi.y, p.y), max(hi.z, p.z))
        }
        val pad = r * 1.5f
        val span = max(hi.x - lo.x, max(hi.y - lo.y, hi.z - lo.z)) + 2f * pad
        val h = max(r * 0.4f, span / (CELLS - 1))
        // The grid starts one cell beyond the padding, so the surface is always closed inside it
        val ox = lo.x - pad - h
        val oy = lo.y - pad - h
        val oz = lo.z - pad - h
        val nx = ceil((hi.x - lo.x + 2f * (pad + h)) / h).toInt() + 1
        val ny = ceil((hi.y - lo.y + 2f * (pad + h)) / h).toInt() + 1
        val nz = ceil((hi.z - lo.z + 2f * (pad + h)) / h).toInt() + 1
        fun point(i: Int, j: Int, k: Int) = i + nx * (j + ny * k)

        // The distance from every grid point to the clay: the nearest part of the path, less the radius
        val field = FloatArray(nx * ny * nz) { FAR }
        val segments = if (path.size == 1) listOf(path[0] to path[0]) else path.zipWithNext()
        val reach = r + 1.5f * h
        for ((a, b) in segments) {
            val i0 = floor((min(a.x, b.x) - reach - ox) / h).toInt().coerceIn(0, nx - 1)
            val i1 = ceil((max(a.x, b.x) + reach - ox) / h).toInt().coerceIn(0, nx - 1)
            val j0 = floor((min(a.y, b.y) - reach - oy) / h).toInt().coerceIn(0, ny - 1)
            val j1 = ceil((max(a.y, b.y) + reach - oy) / h).toInt().coerceIn(0, ny - 1)
            val k0 = floor((min(a.z, b.z) - reach - oz) / h).toInt().coerceIn(0, nz - 1)
            val k1 = ceil((max(a.z, b.z) + reach - oz) / h).toInt().coerceIn(0, nz - 1)
            val dx = b.x - a.x
            val dy = b.y - a.y
            val dz = b.z - a.z
            val len2 = dx * dx + dy * dy + dz * dz
            for (k in k0..k1) for (j in j0..j1) for (i in i0..i1) {
                val qx = ox + i * h - a.x
                val qy = oy + j * h - a.y
                val qz = oz + k * h - a.z
                val t = if (len2 > 1e-12f) ((qx * dx + qy * dy + qz * dz) / len2).coerceIn(0f, 1f) else 0f
                val ex = qx - dx * t
                val ey = qy - dy * t
                val ez = qz - dz * t
                val d = sqrt(ex * ex + ey * ey + ez * ez) - r
                val idx = point(i, j, k)
                if (d < field[idx]) field[idx] = d
            }
        }

        // Surface nets: one vertex in each cell the surface passes through, then a quad for each edge it crosses
        val cellVertex = IntArray(field.size) { -1 }
        val pos = Floats(3 * 1024)
        val tri = Ints(3 * 1024)
        val corner = FloatArray(8)
        for (k in 0 until nz - 1) for (j in 0 until ny - 1) for (i in 0 until nx - 1) {
            var inside = 0
            for (c in 0..7) {
                val v = field[point(i + CX[c], j + CY[c], k + CZ[c])]
                corner[c] = v
                if (v < 0f) inside++
            }
            if (inside == 0 || inside == 8) continue
            var sx = 0f
            var sy = 0f
            var sz = 0f
            var n = 0
            for (e in 0 until 12) {
                val a = EDGE_A[e]
                val b = EDGE_B[e]
                val va = corner[a]
                val vb = corner[b]
                if ((va < 0f) == (vb < 0f)) continue
                val t = va / (va - vb)
                sx += CX[a] + t * (CX[b] - CX[a])
                sy += CY[a] + t * (CY[b] - CY[a])
                sz += CZ[a] + t * (CZ[b] - CZ[a])
                n++
            }
            cellVertex[point(i, j, k)] = pos.size / 3
            pos.add(ox + (i + sx / n) * h, oy + (j + sy / n) * h, oz + (k + sz / n) * h)
        }

        // Each grid edge that crosses the surface is closed by a quad of the four cells around it. The cells
        // are listed counter-clockwise seen from the direction the edge points, so the quad faces outward.
        fun quad(a: Int, b: Int, c: Int, d: Int, insideFirst: Boolean) {
            val va = cellVertex[a]; val vb = cellVertex[b]; val vc = cellVertex[c]; val vd = cellVertex[d]
            if (va < 0 || vb < 0 || vc < 0 || vd < 0) return
            if (insideFirst) {
                tri.add3(va, vb, vc); tri.add3(va, vc, vd)
            } else {
                tri.add3(va, vc, vb); tri.add3(va, vd, vc)
            }
        }
        for (k in 1 until nz - 1) for (j in 1 until ny - 1) for (i in 0 until nx - 1) {
            val s = field[point(i, j, k)]
            if ((s < 0f) == (field[point(i + 1, j, k)] < 0f)) continue
            quad(point(i, j - 1, k - 1), point(i, j, k - 1), point(i, j, k), point(i, j - 1, k), s < 0f)
        }
        for (k in 1 until nz - 1) for (j in 0 until ny - 1) for (i in 1 until nx - 1) {
            val s = field[point(i, j, k)]
            if ((s < 0f) == (field[point(i, j + 1, k)] < 0f)) continue
            quad(point(i - 1, j, k - 1), point(i - 1, j, k), point(i, j, k), point(i, j, k - 1), s < 0f)
        }
        for (k in 0 until nz - 1) for (j in 1 until ny - 1) for (i in 1 until nx - 1) {
            val s = field[point(i, j, k)]
            if ((s < 0f) == (field[point(i, j, k + 1)] < 0f)) continue
            quad(point(i - 1, j - 1, k), point(i, j - 1, k), point(i, j, k), point(i - 1, j, k), s < 0f)
        }
        if (tri.size == 0) return null
        val triCount = tri.size / 3
        val points = pos.toArray()
        // Clay that would go under the floor is cut flat on it, so it sits on the ground
        if (floor != null) for (i in 1 until points.size step 3) if (points[i] < floor) points[i] = floor
        return CgiMesh(points, tri.toArray(), IntArray(triCount), BooleanArray(triCount) { true }, false)
    }

    /** A list of whole numbers that grows as it is filled. */
    private class Ints(capacity: Int) {
        private var data = IntArray(capacity)
        var size = 0
            private set

        fun add3(a: Int, b: Int, c: Int) {
            if (size + 3 > data.size) data = data.copyOf(data.size * 2)
            data[size] = a; data[size + 1] = b; data[size + 2] = c
            size += 3
        }

        fun toArray(): IntArray = data.copyOf(size)
    }

    /** A list of decimal numbers that grows as it is filled. */
    private class Floats(capacity: Int) {
        private var data = FloatArray(capacity)
        var size = 0
            private set

        fun add(x: Float, y: Float, z: Float) {
            if (size + 3 > data.size) data = data.copyOf(data.size * 2)
            data[size] = x; data[size + 1] = y; data[size + 2] = z
            size += 3
        }

        fun toArray(): FloatArray = data.copyOf(size)
    }
}
