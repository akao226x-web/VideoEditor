package com.example.videoeditor

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// Editing operations on the CGI scene. No Android types, so every operation can be tested.

/** Undo and redo keep whole scene snapshots; lists and arrays are never changed in place, so they are cheap. */
internal class CgiHistory(private val limit: Int = 60) {
    private val undo = ArrayList<CgiScene>()
    private val redo = ArrayList<CgiScene>()

    val canUndo: Boolean get() = undo.isNotEmpty()
    val canRedo: Boolean get() = redo.isNotEmpty()

    /** Call before changing [current]. */
    fun snapshot(current: CgiScene) {
        undo.add(current.copy())
        if (undo.size > limit) undo.removeAt(0)
        redo.clear()
    }

    fun undo(current: CgiScene): CgiScene? {
        if (undo.isEmpty()) return null
        redo.add(current.copy())
        return undo.removeAt(undo.size - 1)
    }

    fun redo(current: CgiScene): CgiScene? {
        if (redo.isEmpty()) return null
        undo.add(current.copy())
        return redo.removeAt(redo.size - 1)
    }

    fun clear() {
        undo.clear()
        redo.clear()
    }
}

internal object CgiEdit {

    // ---- keyframes ------------------------------------------------------------------------------

    fun upsert(keys: List<CgiKey>, k: CgiKey): List<CgiKey> = (keys.filter { it.frame != k.frame } + k).sortedBy { it.frame }

    /** The first key also keeps the old resting pose at frame 0, so the object does not jump. */
    fun addKey(keys: List<CgiKey>, base: CgiPose, frame: Int, pose: CgiPose): List<CgiKey> {
        val start = if (keys.isEmpty() && frame != 0) listOf(CgiKey(0, base)) else keys
        val ease = start.firstOrNull { it.frame == frame }?.ease ?: start.lastOrNull { it.frame < frame }?.ease ?: CgiEase.SMOOTH
        return upsert(start, CgiKey(frame, pose, ease))
    }

    /** A change to a keyed object writes a key at the current frame; otherwise it changes the resting pose. */
    fun setPose(o: CgiObj, frame: Int, pose: CgiPose) {
        if (o.keys.isEmpty()) o.base = pose else o.keys = addKey(o.keys, o.base, frame, pose)
    }

    fun setCamPose(s: CgiScene, frame: Int, pose: CgiPose) {
        if (s.camKeys.isEmpty()) s.camBase = pose else s.camKeys = addKey(s.camKeys, s.camBase, frame, pose)
    }

    /** Moves a key to another frame; a key already there is replaced. */
    fun moveKey(keys: List<CgiKey>, from: Int, to: Int): List<CgiKey> {
        val k = keys.firstOrNull { it.frame == from } ?: return keys
        if (from == to) return keys
        return upsert(keys.filter { it.frame != from }, CgiKey(to, k.pose, k.ease))
    }

    fun setEase(keys: List<CgiKey>, frame: Int, ease: CgiEase): List<CgiKey> =
        keys.map { if (it.frame == frame) CgiKey(it.frame, it.pose, ease) else it }

    /** Changing the frame rate keeps every key at the same time in seconds. */
    fun setFps(s: CgiScene, fps: Int) {
        if (fps == s.fps) return
        fun scale(keys: List<CgiKey>): List<CgiKey> {
            var out: List<CgiKey> = emptyList()
            for (k in keys) out = upsert(out, CgiKey(Math.round(k.frame.toFloat() * fps / s.fps), k.pose, k.ease))
            return out
        }
        for (o in s.objects) o.keys = scale(o.keys)
        s.camKeys = scale(s.camKeys)
        s.fps = fps
    }

    // ---- groups ---------------------------------------------------------------------------------

    /** [p] given in the world, turned into a pose inside [group]. */
    fun toLocal(group: CgiPose, p: CgiPose): CgiPose {
        val g = CgiXform.of(CgiPose(group.pos, group.rot, CgiVec.ONE))
        val inv = transpose(g.m)
        val d = p.pos - group.pos
        val s = group.scl.floorAt(0.001f)
        val r = CgiXform(inv, CgiVec.ZERO).vector(d)
        val rot = CgiXform.eulerOf(multiply(inv, rotationMatrix(p.rot)))
        return CgiPose(CgiVec(r.x / s.x, r.y / s.y, r.z / s.z), rot, CgiVec(p.scl.x / s.x, p.scl.y / s.y, p.scl.z / s.z))
    }

    /** A pose inside [group], turned into a world pose. */
    fun toParent(group: CgiPose, p: CgiPose): CgiPose {
        val g = CgiXform.of(group)
        val rot = CgiXform.eulerOf(multiply(rotationMatrix(group.rot), rotationMatrix(p.rot)))
        val s = group.scl
        return CgiPose(g.point(p.pos), rot, CgiVec(p.scl.x * s.x, p.scl.y * s.y, p.scl.z * s.z))
    }

    private fun rotationMatrix(rot: CgiVec): FloatArray = CgiXform.of(CgiPose(CgiVec.ZERO, rot, CgiVec.ONE)).m

    private fun transpose(m: FloatArray) = floatArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8])

    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val r = FloatArray(9)
        for (i in 0..2) for (j in 0..2) r[i * 3 + j] = a[i * 3] * b[j] + a[i * 3 + 1] * b[3 + j] + a[i * 3 + 2] * b[6 + j]
        return r
    }

    /** Turns [rot] by [degrees] about a world axis, and picks the angles closest to the old ones. */
    fun rotateAbout(rot: CgiVec, axis: Int, degrees: Float): CgiVec {
        val turn = rotationMatrix(CgiVec.ZERO.setAt(axis, degrees))
        val e = CgiXform.eulerOf(multiply(turn, rotationMatrix(rot)))
        // The same turn has two sets of angles; choose the nearer one so animation does not spin round
        fun near(from: Float, to: Float): Float {
            var d = (to - from) % 360f
            if (d > 180f) d -= 360f
            if (d < -180f) d += 360f
            return from + d
        }
        val a = CgiVec(near(rot.x, e.x), near(rot.y, e.y), near(rot.z, e.z))
        val b = CgiVec(near(rot.x, e.x + 180f), near(rot.y, 180f - e.y), near(rot.z, e.z + 180f))
        fun dist(v: CgiVec) = kotlin.math.abs(v.x - rot.x) + kotlin.math.abs(v.y - rot.y) + kotlin.math.abs(v.z - rot.z)
        return if (dist(a) <= dist(b)) a else b
    }

    private fun mapPoses(o: CgiObj, change: (CgiPose) -> CgiPose) {
        o.base = change(o.base)
        o.keys = o.keys.map { CgiKey(it.frame, change(it.pose), it.ease) }
    }

    /** Moves an object into a group without moving it on screen. */
    fun putInGroup(s: CgiScene, id: Int, groupId: Int, frame: Int) {
        val o = s.byId(id) ?: return
        val g = s.byId(groupId) ?: return
        if (o.kind == CgiKind.GROUP || g.kind != CgiKind.GROUP || o.parent == groupId) return
        ungroup(s, id, frame)
        val gp = g.pose(frame)
        mapPoses(o) { toLocal(gp, it) }
        o.parent = groupId
        g.open = true
    }

    /** Takes an object out of its group without moving it on screen. */
    fun ungroup(s: CgiScene, id: Int, frame: Int) {
        val o = s.byId(id) ?: return
        val g = s.byId(o.parent)
        if (g != null) {
            val gp = g.pose(frame)
            mapPoses(o) { toParent(gp, it) }
        }
        o.parent = 0
    }

    /** A new group around the object, placed where the object is. */
    fun group(s: CgiScene, id: Int, name: String, frame: Int): CgiObj? {
        val o = s.byId(id) ?: return null
        if (o.kind == CgiKind.GROUP) return null
        ungroup(s, id, frame)
        val at = o.pose(frame).pos
        val g = CgiObj(s.nextId++, name, CgiKind.GROUP, CgiMaterial(0xFF8E5CFF.toInt()), CgiPose(at, CgiVec.ZERO, CgiVec.ONE))
        s.objects.add(s.objects.indexOf(o), g)
        putInGroup(s, id, g.id, frame)
        return g
    }

    /** Removes a group but keeps what was inside. */
    fun dissolve(s: CgiScene, groupId: Int, frame: Int) {
        val g = s.byId(groupId) ?: return
        if (g.kind != CgiKind.GROUP) return
        for (c in s.objects.filter { it.parent == groupId }) ungroup(s, c.id, frame)
        s.objects.remove(g)
    }

    // ---- objects --------------------------------------------------------------------------------

    /** Deleting a group deletes what is inside it too. */
    fun delete(s: CgiScene, id: Int) {
        s.objects.removeAll { it.id == id || it.parent == id }
    }

    /** A copy moved a little to the side; keyframes move with it, and a group copies its children. */
    fun duplicate(s: CgiScene, id: Int, suffix: String): CgiObj? {
        val o = s.byId(id) ?: return null
        val offset = CgiVec(0.8f, 0f, 0f)
        val copy = o.copy(s.nextId++, "${o.name} $suffix")
        copy.locked = false
        mapPoses(copy) { it.copy(pos = it.pos + offset) }
        s.objects.add(copy)
        if (o.kind == CgiKind.GROUP) {
            for (c in s.objects.filter { it.parent == o.id }) {
                val child = c.copy(s.nextId++, c.name)
                child.parent = copy.id
                s.objects.add(child)
            }
        }
        return copy
    }

    /** Moves a layer one step up (-1) or down (+1) among the layers of the same group. */
    fun reorder(s: CgiScene, id: Int, step: Int): Boolean {
        val o = s.byId(id) ?: return false
        val siblings = s.objects.filter { it.parent == o.parent }
        val i = siblings.indexOf(o)
        val j = i + step
        if (j < 0 || j >= siblings.size) return false
        val a = s.objects.indexOf(o)
        val b = s.objects.indexOf(siblings[j])
        s.objects[a] = siblings[j]
        s.objects[b] = o
        return true
    }

    fun defaultMaterial(kind: CgiKind): CgiMaterial = when (kind) {
        CgiKind.ROCK, CgiKind.PEBBLE, CgiKind.SLAB -> CgiMaterial(0xFF5C5270.toInt(), gloss = 0.05f)
        CgiKind.RUIN_ARCH, CgiKind.RUIN_PILLAR, CgiKind.RUIN_WALL, CgiKind.RUIN_WELL, CgiKind.RUIN_BLOCK,
        CgiKind.RUIN_RUBBLE, CgiKind.RUIN_PAVING -> CgiMaterial(0xFFA79F94.toInt(), gloss = 0.04f)
        CgiKind.MOON -> CgiMaterial(0xFFF2ECFF.toInt(), gloss = 0f, glow = 0.75f)
        CgiKind.WATER -> CgiMaterial(0xFF34286A.toInt(), metallic = 0.3f, gloss = 0.85f)
        CgiKind.TREE -> CgiMaterial(0xFFEE72D2.toInt(), gloss = 0.05f, glow = 0.18f)
        CgiKind.TORII -> CgiMaterial(0xFFE0334C.toInt(), gloss = 0.3f)
        CgiKind.LANTERN -> CgiMaterial(0xFF7E7494.toInt(), gloss = 0.1f)
        CgiKind.SMOKE -> CgiMaterial(0xFFB7A6DC.toInt())
        CgiKind.GRASS -> CgiMaterial(0xFF4FA35A.toInt(), gloss = 0.05f)
        CgiKind.BUSH -> CgiMaterial(0xFF3E9A55.toInt(), gloss = 0.05f)
        CgiKind.PINE -> CgiMaterial(0xFF2F6B4A.toInt(), gloss = 0.05f)
        CgiKind.ROUND_TREE -> CgiMaterial(0xFF6BBE6E.toInt(), gloss = 0.05f, glow = 0.1f)
        CgiKind.DEAD_TREE -> CgiMaterial(0xFF8A6642.toInt(), gloss = 0.03f)
        CgiKind.STUMP, CgiKind.LOG -> CgiMaterial(0xFF8A5A36.toInt(), gloss = 0.03f)
        CgiKind.REEDS -> CgiMaterial(0xFF8CB55A.toInt(), gloss = 0.05f)
        CgiKind.MUSHROOM -> CgiMaterial(0xFFE0403F.toInt(), gloss = 0.1f)
        else -> CgiMaterial(0xFF8E5CFF.toInt())
    }

    private fun defaultScale(kind: CgiKind): CgiVec = when (kind) {
        CgiKind.PLANE -> CgiVec(3f, 1f, 3f)
        CgiKind.WATER -> CgiVec(16f, 1f, 16f)
        CgiKind.TREE, CgiKind.TORII -> CgiVec(3f, 3f, 3f)
        CgiKind.GRASS -> CgiVec(2f, 1f, 2f)
        CgiKind.MOON -> CgiVec(1.8f, 1.8f, 1.8f)
        CgiKind.LANTERN -> CgiVec(1.5f, 1.5f, 1.5f)
        CgiKind.SMOKE -> CgiVec(4f, 4f, 4f)
        CgiKind.DEAD_TREE, CgiKind.REEDS -> CgiVec(3f, 3f, 3f)
        else -> CgiVec.ONE
    }

    /** Adds an object standing on the ground at (x, z). */
    /**
     * Cuts the painted part of [o] out as a new object: the triangles whose three corners are all painted,
     * with their paint colours. The new object sits beside the original. Returns null when nothing is painted.
     */
    fun paintedPiece(s: CgiScene, o: CgiObj, frame: Int): CgiObj? {
        val paint = o.edits?.paint ?: return null
        val mesh = CgiGeom.editMesh(o)
        if (paint.size < mesh.vertexCount) return null
        val off = o.edits?.offsets?.takeIf { it.size == mesh.pos.size }
        val keep = (0 until mesh.triCount).filter { t ->
            paint[mesh.tri[t * 3]] != 0 && paint[mesh.tri[t * 3 + 1]] != 0 && paint[mesh.tri[t * 3 + 2]] != 0
        }
        if (keep.isEmpty()) return null
        // Renumber only the corners that are used, keeping their order
        val remap = IntArray(mesh.vertexCount) { -1 }
        var count = 0
        for (t in keep) for (k in 0..2) {
            val v = mesh.tri[t * 3 + k]
            if (remap[v] == -1) remap[v] = count++
        }
        val pos = FloatArray(count * 3)
        val colours = IntArray(count)
        for (v in remap.indices) {
            val n = remap[v]
            if (n < 0) continue
            for (k in 0..2) pos[n * 3 + k] = mesh.pos[v * 3 + k] + (off?.get(v * 3 + k) ?: 0f)
            colours[n] = paint[v]
        }
        val tri = IntArray(keep.size * 3)
        val part = IntArray(keep.size)
        val smooth = BooleanArray(keep.size)
        for ((i, t) in keep.withIndex()) {
            for (k in 0..2) tri[i * 3 + k] = remap[mesh.tri[t * 3 + k]]
            part[i] = mesh.part[t]
            smooth[i] = mesh.smooth[t]
        }
        val pose = o.pose(frame)
        val piece = CgiObj(s.nextId++, "${o.name} (نقاشی)", o.kind, o.material, pose.copy(pos = pose.pos + CgiVec(1.5f, 0f, 0f)))
        piece.custom = CgiMesh(pos, tri, part, smooth, mesh.twoSided)
        piece.edits = CgiEdits(null, colours)
        return piece
    }

    /** A fire: flickering flames, a glow at the base and smoke above. The pieces are one folder. */
    fun addFire(s: CgiScene, name: String, x: Float, z: Float): CgiObj {
        val folder = CgiObj(s.nextId++, name, CgiKind.GROUP, defaultMaterial(CgiKind.GROUP), CgiPose(CgiVec(x, 0f, z), CgiVec.ZERO, CgiVec.ONE))
        s.objects.add(folder)
        // flicker > 0 makes the piece pulse; the keys repeat every 120 frames and sway at different speeds
        fun piece(kind: CgiKind, label: String, at: CgiVec, size: CgiVec, material: CgiMaterial, flicker: Float): CgiObj {
            val keys = if (flicker <= 0f) emptyList() else (0..120 step 6).map { f ->
                val a = kotlin.math.sin(f * 0.9f)
                val b = kotlin.math.sin(f * 0.6f + 1f)
                CgiKey(f, CgiPose(at, CgiVec.ZERO, CgiVec(size.x * (1f + flicker * a), size.y * (1f + flicker * b), size.z * (1f + flicker * a))), CgiEase.LINEAR)
            }
            val o = CgiObj(s.nextId++, label, kind, material, CgiPose(at, CgiVec.ZERO, size), keys)
            o.parent = folder.id
            s.objects.add(o)
            return o
        }
        piece(CgiKind.CONE, "شعله بیرونی", CgiVec(0f, 0.5f, 0f), CgiVec(0.5f, 1f, 0.5f),
            CgiMaterial(0xFFFF3B5C.toInt(), gloss = 0f, glow = 0.9f, emit = 0.6f), 0.12f)
        piece(CgiKind.CONE, "شعله درونی", CgiVec(0f, 0.4f, 0f), CgiVec(0.26f, 0.7f, 0.26f),
            CgiMaterial(0xFFFFF0F5.toInt(), gloss = 0f, glow = 1f, emit = 0.9f), 0.18f)
        piece(CgiKind.SPHERE, "نور پایه", CgiVec(0f, 0.05f, 0f), CgiVec(0.5f, 0.12f, 0.5f),
            CgiMaterial(0xFFFF3B5C.toInt(), gloss = 0f, glow = 0.8f, emit = 0.4f), 0f)
        piece(CgiKind.SMOKE, "دود آتش", CgiVec(0f, 1.5f, 0f), CgiVec(1.2f, 1.2f, 1.2f),
            CgiMaterial(0xFF7E7494.toInt()), 0f).opacity = 0.35f
        return folder
    }

    /** Puts an imported model on the ground at the given place. Its mesh is kept with the item. */
    fun addImported(s: CgiScene, name: String, mesh: CgiMesh, x: Float, z: Float): CgiObj {
        val y = -mesh.min.y
        val o = CgiObj(s.nextId++, name, CgiKind.IMPORTED, defaultMaterial(CgiKind.IMPORTED), CgiPose(CgiVec(x, y, z), CgiVec.ZERO, CgiVec.ONE))
        o.custom = mesh
        s.objects.add(o)
        return o
    }

    fun add(s: CgiScene, kind: CgiKind, name: String, x: Float, z: Float): CgiObj {
        if (kind.lamp) {
            // The sun starts high and to the side; a point light starts at the given place, a little above the ground
            val at = if (kind == CgiKind.SUN) CgiVec(-4f, 6f, -4f) else CgiVec(x, 1.6f, z)
            val mat = if (kind == CgiKind.LIGHT) CgiMaterial(0xFFFFD6A0.toInt(), emit = 1.2f) else CgiMaterial(0xFFFFFFFF.toInt())
            return CgiObj(s.nextId++, name, kind, mat, CgiPose(at, CgiVec.ZERO, CgiVec.ONE)).also { s.objects.add(it) }
        }
        val scl = if (kind == CgiKind.GROUP) CgiVec.ONE else defaultScale(kind)
        val y = when (kind) {
            CgiKind.PLANE, CgiKind.WATER, CgiKind.GROUP -> 0f
            CgiKind.SMOKE -> 0.8f
            CgiKind.MOON -> 4f
            else -> -CgiMeshes.get(kind).min.y * scl.y
        }
        val at = if (kind == CgiKind.PLANE || kind == CgiKind.WATER || kind == CgiKind.GROUP) CgiVec(0f, y, 0f) else CgiVec(x, y, z)
        val o = CgiObj(s.nextId++, name, kind, defaultMaterial(kind), CgiPose(at, CgiVec.ZERO, scl))
        if (kind == CgiKind.SMOKE) o.opacity = 0.8f
        s.objects.add(o)
        return o
    }
}

internal enum class CgiSculpt { PULL, PUSH, SMOOTH, GRAB, POKE_IN, POKE_OUT }

internal object CgiBrush {
    /** The point tools reach this fraction of the brush, and move the touched spot this far. */
    private const val POKE_REACH = 0.3f
    private const val POKE_DEPTH = 0.4f

    /** Gives the object fresh arrays to draw on, so the undo snapshot keeps the old ones. */
    fun beginStroke(o: CgiObj, paint: Boolean) {
        val n = CgiGeom.editMesh(o).vertexCount
        val old = o.edits
        var offsets = old?.offsets?.takeIf { it.size == n * 3 }
        var colors = old?.paint?.takeIf { it.size == n }
        if (paint) colors = colors?.copyOf() ?: IntArray(n) else offsets = offsets?.copyOf() ?: FloatArray(n * 3)
        o.edits = CgiEdits(offsets, colors)
    }

    private fun falloff(d: Float, radius: Float): Float {
        val t = 1f - d / radius
        return if (t <= 0f) 0f else t * t * (3f - 2f * t)
    }

    /**
     * Changes the shape around [center] (world). [drag] is the finger's move in the world, used by GRAB.
     * Returns how many points moved.
     */
    fun sculpt(o: CgiObj, x: CgiXform, center: CgiVec, radius: Float, strength: Float, mode: CgiSculpt, drag: CgiVec): Int {
        val offsets = o.edits?.offsets ?: return 0
        val mesh = CgiGeom.meshOf(o, false)
        if (offsets.size != mesh.pos.size) return 0
        val w = FloatArray(mesh.pos.size)
        CgiGeom.worldVerts(o, mesh, x, 0f, w)
        val poke = mode == CgiSculpt.POKE_IN || mode == CgiSculpt.POKE_OUT
        // A point tool works on the touched spot alone: a small reach, but never shorter than the distance to the
        // nearest point, so a coarse mesh still moves something
        var reach = radius
        if (poke) {
            var nearest = Float.MAX_VALUE
            for (v in 0 until mesh.vertexCount) nearest = min(nearest, (CgiGeom.vec(w, v) - center).length())
            reach = if (nearest * 2f > radius * POKE_REACH) nearest * 2f else radius * POKE_REACH
        }
        val weights = FloatArray(mesh.vertexCount)
        var touched = 0
        for (v in 0 until mesh.vertexCount) {
            val d = (CgiGeom.vec(w, v) - center).length()
            if (d < reach && d < radius) {
                weights[v] = if (poke) (1f - d / reach).coerceIn(0f, 1f) else falloff(d, radius)
                touched++
            }
        }
        if (touched == 0) return 0

        // Average outward direction of the touched area
        var normal = CgiVec.ZERO
        for (t in 0 until mesh.triCount) {
            val a = mesh.tri[t * 3]; val b = mesh.tri[t * 3 + 1]; val c = mesh.tri[t * 3 + 2]
            val k = weights[a] + weights[b] + weights[c]
            if (k > 0f) {
                val pa = CgiGeom.vec(w, a)
                normal += (CgiGeom.vec(w, b) - pa).cross(CgiGeom.vec(w, c) - pa) * k
            }
        }
        // A mirrored object turns its faces inside out
        val mirrored = x.vector(CgiVec.axis(0)).cross(x.vector(CgiVec.axis(1))).dot(x.vector(CgiVec.axis(2))) < 0f
        normal = normal.norm() * (if (mirrored) -1f else 1f)

        fun move(v: Int, world: CgiVec) {
            val local = x.inverseVector(world) ?: return
            offsets[v * 3] += local.x
            offsets[v * 3 + 1] += local.y
            offsets[v * 3 + 2] += local.z
        }
        when (mode) {
            CgiSculpt.PULL, CgiSculpt.PUSH -> {
                val sign = if (mode == CgiSculpt.PULL) 1f else -1f
                for (v in 0 until mesh.vertexCount) if (weights[v] > 0f) move(v, normal * (sign * strength * radius * 0.25f * weights[v]))
            }
            CgiSculpt.GRAB -> for (v in 0 until mesh.vertexCount) if (weights[v] > 0f) move(v, drag * weights[v])
            CgiSculpt.POKE_IN, CgiSculpt.POKE_OUT -> {
                val sign = if (mode == CgiSculpt.POKE_OUT) 1f else -1f
                for (v in 0 until mesh.vertexCount) if (weights[v] > 0f) move(v, normal * (sign * strength * radius * POKE_DEPTH * weights[v]))
            }
            CgiSculpt.SMOOTH -> {
                val sum = FloatArray(mesh.pos.size)
                val count = IntArray(mesh.vertexCount)
                for (t in 0 until mesh.triCount) for (k in 0..2) {
                    val a = mesh.tri[t * 3 + k]
                    for (m in 1..2) {
                        val b = mesh.tri[t * 3 + (k + m) % 3]
                        sum[a * 3] += w[b * 3]; sum[a * 3 + 1] += w[b * 3 + 1]; sum[a * 3 + 2] += w[b * 3 + 2]
                        count[a]++
                    }
                }
                for (v in 0 until mesh.vertexCount) {
                    if (weights[v] <= 0f || count[v] == 0) continue
                    val average = CgiGeom.vec(sum, v) * (1f / count[v])
                    move(v, (average - CgiGeom.vec(w, v)) * min(1f, weights[v] * strength))
                }
            }
        }
        return touched
    }

    /** Colours the points around [center]. Returns how many were coloured. */
    fun paint(o: CgiObj, x: CgiXform, center: CgiVec, radius: Float, color: Int, strength: Float): Int {
        val colors = o.edits?.paint ?: return 0
        val mesh = CgiGeom.meshOf(o, false)
        if (colors.size != mesh.vertexCount) return 0
        val w = FloatArray(mesh.pos.size)
        CgiGeom.worldVerts(o, mesh, x, 0f, w)
        val partOfVertex = IntArray(mesh.vertexCount)
        for (t in 0 until mesh.triCount) for (k in 0..2) partOfVertex[mesh.tri[t * 3 + k]] = mesh.part[t]
        var touched = 0
        for (v in 0 until mesh.vertexCount) {
            val d = (CgiGeom.vec(w, v) - center).length()
            if (d >= radius) continue
            val under = if (colors[v] != 0) colors[v] else CgiMeshes.partColor(o.kind, partOfVertex[v], o.material.color)
            val k = min(1f, max(0f, strength * (0.35f + 0.65f * falloff(d, radius))))
            colors[v] = CgiMeshes.mix(under, color, k)
            touched++
        }
        return touched
    }

    /** A brush size in world units that suits the object's size. */
    fun worldRadius(o: CgiObj, pose: CgiPose, share: Float): Float {
        val m = CgiGeom.meshOf(o, false)
        val d = m.max - m.min
        val s = pose.scl
        val size = sqrt((d.x * s.x) * (d.x * s.x) + (d.y * s.y) * (d.y * s.y) + (d.z * s.z) * (d.z * s.z))
        return max(0.05f, size * share * 0.5f)
    }
}

/** The scenes a new workspace can start from. */
internal object CgiDemo {
    /** An empty stage with one cube. */
    fun blank(cubeName: String): CgiScene {
        val s = CgiScene()
        CgiEdit.add(s, CgiKind.CUBE, cubeName, 0f, 0f)
        s.migrateLights()
        return s
    }

    /** A night garden with a gate, a blossom tree, a lantern and a moon, animated by the camera. */
    fun night(): CgiScene {
        val s = CgiScene()
        fun obj(
            kind: CgiKind, name: String, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float,
            material: CgiMaterial = CgiEdit.defaultMaterial(kind), turn: Float = 0f
        ): CgiObj {
            val o = CgiObj(s.nextId++, name, kind, material, CgiPose(CgiVec(x, y, z), CgiVec(0f, turn, 0f), CgiVec(sx, sy, sz)))
            s.objects.add(o)
            return o
        }
        val stone = CgiMaterial(0xFF4B4064.toInt(), gloss = 0.08f)
        val smoke = obj(CgiKind.SMOKE, "دود", 0f, 0.7f, -2.6f, 7f, 7f, 7f)
        smoke.opacity = 0.8f
        smoke.keys = listOf(
            CgiKey(0, smoke.base.copy(pos = CgiVec(-0.8f, 0.7f, -2.6f))),
            CgiKey(240, smoke.base.copy(pos = CgiVec(0.8f, 0.7f, -2.6f)))
        )
        obj(CgiKind.MOON, "ماه", 3.3f, 4.3f, -6f, 2.3f, 2.3f, 2.3f)
        obj(CgiKind.TREE, "درخت", -2.5f, 2.15f, -0.5f, 3.9f, 3.9f, 3.9f)
        obj(CgiKind.TORII, "دروازه", 0.6f, 2.0f, -0.1f, 3.3f, 3.3f, 3.3f, turn = -8f)
        obj(CgiKind.LANTERN, "فانوس", 2.7f, 1.12f, 0.9f, 1.5f, 1.5f, 1.5f, turn = 20f)

        val steps = obj(CgiKind.GROUP, "پله‌ها", 0f, 0f, 0f, 1f, 1f, 1f)
        steps.open = false
        for (i in 0..2) {
            val step = obj(CgiKind.CUBE, "پله ${i + 1}", 0.65f, 0.46f - i * 0.07f, 0.75f + i * 0.36f, 1.5f + i * 0.2f, 0.12f, 0.34f, stone, -8f)
            step.parent = steps.id
        }

        val rocks = obj(CgiKind.GROUP, "صخره‌ها", 0f, 0f, 0f, 1f, 1f, 1f)
        rocks.open = false
        val spots = listOf(
            floatArrayOf(0f, 0.02f, -0.1f, 7.2f, 0.75f, 3.6f, 10f), floatArrayOf(-2.6f, 0.2f, 0.4f, 2.1f, 1.1f, 1.6f, 40f),
            floatArrayOf(2.9f, 0.18f, 0.7f, 1.6f, 1.1f, 1.4f, 120f), floatArrayOf(-1.1f, 0.22f, 1.35f, 0.9f, 0.8f, 0.7f, 200f),
            floatArrayOf(2.0f, 0.2f, 1.6f, 0.7f, 0.6f, 0.6f, 280f), floatArrayOf(-3.8f, 0.1f, 0.9f, 0.9f, 0.8f, 0.9f, 75f)
        )
        for ((i, p) in spots.withIndex()) {
            val r = obj(CgiKind.ROCK, "سنگ ${i + 1}", p[0], p[1], p[2], p[3], p[4], p[5], turn = p[6])
            r.parent = rocks.id
        }
        obj(CgiKind.WATER, "آب", 0f, 0f, 0f, 30f, 1f, 30f)

        s.world = CgiWorld(
            skyTop = 0xFF120C2A.toInt(), skyBottom = 0xFF7A58A8.toInt(), fog = 0.22f, fogColor = 0xFF584078.toInt(),
            glow = 0.75f, petals = 0.4f, stars = 0.6f, vignette = 0.35f
        )
        s.sunColor = 0xFFE7DAFF.toInt()
        s.sunPower = 0.62f
        s.ambient = 0.4f
        s.lightYaw = 0.75f
        s.lightPitch = 0.75f
        s.shadows = true
        s.lights = listOf(CgiLight(s.nextId++, 0xFFFFB066.toInt(), 1.4f, CgiVec(2.6f, 1.35f, 1.5f)))
        s.migrateLights()
        s.durSec = 8
        s.fov = 45f
        val target = CgiVec(0.1f, 1.75f, 0f)
        s.camBase = CgiPose(CgiVec(-0.06f, 0.09f, 9.8f), target, CgiVec.ONE)
        s.camKeys = listOf(
            CgiKey(0, CgiPose(CgiVec(-0.2f, 0.11f, 10.8f), target, CgiVec.ONE)),
            CgiKey(240, CgiPose(CgiVec(0.14f, 0.08f, 9.4f), target, CgiVec.ONE))
        )
        return s
    }

    /** Adds one item to a sample scene. */
    private fun CgiScene.put(
        kind: CgiKind, name: String, at: CgiVec, size: CgiVec, material: CgiMaterial, turn: CgiVec = CgiVec.ZERO
    ): CgiObj {
        val o = CgiObj(nextId++, name, kind, material, CgiPose(at, turn, size))
        objects.add(o)
        return o
    }

    /**
     * A whole valley at dusk, made with every part of the studio: hills and a shrine, trees of every kind, a pond
     * with reeds and stones, grass and fireflies, lanterns that light the scene, a fire, a falling pebble, a sheet
     * of water that drops and melts, fog, a moon with a glow, falling petals and a slow camera.
     */
    fun full(): CgiScene {
        val s = CgiScene()
        fun folder(name: String): CgiObj = s.put(CgiKind.GROUP, name, CgiVec.ZERO, CgiVec.ONE, CgiMaterial(0xFFFFFFFF.toInt())).also { it.open = false }
        fun CgiObj.inside(f: CgiObj): CgiObj = also { it.parent = f.id }

        // The land: a dark meadow, hills behind it, and a low mound on the left
        s.put(CgiKind.PLANE, "زمین", CgiVec.ZERO, CgiVec(60f, 1f, 60f), CgiMaterial(0xFF2F4540.toInt(), gloss = 0.03f))
        s.put(CgiKind.SPHERE, "تپه شمالی", CgiVec(-10f, 2.5f, -20f), CgiVec(26f, 5f, 22f), CgiMaterial(0xFF2E5C48.toInt(), gloss = 0.03f))
        s.put(CgiKind.SPHERE, "تپه شرقی", CgiVec(14f, 1.6f, -16f), CgiVec(18f, 3.2f, 16f), CgiMaterial(0xFF3A6B52.toInt(), gloss = 0.03f))
        s.put(CgiKind.SPHERE, "تپه کوچک", CgiVec(-4.5f, 0.45f, 3.5f), CgiVec(6f, 0.9f, 4.5f), CgiMaterial(0xFF3F7A56.toInt(), gloss = 0.03f))

        // Grass and flowers grow on a hidden meadow, then the meadow is hidden so only the blades show
        val meadow = s.put(CgiKind.PLANE, "چمنزار", CgiVec(0.5f, 0f, 2f), CgiVec(16f, 1f, 9f), CgiMaterial(0xFF5FAE4E.toInt()))
        meadow.visible = false
        CgiScatter.scatter(s, meadow, CgiKind.GRASS, CgiMaterial(0xFF5FAE4E.toInt(), gloss = 0.05f), "علف", 1.1f, 320, 0f, kotlin.random.Random(21))
        CgiScatter.scatter(s, meadow, CgiKind.BUSH, CgiMaterial(0xFF3E9A55.toInt(), gloss = 0.05f), "بوته", 0.8f, 6, 0f, kotlin.random.Random(9))

        // The pond: still water, reeds at its edge and stones round it
        s.put(CgiKind.WATER, "برکه", CgiVec(3.2f, 0f, -1.5f), CgiVec(7f, 1f, 5f), CgiEdit.defaultMaterial(CgiKind.WATER))
        val rim = folder("سنگ‌های برکه")
        for (i in 0 until 9) {
            val a = i * 2f * kotlin.math.PI.toFloat() / 9f
            val rock = s.put(CgiKind.ROCK, "سنگ برکه ${i + 1}", CgiVec(3.2f + 4.4f * kotlin.math.cos(a), 0.2f, -1.5f + 3.1f * kotlin.math.sin(a)),
                CgiVec(0.9f + (i % 3) * 0.3f, 0.6f, 0.9f), CgiEdit.defaultMaterial(CgiKind.ROCK), CgiVec(0f, i * 40f, 0f))
            rock.inside(rim)
        }
        for ((i, p) in listOf(CgiVec(-0.6f, 0f, -2.0f), CgiVec(-0.2f, 0f, -2.6f), CgiVec(7.0f, 0f, -2.8f), CgiVec(7.4f, 0f, -1.4f), CgiVec(6.0f, 0f, 0.3f)).withIndex()) {
            s.put(CgiKind.REEDS, "ساقه ${i + 1}", p, CgiVec(1.4f, 1.4f, 1.4f), CgiEdit.defaultMaterial(CgiKind.REEDS), CgiVec(0f, i * 55f, 0f))
        }

        // The shrine: a gate, a house with a roof, and stepping stones that lead from the house to the gate
        s.put(CgiKind.TORII, "دروازه", CgiVec(0f, 0f, -4.5f), CgiVec(2.6f, 2.6f, 2.6f), CgiEdit.defaultMaterial(CgiKind.TORII), CgiVec(0f, -6f, 0f))
        val house = folder("کلبه")
        s.put(CgiKind.CUBE, "دیوار کلبه", CgiVec(-5.5f, 1f, -5.5f), CgiVec(3.2f, 2f, 2.8f), CgiMaterial(0xFF6A4A3A.toInt(), gloss = 0.05f)).inside(house)
        s.put(CgiKind.PYRAMID, "سقف کلبه", CgiVec(-5.5f, 2.7f, -5.5f), CgiVec(4.2f, 1.4f, 4.0f), CgiMaterial(0xFF2A2036.toInt(), gloss = 0.1f)).inside(house)
        for (i in 0 until 5) {
            s.put(CgiKind.SLAB, "سنگ گام ${i + 1}", CgiVec(-3.4f + i * 0.9f, 0.04f, -2.2f - i * 0.5f), CgiVec(1.1f, 0.12f, 0.7f), CgiEdit.defaultMaterial(CgiKind.SLAB), CgiVec(0f, 8f * i, 0f))
        }

        // Trees of every kind
        s.put(CgiKind.ROUND_TREE, "درخت گرد", CgiVec(-8.5f, 0f, -1.5f), CgiVec(2.4f, 2.4f, 2.4f), CgiEdit.defaultMaterial(CgiKind.ROUND_TREE))
        s.put(CgiKind.TREE, "درخت گیلاس", CgiVec(6.8f, 0f, -3.2f), CgiVec(2.6f, 2.6f, 2.6f), CgiEdit.defaultMaterial(CgiKind.TREE))
        s.put(CgiKind.DEAD_TREE, "درخت خشک", CgiVec(8.6f, 0f, 3.8f), CgiVec(2.2f, 2.2f, 2.2f), CgiEdit.defaultMaterial(CgiKind.DEAD_TREE), CgiVec(0f, 30f, 0f))
        for ((i, p) in listOf(CgiVec(-11f, 0f, -9f), CgiVec(-7f, 0f, -12f), CgiVec(9f, 0f, -12f), CgiVec(-2f, 0f, -14f), CgiVec(13f, 0f, -6f)).withIndex()) {
            s.put(CgiKind.PINE, "کاج ${i + 1}", p, CgiVec(2.6f, 2.6f, 2.6f), CgiEdit.defaultMaterial(CgiKind.PINE), CgiVec(0f, i * 70f, 0f))
        }
        // Pines and bushes climbing the hills, placed by the scatter tool
        CgiScatter.scatter(s, s.objects[1], CgiKind.PINE, CgiEdit.defaultMaterial(CgiKind.PINE), "کاج تپه", 1.6f, 14, 0f, kotlin.random.Random(4))

        // Old wood and stones on the ground
        s.put(CgiKind.STUMP, "کنده", CgiVec(-2.6f, 0f, 0.6f), CgiVec(0.9f, 0.9f, 0.9f), CgiEdit.defaultMaterial(CgiKind.STUMP), CgiVec(0f, 20f, 0f))
        s.put(CgiKind.LOG, "کنده افتاده", CgiVec(1.4f, 0f, 4.8f), CgiVec(1.6f, 1.6f, 1.6f), CgiEdit.defaultMaterial(CgiKind.LOG), CgiVec(0f, -25f, 0f))
        for ((i, p) in listOf(CgiVec(1.9f, 0f, 4.2f), CgiVec(2.5f, 0f, 4.5f), CgiVec(0.9f, 0f, 5.2f)).withIndex()) {
            s.put(CgiKind.MUSHROOM, "قارچ ${i + 1}", p, CgiVec(0.8f + i * 0.2f, 0.8f + i * 0.2f, 0.8f + i * 0.2f), CgiEdit.defaultMaterial(CgiKind.MUSHROOM))
        }
        for (i in 0 until 6) {
            val a = i * 1.1f
            s.put(CgiKind.PEBBLE, "حصا ${i + 1}", CgiVec(-7f + 3f * kotlin.math.cos(a), 0f, 3f + 2f * kotlin.math.sin(a)), CgiVec(1f + i * 0.2f, 1f, 1f), CgiEdit.defaultMaterial(CgiKind.PEBBLE), CgiVec(0f, i * 45f, 0f))
        }

        // Lanterns on either side of the path, lit from just above them
        s.put(CgiKind.LANTERN, "فانوس راست", CgiVec(1.8f, 0f, 1.2f), CgiVec(1.4f, 1.4f, 1.4f), CgiEdit.defaultMaterial(CgiKind.LANTERN), CgiVec(0f, 15f, 0f))
        s.put(CgiKind.LANTERN, "فانوس چپ", CgiVec(-2.4f, 0f, 0.9f), CgiVec(1.4f, 1.4f, 1.4f), CgiEdit.defaultMaterial(CgiKind.LANTERN), CgiVec(0f, -20f, 0f))
        s.lights = listOf(
            CgiLight(s.nextId++, 0xFFFFB066.toInt(), 1.2f, CgiVec(1.8f, 0.9f, 1.2f)),
            CgiLight(s.nextId++, 0xFFFFB066.toInt(), 1.0f, CgiVec(-2.4f, 0.9f, 0.9f))
        )

        // A fire in a ring of stones, near the path
        for (i in 0 until 7) {
            val a = i * 2f * kotlin.math.PI.toFloat() / 7f
            s.put(CgiKind.ROCK, "سنگ آتش ${i + 1}", CgiVec(-0.8f + 0.7f * kotlin.math.cos(a), 0.1f, 3.4f + 0.7f * kotlin.math.sin(a)), CgiVec(0.4f, 0.3f, 0.4f), CgiEdit.defaultMaterial(CgiKind.ROCK))
        }
        CgiEdit.addFire(s, "آتش", -0.8f, 3.4f)

        // A pebble that drops onto the grass, and a sheet of water that falls and melts into the pond
        val pebble = s.put(CgiKind.PEBBLE, "سنگ افتاده", CgiVec(-0.4f, 4.2f, 5.2f), CgiVec(0.35f, 0.35f, 0.35f), CgiEdit.defaultMaterial(CgiKind.PEBBLE))
        pebble.gravity = true
        pebble.dropFrame = 60
        val drop = s.put(CgiKind.WATER, "آب ریخته", CgiVec(3.4f, 3.0f, -1.8f), CgiVec(2.2f, 1f, 1.6f), CgiEdit.defaultMaterial(CgiKind.WATER))
        drop.water = true
        drop.gravity = true
        drop.dropFrame = 150

        // Fog over the pond and the low ground, and a moon with a glow that adds light to the sky
        for ((i, p) in listOf(CgiVec(-6f, 0.6f, 2f), CgiVec(2f, 0.5f, -6f), CgiVec(8f, 0.8f, 2f)).withIndex()) {
            s.put(CgiKind.SMOKE, "مه ${i + 1}", p, CgiVec(7f, 7f, 7f), CgiEdit.defaultMaterial(CgiKind.SMOKE)).opacity = 0.35f
        }
        val moon = CgiVec(4.5f, 7f, -20f)
        s.put(CgiKind.MOON, "ماه", moon, CgiVec(3f, 3f, 3f), CgiEdit.defaultMaterial(CgiKind.MOON))
        s.put(CgiKind.SPHERE, "هاله ماه", moon, CgiVec(6.5f, 6.5f, 6.5f), CgiMaterial(0xFF9C7BFF.toInt(), gloss = 0f, glow = 0.8f)).apply {
            blend = CgiBlend.ADD
            opacity = 0.3f
        }

        // Fireflies that drift over the meadow, each giving a little light
        for (i in 0 until 6) {
            val at = CgiVec(-4f + i * 1.6f, 0.9f + (i % 3) * 0.5f, 1f + (i % 2) * 2f)
            val fly = s.put(CgiKind.SPHERE, "луциола ${i + 1}", at, CgiVec(0.08f, 0.08f, 0.08f), CgiMaterial(0xFFD8FF8A.toInt(), gloss = 0f, glow = 1f, emit = 0.25f))
            fly.keys = listOf(
                CgiKey(0, fly.base),
                CgiKey(160, fly.base.copy(pos = at + CgiVec(1.2f, 0.4f, -0.8f))),
                CgiKey(320, fly.base.copy(pos = at + CgiVec(-0.6f, -0.2f, 1.1f))),
                CgiKey(479, fly.base)
            )
        }

        // The sky, the sun low over the hills, fog and petals in the air
        s.world = CgiWorld(
            skyTop = 0xFF151036.toInt(), skyBottom = 0xFF8A5CA8.toInt(), fog = 0.25f, fogColor = 0xFF6A5A8E.toInt(),
            glow = 0.6f, petals = 0.5f, stars = 0.6f, vignette = 0.3f, wind = 0.3f, windAngle = 0.8f
        )
        s.sunColor = 0xFFFFD8B0.toInt()
        s.sunPower = 0.6f
        s.ambient = 0.42f
        s.lightYaw = 0.5f
        s.lightPitch = 0.4f
        s.adjust = CgiAdjust(brightness = 0.02f, contrast = 0.08f, saturation = 0.05f, warmth = 0.1f)
        s.shadows = true
        s.migrateLights()
        s.durSec = 16
        s.fov = 48f

        // A slow camera: it sweeps across the valley and comes back
        val target = CgiVec(0f, 1.6f, -2f)
        s.camBase = CgiPose(CgiVec(-0.25f, 0.12f, 13f), target, CgiVec.ONE)
        s.camKeys = listOf(
            CgiKey(0, CgiPose(CgiVec(-0.25f, 0.12f, 13f), target, CgiVec.ONE)),
            CgiKey(240, CgiPose(CgiVec(0.2f, 0.1f, 11f), target, CgiVec.ONE)),
            CgiKey(480, CgiPose(CgiVec(-0.1f, 0.16f, 12.5f), target, CgiVec.ONE))
        )
        return s
    }
}
