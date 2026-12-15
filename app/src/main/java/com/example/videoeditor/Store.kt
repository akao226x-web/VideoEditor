package com.example.videoeditor

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the project if Android closes the app. */
object Store {
    private fun prefs(context: Context) = context.getSharedPreferences("project", Context.MODE_PRIVATE)

    fun savePosition(context: Context, position: Long) {
        prefs(context).edit().putLong("position", position).apply()
    }

    fun loadPosition(context: Context) = prefs(context).getLong("position", 0)

    private fun key(k: Keyframe) = JSONArray()
        .put(k.timeMs).put(k.zoom.toDouble()).put(k.x.toDouble()).put(k.y.toDouble()).put(k.angle.toDouble())

    private fun key(a: JSONArray) = Keyframe(
        a.getLong(0), a.getDouble(1).toFloat(), a.getDouble(2).toFloat(),
        a.getDouble(3).toFloat(), a.getDouble(4).toFloat()
    )

    private fun <T> list(items: List<T>, write: (T) -> JSONObject) =
        JSONArray().apply { items.forEach { put(write(it)) } }

    private fun <T> read(json: JSONObject, name: String, make: (JSONObject) -> T): List<T> {
        val array = json.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).map { make(array.getJSONObject(it)) }
    }

    private fun JSONObject.float(name: String) = getDouble(name).toFloat()

    private fun keys(list: List<Keyframe>) = JSONArray().apply { list.forEach { put(key(it)) } }

    private fun keys(o: JSONObject, name: String = "keys"): List<Keyframe> {
        val array = o.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).map { key(array.getJSONArray(it)) }
    }

    fun save(context: Context, project: Project) {
        val clips = list(project.clips) { c ->
            JSONObject().put("uri", c.uri.toString()).put("duration", c.sourceDurationMs)
                .put("width", c.width).put("height", c.height)
                .put("start", c.startMs).put("end", c.endMs)
                .put("speed", c.speed.toDouble()).put("volume", c.volume.toDouble())
                .put("rotation", c.rotation).put("gray", c.gray)
                .put("keys", JSONArray().apply { c.keyframes.forEach { put(key(it)) } })
                .put("base", key(c.base)).put("transition", c.transition)
                .put("swipeMs", c.transitionMs).put("swipePower", c.transitionPower.toDouble())
                .put("volKeys", keys(c.volumeKeys))
        }
        val sounds = list(project.sounds) {
            JSONObject().put("id", it.id).put("uri", it.uri.toString()).put("limit", it.limitMs)
                .put("at", it.atMs).put("end", it.endMs).put("from", it.fromMs)
                .put("volume", it.volume.toDouble()).put("keys", keys(it.keys))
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
        }
        val overlays = list(project.overlays) {
            JSONObject().put("id", it.id).put("uri", it.uri.toString()).put("video", it.isVideo)
                .put("sound", it.hasSound).put("width", it.width).put("height", it.height)
                .put("limit", it.limitMs).put("at", it.atMs).put("end", it.endMs).put("from", it.fromMs)
                .put("x", it.x.toDouble()).put("y", it.y.toDouble())
                .put("scale", it.scale.toDouble()).put("volume", it.volume.toDouble()).put("keys", keys(it.keys))
                .put("volKeys", keys(it.volumeKeys))
        }
        val effects = list(project.effects) {
            JSONObject().put("id", it.id).put("kind", it.kind).put("at", it.atMs).put("end", it.endMs)
                .put("intensity", it.intensity.toDouble()).put("speed", it.speed.toDouble()).put("from", it.fromMs)
                .put("keys", keys(it.keys))
        }
        val json = JSONObject().put("effects", effects).put("aspect", project.aspect).put("clips", clips).put("sounds", sounds)
            .put("texts", texts).put("overlays", overlays)
        prefs(context).edit().putString("json", json.toString()).apply()
    }

    fun load(context: Context): Project = runCatching {
        val json = JSONObject(prefs(context).getString("json", null)!!)
        val clips = read(json, "clips") { o ->
            val keys = o.getJSONArray("keys")
            Clip(
                Uri.parse(o.getString("uri")), o.getLong("duration"), o.getInt("width"), o.getInt("height"),
                o.getLong("start"), o.getLong("end"), o.float("speed"), o.float("volume"),
                o.getInt("rotation"), o.getBoolean("gray"),
                (0 until keys.length()).map { key(keys.getJSONArray(it)) },
                key(o.getJSONArray("base")), o.optInt("transition"),
                o.optInt("swipeMs", 300), o.optDouble("swipePower", 0.35).toFloat(), 0, keys(o, "volKeys")
            )
        }
        val videoMs = clips.sumOf { it.lengthMs }
        var sounds = read(json, "sounds") {
            Sound(
                it.getLong("id"), Uri.parse(it.getString("uri")), it.getLong("limit"),
                it.getLong("at"), it.getLong("end"), it.getLong("from"), it.float("volume"), keys(it)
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
                it.optLong("from"), keys(it),
                it.optInt("inMs", 500), it.optDouble("inPower", 0.4).toFloat(),
                it.optInt("outMs", 500), it.optDouble("outPower", 0.4).toFloat(),
                it.optInt("motion"), it.optDouble("motionPower", 0.5).toFloat(),
                it.optDouble("motionSpeed", 0.5).toFloat(),
                it.optDouble("strokeWidth", 0.14).toFloat(), it.optInt("shadow"),
                it.optDouble("shadowBlur", 0.3).toFloat(), it.optDouble("shadowX", 0.05).toFloat(),
                it.optDouble("shadowY", 0.08).toFloat(), it.optDouble("bgPadding", 0.3).toFloat(),
                it.optDouble("bgRadius", 0.3).toFloat()
            )
        }
        val overlays = read(json, "overlays") {
            Overlay(
                it.getLong("id"), Uri.parse(it.getString("uri")), it.getBoolean("video"),
                it.getBoolean("sound"), it.getInt("width"), it.getInt("height"), it.getLong("limit"),
                it.getLong("at"), it.getLong("end"), it.getLong("from"),
                it.float("x"), it.float("y"), it.float("scale"), it.float("volume"), keys(it), keys(it, "volKeys")
            )
        }
        var effects = read(json, "effects") {
            Fx(
                it.getLong("id"), it.getInt("kind"), it.getLong("at"), it.getLong("end"),
                it.float("intensity"), it.float("speed"), it.getLong("from"), keys(it)
            )
        }
        // Black and white used to belong to a clip; it is now an effect on the timeline
        var start = 0L
        for (clip in clips) {
            if (clip.gray) effects = effects + Fx(newId(), FX_GRAY, start, start + clip.lengthMs, 1f)
            start += clip.lengthMs
        }
        Project(clips.map { it.copy(gray = false) }, sounds, texts, overlays, effects, json.optInt("aspect"))
    }.getOrDefault(Project())
}
