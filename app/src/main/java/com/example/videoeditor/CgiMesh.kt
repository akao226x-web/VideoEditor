package com.example.videoeditor

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A triangle mesh: welded vertex positions, triangles wound counter-clockwise seen from outside,
 * a colour part and a smooth flag per triangle.
 */
internal class CgiMesh(
    val pos: FloatArray,
    val tri: IntArray,
    val part: IntArray,
    val smooth: BooleanArray,
    /** Leaves, planes and water are seen from both sides. */
    val twoSided: Boolean
) {
    val vertexCount: Int get() = pos.size / 3
    val triCount: Int get() = tri.size / 3

    /** True when every edge is walked as often one way as the other: the surface has no holes. */
    val closed: Boolean by lazy {
        val edges = HashMap<Long, Int>(tri.size)
        for (t in 0 until triCount) {
            for (k in 0..2) {
                val a = tri[t * 3 + k]
                val b = tri[t * 3 + (k + 1) % 3]
                if (a == b) continue
                val key = min(a, b).toLong() * vertexCount + max(a, b)
                edges[key] = (edges[key] ?: 0) + if (a < b) 1 else -1
            }
        }
        edges.values.all { it == 0 }
    }

    /** How open each point is to the light (see [CgiSurface.openness]); filled in when first drawn. */
    @Volatile
    var openness: FloatArray? = null

    val min: CgiVec
    val max: CgiVec

    init {
        var x0 = 0f; var y0 = 0f; var z0 = 0f; var x1 = 0f; var y1 = 0f; var z1 = 0f
        for (v in 0 until pos.size / 3) {
            val x = pos[v * 3]; val y = pos[v * 3 + 1]; val z = pos[v * 3 + 2]
            if (v == 0) { x0 = x; x1 = x; y0 = y; y1 = y; z0 = z; z1 = z }
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); z0 = min(z0, z); z1 = max(z1, z)
        }
        min = CgiVec(x0, y0, z0)
        max = CgiVec(x1, y1, z1)
    }
}

/** Long faces and tubes are cut into pieces no longer than [step], so sorting by depth stays right. */
private class MeshBuilder(private val step: Float) {
    private val verts = ArrayList<Float>()
    private val tris = ArrayList<Int>()
    private val parts = ArrayList<Int>()
    private val smooths = ArrayList<Boolean>()
    private val index = HashMap<Long, Int>()

    /** Adds a vertex, reusing one already at the same place. */
    fun v(p: CgiVec): Int {
        val kx = Math.round(p.x * 4000f).toLong() and 0x1FFFFF
        val ky = Math.round(p.y * 4000f).toLong() and 0x1FFFFF
        val kz = Math.round(p.z * 4000f).toLong() and 0x1FFFFF
        val key = (kx shl 42) or (ky shl 21) or kz
        return index.getOrPut(key) {
            verts.add(p.x); verts.add(p.y); verts.add(p.z)
            verts.size / 3 - 1
        }
    }

    fun tri(a: Int, b: Int, c: Int, part: Int = 0, smooth: Boolean = false) {
        if (a == b || b == c || a == c) return
        tris.add(a); tris.add(b); tris.add(c)
        parts.add(part)
        smooths.add(smooth)
    }

    fun tri(a: CgiVec, b: CgiVec, c: CgiVec, part: Int = 0, smooth: Boolean = false) = tri(v(a), v(b), v(c), part, smooth)

    /** Runs [block], then turns the triangles it added so that they face outwards: a solid piece is lit from outside. */
    fun piece(block: () -> Unit) {
        val from = parts.size
        block()
        var volume = 0.0
        for (t in from until parts.size) {
            val a = tris[t * 3] * 3; val b = tris[t * 3 + 1] * 3; val c = tris[t * 3 + 2] * 3
            volume += verts[a] * (verts[b + 1] * verts[c + 2] - verts[b + 2] * verts[c + 1]) +
                verts[a + 1] * (verts[b + 2] * verts[c] - verts[b] * verts[c + 2]) +
                verts[a + 2] * (verts[b] * verts[c + 1] - verts[b + 1] * verts[c])
        }
        if (volume < 0) for (t in from until parts.size) {
            val s = tris[t * 3 + 1]; tris[t * 3 + 1] = tris[t * 3 + 2]; tris[t * 3 + 2] = s
        }
    }

    /** A flat grid from [o] along [u] and [w]; its front faces the direction u × w. */
    fun grid(o: CgiVec, u: CgiVec, w: CgiVec, n: Int, m: Int = n, part: Int = 0, smooth: Boolean = false) {
        fun at(i: Int, j: Int) = o + u * (i.toFloat() / n) + w * (j.toFloat() / m)
        for (i in 0 until n) for (j in 0 until m) {
            val a = v(at(i, j)); val b = v(at(i + 1, j)); val c = v(at(i + 1, j + 1)); val d = v(at(i, j + 1))
            tri(a, b, c, part, smooth)
            tri(a, c, d, part, smooth)
        }
    }

    /** A triangle cut into n * n smaller ones, keeping its direction. */
    fun subTri(a: CgiVec, b: CgiVec, c: CgiVec, n: Int, part: Int = 0) {
        fun at(i: Int, j: Int) = a + (b - a) * (i.toFloat() / n) + (c - a) * (j.toFloat() / n)
        for (i in 0 until n) for (j in 0 until n - i) {
            tri(at(i, j), at(i + 1, j), at(i, j + 1), part)
            if (j < n - i - 1) tri(at(i + 1, j), at(i + 1, j + 1), at(i, j + 1), part)
        }
    }

    /** Eight corners: 0-3 at the back (-z), 4-7 at the front; 0,1,5,4 are the bottom ones. */
    fun hexa(c: Array<CgiVec>, part: Int) {
        val faces = arrayOf(
            intArrayOf(0, 3, 2, 1), intArrayOf(4, 5, 6, 7), intArrayOf(0, 4, 7, 3),
            intArrayOf(1, 2, 6, 5), intArrayOf(0, 1, 5, 4), intArrayOf(3, 7, 6, 2)
        )
        for (f in faces) quad(c[f[0]], c[f[1]], c[f[2]], c[f[3]], part)
    }

    /** A four-cornered face, cut along its long sides. */
    fun quad(a: CgiVec, b: CgiVec, c: CgiVec, d: CgiVec, part: Int) {
        fun cuts(length: Float) = max(1, min(10, Math.ceil((length / step).toDouble()).toInt()))
        val n = cuts(max((b - a).length(), (c - d).length()))
        val m = cuts(max((d - a).length(), (c - b).length()))
        fun at(i: Int, j: Int): CgiVec {
            val u = i.toFloat() / n
            return a.mix(b, u).mix(d.mix(c, u), j.toFloat() / m)
        }
        for (i in 0 until n) for (j in 0 until m) {
            val p = v(at(i, j)); val q = v(at(i + 1, j)); val r = v(at(i + 1, j + 1)); val s = v(at(i, j + 1))
            tri(p, q, r, part)
            tri(p, r, s, part)
        }
    }

    fun box(cx: Float, cy: Float, cz: Float, sx: Float, sy: Float, sz: Float, part: Int) {
        val x0 = cx - sx / 2; val x1 = cx + sx / 2
        val y0 = cy - sy / 2; val y1 = cy + sy / 2
        val z0 = cz - sz / 2; val z1 = cz + sz / 2
        hexa(
            arrayOf(
                CgiVec(x0, y0, z0), CgiVec(x1, y0, z0), CgiVec(x1, y1, z0), CgiVec(x0, y1, z0),
                CgiVec(x0, y0, z1), CgiVec(x1, y0, z1), CgiVec(x1, y1, z1), CgiVec(x0, y1, z1)
            ), part
        )
    }

    /** A round tube along [path] with a radius at each point, open at both ends. */
    fun tube(points: List<CgiVec>, radii: List<Float>, sides: Int, part: Int, smooth: Boolean = true) {
        val path = ArrayList<CgiVec>()
        val radius = ArrayList<Float>()
        for (i in 0 until points.size - 1) {
            val n = max(1, Math.ceil(((points[i + 1] - points[i]).length() / step).toDouble()).toInt())
            for (k in 0 until n) {
                val t = k.toFloat() / n
                path.add(points[i].mix(points[i + 1], t))
                radius.add(radii[i] + (radii[i + 1] - radii[i]) * t)
            }
        }
        path.add(points.last())
        radius.add(radii.last())
        val rings = path.indices.map { i ->
            val dir = (path[min(i + 1, path.size - 1)] - path[max(i - 1, 0)]).norm()
            var right = dir.cross(CgiVec(0f, 0f, 1f))
            if (right.length() < 0.1f) right = dir.cross(CgiVec(1f, 0f, 0f))
            right = right.norm()
            val fwd = right.cross(dir).norm()
            IntArray(sides) { j ->
                val a = 2f * PI.toFloat() * j / sides
                v(path[i] + right * (cos(a) * radius[i]) + fwd * (sin(a) * radius[i]))
            }
        }
        for (i in 0 until rings.size - 1) for (j in 0 until sides) {
            val k = (j + 1) % sides
            val a = rings[i][j]; val b = rings[i][k]; val c = rings[i + 1][k]; val d = rings[i + 1][j]
            tri(a, c, b, part, smooth)
            tri(a, d, c, part, smooth)
        }
    }

    fun build(twoSided: Boolean) = CgiMesh(
        verts.toFloatArray(), tris.toIntArray(), parts.toIntArray(), smooths.toBooleanArray(), twoSided
    )
}

internal object CgiMeshes {
    /** Three slots per kind: full, light and refined. Indexed, so a lookup costs no string work. */
    private val cache = arrayOfNulls<CgiMesh>(CgiKind.values().size * 3)
    private const val H = 0.5f

    /** [low] is a lighter version for fast preview; sculpted and painted objects always use the full one. */
    @Synchronized
    fun get(kind: CgiKind, low: Boolean = false): CgiMesh {
        val slot = kind.ordinal * 3 + if (low) 1 else 0
        cache[slot]?.let { return it }
        return build(kind, low).also { cache[slot] = it }
    }

    /** The finer mesh of a sculptable item: every triangle split in four. Its first points are the normal ones. */
    @Synchronized
    fun refined(kind: CgiKind): CgiMesh {
        val slot = kind.ordinal * 3 + 2
        cache[slot]?.let { return it }
        return get(kind, false).subdivided().also { cache[slot] = it }
    }

    /** Trunks and branches are brown. */
    private val BARK = 0xFF6B4A2E.toInt()

    fun partColor(kind: CgiKind, part: Int, base: Int): Int = when (kind) {
        CgiKind.DEAD_TREE -> when (part) {
            1 -> mix(base, 0xFF000000.toInt(), 0.25f)
            else -> base
        }
        CgiKind.STUMP, CgiKind.LOG -> when (part) {
            // The cut face shows the light rings of the wood
            2 -> 0xFFD9B27A.toInt()
            else -> base
        }
        CgiKind.REEDS -> if (part == 1) 0xFF7A4E2A.toInt() else base
        CgiKind.MUSHROOM -> if (part == 1) 0xFFF2EDE4.toInt() else base
        CgiKind.TREE -> when (part) {
            1 -> BARK
            2 -> mix(base, -1, 0.4f)
            else -> base
        }
        CgiKind.PINE, CgiKind.ROUND_TREE -> when (part) {
            1 -> BARK
            // Leaves turned away from the light are a little darker
            2 -> mix(base, 0xFF000000.toInt(), 0.35f)
            else -> base
        }
        CgiKind.TORII -> when (part) {
            1 -> 0xFF1F1530.toInt()
            2 -> 0xFF5A536B.toInt()
            else -> base
        }
        CgiKind.LANTERN -> when (part) {
            1 -> 0xFF2A2036.toInt()
            2 -> 0xFFFFD6A0.toInt()
            else -> base
        }
        // Its seas and craters come from its surface picture
        CgiKind.MOON -> if (part == 1) mix(base, 0xFF000000.toInt(), 0.05f) else base
        // Moss grows on the tops of broken stone
        CgiKind.RUIN_ARCH, CgiKind.RUIN_PILLAR, CgiKind.RUIN_WALL, CgiKind.RUIN_WELL, CgiKind.RUIN_BLOCK,
        CgiKind.RUIN_RUBBLE, CgiKind.RUIN_PAVING -> if (part == 2) 0xFF5E8A3E.toInt() else base
        else -> base
    }

    /** Parts that shine by themselves. */
    fun partGlow(kind: CgiKind, part: Int): Float = if (kind == CgiKind.LANTERN && part == 2) 0.9f else 0f

    fun mix(a: Int, b: Int, t: Float): Int {
        fun c(sh: Int): Int {
            val x = (a ushr sh) and 255
            val y = (b ushr sh) and 255
            return (x + (y - x) * t).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (c(16) shl 16) or (c(8) shl 8) or c(0)
    }

    private fun build(kind: CgiKind, low: Boolean): CgiMesh {
        val b = MeshBuilder(if (low) 0.3f else 0.11f)
        when (kind) {
            CgiKind.CUBE -> {
                val n = if (low) 1 else 6
                val faces = arrayOf(
                    CgiVec(0f, 0f, -1f) to CgiVec(0f, 1f, 0f), CgiVec(0f, 0f, 1f) to CgiVec(0f, 1f, 0f),
                    CgiVec(1f, 0f, 0f) to CgiVec(0f, 0f, -1f), CgiVec(1f, 0f, 0f) to CgiVec(0f, 0f, 1f),
                    CgiVec(1f, 0f, 0f) to CgiVec(0f, 1f, 0f), CgiVec(-1f, 0f, 0f) to CgiVec(0f, 1f, 0f)
                )
                for ((u, w) in faces) {
                    val normal = u.cross(w)
                    b.grid(normal * H - u * H - w * H, u, w, n)
                }
            }
            CgiKind.SPHERE -> sphere(b, if (low) 12 else 24, if (low) 8 else 16)
            CgiKind.PYRAMID -> {
                val n = if (low) 1 else 6
                val c = arrayOf(CgiVec(-H, -H, H), CgiVec(H, -H, H), CgiVec(H, -H, -H), CgiVec(-H, -H, -H))
                val apex = CgiVec(0f, H, 0f)
                for (i in 0..3) b.subTri(c[i], c[(i + 1) % 4], apex, n)
                b.grid(CgiVec(-H, -H, -H), CgiVec(1f, 0f, 0f), CgiVec(0f, 0f, 1f), n)
            }
            CgiKind.PLANE -> {
                b.grid(CgiVec(-H, 0f, H), CgiVec(1f, 0f, 0f), CgiVec(0f, 0f, -1f), if (low) 6 else 16)
                return b.build(true)
            }
            CgiKind.WATER -> {
                b.grid(CgiVec(-H, 0f, H), CgiVec(1f, 0f, 0f), CgiVec(0f, 0f, -1f), if (low) 12 else 24, smooth = true)
                return b.build(true)
            }
            CgiKind.CYLINDER -> {
                val seg = if (low) 12 else 24
                val stacks = if (low) 1 else 6
                fun p(i: Int, j: Int): CgiVec {
                    val a = 2f * PI.toFloat() * (j % seg) / seg
                    return CgiVec(H * cos(a), H - i.toFloat() / stacks, H * sin(a))
                }
                for (i in 0 until stacks) for (j in 0 until seg) {
                    val a = b.v(p(i, j)); val q = b.v(p(i, j + 1)); val c = b.v(p(i + 1, j + 1)); val d = b.v(p(i + 1, j))
                    b.tri(a, q, c, smooth = true)
                    b.tri(a, c, d, smooth = true)
                }
                for (j in 0 until seg) {
                    b.tri(CgiVec(0f, H, 0f), p(0, j + 1), p(0, j))
                    b.tri(CgiVec(0f, -H, 0f), p(stacks, j), p(stacks, j + 1))
                }
            }
            CgiKind.CONE -> {
                val seg = if (low) 12 else 24
                val stacks = if (low) 2 else 6
                fun p(i: Int, j: Int): CgiVec {
                    val a = 2f * PI.toFloat() * (j % seg) / seg
                    val r = H * i / stacks
                    return CgiVec(r * cos(a), H - i.toFloat() / stacks, r * sin(a))
                }
                for (i in 0 until stacks) for (j in 0 until seg) {
                    val a = b.v(p(i, j)); val q = b.v(p(i, j + 1)); val c = b.v(p(i + 1, j + 1)); val d = b.v(p(i + 1, j))
                    b.tri(a, q, c, smooth = true)
                    b.tri(a, c, d, smooth = true)
                }
                for (j in 0 until seg) b.tri(CgiVec(0f, -H, 0f), p(stacks, j), p(stacks, j + 1))
            }
            CgiKind.TORUS -> {
                val seg = if (low) 14 else 28
                val sides = if (low) 8 else 14
                val major = 0.36f
                val minor = 0.14f
                fun p(i: Int, j: Int): CgiVec {
                    val u = 2f * PI.toFloat() * (i % seg) / seg
                    val w = 2f * PI.toFloat() * (j % sides) / sides
                    val r = major + minor * cos(w)
                    return CgiVec(r * cos(u), minor * sin(w), r * sin(u))
                }
                for (i in 0 until seg) for (j in 0 until sides) {
                    val a = b.v(p(i, j)); val q = b.v(p(i, j + 1)); val c = b.v(p(i + 1, j + 1)); val d = b.v(p(i + 1, j))
                    b.tri(a, q, c, smooth = true)
                    b.tri(a, c, d, smooth = true)
                }
            }
            CgiKind.ROCK -> icosphere(b, if (low) 1 else 2, smooth = false) { d ->
                val n = sin(3.1f * d.x + 1.7f * d.y) * 0.5f + sin(4.3f * d.y + 2.9f * d.z) * 0.3f + sin(5.7f * d.z + 3.3f * d.x) * 0.2f
                val r = H * (1f + 0.28f * n)
                Pair(CgiVec(d.x * r, d.y * r * 0.72f, d.z * r), 0)
            }
            CgiKind.PEBBLE -> icosphere(b, if (low) 1 else 2, smooth = false) { d ->
                // Small and round, with a few bumps
                val n = sin(4.7f * d.x + 2.3f * d.z) * 0.25f + sin(6.1f * d.y + 1.1f * d.x) * 0.12f
                Pair(d * (H * 0.42f * (1f + n)), 0)
            }
            CgiKind.SLAB -> icosphere(b, if (low) 1 else 2, smooth = false) { d ->
                // Wide and flat, like a stone slab
                val n = sin(3.6f * d.x + 2.1f * d.z) * 0.2f + sin(5.2f * d.z + 1.4f * d.y) * 0.1f
                val r = H * (1f + 0.2f * n)
                Pair(CgiVec(d.x * r * 1.5f, d.y * r * 0.3f, d.z * r * 1.1f), 0)
            }
            CgiKind.MOON -> icosphere(b, if (low) 2 else 3, smooth = true) { d ->
                val c = sin(7f * d.x + 2f * d.y) * sin(6f * d.y + 3f * d.z) * sin(5f * d.z + d.x)
                Pair(d * H, if (c > 0.18f) 1 else 0)
            }
            CgiKind.RUIN_ARCH, CgiKind.RUIN_PILLAR, CgiKind.RUIN_WALL, CgiKind.RUIN_WELL, CgiKind.RUIN_BLOCK,
            CgiKind.RUIN_RUBBLE, CgiKind.RUIN_PAVING -> return ruin(kind, low)
            CgiKind.TREE -> return tree(low)
            CgiKind.TORII -> torii(b)
            CgiKind.LANTERN -> lantern(b)
            CgiKind.GRASS -> grass(b, low)
            CgiKind.BUSH -> {
                blob(b, CgiVec(0f, 0f, 0f), 0.34f, low)
                blob(b, CgiVec(0.26f, -0.08f, 0.1f), 0.24f, low)
                blob(b, CgiVec(-0.2f, -0.1f, -0.12f), 0.22f, low)
            }
            CgiKind.PINE -> {
                b.tube(listOf(CgiVec(0f, -H, 0f), CgiVec(0f, 0.2f, 0f), CgiVec(0f, 0.42f, 0f)), listOf(0.05f, 0.035f, 0.03f), if (low) 5 else 8, 1)
                val sides = if (low) 6 else 10
                cone(b, -0.1f, 0.42f, 0.2f, sides)
                cone(b, 0.1f, 0.34f, 0.5f, sides)
                cone(b, 0.28f, 0.25f, 0.75f, sides)
                cone(b, 0.42f, 0.16f, 0.95f, sides)
            }
            CgiKind.ROUND_TREE -> {
                b.tube(listOf(CgiVec(0f, -H, 0f), CgiVec(0f, -0.1f, 0f), CgiVec(0f, 0.15f, 0f)), listOf(0.07f, 0.05f, 0.04f), if (low) 5 else 8, 1)
                val r = java.util.Random(13L)
                leaves(b, CgiVec(0f, 0.35f, 0f), 0.3f, if (low) 26 else 110, r)
                leaves(b, CgiVec(0.22f, 0.22f, 0.05f), 0.2f, if (low) 14 else 60, r)
                leaves(b, CgiVec(-0.2f, 0.25f, -0.08f), 0.18f, if (low) 12 else 50, r)
            }
            CgiKind.DEAD_TREE -> {
                // A trunk with bare branches, no leaves
                b.tube(listOf(CgiVec(0f, -H, 0f), CgiVec(0.02f, -0.1f, 0f), CgiVec(-0.02f, 0.25f, 0f), CgiVec(0.02f, 0.45f, 0f)),
                    listOf(0.07f, 0.055f, 0.035f, 0.02f), if (low) 5 else 7, 1)
                val limbs = listOf(
                    listOf(CgiVec(0f, 0.12f, 0f), CgiVec(-0.2f, 0.3f, 0.05f), CgiVec(-0.34f, 0.42f, 0.1f)),
                    listOf(CgiVec(0f, 0.2f, 0f), CgiVec(0.22f, 0.36f, -0.04f), CgiVec(0.36f, 0.5f, -0.06f)),
                    listOf(CgiVec(0f, 0.3f, 0f), CgiVec(-0.14f, 0.46f, -0.12f), CgiVec(-0.18f, 0.62f, -0.14f)),
                    listOf(CgiVec(0f, 0.38f, 0f), CgiVec(0.12f, 0.56f, 0.08f), CgiVec(0.1f, 0.7f, 0.1f)),
                    listOf(CgiVec(0f, -0.05f, 0f), CgiVec(0.2f, -0.14f, 0.14f), CgiVec(0.3f, -0.18f, 0.22f))
                )
                for (l in limbs) b.tube(l, listOf(0.03f, 0.02f, 0.008f), if (low) 3 else 5, 1)
            }
            CgiKind.STUMP -> {
                // A short cut trunk with a flat top
                val rim = 0.27f
                b.tube(listOf(CgiVec(0f, -H, 0f), CgiVec(0f, -0.1f, 0f)), listOf(rim, rim), if (low) 8 else 12, 1)
                disc(b, CgiVec(0f, -0.1f, 0f), CgiVec(0f, 0f, 1f), CgiVec(1f, 0f, 0f), rim, if (low) 8 else 12, 2)
            }
            CgiKind.LOG -> {
                // A fallen trunk lying along the x axis, with cut ends
                val rim = 0.14f
                val sides = if (low) 6 else 10
                b.tube(listOf(CgiVec(-0.42f, 0f, 0f), CgiVec(0f, 0f, 0f), CgiVec(0.42f, 0f, 0f)), listOf(rim, rim, rim), sides, 1)
                disc(b, CgiVec(-0.42f, 0f, 0f), CgiVec(0f, 0f, 1f), CgiVec(0f, 1f, 0f), rim, sides, 2)
                disc(b, CgiVec(0.42f, 0f, 0f), CgiVec(0f, 1f, 0f), CgiVec(0f, 0f, 1f), rim, sides, 2)
            }
            CgiKind.REEDS -> {
                // A clump of thin stems, each with a brown head
                val stems = listOf(
                    floatArrayOf(-0.12f, 0f, 0.05f, 0.1f), floatArrayOf(0f, 0.1f, -0.08f, -0.05f),
                    floatArrayOf(0.1f, -0.02f, 0.02f, 0.12f), floatArrayOf(0.14f, 0.12f, -0.1f, 0.2f), floatArrayOf(-0.04f, -0.12f, -0.02f, 0.04f)
                )
                for (s in stems) {
                    val base = CgiVec(s[0], -H, s[1])
                    val top = CgiVec(s[0] + s[2], 0.25f + s[3], s[1] + s[3] * 0.5f)
                    val mid = base * 0.5f + top * 0.5f
                    b.tube(listOf(base, mid, top), listOf(0.02f, 0.014f, 0.008f), if (low) 3 else 5, 0)
                    b.tube(listOf(top + CgiVec(0f, -0.12f, 0f), top), listOf(0.034f, 0.034f), if (low) 4 else 6, 1)
                }
            }
            CgiKind.MUSHROOM -> {
                // A pale stem with a flat red cap
                b.tube(listOf(CgiVec(0f, -H, 0f), CgiVec(0f, -0.04f, 0f)), listOf(0.07f, 0.06f), if (low) 5 else 8, 1)
                icosphere(b, if (low) 1 else 2, smooth = false) { d ->
                    val top = if (d.y > 0f) d.y * 0.22f else 0f
                    Pair(CgiVec(d.x * 0.34f, top - 0.02f, d.z * 0.34f), 0)
                }
            }
            // An imported model always carries its own mesh; this is only a stand-in
            CgiKind.IMPORTED -> return build(CgiKind.CUBE, low)
            CgiKind.SMOKE, CgiKind.GROUP, CgiKind.SUN, CgiKind.LIGHT -> {}
        }
        return b.build(false)
    }

    /** Broken stone. Moss is a thin green pad on a top (part 2). Every solid piece is built by [MeshBuilder.piece]. */
    private fun ruin(kind: CgiKind, low: Boolean): CgiMesh {
        val b = MeshBuilder(if (low) 0.3f else 0.11f)
        val r = java.util.Random(31L + kind.ordinal)
        when (kind) {
            CgiKind.RUIN_ARCH -> {
                // Two legs, and a half ring of stone springing from their tops
                for (side in intArrayOf(-1, 1)) {
                    val x = 0.28f * side
                    b.piece { b.box(x, -0.25f, 0f, 0.16f, 0.5f, 0.28f, 0) }
                    pad(b, x, 0f, 0f, 0.16f, 0.28f)
                }
                val n = if (low) 6 else 12
                for (i in 0 until n) {
                    val a0 = PI.toFloat() * i / n
                    val a1 = PI.toFloat() * (i + 1) / n
                    b.piece { segment(b, 0.2f, 0.36f, a0, a1, 0.14f) }
                }
            }
            CgiKind.RUIN_PILLAR -> {
                // A column with a broken top: four stubs of different heights, and a piece fallen beside it
                b.piece { b.box(0f, -0.44f, 0f, 0.5f, 0.12f, 0.5f, 0) }
                pad(b, 0f, -0.38f, 0f, 0.46f, 0.46f)
                b.piece { b.box(0f, -0.05f, 0f, 0.38f, 0.78f, 0.38f, 0) }
                val tops = floatArrayOf(0.1f, 0.02f, 0.16f, 0.05f)
                for (k in 0..3) {
                    val x = if (k == 1 || k == 2) 0.12f else -0.12f
                    val z = if (k >= 2) 0.12f else -0.12f
                    b.piece { b.box(x, 0.34f + tops[k] / 2f, z, 0.14f, tops[k], 0.14f, 0) }
                }
                b.piece { b.box(0.42f, -0.42f, 0.1f, 0.22f, 0.16f, 0.2f, 0) }
            }
            CgiKind.RUIN_WALL -> {
                // Seven blocks in a row, each a different height, so the top is broken
                val heights = floatArrayOf(0.45f, 0.72f, 0.3f, 0.6f, 0.38f, 0.85f, 0.5f)
                for (i in heights.indices) {
                    val x = -0.43f + i * 0.143f
                    val h = heights[i]
                    b.piece { b.box(x, -0.5f + h / 2f, 0f, 0.12f, h, 0.24f, 0) }
                    if (h > 0.55f) pad(b, x, -0.5f + h, 0f, 0.12f, 0.24f)
                }
                b.piece { b.box(0.1f, -0.42f, 0.36f, 0.2f, 0.16f, 0.18f, 0) }
            }
            CgiKind.RUIN_WELL -> {
                // A ring of stone with a moss top; the hole goes all the way down
                val sides = if (low) 8 else 16
                ring(b, 0.3f, 0.42f, -0.5f, -0.05f, sides)
            }
            CgiKind.RUIN_BLOCK -> {
                // A cut block with a ledge on top
                b.piece { b.box(0f, -0.15f, 0f, 0.84f, 0.7f, 0.8f, 0) }
                b.piece { b.box(0.05f, 0.23f, -0.05f, 0.74f, 0.06f, 0.7f, 0) }
                pad(b, 0.05f, 0.26f, -0.05f, 0.36f, 0.3f)
            }
            CgiKind.RUIN_RUBBLE -> {
                // Nine broken chunks in a heap, squashed a little
                for (i in 0 until 9) {
                    val a = r.nextFloat() * 2f * PI.toFloat()
                    val d = 0.05f + r.nextFloat() * 0.28f
                    val cx = cos(a) * d
                    val cz = sin(a) * d
                    val rad = 0.1f + r.nextFloat() * 0.1f
                    val cy = -0.5f + rad * 0.55f
                    icosphere(b, if (low) 1 else 2, smooth = false) { dir ->
                        val wobble = 1f + 0.15f * sin(dir.x * 7f + dir.z * 5f + i)
                        Pair(CgiVec(cx + dir.x * rad * wobble, cy + dir.y * rad * 0.55f, cz + dir.z * rad * wobble), 0)
                    }
                }
            }
            CgiKind.RUIN_PAVING -> {
                // Slabs in a three by three grid, some missing, some with moss in the joints
                for (i in 0..2) for (j in 0..2) {
                    if (r.nextFloat() < 0.18f) continue
                    val x = -0.33f + i * 0.33f + (r.nextFloat() - 0.5f) * 0.04f
                    val z = -0.33f + j * 0.33f + (r.nextFloat() - 0.5f) * 0.04f
                    val h = 0.07f + r.nextFloat() * 0.04f
                    val s = 0.29f + r.nextFloat() * 0.03f
                    b.piece { b.box(x, -0.5f + h / 2f, z, s, h, s, 0) }
                    if (r.nextFloat() < 0.3f) pad(b, x, -0.5f + h, z, s * 0.8f, s * 0.8f)
                }
            }
            else -> {}
        }
        return b.build(false)
    }

    /** A thin green pad on top of a piece, so moss shows there. */
    private fun pad(b: MeshBuilder, x: Float, top: Float, z: Float, sx: Float, sz: Float) {
        b.piece { b.box(x, top + 0.015f, z, sx, 0.03f, sz, 2) }
    }

    /** One part of a ring, between two radii, from angle a0 to a1 (radians), [h] deep on each side of the plane. */
    private fun segment(b: MeshBuilder, r0: Float, r1: Float, a0: Float, a1: Float, h: Float) {
        fun p(r: Float, a: Float, z: Float) = CgiVec(r * cos(a), r * sin(a), z)
        b.hexa(arrayOf(p(r0, a0, -h), p(r0, a1, -h), p(r1, a1, -h), p(r1, a0, -h), p(r0, a0, h), p(r0, a1, h), p(r1, a1, h), p(r1, a0, h)), 0)
    }

    /** A tube with a hole in it, standing between two heights: the wall, the inside, and both rims (the top rim is moss). */
    private fun ring(b: MeshBuilder, rIn: Float, rOut: Float, y0: Float, y1: Float, sides: Int) {
        fun p(r: Float, j: Int, y: Float): CgiVec {
            val a = 2f * PI.toFloat() * j / sides
            return CgiVec(r * cos(a), y, r * sin(a))
        }
        b.piece {
            for (j in 0 until sides) {
                val k = (j + 1) % sides
                val oA = p(rOut, j, y0); val oB = p(rOut, k, y0); val oC = p(rOut, k, y1); val oD = p(rOut, j, y1)
                b.tri(oA, oC, oB, 0)
                b.tri(oA, oD, oC, 0)
                val iA = p(rIn, j, y0); val iB = p(rIn, k, y0); val iC = p(rIn, k, y1); val iD = p(rIn, j, y1)
                b.tri(iA, iB, iC, 0)
                b.tri(iA, iC, iD, 0)
                // Moss on every third part of the rim, so it grows in patches
                val moss = if (j % 3 == 0) 2 else 0
                b.tri(p(rOut, j, y1), p(rIn, j, y1), p(rIn, k, y1), moss)
                b.tri(p(rOut, j, y1), p(rIn, k, y1), p(rOut, k, y1), moss)
                b.tri(p(rOut, j, y0), p(rIn, k, y0), p(rIn, j, y0), 0)
                b.tri(p(rOut, j, y0), p(rOut, k, y0), p(rIn, k, y0), 0)
            }
        }
    }

    /** A grass patch: thin blades standing on the ground, leaning in different directions. */
    private fun grass(b: MeshBuilder, low: Boolean) {
        val r = java.util.Random(11L)
        val blades = if (low) 36 else 110
        for (i in 0 until blades) {
            val base = CgiVec((r.nextFloat() * 2f - 1f) * H, 0f, (r.nextFloat() * 2f - 1f) * H)
            val height = 0.4f + r.nextFloat() * 0.4f
            val width = 0.012f + r.nextFloat() * 0.01f
            val lean = (r.nextFloat() * 2f - 1f) * 0.12f
            val angle = r.nextFloat() * 2f * PI.toFloat()
            val side = CgiVec(-sin(angle), 0f, cos(angle)) * width
            val tip = CgiVec(base.x + lean, height, base.z + lean * 0.5f)
            b.tri(base - side, base + side, tip)
        }
    }

    /** A cone with [sides] sides, from a ring at [baseY] up to a point at [apexY]. */
    private fun cone(b: MeshBuilder, baseY: Float, radius: Float, apexY: Float, sides: Int) {
        val apex = CgiVec(0f, apexY, 0f)
        val ring = Array(sides) { i ->
            val a = 2f * PI.toFloat() * i / sides
            CgiVec(radius * cos(a), baseY, radius * sin(a))
        }
        for (i in 0 until sides) b.tri(ring[i], ring[(i + 1) % sides], apex)
    }

    /** A soft lump of foliage, added to the mesh being built. */
    /** Leaves: pointed leaf shapes spread over a ball around [c], each turned at random. A third are darker. */
    private fun leaves(b: MeshBuilder, c: CgiVec, radius: Float, count: Int, r: java.util.Random) {
        fun rnd(a: Float) = (r.nextFloat() * 2f - 1f) * a
        repeat(count) {
            var d: CgiVec
            do {
                d = CgiVec(rnd(1f), rnd(1f), rnd(1f))
            } while (d.dot(d) > 1f || d.dot(d) < 0.09f)
            val dir = d.norm()
            val axis = CgiVec(rnd(1f), rnd(1f), rnd(1f))
            val across = axis.cross(dir)
            if (axis.dot(axis) < 1e-4f || across.dot(across) < 1e-6f) return@repeat
            val u = axis.norm()
            val w = across.norm()
            val p = c + dir * radius
            val len = 0.075f
            val wide = 0.032f
            val tip = p + u * len
            val stem = p - u * (len * 0.5f)
            val sideA = p + w * wide + u * (len * 0.15f)
            val sideB = p - w * wide + u * (len * 0.15f)
            val part = if (r.nextFloat() < 0.35f) 2 else 0
            b.tri(tip, sideA, stem, part)
            b.tri(tip, stem, sideB, part)
        }
    }

    /** A flat round face: a fan of triangles from [c] around the circle spanned by [ua] and [ub]. */
    private fun disc(b: MeshBuilder, c: CgiVec, ua: CgiVec, ub: CgiVec, radius: Float, sides: Int, part: Int) {
        for (i in 0 until sides) {
            val a0 = 2f * PI.toFloat() * i / sides
            val a1 = 2f * PI.toFloat() * (i + 1) / sides
            val p0 = c + ua * (cos(a0) * radius) + ub * (sin(a0) * radius)
            val p1 = c + ua * (cos(a1) * radius) + ub * (sin(a1) * radius)
            b.tri(c, p0, p1, part)
        }
    }

    private fun blob(b: MeshBuilder, c: CgiVec, r: Float, low: Boolean) {
        icosphere(b, if (low) 1 else 2, smooth = true) { d ->
            val wobble = 1f + 0.12f * sin(5f * d.x + 3f * d.y + 2f * d.z)
            Pair(c + d * (r * wobble), 0)
        }
    }

    private fun sphere(b: MeshBuilder, seg: Int, rings: Int) {
        fun p(i: Int, j: Int): CgiVec {
            if (i == 0) return CgiVec(0f, H, 0f)
            if (i == rings) return CgiVec(0f, -H, 0f)
            val th = PI.toFloat() * i / rings
            val ph = 2f * PI.toFloat() * (j % seg) / seg
            return CgiVec(H * sin(th) * cos(ph), H * cos(th), H * sin(th) * sin(ph))
        }
        for (i in 0 until rings) for (j in 0 until seg) {
            val a = b.v(p(i, j)); val q = b.v(p(i, j + 1)); val c = b.v(p(i + 1, j + 1)); val d = b.v(p(i + 1, j))
            b.tri(a, q, c, smooth = true)
            b.tri(a, c, d, smooth = true)
        }
    }

    /** A sphere made of even triangles; [shape] moves each direction to a surface point and picks its part. */
    private fun icosphere(b: MeshBuilder, level: Int, smooth: Boolean, shape: (CgiVec) -> Pair<CgiVec, Int>) {
        val t = (1f + sqrt(5f)) / 2f
        val v = ArrayList<CgiVec>()
        for (p in arrayOf(
            floatArrayOf(-1f, t, 0f), floatArrayOf(1f, t, 0f), floatArrayOf(-1f, -t, 0f), floatArrayOf(1f, -t, 0f),
            floatArrayOf(0f, -1f, t), floatArrayOf(0f, 1f, t), floatArrayOf(0f, -1f, -t), floatArrayOf(0f, 1f, -t),
            floatArrayOf(t, 0f, -1f), floatArrayOf(t, 0f, 1f), floatArrayOf(-t, 0f, -1f), floatArrayOf(-t, 0f, 1f)
        )) v.add(CgiVec(p[0], p[1], p[2]).norm())
        var faces = listOf(
            intArrayOf(0, 11, 5), intArrayOf(0, 5, 1), intArrayOf(0, 1, 7), intArrayOf(0, 7, 10), intArrayOf(0, 10, 11),
            intArrayOf(1, 5, 9), intArrayOf(5, 11, 4), intArrayOf(11, 10, 2), intArrayOf(10, 7, 6), intArrayOf(7, 1, 8),
            intArrayOf(3, 9, 4), intArrayOf(3, 4, 2), intArrayOf(3, 2, 6), intArrayOf(3, 6, 8), intArrayOf(3, 8, 9),
            intArrayOf(4, 9, 5), intArrayOf(2, 4, 11), intArrayOf(6, 2, 10), intArrayOf(8, 6, 7), intArrayOf(9, 8, 1)
        )
        repeat(level) {
            val mids = HashMap<Long, Int>()
            fun mid(a: Int, c: Int): Int = mids.getOrPut((min(a, c).toLong() shl 32) or max(a, c).toLong()) {
                v.add((v[a] + v[c]).norm())
                v.size - 1
            }
            val next = ArrayList<IntArray>(faces.size * 4)
            for (f in faces) {
                val ab = mid(f[0], f[1]); val bc = mid(f[1], f[2]); val ca = mid(f[2], f[0])
                next.add(intArrayOf(f[0], ab, ca)); next.add(intArrayOf(f[1], bc, ab))
                next.add(intArrayOf(f[2], ca, bc)); next.add(intArrayOf(ab, bc, ca))
            }
            faces = next
        }
        for (f in faces) {
            val (p0, part) = shape(v[f[0]])
            b.tri(b.v(p0), b.v(shape(v[f[1]]).first), b.v(shape(v[f[2]]).first), part, smooth)
        }
    }

    /** A blossom tree: a bent trunk, branches and clusters of petals. The same shape every time. */
    private fun tree(low: Boolean): CgiMesh {
        val b = MeshBuilder(if (low) 0.3f else 0.11f)
        val r = java.util.Random(7L)
        fun rnd(a: Float) = (r.nextFloat() * 2f - 1f) * a
        val trunk = listOf(
            CgiVec(0f, -H, 0f), CgiVec(-0.03f, -0.32f, 0.01f), CgiVec(0.04f, -0.16f, -0.01f), CgiVec(0.01f, 0f, 0f)
        )
        b.tube(trunk, listOf(0.085f, 0.055f, 0.045f, 0.035f), if (low) 5 else 8, 1)
        val tips = arrayOf(
            CgiVec(-0.36f, 0.16f, 0.05f), CgiVec(-0.16f, 0.34f, -0.18f), CgiVec(0.04f, 0.42f, 0.05f),
            CgiVec(0.27f, 0.30f, 0.12f), CgiVec(0.38f, 0.12f, -0.08f), CgiVec(0.05f, 0.24f, 0.28f), CgiVec(-0.22f, 0.18f, -0.28f)
        )
        for ((i, tip) in tips.withIndex()) {
            val from = if (i % 2 == 0) trunk[2] else trunk[3]
            val mid = from.mix(tip, 0.5f) + CgiVec(rnd(0.07f), rnd(0.05f), rnd(0.07f))
            b.tube(listOf(from, mid, tip), listOf(0.028f, 0.016f, 0.007f), if (low) 3 else 5, 1)
        }
        val clusters = ArrayList<CgiVec>()
        clusters.addAll(tips)
        for (i in 0 until 8) clusters.add(CgiVec(rnd(0.34f), 0.24f + rnd(0.16f), rnd(0.24f)))
        for (c in clusters) leaves(b, c, 0.12f, if (low) 14 else 46, r)
        return b.build(true)
    }

    private fun torii(b: MeshBuilder) {
        for (side in intArrayOf(-1, 1)) {
            val x = 0.3f * side
            b.tube(listOf(CgiVec(x, -0.44f, 0f), CgiVec(x * 0.95f, -0.05f, 0f), CgiVec(x * 0.9f, 0.33f, 0f)), listOf(0.052f, 0.048f, 0.044f), 14, 0)
            b.box(x, -0.47f, 0f, 0.14f, 0.06f, 0.14f, 2)
        }
        b.box(0f, 0.19f, 0f, 0.82f, 0.06f, 0.055f, 0)
        b.box(0f, 0.275f, 0f, 0.09f, 0.11f, 0.045f, 1)
        // The two top beams curve upwards towards their ends
        fun beam(half: Float, y: Float, lift: Float, height: Float, depth: Float, part: Int) {
            val n = 8
            for (i in 0 until n) {
                val x0 = -half + 2f * half * i / n
                val x1 = -half + 2f * half * (i + 1) / n
                val y0 = y + lift * (x0 / half) * (x0 / half)
                val y1 = y + lift * (x1 / half) * (x1 / half)
                val z = depth / 2f
                b.hexa(
                    arrayOf(
                        CgiVec(x0, y0, -z), CgiVec(x1, y1, -z), CgiVec(x1, y1 + height, -z), CgiVec(x0, y0 + height, -z),
                        CgiVec(x0, y0, z), CgiVec(x1, y1, z), CgiVec(x1, y1 + height, z), CgiVec(x0, y0 + height, z)
                    ), part
                )
            }
        }
        beam(0.47f, 0.33f, 0.05f, 0.05f, 0.075f, 0)
        beam(0.53f, 0.38f, 0.07f, 0.045f, 0.12f, 1)
    }

    private fun lantern(b: MeshBuilder) {
        b.box(0f, -0.46f, 0f, 0.46f, 0.08f, 0.46f, 0)
        b.box(0f, -0.39f, 0f, 0.34f, 0.06f, 0.34f, 0)
        b.tube(listOf(CgiVec(0f, -0.36f, 0f), CgiVec(0f, -0.2f, 0f), CgiVec(0f, -0.02f, 0f)), listOf(0.09f, 0.07f, 0.09f), 10, 0)
        b.box(0f, 0.02f, 0f, 0.38f, 0.06f, 0.38f, 0)
        b.box(0f, 0.16f, 0f, 0.26f, 0.22f, 0.26f, 1)
        // Lit windows just outside each side of the lamp box
        val d = 0.132f
        val w = 0.085f
        val y0 = 0.09f
        val y1 = 0.23f
        fun window(c: CgiVec, right: CgiVec) {
            val a = c - right * w + CgiVec(0f, y0, 0f)
            val bb = c + right * w + CgiVec(0f, y0, 0f)
            val cc = c + right * w + CgiVec(0f, y1, 0f)
            val dd = c - right * w + CgiVec(0f, y1, 0f)
            b.tri(a, bb, cc, 2)
            b.tri(a, cc, dd, 2)
        }
        window(CgiVec(0f, 0f, d), CgiVec(1f, 0f, 0f))
        window(CgiVec(0f, 0f, -d), CgiVec(-1f, 0f, 0f))
        window(CgiVec(d, 0f, 0f), CgiVec(0f, 0f, -1f))
        window(CgiVec(-d, 0f, 0f), CgiVec(0f, 0f, 1f))
        val roof = arrayOf(CgiVec(-0.3f, 0.27f, 0.3f), CgiVec(0.3f, 0.27f, 0.3f), CgiVec(0.3f, 0.27f, -0.3f), CgiVec(-0.3f, 0.27f, -0.3f))
        val apex = CgiVec(0f, 0.43f, 0f)
        for (i in 0..3) b.tri(roof[i], roof[(i + 1) % 4], apex, 1)
        b.grid(CgiVec(-0.3f, 0.27f, -0.3f), CgiVec(0.6f, 0f, 0f), CgiVec(0f, 0f, 0.6f), 1, part = 1)
        b.box(0f, 0.46f, 0f, 0.07f, 0.08f, 0.07f, 0)
    }
}

/** Splits every triangle into four, putting the new points after the old ones, so old point numbers still fit. */
internal fun CgiMesh.subdivided(): CgiMesh {
    val out = ArrayList<Float>(pos.size * 2)
    for (f in pos) out.add(f)
    val mids = HashMap<Long, Int>()
    fun mid(a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        val key = (lo.toLong() shl 32) or hi.toLong()
        return mids.getOrPut(key) {
            for (k in 0..2) out.add((pos[a * 3 + k] + pos[b * 3 + k]) * 0.5f)
            out.size / 3 - 1
        }
    }
    val tris = ArrayList<Int>(tri.size * 4)
    val parts = ArrayList<Int>(triCount * 4)
    val smooths = ArrayList<Boolean>(triCount * 4)
    for (t in 0 until triCount) {
        val a = tri[t * 3]
        val b = tri[t * 3 + 1]
        val c = tri[t * 3 + 2]
        val ab = mid(a, b)
        val bc = mid(b, c)
        val ca = mid(c, a)
        for (v in intArrayOf(a, ab, ca, ab, b, bc, ca, bc, c, ab, bc, ca)) tris.add(v)
        repeat(4) {
            parts.add(part[t])
            smooths.add(smooth[t])
        }
    }
    return CgiMesh(out.toFloatArray(), tris.toIntArray(), parts.toIntArray(), smooths.toBooleanArray(), twoSided)
}

