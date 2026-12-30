package com.example.videoeditor

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

// The software 3D pipeline: geometry, lighting, clipping and depth order. No Android types, so it is testable.

/** An orbit camera. The pose holds (yaw, pitch, distance) as position and the target as rotation. */
internal class CgiCamera(pose: CgiPose, fov: Float, val cx: Float, val cy: Float, frameW: Float, frameH: Float) {
    val eye: CgiVec
    val f: CgiVec
    val r: CgiVec
    val u: CgiVec
    val focal: Float
    /** Half the frame's width and height, as a fraction of the distance: a point is in view while its sideways offset is within these. */
    val tanX: Float
    val tanY: Float

    init {
        val yaw = pose.pos.x
        val pitch = pose.pos.y.coerceIn(-1.5f, 1.5f)
        eye = pose.rot + CgiVec(cos(pitch) * sin(yaw), sin(pitch), cos(pitch) * cos(yaw)) * pose.pos.z
        f = (pose.rot - eye).norm()
        r = f.cross(CgiVec(0f, 1f, 0f)).norm()
        u = r.cross(f)
        focal = max(1f, min(frameW, frameH)) / 2f / tan(fov * PI.toFloat() / 360f)
        tanX = frameW / 2f / focal
        tanY = frameH / 2f / focal
    }

    fun depth(p: CgiVec): Float = (p - eye).dot(f)

    /** Screen x, y and depth, or null behind the camera. */
    fun project(p: CgiVec): FloatArray? {
        val d = p - eye
        val z = d.dot(f)
        if (z < NEAR) return null
        return floatArrayOf(cx + focal * d.dot(r) / z, cy - focal * d.dot(u) / z, z)
    }

    /** Direction of the ray from the eye through a screen point. */
    fun ray(x: Float, y: Float): CgiVec = (f * focal + r * (x - cx) - u * (y - cy)).norm()

    companion object {
        const val NEAR = 0.05f
    }
}

internal object CgiGeom {
    /** The mesh an object is drawn with: edited objects keep the full mesh their edits were made on. */
    /** The mesh an item is drawn with. A sculpted or painted item uses the finer one, which keeps its points. */
    fun meshOf(o: CgiObj, low: Boolean): CgiMesh = o.custom ?: if (o.edits != null && o.kind.editable) CgiMeshes.refined(o.kind) else CgiMeshes.get(o.kind, low && o.edits == null)

    /** The mesh that edit data is sized to. A first edit uses the finer mesh too. */
    fun editMesh(o: CgiObj): CgiMesh = o.custom ?: if (o.kind.editable) CgiMeshes.refined(o.kind) else CgiMeshes.get(o.kind, false)

    fun waveHeight(x: Float, z: Float, time: Float): Float =
        0.012f * (sin(x * 9f + time * 1.6f) + sin(z * 13f - time * 1.1f) + sin((x + z) * 6f + time * 0.7f))

    /** Offset of a point of a tree crown in the wind, in object space. Points at the base do not move. */
    fun sway(x: Float, y: Float, z: Float, time: Float, wind: Float, angle: Float, out: FloatArray, scale: Float = 1f) {
        out[0] = 0f
        out[1] = 0f
        out[2] = 0f
        if (wind <= 0f || y <= 0f) return
        val bend = wind * 0.12f * scale * y * y
        val gust = 0.6f + 0.4f * kotlin.math.sin(time * 1.3f + x * 0.9f + z * 0.7f)
        out[0] = kotlin.math.cos(angle) * bend * gust
        out[2] = kotlin.math.sin(angle) * bend * gust
    }

    /** Local vertex positions with sculpting (and water waves) applied, then moved into the world. */
    fun worldVerts(
        o: CgiObj, mesh: CgiMesh, x: CgiXform, time: Float, out: FloatArray,
        worldWind: Float = 0f, windAngle: Float = 0f
    ) {
        val wind = worldWind * o.windAmount
        val off = o.edits?.offsets?.takeIf { it.size == mesh.pos.size }
        // Painted water runs downhill; it is worked out once per call from the sculpted surface
        val flow = if (o.kind == CgiKind.WATER) CgiWater.analyse(mesh, off, o.edits?.paint) else null
        val m = x.m
        val t = x.t
        // How much each kind bends in the wind: grass most, tree crowns least
        val stiff = when (o.kind) {
            CgiKind.TREE, CgiKind.PINE, CgiKind.ROUND_TREE -> 1f
            CgiKind.BUSH -> 2f
            CgiKind.GRASS -> 12f
            else -> 0f
        }
        val bent = if (wind > 0f && stiff > 0f) FloatArray(3) else null
        for (v in 0 until mesh.vertexCount) {
            var px = mesh.pos[v * 3]
            var py = mesh.pos[v * 3 + 1]
            var pz = mesh.pos[v * 3 + 2]
            if (off != null) {
                px += off[v * 3]; py += off[v * 3 + 1]; pz += off[v * 3 + 2]
            }
            if (bent != null) {
                sway(px, py, pz, time, wind, windAngle, bent, stiff)
                px += bent[0]; pz += bent[2]
            }
            if (o.kind == CgiKind.WATER) {
                py += waveHeight(px, pz, time)
                if (flow != null) py += CgiWater.wave(flow, v, px, pz, time)
            }
            out[v * 3] = m[0] * px + m[1] * py + m[2] * pz + t.x
            out[v * 3 + 1] = m[3] * px + m[4] * py + m[5] * pz + t.y
            out[v * 3 + 2] = m[6] * px + m[7] * py + m[8] * pz + t.z
        }
        // The floor is the ground at height 0: an object cannot go under it. One that sinks below is lifted
        // until its lowest point rests on the floor, so its shape stays whole.
        if (!o.kind.lamp && o.kind != CgiKind.PLANE && o.kind != CgiKind.WATER && o.kind != CgiKind.GROUP) {
            var low = Float.MAX_VALUE
            for (v in 0 until mesh.vertexCount) if (out[v * 3 + 1] < low) low = out[v * 3 + 1]
            if (low < 0f) for (v in 0 until mesh.vertexCount) out[v * 3 + 1] -= low
        }
    }

    /** Distance along the ray to triangle (a, b, c), or -1 when it misses. Both faces count. */
    fun rayTriangle(o: CgiVec, d: CgiVec, a: CgiVec, b: CgiVec, c: CgiVec): Float {
        val e1 = b - a
        val e2 = c - a
        val p = d.cross(e2)
        val det = e1.dot(p)
        if (abs(det) < 1e-9f) return -1f
        val inv = 1f / det
        val s = o - a
        val u = s.dot(p) * inv
        if (u < 0f || u > 1f) return -1f
        val q = s.cross(e1)
        val v = d.dot(q) * inv
        if (v < 0f || u + v > 1f) return -1f
        val t = e2.dot(q) * inv
        return if (t > 0.001f) t else -1f
    }

    fun vec(a: FloatArray, i: Int) = CgiVec(a[i * 3], a[i * 3 + 1], a[i * 3 + 2])

    /** Nearest hit of a ray on an object's mesh: distance and point. */
    fun rayHit(scene: CgiScene, o: CgiObj, frame: Float, eye: CgiVec, dir: CgiVec): Pair<Float, CgiVec>? {
        if (!o.kind.hasMesh) return null
        val mesh = meshOf(o, false)
        val w = FloatArray(mesh.pos.size)
        worldVerts(o, mesh, scene.world(o, frame), 0f, w)
        var best = Float.MAX_VALUE
        for (t in 0 until mesh.triCount) {
            val d = rayTriangle(eye, dir, vec(w, mesh.tri[t * 3]), vec(w, mesh.tri[t * 3 + 1]), vec(w, mesh.tri[t * 3 + 2]))
            if (d > 0f && d < best) best = d
        }
        return if (best == Float.MAX_VALUE) null else Pair(best, eye + dir * best)
    }

    /** The eight corners of an object's box in the world; a group gets the box around its children. */
    fun boxCorners(scene: CgiScene, o: CgiObj, frame: Float): List<CgiVec> {
        if (o.kind == CgiKind.GROUP) {
            val pts = scene.objects.filter { it.parent == o.id }.flatMap { boxCorners(scene, it, frame) }
            if (pts.isEmpty()) return emptyList()
            val lo = CgiVec(pts.minOf { it.x }, pts.minOf { it.y }, pts.minOf { it.z })
            val hi = CgiVec(pts.maxOf { it.x }, pts.maxOf { it.y }, pts.maxOf { it.z })
            return corners(lo, hi)
        }
        val x = scene.world(o, frame)
        if (o.kind == CgiKind.SMOKE) return corners(CgiVec(-0.5f, -0.5f, -0.5f), CgiVec(0.5f, 0.5f, 0.5f)).map { x.point(it) }
        val mesh = meshOf(o, false)
        return corners(mesh.min, mesh.max).map { x.point(it) }
    }

    private fun corners(a: CgiVec, b: CgiVec) = listOf(
        CgiVec(a.x, a.y, a.z), CgiVec(b.x, a.y, a.z), CgiVec(b.x, b.y, a.z), CgiVec(a.x, b.y, a.z),
        CgiVec(a.x, a.y, b.z), CgiVec(b.x, a.y, b.z), CgiVec(b.x, b.y, b.z), CgiVec(a.x, b.y, b.z)
    )

    /** The object under a screen point, or -1. */
    fun pick(scene: CgiScene, cam: CgiCamera, frame: Float, x: Float, y: Float): Int {
        val dir = cam.ray(x, y)
        var best = Float.MAX_VALUE
        var id = -1
        var floor = -1
        var floorD = Float.MAX_VALUE
        for (o in scene.objects) {
            if (!scene.shown(o)) continue
            if (o.kind == CgiKind.SMOKE) {
                val c = scene.world(o, frame).point(CgiVec.ZERO)
                val p = cam.project(c) ?: continue
                val rad = cam.focal * 0.4f * o.pose(frame).scl.x / p[2]
                val d = (c - cam.eye).length()
                if ((p[0] - x) * (p[0] - x) + (p[1] - y) * (p[1] - y) < rad * rad && d < best) {
                    best = d; id = o.id
                }
                continue
            }
            val hit = rayHit(scene, o, frame, cam.eye, dir) ?: continue
            // A big flat ground is chosen only when nothing else is under the finger
            if (o.kind == CgiKind.PLANE || o.kind == CgiKind.WATER) {
                if (hit.first < floorD) { floorD = hit.first; floor = o.id }
            } else if (hit.first < best) {
                best = hit.first; id = o.id
            }
        }
        return if (id != -1) id else floor
    }
}

internal enum class CgiSpriteType { HALO, SMOKE, PETAL, SNOW, RAIN }

internal class CgiSprite(
    val type: CgiSpriteType,
    val x: Float,
    val y: Float,
    val depth: Float,
    val radius: Float,
    val color: Int,
    val alpha: Float,
    val angle: Float = 0f
)

/** Screen triangles of one picture, in buffers that are reused from frame to frame. */
internal class CgiFrame {
    var xy = FloatArray(6 * 4096)
        private set
    var color = IntArray(3 * 4096)
        private set
    var depth = FloatArray(4096)
        private set
    /** 1/depth of each corner of a triangle, for the z-buffer. */
    var invZ = FloatArray(3 * 4096)
        private set
    var layer = ByteArray(4096)
        private set
    /** The picture laid on each triangle ([CgiSurface.NONE] for none), and where its corners lie on it. */
    var picture = ByteArray(4096)
        private set
    var uv = FloatArray(6 * 4096)
        private set
    /** The step on the picture towards the sun (x, y) and how strongly the relief shows, per triangle. */
    var relief = FloatArray(3 * 4096)
        private set
    var count = 0
        private set
    var order = LongArray(4096)
        private set
    val sprites = ArrayList<CgiSprite>()
    /** Blend mode of each layer from [BLEND_BASE] up. */
    val blends = ArrayList<CgiBlend>()

    fun clear() {
        count = 0
        sprites.clear()
        blends.clear()
    }

    fun blendLayer(b: CgiBlend): Int {
        var i = blends.indexOf(b)
        if (i < 0) {
            blends.add(b)
            i = blends.size - 1
        }
        return BLEND_BASE + i
    }

    fun add(
        x0: Float, y0: Float, c0: Int, x1: Float, y1: Float, c1: Int, x2: Float, y2: Float, c2: Int,
        d: Float, l: Int, z0: Float, z1: Float, z2: Float
    ) {
        if (count == depth.size) grow()
        picture[count] = 0
        val i = count * 6
        xy[i] = x0; xy[i + 1] = y0; xy[i + 2] = x1; xy[i + 3] = y1; xy[i + 4] = x2; xy[i + 5] = y2
        color[count * 3] = c0; color[count * 3 + 1] = c1; color[count * 3 + 2] = c2
        invZ[count * 3] = z0; invZ[count * 3 + 1] = z1; invZ[count * 3 + 2] = z2
        depth[count] = d
        layer[count] = l.toByte()
        count++
    }

    /** Lays a picture on the triangle added last. */
    fun texture(
        id: Int, u0: Float, v0: Float, u1: Float, v1: Float, u2: Float, v2: Float, towardU: Float, towardV: Float, strength: Float
    ) {
        val i = (count - 1) * 6
        uv[i] = u0; uv[i + 1] = v0; uv[i + 2] = u1; uv[i + 3] = v1; uv[i + 4] = u2; uv[i + 5] = v2
        val r = (count - 1) * 3
        relief[r] = towardU; relief[r + 1] = towardV; relief[r + 2] = strength
        picture[count - 1] = id.toByte()
    }

    private fun grow() {
        val n = depth.size * 2
        xy = xy.copyOf(n * 6)
        color = color.copyOf(n * 3)
        depth = depth.copyOf(n)
        invZ = invZ.copyOf(n * 3)
        layer = layer.copyOf(n)
        picture = picture.copyOf(n)
        uv = uv.copyOf(n * 6)
        relief = relief.copyOf(n * 3)
        order = LongArray(n)
    }

    /** Sorts by layer, then far to near. [order] holds the triangle index in its low 24 bits. */
    fun sort() {
        for (i in 0 until count) {
            val bits = depth[i].toBits()
            order[i] = (layer[i].toLong() shl 56) or ((Int.MAX_VALUE - bits).toLong() shl 24) or i.toLong()
        }
        java.util.Arrays.sort(order, 0, count)
        sprites.sortByDescending { it.depth }
    }

    companion object {
        const val FLOOR = 0
        const val SHADOW = 1
        const val MAIN = 2
        const val BLEND_BASE = 3
        const val INDEX_MASK = 0xFFFFFFL
    }
}

/** An extra translucent copy of an object at another frame (onion skin). */
internal class CgiGhost(val id: Int, val frame: Float, val tint: Int, val alpha: Float)

internal class CgiPipeline {
    private var world = FloatArray(3 * 2048)
    private var cam = FloatArray(3 * 2048)
    private var normals = FloatArray(3 * 2048)

    // A smooth point is shared by about six triangles; its colour is worked out once per item
    private var shadeColor = IntArray(2048)
    private var shadeStamp = IntArray(2048)
    private var shadeSerial = 0

    /** Off only in tests, to compare against the full shadow. */
    var cullShadows = true

    /** Off only in tests, to compare against drawing every item. */
    var cullObjects = true

    // Light and fog, prepared once per picture
    private var lx = 0f
    private var ly = 1f
    private var lz = 0f
    private var sun = FloatArray(3)
    private var fogColor = FloatArray(3)
    private var fog = 0f

    // Time of the picture and how fast the fog drifts (it drifts faster in wind)
    private var clock = 0f
    private var driftSpeed = 0.25f
    private var ambient = 0.38f
    private var lights: List<CgiLight> = emptyList()

    private val clipIn = Array(3) { FloatArray(3) }
    private val clipOut = Array(4) { FloatArray(3) }
    private val clipColIn = IntArray(3)
    private val clipColOut = IntArray(4)
    private val clipUvIn = Array(3) { FloatArray(2) }
    private val clipUvOut = Array(4) { FloatArray(2) }

    // The picture of the triangle being sent out, and its relief
    private var surfaceId = 0
    private var towardU = 0f
    private var towardV = 0f
    private var strength = 0f
    private val corners = CgiSurface.Corners()

    fun build(
        scene: CgiScene,
        frame: Float,
        camera: CgiCamera,
        low: Boolean,
        out: CgiFrame,
        ghosts: List<CgiGhost> = emptyList(),
        coarseFar: Boolean = false
    ) {
        out.clear()
        val time = frame / max(1, scene.fps)
        val dir = scene.sunDir(frame)
        lx = dir.x; ly = dir.y; lz = dir.z
        rgb(scene.sunColor, sun)
        for (i in 0..2) sun[i] *= scene.sunPower
        rgb(scene.world.fogColor, fogColor)
        fog = scene.world.fog
        clock = time
        driftSpeed = 0.25f + scene.world.wind * 0.9f
        ambient = scene.ambient
        lights = scene.lights
        // Objects that give light are lights at their centre, so the scene around them is lit by their colour
        var emitters: ArrayList<CgiLight>? = null
        for (o in scene.objects) {
            if (o.material.emit <= 0f || !scene.shown(o) || o.kind == CgiKind.GROUP || o.kind == CgiKind.SMOKE) continue
            val at = scene.world(o, frame).point(CgiVec.ZERO)
            (emitters ?: ArrayList<CgiLight>().also { emitters = it }).add(CgiLight(-o.id, o.material.color, o.material.emit, at))
        }
        emitters?.let { lights = lights + it }

        for (o in scene.objects) {
            if (!scene.shown(o) || o.kind == CgiKind.GROUP || o.kind.lamp) continue
            if (o.kind == CgiKind.SMOKE) {
                smoke(scene, o, frame, time, camera, out)
                continue
            }
            addObject(scene, o, frame, time, camera, low, out, null, coarseFar)
        }
        for (g in ghosts) {
            val o = scene.byId(g.id) ?: continue
            if (o.kind.hasMesh) addObject(scene, o, g.frame, time, camera, true, out, g)
        }
        if (scene.shadows && ly > 0.05f) shadows(scene, frame, time, camera, low, out, coarseFar)
        if (scene.world.glow > 0f) halos(scene, frame, camera, out)
        particles(scene, time, camera, out)
        out.sort()
    }

    private companion object {
        /** Below this size relative to the distance (radius over distance) a sculpted item is drawn coarse in the preview. */
        const val COARSE_RATIO = 0.12f
    }

    private fun ensure(n: Int) {
        if (world.size < n) {
            world = FloatArray(n)
            cam = FloatArray(n)
            normals = FloatArray(n)
        }
    }

    private fun toCamera(c: CgiCamera, n: Int) {
        for (v in 0 until n) {
            val dx = world[v * 3] - c.eye.x
            val dy = world[v * 3 + 1] - c.eye.y
            val dz = world[v * 3 + 2] - c.eye.z
            cam[v * 3] = dx * c.r.x + dy * c.r.y + dz * c.r.z
            cam[v * 3 + 1] = dx * c.u.x + dy * c.u.y + dz * c.u.z
            cam[v * 3 + 2] = dx * c.f.x + dy * c.f.y + dz * c.f.z
        }
    }

    private fun isFloor(o: CgiObj, x: CgiXform, camera: CgiCamera): Boolean {
        if (o.kind != CgiKind.PLANE && o.kind != CgiKind.WATER) return false
        val up = x.vector(CgiVec(0f, 1f, 0f)).norm()
        return up.y > 0.98f && camera.eye.y > x.t.y && x.t.y < 0.05f
    }

    /**
     * A small item, far off on screen, is drawn with its coarse mesh. For a sculpted item the coarse mesh uses the
     * first points of the fine one, so the sculpting still applies. Only the preview asks for this; export never does.
     */
    private fun isFar(full: CgiMesh, x: CgiXform, camera: CgiCamera): Boolean {
        val centre = x.point((full.min + full.max) * 0.5f)
        val d = (centre - camera.eye).length()
        if (d <= 1e-3f) return false
        val radius = (full.max - full.min).length() * 0.5f * x.vector(CgiVec(1f, 0f, 0f)).length()
        return radius < COARSE_RATIO * d
    }

    /**
     * Whether any part of the item can be in view. Its box is wrapped in a sphere, grown for the lift to the floor
     * and for the sway of plants, and the sphere is tested against the view. Shadows are not culled here: an item
     * out of view can still cast a shadow into it, and the shadow pass works from every item.
     */
    /** Stone kinds whose pictures get a seed of their own per item. */
    private fun variesAsStone(kind: CgiKind) = kind == CgiKind.ROCK || kind == CgiKind.SLAB || kind.name.startsWith("RUIN_")

    private fun inView(scene: CgiScene, o: CgiObj, mesh: CgiMesh, x: CgiXform, camera: CgiCamera): Boolean {
        val half = (mesh.max - mesh.min) * 0.5f
        val scale = max(
            x.vector(CgiVec(1f, 0f, 0f)).length(),
            max(x.vector(CgiVec(0f, 1f, 0f)).length(), x.vector(CgiVec(0f, 0f, 1f)).length())
        )
        val windy = scene.world.wind > 0f && o.windAmount > 0f
        val r = half.length() * scale * 1.5f + 0.5f + if (windy) 1f else 0f
        val d = x.point((mesh.min + mesh.max) * 0.5f) - camera.eye
        val z = d.dot(camera.f)
        if (z < -r) return false
        // Close to the eye, or the eye is inside the sphere: always worth working out
        if (z < r) return true
        if (abs(d.dot(camera.r)) - r > z * camera.tanX) return false
        if (abs(d.dot(camera.u)) - r > z * camera.tanY) return false
        return true
    }

    private fun addObject(
        scene: CgiScene, o: CgiObj, frame: Float, time: Float, camera: CgiCamera, low: Boolean,
        out: CgiFrame, ghost: CgiGhost?, coarseFar: Boolean = false
    ) {
        val liquid = CgiLiquid.meshAt(scene, o, frame)
        var full = liquid ?: CgiGeom.meshOf(o, low)
        val x = scene.world(o, frame)
        if (ghost == null && cullObjects && !inView(scene, o, full, x, camera)) return
        val far = coarseFar && ghost == null && o.custom == null && liquid == null && o.kind != CgiKind.WATER && isFar(full, x, camera)
        // An item nobody has sculpted is drawn with its low detail mesh when it is far off
        if (far && o.edits == null) full = CgiMeshes.get(o.kind, true)
        ensure(full.pos.size)
        CgiGeom.worldVerts(o, full, x, time, world, scene.world.wind, scene.world.windAngle)
        toCamera(camera, full.vertexCount)
        val mesh = if (far && o.edits != null && o.kind.editable) CgiMeshes.get(o.kind, false) else full
        vertexNormals(mesh)
        val layer = when {
            ghost != null -> CgiFrame.MAIN
            isFloor(o, x, camera) -> CgiFrame.FLOOR
            o.blend != CgiBlend.NORMAL -> out.blendLayer(o.blend)
            else -> CgiFrame.MAIN
        }
        val paint = o.edits?.paint?.takeIf { it.size >= mesh.vertexCount }
        val alpha = ((ghost?.alpha ?: o.opacity) * 255f).toInt().coerceIn(0, 255)
        if (alpha == 0) return
        val m = o.material
        val tri = mesh.tri
        val ex = camera.eye.x; val ey = camera.eye.y; val ez = camera.eye.z
        val serial = nextShadeSerial(mesh.vertexCount)
        val open = if (ghost == null) openness(mesh, o.kind) else null
        // The pictures are fixed to the item: they are sized by its scale at the start, so they do not slide
        // while it moves or grows
        val rest = scene.world(o, 0f)
        val sx = rest.vector(CgiVec(1f, 0f, 0f)).length()
        val sy = rest.vector(CgiVec(0f, 1f, 0f)).length()
        val sz = rest.vector(CgiVec(0f, 0f, 1f)).length()
        val shape = full.pos
        val bent = o.edits?.offsets?.takeIf { it.size == shape.size }
        val height = max(1e-4f, mesh.max.y - mesh.min.y)
        // Ripples travel over water
        val slideU = if (o.kind == CgiKind.WATER) (time * 9f) % 256f else 0f
        val slideV = if (o.kind == CgiKind.WATER) (time * 6f) % 256f else 0f
        val rim = if (o.kind == CgiKind.PLANE || o.kind == CgiKind.MOON) 0f else if (o.kind == CgiKind.WATER) 0.7f else 1f
        // A texture the user chose replaces the item's own surface
        val textured = CgiSurface.textureSpec(o.texture)
        // Stone items each get their own seed, so two of the same stone do not look identical
        val stoneSeed = o.id * -1640531535
        for (t in 0 until mesh.triCount) {
            val a = tri[t * 3]; val b = tri[t * 3 + 1]; val c = tri[t * 3 + 2]
            val ax = world[a * 3]; val ay = world[a * 3 + 1]; val az = world[a * 3 + 2]
            val e1x = world[b * 3] - ax; val e1y = world[b * 3 + 1] - ay; val e1z = world[b * 3 + 2] - az
            val e2x = world[c * 3] - ax; val e2y = world[c * 3 + 1] - ay; val e2z = world[c * 3 + 2] - az
            var nx = e1y * e2z - e1z * e2y
            var ny = e1z * e2x - e1x * e2z
            var nz = e1x * e2y - e1y * e2x
            val facing = nx * (ex - ax) + ny * (ey - ay) + nz * (ez - az)
            val flip = facing < 0f
            if (flip && !mesh.twoSided) continue
            if (flip) { nx = -nx; ny = -ny; nz = -nz }
            val nl = sqrt(nx * nx + ny * ny + nz * nz)
            if (nl < 1e-12f) continue
            nx /= nl; ny /= nl; nz /= nl
            val part = mesh.part[t]
            val partBase = if (ghost != null) ghost.tint else CgiMeshes.partColor(o.kind, part, m.color)
            val glow = max(m.glow, CgiMeshes.partGlow(o.kind, part))
            surfaceId = CgiSurface.NONE
            if (ghost == null) {
                val p = corners.p
                for (k in 0..2) {
                    val v = tri[t * 3 + k]
                    p[k * 3] = (shape[v * 3] + (bent?.get(v * 3) ?: 0f)) * sx
                    p[k * 3 + 1] = (shape[v * 3 + 1] + (bent?.get(v * 3 + 1) ?: 0f)) * sy
                    p[k * 3 + 2] = (shape[v * 3 + 2] + (bent?.get(v * 3 + 2) ?: 0f)) * sz
                }
                val painted = paint != null && (paint[a] != 0 || paint[b] != 0 || paint[c] != 0)
                val ux = p[3] - p[0]; val uy = p[4] - p[1]; val uz = p[5] - p[2]
                val wx = p[6] - p[0]; val wy = p[7] - p[1]; val wz = p[8] - p[2]
                val upX = uy * wz - uz * wy; val upY = uz * wx - ux * wz; val upZ = ux * wy - uy * wx
                val upward = upY / (sqrt(upX * upX + upY * upY + upZ * upZ) + 1e-12f)
                val middle = (p[1] + p[4] + p[7]) / 3f / max(1e-4f, sy)
                val surface = textured ?: CgiSurface.of(o.kind, part, m, painted, upward, middle)
                if (surface != null) {
                    CgiSurface.map(surface, corners, sx, sy, sz, if (textured == null && variesAsStone(o.kind)) stoneSeed else 0)
                    surfaceId = surface.picture
                    if (surfaceId == CgiSurface.WATER) for (k in 0..2) { corners.uv[k * 2] += slideU; corners.uv[k * 2 + 1] += slideV }
                    // Whole pictures are taken away from the coordinates, so they stay small and exact
                    val baseU = floor(corners.uv[0] / 256f) * 256f
                    val baseV = floor(corners.uv[1] / 256f) * 256f
                    for (k in 0..2) {
                        clipUvIn[k][0] = corners.uv[k * 2] - baseU
                        clipUvIn[k][1] = corners.uv[k * 2 + 1] - baseV
                    }
                    lightOnPicture(e1x, e1y, e1z, e2x, e2y, e2z)
                    val facingSun = max(0f, nx * lx + ny * ly + nz * lz)
                    strength = surface.bump * (0.55f + 0.45f * facingSun) * (1f - 0.6f * glow)
                }
            }
            for (k in 0..2) {
                val v = tri[t * 3 + k]
                clipIn[k][0] = cam[v * 3]; clipIn[k][1] = cam[v * 3 + 1]; clipIn[k][2] = cam[v * 3 + 2]
                if (ghost != null) {
                    clipColIn[k] = (alpha shl 24) or (partBase and 0xFFFFFF)
                    continue
                }
                var vx = nx; var vy = ny; var vz = nz
                // The colour of a smooth point depends on the point, its part and which face is seen, not on the triangle
                val stamp = (serial shl 8) or (part shl 1) or (if (flip) 1 else 0)
                var shared = false
                if (mesh.smooth[t]) {
                    if (shadeStamp[v] == stamp) {
                        clipColIn[k] = shadeColor[v]
                        continue
                    }
                    val sx = normals[v * 3]; val sy = normals[v * 3 + 1]; val sz = normals[v * 3 + 2]
                    val sl = sqrt(sx * sx + sy * sy + sz * sz)
                    if (sl > 1e-9f) {
                        val s = if (flip) -1f / sl else 1f / sl
                        vx = sx * s; vy = sy * s; vz = sz * s
                        shared = true
                    }
                }
                val painted = paint?.get(v) ?: 0
                var openHere = open?.get(v) ?: 1f
                // Grass is dark at its root and bright at its tip
                if (o.kind == CgiKind.GRASS) openHere = 0.68f + 0.55f * ((shape[v * 3 + 1] - mesh.min.y) / height).coerceIn(0f, 1f)
                val color = shade(
                    if (painted != 0) painted else partBase, m, glow, alpha,
                    vx, vy, vz, world[v * 3], world[v * 3 + 1], world[v * 3 + 2], camera, cam[v * 3 + 2], openHere, rim
                )
                clipColIn[k] = color
                if (shared) {
                    shadeColor[v] = color
                    shadeStamp[v] = stamp
                }
            }
            emit(camera, layer, out)
        }
    }

    /**
     * Which way on the picture the sun is, for a triangle with the world edges [e1x].. and [e2x]..: the
     * relief is lit from there. A little is added so that it also shows where the sun shines straight on.
     */
    private fun lightOnPicture(e1x: Float, e1y: Float, e1z: Float, e2x: Float, e2y: Float, e2z: Float) {
        towardU = -0.6f
        towardV = -0.8f
        val du1 = clipUvIn[1][0] - clipUvIn[0][0]; val dv1 = clipUvIn[1][1] - clipUvIn[0][1]
        val du2 = clipUvIn[2][0] - clipUvIn[0][0]; val dv2 = clipUvIn[2][1] - clipUvIn[0][1]
        val det = du1 * dv2 - du2 * dv1
        if (abs(det) < 1e-6f) return
        val sign = if (det < 0f) -1f else 1f
        val tx = (e1x * dv2 - e2x * dv1) * sign; val ty = (e1y * dv2 - e2y * dv1) * sign; val tz = (e1z * dv2 - e2z * dv1) * sign
        val bx = (e2x * du1 - e1x * du2) * sign; val by = (e2y * du1 - e1y * du2) * sign; val bz = (e2z * du1 - e1z * du2) * sign
        val tl = sqrt(tx * tx + ty * ty + tz * tz)
        val bl = sqrt(bx * bx + by * by + bz * bz)
        if (tl < 1e-12f || bl < 1e-12f) return
        val u = (tx * lx + ty * ly + tz * lz) / tl - 0.22f
        val v = (bx * lx + by * ly + bz * lz) / bl - 0.3f
        val len = sqrt(u * u + v * v)
        if (len < 1e-4f) return
        towardU = u / len
        towardV = v / len
    }

    /** How open each point of a mesh is, worked out once and kept with the mesh. */
    private fun openness(mesh: CgiMesh, kind: CgiKind): FloatArray =
        mesh.openness ?: CgiSurface.openness(mesh, kind).also { mesh.openness = it }

    /** A new number for the next item, so colours kept for the one before are not reused. */
    private fun nextShadeSerial(points: Int): Int {
        if (shadeStamp.size < points) {
            shadeColor = IntArray(points)
            shadeStamp = IntArray(points)
        }
        if (++shadeSerial >= 1 shl 22) {
            shadeStamp.fill(0)
            shadeSerial = 1
        }
        return shadeSerial
    }

    private fun vertexNormals(mesh: CgiMesh) {
        java.util.Arrays.fill(normals, 0, mesh.pos.size, 0f)
        val tri = mesh.tri
        for (t in 0 until mesh.triCount) {
            if (!mesh.smooth[t]) continue
            val a = tri[t * 3] * 3; val b = tri[t * 3 + 1] * 3; val c = tri[t * 3 + 2] * 3
            val e1x = world[b] - world[a]; val e1y = world[b + 1] - world[a + 1]; val e1z = world[b + 2] - world[a + 2]
            val e2x = world[c] - world[a]; val e2y = world[c + 1] - world[a + 1]; val e2z = world[c + 2] - world[a + 2]
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            normals[a] += nx; normals[a + 1] += ny; normals[a + 2] += nz
            normals[b] += nx; normals[b + 1] += ny; normals[b + 2] += nz
            normals[c] += nx; normals[c + 1] += ny; normals[c + 2] += nz
        }
    }

    /** Clips the current triangle at the near plane, projects it and stores it. */
    private fun emit(c: CgiCamera, layer: Int, out: CgiFrame) {
        val near = CgiCamera.NEAR
        var n = 0
        if (clipIn[0][2] >= near && clipIn[1][2] >= near && clipIn[2][2] >= near) {
            for (k in 0..2) {
                val p = clipIn[k]
                clipOut[k][0] = p[0]; clipOut[k][1] = p[1]; clipOut[k][2] = p[2]
                clipColOut[k] = clipColIn[k]
                clipUvOut[k][0] = clipUvIn[k][0]; clipUvOut[k][1] = clipUvIn[k][1]
            }
            n = 3
        } else {
            for (i in 0..2) {
                val a = clipIn[i]
                val b = clipIn[(i + 1) % 3]
                val inA = a[2] >= near
                val inB = b[2] >= near
                if (inA && n < 4) {
                    clipOut[n][0] = a[0]; clipOut[n][1] = a[1]; clipOut[n][2] = a[2]
                    clipColOut[n] = clipColIn[i]
                    clipUvOut[n][0] = clipUvIn[i][0]; clipUvOut[n][1] = clipUvIn[i][1]
                    n++
                }
                if (inA != inB && n < 4) {
                    val t = (near - a[2]) / (b[2] - a[2])
                    clipOut[n][0] = a[0] + (b[0] - a[0]) * t
                    clipOut[n][1] = a[1] + (b[1] - a[1]) * t
                    clipOut[n][2] = near
                    clipColOut[n] = CgiMeshes.mix(clipColIn[i], clipColIn[(i + 1) % 3], t) and 0xFFFFFF or
                        (clipColIn[i] and (0xFF shl 24))
                    val ua = clipUvIn[i]
                    val ub = clipUvIn[(i + 1) % 3]
                    clipUvOut[n][0] = ua[0] + (ub[0] - ua[0]) * t
                    clipUvOut[n][1] = ua[1] + (ub[1] - ua[1]) * t
                    n++
                }
            }
        }
        if (n < 3) return
        for (i in 1 until n - 1) {
            val p = clipOut[0]; val q = clipOut[i]; val s = clipOut[i + 1]
            out.add(
                c.cx + c.focal * p[0] / p[2], c.cy - c.focal * p[1] / p[2], clipColOut[0],
                c.cx + c.focal * q[0] / q[2], c.cy - c.focal * q[1] / q[2], clipColOut[i],
                c.cx + c.focal * s[0] / s[2], c.cy - c.focal * s[1] / s[2], clipColOut[i + 1],
                (p[2] + q[2] + s[2]) / 3f, layer,
                1f / p[2], 1f / q[2], 1f / s[2]
            )
            if (surfaceId != CgiSurface.NONE) out.texture(
                surfaceId, clipUvOut[0][0], clipUvOut[0][1], clipUvOut[i][0], clipUvOut[i][1], clipUvOut[i + 1][0], clipUvOut[i + 1][1],
                towardU, towardV, strength
            )
        }
    }

    private fun shade(
        base: Int, m: CgiMaterial, glow: Float, alpha: Int,
        nx: Float, ny: Float, nz: Float, px: Float, py: Float, pz: Float, c: CgiCamera, depth: Float,
        open: Float, rim: Float
    ): Int {
        val br = ((base shr 16) and 255) / 255f
        val bg = ((base shr 8) and 255) / 255f
        val bb = (base and 255) / 255f
        val ndl = max(0f, nx * lx + ny * ly + nz * lz)
        val diffuse = 1f - 0.45f * m.metallic
        // Faces turned to the sky are lit by it; faces turned down only get what the ground sends back
        val sky = ambient * (1f + 0.34f * ny) * open
        val direct = ndl * (0.55f + 0.45f * open)
        var r = br * (sky * (1f - 0.04f * ny) + direct * sun[0]) * diffuse
        var g = bg * (sky + direct * sun[1]) * diffuse
        var b = bb * (sky * (1f + 0.08f * ny) + direct * sun[2]) * diffuse
        for (l in lights) {
            val dx = l.pos.x - px; val dy = l.pos.y - py; val dz = l.pos.z - pz
            val d2 = dx * dx + dy * dy + dz * dz
            val len = sqrt(d2) + 1e-6f
            val k = max(0f, (nx * dx + ny * dy + nz * dz) / len) * l.intensity / (1f + 0.35f * d2)
            r += br * k * ((l.color shr 16) and 255) / 255f * 2f
            g += bg * k * ((l.color shr 8) and 255) / 255f * 2f
            b += bb * k * (l.color and 255) / 255f * 2f
        }
        if (m.gloss > 0f && ndl > 0f) {
            var vx = c.eye.x - px; var vy = c.eye.y - py; var vz = c.eye.z - pz
            val vl = 1f / (sqrt(vx * vx + vy * vy + vz * vz) + 1e-6f)
            vx = vx * vl + lx; vy = vy * vl + ly; vz = vz * vl + lz
            val hl = 1f / (sqrt(vx * vx + vy * vy + vz * vz) + 1e-6f)
            var s = max(0f, (nx * vx + ny * vy + nz * vz) * hl)
            s *= s; s *= s; s *= s
            if (m.gloss > 0.5f) s *= s
            val k = s * (m.gloss * 0.7f + m.metallic * 0.4f)
            r += k * (1f + (br - 1f) * m.metallic)
            g += k * (1f + (bg - 1f) * m.metallic)
            b += k * (1f + (bb - 1f) * m.metallic)
        }
        if (rim > 0f) {
            // A thin light along the edge that turns away from the eye lifts the shape off what is behind it
            val vx = c.eye.x - px; val vy = c.eye.y - py; val vz = c.eye.z - pz
            val facing = abs(nx * vx + ny * vy + nz * vz) / (sqrt(vx * vx + vy * vy + vz * vz) + 1e-6f)
            var edge = 1f - min(1f, facing)
            edge *= edge * edge
            val k = edge * rim * open * (0.32f + 0.14f * ny)
            r += k * (br * 0.6f + 0.36f)
            g += k * (bg * 0.6f + 0.28f)
            b += k * (bb * 0.6f + 0.55f)
        }
        if (glow > 0f) {
            val lit = 1.15f * (0.6f + 0.4f * min(1.1f, open))
            r += (br * lit - r) * glow
            g += (bg * lit - g) * glow
            b += (bb * lit - b) * glow
        }
        if (fog > 0f) {
            // Glowing things cut through fog better
            // The fog is thicker in some places and thinner in others, and the patches drift with the wind
            val patch = 0.65f + 0.35f * (kotlin.math.sin(px * 0.35f - clock * driftSpeed) * kotlin.math.cos(pz * 0.3f + clock * 0.2f) * 0.5f + 0.5f)
            val f = (1f - exp(-fog * 0.1f * depth * patch)) * (1f - 0.6f * glow)
            r += (fogColor[0] - r) * f
            g += (fogColor[1] - g) * f
            b += (fogColor[2] - b) * f
        }
        return (alpha shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(b)
    }

    private fun channel(v: Float): Int = if (v <= 0f) 0 else if (v >= 1f) 255 else (v * 255f).toInt()

    private fun rgb(c: Int, out: FloatArray) {
        out[0] = ((c shr 16) and 255) / 255f
        out[1] = ((c shr 8) and 255) / 255f
        out[2] = (c and 255) / 255f
    }

    /** Sun shadows flattened onto the ground (y = 0). */
    private fun shadows(
        scene: CgiScene, frame: Float, time: Float, camera: CgiCamera, low: Boolean, out: CgiFrame, coarseFar: Boolean
    ) {
        val black = 0xFF000000.toInt()
        surfaceId = CgiSurface.NONE
        for (o in scene.objects) {
            if (!scene.shown(o) || !o.kind.hasMesh || o.kind == CgiKind.PLANE || o.kind == CgiKind.WATER || o.kind == CgiKind.MOON) continue
            var mesh = CgiGeom.meshOf(o, low)
            val x = scene.world(o, frame)
            // A small shadow far off is drawn from the low detail mesh, as the item itself is
            if (coarseFar && o.edits == null && o.custom == null && isFar(mesh, x, camera)) mesh = CgiMeshes.get(o.kind, true)
            ensure(mesh.pos.size)
            CgiGeom.worldVerts(o, mesh, x, time, world, scene.world.wind, scene.world.windAngle)
            for (v in 0 until mesh.vertexCount) {
                val h = max(0f, world[v * 3 + 1])
                world[v * 3] -= lx * h / ly
                world[v * 3 + 2] -= lz * h / ly
                world[v * 3 + 1] = 0.004f
            }
            toCamera(camera, mesh.vertexCount)
            // A shape without holes covers each shadow point from faces turned both ways, so one way is enough
            val oneSide = cullShadows && mesh.closed
            for (t in 0 until mesh.triCount) {
                if (oneSide && !turnedUp(mesh, t)) continue
                for (k in 0..2) {
                    val v = mesh.tri[t * 3 + k]
                    clipIn[k][0] = cam[v * 3]; clipIn[k][1] = cam[v * 3 + 1]; clipIn[k][2] = cam[v * 3 + 2]
                    clipColIn[k] = black
                }
                emit(camera, CgiFrame.SHADOW, out)
            }
        }
    }

    /** Whether triangle [t], flattened onto the ground, still has its points turning the upward way. */
    private fun turnedUp(mesh: CgiMesh, t: Int): Boolean {
        val a = mesh.tri[t * 3] * 3
        val b = mesh.tri[t * 3 + 1] * 3
        val c = mesh.tri[t * 3 + 2] * 3
        return (world[b + 2] - world[a + 2]) * (world[c] - world[a]) - (world[b] - world[a]) * (world[c + 2] - world[a + 2]) > 0f
    }

    private fun halos(scene: CgiScene, frame: Float, camera: CgiCamera, out: CgiFrame) {
        for (o in scene.objects) {
            if (!scene.shown(o) || !o.kind.hasMesh) continue
            val strength = when {
                o.kind == CgiKind.MOON -> max(0.55f, o.material.glow)
                o.kind == CgiKind.LANTERN -> 0.7f
                o.material.glow > 0.2f -> o.material.glow
                else -> continue
            }
            val x = scene.world(o, frame)
            val local = if (o.kind == CgiKind.LANTERN) CgiVec(0f, 0.16f, 0f) else CgiVec.ZERO
            val c = x.point(local)
            val p = camera.project(c) ?: continue
            val s = o.pose(frame).scl
            val size = max(s.x, max(s.y, s.z)) * (if (o.kind == CgiKind.LANTERN) 0.45f else 0.5f)
            val radius = camera.focal * size * (1.3f + scene.world.glow) / p[2]
            val color = if (o.kind == CgiKind.LANTERN) 0xFFFFC27A.toInt() else o.material.color
            // Behind the object, so the glow frames it instead of covering it
            out.sprites.add(CgiSprite(CgiSpriteType.HALO, p[0], p[1], p[2] + size, radius, color, strength * o.opacity * min(1f, scene.world.glow + 0.2f)))
        }
    }

    private fun smoke(scene: CgiScene, o: CgiObj, frame: Float, time: Float, camera: CgiCamera, out: CgiFrame) {
        val x = scene.world(o, frame)
        val size = o.pose(frame).scl.x
        for (i in 0 until 16) {
            val h = hash(o.id * 977 + i)
            val drift = sin(time * 0.35f + h(1) * 6.28f) * 0.08f
            val c = x.point(CgiVec(h(2) - 0.5f + drift, (h(3) - 0.5f) * 0.35f, h(4) - 0.5f))
            val p = camera.project(c) ?: continue
            val radius = camera.focal * size * (0.14f + h(5) * 0.14f) / p[2]
            out.sprites.add(CgiSprite(CgiSpriteType.SMOKE, p[0], p[1], p[2], radius, o.material.color, o.opacity * (0.28f + h(6) * 0.2f)))
        }
    }

    private fun particles(scene: CgiScene, time: Float, camera: CgiCamera, out: CgiFrame) {
        val w = scene.world
        fun fall(amount: Float, type: CgiSpriteType, seed: Int, speed: Float, size: Float, color: Int) {
            val n = (amount.coerceIn(0f, 1f) * 110f).toInt()
            for (i in 0 until n) {
                val h = hash(seed + i)
                val height = 4.5f
                var y = (h(1) * height - time * speed * (0.6f + h(2))) % height
                if (y < 0f) y += height
                val px = (h(3) - 0.5f) * 9f + sin(time * 0.9f + h(4) * 6.28f) * 0.3f
                val pz = (h(5) - 0.5f) * 7f
                val p = camera.project(CgiVec(px, y, pz)) ?: continue
                val radius = camera.focal * size * (0.6f + h(6) * 0.8f) / p[2]
                out.sprites.add(CgiSprite(type, p[0], p[1], p[2], radius, color, 0.9f, (time * 70f + h(4) * 360f) % 360f))
            }
        }
        if (w.petals > 0f) fall(w.petals, CgiSpriteType.PETAL, 31, 0.35f, 0.04f, 0xFFF0A6FF.toInt())
        if (w.snow > 0f) fall(w.snow, CgiSpriteType.SNOW, 7919, 0.45f, 0.022f, 0xFFFFFFFF.toInt())
        if (w.rain > 0f) fall(w.rain, CgiSpriteType.RAIN, 4201, 2.6f, 0.03f, 0xFFB8C8FF.toInt())
        // Leaves share the petal shape, in greens
        if (w.leaves > 0f) fall(w.leaves, CgiSpriteType.PETAL, 512, 0.3f, 0.045f, 0xFF8DB84C.toInt())
    }

    /** Repeatable pseudo-random values in 0..1 for particle [seed]. */
    private fun hash(seed: Int): (Int) -> Float = { k ->
        var x = seed * 374761393 + k * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        x = x xor (x ushr 16)
        (x and 0xFFFF) / 65535f
    }
}
