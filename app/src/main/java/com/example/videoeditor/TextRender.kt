package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.ceil

/** Draws the text once, so the preview and the exported video use the same picture. */
object TextRender {
    private val fonts = listOf(
        "vazirmatn" to "وزیر", "lalezar" to "لاله‌زار", "marhey" to "مرحی", "amiri" to "امیری",
        "arefruqaa" to "رقعه", "gulzar" to "نستعلیق", "rakkas" to "راکاس", "katibeh" to "کتیبه",
        "mirza" to "میرزا", "blaka" to "بلاکا", "reemkufi" to "کوفی", "elmessiri" to "المسیری",
        "lemonada" to "لیموناد", "changa" to "چانگا", "cairo" to "قاهره"
    )
    val fontNames = fonts.map { it.second }
    private val cache = HashMap<Int, Typeface>()

    fun typeface(context: Context, font: Int): Typeface = cache.getOrPut(font) {
        Typeface.createFromAsset(context.assets, "fonts/${fonts[font].first}.ttf")
    }

    fun bitmap(context: Context, layer: TextLayer, frameWidth: Int): Bitmap {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(context, layer.font)
            textSize = layer.size
            color = layer.color
            fontVariationSettings = "'wght' 600"
        }
        val padding = layer.size * (if (layer.glow) 0.5f else 0.3f)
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
        if (layer.stroke != 0) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = layer.size * 0.14f
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = layer.stroke
            layout.draw(canvas)
            paint.style = Paint.Style.FILL
            paint.color = layer.color
        }
        if (layer.glow) {
            paint.setShadowLayer(layer.size * 0.35f, 0f, 0f, layer.color)
            layout.draw(canvas)
        } else if (layer.background == 0 && layer.stroke == 0) {
            paint.setShadowLayer(layer.size / 12, 0f, 2f, 0xAA000000.toInt())
        }
        layout.draw(canvas)
        return bitmap
    }
}
