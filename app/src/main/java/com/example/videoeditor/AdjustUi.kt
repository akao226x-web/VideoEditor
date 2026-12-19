package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** A small scene drawn with the look of one colour preset, so the person sees what it does. */
class PresetTile(context: Context, private val name: String, adjust: Adjust, var chosen: Boolean) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val filter = adjust.filter()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension((70 * dp).toInt(), (92 * dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val side = 62 * dp
        val box = RectF(4 * dp, 2 * dp, 4 * dp + side, 2 * dp + side)
        canvas.save()
        val clip = Path().apply { addRoundRect(box, 14 * dp, 14 * dp, Path.Direction.CW) }
        canvas.clipPath(clip)
        paint.colorFilter = filter
        paint.shader = LinearGradient(
            0f, box.top, 0f, box.bottom,
            intArrayOf(0xFF3E5FB8.toInt(), 0xFFD98BC0.toInt(), 0xFFF7B267.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(box, paint)
        paint.shader = null
        paint.color = 0xFFFFE9A8.toInt()
        canvas.drawCircle(box.left + side * 0.68f, box.top + side * 0.36f, side * 0.14f, paint)
        paint.color = 0xFF2F5D50.toInt()
        val hill = Path().apply {
            moveTo(box.left, box.bottom)
            lineTo(box.left, box.top + side * 0.72f)
            quadTo(box.left + side * 0.3f, box.top + side * 0.5f, box.left + side * 0.62f, box.top + side * 0.76f)
            quadTo(box.left + side * 0.85f, box.top + side * 0.6f, box.right, box.top + side * 0.74f)
            lineTo(box.right, box.bottom)
            close()
        }
        canvas.drawPath(hill, paint)
        paint.color = 0xFFF4EEE6.toInt()
        canvas.drawRect(box.left + side * 0.14f, box.top + side * 0.8f, box.left + side * 0.28f, box.bottom, paint)
        paint.colorFilter = null
        canvas.restore()
        if (chosen) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.5f * dp
            paint.color = Color.WHITE
            canvas.drawRoundRect(box, 14 * dp, 14 * dp, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = if (chosen) Color.WHITE else 0xFFC9B8E8.toInt()
        paint.textSize = 11 * dp
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(name, box.centerX(), box.bottom + 16 * dp, paint)
    }
}

/**
 * A slider whose track shows what it changes (dark to light, cold to warm ...). Tapping the name puts it back to zero.
 * The value goes from -100 to 100.
 */
fun gradientSlider(
    context: Context, label: String, value: Int, colors: IntArray,
    onChange: (Int) -> Unit, onReset: () -> Unit
): View {
    val dp = context.resources.displayMetrics.density
    fun px(v: Int) = (v * dp).toInt()
    val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(4), px(6), px(4), px(2))
    }
    val name = TextView(context).apply {
        text = label
        textSize = 13f
        setTextColor(Color.WHITE)
        setOnClickListener { onReset() }
    }
    val shown = TextView(context).apply {
        textSize = 12f
        setTextColor(Color.WHITE)
        textDirection = View.TEXT_DIRECTION_LTR
        gravity = Gravity.CENTER
        background = GradientDrawable().apply { cornerRadius = 10 * dp; setColor(0xFF3A2A5C.toInt()) }
        setPadding(px(10), px(2), px(10), px(2))
        text = value.toString()
    }
    val title = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    title.addView(name, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    title.addView(shown)
    box.addView(title)

    val track = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors).apply {
        cornerRadius = 6 * dp
        setSize(0, px(8))
    }
    val progress = ClipDrawable(ColorDrawable(Color.TRANSPARENT), Gravity.LEFT, ClipDrawable.HORIZONTAL)
    val layers = LayerDrawable(arrayOf(track, progress)).apply {
        setId(0, android.R.id.background)
        setId(1, android.R.id.progress)
    }
    val thumb = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(Color.WHITE)
        setStroke(px(3), 0xFF8E5CFF.toInt())
        setSize(px(24), px(24))
    }
    val bar = SeekBar(context).apply {
        max = 200
        progress = value + 100
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        progressDrawable = layers
        this.thumb = thumb
        splitTrack = false
        setPadding(px(12), px(8), px(12), px(8))
    }
    bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
            if (!fromUser) return
            // A little pull towards the middle, so zero is easy to find
            val v = if (kotlin.math.abs(progress - 100) < 3) 0 else progress - 100
            shown.text = v.toString()
            shown.setTextColor(if (v == 0) Color.WHITE else 0xFFC9A6FF.toInt())
            onChange(v)
        }
        override fun onStartTrackingTouch(s: SeekBar) {}
        override fun onStopTrackingTouch(s: SeekBar) {}
    })
    box.addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    return box
}
