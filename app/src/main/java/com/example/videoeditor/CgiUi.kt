package com.example.videoeditor

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt

/** Colours and small building blocks of the CGI workspace. */
internal object CgiTheme {
    val BG = 0xFF07050B.toInt()
    val PANEL = 0xFF110B1C.toInt()
    val SURFACE = 0xFF1C1428.toInt()
    val RAISED = 0xFF241A35.toInt()
    val LINE = 0xFF2E2345.toInt()
    val OVERLAY = 0xE0120C1E.toInt()
    val ACCENT = 0xFFC9A6FF.toInt()
    val VIOLET = 0xFF8E5CFF.toInt()
    val VIOLET_DARK = 0xFF5B3BA8.toInt()
    val VIOLET_SOFT = 0x408E5CFF
    val RED = 0xFFFF3B5C.toInt()
    val TEXT = 0xFFF4EEFF.toInt()
    val DIM = 0xFF8A80A6.toInt()
    val GRID = 0x40C9A6FF

    /** Colours offered for 3D materials, lights and paint. */
    val SWATCHES = listOf(
        0xFF8E5CFF.toInt(), 0xFFC9A6FF.toInt(), 0xFFFF3B5C.toInt(), 0xFFEE72D2.toInt(), 0xFFFFFFFF.toInt(),
        0xFF5C5270.toInt(), 0xFF2A2433.toInt(), 0xFF34286A.toInt(), 0xFF5B3BA8.toInt(), 0xFF07050B.toInt(),
        0xFFFFB066.toInt(), 0xFF8A5A44.toInt()
    )
}

internal fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density).roundToInt()
internal fun Context.dp(v: Int): Int = dp(v.toFloat())

internal fun Context.shape(color: Int, radius: Float, stroke: Int? = null): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius * resources.displayMetrics.density
    stroke?.let { setStroke(dp(1), it) }
}

internal fun Context.text(value: String, size: Float = 13f, color: Int = CgiTheme.TEXT): TextView = TextView(this).apply {
    text = value
    textSize = size
    setTextColor(color)
    maxLines = 1
    ellipsize = TextUtils.TruncateAt.END
    includeFontPadding = false
}

internal fun Context.icon(res: Int, size: Int, tint: Int = CgiTheme.ACCENT): ImageView = ImageView(this).apply {
    setImageResource(res)
    setColorFilter(tint)
    layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
}

/** A square icon button; the words are its long-press name. */
internal fun Context.iconButton(res: Int, name: String, size: Int = 40, action: (View) -> Unit): ImageView = ImageView(this).apply {
    setImageResource(res)
    setColorFilter(CgiTheme.ACCENT)
    scaleType = ImageView.ScaleType.FIT_CENTER
    val pad = dp(size * 0.22f)
    setPadding(pad, pad, pad, pad)
    contentDescription = name
    tooltipText = name
    layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
    setOnClickListener { action(it) }
}

/** An icon with a small name under it, for the tool rail and the bottom tool strip. */
internal class CgiToolButton(c: Context, res: Int, val name: String, labelled: Boolean, width: Int, height: Int, action: () -> Unit) :
    LinearLayout(c) {
    private val picture = ImageView(c).apply { setImageResource(res) }
    private val label = c.text(name, 9.5f).apply { gravity = Gravity.CENTER }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        contentDescription = name
        tooltipText = name
        addView(picture, LayoutParams(c.dp(21), c.dp(21)))
        if (labelled) addView(label, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(3) })
        layoutParams = LayoutParams(c.dp(width), c.dp(height))
        setOnClickListener { action() }
        mark(false)
    }

    fun mark(on: Boolean) {
        background = if (on) context.shape(CgiTheme.VIOLET_DARK, 10f) else null
        picture.setColorFilter(if (on) Color.WHITE else CgiTheme.ACCENT)
        label.setTextColor(if (on) Color.WHITE else CgiTheme.TEXT)
    }
}

/** A rounded button with an icon and a word, such as Save or Export. */
internal fun Context.pillButton(res: Int, word: String?, name: String, filled: Boolean, action: () -> Unit): LinearLayout =
    LinearLayout(this).apply {
        gravity = Gravity.CENTER
        background = shape(if (filled) CgiTheme.VIOLET else CgiTheme.SURFACE, 10f, if (filled) null else CgiTheme.LINE)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        contentDescription = name
        tooltipText = name
        addView(icon(res, 17, if (filled) Color.WHITE else CgiTheme.ACCENT))
        if (word != null) addView(text(word, 12.5f, Color.WHITE).apply { setPadding(dp(6), 0, 0, 0) })
        setOnClickListener { action() }
    }

/** A value that opens a list when tapped. */
internal fun Context.dropdown(options: List<String>, selected: Int, prefix: String = "", onPick: (Int) -> Unit): TextView {
    val view = text("", 12f)
    var current = selected.coerceIn(0, options.size - 1)
    fun show() {
        view.text = "$prefix${options[current]}  ▾"
    }
    show()
    view.background = shape(CgiTheme.SURFACE, 8f, CgiTheme.LINE)
    view.gravity = Gravity.CENTER
    view.setPadding(dp(9), dp(6), dp(9), dp(6))
    view.setOnClickListener {
        val menu = PopupMenu(this, view)
        options.forEachIndexed { i, s -> menu.menu.add(0, i, i, s) }
        menu.setOnMenuItemClickListener { item ->
            current = item.itemId
            show()
            onPick(current)
            true
        }
        menu.show()
    }
    return view
}

/** One choice out of a few, side by side; scrolls when they do not fit. */
internal fun Context.segmented(options: List<String>, selected: Int, onPick: (Int) -> Unit): View {
    val row = LinearLayout(this)
    val views = ArrayList<TextView>()
    fun mark(index: Int) {
        views.forEachIndexed { i, v ->
            v.background = shape(if (i == index) CgiTheme.VIOLET_DARK else CgiTheme.SURFACE, 8f)
        }
    }
    options.forEachIndexed { i, label ->
        val v = text(label, 12f).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener {
                mark(i)
                onPick(i)
            }
        }
        views.add(v)
        row.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(4) })
    }
    mark(selected)
    return HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(row)
    }
}

/** A labelled slider with its value. [onStart] runs once when a drag begins (for undo). */
internal fun Context.slider(
    label: String, min: Float, max: Float, value: Float,
    format: (Float) -> String = { "%.2f".format(java.util.Locale.US, it) },
    onStart: () -> Unit = {}, onChange: (Float) -> Unit
): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val head = LinearLayout(this)
    val number = text(format(value), 11f, CgiTheme.ACCENT)
    head.addView(text(label, 11.5f, CgiTheme.DIM), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    head.addView(number)
    col.addView(head)
    val bar = SeekBar(this).apply {
        this.max = 1000
        progress = (((value - min) / (max - min)) * 1000f).roundToInt().coerceIn(0, 1000)
        progressTintList = ColorStateList.valueOf(CgiTheme.VIOLET)
        thumbTintList = ColorStateList.valueOf(CgiTheme.ACCENT)
        contentDescription = label
        setPadding(dp(8), dp(4), dp(8), dp(4))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = min + (max - min) * p / 1000f
                number.text = format(v)
                onChange(v)
            }

            override fun onStartTrackingTouch(sb: SeekBar) = onStart()
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }
    col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    col.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        .apply { topMargin = dp(6) }
    return col
}

/** Round colour dots in rows of six. */
internal fun Context.swatches(colors: List<Int>, selected: Int?, onPick: (Int) -> Unit): View {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val dots = ArrayList<Pair<Int, View>>()
    fun dot(color: Int, on: Boolean) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setStroke(dp(if (on) 3 else 1), if (on) CgiTheme.ACCENT else 0x55FFFFFF)
    }
    for (rowColors in colors.chunked(6)) {
        val row = LinearLayout(this)
        for (c in rowColors) {
            val v = View(this).apply {
                background = dot(c, c == selected)
                contentDescription = "#%06X".format(c and 0xFFFFFF)
                setOnClickListener {
                    for ((color, view) in dots) view.background = dot(color, color == c)
                    onPick(c)
                }
            }
            dots.add(c to v)
            row.addView(v, LinearLayout.LayoutParams(dp(26), dp(26)).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
        }
        col.addView(row)
    }
    return col
}

/** A button that stretches over the panel width. */
internal fun Context.wideButton(res: Int, word: String, filled: Boolean = false, action: () -> Unit): View =
    pillButton(res, null, word, filled, action).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)).apply { topMargin = dp(8) }
    }
