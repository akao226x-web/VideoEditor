package com.example.videoeditor

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// The smart text tools, without any Android class, so that they can be tested on any computer.

/** A box in pixels: left and top are inside, right and bottom are just outside. */
data class Box(val l: Int, val t: Int, val r: Int, val b: Int) {
    val w: Int get() = r - l
    val h: Int get() = b - t
    val cx: Float get() = (l + r) / 2f
    val cy: Float get() = (t + b) / 2f
    fun union(o: Box) = Box(min(l, o.l), min(t, o.t), max(r, o.r), max(b, o.b))
    fun inflate(n: Int) = Box(l - n, t - n, r + n, b + n)
    fun inflate(x: Int, y: Int) = Box(l - x, t - y, r + x, b + y)
    fun clip(width: Int, height: Int) = Box(max(0, l), max(0, t), min(width, r), min(height, b))
    fun contains(x: Float, y: Float) = x >= l && x < r && y >= t && y < b
    fun isEmpty() = r <= l || b <= t
}

/** One recognised word, or a region the person marked by hand (manual). */
data class OcrWord(
    val text: String, val box: Box, val conf: Float, val line: Int, val para: Int, val manual: Boolean = false
)

/** Everything the recogniser found in a picture, in reading order. */
class OcrResult(val width: Int, val height: Int, val words: List<OcrWord>) {
    /** The word under a point; a point just outside a box still counts when it is within slop pixels. */
    fun wordAt(x: Float, y: Float, slop: Float): Int {
        var best = -1
        var bestDistance = Float.MAX_VALUE
        words.forEachIndexed { i, word ->
            val dx = max(max(word.box.l - x, x - word.box.r), 0f)
            val dy = max(max(word.box.t - y, y - word.box.b), 0f)
            val d = sqrt(dx * dx + dy * dy)
            if (d <= slop && d < bestDistance) {
                best = i
                bestDistance = d
            }
        }
        return best
    }

    fun lineOf(i: Int): List<Int> = words.indices.filter { words[it].line == words[i].line && words[it].para == words[i].para }
    fun paragraphOf(i: Int): List<Int> = words.indices.filter { words[it].para == words[i].para }
    fun range(a: Int, b: Int): List<Int> = (min(a, b)..max(a, b)).toList()

    fun box(ids: Collection<Int>): Box? {
        var out: Box? = null
        for (i in ids) out = out?.union(words[i].box) ?: words[i].box
        return out
    }

    /** The words as text: a space between words, a new line where the line changes. */
    fun textOf(ids: Collection<Int>): String {
        val sorted = ids.sorted()
        val out = StringBuilder()
        var previous: OcrWord? = null
        for (i in sorted) {
            val word = words[i]
            if (previous != null) {
                if (previous.line != word.line || previous.para != word.para) out.append('\n')
                else if (!joinsDirectly(previous.text, word.text)) out.append(' ')
            }
            out.append(word.text)
            previous = word
        }
        return out.toString()
    }

    private fun joinsDirectly(a: String, b: String): Boolean = a.isNotEmpty() && b.isNotEmpty() && (isCjk(a.last()) || isCjk(b.first()))

    companion object {
        fun isCjk(c: Char): Boolean = c in '\u3040'..'\u30FF' || c in '\u4E00'..'\u9FFF' || c in '\uFF00'..'\uFFEF'

        /** The writing a text is mostly in: 0 Latin, 1 Persian or Arabic, 2 Japanese or Chinese. */
        fun script(text: String): Int {
            var latin = 0
            var arabic = 0
            var cjk = 0
            for (c in text) {
                when {
                    c in '\u0600'..'\u06FF' || c in '\u0750'..'\u077F' || c in '\uFB50'..'\uFEFF' -> arabic++
                    isCjk(c) -> cjk++
                    c.isLetter() -> latin++
                }
            }
            return when {
                cjk >= arabic && cjk >= latin && cjk > 0 -> 2
                arabic >= latin && arabic > 0 -> 1
                else -> 0
            }
        }
    }
}

/**
 * Puts the recognised words into real lines and paragraphs, in the order they are read. The recogniser
 * often calls every word of scattered text a line of its own, and can give a Persian line from left to
 * right, so the places of the boxes decide here. A region marked by hand always stays on its own.
 */
object SmartLayout {
    private class Group(var box: Box, val words: MutableList<OcrWord>)

    private fun real(w: OcrWord) = w.manual || w.text.any { it.isLetterOrDigit() }

    private fun overlap(a0: Int, a1: Int, b0: Int, b1: Int) = min(a1, b1) - max(a0, b0)

    private fun sameLine(a: Box, b: Box): Boolean {
        val small = min(a.h, b.h)
        val big = max(a.h, b.h)
        return overlap(a.t, a.b, b.t, b.b) >= small * 0.5f && small >= big * 0.3f &&
            -overlap(a.l, a.r, b.l, b.r) <= big * 1.2f
    }

    private fun sameParagraph(a: Box, b: Box): Boolean {
        val small = min(a.h, b.h)
        val big = max(a.h, b.h)
        return small >= big * 0.6f && -overlap(a.t, a.b, b.t, b.b) <= big * 0.8f && overlap(a.l, a.r, b.l, b.r) > 0
    }

    private fun merge(groups: MutableList<Group>, together: (Box, Box) -> Boolean) {
        var changed = true
        while (changed) {
            changed = false
            var i = 0
            while (i < groups.size) {
                var j = i + 1
                while (j < groups.size) {
                    val a = groups[i]
                    val b = groups[j]
                    if (a.words.none { it.manual } && b.words.none { it.manual } && together(a.box, b.box)) {
                        a.box = a.box.union(b.box)
                        a.words.addAll(b.words)
                        groups.removeAt(j)
                        changed = true
                    } else j++
                }
                i++
            }
        }
    }

    /** The words of one line in reading order: Persian from the right, with Latin words and numbers kept together. */
    private fun order(words: List<OcrWord>): List<OcrWord> {
        val rtl = words.count { OcrResult.script(it.text) == 1 }
        val ltr = words.count { w -> w.text.any { it.isLetter() } && OcrResult.script(w.text) != 1 }
        if (rtl == 0 || rtl < ltr) return words.sortedBy { it.box.cx }
        val out = ArrayList<OcrWord>()
        val run = ArrayList<OcrWord>()
        fun flush() {
            out.addAll(run.asReversed())
            run.clear()
        }
        for (w in words.sortedByDescending { it.box.cx }) {
            val latin = OcrResult.script(w.text) != 1 && w.text.any { it.isLetterOrDigit() }
            if (latin) run.add(w) else { flush(); out.add(w) }
        }
        flush()
        return out
    }

    fun arrange(words: List<OcrWord>): List<OcrWord> {
        val lines = words.map { Group(it.box, mutableListOf(it)) }.toMutableList()
        merge(lines, ::sameLine)
        // A lone dash or dot that belongs to no word is a speck of the picture
        lines.removeAll { line -> line.words.none { real(it) } }
        val parent = IntArray(lines.size) { it }
        fun root(i: Int): Int = if (parent[i] == i) i else root(parent[i]).also { parent[i] = it }
        for (i in lines.indices) for (j in i + 1 until lines.size) {
            if (lines[i].words.none { it.manual } && lines[j].words.none { it.manual } && sameParagraph(lines[i].box, lines[j].box)) {
                parent[root(j)] = root(i)
            }
        }
        val grouped = lines.indices.groupBy { root(it) }.values
            .map { ids -> ids.map { lines[it] }.sortedBy { it.box.cy } }
            .sortedWith(compareBy<List<Group>>({ p -> p.minOf { it.box.t } }, { p -> p.minOf { it.box.l } }))
        val out = ArrayList<OcrWord>(words.size)
        var line = 0
        grouped.forEachIndexed { paragraph, members ->
            for (group in members) {
                for (w in order(group.words)) out.add(w.copy(line = line, para = paragraph))
                line++
            }
        }
        return out
    }
}

/** Where a rewritten text may go and how big its letters are. */
object SmartPlace {
    /** The widest the new text may be, in picture pixels, and the side that stays put (0 left, 1 centre, 2 right). */
    data class Fit(val maxWidth: Float, val align: Int)

    fun fit(result: OcrResult, ids: Collection<Int>, align: Int): Fit {
        val box = result.box(ids) ?: return Fit(result.width.toFloat(), align)
        val oneLine = ids.map { result.words[it].line to result.words[it].para }.distinct().size == 1
        val gap = box.h * 0.15f
        var left: Float? = null
        var right: Float? = null
        if (oneLine) for ((i, w) in result.words.withIndex()) {
            if (i in ids || min(w.box.b, box.b) - max(w.box.t, box.t) < min(w.box.h, box.h) * 0.5f) continue
            if (w.box.cx < box.cx) left = max(left ?: 0f, w.box.r + gap)
            else right = min(right ?: result.width.toFloat(), w.box.l - gap)
        }
        val wanted = box.w * 1.6f
        val l = left
        val r = right
        // Other words stay on the line: the text grows only into the room that is really free
        return when {
            l != null && r != null -> Fit(max(box.w.toFloat(), min(wanted, 2 * min(box.cx - l, r - box.cx))), 1)
            l != null -> Fit(max(box.w.toFloat(), min(wanted, result.width - max(l, box.l.toFloat()))), 0)
            r != null -> Fit(max(box.w.toFloat(), min(wanted, min(r, box.r.toFloat()))), 2)
            else -> {
                val room = when (align) {
                    0 -> (result.width - box.l).toFloat()
                    2 -> box.r.toFloat()
                    else -> 2 * min(box.cx, result.width - box.cx)
                }
                Fit(max(box.w.toFloat(), min(wanted, room)), align)
            }
        }
    }

    /**
     * How much a rendering of the old words must be scaled to be as big as the old letters: the height
     * decides, and the width corrects it a little for fonts that are wider or narrower.
     */
    fun scale(height: Float, renderedHeight: Float, width: Float, renderedWidth: Float): Float {
        val byHeight = height / max(1f, renderedHeight)
        val byWidth = width / max(1f, renderedWidth)
        return byHeight * sqrt((byWidth / byHeight).coerceIn(0.75f, 1.25f))
    }
}

/** A picture as plain numbers (ARGB), cut from a bitmap by the Android side. */
class Px(val w: Int, val h: Int, val data: IntArray) {
    operator fun get(x: Int, y: Int): Int = data[y * w + x]
    fun inside(x: Int, y: Int) = x in 0 until w && y in 0 until h
    fun crop(box: Box): Px {
        val b = box.clip(w, h)
        val out = IntArray(max(0, b.w) * max(0, b.h))
        for (y in 0 until b.h) System.arraycopy(data, (b.t + y) * w + b.l, out, y * b.w, b.w)
        return Px(b.w, b.h, out)
    }
}

private fun red(c: Int) = (c shr 16) and 255
private fun green(c: Int) = (c shr 8) and 255
private fun blue(c: Int) = c and 255
private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
private fun luma(c: Int) = 0.299f * red(c) + 0.587f * green(c) + 0.114f * blue(c)

/** The colour of a smooth background as a tilted plane per channel: value = a + bx * (x - cx) + by * (y - cy). */
class Plane(private val a: FloatArray, private val bx: FloatArray, private val by: FloatArray, private val cx: Float, private val cy: Float) {
    fun at(channel: Int, x: Float, y: Float): Float = a[channel] + bx[channel] * (x - cx) + by[channel] * (y - cy)
    fun color(x: Float, y: Float): Int = rgb(at(0, x, y).toInt(), at(1, x, y).toInt(), at(2, x, y).toInt())

    companion object {
        /** A least squares fit of the given samples; samples far from the first fit are left out and it is fitted again. */
        fun fit(xs: IntArray, ys: IntArray, colors: IntArray, n: Int): Plane {
            val use = BooleanArray(n) { true }
            var plane = fitOnce(xs, ys, colors, n, use)
            repeat(2) {
                var sum = 0f
                var count = 0
                for (i in 0 until n) {
                    sum += residual(plane, xs[i], ys[i], colors[i]).let { it * it }
                    count++
                }
                val sigma = sqrt(sum / max(1, count))
                val limit = max(2.5f * sigma, 6f)
                var kept = 0
                for (i in 0 until n) {
                    use[i] = residual(plane, xs[i], ys[i], colors[i]) <= limit
                    if (use[i]) kept++
                }
                if (kept >= 6) plane = fitOnce(xs, ys, colors, n, use)
            }
            return plane
        }

        private fun residual(p: Plane, x: Int, y: Int, c: Int): Float {
            val dr = red(c) - p.at(0, x.toFloat(), y.toFloat())
            val dg = green(c) - p.at(1, x.toFloat(), y.toFloat())
            val db = blue(c) - p.at(2, x.toFloat(), y.toFloat())
            return max(abs(dr), max(abs(dg), abs(db)))
        }

        private fun fitOnce(xs: IntArray, ys: IntArray, colors: IntArray, n: Int, use: BooleanArray): Plane {
            var count = 0
            var mx = 0.0
            var my = 0.0
            for (i in 0 until n) if (use[i]) { mx += xs[i]; my += ys[i]; count++ }
            if (count == 0) return Plane(FloatArray(3), FloatArray(3), FloatArray(3), 0f, 0f)
            mx /= count
            my /= count
            var sxx = 0.0
            var sxy = 0.0
            var syy = 0.0
            for (i in 0 until n) if (use[i]) {
                val dx = xs[i] - mx
                val dy = ys[i] - my
                sxx += dx * dx
                sxy += dx * dy
                syy += dy * dy
            }
            val a = FloatArray(3)
            val bx = FloatArray(3)
            val by = FloatArray(3)
            val det = sxx * syy - sxy * sxy
            for (ch in 0 until 3) {
                var sv = 0.0
                var sxv = 0.0
                var syv = 0.0
                for (i in 0 until n) if (use[i]) {
                    val v = when (ch) { 0 -> red(colors[i]); 1 -> green(colors[i]); else -> blue(colors[i]) }.toDouble()
                    sv += v
                    sxv += (xs[i] - mx) * v
                    syv += (ys[i] - my) * v
                }
                a[ch] = (sv / count).toFloat()
                // A tilt is only fitted when the samples really spread both ways
                if (det > 1e-6 * count * count) {
                    bx[ch] = ((sxv * syy - syv * sxy) / det).toFloat()
                    by[ch] = ((syv * sxx - sxv * sxy) / det).toFloat()
                }
            }
            return Plane(a, bx, by, mx.toFloat(), my.toFloat())
        }
    }
}

/** The pixels that belong to the letters inside a box. */
class Glyphs(val box: Box, val mask: BooleanArray, val plane: Plane, val threshold: Float, val distance: FloatArray) {
    fun at(x: Int, y: Int): Boolean = x in box.l until box.r && y in box.t until box.b && mask[(y - box.t) * box.w + (x - box.l)]
    val count: Int get() = mask.count { it }
}

object SmartPixels {
    private const val CLONE_LIMIT = 0.6f

    /** Samples of the picture around a box (outside it) for fitting the background. */
    private fun ring(px: Px, box: Box, inner: Int, outer: Int, limit: Int = 1800): Triple<IntArray, IntArray, IntArray>? {
        val big = box.inflate(outer).clip(px.w, px.h)
        val small = box.inflate(inner)
        val total = big.w * big.h
        val step = max(1, total / (limit * 2))
        val xs = IntArray(limit)
        val ys = IntArray(limit)
        val cs = IntArray(limit)
        var n = 0
        var k = 0
        for (y in big.t until big.b) for (x in big.l until big.r) {
            if (x >= small.l && x < small.r && y >= small.t && y < small.b) continue
            if ((k++ % step) != 0) continue
            if (n < limit) { xs[n] = x; ys[n] = y; cs[n] = px[x, y]; n++ }
        }
        if (n < 12) return null
        return Triple(xs.copyOf(n), ys.copyOf(n), cs.copyOf(n))
    }

    /**
     * The background inside a box, rebuilt from the picture right around it: each pixel is a blend of the
     * colours above, below, left and right of the box (a Coons patch). A smooth background of any shape is
     * followed, which a flat colour or a tilted plane could not.
     */
    class Backdrop(private val box: Box, private val top: Array<FloatArray>, private val bottom: Array<FloatArray>,
                   private val left: Array<FloatArray>, private val right: Array<FloatArray>, private val corner: Array<FloatArray>) {
        fun at(channel: Int, x: Int, y: Int): Float {
            val u = if (box.w <= 1) 0f else (x - box.l).toFloat() / (box.w - 1)
            val v = if (box.h <= 1) 0f else (y - box.t).toFloat() / (box.h - 1)
            val tx = top[channel][(x - box.l).coerceIn(0, box.w - 1)]
            val bx = bottom[channel][(x - box.l).coerceIn(0, box.w - 1)]
            val ly = left[channel][(y - box.t).coerceIn(0, box.h - 1)]
            val ry = right[channel][(y - box.t).coerceIn(0, box.h - 1)]
            val c = corner[channel]
            return (1 - v) * tx + v * bx + (1 - u) * ly + u * ry -
                ((1 - u) * (1 - v) * c[0] + u * (1 - v) * c[1] + (1 - u) * v * c[2] + u * v * c[3])
        }
    }

    private fun channel(c: Int, ch: Int) = when (ch) { 0 -> red(c); 1 -> green(c); else -> blue(c) }

    /** Null when the box touches the border of the picture so that a side has nothing around it. */
    fun backdrop(px: Px, box: Box, band: Int = 6): Backdrop? {
        val gap = 1
        if (box.l - gap - band < 0 || box.t - gap - band < 0 || box.r + gap + band > px.w || box.b + gap + band > px.h) return null
        fun avgRows(x: Int, y0: Int, y1: Int, ch: Int): Float { var s = 0f; for (y in y0 until y1) s += channel(px[x, y], ch); return s / (y1 - y0) }
        fun avgCols(y: Int, x0: Int, x1: Int, ch: Int): Float { var s = 0f; for (x in x0 until x1) s += channel(px[x, y], ch); return s / (x1 - x0) }
        val top = Array(3) { ch -> FloatArray(box.w) { avgRows(box.l + it, box.t - gap - band, box.t - gap, ch) } }
        val bottom = Array(3) { ch -> FloatArray(box.w) { avgRows(box.l + it, box.b + gap, box.b + gap + band, ch) } }
        val left = Array(3) { ch -> FloatArray(box.h) { avgCols(box.t + it, box.l - gap - band, box.l - gap, ch) } }
        val right = Array(3) { ch -> FloatArray(box.h) { avgCols(box.t + it, box.r + gap, box.r + gap + band, ch) } }
        val corner = Array(3) { ch -> floatArrayOf(top[ch][0], top[ch][box.w - 1], bottom[ch][0], bottom[ch][box.w - 1]) }
        return Backdrop(box, top, bottom, left, right, corner)
    }

    /** Which pixels inside the box are letters: those whose colour is far from the background around the box. */
    fun glyphMask(px: Px, boxIn: Box): Glyphs {
        val box = boxIn.clip(px.w, px.h)
        val w = box.w
        val h = box.h
        val sample = ring(px, box, 1, 8) ?: ring(px, box, -2, 0) ?: Triple(IntArray(1) { box.l }, IntArray(1) { box.t }, IntArray(1) { px[box.l, box.t] })
        val plane = Plane.fit(sample.first, sample.second, sample.third, sample.first.size)
        val around = backdrop(px, box)
        val d = FloatArray(w * h)
        val histogram = IntArray(256)
        for (y in 0 until h) for (x in 0 until w) {
            val c = px[box.l + x, box.t + y]
            val ax = box.l + x
            val ay = box.t + y
            var v = 0f
            for (ch in 0 until 3) {
                val model = around?.at(ch, ax, ay) ?: plane.at(ch, ax.toFloat(), ay.toFloat())
                v = max(v, abs(channel(c, ch) - model))
            }
            d[y * w + x] = v
            histogram[min(255, v.toInt())]++
        }
        val otsu = otsu(histogram, w * h)
        val threshold = max(otsu * 0.8f, 12f)
        var mask = BooleanArray(w * h) { d[it] > threshold }
        // The colour of the letters is the colour of their strongest pixels; pixels of that colour belong to them
        // even where the background happens to look much the same
        var strongest = 0f
        for (v in d) if (v > strongest) strongest = v
        val core = ArrayList<Int>()
        for (i in 0 until w * h) if (d[i] >= strongest * 0.7f) core.add(px[box.l + i % w, box.t + i / w])
        if (core.size >= 8) {
            val key = median(core)
            var spread = 0f
            for (c in core) spread += colorDistance(c, key)
            spread /= core.size
            val reach = max(26f, spread * 2.5f)
            for (i in 0 until w * h) if (!mask[i] && colorDistance(px[box.l + i % w, box.t + i / w], key) <= reach) mask[i] = true
        }
        mask = fillHoles(mask, w, h)
        // Lone pixels are noise
        val clean = mask.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            if (!mask[y * w + x]) continue
            var near = 0
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                val ny = y + dy
                if (nx in 0 until w && ny in 0 until h && mask[ny * w + nx]) near++
            }
            if (near == 0) clean[y * w + x] = false
        }
        mask = clean
        return Glyphs(box, mask, plane, threshold, d)
    }

    private fun colorDistance(a: Int, b: Int): Float =
        max(abs(red(a) - red(b)), max(abs(green(a) - green(b)), abs(blue(a) - blue(b)))).toFloat()

    /** The colour of the letters: the one of the pixels that stand out most. */
    fun inkColor(px: Px, glyphs: Glyphs): Int {
        var most = 0f
        for (i in glyphs.mask.indices) if (glyphs.mask[i] && glyphs.distance[i] > most) most = glyphs.distance[i]
        val core = ArrayList<Int>()
        for (i in glyphs.mask.indices) if (glyphs.mask[i] && glyphs.distance[i] >= most * 0.6f) {
            core.add(px[glyphs.box.l + i % glyphs.box.w, glyphs.box.t + i / glyphs.box.w])
        }
        return if (core.isEmpty()) 0xFF000000.toInt() else median(core)
    }

    /**
     * Rebuilds a whole box from the picture right around it, for when that is calm: one colour, a gradient,
     * a banner or straight stripes. Nothing of the old letters, their soft edges, outlines or shadows can
     * stay behind then. gap is the distance from the box to the pixels that are learnt from. Null when the
     * surroundings are too busy for this.
     */
    fun calmFill(px: Px, box: Box, ink: Int, gap: Int = 2): IntArray? {
        val w = box.w
        val h = box.h
        if (w < 2 || h < 2) return null
        val band = 6
        val near = ArrayList<Int>()
        for (x in box.l until box.r step 2) for (d in 0 until band) {
            val above = box.t - gap - d
            val below = box.b - 1 + gap + d
            if (px.inside(x, above)) near.add(px[x, above])
            if (px.inside(x, below)) near.add(px[x, below])
        }
        if (near.size < 12) return null
        // Pixels that look like letters (of this word or the next one) do not count as background
        val tolerance = (colorDistance(ink, median(near)) * 0.45f).coerceIn(18f, 60f)
        val samples = ArrayList<IntArray>()
        fun side(index: Int, length: Int, at: (Int, Int) -> Pair<Int, Int>): Array<FloatArray>? {
            val colors = arrayOfNulls<Int>(length)
            for (i in 0 until length) {
                val found = ArrayList<Int>(band)
                for (d in 0 until band) {
                    val (x, y) = at(i, d)
                    if (!px.inside(x, y)) continue
                    val c = px[x, y]
                    if (colorDistance(c, ink) <= tolerance) continue
                    found.add(c)
                    if ((i + d) % 3 == 0) samples.add(intArrayOf(index, i, c))
                }
                if (found.isNotEmpty()) colors[i] = median(found)
            }
            val known = (0 until length).filter { colors[it] != null }
            if (known.size < max(1, length / 4)) return null
            var next = 0
            val full = IntArray(length) { i ->
                while (next < known.size - 1 && known[next + 1] <= i) next++
                val p = known[next]
                val q = if (p >= i || next == known.size - 1) p else known[next + 1]
                val cp = colors[p]!!
                if (p == q) cp else {
                    val f = (i - p).toFloat() / (q - p)
                    val cq = colors[q]!!
                    rgb((red(cp) + (red(cq) - red(cp)) * f).toInt(), (green(cp) + (green(cq) - green(cp)) * f).toInt(),
                        (blue(cp) + (blue(cq) - blue(cp)) * f).toInt())
                }
            }
            // A median over a short stretch takes out pieces of letters that slipped through
            return Array(3) { ch ->
                FloatArray(length) { i ->
                    val part = IntArray(9) { channel(full[(i + it - 4).coerceIn(0, length - 1)], ch) }
                    part.sort()
                    part[4].toFloat()
                }
            }
        }
        var top = side(0, w) { i, d -> (box.l + i) to (box.t - gap - d) }
        var bottom = side(1, w) { i, d -> (box.l + i) to (box.b - 1 + gap + d) }
        var left = side(2, h) { i, d -> (box.l - gap - d) to (box.t + i) }
        var right = side(3, h) { i, d -> (box.r - 1 + gap + d) to (box.t + i) }
        top = top ?: bottom
        bottom = bottom ?: top
        left = left ?: right
        right = right ?: left
        if (top == null || bottom == null || left == null || right == null || samples.size < 16) return null
        val sides = arrayOf(top, bottom, left, right)
        // Calm means the samples lie close to the smoothed edges and the edges meet at the corners
        val off = samples.map { s ->
            var v = 0f
            for (ch in 0 until 3) v = max(v, abs(channel(s[2], ch) - sides[s[0]][ch][s[1]]))
            v
        }.sorted()
        if (off[(off.size * 0.85f).toInt().coerceAtMost(off.size - 1)] > 13f) return null
        for (ch in 0 until 3) {
            if (abs(top[ch][0] - left[ch][0]) > 36f || abs(top[ch][w - 1] - right[ch][0]) > 36f ||
                abs(bottom[ch][0] - left[ch][h - 1]) > 36f || abs(bottom[ch][w - 1] - right[ch][h - 1]) > 36f) return null
        }
        val grain = (off.sum() / off.size * 0.7f).coerceAtMost(5f)
        val corner = Array(3) { ch ->
            floatArrayOf((top[ch][0] + left[ch][0]) / 2, (top[ch][w - 1] + right[ch][0]) / 2,
                (bottom[ch][0] + left[ch][h - 1]) / 2, (bottom[ch][w - 1] + right[ch][h - 1]) / 2)
        }
        val random = java.util.Random(7)
        val out = IntArray(w * h)
        val value = FloatArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            val u = x.toFloat() / (w - 1)
            val v = y.toFloat() / (h - 1)
            val noise = if (grain > 0.6f) (random.nextGaussian() * grain).toFloat() else 0f
            for (ch in 0 until 3) {
                val c = corner[ch]
                value[ch] = (1 - v) * top[ch][x] + v * bottom[ch][x] + (1 - u) * left[ch][y] + u * right[ch][y] -
                    ((1 - u) * (1 - v) * c[0] + u * (1 - v) * c[1] + (1 - u) * v * c[2] + u * v * c[3]) + noise
            }
            out[y * w + x] = rgb(value[0].toInt(), value[1].toInt(), value[2].toInt())
        }
        return out
    }

    /**
     * The border round the letters, when they have one: the fill and border colours, or null.
     * A soft edge is only a mix of letter and background; a border is a colour of its own.
     */
    fun outline(px: Px, glyphs: Glyphs): Pair<Int, Int>? {
        val w = glyphs.box.w
        val h = glyphs.box.h
        fun colorAt(i: Int) = px[glyphs.box.l + i % w, glyphs.box.t + i / w]
        var inner = glyphs.mask
        val edge = ArrayList<Int>()
        repeat(max(2, (h * 0.07f).toInt())) { round ->
            val next = inner.copyOf()
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (!inner[i]) continue
                val rim = x == 0 || y == 0 || x == w - 1 || y == h - 1 || !inner[i - 1] || !inner[i + 1] || !inner[i - w] || !inner[i + w]
                if (rim) {
                    next[i] = false
                    if (round == 0) edge.add(colorAt(i))
                }
            }
            inner = next
        }
        val deep = inner.indices.filter { inner[it] }.map { colorAt(it) }
        if (deep.size < 30 || edge.size < 30) return null
        val fill = median(deep)
        val border = median(edge)
        val background = glyphs.plane.color(glyphs.box.cx, glyphs.box.cy)
        val apart = colorDistance(fill, border)
        val own = apart + colorDistance(border, background) - colorDistance(fill, background)
        // The letters must stand out from the background themselves: a fill that is the background
        // colour means the strokes were not found, and the text colour would wrongly become white
        val stands = colorDistance(fill, background) > 90f
        return if (apart > 90f && own > 90f && stands) fill to border else null
    }

    /** Pixels shut in by the letters (the inside of an outlined stroke, the eye of an o) are part of them. */
    private fun fillHoles(mask: BooleanArray, w: Int, h: Int): BooleanArray {
        val outside = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var top = 0
        fun push(x: Int, y: Int) {
            val i = y * w + x
            if (!mask[i] && !outside[i]) { outside[i] = true; stack[top++] = i }
        }
        for (x in 0 until w) { push(x, 0); push(x, h - 1) }
        for (y in 0 until h) { push(0, y); push(w - 1, y) }
        while (top > 0) {
            val i = stack[--top]
            val x = i % w
            val y = i / w
            if (x > 0) push(x - 1, y)
            if (x < w - 1) push(x + 1, y)
            if (y > 0) push(x, y - 1)
            if (y < h - 1) push(x, y + 1)
        }
        // Only small holes are filled; a big enclosed area is picture, not part of a letter
        val out = mask.copyOf()
        val limit = max(30, w * h / 40)
        val seen = BooleanArray(w * h)
        for (start in 0 until w * h) {
            if (mask[start] || outside[start] || seen[start]) continue
            val members = ArrayList<Int>()
            var t = 0
            stack[t++] = start
            seen[start] = true
            while (t > 0) {
                val i = stack[--t]
                members.add(i)
                val x = i % w
                val y = i / w
                for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx !in 0 until w || ny !in 0 until h) continue
                    val j = ny * w + nx
                    if (!mask[j] && !outside[j] && !seen[j]) { seen[j] = true; stack[t++] = j }
                }
            }
            if (members.size <= limit) for (i in members) out[i] = true
        }
        return out
    }

    private fun otsu(histogram: IntArray, total: Int): Float {
        var sum = 0.0
        for (i in 0 until 256) sum += i * histogram[i].toDouble()
        var sumB = 0.0
        var wB = 0
        var best = 0.0
        var threshold = 0
        for (t in 0 until 256) {
            wB += histogram[t]
            if (wB == 0) continue
            val wF = total - wB
            if (wF == 0) break
            sumB += t * histogram[t].toDouble()
            val mB = sumB / wB
            val mF = (sum - sumB) / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) {
                best = between
                threshold = t
            }
        }
        return threshold.toFloat()
    }

    /** The mask grown by radius pixels, to take in the soft edges, outlines and halos of the letters. */
    fun grow(mask: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
        var current = mask
        repeat(radius) {
            val next = current.copyOf()
            for (y in 0 until h) for (x in 0 until w) {
                if (current[y * w + x]) continue
                loop@ for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx in 0 until w && ny in 0 until h && current[ny * w + nx]) {
                        next[y * w + x] = true
                        break@loop
                    }
                }
            }
            current = next
        }
        return current
    }

    /** How far the mask is grown around the letters: their soft edges, outlines and halos. */
    fun growRadius(lineHeight: Int): Int = max(1, (lineHeight * 0.08f).let { kotlin.math.round(it).toInt() }) + 1

    class Removal(val method: String, val spread: Float, val cloneRatio: Float = -1f)

    /**
     * Fills the masked pixels of the window so that the picture looks as if the letters were never there.
     * mask has the size of the window. A smooth background is rebuilt from its surroundings; a busy one
     * is covered with the most fitting piece taken from next to the hole.
     */
    fun remove(win: Px, mask: BooleanArray, reach: Int = 9, force: String = ""): Removal {
        val w = win.w
        val h = win.h
        // Pixels known to be background, next to the hole
        val dist = IntArray(w * h) { if (mask[it]) -1 else Int.MAX_VALUE }
        val queue = IntArray(w * h)
        var head = 0
        var tail = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (mask[i]) continue
            var next = false
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (nx in 0 until w && ny in 0 until h && mask[ny * w + nx]) next = true
            }
            if (next) { dist[i] = 1; queue[tail++] = i }
        }
        while (head < tail) {
            val i = queue[head++]
            if (dist[i] >= reach) continue
            val x = i % w
            val y = i / w
            for (dy in -1..1) for (dx in -1..1) {
                val nx = x + dx
                val ny = y + dy
                if (nx !in 0 until w || ny !in 0 until h) continue
                val j = ny * w + nx
                if (!mask[j] && dist[j] == Int.MAX_VALUE) { dist[j] = dist[i] + 1; queue[tail++] = j }
            }
        }
        val bandX = IntArray(tail)
        val bandY = IntArray(tail)
        val bandC = IntArray(tail)
        for (k in 0 until tail) { bandX[k] = queue[k] % w; bandY[k] = queue[k] / w; bandC[k] = win.data[queue[k]] }
        if (tail < 8) {
            // Nothing around to learn from: use the average of the whole window
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            for (i in 0 until w * h) if (!mask[i]) { r += red(win.data[i]); g += green(win.data[i]); b += blue(win.data[i]); n++ }
            val c = if (n > 0) rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()) else 0xFF808080.toInt()
            for (i in 0 until w * h) if (mask[i]) win.data[i] = c
            return Removal("average", 0f)
        }
        val plane = Plane.fit(bandX, bandY, bandC, tail)
        var spreadSum = 0f
        for (k in 0 until tail) {
            val dr = red(bandC[k]) - plane.at(0, bandX[k].toFloat(), bandY[k].toFloat())
            val dg = green(bandC[k]) - plane.at(1, bandX[k].toFloat(), bandY[k].toFloat())
            val db = blue(bandC[k]) - plane.at(2, bandX[k].toFloat(), bandY[k].toFloat())
            spreadSum += (dr * dr + dg * dg + db * db) / 3f
        }
        val spread = sqrt(spreadSum / tail)

        // The smooth rebuild: the plane plus a smoothly spread leftover from the edge of the hole
        val field = Array(3) { FloatArray(w * h) }
        for (i in 0 until w * h) {
            val x = (i % w).toFloat()
            val y = (i / w).toFloat()
            for (ch in 0 until 3) {
                val v = when (ch) { 0 -> red(win.data[i]); 1 -> green(win.data[i]); else -> blue(win.data[i]) }
                field[ch][i] = if (mask[i]) 0f else v - plane.at(ch, x, y)
            }
        }
        val holes = (0 until w * h).filter { mask[it] }.toIntArray()
        val sweeps = (60 + (w + h) / 3).coerceAtMost(220)
        repeat(sweeps) {
            for (i in holes) {
                val x = i % w
                val y = i / w
                for (ch in 0 until 3) {
                    var s = 0f
                    var n = 0
                    if (x > 0) { s += field[ch][i - 1]; n++ }
                    if (x < w - 1) { s += field[ch][i + 1]; n++ }
                    if (y > 0) { s += field[ch][i - w]; n++ }
                    if (y < h - 1) { s += field[ch][i + w]; n++ }
                    if (n > 0) field[ch][i] = s / n
                }
            }
        }
        val smooth = IntArray(w * h)
        for (i in holes) {
            val x = (i % w).toFloat()
            val y = (i / w).toFloat()
            smooth[i] = rgb(
                (plane.at(0, x, y) + field[0][i]).toInt(), (plane.at(1, x, y) + field[1][i]).toInt(),
                (plane.at(2, x, y) + field[2][i]).toInt()
            )
        }

        // Grain of the background, so that the smooth part does not look pasted in
        var hf = 0f
        var hfCount = 0
        for (k in 0 until tail) {
            val x = bandX[k]
            val y = bandY[k]
            if (x in 1 until w - 1 && y in 1 until h - 1 && !mask[y * w + x - 1] && !mask[y * w + x + 1] && !mask[(y - 1) * w + x] && !mask[(y + 1) * w + x]) {
                val here = luma(win.data[y * w + x])
                val around = (luma(win.data[y * w + x - 1]) + luma(win.data[y * w + x + 1]) + luma(win.data[(y - 1) * w + x]) + luma(win.data[(y + 1) * w + x])) / 4f
                hf += (here - around) * (here - around)
                hfCount++
            }
        }
        val grain = if (hfCount > 0) sqrt(hf / hfCount) * 0.8f else 0f

        var method = "smooth"
        var fill = smooth
        var ratio = -1f
        if (force == "clone" || (force == "" && spread > 9f)) {
            val found = cloneFill(win, mask, bandX, bandY, bandC, tail, holes)
            // A piece is only used when it explains its surroundings far better than the plain spread does
            if (found != null) ratio = found.cost / max(1f, 3f * spread * spread)
            val cloned = if (found != null && (force == "clone" || ratio < CLONE_LIMIT)) found.pixels else null
            if (cloned != null) {
                fill = cloned
                method = "clone"
                // Near the edge of the hole the clone gives way to the smooth fill, so that no seam shows
                val edge = IntArray(w * h) { Int.MAX_VALUE }
                val q = IntArray(holes.size)
                var qh = 0
                var qt = 0
                for (i in holes) {
                    val x = i % w
                    val y = i / w
                    var touches = false
                    if (x > 0 && !mask[i - 1]) touches = true
                    if (x < w - 1 && !mask[i + 1]) touches = true
                    if (y > 0 && !mask[i - w]) touches = true
                    if (y < h - 1 && !mask[i + w]) touches = true
                    if (touches) { edge[i] = 1; q[qt++] = i }
                }
                while (qh < qt) {
                    val i = q[qh++]
                    val x = i % w
                    val y = i / w
                    for ((dx, dy) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                        val nx = x + dx
                        val ny = y + dy
                        if (nx !in 0 until w || ny !in 0 until h) continue
                        val j = ny * w + nx
                        if (mask[j] && edge[j] == Int.MAX_VALUE) { edge[j] = edge[i] + 1; q[qt++] = j }
                    }
                }
                for (i in holes) {
                    val a = ((edge[i] - 1) / 3f).coerceIn(0f, 1f)
                    val c = fill[i]
                    val s = smooth[i]
                    fill[i] = rgb(
                        (red(c) * a + red(s) * (1 - a)).toInt(), (green(c) * a + green(s) * (1 - a)).toInt(),
                        (blue(c) * a + blue(s) * (1 - a)).toInt()
                    )
                }
            }
        }
        val random = java.util.Random(7)
        for (i in holes) {
            var c = fill[i]
            if (method == "smooth" && grain > 0.6f) {
                val n = (random.nextGaussian() * grain).toInt()
                c = rgb(red(c) + n, green(c) + n, blue(c) + n)
            }
            win.data[i] = c
        }
        return Removal(method, spread, ratio)
    }

    /** The piece of picture next to the hole that fits its surroundings best, shifted into the hole. */
    private class Clone(val pixels: IntArray, val cost: Float)

    private fun cloneFill(win: Px, mask: BooleanArray, bandX: IntArray, bandY: IntArray, bandC: IntArray, tail: Int, holes: IntArray): Clone? {
        if (holes.isEmpty()) return null
        var l = Int.MAX_VALUE
        var t = Int.MAX_VALUE
        var r = Int.MIN_VALUE
        var b = Int.MIN_VALUE
        for (i in holes) {
            val x = i % win.w
            val y = i / win.w
            l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y)
        }
        val mw = r - l + 1
        val mh = b - t + 1
        val stepX = max(2, mw / 6)
        val stepY = max(2, mh / 4)
        val samples = min(tail, 500)
        val every = max(1, tail / samples)
        var bestCost = Float.MAX_VALUE
        var bestDx = 0
        var bestDy = 0
        var dy = -4 * mh
        while (dy <= 4 * mh) {
            var dx = -3 * mw
            while (dx <= 3 * mw) {
                val overlaps = abs(dx) < mw + 2 && abs(dy) < mh + 2
                if (!overlaps) {
                    var cost = 0f
                    var used = 0
                    var ok = true
                    var k = 0
                    while (k < tail) {
                        val sx = bandX[k] + dx
                        val sy = bandY[k] + dy
                        if (!win.inside(sx, sy) || mask[sy * win.w + sx]) { ok = false; break }
                        val a = bandC[k]
                        val c = win.data[sy * win.w + sx]
                        val dr = (red(a) - red(c)).toFloat()
                        val dg = (green(a) - green(c)).toFloat()
                        val db = (blue(a) - blue(c)).toFloat()
                        cost += dr * dr + dg * dg + db * db
                        used++
                        k += every
                    }
                    if (ok && used > 0) {
                        cost /= used
                        if (cost < bestCost) { bestCost = cost; bestDx = dx; bestDy = dy }
                    }
                }
                dx += stepX
            }
            dy += stepY
        }
        if (bestCost == Float.MAX_VALUE) return null
        // Brightness of the piece is matched to the surroundings of the hole
        var offR = 0f; var offG = 0f; var offB = 0f; var n = 0
        var k = 0
        while (k < tail) {
            val c = win.data[(bandY[k] + bestDy) * win.w + bandX[k] + bestDx]
            offR += red(bandC[k]) - red(c); offG += green(bandC[k]) - green(c); offB += blue(bandC[k]) - blue(c)
            n++
            k += every
        }
        offR /= n; offG /= n; offB /= n
        val out = IntArray(win.w * win.h)
        for (i in holes) {
            val x = i % win.w + bestDx
            val y = i / win.w + bestDy
            if (!win.inside(x, y) || mask[y * win.w + x]) return null
            val c = win.data[y * win.w + x]
            out[i] = rgb((red(c) + offR).toInt(), (green(c) + offG).toInt(), (blue(c) + offB).toInt())
        }
        return Clone(out, bestCost)
    }

    /** What the letters of a group of lines look like. */
    data class Look(
        val color: Int,
        val background: Int,
        /** The box around the letters themselves, in the pixels of the picture. */
        val ink: Box,
        /** Thickness of the strokes as a share of the height of a line of letters. */
        val weight: Float,
        /** How much thinner the horizontal strokes are than the vertical ones; small for serif letters. */
        val contrast: Float,
        /** Clockwise degrees. */
        val angle: Float,
        val lines: Int,
        /** Distance between lines as a multiple of the height of a line of letters; 0 for one line. */
        val lineGap: Float,
        /** 0 left, 1 centre, 2 right. */
        val align: Int,
        /** Height of one line of letters along the turned text, in pixels. */
        val lineHeight: Float,
        /** Width of the widest line, in pixels. */
        val textWidth: Float,
        /** Colour of the border round the letters, 0 without one. */
        val border: Int = 0,
        /** The letters of the widest line as a grid, to compare with the fonts of the app. */
        val shape: InkShape? = null
    )

    /** Looks at the letters inside the lines (each a box) and describes how they are written. */
    fun analyze(px: Px, lineBoxes: List<Box>): Look {
        var union = lineBoxes.first()
        for (b in lineBoxes) union = union.union(b)
        val perLine = lineBoxes.map { glyphMask(px, it) }
        // Ink boxes per line
        val inks = perLine.map { g ->
            var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = Int.MIN_VALUE; var b = Int.MIN_VALUE
            for (y in 0 until g.box.h) for (x in 0 until g.box.w) if (g.mask[y * g.box.w + x]) {
                l = min(l, g.box.l + x); r = max(r, g.box.l + x + 1); t = min(t, g.box.t + y); b = max(b, g.box.t + y + 1)
            }
            if (l == Int.MAX_VALUE) g.box else Box(l, t, r, b)
        }
        var ink = inks.first()
        for (b in inks) ink = ink.union(b)

        // Colour: the strongest part of the letters
        val strong = ArrayList<Int>()
        var maxD = 1f
        perLine.forEach { g -> for (i in g.mask.indices) if (g.mask[i] && g.distance[i] > maxD) maxD = g.distance[i] }
        perLine.forEach { g ->
            for (i in g.mask.indices) if (g.mask[i] && g.distance[i] >= maxD * 0.6f) {
                strong.add(px[g.box.l + i % g.box.w, g.box.t + i / g.box.w])
            }
        }
        val color = if (strong.isEmpty()) 0xFF000000.toInt() else median(strong)
        val centre = perLine.first().plane.color(union.cx, union.cy)

        // Weight and contrast of the strokes
        var area = 0
        var edge = 0
        val horizontal = ArrayList<Int>()
        val vertical = ArrayList<Int>()
        for (g in perLine) {
            val w = g.box.w
            val h = g.box.h
            for (y in 0 until h) {
                var run = 0
                for (x in 0..w) {
                    val on = x < w && g.mask[y * w + x]
                    if (on) run++ else { if (run > 0) horizontal.add(run); run = 0 }
                }
            }
            for (x in 0 until w) {
                var run = 0
                for (y in 0..h) {
                    val on = y < h && g.mask[y * w + x]
                    if (on) run++ else { if (run > 0) vertical.add(run); run = 0 }
                }
            }
            for (y in 0 until h) for (x in 0 until w) if (g.mask[y * w + x]) {
                area++
                val border = x == 0 || y == 0 || x == w - 1 || y == h - 1 ||
                    !g.mask[y * w + x - 1] || !g.mask[y * w + x + 1] || !g.mask[(y - 1) * w + x] || !g.mask[(y + 1) * w + x]
                if (border) edge++
            }
        }
        val stroke = if (edge > 0) 2f * area / edge else 0f
        val contrast = if (horizontal.size > 4 && vertical.size > 4) {
            val v = percentile(vertical, 0.3f).toFloat()
            val hz = percentile(horizontal, 0.3f).toFloat()
            (v / max(1f, hz)).coerceIn(0.1f, 2f)
        } else 1f

        // Angle: the turn that makes the rows of letters sharpest
        val points = ArrayList<IntArray>()
        val stride = max(1, area / 3500)
        var counter = 0
        for (g in perLine) for (y in 0 until g.box.h) for (x in 0 until g.box.w) if (g.mask[y * g.box.w + x]) {
            if (counter++ % stride == 0) points.add(intArrayOf(g.box.l + x, g.box.t + y))
        }
        val angle = if (points.size < 30) 0f else bestAngle(points)
        // The height of a line of letters is measured along the turned text, not along the picture
        val turn = Math.toRadians(angle.toDouble())
        val heights = perLine.map { g ->
            var lo = Double.MAX_VALUE
            var hi = -Double.MAX_VALUE
            for (y in 0 until g.box.h) for (x in 0 until g.box.w) if (g.mask[y * g.box.w + x]) {
                val v = (g.box.t + y) * cos(turn) - (g.box.l + x) * sin(turn)
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
            if (hi < lo) 1f else (hi - lo + 1).toFloat()
        }
        val lineHeight = heights.average().toFloat().coerceAtLeast(1f)

        // Lines: gap and alignment
        var gap = 0f
        if (inks.size > 1) {
            val centers = inks.map { it.cy }.sorted()
            var s = 0f
            for (i in 1 until centers.size) s += centers[i] - centers[i - 1]
            gap = (s / (centers.size - 1)) / lineHeight
        }
        var align = 1
        if (inks.size > 1) {
            val lefts = inks.map { it.l.toFloat() }
            val rights = inks.map { it.r.toFloat() }
            val centers = inks.map { it.cx }
            val sl = spreadOf(lefts)
            val sr = spreadOf(rights)
            val sc = spreadOf(centers)
            align = when {
                sl <= sc && sl <= sr -> 0
                sr <= sc && sr <= sl -> 2
                else -> 1
            }
        }
        val widest = perLine.maxByOrNull { it.box.w }!!
        val bordered = outline(px, widest)
        return Look(bordered?.first ?: color, centre, ink, stroke / lineHeight, contrast, angle, inks.size, gap, align, lineHeight,
            inks.maxOf { it.w }.toFloat(), bordered?.second ?: 0, InkShape.of(widest.mask, widest.box.w, widest.box.h, angle))
    }

    private fun spreadOf(values: List<Float>): Float {
        val mean = values.average().toFloat()
        return sqrt(values.map { (it - mean) * (it - mean) }.average().toFloat())
    }

    private fun median(colors: List<Int>): Int {
        val r = colors.map { red(it) }.sorted()
        val g = colors.map { green(it) }.sorted()
        val b = colors.map { blue(it) }.sorted()
        return rgb(r[r.size / 2], g[g.size / 2], b[b.size / 2])
    }

    private fun percentile(values: List<Int>, share: Float): Int {
        val sorted = values.sorted()
        return sorted[(sorted.size * share).toInt().coerceIn(0, sorted.size - 1)]
    }

    private fun bestAngle(points: List<IntArray>): Float {
        fun sharpness(deg: Float): Double {
            val a = Math.toRadians(deg.toDouble())
            val c = cos(a)
            val s = sin(a)
            var minY = Double.MAX_VALUE
            var maxY = -Double.MAX_VALUE
            val ys = DoubleArray(points.size)
            for (i in points.indices) {
                val y = points[i][1] * c - points[i][0] * s
                ys[i] = y
                if (y < minY) minY = y
                if (y > maxY) maxY = y
            }
            val bins = IntArray((maxY - minY).toInt() + 2)
            for (y in ys) bins[(y - minY).toInt()]++
            var sum = 0.0
            for (b in bins) sum += b.toDouble() * b
            return sum
        }
        var best = 0f
        var bestScore = -1.0
        var deg = -25f
        while (deg <= 25f) {
            val s = sharpness(deg)
            if (s > bestScore) { bestScore = s; best = deg }
            deg += 0.5f
        }
        var fine = best - 0.5f
        while (fine <= best + 0.5f) {
            val s = sharpness(fine)
            if (s > bestScore) { bestScore = s; best = fine }
            fine += 0.1f
        }
        // A text that is level to within a hair is taken as level
        return if (abs(best) < 0.4f) 0f else best
    }

    @Suppress("unused")
    private fun slope(dx: Float, dy: Float): Float = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
}

/** The letters of one line as a small grid, 32 rows high, each cell the share of it that is ink. */
class InkShape(val width: Int, val cells: FloatArray, val ratio: Float) {
    companion object {
        const val ROWS = 32

        /** From a mask; angle turns the line level first. */
        fun of(mask: BooleanArray, w: Int, h: Int, angle: Float): InkShape? {
            val a = Math.toRadians(angle.toDouble())
            val c = cos(a).toFloat()
            val s = sin(a).toFloat()
            val xs = FloatArray(w * h)
            val ys = FloatArray(w * h)
            var left = Float.MAX_VALUE
            var right = -Float.MAX_VALUE
            var top = Float.MAX_VALUE
            var bottom = -Float.MAX_VALUE
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                xs[i] = x * c + y * s
                ys[i] = y * c - x * s
                if (!mask[i]) continue
                left = min(left, xs[i]); right = max(right, xs[i]); top = min(top, ys[i]); bottom = max(bottom, ys[i])
            }
            if (right <= left || bottom <= top) return null
            val bw = right - left + 1
            val bh = bottom - top + 1
            val columns = (ROWS * bw / bh).toInt().coerceIn(8, 640)
            val ink = FloatArray(columns * ROWS)
            val all = FloatArray(columns * ROWS)
            for (i in 0 until w * h) {
                val gx = ((xs[i] - left) / bw * columns).toInt()
                val gy = ((ys[i] - top) / bh * ROWS).toInt()
                if (gx !in 0 until columns || gy !in 0 until ROWS || xs[i] < left || ys[i] < top) continue
                val cell = gy * columns + gx
                all[cell] += 1f
                if (mask[i]) ink[cell] += 1f
            }
            for (i in ink.indices) if (all[i] > 0) ink[i] = ink[i] / all[i]
            return InkShape(columns, ink, bw / bh)
        }
    }

    /** 0 nothing alike, 1 the same. */
    fun likeness(other: InkShape): Float {
        var both = 0f
        var either = 0f
        var mine = 0f
        var theirs = 0f
        for (y in 0 until ROWS) for (x in 0 until width) {
            val a = cells[y * width + x]
            val b = other.cells[y * other.width + (x * other.width / width).coerceAtMost(other.width - 1)]
            both += min(a, b)
            either += max(a, b)
            mine += a
            theirs += b
        }
        if (either <= 0f) return 0f
        val shape = both / either
        val wide = min(ratio, other.ratio) / max(ratio, other.ratio)
        val dark = min(mine, theirs) / max(1f, max(mine, theirs))
        return shape * 0.55f + wide * 0.25f + dark * 0.2f
    }
}

/** Picks the nearest font among those of the app for a text that looks like the given one. */
object SmartFonts {
    /** Returns the index of the font (as in TextRender) and the thickness 100 to 900, or 0 for a font that has only one. */
    fun choose(look: SmartPixels.Look, script: Int): Pair<Int, Int> {
        val serif = look.contrast < 0.62f
        val thick = look.weight
        val wght = (450 + (thick - 0.16f) / 0.09f * 300f).toInt().coerceIn(250, 900)
        val heavy = thick > 0.27f
        return when (script) {
            1 -> when {
                heavy -> 1 to 0
                serif -> (if (thick > 0.2f) 4 else 3) to wght
                thick > 0.215f -> 14 to wght
                else -> 0 to wght
            }
            2 -> 0 to wght
            else -> when {
                heavy -> 13 to 0
                serif -> 11 to wght
                thick > 0.215f -> 14 to wght
                else -> 0 to wght
            }
        }
    }
}
