package com.example.videoeditor

import kotlin.math.abs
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

    /** Small copies of the depth, for [shadeDepth]. */
    private var coarse = FloatArray(0)
    private var blurred = FloatArray(0)
    private var columnAt = IntArray(0)
    private var columnMix = FloatArray(0)
    private var lines = emptyArray<FloatArray>()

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

    /**
     * Darkens what lies behind its surroundings: corners, gaps between leaves and the ground round an item.
     * Each pixel's depth is compared with the average around it. One over depth changes evenly across a flat
     * surface, so floors and walls stay as they are. Where the colour has already been shown (the ground,
     * when helpers are drawn over it) the darkening is left as a see-through shade.
     */
    fun shadeDepth(strength: Float = 1f) {
        if (strength <= 0f || w < 8 || h < 8) return
        val cw = (w + COARSE - 1) / COARSE
        val ch = (h + COARSE - 1) / COARSE
        val n = cw * ch
        if (coarse.size < n) {
            coarse = FloatArray(n)
            blurred = FloatArray(n)
        }
        val radius = max(1, min(cw, ch) / 40)
        val small = coarse
        val around = blurred
        CgiWorkers.run(ch, threads) { cy, _ ->
            val at = cy * cw
            java.util.Arrays.fill(small, at, at + cw, 0f)
            val top = cy * COARSE
            val bottom = min(h, top + COARSE)
            for (y in top until bottom) {
                var i = y * w
                for (x in 0 until w) small[at + x / COARSE] += zb[i++]
            }
            val tall = bottom - top
            for (cx in 0 until cw) small[at + cx] /= (tall * min(COARSE, w - cx * COARSE)).toFloat()
        }
        // Average along rows, then along columns. The window narrows evenly at the edges, so it stays centred
        CgiWorkers.run(ch, threads) { cy, _ ->
            val at = cy * cw
            for (cx in 0 until cw) {
                val r = min(radius, min(cx, cw - 1 - cx))
                var sum = 0f
                for (k in -r..r) sum += small[at + cx + k]
                around[at + cx] = sum / (2 * r + 1)
            }
        }
        CgiWorkers.run(cw, threads) { cx, _ ->
            for (cy in 0 until ch) {
                val r = min(radius, min(cy, ch - 1 - cy))
                var sum = 0f
                for (k in -r..r) sum += around[(cy + k) * cw + cx]
                small[cy * cw + cx] = sum / (2 * r + 1)
            }
        }
        // Where each column of pixels falls between the blocks. Past the first and last block centres the line
        // through them is carried on, so a flat surface stays flat right up to the edge
        if (columnAt.size < w) {
            columnAt = IntArray(w)
            columnMix = FloatArray(w)
        }
        for (x in 0 until w) {
            val gx = (x + 0.5f) / COARSE - 0.5f
            columnAt[x] = gx.toInt().coerceIn(0, cw - 2)
            columnMix[x] = gx - columnAt[x]
        }
        val from = columnAt
        val mix = columnMix
        val rows = min(h, threads * 4)
        if (lines.size < threads || lines[0].size < cw) lines = Array(threads) { FloatArray(cw) }
        CgiWorkers.run(rows, threads) { band, lane ->
            val line = lines[lane]
            for (y in h * band / rows until h * (band + 1) / rows) {
                val gy = (y + 0.5f) / COARSE - 0.5f
                val y0 = gy.toInt().coerceIn(0, ch - 2)
                val y1 = y0 + 1
                val fy = gy - y0
                // The averages along this row of pixels
                for (cx in 0 until cw) {
                    val top = small[y0 * cw + cx]
                    line[cx] = top + (small[y1 * cw + cx] - top) * fy
                }
                var i = y * w
                for (x in 0 until w) {
                    val z = zb[i]
                    if (z > 0f) {
                        val c = from[x]
                        val here = line[c] + (line[c + 1] - line[c]) * mix[x]
                        if (here > z * (1f + DEPTH_SLACK)) {
                            val dark = min(DEPTH_MOST, (here / z - 1f - DEPTH_SLACK) * DEPTH_GAIN) * strength
                            val p = pix[i]
                            pix[i] = if (p ushr 24 == 0) {
                                (dark * 255f).toInt() shl 24
                            } else {
                                val keep = ((1f - dark) * 256f).toInt()
                                (p and (0xFF shl 24)) or
                                    ((((p shr 16) and 255) * keep shr 8) shl 16) or
                                    ((((p shr 8) and 255) * keep shr 8) shl 8) or
                                    ((p and 255) * keep shr 8)
                            }
                        }
                    }
                    i++
                }
            }
        }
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
            val row0 = max(from, ceil(y0 - EDGE).toInt())
            val row1 = min(to - 1, ceil(y2 - EDGE).toInt() - 1)
            if (row0 > row1) return

            val color0 = f.color[c + i0]
            val color1 = f.color[c + i1]
            val color2 = f.color[c + i2]
            val solid = mode == MODE_OPAQUE && (color0 and color1 and color2) ushr 24 == 255
            val flat = solid && color0 == color1 && color1 == color2
            val z0 = f.invZ[c + i0]
            val z1 = f.invZ[c + i1]
            val z2 = f.invZ[c + i2]

            // A picture on the triangle: its coordinates divided by depth change evenly across the screen
            val picture = if (mode == MODE_COVER) 0 else f.picture[t].toInt()
            if (picture != 0) wear(f, t, picture, i0, i1, i2, x0, y0, x1, y1, x2, y2, z0, z1, z2)
            val plain = flat && picture == 0
            if (mode != MODE_COVER && !plain) {
                for (k in 0..3) {
                    val shift = 24 - k * 8
                    corner[k] = ((color0 ushr shift) and 0xFF).toFloat()
                    corner[4 + k] = ((color1 ushr shift) and 0xFF).toFloat()
                    corner[8 + k] = ((color2 ushr shift) and 0xFF).toFloat()
                }
            }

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
                val px0 = max(0, ceil(left - EDGE).toInt())
                val px1 = min(w - 1, ceil(right - EDGE).toInt() - 1)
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
                if (plain) {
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
                if (picture != 0) {
                    val ua = uz0 + (uz2 - uz0) * tl
                    val va = vz0 + (vz2 - vz0) * tl
                    val us = if (upper) uz0 + (uz1 - uz0) * ts else uz1 + (uz2 - uz1) * ts
                    val vs = if (upper) vz0 + (vz1 - vz0) * ts else vz1 + (vz2 - vz1) * ts
                    val uLeft = if (swapped) us else ua
                    val vLeft = if (swapped) vs else va
                    val du = ((if (swapped) ua else us) - uLeft) * inv
                    val dv = ((if (swapped) va else vs) - vLeft) * inv
                    val off = px0 + 0.5f - left
                    texturedRow(at, n, z, dz, uLeft + du * off, du, vLeft + dv * off, dv, off, inv, mode, solid)
                } else if (solid) {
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

        // The picture of the triangle being filled
        private var data = IntArray(1)
        private var bits = 0
        private var shift = 16
        private var mask2 = 0
        private var soft = false
        private var toSunU = 0
        private var toSunV = 0
        private var depthOfRelief = 0
        private var uz0 = 0f
        private var uz1 = 0f
        private var uz2 = 0f
        private var vz0 = 0f
        private var vz1 = 0f
        private var vz2 = 0f

        /** Picks the copy of the picture whose texels are about the size of a pixel, and prepares its use. */
        private fun wear(
            f: CgiFrame, t: Int, picture: Int, i0: Int, i1: Int, i2: Int,
            x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, z0: Float, z1: Float, z2: Float
        ) {
            val uv = f.uv
            val b = t * 6
            val u0 = uv[b + i0 * 2]; val v0 = uv[b + i0 * 2 + 1]
            val u1 = uv[b + i1 * 2]; val v1 = uv[b + i1 * 2 + 1]
            val u2 = uv[b + i2 * 2]; val v2 = uv[b + i2 * 2 + 1]
            uz0 = u0 * z0; uz1 = u1 * z1; uz2 = u2 * z2
            vz0 = v0 * z0; vz1 = v1 * z1; vz2 = v2 * z2
            val pixels = abs((x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0))
            val texels = abs((u1 - u0) * (v2 - v0) - (u2 - u0) * (v1 - v0))
            val ratio = texels / max(1e-3f, pixels)
            // Texels per pixel along one side is the square root of the ratio of the areas
            val level = if (ratio < 2f) 0 else min(CgiPicture.LEVELS - 1, (Math.getExponent(ratio * 2f)) / 2)
            data = CgiSurface.picture(picture).levels[level]
            bits = CgiPicture.BITS - level
            shift = 16 + level
            mask2 = (1 shl bits) - 1
            soft = ratio < 0.45f
            val r = t * 3
            val reach = 1.6f * (1 shl level) * 65536f
            toSunU = (f.relief[r] * reach).toInt()
            toSunV = (f.relief[r + 1] * reach).toInt()
            // Height differences become brightness; finer copies of the picture have smaller differences
            depthOfRelief = (f.relief[r + 2] * 256f * (if (soft) 1.6f else 1f)).toInt()
        }

        /** The texel at fixed-point place ([u], [v]), blended with its neighbours when the picture is enlarged. */
        private fun texel(u: Int, v: Int): Int {
            val m = mask2
            if (!soft) return data[(((v shr shift) and m) shl bits) or ((u shr shift) and m)]
            val us = u - (1 shl (shift - 1))
            val vs = v - (1 shl (shift - 1))
            val x = (us shr shift) and m
            val y = (vs shr shift) and m
            val x1 = (x + 1) and m
            val row0 = y shl bits
            val row1 = ((y + 1) and m) shl bits
            val fx = (us ushr (shift - 8)) and 255
            val fy = (vs ushr (shift - 8)) and 255
            return blend(blend(data[row0 or x], data[row0 or x1], fx), blend(data[row1 or x], data[row1 or x1], fx), fy)
        }

        /** Mixes two packed texels, [f] parts of 256 of the second, all four bytes at once. */
        private fun blend(a: Int, b: Int, f: Int): Int {
            val low = (((a and 0x00FF00FF) * (256 - f) + (b and 0x00FF00FF) * f) ushr 8) and 0x00FF00FF
            val high = (((a ushr 8) and 0x00FF00FF) * (256 - f) + ((b ushr 8) and 0x00FF00FF) * f) and 0xFF00FF00.toInt()
            return low or high
        }

        /**
         * One row of a triangle that wears a picture. [uz], [vz] are the coordinates divided by depth at the
         * first pixel and [z] one over depth; the true coordinates are found every few pixels and stepped between.
         */
        private fun texturedRow(
            at: Int, n: Int, z: Float, dz: Float, uz: Float, duz: Float, vz: Float, dvz: Float,
            offset: Float, inv: Float, mode: Int, solid: Boolean
        ) {
            val depth = zb
            val out = pix
            var k = 0
            var w0 = 1f / max(1e-9f, z)
            var u = (uz * w0 * 65536f).toInt()
            var v = (vz * w0 * 65536f).toInt()
            var r = 0
            var g = 0
            var bl = 0
            var dr = 0
            var dg = 0
            var db = 0
            if (solid) {
                val t0 = (offset * inv).coerceIn(0f, 1f)
                val t1 = ((offset + n) * inv).coerceIn(0f, 1f)
                r = fixed(1, t0)
                g = fixed(2, t0)
                bl = fixed(3, t0)
                if (n > 0) {
                    dr = (fixed(1, t1) - r) / n
                    dg = (fixed(2, t1) - g) / n
                    db = (fixed(3, t1) - bl) / n
                }
            }
            while (k <= n) {
                val run = min(PERSPECTIVE_STEP, n - k + 1)
                val stop = k + run
                w0 = 1f / max(1e-9f, z + dz * stop)
                val uEnd = ((uz + duz * stop) * w0 * 65536f).toInt()
                val vEnd = ((vz + dvz * stop) * w0 * 65536f).toInt()
                val du = (uEnd - u) / run
                val dv = (vEnd - v) / run
                while (k < stop) {
                    val i = at + k
                    val d = z + dz * k
                    if (solid) {
                        if (d > depth[i]) {
                            depth[i] = d
                            out[i] = surfaced(r shr 16, g shr 16, bl shr 16, 255, u, v)
                        }
                        r += dr
                        g += dg
                        bl += db
                    } else if (d > depth[i] && !(mode == MODE_LAYER && d <= zl[i])) {
                        val t = ((offset + k) * inv).coerceIn(0f, 1f)
                        val alpha = clamp(start[0] + (end[0] - start[0]) * t)
                        if (alpha > 0) {
                            val c = surfaced(
                                clamp(start[1] + (end[1] - start[1]) * t), clamp(start[2] + (end[2] - start[2]) * t),
                                clamp(start[3] + (end[3] - start[3]) * t), 255, u, v
                            )
                            out[i] = over(out[i], (c shr 16) and 255, (c shr 8) and 255, c and 255, alpha)
                            if (alpha >= SOLID) {
                                if (mode == MODE_LAYER) zl[i] = d else depth[i] = d
                            }
                        }
                    }
                    u += du
                    v += dv
                    k++
                }
                u = uEnd
                v = vEnd
            }
        }

        /** The colour of a pixel with the picture's tint and relief on it. */
        private fun surfaced(r: Int, g: Int, b: Int, a: Int, u: Int, v: Int): Int {
            val t = texel(u, v)
            // Where the surface rises towards the sun, this spot faces away from it
            val lit = (((t ushr 24) - (texel(u + toSunU, v + toSunV) ushr 24)) * depthOfRelief) shr 8
            var cr: Int
            var cg: Int
            var cb: Int
            if (t and 0xFFFFFF == 0) {
                // A pale spot: as bright as the brightest part of the colour under it
                val m = max(r, max(g, b))
                cr = m
                cg = (m * 250) shr 8
                cb = (m * 236) shr 8
            } else {
                cr = (r * ((t shr 16) and 255)) shr 7
                cg = (g * ((t shr 8) and 255)) shr 7
                cb = (b * (t and 255)) shr 7
            }
            // Dark colours take less of the added light, so black stays black
            val add = (lit * (96 + ((cr + cg + cg + cb) shr 2))) shr 8
            cr += add
            cg += add
            cb += add
            if (cr > 255) cr = 255 else if (cr < 0) cr = 0
            if (cg > 255) cg = 255 else if (cg < 0) cg = 0
            if (cb > 255) cb = 255 else if (cb < 0) cb = 0
            return (a shl 24) or (cr shl 16) or (cg shl 8) or cb
        }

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

        /** The depth is averaged over blocks of this many pixels for [shadeDepth]. */
        const val COARSE = 4

        /** Differences in depth smaller than this part of the distance are left alone. */
        const val DEPTH_SLACK = 0.004f
        const val DEPTH_GAIN = 6f
        const val DEPTH_MOST = 0.3f

        /** Only marks the shadow mask. */
        const val MODE_COVER = 2

        /** The true picture coordinates are found this often along a row. */
        const val PERSPECTIVE_STEP = 16

        /**
         * Half a pixel, plus a little: the edge between two triangles can fall exactly on a pixel centre, and float
         * rounding would then send that pixel to neither triangle. The tolerance is the same for both, so it goes to one.
         */
        const val EDGE = 0.501f

        /** A pixel this opaque counts as solid and is written to the depth buffer. */
        const val SOLID = 250
    }
}
