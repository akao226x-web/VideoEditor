package com.example.videoeditor

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class ProjectInfo(val id: String, val name: String, val modified: Long, val category: String = "")

/** Keeps every project, so none is lost when the app closes. */
object Store {
    private fun prefs(context: Context) = context.getSharedPreferences("project", Context.MODE_PRIVATE)

    private fun migrate(context: Context) {
        val p = prefs(context)
        if (p.contains("index") || !p.contains("json")) return
        val text = p.getString("json", null)
        val index = JSONArray()
        // The single project of older versions becomes the first entry of the list
        if (text != null && parse(text).clips.isNotEmpty()) {
            index.put(JSONObject().put("id", "first").put("name", "پروژه قبلی").put("modified", System.currentTimeMillis()))
            p.edit().putString("json_first", text).putLong("position_first", p.getLong("position", 0)).apply()
        }
        p.edit().putString("index", index.toString()).remove("json").apply()
    }

    fun list(context: Context): List<ProjectInfo> {
        migrate(context)
        val array = runCatching { JSONArray(prefs(context).getString("index", "[]")) }.getOrDefault(JSONArray())
        return (0 until array.length()).map {
            val o = array.getJSONObject(it)
            ProjectInfo(o.getString("id"), o.getString("name"), o.getLong("modified"), o.optString("category", ""))
        }.sortedByDescending { it.modified }
    }

    private fun writeIndex(context: Context, items: List<ProjectInfo>) {
        val array = JSONArray()
        items.forEach { array.put(JSONObject().put("id", it.id).put("name", it.name).put("modified", it.modified).put("category", it.category)) }
        prefs(context).edit().putString("index", array.toString()).apply()
    }

    /** Starts a new empty project and makes it the one being edited. */
    fun create(context: Context): String {
        val items = list(context)
        val number = prefs(context).getInt("counter", 0) + 1
        val id = "p" + System.currentTimeMillis()
        writeIndex(context, items + ProjectInfo(id, "پروژه $number", System.currentTimeMillis()))
        prefs(context).edit().putInt("counter", number).putString("current", id).apply()
        return id
    }

    fun setCategory(context: Context, id: String, category: String) {
        writeIndex(context, list(context).map { if (it.id == id) it.copy(category = category) else it })
    }

    fun open(context: Context, id: String) {
        prefs(context).edit().putString("current", id).apply()
    }

    fun delete(context: Context, id: String) {
        writeIndex(context, list(context).filter { it.id != id })
        val edit = prefs(context).edit().remove("json_$id").remove("position_$id")
        if (prefs(context).getString("current", null) == id) edit.remove("current")
        edit.apply()
    }

    /** No project is being edited. */
    fun close(context: Context) {
        prefs(context).edit().remove("current").apply()
    }

    fun currentId(context: Context): String? = prefs(context).getString("current", null)

    fun loadById(context: Context, id: String): Project =
        prefs(context).getString("json_$id", null)?.let { parse(it) } ?: Project()

    fun loadAll(context: Context): List<Project> = list(context).map { loadById(context, it.id) }

    /** Every project, or null when one of them cannot be read: then nothing is known about the files it uses. */
    fun loadAllOrNull(context: Context): List<Project>? = list(context).map { info ->
        val text = prefs(context).getString("json_${info.id}", null)
        if (text == null) Project() else parseOrNull(text) ?: return null
    }

    fun savePosition(context: Context, position: Long) {
        val id = currentId(context) ?: return
        prefs(context).edit().putLong("position_$id", position).apply()
    }

    fun loadPosition(context: Context): Long {
        val id = currentId(context) ?: return 0
        return prefs(context).getLong("position_$id", 0)
    }

    private fun key(k: Keyframe) = JSONArray()
        .put(k.timeMs).put(k.zoom.toDouble()).put(k.x.toDouble()).put(k.y.toDouble()).put(k.angle.toDouble())
        .put(k.ease.x1.toDouble()).put(k.ease.y1.toDouble()).put(k.ease.x2.toDouble()).put(k.ease.y2.toDouble())
        .put(if (k.ease.hold) 1 else 0).put(k.alpha.toDouble())
        .put(k.stretchX.toDouble()).put(k.stretchY.toDouble()).put(k.skew.toDouble())

    /** Keys saved before the speed curves existed have none: their movement held until the next key. */
    private fun key(a: JSONArray, old: Ease = Ease.LINEAR) = Keyframe(
        a.getLong(0), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(),
        a.getDouble(3).toFloat(), a.getDouble(4).toFloat(),
        if (a.length() >= 10) Ease(
            a.getDouble(5).toFloat(), a.getDouble(6).toFloat(), a.getDouble(7).toFloat(), a.getDouble(8).toFloat(),
            a.getInt(9) == 1
        ) else old,
        if (a.length() >= 11) a.getDouble(10).toFloat() else 1f,
        if (a.length() >= 14) a.getDouble(11).toFloat() else 1f,
        if (a.length() >= 14) a.getDouble(12).toFloat() else 1f,
        if (a.length() >= 14) a.getDouble(13).toFloat() else 0f
    )

    private fun metaJson(m: Meta) = JSONObject().put("name", m.name).put("color", m.color)
        .put("locked", m.locked).put("hidden", m.hidden).put("group", m.group).put("lane", m.lane)

    private fun meta(o: JSONObject): Meta = o.optJSONObject("meta")?.let {
        Meta(it.optString("name", ""), it.optInt("color"), it.optBoolean("locked"), it.optBoolean("hidden"), it.optLong("group"), it.optInt("lane", -1))
    } ?: Meta()

    private fun <T> list(items: List<T>, write: (T) -> JSONObject) =
        JSONArray().apply { items.forEach { put(write(it)) } }

    private fun <T> read(json: JSONObject, name: String, make: (JSONObject) -> T): List<T> {
        val array = json.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).map { make(array.getJSONObject(it)) }
    }

    private fun JSONObject.float(name: String) = getDouble(name).toFloat()

    private fun keys(list: List<Keyframe>) = JSONArray().apply { list.forEach { put(key(it)) } }

    private fun keys(o: JSONObject, name: String = "keys", old: Ease = Ease.LINEAR): List<Keyframe> {
        val array = o.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).map { key(array.getJSONArray(it), old) }
    }

    private val tickets = java.util.concurrent.atomic.AtomicLong()
    private val written = HashMap<String, Long>()

    /** Numbers the states of a project in the order they were taken, so an older one never replaces a newer one. */
    fun ticket(): Long = tickets.incrementAndGet()

    /**
     * id and ticket are taken at the moment the project state is, which matters when the writing happens later
     * on another thread: by then a different project may be open.
     */
    fun save(context: Context, project: Project, id: String? = currentId(context), ticket: Long = ticket()) {
        if (id == null) return
        val clips = list(project.clips) { c ->
            JSONObject().put("uri", c.uri.toString()).put("duration", c.sourceDurationMs)
                .put("width", c.width).put("height", c.height)
                .put("start", c.startMs).put("end", c.endMs)
                .put("speed", c.speed.toDouble()).put("volume", c.volume.toDouble())
                .put("rotation", c.rotation).put("gray", c.gray)
                .put("keys", JSONArray().apply { c.keyframes.forEach { put(key(it)) } })
                .put("base", key(c.base)).put("transition", c.transition)
                .put("swipeMs", c.transitionMs).put("swipePower", c.transitionPower.toDouble())
                .put("swipeAmount", c.transitionAmount.toDouble()).put("swipeDir", c.transitionDir)
                .put("volKeys", keys(c.volumeKeys))
                .put("cutout", cutoutJson(c.cutout))
                .put("chroma", chromaJson(c.chroma))
                .put("photo", c.photo).put("adjust", adjustJson(c.adjust)).put("velocity", c.velocity)
        }
        val sounds = list(project.sounds) {
            JSONObject().put("id", it.id).put("uri", it.uri.toString()).put("limit", it.limitMs)
                .put("at", it.atMs).put("end", it.endMs).put("from", it.fromMs)
                .put("volume", it.volume.toDouble()).put("keys", keys(it.keys)).put("meta", metaJson(it.meta))
                .put("fadeIn", it.fadeInMs).put("fadeOut", it.fadeOutMs).put("beats", JSONArray(it.beats))
        }
        val texts = list(project.texts) {
            JSONObject().put("id", it.id).put("content", it.content).put("at", it.atMs).put("end", it.endMs)
                .put("color", it.color).put("background", it.background)
                .put("x", it.x.toDouble()).put("y", it.y.toDouble())
                .put("size", it.size.toDouble()).put("font", it.font)
                .put("stroke", it.stroke).put("glow", it.glow).put("in", it.animIn).put("out", it.animOut)
                .put("from", it.fromMs).put("keys", keys(it.keys))
                .put("inMs", it.inMs).put("inPower", it.inPower.toDouble())
                .put("outMs", it.outMs).put("outPower", it.outPower.toDouble())
                .put("motion", it.motion).put("motionPower", it.motionPower.toDouble())
                .put("motionSpeed", it.motionSpeed.toDouble())
                .put("strokeWidth", it.strokeWidth.toDouble()).put("shadow", it.shadow)
                .put("shadowBlur", it.shadowBlur.toDouble()).put("shadowX", it.shadowX.toDouble())
                .put("shadowY", it.shadowY.toDouble()).put("bgPadding", it.bgPadding.toDouble())
                .put("bgRadius", it.bgRadius.toDouble())
                .put("follow", keys(it.follow)).put("followDx", it.followDx.toDouble())
                .put("followDy", it.followDy.toDouble()).put("meta", metaJson(it.meta)).put("style", it.style)
                .put("weight", it.weight).put("lineGap", it.lineGap.toDouble()).put("align", it.align)
        }
        val overlays = list(project.overlays) {
            JSONObject().put("id", it.id).put("uri", it.uri.toString()).put("video", it.isVideo)
                .put("sound", it.hasSound).put("width", it.width).put("height", it.height)
                .put("limit", it.limitMs).put("at", it.atMs).put("end", it.endMs).put("from", it.fromMs)
                .put("x", it.x.toDouble()).put("y", it.y.toDouble())
                .put("scale", it.scale.toDouble()).put("volume", it.volume.toDouble()).put("keys", keys(it.keys))
                .put("volKeys", keys(it.volumeKeys))
                .put("follow", keys(it.follow)).put("followDx", it.followDx.toDouble())
                .put("followDy", it.followDy.toDouble()).put("meta", metaJson(it.meta))
                .put("chroma", chromaJson(it.chroma))
                .put("speed", it.speed.toDouble()).put("velocity", it.velocity).put("cutout", cutoutJson(it.cutout))
                .put("adjust", adjustJson(it.adjust))
        }
        val effects = list(project.effects) {
            JSONObject().put("id", it.id).put("kind", it.kind).put("at", it.atMs).put("end", it.endMs)
                .put("intensity", it.intensity.toDouble()).put("speed", it.speed.toDouble()).put("from", it.fromMs)
                .put("keys", keys(it.keys)).put("meta", metaJson(it.meta)).put("option", it.option).put("psize", it.size.toDouble())
        }
        val json = JSONObject().put("effects", effects).put("aspect", project.aspect).put("fill", project.fill).put("clips", clips).put("sounds", sounds)
            .put("texts", texts).put("overlays", overlays).put("masks", MaskStore.toJson(project.masks)).put("camera", keys(project.camera))
        synchronized(written) {
            if (ticket < (written[id] ?: 0L)) return
            // A project that could not be read opens empty: that emptiness must not be written over it
            val old = prefs(context).getString("json_$id", null)
            if (project == Project() && old != null && parseOrNull(old) == null) return
            written[id] = ticket
            prefs(context).edit().putString("json_$id", json.toString()).apply()
            writeIndex(context, list(context).map { if (it.id == id) it.copy(modified = System.currentTimeMillis()) else it })
        }
    }

    private fun adjustJson(a: Adjust?): Any = a?.let {
        JSONObject().put("b", it.brightness.toDouble()).put("c", it.contrast.toDouble()).put("s", it.saturation.toDouble())
            .put("w", it.warmth.toDouble()).put("t", it.tint.toDouble()).put("f", it.fade.toDouble())
            .put("h", it.hue.toDouble()).put("e", it.exposure.toDouble())
    } ?: JSONObject.NULL

    private fun adjustOf(o: JSONObject?): Adjust? = o?.let {
        Adjust(
            it.optDouble("b").toFloat(), it.optDouble("c").toFloat(), it.optDouble("s").toFloat(), it.optDouble("w").toFloat(),
            it.optDouble("t").toFloat(), it.optDouble("f").toFloat(), it.optDouble("h").toFloat(), it.optDouble("e").toFloat()
        )
    }

    private fun cutoutJson(cut: Cutout?): Any = cut?.let {
        JSONObject().put("color", it.color).put("points", JSONArray(it.points.map { p -> p.toDouble() }))
            .put("track", keys(it.track)).put("maskId", it.maskId ?: JSONObject.NULL)
            .put("maskFrom", it.maskFrom).put("maskTo", it.maskTo)
    } ?: JSONObject.NULL

    private fun cutoutOf(c: JSONObject?): Cutout? = c?.let {
        val pts = it.getJSONArray("points")
        Cutout((0 until pts.length()).map { i -> pts.getDouble(i).toFloat() }, it.getInt("color"), keys(it, "track"),
            it.optString("maskId").takeIf { id -> id.isNotEmpty() && id != "null" }, it.optLong("maskFrom"), it.optLong("maskTo"))
    }

    private fun chromaJson(c: Chroma?): Any = c?.let {
        JSONObject().put("color", it.color).put("tol", it.tolerance.toDouble()).put("soft", it.softness.toDouble())
            .put("bg", it.background?.toString() ?: "")
    } ?: JSONObject.NULL

    private fun chromaOf(o: JSONObject?): Chroma? = o?.let {
        Chroma(it.getInt("color"), it.optDouble("tol", 0.4).toFloat(), it.optDouble("soft", 0.3).toFloat(),
            it.optString("bg").takeIf { s -> s.isNotEmpty() }?.let { s -> Uri.parse(s) })
    }

    private fun parse(text: String): Project = parseOrNull(text) ?: Project()

    private fun parseOrNull(text: String): Project? = runCatching {
        val json = JSONObject(text)
        val clips = read(json, "clips") { o ->
            val keys = o.getJSONArray("keys")
            Clip(
                Uri.parse(o.getString("uri")), o.getLong("duration"), o.getInt("width"), o.getInt("height"),
                o.getLong("start"), o.getLong("end"), o.float("speed"), o.float("volume"),
                o.getInt("rotation"), o.getBoolean("gray"),
                (0 until keys.length()).map { key(keys.getJSONArray(it), Ease.HOLD) },
                key(o.getJSONArray("base")), o.optInt("transition"),
                o.optInt("swipeMs", 300), o.optDouble("swipePower", 0.35).toFloat(), o.optInt("velocity"), keys(o, "volKeys"),
                cutoutOf(o.optJSONObject("cutout")),
                chromaOf(o.optJSONObject("chroma")),
                o.optBoolean("photo"),
                adjustOf(o.optJSONObject("adjust"))
            ).let { c ->
                if (c.transition in 1..99) {
                    // The cuts of the old versions become the nearest new ones
                    val (id, dir) = Transitions.migrate(c.transition)
                    c.copy(transition = id, transitionDir = dir)
                } else c.copy(
                    transitionAmount = o.optDouble("swipeAmount", 0.5).toFloat(),
                    transitionDir = o.optInt("swipeDir", 0)
                )
            }
        }
        val videoMs = clips.sumOf { it.lengthMs }
        var sounds = read(json, "sounds") {
            Sound(
                it.getLong("id"), Uri.parse(it.getString("uri")), it.getLong("limit"),
                it.getLong("at"), it.getLong("end"), it.getLong("from"), it.float("volume"), keys(it), meta(it),
                it.optLong("fadeIn"), it.optLong("fadeOut"),
                it.optJSONArray("beats")?.let { b -> (0 until b.length()).map { i -> b.getLong(i) } } ?: emptyList()
            )
        }
        // Projects from version 4 had a single song
        if (json.has("music")) {
            val length = json.getLong("musicDuration")
            sounds = listOf(
                Sound(newId(), Uri.parse(json.getString("music")), length, 0, length, 0, json.float("musicVolume"))
            )
        }
        val texts = read(json, "texts") {
            TextLayer(
                it.getString("content"), it.getLong("id"),
                it.optLong("at", 0), it.optLong("end", videoMs),
                it.getInt("color"), it.getInt("background"),
                it.float("x"), it.float("y"), it.float("size"), it.getInt("font"),
                it.optInt("stroke"), it.optBoolean("glow"), it.optInt("in"), it.optInt("out"),
                it.optLong("from"), keys(it, old = Ease.HOLD),
                it.optInt("inMs", 500), it.optDouble("inPower", 0.4).toFloat(),
                it.optInt("outMs", 500), it.optDouble("outPower", 0.4).toFloat(),
                it.optInt("motion"), it.optDouble("motionPower", 0.5).toFloat(),
                it.optDouble("motionSpeed", 0.5).toFloat(),
                it.optDouble("strokeWidth", 0.14).toFloat(), it.optInt("shadow"),
                it.optDouble("shadowBlur", 0.3).toFloat(), it.optDouble("shadowX", 0.05).toFloat(),
                it.optDouble("shadowY", 0.08).toFloat(), it.optDouble("bgPadding", 0.3).toFloat(),
                it.optDouble("bgRadius", 0.3).toFloat(), keys(it, "follow"),
                it.optDouble("followDx", 0.0).toFloat(), it.optDouble("followDy", 0.0).toFloat(), meta(it),
                it.optInt("style", 0), it.optInt("weight", 0), it.optDouble("lineGap", 1.0).toFloat(), it.optInt("align", 1)
            )
        }
        val overlays = read(json, "overlays") {
            Overlay(
                it.getLong("id"), Uri.parse(it.getString("uri")), it.getBoolean("video"),
                it.getBoolean("sound"), it.getInt("width"), it.getInt("height"), it.getLong("limit"),
                it.getLong("at"), it.getLong("end"), it.getLong("from"),
                it.float("x"), it.float("y"), it.float("scale"), it.float("volume"), keys(it, old = Ease.HOLD), keys(it, "volKeys"),
                keys(it, "follow"), it.optDouble("followDx", 0.0).toFloat(), it.optDouble("followDy", 0.0).toFloat(), meta(it),
                chromaOf(it.optJSONObject("chroma")), it.optDouble("speed", 1.0).toFloat(), it.optInt("velocity"),
                cutoutOf(it.optJSONObject("cutout")), adjustOf(it.optJSONObject("adjust"))
            )
        }
        var effects = read(json, "effects") {
            Fx(
                it.getLong("id"), it.getInt("kind"), it.getLong("at"), it.getLong("end"),
                it.float("intensity"), it.float("speed"), it.getLong("from"), keys(it), meta(it), it.optInt("option"), it.optDouble("psize", 0.5).toFloat()
            )
        }
        // Black and white used to belong to a clip; it is now an effect on the timeline
        var start = 0L
        for (clip in clips) {
            if (clip.gray) effects = effects + Fx(newId(), FX_GRAY, start, start + clip.lengthMs, 1f)
            start += clip.lengthMs
        }
        Project(clips.map { it.copy(gray = false) }, sounds, texts, overlays, effects, json.optInt("aspect"), json.optBoolean("fill", true),
            MaskStore.fromJson(json.optJSONArray("masks")), keys(json, "camera"))
    }.getOrNull()
}
