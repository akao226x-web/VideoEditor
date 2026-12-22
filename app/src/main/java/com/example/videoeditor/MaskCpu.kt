package com.example.videoeditor

import android.graphics.Bitmap
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * The preview of the masks. It is the same arithmetic as the export shader in Masks.kt, line by line,
 * done on a small copy of the picture, so that the preview shows what the export will make.
 */
object MaskCpu {
    private var bufA = IntArray(0)
    private var bufB = IntArray(0)
    private var cover = ByteArray(0)
    private val alphaCache = HashMap<List<Any>, ByteArray>()

    private fun alphaOf(m: TrackedMask): ByteArray = alphaCache.getOrPut(listOf(m.kind, m.points, (m.feather * 20).toInt())) {
        val bmp = MaskMath.bake(m)
        val px = IntArray(MaskMath.TEX * MaskMath.TEX)
        bmp.getPixels(px, 0, MaskMath.TEX, 0, 0, MaskMath.TEX, MaskMath.TEX)
        ByteArray(px.size) { (px[it] ushr 24).toByte() }
    }

    private fun hash(n: Float): Float {
        val v = sin(n * 91.345f) * 47453.5453f
        return v - floor(v)
    }

    /** Draws the changed areas into out (same size as src); everything else stays transparent. */
    fun render(src: Bitmap, masks: List<TrackedMask>, sourceMs: Long, localMs: Long, out: Bitmap) {
        val w = src.width
        val h = src.height
        val n = w * h
        if (bufA.size != n) {
            bufA = IntArray(n)
            bufB = IntArray(n)
            cover = ByteArray(n)
        }
        src.getPixels(bufA, 0, w, 0, 0, w, h)
        java.util.Arrays.fill(cover, 0)
        var cur = bufA
        var dst = bufB
        val aspect = w.toFloat() / h
        val time = localMs / 1000f
        for (m in masks) {
            val p = MaskMath.pose(m, sourceMs)
            if (p.intensity <= 0f) continue
            val fx = m.fx
            val alpha = alphaOf(m)
            val cm = MaskMath.colorMatrix(fx).array
            val a0 = Math.toRadians(p.angle.toDouble())
            val cosA = cos(a0).toFloat()
            val sinA = sin(a0).toFloat()
            val hw = p.hx * aspect
            val hy = p.hy
            val tex = MaskMath.TEX

            fun maskAt(px: Float, py: Float): Float {
                val qx = (px - p.cx) * aspect
                val qy = py - p.cy
                val rx = cosA * qx + sinA * qy
                val ry = -sinA * qx + cosA * qy
                val u = rx / hw / 3f + 0.5f
                val v = ry / hy / 3f + 0.5f
                if (u < 0f || u > 1f || v < 0f || v > 1f) return 0f
                val iu = min((u * tex).toInt(), tex - 1)
                val iv = min((v * tex).toInt(), tex - 1)
                return (alpha[iv * tex + iu].toInt() and 0xFF) / 255f
            }

            val glowOn = fx.glowAmount > 0f && !m.invert
            val pad = if (glowOn) fx.glowSize * 0.15f + 0.01f else 0f
            val reach = hypot(hw, hy) * 1.5f + pad
            var x0 = 0; var x1 = w; var y0 = 0; var y1 = h
            if (!m.invert) {
                x0 = max(0, ((p.cx - reach / aspect) * w).toInt() - 1)
                x1 = min(w, ((p.cx + reach / aspect) * w).toInt() + 2)
                y0 = max(0, ((p.cy - reach) * h).toInt() - 1)
                y1 = min(h, ((p.cy + reach) * h).toInt() + 2)
            }
            System.arraycopy(cur, 0, dst, 0, n)

            fun sample(sx: Float, sy: Float): Int {
                val ix = (sx * w).toInt().coerceIn(0, w - 1)
                val iy = (sy * h).toInt().coerceIn(0, h - 1)
                return cur[iy * w + ix]
            }

            val slot = floor(time * 12f)
            val rr = fx.blur * 0.03f
            val off = fx.rgbSplit * 0.02f
            val rad = fx.glowSize * 0.15f + 0.01f
            val pulse = if (fx.energy) 0.6f + 0.4f * hash(floor(time * 20f)) else 1f
            val gr = Color255(fx.glow shr 16 and 0xFF, fx.glow shr 8 and 0xFF, fx.glow and 0xFF)
            for (y in y0 until y1) {
                val py = (y + 0.5f) / h
                for (x in x0 until x1) {
                    val px = (x + 0.5f) / w
                    var a = maskAt(px, py)
                    if (m.invert) a = 1f - a
                    a *= p.intensity
                    var g = 0f
                    if (glowOn) {
                        for (k in 0 until 8) {
                            val ang = k * 0.785398f
                            val dx = cos(ang) / aspect
                            val dy = sin(ang)
                            g += maskAt(px + dx * rad, py + dy * rad) + maskAt(px + dx * rad * 0.5f, py + dy * rad * 0.5f)
                        }
                        g /= 16f
                    }
                    if (a <= 0.002f && g <= 0.002f) continue
                    var stx = px
                    if (fx.glitch > 0f) {
                        val row = floor(py * 16f)
                        if (hash(row + slot * 17f) > 0.82f) stx += (hash(row * 3f + slot) - 0.5f) * 0.12f * fx.glitch
                    }
                    var r: Float
                    var gg: Float
                    var b: Float
                    if (rr > 0f) {
                        var sr = 0f; var sg = 0f; var sb = 0f
                        for (i in -1..1) for (j in -1..1) {
                            val c = sample(stx + i * rr, py + j * rr)
                            sr += (c shr 16 and 0xFF); sg += (c shr 8 and 0xFF); sb += (c and 0xFF)
                        }
                        r = sr / 9f / 255f; gg = sg / 9f / 255f; b = sb / 9f / 255f
                    } else {
                        val c = sample(stx, py)
                        r = (c shr 16 and 0xFF) / 255f; gg = (c shr 8 and 0xFF) / 255f; b = (c and 0xFF) / 255f
                    }
                    if (off > 0f) {
                        r = (sample(stx + off, py) shr 16 and 0xFF) / 255f
                        b = (sample(stx - off, py) and 0xFF) / 255f
                    }
                    val fr = (r * cm[0] + gg * cm[1] + b * cm[2]) + cm[4] / 255f
                    val fg = (r * cm[5] + gg * cm[6] + b * cm[7]) + cm[9] / 255f
                    val fb = (r * cm[10] + gg * cm[11] + b * cm[12]) + cm[14] / 255f
                    val base = cur[y * w + x]
                    var or = (base shr 16 and 0xFF) / 255f * (1f - a) + fr.coerceIn(0f, 1f) * a
                    var og = (base shr 8 and 0xFF) / 255f * (1f - a) + fg.coerceIn(0f, 1f) * a
                    var ob = (base and 0xFF) / 255f * (1f - a) + fb.coerceIn(0f, 1f) * a
                    if (glowOn) {
                        val k = fx.glowAmount * g * pulse * p.intensity * (1f - a * 0.6f)
                        or += gr.r / 255f * k; og += gr.g / 255f * k; ob += gr.b / 255f * k
                    }
                    dst[y * w + x] = (0xFF shl 24) or
                        ((or.coerceIn(0f, 1f) * 255f).toInt() shl 16) or
                        ((og.coerceIn(0f, 1f) * 255f).toInt() shl 8) or
                        (ob.coerceIn(0f, 1f) * 255f).toInt()
                    cover[y * w + x] = 1
                }
            }
            val t = cur; cur = dst; dst = t
        }
        // Only what the masks touched is shown
        for (i in 0 until n) if (cover[i].toInt() == 0) cur[i] = 0
        out.setPixels(cur, 0, w, 0, 0, w, h)
    }

    private class Color255(val r: Int, val g: Int, val b: Int)
}
