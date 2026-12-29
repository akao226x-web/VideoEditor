package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Takes the writing out of a picture and writes a new text in the same look. */
object SmartEdit {
    class Removal(val patches: List<Patch>, val look: SmartPixels.Look, val methods: List<String>)

    private fun toPx(source: Bitmap, box: Box): Px {
        val b = box.clip(source.width, source.height)
        val data = IntArray(max(0, b.w) * max(0, b.h))
        source.getPixels(data, 0, b.w, b.l, b.t, b.w, b.h)
        return Px(b.w, b.h, data)
    }

    /**
     * Reads the look of the lines (boxes in the pixels of source) and, when remove is true, rebuilds the
     * picture under them. The work goes line by line on small windows, so the memory it needs stays low.
     */
    fun removeText(source: Bitmap, lines: List<Box>, remove: Boolean): Removal {
        var union = lines.first()
        for (b in lines) union = union.union(b)

        val window = union.inflate(16).clip(source.width, source.height)
        val px = toPx(source, window)
        val local = lines.map { Box(it.l - window.l, it.t - window.t, it.r - window.l, it.b - window.t).inflate(2).clip(px.w, px.h) }
        val found = SmartPixels.analyze(px, local)
        val look = found.copy(ink = Box(found.ink.l + window.l, found.ink.t + window.t, found.ink.r + window.l, found.ink.b + window.t))

        val patches = ArrayList<Patch>()
        val methods = ArrayList<String>()
        if (remove) {
            // With several lines each one is rebuilt on top of the ones before it, so that a patch
            // never brings back letters that an earlier patch took away
            val work = if (lines.size > 1) source.copy(Bitmap.Config.ARGB_8888, true) else source
            val canvas = if (work !== source) Canvas(work) else null
            fun keep(patch: Patch) {
                patches.add(patch)
                canvas?.drawBitmap(patch.bitmap, patch.left.toFloat(), patch.top.toFloat(), null)
            }
            for (line in lines) {
                val reachX = min(3 * line.w, 300)
                val reachY = min(3 * line.h, 200)
                val area = line.inflate(reachX, reachY).clip(source.width, source.height)
                val win = toPx(work, area)
                val box = Box(line.l - area.l, line.t - area.t, line.r - area.l, line.b - area.t)
                    // Dots and marks often reach a little above and below the box of a word
                    .inflate(max(2, line.h / 20), max(3, line.h / 8)).clip(win.w, win.h)
                val glyphs = SmartPixels.glyphMask(win, box)
                val grown = SmartPixels.grow(glyphs.mask, glyphs.box.w, glyphs.box.h, SmartPixels.growRadius(glyphs.box.h))
                val mask = BooleanArray(win.w * win.h)
                var l = Int.MAX_VALUE
                var t = Int.MAX_VALUE
                var r = Int.MIN_VALUE
                var b = Int.MIN_VALUE
                for (y in 0 until glyphs.box.h) for (x in 0 until glyphs.box.w) {
                    if (!grown[y * glyphs.box.w + x]) continue
                    val wx = glyphs.box.l + x
                    val wy = glyphs.box.t + y
                    mask[wy * win.w + wx] = true
                    l = min(l, wx); r = max(r, wx); t = min(t, wy); b = max(b, wy)
                }
                if (l == Int.MAX_VALUE) continue
                // A calm background is rebuilt box by box: no soft edge or outline of the old letters can stay
                val region = Box(l, t, r + 1, b + 1).clip(win.w, win.h)
                val calm = SmartPixels.calmFill(win, region, SmartPixels.inkColor(win, glyphs), gap = 2)
                if (calm != null) {
                    for (y in 0 until region.h) for (x in 0 until region.w) win.data[(region.t + y) * win.w + region.l + x] = calm[y * region.w + x]
                    methods.add("calm")
                    val picture = Bitmap.createBitmap(region.w, region.h, Bitmap.Config.ARGB_8888)
                    picture.setPixels(calm, 0, region.w, 0, 0, region.w, region.h)
                    keep(Patch(area.l + region.l, area.t + region.t, picture))
                    continue
                }
                val done = SmartPixels.remove(win, mask)
                methods.add(done.method)
                // Only the part that changed is kept, as a small patch
                val pl = max(0, l - 2)
                val pt = max(0, t - 2)
                val pr = min(win.w, r + 3)
                val pb = min(win.h, b + 3)
                val pw = pr - pl
                val ph = pb - pt
                val colors = IntArray(pw * ph)
                for (y in 0 until ph) System.arraycopy(win.data, (pt + y) * win.w + pl, colors, y * pw, pw)
                val bitmap = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
                bitmap.setPixels(colors, 0, pw, 0, 0, pw, ph)
                keep(Patch(area.l + pl, area.t + pt, bitmap))
            }
            if (work !== source) work.recycle()
        }
        return Removal(patches, look, methods)
    }

    /** The box around the visible part of a text picture. */
    private fun inkOf(bitmap: Bitmap): Rect {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        var l = w
        var t = h
        var r = -1
        var b = -1
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if ((row[x] ushr 24) > 40) {
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > b) b = y
            }
        }
        return if (r < 0) Rect(0, 0, w, h) else Rect(l, t, r + 1, b + 1)
    }

    /** The picture width a rewritten text may use before it wraps: only the line breaks typed by the person count. */
    const val NO_WRAP = 8000

    /**
     * A text layer for the photo editor: the new text in the font, colour, thickness, size, turn and place
     * of the old one. script is 0 Latin, 1 Persian or Arabic, 2 Japanese. oldText is what was there (empty
     * when unknown) and says how big the letters were, whatever the new words are. With below the old
     * writing stays and the new text is put under it.
     */
    fun textLayer(
        context: Context, id: Long, look: SmartPixels.Look, text: String, script: Int, lay: PhotoPainter.Lay, baseWidth: Int,
        oldText: String, fit: SmartPlace.Fit, below: Boolean, font: Pair<Int, Int>? = null
    ): PLayer? {
        if (text.isBlank()) return null
        // The font that wrote the old letters best, or else one picked from the look; a font matched on
        // one writing says nothing about another
        val same = oldText.isNotBlank() && OcrResult.script(oldText) == script
        val (fontIndex, weight) = font?.takeIf { same } ?: SmartFonts.choose(look, script)
        val perPixel = lay.img.width() / baseWidth
        val lineHeight = look.lineHeight * perPixel
        val textWidth = look.textWidth * perPixel
        var layer = TextLayer(
            text, id, 0, 1000, color = look.color, background = 0, size = 100f, font = fontIndex, weight = weight, align = fit.align
        )
        if (look.border != 0) layer = layer.copy(stroke = look.border, strokeWidth = 0.04f)

        fun draw(content: String) = TextRender.bitmap(context, layer.copy(content = content), NO_WRAP)

        // The size comes from the old words: the same letters must come out as big as they were
        val reference = oldText.ifBlank { text }
        val widest = reference.split('\n').maxByOrNull { it.length }.orEmpty().ifBlank { text }
        val probe = draw(widest)
        val probeInk = inkOf(probe)
        val wanted = if (same) {
            SmartPlace.scale(lineHeight, probeInk.height().toFloat(), textWidth, probeInk.width().toFloat())
        } else lineHeight / max(1, probeInk.height())
        probe.recycle()
        // Rendered at about the final size, so that nothing is stretched
        // A very long line is rendered smaller and enlarged, so that its picture stays affordable
        val long = draw(text)
        val widthLimit = 100f * 3500f / long.width
        long.recycle()
        val size = min((100f * wanted).coerceIn(40f, 700f), widthLimit).coerceAtLeast(12f)
        var scale = 100f * wanted / size
        layer = layer.copy(size = size)
        if (look.lines > 1 && look.lineGap > 0f) {
            val paint = Paint()
            TextRender.applyFont(context, paint, fontIndex, if (weight > 0) weight else 600)
            paint.textSize = size
            val natural = paint.fontMetrics.descent - paint.fontMetrics.ascent
            layer = layer.copy(lineGap = (look.lineGap * lineHeight / scale / natural).coerceIn(0.5f, 3f))
        }
        val old = draw(reference)
        val oldInk = inkOf(old)
        val oldHeight = old.height
        val oldMiddle = (oldInk.top + oldInk.bottom) / 2f
        old.recycle()
        val bitmap = draw(text)
        val ink = inkOf(bitmap)
        // A longer text is made smaller only when there is no room for it
        val room = max(fit.maxWidth * perPixel, textWidth)
        if (ink.width() * scale > room) scale = room / ink.width()

        // Offsets from the middle of the old writing to the middle of the new picture, before turning
        val offsetX = when (fit.align) {
            0 -> -textWidth / 2 + (bitmap.width / 2f - ink.left) * scale
            2 -> textWidth / 2 + (bitmap.width / 2f - ink.right) * scale
            else -> (bitmap.width / 2f - (ink.left + ink.right) / 2f) * scale
        }
        // The baseline stays where it was: the two pictures are matched by their lines, not by their ink
        var offsetY = (oldHeight / 2f - oldMiddle) * scale
        if (below) {
            val down = (look.ink.h * perPixel + lineHeight) * 0.5f + ink.height() * scale * 0.5f
            val fits = lay.img.top + look.ink.cy * perPixel + down + ink.height() * scale / 2 <= lay.img.bottom
            offsetY += if (fits) down else -down
        }
        val a = Math.toRadians(look.angle.toDouble())
        val rx = offsetX * cos(a).toFloat() - offsetY * sin(a).toFloat()
        val ry = offsetX * sin(a).toFloat() + offsetY * cos(a).toFloat()
        val centerX = lay.img.left + look.ink.cx * perPixel + rx
        val centerY = lay.img.top + look.ink.cy * perPixel + ry
        return PLayer(
            id, PLayer.TEXT, bitmap, x = centerX / lay.cw, y = centerY / lay.ch, size = bitmap.width * scale / lay.cw,
            rotation = look.angle, text = layer, wrap = NO_WRAP
        )
    }
}
