package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil

/** Draws the text once, so the preview and the exported video use the same picture. */
object TextRender {
    val fontNames = listOf("وزیر", "لاله‌زار", "مرحی", "امیری", "رقعه")
    private val files = listOf("vazirmatn", "lalezar", "marhey", "amiri", "arefruqaa")
    private val cache = HashMap<Int, Typeface>()

    fun typeface(context: Context, font: Int): Typeface = cache.getOrPut(font) {
        Typeface.createFromAsset(context.assets, "fonts/${files[font]}.ttf")
    }

    fun bitmap(context: Context, layer: TextLayer, frameWidth: Int): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(context, layer.font)
            textSize = layer.size
            color = layer.color
            if (layer.font == 0 || layer.font == 2) fontVariationSettings = "'wght' 600"
            if (layer.background == 0) setShadowLayer(layer.size / 12, 0f, 2f, 0xAA000000.toInt())
        }
        val padding = layer.size * 0.3f
        val limit = (frameWidth * 0.95f - 2 * padding).toInt().coerceAtLeast(1)
        val wanted = ceil(Layout.getDesiredWidth(layer.content, paint)).toInt()
        val width = wanted.coerceIn(1, limit)
        val layout = StaticLayout.Builder.obtain(layer.content, 0, layer.content.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .build()
        val bitmap = Bitmap.createBitmap(
            (width + 2 * padding).toInt(), (layout.height + 2 * padding).toInt(), Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        if (layer.background != 0) {
            canvas.drawRoundRect(
                0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), padding, padding,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = layer.background }
            )
        }
        canvas.translate(padding, padding)
        layout.draw(canvas)
        return bitmap
    }
}
