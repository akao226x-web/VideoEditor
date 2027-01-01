package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/** Draws the text once, so the preview and the exported video use the same picture. */
object TextRender {
    private val fonts = listOf(
        "vazirmatn" to "وزیر", "lalezar" to "لاله‌زار", "marhey" to "مرحی", "amiri" to "امیری",
        "arefruqaa" to "رقعه", "gulzar" to "نستعلیق", "rakkas" to "راکاس", "katibeh" to "کتیبه",
        "mirza" to "میرزا", "blaka" to "بلاکا", "reemkufi" to "کوفی", "elmessiri" to "المسیری",
        "lemonada" to "لیموناد", "changa" to "چانگا", "cairo" to "قاهره"
    )
    /** The built-in fonts only; the fonts the person added are listed by fontChoices. */
    val fontNames = fonts.map { it.second }
    private val cache = HashMap<Int, Typeface>()

    /** Every font a text can use: the built-in ones, then the ones added from the gallery. Each with its number. */
    fun fontChoices(context: Context): List<Pair<Int, String>> =
        fonts.mapIndexed { i, f -> i to f.second } + UserFonts.list(context).map { it.index to it.name }

    fun typeface(context: Context, font: Int): Typeface = cache.getOrPut(font) {
        when {
            font >= UserFonts.USER_BASE -> UserFonts.typeface(context, font) ?: typeface(context, 0)
            font in fonts.indices -> Typeface.createFromAsset(context.assets, "fonts/${fonts[font].first}.ttf")
            else -> typeface(context, 0)
        }
    }

    /** Drops the remembered typeface of a font, after it was taken away or replaced. */
    fun forget(font: Int) {
        cache.remove(font)
    }

    /** Left, centre or right whatever the direction of the writing (Persian runs from the right). */
    fun alignment(layer: TextLayer): Layout.Alignment {
        if (layer.align == 1) return Layout.Alignment.ALIGN_CENTER
        val rtl = android.text.TextDirectionHeuristics.FIRSTSTRONG_LTR.isRtl(layer.content, 0, layer.content.length)
        return if ((layer.align == 0) != rtl) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
    }

    /** Sets the font and thickness on a paint, the same way the text is drawn. */
    fun applyFont(context: Context, paint: Paint, font: Int, weight: Int) {
        paint.typeface = typeface(context, font)
        paint.fontVariationSettings = "'wght' $weight"
    }

    fun bitmap(context: Context, layer: TextLayer, frameWidth: Int, timeMs: Long = 0L): Bitmap {
        if (layer.style > 0) return TextStyles.render(context, layer, frameWidth, timeMs)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = typeface(context, layer.font)
            textSize = layer.size
            color = layer.color
            fontVariationSettings = "'wght' ${if (layer.weight > 0) layer.weight else 600}"
        }
        val size = layer.size
        val hasShadow = layer.shadow != 0
        val shadowRadius = size * layer.shadowBlur * 0.5f
        // Room outside the background for the border, glow and shadow
        val reach = max(
            max(if (layer.glow) size * 0.4f else 0f, if (layer.stroke != 0) size * layer.strokeWidth else 0f),
            if (hasShadow) size * max(abs(layer.shadowX), abs(layer.shadowY)) + shadowRadius else 0f
        ) + 2f
        val inner = if (layer.background != 0) size * layer.bgPadding else size * 0.1f
        val padding = reach + inner
        val limit = (frameWidth * 0.95f - 2 * padding).toInt().coerceAtLeast(1)
        val wanted = ceil(Layout.getDesiredWidth(layer.content, paint)).toInt()
        val width = wanted.coerceIn(1, limit)
        val layout = StaticLayout.Builder.obtain(layer.content, 0, layer.content.length, paint, width)
            .setAlignment(alignment(layer))
            .setLineSpacing(0f, layer.lineGap)
            .build()
        val bitmap = Bitmap.createBitmap(
            (width + 2 * padding).toInt().coerceAtLeast(1),
            (layout.height + 2 * padding).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        if (layer.background != 0) {
            val round = minOf(size * layer.bgRadius * 1.5f, (bitmap.height - 2 * reach) / 2)
            canvas.drawRoundRect(
                reach, reach, bitmap.width - reach, bitmap.height - reach, round, round,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = layer.background }
            )
        }
        canvas.translate(padding, padding)
        fun shadowOn() {
            if (hasShadow) {
                paint.setShadowLayer(
                    shadowRadius.coerceAtLeast(0.01f), layer.shadowX * size, layer.shadowY * size, layer.shadow
                )
            }
        }
        if (layer.stroke != 0) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = size * layer.strokeWidth
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = layer.stroke
            shadowOn()
            layout.draw(canvas)
            paint.clearShadowLayer()
            paint.style = Paint.Style.FILL
            paint.color = layer.color
        } else if (hasShadow) {
            shadowOn()
            layout.draw(canvas)
            paint.clearShadowLayer()
        }
        if (layer.glow) {
            paint.setShadowLayer(size * 0.35f, 0f, 0f, layer.color)
            layout.draw(canvas)
            paint.clearShadowLayer()
        }
        layout.draw(canvas)
        return bitmap
    }
}
