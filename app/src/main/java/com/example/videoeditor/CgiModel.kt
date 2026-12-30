package com.example.videoeditor

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

// The CGI scene model. Plain Kotlin with no Android types, so it can be tested on any computer.

internal data class CgiVec(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: CgiVec) = CgiVec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: CgiVec) = CgiVec(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = CgiVec(x * k, y * k, z * k)
    fun dot(o: CgiVec): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: CgiVec) = CgiVec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length(): Float = sqrt(dot(this))
    fun norm(): CgiVec {
        val l = length()
        return if (l < 1e-6f) this else this * (1f / l)
    }
    fun at(a: Int): Float = when (a) {
        0 -> x
        1 -> y
        else -> z
    }
    fun setAt(a: Int, v: Float): CgiVec = when (a) {
        0 -> copy(x = v)
        1 -> copy(y = v)
        else -> copy(z = v)
    }
    fun mix(o: CgiVec, t: Float): CgiVec = this + (o - this) * t
    fun floorAt(m: Float) = CgiVec(max(m, x), max(m, y), max(m, z))

    companion object {
        val ZERO = CgiVec(0f, 0f, 0f)
        val ONE = CgiVec(1f, 1f, 1f)
        fun axis(i: Int) = when (i) {
            0 -> CgiVec(1f, 0f, 0f)
            1 -> CgiVec(0f, 1f, 0f)
            else -> CgiVec(0f, 0f, 1f)
        }
    }
}

/** How the value moves from one key to the next. */
/** How a key moves to the next one: smooth (both ends slow), linear, ease in, ease out, or step (holds, then jumps). */
internal enum class CgiEase { SMOOTH, LINEAR, HOLD, IN, OUT }

/** A position, Euler rotation in degrees, and scale. A camera pose is (yaw, pitch, distance) and a target. */
internal data class CgiPose(val pos: CgiVec, val rot: CgiVec, val scl: CgiVec) {
    fun lerp(o: CgiPose, t: Float) = CgiPose(pos.mix(o.pos, t), rot.mix(o.rot, t), scl.mix(o.scl, t))

    companion object {
        val IDENTITY = CgiPose(CgiVec.ZERO, CgiVec.ZERO, CgiVec.ONE)

        /** Value at frame f: held before the first key and after the last, eased in between. */
        fun sample(keys: List<CgiKey>, base: CgiPose, f: Float): CgiPose {
            if (keys.isEmpty()) return base
            if (f <= keys.first().frame) return keys.first().pose
            if (f >= keys.last().frame) return keys.last().pose
            for (i in 0 until keys.size - 1) {
                val a = keys[i]
                val b = keys[i + 1]
                if (f >= a.frame && f <= b.frame) {
                    if (a.ease == CgiEase.HOLD) return if (f >= b.frame) b.pose else a.pose
                    val t = (f - a.frame) / max(1, b.frame - a.frame)
                    val e = when (a.ease) {
                        CgiEase.LINEAR -> t
                        CgiEase.IN -> t * t
                        CgiEase.OUT -> 1f - (1f - t) * (1f - t)
                        else -> t * t * (3f - 2f * t)
                    }
                    return a.pose.lerp(b.pose, e)
                }
            }
            return keys.last().pose
        }

        fun sample(keys: List<CgiKey>, base: CgiPose, f: Int): CgiPose = sample(keys, base, f.toFloat())
    }
}

internal data class CgiKey(val frame: Int, val pose: CgiPose, val ease: CgiEase = CgiEase.SMOOTH)

/** What an object is. [editable] shapes can be sculpted and painted. */
internal enum class CgiKind(val editable: Boolean = false) {
    CUBE(true), SPHERE(true), PYRAMID(true), PLANE(true), CYLINDER(true), CONE(true), TORUS(true),
    ROCK(true), MOON(true), WATER(true), TREE(true), TORII(true), LANTERN(true), GRASS, BUSH(true), PINE(true), ROUND_TREE(true), PEBBLE(true), SLAB(true),
    DEAD_TREE(true), STUMP(true), LOG(true), REEDS(true), MUSHROOM(true),
    /** Broken stone: an arch, a broken column, a wall, a well, a block, rubble and paving. */
    RUIN_ARCH(true), RUIN_PILLAR(true), RUIN_WALL(true), RUIN_WELL(true), RUIN_BLOCK(true), RUIN_RUBBLE(true), RUIN_PAVING(true),
    /** A model read from a file on the phone. Its mesh is kept with the item (custom). */
    IMPORTED(true),
    SMOKE, GROUP, SUN, LIGHT;

    val hasMesh: Boolean get() = this != SMOKE && this != GROUP && !lamp

    /** The sun and the point lights: items that light the scene, with no mesh of their own. */
    val lamp: Boolean get() = this == SUN || this == LIGHT
}

internal enum class CgiBlend { NORMAL, ADD, SCREEN, MULTIPLY, OVERLAY }

internal data class CgiMaterial(
    val color: Int,
    val metallic: Float = 0f,
    val gloss: Float = 0.2f,
    val glow: Float = 0f,
    /** Light the object gives to the scene around it (0 = none). It is drawn as a light at its centre. */
    val emit: Float = 0f
)

/** Sculpt offsets (3 per vertex) and vertex paint (one colour per vertex, 0 = not painted). */
internal class CgiEdits(val offsets: FloatArray?, val paint: IntArray?) {
    fun copyArrays() = CgiEdits(offsets?.copyOf(), paint?.copyOf())
}

internal class CgiObj(
    val id: Int,
    var name: String,
    val kind: CgiKind,
    var material: CgiMaterial,
    var base: CgiPose,
    var keys: List<CgiKey> = emptyList()
) {
    var visible = true
    var locked = false
    var opacity = 1f
    var blend = CgiBlend.NORMAL
    /** Id of the group this object belongs to, or 0. */
    var parent = 0
    /** A group shows its children in the layers list and timeline when open. */
    var open = true
    var edits: CgiEdits? = null
    /** The texture wrapped round the item (see CgiSurface.putTexture), or null for the item's own look. */
    var texture: String? = null
    /** Gravity: from [dropFrame] on, the object falls to the floor and is not moved up or down by its keys. */
    var gravity = false
    var dropFrame = 0
    /** How much the wind moves this item, 0 = not at all, 1 = as much as the scene's wind. Plants bend with it. */
    var windAmount = 1f
    /** Water: solid until gravity is switched on, then liquid that spreads over what is around it (see CgiLiquid). */
    var water = false
    /** The liquid state of this water, made when it lands. Not saved. */
    var liquid: CgiLiquidState? = null
    /** A shape cut out of another object by painting; it replaces the kind's own mesh. Never edited in place. */
    var custom: CgiMesh? = null

    var color: Int
        get() = material.color
        set(v) {
            material = material.copy(color = v)
        }

    fun pose(f: Int): CgiPose = CgiPose.sample(keys, base, f)
    fun pose(f: Float): CgiPose = CgiPose.sample(keys, base, f)

    fun copy(newId: Int = id, newName: String = name): CgiObj = CgiObj(newId, newName, kind, material, base, keys).also {
        it.custom = custom
        it.visible = visible
        it.locked = locked
        it.opacity = opacity
        it.blend = blend
        it.parent = parent
        it.open = open
        it.edits = edits
        it.texture = texture
        it.gravity = gravity
        it.dropFrame = dropFrame
        it.windAmount = windAmount
        it.water = water
    }
}

/** A lamp at a point, used besides the sun. */
internal data class CgiLight(val id: Int, val color: Int, val intensity: Float, val pos: CgiVec)

/** Sky, weather and lens effects. */
internal data class CgiWorld(
    val skyTop: Int = 0xFF07050B.toInt(),
    val skyBottom: Int = 0xFF07050B.toInt(),
    val fog: Float = 0f,
    val fogColor: Int = 0xFF3A2A5C.toInt(),
    val glow: Float = 0.6f,
    val petals: Float = 0f,
    val snow: Float = 0f,
    val stars: Float = 0f,
    val vignette: Float = 0f,
    val rain: Float = 0f,
    val leaves: Float = 0f,
    /** Wind strength, 0 = still air. Bends tree crowns and moves the fog. */
    val wind: Float = 0f,
    /** Direction the wind blows, in radians around the vertical axis. */
    val windAngle: Float = 0f
)

internal data class CgiAdjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f
) {
    val isNeutral: Boolean get() = brightness == 0f && contrast == 0f && saturation == 0f && warmth == 0f
}

internal enum class CgiMaskShape { NONE, OVAL, RECT, CINEMA }

internal data class CgiMask(val shape: CgiMaskShape = CgiMaskShape.NONE, val size: Float = 0.85f, val feather: Float = 0.15f)

internal enum class CgiFormatType { MP4, PNG }

internal data class CgiRenderSettings(
    val shortSide: Int = 720,
    /** 0 = 16:9, 1 = 9:16, 2 = 1:1 */
    val aspect: Int = 0,
    val fps: Int = 30,
    val fine: Boolean = true,
    val format: CgiFormatType = CgiFormatType.MP4
) {
    fun size(): Pair<Int, Int> {
        val long = (shortSide * 16 / 9) and 1.inv()
        return when (aspect) {
            1 -> Pair(shortSide, long)
            2 -> Pair(shortSide, shortSide)
            else -> Pair(long, shortSide)
        }
    }

    val ratio: Float
        get() = when (aspect) {
            1 -> 9f / 16f
            2 -> 1f
            else -> 16f / 9f
        }
}

/** One sound under the animation. [file] is a name inside the app's CGI audio folder. */
internal data class CgiAudio(
    val file: String,
    val title: String,
    val offsetMs: Long = 0L,
    val volume: Float = 1f,
    val muted: Boolean = false
)

/** The whole scene. Lists are replaced, never edited in place, so a copy is cheap and safe. */
/** Pull of gravity, in scene units per second squared. */
internal const val GRAVITY = 9.8f

/** How far above an object's bottom another object may top be and still count as holding it up. */
private const val SUPPORT_EPS = 0.02f

internal class CgiScene {
    val objects = ArrayList<CgiObj>()
    var camBase = CgiPose(CgiVec(0.6f, 0.45f, 9f), CgiVec(0f, 0.5f, 0f), CgiVec.ONE)
    var camKeys: List<CgiKey> = emptyList()
    /** Field of view of the shorter side of the picture, in degrees. */
    var fov = 49f
    var lightYaw = 0.8f
    var lightPitch = 0.9f
    var sunColor = 0xFFFFFFFF.toInt()
    var sunPower = 0.62f
    var ambient = 0.38f
    var shadows = false
    var lights: List<CgiLight> = emptyList()
    var world = CgiWorld()
    var adjust = CgiAdjust()
    var mask = CgiMask()
    var render = CgiRenderSettings()
    var audio: CgiAudio? = null
    var fps = 30
    var durSec = 5
    var loop = true
    var nextId = 1

    val totalFrames: Int get() = fps * durSec

    fun byId(id: Int): CgiObj? = objects.firstOrNull { it.id == id }

    fun camPose(f: Float): CgiPose = CgiPose.sample(camKeys, camBase, f)

    /** An object is shown when it and its group are both shown. */
    fun shown(o: CgiObj): Boolean = o.visible && (o.parent == 0 || byId(o.parent)?.visible != false)

    /** The sun item, if the scene has one. Its place sets the direction of the light. */
    fun sun(): CgiObj? = objects.firstOrNull { it.kind == CgiKind.SUN }

    /** Direction from the ground toward the sun. Without a sun item, the saved angles are used. */
    fun sunDir(frame: Float): CgiVec {
        val sun = sun()
        if (sun != null) {
            val p = world(sun, frame).point(CgiVec.ZERO)
            val len = p.length()
            if (len > 0.001f) {
                val d = p * (1f / len)
                val v = CgiVec(d.x, kotlin.math.max(0.05f, d.y), d.z)
                return v * (1f / v.length())
            }
        }
        val cp = kotlin.math.cos(lightPitch)
        return CgiVec(cp * kotlin.math.sin(lightYaw), kotlin.math.sin(lightPitch), cp * kotlin.math.cos(lightYaw))
    }

    /** Older files kept one sun angle and a list of lamps: they become items. */
    fun migrateLights() {
        if (sun() == null) {
            val h = kotlin.math.cos(lightPitch) * 8f
            val at = CgiVec(h * kotlin.math.sin(lightYaw), kotlin.math.sin(lightPitch) * 8f, h * kotlin.math.cos(lightYaw))
            objects.add(CgiObj(nextId++, "خورشید", CgiKind.SUN, CgiMaterial(0xFFFFFFFF.toInt()), CgiPose(at, CgiVec.ZERO, CgiVec.ONE)))
        }
        for (l in lights) {
            objects.add(CgiObj(nextId++, "نور نقطه‌ای", CgiKind.LIGHT, CgiMaterial(l.color, emit = l.intensity), CgiPose(l.pos, CgiVec.ZERO, CgiVec.ONE)))
        }
        lights = emptyList()
    }

    fun lockedDeep(o: CgiObj): Boolean = o.locked || (o.parent != 0 && byId(o.parent)?.locked == true)

    /** Objects in list order with each group followed by its children. */
    fun ordered(includeClosed: Boolean = true): List<CgiObj> {
        val out = ArrayList<CgiObj>(objects.size)
        for (o in objects) {
            if (o.parent != 0 && byId(o.parent) != null) continue
            out.add(o)
            if (o.kind == CgiKind.GROUP && (includeClosed || o.open)) {
                for (c in objects) if (c.parent == o.id) out.add(c)
            }
        }
        return out
    }

    /**
     * The pose of [o] at frame [f]. With gravity on, the height falls from the height it had when gravity was
     * switched on, and stops on the floor or on top of another object below it. Sideways moves from the keys still apply.
     * [depth] 0 looks for the objects below; the objects found are only let fall, so the search does not repeat.
     */
    fun posed(o: CgiObj, f: Float, depth: Int = 0): CgiPose {
        // Water that has landed is liquid: its mesh is already in the world, so it has no pose of its own
        if (depth == 0 && o.water && o.gravity) {
            val st = CgiLiquid.state(this, o)
            if (st.landing >= 0 && f >= st.landing) return CgiPose(CgiVec.ZERO, CgiVec.ZERO, CgiVec.ONE)
        }
        return fallPose(o, f, depth)
    }

    /** The pose of [o] while it falls: its keys, with the height given by gravity. See [posed]. */
    fun fallPose(o: CgiObj, f: Float, depth: Int = 0): CgiPose {
        val p = o.pose(f)
        if (!o.gravity || !o.kind.hasMesh || o.kind == CgiKind.PLANE || o.kind == CgiKind.WATER) return p
        val d = f - o.dropFrame
        if (d <= 0f) return p
        val start = o.pose(o.dropFrame)
        val mesh = CgiGeom.meshOf(o, false)
        // The lowest point of the object, below its centre, in world height
        val low = mesh.min.y * start.scl.y
        val startBottom = start.pos.y + low
        val t = d / fps
        val fallen = start.pos.y - 0.5f * GRAVITY * t * t
        var top = 0f
        if (depth == 0) {
            val me = boxOf(CgiXform.of(CgiPose(CgiVec(p.pos.x, 0f, p.pos.z), p.rot, p.scl)), mesh)
            for (b in objects) {
                if (b === o || !shown(b) || !b.kind.hasMesh || b.kind == CgiKind.PLANE || b.kind == CgiKind.WATER) continue
                val box = boxOf(world(b, f, 1), CgiGeom.meshOf(b, false))
                // Only what lies below the object can hold it up
                if (box[4] > startBottom + SUPPORT_EPS) continue
                val over = me[0] < box[3] && box[0] < me[3] && me[2] < box[5] && box[2] < me[5]
                if (over) top = maxOf(top, box[4])
            }
        }
        val y = maxOf(top - low, fallen)
        return CgiPose(CgiVec(p.pos.x, y, p.pos.z), p.rot, p.scl)
    }

    /** The bounds of a mesh in the world, as x0, y0, z0, x1, y1, z1. */
    internal fun boxOf(x: CgiXform, m: CgiMesh): FloatArray {
        val out = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (c in 0..7) {
            val p = x.point(CgiVec(
                if (c and 1 == 0) m.min.x else m.max.x,
                if (c and 2 == 0) m.min.y else m.max.y,
                if (c and 4 == 0) m.min.z else m.max.z
            ))
            out[0] = minOf(out[0], p.x); out[1] = minOf(out[1], p.y); out[2] = minOf(out[2], p.z)
            out[3] = maxOf(out[3], p.x); out[4] = maxOf(out[4], p.y); out[5] = maxOf(out[5], p.z)
        }
        return out
    }

    fun world(o: CgiObj, f: Float, depth: Int = 0): CgiXform {
        val local = CgiXform.of(posed(o, f, depth))
        val group = if (o.parent != 0) byId(o.parent) else null
        return if (group == null) local else CgiXform.of(group.pose(f)).then(local)
    }

    fun copy(): CgiScene {
        val s = CgiScene()
        objects.forEach { s.objects.add(it.copy()) }
        s.camBase = camBase
        s.camKeys = camKeys
        s.fov = fov
        s.lightYaw = lightYaw
        s.lightPitch = lightPitch
        s.sunColor = sunColor
        s.sunPower = sunPower
        s.ambient = ambient
        s.shadows = shadows
        s.lights = lights
        s.world = world
        s.adjust = adjust
        s.mask = mask
        s.render = render
        s.audio = audio
        s.fps = fps
        s.durSec = durSec
        s.loop = loop
        s.nextId = nextId
        return s
    }
}

/** A 3x3 matrix plus a move: v' = m * v + t. Rotation is applied about X, then Y, then Z. */
internal class CgiXform(val m: FloatArray, val t: CgiVec) {
    fun point(v: CgiVec) = CgiVec(
        m[0] * v.x + m[1] * v.y + m[2] * v.z + t.x,
        m[3] * v.x + m[4] * v.y + m[5] * v.z + t.y,
        m[6] * v.x + m[7] * v.y + m[8] * v.z + t.z
    )

    fun vector(v: CgiVec) = CgiVec(
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z
    )

    /** this(child(v)) */
    fun then(c: CgiXform): CgiXform {
        val r = FloatArray(9)
        for (i in 0..2) for (j in 0..2) {
            r[i * 3 + j] = m[i * 3] * c.m[j] + m[i * 3 + 1] * c.m[3 + j] + m[i * 3 + 2] * c.m[6 + j]
        }
        return CgiXform(r, point(c.t))
    }

    /** Turns a world direction back into the object's own space. Null for a flattened (zero scale) object. */
    fun inverseVector(v: CgiVec): CgiVec? {
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (kotlin.math.abs(det) < 1e-9f) return null
        val k = 1f / det
        return CgiVec(
            k * ((e * i - f * h) * v.x + (c * h - b * i) * v.y + (b * f - c * e) * v.z),
            k * ((f * g - d * i) * v.x + (a * i - c * g) * v.y + (c * d - a * f) * v.z),
            k * ((d * h - e * g) * v.x + (b * g - a * h) * v.y + (a * e - b * d) * v.z)
        )
    }

    companion object {
        private const val RAD = 0.017453292f

        fun of(p: CgiPose): CgiXform {
            val cx = cos(p.rot.x * RAD); val sx = sin(p.rot.x * RAD)
            val cy = cos(p.rot.y * RAD); val sy = sin(p.rot.y * RAD)
            val cz = cos(p.rot.z * RAD); val sz = sin(p.rot.z * RAD)
            // Rz * Ry * Rx, then scale
            val r00 = cz * cy
            val r01 = cz * sy * sx - sz * cx
            val r02 = cz * sy * cx + sz * sx
            val r10 = sz * cy
            val r11 = sz * sy * sx + cz * cx
            val r12 = sz * sy * cx - cz * sx
            val r20 = -sy
            val r21 = cy * sx
            val r22 = cy * cx
            val s = p.scl
            return CgiXform(
                floatArrayOf(r00 * s.x, r01 * s.y, r02 * s.z, r10 * s.x, r11 * s.y, r12 * s.z, r20 * s.x, r21 * s.y, r22 * s.z),
                p.pos
            )
        }

        /** Euler angles (degrees) of a pure rotation matrix, in the same X-Y-Z order as [of]. */
        fun eulerOf(m: FloatArray): CgiVec {
            val y = asin((-m[6]).coerceIn(-1f, 1f))
            val x: Float
            val z: Float
            if (kotlin.math.abs(m[6]) < 0.9999f) {
                x = atan2(m[7], m[8])
                z = atan2(m[3], m[0])
            } else {
                x = atan2(-m[5], m[4])
                z = 0f
            }
            return CgiVec(x / RAD, y / RAD, z / RAD)
        }
    }
}
