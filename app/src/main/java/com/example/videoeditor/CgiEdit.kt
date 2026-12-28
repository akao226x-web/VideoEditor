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
        CgiKind.MOON -> CgiMaterial(0xFFF2ECFF.toInt(), gloss = 0f, glow = 0.75f)
        CgiKind.WATER -> CgiMaterial(0xFF34286A.toInt(), metallic = 0.3f, gloss = 0.85f)
        CgiKind.TREE -> CgiMaterial(0xFFEE72D2.toInt(), gloss = 0.05f, glow = 0.18f)
        CgiKind.TORII -> CgiMaterial(0xFFE0334C.toInt(), gloss = 0.3f)
        CgiKind.LANTERN -> CgiMaterial(0xFF7E7494.toInt(), gloss = 0.1f)
        CgiKind.SMOKE -> CgiMaterial(0xFFB7A6DC.toInt())
        CgiKind.GRASS -> CgiMaterial(0xFF4FA35A.toInt(), gloss = 0.05f)
        CgiKind.WATERFALL -> CgiMaterial(0xFFCFE9FF.toInt(), gloss = 0.7f, glow = 0.25f)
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
        CgiKind.WATERFALL -> CgiVec(2f, 2f, 1f)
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

internal enum class CgiSculpt { PULL, PUSH, SMOOTH, GRAB }

internal object CgiBrush {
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
        val weights = FloatArray(mesh.vertexCount)
        var touched = 0
        for (v in 0 until mesh.vertexCount) {
            val d = (CgiGeom.vec(w, v) - center).length()
            if (d < radius) {
                weights[v] = falloff(d, radius)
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

    /** Blue sky with a black hole and a glowing ring, a golden field of grass in front and one white tree. */
    fun space(): CgiScene {
        val s = CgiScene()
        s.put(CgiKind.SPHERE, "سیاه‌چاله", CgiVec(-1.2f, 4.6f, -12f), CgiVec(3.2f, 3.2f, 3.2f), CgiMaterial(0xFF000000.toInt(), gloss = 0f))
        s.put(CgiKind.TORUS, "حلقه نور", CgiVec(-1.2f, 4.6f, -12f), CgiVec(6.2f, 6.2f, 6.2f),
            CgiMaterial(0xFFFFF0F5.toInt(), gloss = 0.2f, glow = 1f, emit = 0.6f), CgiVec(70f, 0f, 15f))
        s.put(CgiKind.TORUS, "حلقه سرخ", CgiVec(-1.2f, 4.6f, -12f), CgiVec(4.6f, 4.6f, 4.6f),
            CgiMaterial(0xFFFF5A7A.toInt(), gloss = 0.2f, glow = 1f, emit = 0.8f), CgiVec(65f, 0f, 10f))
        val ground = s.put(CgiKind.PLANE, "زمین", CgiVec.ZERO, CgiVec(40f, 1f, 40f), CgiMaterial(0xFFD2A24C.toInt(), gloss = 0.05f))
        val field = s.put(CgiKind.PLANE, "میدان", CgiVec(0f, 0f, 4.5f), CgiVec(14f, 1f, 6f), CgiMaterial(0xFFD2A24C.toInt(), gloss = 0.05f))
        field.visible = false
        s.put(CgiKind.TREE, "درخت", CgiVec(4.2f, 0f, -6f), CgiVec(2.4f, 2.4f, 2.4f), CgiMaterial(0xFFF5F0FF.toInt(), gloss = 0.05f))
        CgiScatter.scatter(s, field, CgiKind.GRASS, CgiMaterial(0xFFE0B25A.toInt(), gloss = 0.05f), "علف", 1.2f, 300, 0f, kotlin.random.Random(11))
        s.world = CgiWorld(skyTop = 0xFF2E5C9A.toInt(), skyBottom = 0xFFCFE3F0.toInt(), glow = 0.5f, vignette = 0.2f, wind = 0.35f, windAngle = 1.2f)
        s.sunColor = 0xFFFFF4EC.toInt()
        s.sunPower = 0.7f
        s.ambient = 0.5f
        s.lightYaw = 0.9f
        s.lightPitch = 0.8f
        s.migrateLights()
        s.durSec = 6
        s.fov = 50f
        s.camBase = CgiPose(CgiVec(0f, 0.12f, 11f), CgiVec(0f, 2.2f, 0f), CgiVec.ONE)
        return s
    }

    /** A misty world: a grassy plateau floating over rocks, branches of dark trees and drifting fog. */
    fun mist(): CgiScene {
        val s = CgiScene()
        val stone = CgiMaterial(0xFF4E6470.toInt(), gloss = 0.05f)
        val bark = CgiMaterial(0xFF34484F.toInt(), gloss = 0.05f)
        val plateau = s.put(CgiKind.SLAB, "سکوی معلق", CgiVec(0f, 2f, 0f), CgiVec(12f, 1.2f, 6f), stone)
        s.put(CgiKind.ROCK, "سنگ زیر سکو", CgiVec(-3f, 0.8f, 0.3f), CgiVec(4f, 4f, 4f), CgiMaterial(0xFF2F3F47.toInt(), gloss = 0.02f), CgiVec(0f, 30f, 0f))
        s.put(CgiKind.ROCK, "سنگ کنار", CgiVec(3.2f, 0.4f, -0.6f), CgiVec(3f, 3f, 3f), CgiMaterial(0xFF2F3F47.toInt(), gloss = 0.02f), CgiVec(0f, 110f, 0f))
        // Branches, leaning in from the sides
        val branches = listOf(
            floatArrayOf(-4f, 4f, -4f, 1.2f, 9f, 1.2f, 0f, 0f, 25f), floatArrayOf(4f, 4f, -4f, 1.2f, 9f, 1.2f, 0f, 0f, -25f),
            floatArrayOf(-6f, 6.5f, -6f, 0.7f, 6f, 0.7f, 0f, 0f, 70f), floatArrayOf(6f, 6.5f, -6f, 0.7f, 6f, 0.7f, 0f, 0f, -70f),
            floatArrayOf(0f, 7f, -7f, 1f, 8f, 1f, 80f, 0f, 0f), floatArrayOf(-2f, 8f, -9f, 0.6f, 5f, 0.6f, 60f, 0f, 20f)
        )
        for ((i, b) in branches.withIndex()) {
            s.put(CgiKind.CYLINDER, "شاخه ${i + 1}", CgiVec(b[0], b[1], b[2]), CgiVec(b[3], b[4], b[5]), bark, CgiVec(b[6], b[7], b[8]))
        }
        // The figure standing on the plateau
        s.put(CgiKind.CONE, "انسان", CgiVec(0f, 2.9f, 0.3f), CgiVec(0.25f, 0.6f, 0.25f), CgiMaterial(0xFF101418.toInt(), gloss = 0f))
        CgiScatter.scatter(s, plateau, CgiKind.GRASS, CgiMaterial(0xFF4FA35A.toInt(), gloss = 0.05f), "علف", 0.9f, 160, 0f, kotlin.random.Random(5))
        for ((i, p) in listOf(CgiVec(-5f, 1f, 2f), CgiVec(4f, 3f, -3f), CgiVec(0f, 5f, 3f), CgiVec(-2f, 0f, -5f)).withIndex()) {
            val fog = s.put(CgiKind.SMOKE, "مه ${i + 1}", p, CgiVec(7f, 7f, 7f), CgiEdit.defaultMaterial(CgiKind.SMOKE))
            fog.opacity = 0.5f
        }
        s.world = CgiWorld(
            skyTop = 0xFF8FA9BD.toInt(), skyBottom = 0xFFD3E1EA.toInt(), fog = 0.6f, fogColor = 0xFFB7CAD6.toInt(),
            glow = 0.4f, vignette = 0.25f
        )
        s.sunPower = 0.5f
        s.ambient = 0.45f
        s.migrateLights()
        s.durSec = 6
        s.fov = 55f
        s.camBase = CgiPose(CgiVec(0f, 0.04f, 14f), CgiVec(0f, 3f, 0f), CgiVec.ONE)
        return s
    }

    /** Rolling green hills under a clear blue sky, with grass in the foreground. */
    fun hill(): CgiScene {
        val s = CgiScene()
        s.put(CgiKind.PLANE, "زمین", CgiVec.ZERO, CgiVec(60f, 1f, 60f), CgiMaterial(0xFF56B53A.toInt(), gloss = 0.05f))
        // Domes that sit on the ground: their centre is half their height above it
        s.put(CgiKind.SPHERE, "تپه بزرگ", CgiVec(0f, 0.8f, -12f), CgiVec(18f, 1.6f, 18f), CgiMaterial(0xFF4DAA35.toInt(), gloss = 0.05f))
        s.put(CgiKind.SPHERE, "تپه کوچک", CgiVec(-14f, 0.6f, -20f), CgiVec(14f, 1.2f, 14f), CgiMaterial(0xFF4DAA35.toInt(), gloss = 0.05f))
        val front = s.put(CgiKind.PLANE, "میدان", CgiVec(0f, 0f, 4f), CgiVec(16f, 1f, 8f), CgiMaterial(0xFF56B53A.toInt(), gloss = 0.05f))
        front.visible = false
        CgiScatter.scatter(s, front, CgiKind.GRASS, CgiMaterial(0xFF6CCB4A.toInt(), gloss = 0.05f), "علف", 0.9f, 300, 0f, kotlin.random.Random(3))
        s.world = CgiWorld(skyTop = 0xFF1F6FD1.toInt(), skyBottom = 0xFF9FD0F5.toInt(), glow = 0.3f, wind = 0.2f, windAngle = 0.6f)
        s.sunPower = 0.7f
        s.ambient = 0.5f
        s.migrateLights()
        s.durSec = 6
        s.fov = 50f
        s.camBase = CgiPose(CgiVec(0f, 0.05f, 9f), CgiVec(0f, 0.6f, 0f), CgiVec.ONE)
        return s
    }
}