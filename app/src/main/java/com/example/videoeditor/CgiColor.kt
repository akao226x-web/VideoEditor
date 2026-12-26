package com.example.videoeditor

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar

/** Colours the user made with the picker, newest first. They come back in every colour row. */
internal object CgiRecent {
    private const val KEY = "recent"
    private const val MAX = 24

    fun list(ctx: Context): List<Int> = try {
        ctx.getSharedPreferences("cgi", Context.MODE_PRIVATE).getString(KEY, "").orEmpty()
            .split(',')
            .mapNotNull { it.toIntOrNull(16)?.let { c -> c or 0xFF000000.toInt() } }
    } catch (e: Exception) {
        emptyList()
    }

    fun add(ctx: Context, color: Int) {
        try {
            val now = (listOf(color) + list(ctx)).distinct().take(MAX)
            ctx.getSharedPreferences("cgi", Context.MODE_PRIVATE).edit()
                .putString(KEY, now.joinToString(",") { "%06X".format(it and 0xFFFFFF) })
                .apply()
        } catch (e: Exception) {
            // Remembering colours is a convenience; the colour itself is already applied
        }
    }
}

/**
 * A picker for any colour: three channel bars and a hex field, with a preview. The colour is applied
 * once, when the picker closes, so one pick is one undo step.
 */
internal fun CgiActivity.pickColor(start: Int, onPick: (Int) -> Unit) {
    var r = (start shr 16) and 0xFF
    var g = (start shr 8) and 0xFF
    var b = start and 0xFF
    var current = start or 0xFF000000.toInt()
    var syncing = false
    val bars = ArrayList<SeekBar>()

    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        background = shape(CgiTheme.PANEL, 14f, CgiTheme.LINE)
    }
    val preview = View(this)
    box.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)))

    lateinit var hex: EditText

    fun update(fromHex: Boolean) {
        current = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        preview.background = shape(current, 12f, CgiTheme.LINE)
        if (!fromHex) {
            syncing = true
            hex.setText("%06X".format(current and 0xFFFFFF))
            syncing = false
        }
    }

    fun channel(label: String, value: Int, set: (Int) -> Unit): View {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(text(label, 11.5f, CgiTheme.DIM), LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        val bar = SeekBar(this).apply {
            max = 255
            progress = value
            progressTintList = ColorStateList.valueOf(CgiTheme.VIOLET)
            thumbTintList = ColorStateList.valueOf(CgiTheme.ACCENT)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                set(p)
                update(fromHex = false)
            }

            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        bars.add(bar)
        row.addView(bar, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    box.addView(channel("قرمز", r) { r = it })
    box.addView(channel("سبز", g) { g = it })
    box.addView(channel("آبی", b) { b = it })

    hex = EditText(this).apply {
        setTextColor(CgiTheme.TEXT)
        setHintTextColor(CgiTheme.DIM)
        hint = "RRGGBB"
        textSize = 15f
        typeface = Typeface.MONOSPACE
        isSingleLine = true
        filters = arrayOf<InputFilter>(InputFilter.LengthFilter(6))
        background = shape(CgiTheme.OVERLAY, 8f, CgiTheme.LINE)
        setPadding(dp(10), dp(6), dp(10), dp(6))
    }
    box.addView(hex, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    hex.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, a: Int, c: Int, d: Int) {}
        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) {
            if (syncing) return
            val t = s?.toString().orEmpty()
            if (t.length != 6) return
            val v = t.toIntOrNull(16) ?: return
            r = (v shr 16) and 0xFF
            g = (v shr 8) and 0xFF
            b = v and 0xFF
            bars.getOrNull(0)?.progress = r
            bars.getOrNull(1)?.progress = g
            bars.getOrNull(2)?.progress = b
            update(fromHex = true)
        }
    })

    update(fromHex = false)
    val dialog = AlertDialog.Builder(this).setView(box).create()
    dialog.window?.setBackgroundDrawable(ColorDrawable(0x00000000))
    dialog.setOnDismissListener {
        if (current != (start or 0xFF000000.toInt())) {
            CgiRecent.add(this, current)
            onPick(current)
        }
    }
    dialog.show()
}
