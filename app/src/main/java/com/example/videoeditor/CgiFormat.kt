package com.example.videoeditor

import org.json.JSONArray
import org.json.JSONObject

/**
 * The CGI save format. Version 2 adds fields; every new field is optional on reading,
 * so version 1 projects (from the earlier CGI studio) still open unchanged.
 */
internal object CgiFormat {
    fun sceneJson(s: CgiScene, title: String): JSONObject = JSONObject()
        .put("version", 2)
        .put("lightItems", true)
        .put("title", title)
        .put("objects", JSONArray().apply { for (o in s.objects) put(objectJson(o)) })
        .put("camBase", poseJson(s.camBase))
        .put("camKeys", keysJson(s.camKeys))
        .put("fov", s.fov.toDouble())
        .put("lightYaw", s.lightYaw.toDouble())
        .put("lightPitch", s.lightPitch.toDouble())
        .put("sunColor", s.sunColor)
        .put("sunPower", s.sunPower.toDouble())
        .put("ambient", s.ambient.toDouble())
        .put("shadows", s.shadows)
        .put("lights", JSONArray().apply {
            for (l in s.lights) put(
                JSONObject().put("id", l.id).put("color", l.color)
                    .put("intensity", l.intensity.toDouble()).put("pos", vecJson(l.pos))
            )
        })
        .put("world", JSONObject().apply {
            val w = s.world
            put("skyTop", w.skyTop); put("skyBottom", w.skyBottom)
            put("fog", w.fog.toDouble()); put("fogColor", w.fogColor)
            put("glow", w.glow.toDouble()); put("petals", w.petals.toDouble())
            put("snow", w.snow.toDouble()); put("stars", w.stars.toDouble())
            put("rain", w.rain.toDouble()); put("leaves", w.leaves.toDouble())
            put("vignette", w.vignette.toDouble())
            put("wind", w.wind.toDouble()); put("windAngle", w.windAngle.toDouble())
        })
        .put("adjust", JSONObject().apply {
            put("brightness", s.adjust.brightness.toDouble()); put("contrast", s.adjust.contrast.toDouble())
            put("saturation", s.adjust.saturation.toDouble()); put("warmth", s.adjust.warmth.toDouble())
        })
        .put("mask", JSONObject().put("shape", s.mask.shape.name).put("size", s.mask.size.toDouble()).put("feather", s.mask.feather.toDouble()))
        .put("render", JSONObject().put("shortSide", s.render.shortSide).put("aspect", s.render.aspect)
            .put("fps", s.render.fps).put("fine", s.render.fine).put("format", s.render.format.name))
        .apply {
            s.audio?.let { a ->
                put("audio", JSONObject().put("file", a.file).put("title", a.title).put("offsetMs", a.offsetMs)
                    .put("volume", a.volume.toDouble()).put("muted", a.muted))
            }
        }
        .put("fps", s.fps)
        .put("durSec", s.durSec)
        .put("loop", s.loop)
        .put("nextId", s.nextId)

    private fun objectJson(o: CgiObj): JSONObject {
        val j = JSONObject()
            .put("id", o.id)
            .put("name", o.name)
            .put("kind", o.kind.name)
            .put("color", o.color)
            .put("metallic", o.material.metallic.toDouble())
            .put("gloss", o.material.gloss.toDouble())
            .put("glow", o.material.glow.toDouble())
            .put("emit", o.material.emit.toDouble())
            .put("base", poseJson(o.base))
            .put("keys", keysJson(o.keys))
            .put("visible", o.visible)
            .put("locked", o.locked)
            .put("opacity", o.opacity.toDouble())
            .put("blend", o.blend.name)
            .put("parent", o.parent)
            .put("open", o.open)
            .put("gravity", o.gravity)
            .put("drop", o.dropFrame)
            .put("wind", o.windAmount.toDouble())
            .put("water", o.water)
        // A gallery texture is kept with the project, a ready one is always there
        o.texture?.let { key ->
            j.put("texture", key)
            if (key.startsWith("u")) CgiSurface.textureBase(key)?.let { j.put("textureData", CgiSurface.packBase(it)) }
        }
        o.edits?.offsets?.let { off ->
            val sparse = JSONArray()
            for (v in 0 until off.size / 3) {
                val x = off[v * 3]; val y = off[v * 3 + 1]; val z = off[v * 3 + 2]
                if (x != 0f || y != 0f || z != 0f) sparse.put(v).put(x.toDouble()).put(y.toDouble()).put(z.toDouble())
            }
            j.put("sculptSize", off.size / 3).put("sculpt", sparse)
        }
        o.edits?.paint?.let { paint ->
            val sparse = JSONArray()
            for (v in paint.indices) if (paint[v] != 0) sparse.put(v).put(paint[v])
            j.put("paintSize", paint.size).put("paint", sparse)
        }
        o.custom?.let { m ->
            j.put("custom", JSONObject().apply {
                put("pos", JSONArray().apply { for (v in m.pos) put(v.toDouble()) })
                put("tri", JSONArray().apply { for (v in m.tri) put(v) })
                put("part", JSONArray().apply { for (v in m.part) put(v) })
                put("smooth", JSONArray().apply { for (v in m.smooth) put(v) })
                put("twoSided", m.twoSided)
            })
        }
        return j
    }

    fun keysJson(keys: List<CgiKey>): JSONArray = JSONArray().apply {
        for (k in keys) put(JSONObject().put("frame", k.frame).put("pose", poseJson(k.pose)).put("ease", k.ease.name))
    }

    private fun vecJson(v: CgiVec): JSONArray = JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.z.toDouble())

    private fun poseJson(p: CgiPose): JSONObject = JSONObject()
        .put("pos", vecJson(p.pos)).put("rot", vecJson(p.rot)).put("scl", vecJson(p.scl))

    private fun vecFrom(a: JSONArray): CgiVec = CgiVec(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

    private fun poseFrom(o: JSONObject): CgiPose =
        CgiPose(vecFrom(o.getJSONArray("pos")), vecFrom(o.getJSONArray("rot")), vecFrom(o.getJSONArray("scl")))

    private fun keysFrom(a: JSONArray): List<CgiKey> = (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        CgiKey(o.getInt("frame"), poseFrom(o.getJSONObject("pose")), enumOr(o.optString("ease"), CgiEase.SMOOTH))
    }.sortedBy { it.frame }

    private inline fun <reified T : Enum<T>> enumOr(name: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    private fun JSONObject.f(name: String, fallback: Float): Float = optDouble(name, fallback.toDouble()).toFloat()

    /** Null for an item of a kind the app no longer has. */
    private fun objectFrom(o: JSONObject): CgiObj? {
        val obj = CgiObj(
            o.getInt("id"),
            o.getString("name"),
            CgiKind.values().firstOrNull { it.name == o.getString("kind") } ?: return null,
            CgiMaterial(o.getInt("color"), o.f("metallic", 0f), o.f("gloss", 0.2f), o.f("glow", 0f), o.f("emit", 0f)),
            poseFrom(o.getJSONObject("base")),
            keysFrom(o.getJSONArray("keys"))
        )
        obj.visible = o.optBoolean("visible", true)
        obj.locked = o.optBoolean("locked", false)
        obj.opacity = o.f("opacity", 1f).coerceIn(0f, 1f)
        obj.blend = enumOr(o.optString("blend"), CgiBlend.NORMAL)
        obj.parent = o.optInt("parent", 0)
        obj.open = o.optBoolean("open", true)
        obj.gravity = o.optBoolean("gravity", false)
        obj.dropFrame = o.optInt("drop", 0)
        obj.windAmount = o.f("wind", 1f).coerceIn(0f, 1f)
        obj.water = o.optBoolean("water", false)
        val sculptSize = o.optInt("sculptSize", 0)
        val paintSize = o.optInt("paintSize", 0)
        var offsets: FloatArray? = null
        var paint: IntArray? = null
        if (sculptSize in 1..MAX_VERTS) {
            val a = o.getJSONArray("sculpt")
            offsets = FloatArray(sculptSize * 3)
            var i = 0
            while (i + 3 < a.length()) {
                val v = a.getInt(i)
                if (v in 0 until sculptSize) for (k in 0..2) offsets[v * 3 + k] = a.getDouble(i + 1 + k).toFloat()
                i += 4
            }
        }
        if (paintSize in 1..MAX_VERTS) {
            val a = o.getJSONArray("paint")
            paint = IntArray(paintSize)
            var i = 0
            while (i + 1 < a.length()) {
                val v = a.getInt(i)
                if (v in 0 until paintSize) paint[v] = a.getInt(i + 1)
                i += 2
            }
        }
        if (offsets != null || paint != null) obj.edits = CgiEdits(offsets, paint)
        o.optJSONObject("custom")?.let { c -> customFrom(c)?.let { obj.custom = it } }
        o.optString("texture", "").takeIf { it.isNotEmpty() }?.let { key ->
            obj.texture = key
            // A project that holds no picture for its gallery texture shows the item's own look
            if (key.startsWith("u")) o.optString("textureData", "").takeIf { it.isNotEmpty() }?.let { text ->
                CgiSurface.unpackBase(text)?.let { CgiSurface.putTexture(key, it) }
            }
        }
        return obj
    }

    /** A cut-out shape from a project file. Anything that does not add up is skipped, so the project still opens. */
    private fun customFrom(c: JSONObject): CgiMesh? {
        val p = c.optJSONArray("pos") ?: return null
        val t = c.optJSONArray("tri") ?: return null
        val pt = c.optJSONArray("part") ?: return null
        val sm = c.optJSONArray("smooth") ?: return null
        val n = p.length() / 3
        if (n == 0 || n > MAX_VERTS || p.length() % 3 != 0 || t.length() % 3 != 0) return null
        val tris = t.length() / 3
        if (pt.length() != tris || sm.length() != tris) return null
        val tri = IntArray(t.length()) { t.getInt(it) }
        if (tri.any { it < 0 || it >= n }) return null
        return CgiMesh(
            FloatArray(p.length()) { p.getDouble(it).toFloat() },
            tri,
            IntArray(tris) { pt.getInt(it) },
            BooleanArray(tris) { sm.getBoolean(it) },
            c.optBoolean("twoSided", false)
        )
    }

    private const val MAX_VERTS = 20000

    /** Throws when the text is not a project, so the caller can keep the file untouched. */
    fun parseProject(text: String): Pair<CgiScene, String> {
        val j = JSONObject(text)
        val s = CgiScene()
        val objs = j.getJSONArray("objects")
        for (i in 0 until objs.length()) objectFrom(objs.getJSONObject(i))?.let { s.objects.add(it) }
        // A group link to something that is not a group is dropped rather than hiding the object
        for (o in s.objects) if (o.parent != 0 && (o.kind == CgiKind.GROUP || s.byId(o.parent)?.kind != CgiKind.GROUP)) o.parent = 0
        // Sculpt and paint data saved on the coarser mesh is padded with zeros, so each point keeps its data
        for (o in s.objects) {
            val e = o.edits ?: continue
            val n = CgiGeom.editMesh(o).vertexCount
            o.edits = CgiEdits(e.offsets?.let { if (it.size < n * 3) it.copyOf(n * 3) else it }, e.paint?.let { if (it.size < n) it.copyOf(n) else it })
        }
        s.camBase = poseFrom(j.getJSONObject("camBase"))
        s.camKeys = keysFrom(j.getJSONArray("camKeys"))
        s.fov = j.f("fov", 49f).coerceIn(15f, 110f)
        s.lightYaw = j.getDouble("lightYaw").toFloat()
        s.lightPitch = j.getDouble("lightPitch").toFloat()
        s.sunColor = j.optInt("sunColor", -1)
        s.sunPower = j.f("sunPower", 0.62f)
        s.ambient = j.f("ambient", 0.38f)
        s.shadows = j.optBoolean("shadows", false)
        j.optJSONArray("lights")?.let { a ->
            s.lights = (0 until a.length()).map { i ->
                val l = a.getJSONObject(i)
                CgiLight(l.getInt("id"), l.getInt("color"), l.f("intensity", 1f), vecFrom(l.getJSONArray("pos")))
            }
        }
        j.optJSONObject("world")?.let { w ->
            val d = CgiWorld()
            s.world = CgiWorld(
                w.optInt("skyTop", d.skyTop), w.optInt("skyBottom", d.skyBottom), w.f("fog", d.fog),
                w.optInt("fogColor", d.fogColor), w.f("glow", d.glow), w.f("petals", d.petals),
                w.f("snow", d.snow), w.f("stars", d.stars), w.f("vignette", d.vignette),
                rain = w.f("rain", d.rain), leaves = w.f("leaves", d.leaves),
                wind = w.f("wind", d.wind), windAngle = w.f("windAngle", d.windAngle)
            )
        }
        j.optJSONObject("adjust")?.let { a ->
            s.adjust = CgiAdjust(a.f("brightness", 0f), a.f("contrast", 0f), a.f("saturation", 0f), a.f("warmth", 0f))
        }
        j.optJSONObject("mask")?.let { m ->
            s.mask = CgiMask(enumOr(m.optString("shape"), CgiMaskShape.NONE), m.f("size", 0.85f), m.f("feather", 0.15f))
        }
        j.optJSONObject("render")?.let { r ->
            s.render = CgiRenderSettings(
                r.optInt("shortSide", 720).coerceIn(240, 1080), r.optInt("aspect", 0).coerceIn(0, 2),
                r.optInt("fps", 30).coerceIn(1, 60), r.optBoolean("fine", true),
                enumOr(r.optString("format"), CgiFormatType.MP4)
            )
        }
        j.optJSONObject("audio")?.let { a ->
            s.audio = CgiAudio(a.getString("file"), a.optString("title", a.getString("file")), a.optLong("offsetMs", 0L),
                a.f("volume", 1f), a.optBoolean("muted", false))
        }
        s.fps = j.optInt("fps", 30).coerceIn(1, 60)
        s.durSec = j.optInt("durSec", 5).coerceIn(1, 120)
        s.loop = j.optBoolean("loop", true)
        // A new object must never reuse an id that is already in the file
        val maxId = maxOf(s.objects.maxOfOrNull { it.id } ?: 0, s.lights.maxOfOrNull { it.id } ?: 0)
        s.nextId = maxOf(j.getInt("nextId"), maxId + 1)
        // Files from before the lights were items get them now; newer files already have them
        if (!j.optBoolean("lightItems", false)) s.migrateLights()
        return s to j.optString("title", "پروژه سه‌بعدی")
    }
}
