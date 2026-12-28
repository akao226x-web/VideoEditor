package com.example.videoeditor

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Water. Solid water falls like any item. When it lands it melts into a sheet of water on the surfaces around it.
 * The sheet flows to the lower places and over whatever stands in its way, so its shape follows its surroundings.
 * The amount of water never changes; water does not spread past the area around where it landed.
 */
internal class CgiLiquidState(val drop: Int) {
    /** The frame the water lands, or -1 while it is not known. */
    var landing = -1
    var sim: CgiSim? = null
    var simFrame = -1
}

/** A sheet of water over a grid of cells: the depth of water over each cell, on top of the ground or of objects. */
internal class CgiSim(
    private val nx: Int,
    private val nz: Int,
    private val cell: Float,
    private val x0: Float,
    private val z0: Float,
    private val base: FloatArray,
    val depth: FloatArray
) {
    private val n = nx * nz
    private val level = FloatArray(n)
    private val flowX = FloatArray(n)
    private val flowZ = FloatArray(n)
    /** While a step runs: how much each cell gives away, then the share of it that it can give. */
    private val out = FloatArray(n)

    /** One step: water moves from a higher surface to a lower one. Each cell gives no more than it has. */
    fun step() {
        for (c in 0 until n) level[c] = base[c] + depth[c]
        flowX.fill(0f)
        flowZ.fill(0f)
        out.fill(0f)
        for (k in 0 until nz) for (i in 0 until nx) {
            val c = i + k * nx
            if (i < nx - 1) {
                val f = RATE * (level[c] - level[c + 1])
                flowX[c] = f
                if (f > 0f) out[c] += f else out[c + 1] -= f
            }
            if (k < nz - 1) {
                val f = RATE * (level[c] - level[c + nx])
                flowZ[c] = f
                if (f > 0f) out[c] += f else out[c + nx] -= f
            }
        }
        for (c in 0 until n) out[c] = if (out[c] > depth[c]) depth[c] / out[c] else 1f
        for (k in 0 until nz) for (i in 0 until nx) {
            val c = i + k * nx
            if (i < nx - 1) {
                val f = flowX[c]
                val amount = f * out[if (f > 0f) c else c + 1]
                depth[c] -= amount
                depth[c + 1] += amount
            }
            if (k < nz - 1) {
                val f = flowZ[c]
                val amount = f * out[if (f > 0f) c else c + nx]
                depth[c] -= amount
                depth[c + nx] += amount
            }
        }
    }

    /** The surface of the water as a mesh in the world, over the cells that hold water. */
    fun mesh(): CgiMesh {
        for (c in 0 until n) level[c] = base[c] + depth[c]
        val vertex = IntArray((nx + 1) * (nz + 1)) { -1 }
        val pos = FloatArray((nx + 1) * (nz + 1) * 3)
        val tri = IntArray(nx * nz * 6)
        var vc = 0
        var tc = 0
        // The height of a corner: the average of the cells around it
        fun corner(i: Int, k: Int): Int {
            val id = i + k * (nx + 1)
            if (vertex[id] >= 0) return vertex[id]
            var sum = 0f
            var count = 0
            for (ck in k - 1..k) for (ci in i - 1..i) {
                if (ci in 0 until nx && ck in 0 until nz) {
                    sum += level[ci + ck * nx]
                    count++
                }
            }
            pos[vc * 3] = x0 + i * cell
            pos[vc * 3 + 1] = sum / count
            pos[vc * 3 + 2] = z0 + k * cell
            vertex[id] = vc
            return vc++
        }
        for (k in 0 until nz) for (i in 0 until nx) {
            if (depth[i + k * nx] <= EPS) continue
            val a = corner(i, k)
            val b = corner(i, k + 1)
            val c = corner(i + 1, k + 1)
            val d = corner(i + 1, k)
            // Counter-clockwise seen from above, so the faces point up
            tri[tc++] = a; tri[tc++] = b; tri[tc++] = c
            tri[tc++] = a; tri[tc++] = c; tri[tc++] = d
        }
        val triCount = tc / 3
        return CgiMesh(pos.copyOf(vc * 3), tri.copyOf(tc), IntArray(triCount), BooleanArray(triCount) { true }, true)
    }

    companion object {
        /** Share of the height difference that moves in one step. */
        const val RATE = 0.2f
        const val EPS = 1e-3f
    }
}

/** Solid water turning into liquid: the state of each water object, and the water's mesh at a frame. */
internal object CgiLiquid {
    /** Steps of the water per frame, so it moves smoothly at 30 frames a second. */
    private const val SUBSTEPS = 4

    /** Cells along the longest side of the area the water may spread over. */
    private const val CELLS = 56

    /** The liquid state of [o]; made again when its drop frame changes. */
    fun state(s: CgiScene, o: CgiObj): CgiLiquidState {
        o.liquid?.let { if (it.drop == o.dropFrame) return it }
        val st = CgiLiquidState(o.dropFrame)
        st.landing = landing(s, o)
        o.liquid = st
        return st
    }

    /** The first frame at which the solid water has come to rest. */
    fun landing(s: CgiScene, o: CgiObj): Int {
        val end = o.dropFrame + 10 * s.fps
        val rest = s.fallPose(o, end.toFloat()).pos.y
        for (f in o.dropFrame..end) {
            if (s.fallPose(o, f.toFloat()).pos.y <= rest + CgiSim.EPS) return f
        }
        return end
    }

    /** The water's surface at frame [f], once it has landed. Null before that, or when [o] is not liquid water. */
    fun meshAt(s: CgiScene, o: CgiObj, f: Float): CgiMesh? {
        if (!o.water || !o.gravity) return null
        val st = state(s, o)
        if (st.landing < 0 || f < st.landing) return null
        val frame = f.toInt()
        // Scrubbing back starts the water again from where it landed
        if (st.sim == null || st.simFrame > frame) {
            st.sim = build(s, o, st.landing)
            st.simFrame = st.landing
        }
        val sim = st.sim ?: return null
        while (st.simFrame < frame) {
            repeat(SUBSTEPS) { sim.step() }
            st.simFrame++
        }
        return sim.mesh()
    }

    /** The water as it is when it lands: the length of the solid under each cell, resting on what is below. */
    private fun build(s: CgiScene, o: CgiObj, landing: Int): CgiSim? {
        val solid = CgiGeom.meshOf(o, false)
        val w = FloatArray(solid.pos.size)
        CgiGeom.worldVerts(o, solid, CgiXform.of(s.fallPose(o, landing.toFloat())), 0f, w)
        if (w.isEmpty()) return null
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (v in 0 until solid.vertexCount) {
            val x = w[v * 3]; val y = w[v * 3 + 1]; val z = w[v * 3 + 2]
            minX = min(minX, x); minY = min(minY, y); minZ = min(minZ, z)
            maxX = max(maxX, x); maxY = max(maxY, y); maxZ = max(maxZ, z)
        }
        val span = max(maxX - minX, maxZ - minZ)
        val margin = max(4f, span)
        val cell = max(0.2f, (span + 2f * margin) / CELLS)
        val x0 = minX - margin
        val z0 = minZ - margin
        val nx = ceil((maxX - minX + 2f * margin) / cell).toInt() + 1
        val nz = ceil((maxZ - minZ + 2f * margin) / cell).toInt() + 1
        val n = nx * nz

        // The ground under each cell: the top of what stands there and lies below the water
        val base = FloatArray(n)
        val boxes = ArrayList<FloatArray>()
        for (b in s.objects) {
            if (b === o || !s.shown(b) || !b.kind.hasMesh || b.kind == CgiKind.PLANE || b.kind == CgiKind.WATER) continue
            val box = s.boxOf(s.world(b, landing.toFloat(), 1), CgiGeom.meshOf(b, false))
            if (box[1] < maxY) boxes.add(box)
        }
        // The solid's triangles, with their extent across the ground, for the vertical rays
        val tri = solid.tri
        val tc = solid.triCount
        val tMinX = FloatArray(tc); val tMaxX = FloatArray(tc); val tMinZ = FloatArray(tc); val tMaxZ = FloatArray(tc)
        for (t in 0 until tc) {
            val idx = IntArray(3) { tri[t * 3 + it] * 3 }
            tMinX[t] = min(w[idx[0]], min(w[idx[1]], w[idx[2]]))
            tMaxX[t] = max(w[idx[0]], max(w[idx[1]], w[idx[2]]))
            tMinZ[t] = min(w[idx[0] + 2], min(w[idx[1] + 2], w[idx[2] + 2]))
            tMaxZ[t] = max(w[idx[0] + 2], max(w[idx[1] + 2], w[idx[2] + 2]))
        }
        val up = CgiVec(0f, 1f, 0f)
        val depth = FloatArray(n)
        val hits = ArrayList<Float>()
        for (c in 0 until n) {
            val cx = x0 + ((c % nx) + 0.5f) * cell
            val cz = z0 + ((c / nx) + 0.5f) * cell
            for (b in boxes) {
                if (cx >= b[0] && cx <= b[3] && cz >= b[2] && cz <= b[5]) base[c] = max(base[c], b[4])
            }
            // A vertical ray from below finds every surface of the solid; the solid's length is the sum of its pieces
            hits.clear()
            val origin = CgiVec(cx, minY - 1f, cz)
            for (t in 0 until tc) {
                if (cx < tMinX[t] || cx > tMaxX[t] || cz < tMinZ[t] || cz > tMaxZ[t]) continue
                val a = tri[t * 3] * 3; val bb = tri[t * 3 + 1] * 3; val cc = tri[t * 3 + 2] * 3
                val d = CgiGeom.rayTriangle(origin, up,
                    CgiVec(w[a], w[a + 1], w[a + 2]), CgiVec(w[bb], w[bb + 1], w[bb + 2]), CgiVec(w[cc], w[cc + 1], w[cc + 2]))
                if (d > 0f) hits.add(d)
            }
            hits.sort()
            var length = 0f
            var i = 0
            while (i + 1 < hits.size) {
                length += hits[i + 1] - hits[i]
                i += 2
            }
            depth[c] = length
        }
        return CgiSim(nx, nz, cell, x0, z0, base, depth)
    }
}
