package com.example.videoeditor

import android.content.Context

/** Sizes the user sets in the menu's settings. Read on every screen build, so a change applies at once. */
object UiPrefs {
    private const val FILE = "creative_ui"

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** The preview's height in dp; 0 means the automatic size. */
    fun previewDp(c: Context): Int = try { prefs(c).getInt("preview_dp", 0) } catch (e: Exception) { 0 }

    fun setPreviewDp(c: Context, value: Int): Int {
        val clean = if (value <= 0) 0 else value.coerceIn(120, 1000)
        try { prefs(c).edit().putInt("preview_dp", clean).apply() } catch (e: Exception) { }
        return clean
    }

    /** The icon size of the panel buttons in dp. */
    fun buttonDp(c: Context): Int = try { prefs(c).getInt("button_dp", 22) } catch (e: Exception) { 22 }

    fun setButtonDp(c: Context, value: Int): Int {
        val clean = value.coerceIn(12, 40)
        try { prefs(c).edit().putInt("button_dp", clean).apply() } catch (e: Exception) { }
        return clean
    }
}
