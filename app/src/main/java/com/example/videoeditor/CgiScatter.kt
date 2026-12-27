package com.example.videoeditor

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Scatters copies of a kind over the surface of an object: grass or fur on a sphere, bushes or rocks on
 * the ground. Each copy stands on the surface, pointing the way the surface faces.
 */
internal object CgiScatter {
    /** Most copies one scatter makes, so the scene stays fast to draw. */
    const val MAX_COUNT = 300

    /** A point on a surface, and the direction the surface faces there. */
    class Spot(val pos: CgiVec, val normal: CgiVec)

    /**
     * Random points on the triangles of a mesh, in world space. Triangles are picked by area, so the copies
     * spread evenly. [world] holds the mesh's world positions, three floats per vertex.
     */
    fun spots(mesh: CgiMesh, world: FloatArray, count: Int, rnd: Random): List<Spot> {
        val tris = mesh.triCount
        if (tris == 0 || count <= 0) return emptyList()
        // The middle of the mesh, and whether it is flat: a flat surface faces up, a closed one faces out
        var cx = 0f
        var cy = 0f
        var cz = 0f
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        val n = mesh.vertexCount
        for (v in 0 until n) {
            val x = world[v * 3]
            val y = world[v * 3 + 1]
            val z = world[v * 3 + 2]
            cx += x; cy += y; cz += z
            minX = min(minX, x); maxX = max(maxX, x)
            minY = min(minY, y); maxY = max(maxY, y)
            minZ = min(minZ, z); maxZ = max(maxZ, z)
        }
        if (n == 0) return emptyList()
        cx /= n; cy /= n; cz /= n
        val extent = max(maxX - minX, max(maxY - minY, maxZ - minZ))
        val flat = extent > 0f && (maxY - minY) < 0.05f * extent

        // Cumulative triangle areas, to pick triangles by size
        val cum = FloatArray(tris)
        var total = 0f
        for (t in 0 until tris) {
            val a = mesh.tri[t * 3]
            val b = mesh.tri[t * 3 + 1]
            val c = mesh.tri[t * 3 + 2]
            val (nx, ny, nz) = cross(world, a, b, c)
            total += sqrt(nx * nx + ny * ny + nz * nz) * 0.5f
            cum[t] = total
        }
        if (total <= 0f) return emptyList()

        val out = ArrayList<Spot>(count)
        repeat(count) {
            val r = rnd.nextFloat() * total
            var lo = 0
            var hi = tris - 1
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (cum[mid] < r) lo = mid + 1 else hi = mid
            }
            val t = lo
            val a = mesh.tri[t * 3]
            val b = mesh.tri[t * 3 + 1]
            val c = mesh.tri[t * 3 + 2]
            var u = rnd.nextFloat()
            var v = rnd.nextFloat()
            if (u + v > 1f) {
                u = 1f - u
                v = 1f - v
            }
            val px = world[a * 3] + u * (world[b * 3] - world[a * 3]) + v * (world[c * 3] - world[a * 3])
            val py = world[a * 3 + 1] + u * (world[b * 3 + 1] - world[a * 3 + 1]) + v * (world[c * 3 + 1] - world[a * 3 + 1])
            val pz = world[a * 3 + 2] + u * (world[b * 3 + 2] - world[a * 3 + 2]) + v * (world[c * 3 + 2] - world[a * 3 + 2])
            val (fx, fy, fz) = cross(world, a, b, c)
            val len = sqrt(fx * fx + fy * fy + fz * fz)
            var nx = if (len > 0f) fx / len else 0f
            var ny = if (len > 0f) fy / len else 1f
            var nz = if (len > 0f) fz / len else 0f
            if (flat) {
                if (ny < 0f) {
                    nx = -nx; ny = -ny; nz = -nz
                }
            } else if ((nx * (px - cx) + ny * (py - cy) + nz * (pz - cz)) < 0f) {
                nx = -nx; ny = -ny; nz = -nz
            }
            out.add(Spot(CgiVec(px, py, pz), CgiVec(nx, ny, nz)))
        }
        return out
    }

    private data class Tri(val x: Float, val y: Float, val z: Float)

    private fun cross(p: FloatArray, a: Int, b: Int, c: Int): Tri {
        val e1x = p[b * 3] - p[a * 3]
        val e1y = p[b * 3 + 1] - p[a * 3 + 1]
        val e1z = p[b * 3 + 2] - p[a * 3 + 2]
        val e2x = p[c * 3] - p[a * 3]
        val e2y = p[c * 3 + 1] - p[a * 3 + 1]
        val e2z = p[c * 3 + 2] - p[a * 3 + 2]
        return Tri(e1y * e2z - e1z * e2y, e1z * e2x - e1x * e2z, e1x * e2y - e1y * e2x)
    }

    /**
     * Euler angles (degrees, as a pose stores them) that turn the up direction onto [n], then turn the
     * copy by [yaw] around its own up direction.
     */
    fun orient(n: CgiVec, yaw: Float): CgiVec {
        val len = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
        val nx = if (len > 0f) n.x / len else 0f
        val ny = if (len > 0f) n.y / len else 1f
        val nz = if (len > 0f) n.z / len else 0f
        // Rotation from up (0, 1, 0) to n: around the axis up x n, by the angle between them
        val ax = nz
        val az = -nx
        val axisLen = sqrt(ax * ax + az * az)
        val angle = acos(ny.coerceIn(-1f, 1f))
        val r = FloatArray(9)
        if (axisLen < 1e-6f) {
            // Straight up, or straight down: turn half a circle around x for down
            if (ny < 0f) {
                r[0] = 1f; r[4] = -1f; r[8] = -1f
            } else {
                r[0] = 1f; r[4] = 1f; r[8] = 1f
            }
        } else {
            val kx = ax / axisLen
            val kz = az / axisLen
            val s = sin(angle)
            val c = cos(angle)
            val t = 1f - c
            // Rodrigues' formula for the axis (kx, 0, kz)
            r[0] = c + t * kx * kx
            r[1] = -s * kz
            r[2] = t * kx * kz
            r[3] = s * kz
            r[4] = c
            r[5] = -s * kx
            r[6] = t * kx * kz
            r[7] = s * kx
            r[8] = c + t * kz * kz
        }
        // Then the yaw around the up direction: R * Ry(yaw)
        val yr = yaw * Math.PI.toFloat() / 180f
        val cy = cos(yr)
        val sy = sin(yr)
        val m = FloatArray(9)
        for (row in 0..2) {
            m[row * 3] = r[row * 3] * cy + r[row * 3 + 2] * -sy
            m[row * 3 + 1] = r[row * 3 + 1]
            m[row * 3 + 2] = r[row * 3] * sy + r[row * 3 + 2] * cy
        }
        return CgiXform.eulerOf(m)
    }

    /**
     * Makes copies of [kind] on the surface of [src], as new objects in the scene. Each copy is sized by [size]
     * with a little variety. Returns the copies, so the caller can select them.
     */
    fun scatter(
        s: CgiScene, src: CgiObj, kind: CgiKind, mat: CgiMaterial, name: String,
        size: Float, count: Int, frame: Float, rnd: Random
    ): List<CgiObj> {
        if (!src.kind.hasMesh) return emptyList()
        val mesh = CgiGeom.meshOf(src, false)
        val world = FloatArray(mesh.pos.size)
        CgiGeom.worldVerts(src, mesh, s.world(src, frame), 0f, world, s.world.wind, s.world.windAngle)
        val made = ArrayList<CgiObj>()
        for ((i, spot) in spots(mesh, world, min(count, MAX_COUNT), rnd).withIndex()) {
            val yaw = rnd.nextFloat() * 360f
            val k = size * (0.7f + 0.6f * rnd.nextFloat())
            val o = CgiObj(
                s.nextId++, "$name ${i + 1}", kind, mat,
                CgiPose(spot.pos, orient(spot.normal, yaw), CgiVec(k, k, k))
            )
            s.objects.add(o)
            made.add(o)
        }
        return made
    }
}
