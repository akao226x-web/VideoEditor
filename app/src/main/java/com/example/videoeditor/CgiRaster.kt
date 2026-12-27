package com.example.videoeditor

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

// A software z-buffer for the CGI triangles. Each pixel keeps the nearest surface as 1/depth, so the
// order triangles arrive in no longer decides what is seen: items inside or behind others stay hidden.
// No Android types here, so the rules can be tested on the JVM. One instance is used by one thread.

internal class CgiRaster {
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

    // One triangle: three vertices, each with x, y, colour and 1/depth
    private val sx = FloatArray(3)
    private val sy = FloatArray(3)
    private val sa = FloatArray(15)
    private val el = FloatArray(5)
    private val es = FloatArray(5)
    private val st = FloatArray(5)

    // Maps view coordinates to pixels of this picture: pixel = (view - origin) * scale
    private var ox = 0f
    private var oy = 0f
    private var kx = 1f
    private var ky = 1f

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

    /** Clears the depth of the blend layer, before its triangles are drawn. */
    fun clearLayerDepth() {
        val n = w * h
        if (zl.size < n) zl = FloatArray(n)
        java.util.Arrays.fill(zl, 0, n, 0f)
    }

    /**
     * Fills triangle [t] of [f] with the given [mode].
     * - [MODE_OPAQUE]: hidden where something nearer is drawn; a solid pixel becomes the nearest surface.
     * - [MODE_SHADOW]: blended over what is there, no depth test (shadows lie on the ground).
     * - [MODE_LAYER]: a blend layer; hidden behind the layer's own nearer pixels and behind opaque surfaces.
     * [alphaMul] scales the colour's alpha (shadows are faint).
     */
    fun triangle(f: CgiFrame, t: Int, mode: Int, alphaMul: Float) {
        if (pix.isEmpty()) return
        val xy = f.xy
        val col = f.color
        val iz = f.invZ
        val b = t * 6
        val c = t * 3
        put(0, xy[b], xy[b + 1], col[c], iz[c])
        put(1, xy[b + 2], xy[b + 3], col[c + 1], iz[c + 1])
        put(2, xy[b + 4], xy[b + 5], col[c + 2], iz[c + 2])
        if (sy[0] > sy[1]) swap(0, 1)
        if (sy[0] > sy[2]) swap(0, 2)
        if (sy[1] > sy[2]) swap(1, 2)
        fillSorted(mode, alphaMul)
    }

    private fun put(k: Int, x: Float, y: Float, color: Int, invZ: Float) {
        sx[k] = (x - ox) * kx
        sy[k] = (y - oy) * ky
        val b = k * 5
        sa[b] = invZ
        sa[b + 1] = (color ushr 24).toFloat()
        sa[b + 2] = ((color shr 16) and 0xFF).toFloat()
        sa[b + 3] = ((color shr 8) and 0xFF).toFloat()
        sa[b + 4] = (color and 0xFF).toFloat()
    }

    private fun swap(a: Int, b: Int) {
        val x = sx[a]; sx[a] = sx[b]; sx[b] = x
        val y = sy[a]; sy[a] = sy[b]; sy[b] = y
        for (k in 0..4) {
            val v = sa[a * 5 + k]
            sa[a * 5 + k] = sa[b * 5 + k]
            sa[b * 5 + k] = v
        }
    }

    /** Scanline fill of a triangle whose vertices are sorted by y (index 0 is the top one). */
    private fun fillSorted(mode: Int, alphaMul: Float) {
        val top = sy[0]
        val mid = sy[1]
        val bot = sy[2]
        if (bot - top < 1e-4f) return
        // Half-open: a pixel belongs to a triangle when its centre is at or after the top and before the bottom,
        // so a pixel on a edge shared by two triangles is drawn once, not twice
        val row0 = max(0, ceil(top - 0.5f).toInt())
        val row1 = min(h - 1, ceil(bot - 0.5f).toInt() - 1)
        for (row in row0..row1) {
            val cy = row + 0.5f
            // The long edge runs from the top vertex to the bottom one
            val tl = (cy - top) / (bot - top)
            val xl = sx[0] + (sx[2] - sx[0]) * tl
            for (k in 0..4) el[k] = sa[k] + (sa[10 + k] - sa[k]) * tl
            // The short edge is the upper half (top to middle) or the lower half (middle to bottom)
            val upper = cy < mid
            val s0 = if (upper) 0 else 1
            val s1 = if (upper) 1 else 2
            val len = if (upper) mid - top else bot - mid
            val from = if (upper) top else mid
            val ts = if (len > 1e-6f) ((cy - from) / len).coerceIn(0f, 1f) else 0f
            val xs = sx[s0] + (sx[s1] - sx[s0]) * ts
            for (k in 0..4) es[k] = sa[s0 * 5 + k] + (sa[s1 * 5 + k] - sa[s0 * 5 + k]) * ts
            if (xs < xl) span(row, xs, es, xl, el, mode, alphaMul)
            else span(row, xl, el, xs, es, mode, alphaMul)
        }
    }

    private fun span(row: Int, xa: Float, la: FloatArray, xb: Float, lb: FloatArray, mode: Int, alphaMul: Float) {
        val x0 = max(0, ceil(xa - 0.5f).toInt())
        val x1 = min(w - 1, ceil(xb - 0.5f).toInt() - 1)
        if (x0 > x1) return
        val dx = xb - xa
        val inv = if (dx > 1e-6f) 1f / dx else 0f
        for (k in 0..4) st[k] = (lb[k] - la[k]) * inv
        val base = row * w
        for (x in x0..x1) {
            val tx = x + 0.5f - xa
            val i = base + x
            val depth = la[0] + st[0] * tx
            when (mode) {
                MODE_OPAQUE -> if (depth <= zb[i]) continue
                MODE_LAYER -> if (depth <= zl[i] || depth <= zb[i]) continue
            }
            val alpha = clamp(alphaMul * (la[1] + st[1] * tx))
            if (alpha == 0) continue
            val r = clamp(la[2] + st[2] * tx)
            val g = clamp(la[3] + st[3] * tx)
            val bl = clamp(la[4] + st[4] * tx)
            pix[i] = if (alpha == 255) (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            else over(pix[i], r, g, bl, alpha)
            if (alpha >= SOLID) {
                if (mode == MODE_OPAQUE) zb[i] = depth
                if (mode == MODE_LAYER) zl[i] = depth
            }
        }
    }

    /** Source-over of one colour onto a pixel, keeping the alpha of both. */
    private fun over(dst: Int, r: Int, g: Int, b: Int, a: Int): Int {
        val inv = 255 - a
        val dA = (dst ushr 24) * inv / 255
        val outA = a + dA
        if (outA == 0) return 0
        val dr = (dst shr 16) and 0xFF
        val dg = (dst shr 8) and 0xFF
        val db = dst and 0xFF
        val orr = (r * a + dr * dA) / outA
        val og = (g * a + dg * dA) / outA
        val ob = (b * a + db * dA) / outA
        return (outA shl 24) or (orr shl 16) or (og shl 8) or ob
    }

    private fun clamp(v: Float): Int = if (v <= 0f) 0 else if (v >= 255f) 255 else v.toInt()

    companion object {
        const val MODE_OPAQUE = 0
        const val MODE_SHADOW = 1
        const val MODE_LAYER = 2

        /** A pixel this opaque counts as solid and is written to the depth buffer. */
        private const val SOLID = 250
    }
}
