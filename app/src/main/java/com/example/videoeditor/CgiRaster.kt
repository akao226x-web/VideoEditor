package com.example.videoeditor

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// A software z-buffer for the CGI triangles. Each pixel keeps the nearest surface as 1/depth, so the
// order triangles arrive in does not decide what is seen: items inside or behind others stay hidden.
// The picture is cut into bands of rows that several threads fill at once. A pixel belongs to one band,
// so the result is the same as with one thread. No Android types here, so the rules are tested on the JVM.

internal class CgiRaster(threads: Int = CgiWorkers.lanes) {
    private val threads = threads.coerceAtLeast(1)

    /** Width and height of the picture in pixels. */
    var w = 0
        private set
    var h = 0
        private set

    /** The colour of each pixel, ARGB, not premultiplied. */
    var pix = IntArray(0)
        private set

    /** Nearest opaque surface of each pixel as 1/depth; 0 means nothing was drawn. */
    var zb = FloatArray(0)
        private set

    /** Depth of the blend layer being drawn. */
    private var zl = FloatArray(0)

    /** Pixels in shadow, so overlapping shadow triangles darken a pixel only once. */
    private var mask = ByteArray(0)

    // Maps view coordinates to pixels of this picture: pixel = (view - origin) * scale
    private var ox = 0f
    private var oy = 0f
    private var kx = 1f
    private var ky = 1f

    /** The triangles of the pass being drawn, in drawing order, and the rows each one can touch. */
    private var list = IntArray(4096)
    private var first = IntArray(4096)
    private var last = IntArray(4096)

    private val scans = Array(this.threads) { Scan() }

    /**
     * Starts a new picture of [width] by [height] pixels: the colour and depth of every pixel are cleared.
     * Triangles are given in view coordinates; [originX], [originY] is the view point at the top-left pixel and
     * [scaleX], [scaleY] the pixels per view unit (0.5 for a half-size picture).
     */
    fun reset(width: Int, height: Int, originX: Float = 0f, originY: Float = 0f, scaleX: Float = 1f, scaleY: Float = 1f) {
        w = max(1, width)
        h = max(1, height)
        ox = originX
        oy = originY
        kx = scaleX
        ky = scaleY
        val n = w * h
        if (pix.size < n) {
            pix = IntArray(n)
            zb = FloatArray(n)
        }
        java.util.Arrays.fill(pix, 0, n, 0)
        java.util.Arrays.fill(zb, 0, n, 0f)
    }

    /** Clears the colour only, for the next pass on top of the picture so far. */
    fun clearColor() {
        java.util.Arrays.fill(pix, 0, w * h, 0)
    }

    /**
     * Draws the ground and then the shadows, which are one flat tint of [shadowAlpha] (0..255) however many
     * shadow triangles overlap. Returns the position in [CgiFrame.order] of the first triangle after them.
     */
    fun ground(f: CgiFrame, shadowAlpha: Int): Int {
        ensureList(f.count)
        var i = 0
        var n = 0
        while (i < f.count && layerAt(f, i) == CgiFrame.FLOOR) list[n++] = indexAt(f, i++)
        draw(f, n, MODE_OPAQUE)
        n = 0
        while (i < f.count && layerAt(f, i) == CgiFrame.SHADOW) list[n++] = indexAt(f, i++)
        shadows(f, n, shadowAlpha)
        return i
    }

    /** Draws the objects, which start at position [from]. Returns the position of the first triangle after them. */
    fun objects(f: CgiFrame, from: Int): Int {
        ensureList(f.count)
        var end = from
        while (end < f.count && layerAt(f, end) == CgiFrame.MAIN) end++
        var n = 0
        // Solid ones nearest first, so what lies behind them is rejected before its colour is worked out
        for (i in end - 1 downTo from) {
            val t = indexAt(f, i)
            if (isSolid(f, t)) list[n++] = t
        }
        // See-through ones afterwards, farthest first, so they blend in the right order
        for (i in from until end) {
            val t = indexAt(f, i)
            if (!isSolid(f, t)) list[n++] = t
        }
        draw(f, n, MODE_OPAQUE)
        return end
    }

    /**
     * Draws the blend layer that starts at position [from] onto a clear picture: it is hidden behind the solid
     * surfaces drawn so far and behind its own nearer parts. Returns the position of the first triangle after it.
     */
    fun blendLayer(f: CgiFrame, from: Int): Int {
        ensureList(f.count)
        clearColor()
        val size = w * h
        if (zl.size < size) zl = FloatArray(size)
        java.util.Arrays.fill(zl, 0, size, 0f)
        val layer = layerAt(f, from)
        var i = from
        var n = 0
        while (i < f.count && layerAt(f, i) == layer) list[n++] = indexAt(f, i++)
        draw(f, n, MODE_LAYER)
        return i
    }

    private fun indexAt(f: CgiFrame, i: Int): Int = (f.order[i] and CgiFrame.INDEX_MASK).toInt()
    private fun layerAt(f: CgiFrame, i: Int): Int = f.layer[indexAt(f, i)].toInt()

    private fun isSolid(f: CgiFrame, t: Int): Boolean {
        val c = t * 3
        return (f.color[c] and f.color[c + 1] and f.color[c + 2]) ushr 24 == 255
    }

    private fun ensureList(n: Int) {
        if (list.size >= n) return
        val size = max(n, list.size * 2)
        list = IntArray(size)
        first = IntArray(size)
        last = IntArray(size)
    }

    /** Finds the rows each listed triangle can touch, so a band skips the others at once. */
    private fun measure(f: CgiFrame, n: Int) {
        val xy = f.xy
        for (k in 0 until n) {
            val b = list[k] * 6
            val left = (minOf(xy[b], xy[b + 2], xy[b + 4]) - ox) * kx
            val right = (maxOf(xy[b], xy[b + 2], xy[b + 4]) - ox) * kx
            if (right <= 0f || left >= w) {
                first[k] = h
                last[k] = -1
                continue
            }
            val top = (minOf(xy[b + 1], xy[b + 3], xy[b + 5]) - oy) * ky
            val bottom = (maxOf(xy[b + 1], xy[b + 3], xy[b + 5]) - oy) * ky
            first[k] = max(0, ceil(top - 0.5f).toInt())
            last[k] = min(h - 1, ceil(bottom - 0.5f).toInt() - 1)
        }
    }

    /** Cuts the rows into bands, a few per thread so a fast core takes more of them. */
    private fun bands(work: (scan: Scan, from: Int, to: Int) -> Unit) {
        val count = if (threads == 1) 1 else min(h, threads * 4)
        CgiWorkers.run(count, threads) { i, lane -> work(scans[lane], h * i / count, h * (i + 1) / count) }
    }

    private fun draw(f: CgiFrame, n: Int, mode: Int) {
        if (n == 0) return
        measure(f, n)
        bands { scan, from, to ->
            for (k in 0 until n) if (first[k] < to && last[k] >= from) scan.triangle(f, list[k], mode, from, to)
        }
    }

    private fun shadows(f: CgiFrame, n: Int, alpha: Int) {
        if (n == 0) return
        val size = w * h
        if (mask.size < size) mask = ByteArray(size)
        measure(f, n)
        bands { scan, from, to ->
            for (k in 0 until n) if (first[k] < to && last[k] >= from) scan.triangle(f, list[k], MODE_COVER, from, to)
            for (i in from * w until to * w) {
                if (mask[i].toInt() == 0) continue
                mask[i] = 0
                pix[i] = over(pix[i], 0, 0, 0, alpha)
            }
        }
    }

    /** Fills triangles inside one band of rows. Each thread has its own. */
    private inner class Scan {
        // Colour of the three corners and of the two ends of a row: alpha, red, green, blue
        private val corner = FloatArray(12)
        private val start = FloatArray(4)
        private val end = FloatArray(4)

        fun triangle(f: CgiFrame, t: Int, mode: Int, from: Int, to: Int) {
            val xy = f.xy
            val b = t * 6
            val c = t * 3
            // Corners sorted from top to bottom
            var i0 = 0
            var i1 = 1
            var i2 = 2
            if (xy[b + i0 * 2 + 1] > xy[b + i1 * 2 + 1]) { val s = i0; i0 = i1; i1 = s }
            if (xy[b + i0 * 2 + 1] > xy[b + i2 * 2 + 1]) { val s = i0; i0 = i2; i2 = s }
            if (xy[b + i1 * 2 + 1] > xy[b + i2 * 2 + 1]) { val s = i1; i1 = i2; i2 = s }
            val x0 = (xy[b + i0 * 2] - ox) * kx
            val y0 = (xy[b + i0 * 2 + 1] - oy) * ky
            val x1 = (xy[b + i1 * 2] - ox) * kx
            val y1 = (xy[b + i1 * 2 + 1] - oy) * ky
            val x2 = (xy[b + i2 * 2] - ox) * kx
            val y2 = (xy[b + i2 * 2 + 1] - oy) * ky
            if (y2 - y0 < 1e-4f) return
            // Half-open: a pixel belongs to a triangle when its centre is at or after the top and before the
            // bottom, so a pixel on an edge shared by two triangles is drawn once, not twice
            val row0 = max(from, ceil(y0 - 0.5f).toInt())
            val row1 = min(to - 1, ceil(y2 - 0.5f).toInt() - 1)
            if (row0 > row1) return

            val color0 = f.color[c + i0]
            val color1 = f.color[c + i1]
            val color2 = f.color[c + i2]
            val solid = mode == MODE_OPAQUE && (color0 and color1 and color2) ushr 24 == 255
            val flat = solid && color0 == color1 && color1 == color2
            if (mode != MODE_COVER && !flat) {
                for (k in 0..3) {
                    val shift = 24 - k * 8
                    corner[k] = ((color0 ushr shift) and 0xFF).toFloat()
                    corner[4 + k] = ((color1 ushr shift) and 0xFF).toFloat()
                    corner[8 + k] = ((color2 ushr shift) and 0xFF).toFloat()
                }
            }
            val z0 = f.invZ[c + i0]
            val z1 = f.invZ[c + i1]
            val z2 = f.invZ[c + i2]

            val tall = 1f / (y2 - y0)
            val upperHeight = y1 - y0
            val lowerHeight = y2 - y1
            for (row in row0..row1) {
                val cy = row + 0.5f
                // The long edge runs from the top corner to the bottom one; the other side is one of two short edges
                val tl = (cy - y0) * tall
                val upper = cy < y1
                val height = if (upper) upperHeight else lowerHeight
                val ts = if (height > 1e-6f) ((cy - (if (upper) y0 else y1)) / height).coerceIn(0f, 1f) else 0f
                val xa = x0 + (x2 - x0) * tl
                val xb = if (upper) x0 + (x1 - x0) * ts else x1 + (x2 - x1) * ts
                val swapped = xb < xa
                val left = if (swapped) xb else xa
                val right = if (swapped) xa else xb
                val px0 = max(0, ceil(left - 0.5f).toInt())
                val px1 = min(w - 1, ceil(right - 0.5f).toInt() - 1)
                if (px0 > px1) continue
                val at = row * w + px0
                val n = px1 - px0
                if (mode == MODE_COVER) {
                    java.util.Arrays.fill(mask, at, at + n + 1, 1)
                    continue
                }
                val inv = if (right - left > 1e-6f) 1f / (right - left) else 0f
                val za = z0 + (z2 - z0) * tl
                val zs = if (upper) z0 + (z1 - z0) * ts else z1 + (z2 - z1) * ts
                val zLeft = if (swapped) zs else za
                val dz = ((if (swapped) za else zs) - zLeft) * inv
                val z = zLeft + dz * (px0 + 0.5f - left)
                if (flat) {
                    flatRow(at, n, z, dz, color0)
                    continue
                }
                for (k in 0..3) {
                    val long = corner[k] + (corner[8 + k] - corner[k]) * tl
                    val short = if (upper) corner[k] + (corner[4 + k] - corner[k]) * ts
                    else corner[4 + k] + (corner[8 + k] - corner[4 + k]) * ts
                    start[k] = if (swapped) short else long
                    end[k] = if (swapped) long else short
                }
                val t0 = ((px0 + 0.5f - left) * inv).coerceIn(0f, 1f)
                if (solid) {
                    // Fixed point (16 bits of fraction). Both ends lie inside the triangle, so no clamping is needed
                    val t1 = ((px1 + 0.5f - left) * inv).coerceIn(0f, 1f)
                    val r = fixed(1, t0)
                    val g = fixed(2, t0)
                    val bl = fixed(3, t0)
                    val dr = if (n > 0) (fixed(1, t1) - r) / n else 0
                    val dg = if (n > 0) (fixed(2, t1) - g) / n else 0
                    val db = if (n > 0) (fixed(3, t1) - bl) / n else 0
                    smoothRow(at, n, z, dz, r, dr, g, dg, bl, db)
                } else {
                    blendedRow(at, n, z, dz, px0 + 0.5f - left, inv, mode)
                }
            }
        }

        private fun fixed(k: Int, t: Float): Int = ((start[k] + (end[k] - start[k]) * t) * 65536f).toInt()

        private fun flatRow(at: Int, n: Int, z: Float, dz: Float, color: Int) {
            val depth = zb
            val out = pix
            for (k in 0..n) {
                val d = z + dz * k
                if (d > depth[at + k]) {
                    depth[at + k] = d
                    out[at + k] = color
                }
            }
        }

        private fun smoothRow(at: Int, n: Int, z: Float, dz: Float, r0: Int, dr: Int, g0: Int, dg: Int, b0: Int, db: Int) {
            val depth = zb
            val out = pix
            var r = r0
            var g = g0
            var b = b0
            for (k in 0..n) {
                val d = z + dz * k
                if (d > depth[at + k]) {
                    depth[at + k] = d
                    out[at + k] = (0xFF shl 24) or (r and 0xFF0000) or ((g shr 8) and 0xFF00) or (b shr 16)
                }
                r += dr
                g += dg
                b += db
            }
        }

        /** See-through pixels and blend layers: each pixel is tested, then blended over what is there. */
        private fun blendedRow(at: Int, n: Int, z: Float, dz: Float, offset: Float, inv: Float, mode: Int) {
            for (k in 0..n) {
                val i = at + k
                val d = z + dz * k
                if (d <= zb[i] || (mode == MODE_LAYER && d <= zl[i])) continue
                val t = ((offset + k) * inv).coerceIn(0f, 1f)
                val alpha = clamp(start[0] + (end[0] - start[0]) * t)
                if (alpha == 0) continue
                val r = clamp(start[1] + (end[1] - start[1]) * t)
                val g = clamp(start[2] + (end[2] - start[2]) * t)
                val b = clamp(start[3] + (end[3] - start[3]) * t)
                pix[i] = over(pix[i], r, g, b, alpha)
                if (alpha >= SOLID) {
                    if (mode == MODE_LAYER) zl[i] = d else zb[i] = d
                }
            }
        }
    }

    /** Source-over of one colour onto a pixel, keeping the alpha of both. */
    private fun over(dst: Int, r: Int, g: Int, b: Int, a: Int): Int {
        if (a >= 255) return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        val dA = (dst ushr 24) * (255 - a) / 255
        val outA = a + dA
        if (outA == 0) return 0
        val orr = (r * a + ((dst shr 16) and 0xFF) * dA) / outA
        val og = (g * a + ((dst shr 8) and 0xFF) * dA) / outA
        val ob = (b * a + (dst and 0xFF) * dA) / outA
        return (outA shl 24) or (orr shl 16) or (og shl 8) or ob
    }

    private fun clamp(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else v.toInt()

    private companion object {
        const val MODE_OPAQUE = 0
        const val MODE_LAYER = 1

        /** Only marks the shadow mask. */
        const val MODE_COVER = 2

        /** A pixel this opaque counts as solid and is written to the depth buffer. */
        const val SOLID = 250
    }
}
