package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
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
            for (line in lines) {
                val reachX = min(3 * line.w, 300)
                val reachY = min(3 * line.h, 200)
                val area = line.inflate(reachX, reachY).clip(source.width, source.height)
                val win = toPx(source, area)
                val box = Box(line.l - area.l, line.t - area.t, line.r - area.l, line.b - area.t)
                    .inflate(max(2, line.h / 20)).clip(win.w, win.h)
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
                    patches.add(Patch(area.l + region.l, area.t + region.t, picture))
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
                patches.add(Patch(area.l + pl, area.t + pt, bitmap))
            }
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

    /** How many pixels apart the lines of a text picture are, relative to the height of one line of ink. */
    private fun linePitch(bitmap: Bitmap): Float {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        val starts = ArrayList<Int>()
        var heights = 0
        var runs = 0
        var inside = false
        var runStart = 0
        for (y in 0..h) {
            var ink = false
            if (y < h) {
                bitmap.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) if ((row[x] ushr 24) > 40) { ink = true; break }
            }
            if (ink && !inside) { inside = true; runStart = y; starts.add(y) }
            if (!ink && inside) { inside = false; heights += y - runStart; runs++ }
        }
        if (starts.size < 2 || runs == 0) return 0f
        val pitch = (starts.last() - starts.first()).toFloat() / (starts.size - 1)
        return pitch / (heights.toFloat() / runs)
    }

    /**
     * A text layer for the photo editor: the new text in the font, colour, thickness, size, turn and place
     * of the old one. script is 0 Latin, 1 Persian or Arabic, 2 Japanese.
     */
    fun textLayer(
        context: Context, id: Long, look: SmartPixels.Look, text: String, script: Int, lay: PhotoPainter.Lay, baseWidth: Int,
        font: Pair<Int, Int>? = null
    ): PLayer? {
        if (text.isBlank()) return null
        // The font that wrote the old letters best, or else one picked from the look
        val (fontIndex, weight) = font ?: SmartFonts.choose(look, script)
        val lines = text.count { it == '\n' } + 1
        var layer = TextLayer(
            text, id, 0, 1000, color = look.color, background = 0, size = 100f, font = fontIndex, weight = weight, align = look.align
        )
        if (look.border != 0) layer = layer.copy(stroke = look.border, strokeWidth = 0.04f)
        var bitmap = TextRender.bitmap(context, layer, 3000)
        if (lines > 1 && look.lines > 1) {
            val current = linePitch(bitmap)
            if (current > 0f) {
                layer = layer.copy(lineGap = (look.lineGap / current).coerceIn(0.5f, 3f))
                bitmap.recycle()
                bitmap = TextRender.bitmap(context, layer, 3000)
            }
        }
        var ink = inkOf(bitmap)
        val perPixel = lay.img.width() / baseWidth
        val lineHeight = look.lineHeight * perPixel
        val wantedHeight = lineHeight * (lines + (lines - 1) * max(0f, look.lineGap - 1f))
        val wantedWidth = look.textWidth * perPixel
        // Render at about the final size, so that nothing is stretched
        var scale = min(wantedHeight / ink.height(), wantedWidth * 1.8f / ink.width())
        val size = (100f * scale).coerceIn(24f, 700f)
        if (size < 85f || size > 115f) {
            layer = layer.copy(size = size)
            bitmap.recycle()
            bitmap = TextRender.bitmap(context, layer, 4000)
            ink = inkOf(bitmap)
            scale = min(wantedHeight / ink.height(), wantedWidth * 1.8f / ink.width())
        }
        // The ink is not exactly in the middle of its picture; the picture is moved to make up for it
        val offsetX = (bitmap.width / 2f - (ink.left + ink.right) / 2f) * scale
        val offsetY = (bitmap.height / 2f - (ink.top + ink.bottom) / 2f) * scale
        val a = Math.toRadians(look.angle.toDouble())
        val rx = offsetX * cos(a).toFloat() - offsetY * sin(a).toFloat()
        val ry = offsetX * sin(a).toFloat() + offsetY * cos(a).toFloat()
        val centerX = lay.img.left + look.ink.cx * perPixel + rx
        val centerY = lay.img.top + look.ink.cy * perPixel + ry
        return PLayer(
            id, PLayer.TEXT, bitmap, x = centerX / lay.cw, y = centerY / lay.ch, size = bitmap.width * scale / lay.cw,
            rotation = look.angle, text = layer
        )
    }
}
