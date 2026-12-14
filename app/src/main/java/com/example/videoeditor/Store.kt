package com.example.videoeditor

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/** Keeps the project if Android closes the app, for example while the gallery is open. */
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

    fun save(context: Context, project: Project) {
        val clips = JSONArray()
        for (c in project.clips) {
            val keys = JSONArray()
            c.keyframes.forEach { keys.put(key(it)) }
            clips.put(
                JSONObject().put("uri", c.uri.toString()).put("duration", c.sourceDurationMs)
                    .put("width", c.width).put("height", c.height)
                    .put("start", c.startMs).put("end", c.endMs)
                    .put("speed", c.speed.toDouble()).put("volume", c.volume.toDouble())
                    .put("rotation", c.rotation).put("gray", c.gray)
                    .put("keys", keys).put("base", key(c.base))
            )
        }
        val json = JSONObject().put("clips", clips)
            .put("musicDuration", project.musicDurationMs)
            .put("musicVolume", project.musicVolume.toDouble())
        project.music?.let { json.put("music", it.toString()) }
        val texts = JSONArray()
        project.texts.forEach {
            texts.put(
                JSONObject().put("id", it.id).put("content", it.content).put("color", it.color)
                    .put("background", it.background).put("x", it.x.toDouble()).put("y", it.y.toDouble())
                    .put("size", it.size.toDouble()).put("font", it.font)
            )
        }
        json.put("texts", texts)
        prefs(context).edit().putString("json", json.toString()).apply()
    }

    private fun readable(context: Context, uri: Uri) = runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")!!.close()
    }.isSuccess

    fun load(context: Context): Project = runCatching {
        val json = JSONObject(prefs(context).getString("json", null)!!)
        val array = json.getJSONArray("clips")
        val clips = (0 until array.length()).map { array.getJSONObject(it) }.map { o ->
            val keys = o.getJSONArray("keys")
            Clip(
                Uri.parse(o.getString("uri")), o.getLong("duration"), o.getInt("width"), o.getInt("height"),
                o.getLong("start"), o.getLong("end"),
                o.getDouble("speed").toFloat(), o.getDouble("volume").toFloat(),
                o.getInt("rotation"), o.getBoolean("gray"),
                (0 until keys.length()).map { key(keys.getJSONArray(it)) },
                key(o.getJSONArray("base"))
            )
        }.filter { readable(context, it.uri) }
        val music = if (json.has("music")) Uri.parse(json.getString("music")) else null
        val list = json.getJSONArray("texts")
        val texts = (0 until list.length()).map { list.getJSONObject(it) }.map {
            TextLayer(
                it.getString("content"), it.getLong("id"), it.getInt("color"), it.getInt("background"),
                it.getDouble("x").toFloat(), it.getDouble("y").toFloat(),
                it.getDouble("size").toFloat(), it.getInt("font")
            )
        }
        Project(
            clips, music?.takeIf { readable(context, it) }, json.getLong("musicDuration"),
            json.getDouble("musicVolume").toFloat(), texts
        )
    }.getOrDefault(Project())
}
