package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect

/**
 * Finds the app's font whose letters look most like the letters in the picture. It draws the old line in
 * every font and keeps the closest one, so it must run off the screen's thread.
 */
object FontMatch {
    private val weights = intArrayOf(400, 700, 900)

    private fun render(context: Context, text: String, font: Int, weight: Int): InkShape? {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        TextRender.applyFont(context, paint, font, weight)
        paint.textSize = 64f
        val bounds = Rect()
        paint.getTextBounds(text, 0, text.length, bounds)
        if (bounds.width() < 2 || bounds.height() < 2 || bounds.width() > 4000) return null
        val w = bounds.width() + 8
        val h = bounds.height() + 8
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawText(text, 4f - bounds.left, 4f - bounds.top, paint)
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        bitmap.recycle()
        return InkShape.of(BooleanArray(w * h) { (pixels[it] ushr 24) > 110 }, w, h, 0f)
    }

    /** The font and thickness that write the old line most like the picture, or null when none can. */
    fun match(context: Context, old: InkShape, line: String): Pair<Int, Int>? {
        val text = line.trim()
        if (text.length < 2) return null
        var best: Pair<Int, Int>? = null
        var score = 0f
        for (font in TextRender.fontNames.indices) {
            val probe = Paint()
            TextRender.applyFont(context, probe, font, 400)
            // A font without some letter would draw empty boxes instead, so it cannot be the one
            if (text.any { !it.isWhitespace() && it != '\u200C' && it != '\u200D' && !probe.hasGlyph(it.toString()) }) continue
            for (weight in weights) {
                val shape = runCatching { render(context, text, font, weight) }.getOrNull() ?: continue
                val now = old.likeness(shape)
                if (now > score) {
                    score = now
                    best = font to weight
                }
            }
        }
        return best
    }
}
