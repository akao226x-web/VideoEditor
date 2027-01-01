package com.example.videoeditor

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Fonts the person adds from the gallery. They are copied into the app, so they work offline and survive
 * a restart. Their numbers start at USER_BASE, so that the built-in fonts keep the numbers they always had and
 * a project that uses an added font still finds it.
 */
object UserFonts {
    const val USER_BASE = 100
    const val MAX = 20
    /** What the file picker shows: TrueType and OpenType fonts (some phones name them differently). */
    val MIME = arrayOf(
        "font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf",
        "application/x-font-opentype", "application/octet-stream"
    )

    class Font(val index: Int, val name: String, val file: File)

    private fun dir(context: Context) = File(context.filesDir, "fonts").also { it.mkdirs() }
    private fun index(context: Context) = File(dir(context), "fonts.json")
    private fun fileOf(context: Context, slot: Int) = File(dir(context), "f$slot.ttf")

    /** The added fonts, in the order they were added. Broken entries are left out. */
    fun list(context: Context): List<Font> = runCatching {
        val array = JSONArray(index(context).readText())
        (0 until array.length()).mapNotNull { i ->
            val o = array.getJSONObject(i)
            val slot = o.getInt("slot")
            val file = fileOf(context, slot)
            if (file.exists()) Font(USER_BASE + slot, o.getString("name"), file) else null
        }
    }.getOrDefault(emptyList())

    private fun save(context: Context, fonts: List<JSONObject>) {
        val array = JSONArray()
        fonts.forEach { array.put(it) }
        index(context).writeText(array.toString())
    }

    private fun entries(context: Context): MutableList<JSONObject> = runCatching {
        val array = JSONArray(index(context).readText())
        (0 until array.length()).map { array.getJSONObject(it) }.toMutableList()
    }.getOrDefault(mutableListOf())

    private fun nameOf(context: Context, uri: Uri): String {
        val fromSystem = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
        return (fromSystem ?: "فونت").substringBeforeLast('.').take(30).ifBlank { "فونت" }
    }

    /** Copies the font in and checks that the system can draw with it; a file that is not a font is refused. */
    fun add(context: Context, uri: Uri): Boolean {
        val current = entries(context)
        if (current.size >= MAX) return false
        val used = current.map { it.getInt("slot") }.toSet()
        val slot = (0 until MAX).first { it !in used }
        val name = nameOf(context, uri)
        val temp = File(dir(context), "new$slot.part")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } } != null
        }.getOrDefault(false)
        if (!copied || temp.length() < 1000) { temp.delete(); return false }
        val usable = runCatching { Typeface.createFromFile(temp) != null }.getOrDefault(false)
        if (!usable) { temp.delete(); return false }
        val target = fileOf(context, slot)
        if (!temp.renameTo(target)) { temp.delete(); return false }
        current.add(JSONObject().put("slot", slot).put("name", name))
        save(context, current)
        return true
    }

    /** Takes a font away. Letters that used it fall back to the first built-in font. */
    fun remove(context: Context, index: Int) {
        val slot = index - USER_BASE
        fileOf(context, slot).delete()
        save(context, entries(context).filter { it.getInt("slot") != slot })
    }

    /** The typeface of an added font, or null when it is gone. */
    fun typeface(context: Context, index: Int): Typeface? {
        val file = fileOf(context, index - USER_BASE)
        return if (file.exists()) runCatching { Typeface.createFromFile(file) }.getOrNull() else null
    }
}
