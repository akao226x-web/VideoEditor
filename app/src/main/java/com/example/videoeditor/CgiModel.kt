package com.example.videoeditor

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.*

// The CGI scene model and its save format. Kept apart from the screen so it can be tested without Android.

internal data class CgiVec(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: CgiVec) = CgiVec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: CgiVec) = CgiVec(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = CgiVec(x * k, y * k, z * k)
    fun dot(o: CgiVec): Float = x * o.x + y * o.y + z * o.z
    fun cross(o: CgiVec) = CgiVec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun norm(): CgiVec {
        val l = sqrt(dot(this))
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
    }
}

/** A position, Euler rotation in degrees, and scale. A camera pose is (yaw, pitch, distance) and a target. */
internal data class CgiPose(val pos: CgiVec, val rot: CgiVec, val scl: CgiVec) {
    fun lerp(o: CgiPose, t: Float) = CgiPose(pos.mix(o.pos, t), rot.mix(o.rot, t), scl.mix(o.scl, t))

    companion object {
        /** Value at frame f: held before the first key and after the last, eased in between. */
        fun sample(keys: List<CgiKey>, base: CgiPose, f: Int): CgiPose {
            if (keys.isEmpty()) return base
            if (f <= keys.first().frame) return keys.first().pose
            if (f >= keys.last().frame) return keys.last().pose
            for (i in 0 until keys.size - 1) {
                val a = keys[i]
                val b = keys[i + 1]
                if (f in a.frame..b.frame) {
                    val t = (f - a.frame).toFloat() / max(1, b.frame - a.frame)
                    val e = t * t * (3f - 2f * t)
                    return a.pose.lerp(b.pose, e)
                }
            }
            return keys.last().pose
        }
    }
}

internal data class CgiKey(val frame: Int, val pose: CgiPose)

internal enum class CgiKind { CUBE, SPHERE, PYRAMID, PLANE }

internal class CgiObj(
    val id: Int,
    var name: String,
    val kind: CgiKind,
    var color: Int,
    var base: CgiPose,
    var keys: List<CgiKey>
) {
    var visible = true
    var locked = false
    fun pose(f: Int): CgiPose = CgiPose.sample(keys, base, f)
    fun copy(): CgiObj = CgiObj(id, name, kind, color, base, keys).also {
        it.visible = visible
        it.locked = locked
    }
}

/** The whole scene. Lists are replaced, never edited in place, so a copy is cheap and safe. */
internal class CgiScene {
    val objects = ArrayList<CgiObj>()
    var camBase = CgiPose(CgiVec(0.6f, 0.45f, 9f), CgiVec(0f, 0.5f, 0f), CgiVec.ONE)
    var camKeys: List<CgiKey> = emptyList()
    var lightYaw = 0.8f
    var lightPitch = 0.9f
    var nextId = 1

    fun copy(): CgiScene {
        val s = CgiScene()
        objects.forEach { s.objects.add(it.copy()) }
        s.camBase = camBase
        s.camKeys = camKeys
        s.lightYaw = lightYaw
        s.lightPitch = lightPitch
        s.nextId = nextId
        return s
    }
}

internal object CgiFormat {
    internal fun sceneJson(s: CgiScene, title: String): JSONObject = JSONObject()
        .put("version", 1)
        .put("title", title)
        .put("objects", JSONArray().apply {
            for (o in s.objects) put(
                JSONObject()
                    .put("id", o.id)
                    .put("name", o.name)
                    .put("kind", o.kind.name)
                    .put("color", o.color)
                    .put("base", poseJson(o.base))
                    .put("keys", keysJson(o.keys))
                    .put("visible", o.visible)
                    .put("locked", o.locked)
            )
        })
        .put("camBase", poseJson(s.camBase))
        .put("camKeys", keysJson(s.camKeys))
        .put("lightYaw", s.lightYaw.toDouble())
        .put("lightPitch", s.lightPitch.toDouble())
        .put("nextId", s.nextId)

    internal fun keysJson(keys: List<CgiKey>): JSONArray = JSONArray().apply {
        for (k in keys) put(JSONObject().put("frame", k.frame).put("pose", poseJson(k.pose)))
    }

    internal fun vecJson(v: CgiVec): JSONArray = JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.z.toDouble())

    internal fun poseJson(p: CgiPose): JSONObject = JSONObject()
        .put("pos", vecJson(p.pos)).put("rot", vecJson(p.rot)).put("scl", vecJson(p.scl))

    internal fun vecFrom(a: JSONArray): CgiVec = CgiVec(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

    internal fun poseFrom(o: JSONObject): CgiPose =
        CgiPose(vecFrom(o.getJSONArray("pos")), vecFrom(o.getJSONArray("rot")), vecFrom(o.getJSONArray("scl")))

    internal fun keysFrom(a: JSONArray): List<CgiKey> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        CgiKey(o.getInt("frame"), poseFrom(o.getJSONObject("pose")))
    }

    /** Throws when the text is not a project, so the caller can keep the file untouched. */
    internal fun parseProject(text: String): Pair<CgiScene, String> {
        val j = JSONObject(text)
        val s = CgiScene()
        val objs = j.getJSONArray("objects")
        for (i in 0 until objs.length()) {
            val o = objs.getJSONObject(i)
            val obj = CgiObj(
                o.getInt("id"),
                o.getString("name"),
                CgiKind.valueOf(o.getString("kind")),
                o.getInt("color"),
                poseFrom(o.getJSONObject("base")),
                keysFrom(o.getJSONArray("keys"))
            )
            obj.visible = o.optBoolean("visible", true)
            obj.locked = o.optBoolean("locked", false)
            s.objects.add(obj)
        }
        s.camBase = poseFrom(j.getJSONObject("camBase"))
        s.camKeys = keysFrom(j.getJSONArray("camKeys"))
        s.lightYaw = j.getDouble("lightYaw").toFloat()
        s.lightPitch = j.getDouble("lightPitch").toFloat()
        // A new object must never reuse an id that is already in the file
        s.nextId = maxOf(j.getInt("nextId"), (s.objects.maxOfOrNull { it.id } ?: 0) + 1)
        return s to j.optString("title", "پروژه سه‌بعدی")
    }

}
