package com.example.videoeditor

import android.graphics.*
import kotlin.math.max
import kotlin.math.min

/** A line drawn with the finger. Points are fractions: of the canvas for drawing, of the picture for retouching. */
data class Stroke(
    val points: List<PointF>, val color: Int, val width: Float, val alpha: Float = 1f, val erase: Boolean = false
)

/** A sticker, a text or an added photo lying over the picture. x and y are the centre as fractions of the canvas, size is the width as a fraction of the canvas. */
data class PLayer(
    val id: Long,
    val kind: Int,
    val bitmap: Bitmap,
    val x: Float = 0.5f,
    val y: Float = 0.5f,
    val size: Float = 0.4f,
    val rotation: Float = 0f,
    val flip: Boolean = false,
    val alpha: Float = 1f,
    val sticker: Int = 0,
    val color: Int = Color.WHITE,
    val text: TextLayer? = null
) {
    companion object {
        const val STICKER = 0
        const val TEXT = 1
        const val PHOTO = 2
    }
}

/** Everything the person has done to the picture. Cheap to copy: the pictures inside are shared. */
data class PState(
    val base: Bitmap,
    val adjust: Adjust = Adjust(),
    val filter: Int = 0,
    val filterAmount: Float = 1f,
    val effect: Int = 0,
    val effectAmount: Float = 0.5f,
    val smooth: Float = 0f,
    val sharpen: Float = 0f,
    val retouch: List<Stroke> = emptyList(),
    val layers: List<PLayer> = emptyList(),
    val strokes: List<Stroke> = emptyList(),
    val borderWidth: Float = 0f,
    val borderColor: Int = Color.WHITE,
    val borderRadius: Float = 0f,
    /** 0 is the shape of the picture itself, see PhotoPainter.ratios. */
    val fitRatio: Int = 0,
    val fitBlur: Boolean = false,
    val fitColor: Int = Color.BLACK,
    val fitPad: Float = 0f
) {
    /** The part of the state that changes the picture itself and takes time to compute. */
    fun lookKey(): List<Any> = listOf(base, adjust, filter, filterAmount, effect, effectAmount, smooth, sharpen, retouch)
}

class Processed(val image: Bitmap, val blur: Bitmap)

object PhotoFilters {
    class Spec(
        val name: String, val saturation: Float, val contrast: Float,
        val r: Float, val g: Float, val b: Float, val lift: Float, val offR: Float = 0f, val offG: Float = 0f, val offB: Float = 0f
    )

    val specs = listOf(
        Spec("زنده", 1.45f, 1.12f, 1f, 1f, 1f, 0f),
        Spec("سیاه‌وسفید", 0f, 1.08f, 1f, 1f, 1f, 0f),
        Spec("قدیمی", 0.35f, 0.95f, 1.12f, 1f, 0.78f, 6f, 14f, 6f, -8f),
        Spec("محو", 0.8f, 0.82f, 1f, 1f, 1f, 26f),
        Spec("سرد", 1.05f, 1.05f, 0.9f, 1f, 1.14f, 0f, -4f, 0f, 10f),
        Spec("گرم", 1.1f, 1.04f, 1.12f, 1f, 0.88f, 0f, 10f, 2f, -6f),
        Spec("نوآر", 0f, 1.55f, 1f, 1f, 1f, -18f),
        Spec("سینمایی", 0.9f, 1.18f, 1.1f, 1f, 0.92f, -6f, 6f, 8f, 14f),
        Spec("صورتی", 1.15f, 1.0f, 1.08f, 0.94f, 1.08f, 8f, 10f, 0f, 12f),
        Spec("رؤیایی", 1.2f, 0.88f, 1.04f, 1.0f, 1.1f, 20f, 8f, 0f, 14f),
        Spec("کرومی", 1.3f, 1.3f, 1f, 1f, 1.04f, -10f),
        Spec("غروب", 1.25f, 1.1f, 1.2f, 0.95f, 0.78f, 0f, 16f, 0f, -10f)
    )

    /** The colour matrix of a filter; amount 0 leaves the picture alone, 1 is the full look. */
    fun matrix(index: Int, amount: Float): ColorMatrix {
        if (index <= 0) return ColorMatrix()
        val s = specs[index - 1]
        val full = ColorMatrix().apply { setSaturation(s.saturation) }
        val k = s.contrast
        val lift = 128f * (1f - k) + s.lift
        full.postConcat(ColorMatrix(floatArrayOf(
            k * s.r, 0f, 0f, 0f, lift + s.offR,
            0f, k * s.g, 0f, 0f, lift + s.offG,
            0f, 0f, k * s.b, 0f, lift + s.offB,
            0f, 0f, 0f, 1f, 0f
        )))
        val a = amount.coerceIn(0f, 1f)
        val identity = ColorMatrix().array
        return ColorMatrix(FloatArray(20) { identity[it] + (full.array[it] - identity[it]) * a })
    }
}

/** Stickers drawn in code, so they carry no files and can take any colour. */
object Stickers {
    val names = listOf("قلب", "ستاره", "رعد", "درخشش", "حلقه", "فلش", "حباب", "تاج", "ابر", "قطره", "تیک", "ماه", "لبخند", "الماس", "گل", "خورشید", "بعلاوه", "پرتاب")

    private fun poly(vararg p: Float): Path = Path().apply {
        moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
        close()
    }

    /** Draws sticker [kind] into a square of the given size. */
    fun draw(canvas: Canvas, kind: Int, size: Float, color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        canvas.save()
        canvas.scale(size, size)
        paint.strokeJoin = Paint.Join.ROUND
        paint.strokeCap = Paint.Cap.ROUND
        when (kind) {
            0 -> canvas.drawPath(Path().apply {
                moveTo(0.5f, 0.88f)
                cubicTo(0.0f, 0.55f, 0.04f, 0.15f, 0.30f, 0.15f)
                cubicTo(0.42f, 0.15f, 0.5f, 0.24f, 0.5f, 0.32f)
                cubicTo(0.5f, 0.24f, 0.58f, 0.15f, 0.70f, 0.15f)
                cubicTo(0.96f, 0.15f, 1.0f, 0.55f, 0.5f, 0.88f)
                close()
            }, paint)
            1 -> {
                val p = Path()
                for (i in 0 until 10) {
                    val a = Math.toRadians(-90.0 + i * 36.0)
                    val r = if (i % 2 == 0) 0.48f else 0.2f
                    val x = 0.5f + (r * Math.cos(a)).toFloat()
                    val y = 0.52f + (r * Math.sin(a)).toFloat()
                    if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
                }
                p.close()
                canvas.drawPath(p, paint)
            }
            2 -> canvas.drawPath(poly(0.58f, 0.04f, 0.2f, 0.56f, 0.46f, 0.56f, 0.36f, 0.96f, 0.8f, 0.4f, 0.54f, 0.4f), paint)
            3 -> canvas.drawPath(Path().apply {
                moveTo(0.5f, 0.02f)
                quadTo(0.55f, 0.45f, 0.98f, 0.5f)
                quadTo(0.55f, 0.55f, 0.5f, 0.98f)
                quadTo(0.45f, 0.55f, 0.02f, 0.5f)
                quadTo(0.45f, 0.45f, 0.5f, 0.02f)
                close()
            }, paint)
            4 -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 0.1f
                canvas.drawCircle(0.5f, 0.5f, 0.4f, paint)
            }
            5 -> canvas.drawPath(poly(0.04f, 0.38f, 0.58f, 0.38f, 0.58f, 0.14f, 0.96f, 0.5f, 0.58f, 0.86f, 0.58f, 0.62f, 0.04f, 0.62f), paint)
            6 -> {
                canvas.drawRoundRect(0.05f, 0.12f, 0.95f, 0.72f, 0.18f, 0.18f, paint)
                canvas.drawPath(poly(0.2f, 0.66f, 0.18f, 0.94f, 0.46f, 0.7f), paint)
            }
            7 -> canvas.drawPath(poly(0.06f, 0.78f, 0.1f, 0.26f, 0.32f, 0.5f, 0.5f, 0.16f, 0.68f, 0.5f, 0.9f, 0.26f, 0.94f, 0.78f), paint)
            8 -> {
                canvas.drawCircle(0.32f, 0.58f, 0.2f, paint)
                canvas.drawCircle(0.52f, 0.4f, 0.26f, paint)
                canvas.drawCircle(0.72f, 0.6f, 0.19f, paint)
                canvas.drawRoundRect(0.14f, 0.56f, 0.86f, 0.79f, 0.1f, 0.1f, paint)
            }
            9 -> canvas.drawPath(Path().apply {
                moveTo(0.5f, 0.04f)
                cubicTo(0.5f, 0.04f, 0.14f, 0.46f, 0.14f, 0.64f)
                cubicTo(0.14f, 0.84f, 0.3f, 0.96f, 0.5f, 0.96f)
                cubicTo(0.7f, 0.96f, 0.86f, 0.84f, 0.86f, 0.64f)
                cubicTo(0.86f, 0.46f, 0.5f, 0.04f, 0.5f, 0.04f)
                close()
            }, paint)
            10 -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 0.12f
                canvas.drawPath(Path().apply { moveTo(0.15f, 0.54f); lineTo(0.4f, 0.78f); lineTo(0.86f, 0.24f) }, paint)
            }
            11 -> {
                val moon = Path().apply { addCircle(0.5f, 0.5f, 0.42f, Path.Direction.CW) }
                val cut = Path().apply { addCircle(0.66f, 0.4f, 0.36f, Path.Direction.CW) }
                moon.op(cut, Path.Op.DIFFERENCE)
                canvas.drawPath(moon, paint)
            }
            12 -> {
                canvas.drawCircle(0.5f, 0.5f, 0.45f, paint)
                paint.color = Color.argb(210, 20, 14, 30)
                canvas.drawCircle(0.35f, 0.4f, 0.06f, paint)
                canvas.drawCircle(0.65f, 0.4f, 0.06f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 0.055f
                canvas.drawArc(0.27f, 0.3f, 0.73f, 0.74f, 25f, 130f, false, paint)
            }
            13 -> canvas.drawPath(poly(0.5f, 0.04f, 0.94f, 0.36f, 0.5f, 0.96f, 0.06f, 0.36f), paint)
            14 -> {
                for (i in 0 until 6) {
                    val a = Math.toRadians(i * 60.0)
                    canvas.drawCircle(0.5f + (0.24f * Math.cos(a)).toFloat(), 0.5f + (0.24f * Math.sin(a)).toFloat(), 0.17f, paint)
                }
                paint.color = Color.argb(230, 255, 224, 74)
                canvas.drawCircle(0.5f, 0.5f, 0.13f, paint)
            }
            15 -> {
                canvas.drawCircle(0.5f, 0.5f, 0.22f, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 0.06f
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    canvas.drawLine(
                        0.5f + (0.32f * Math.cos(a)).toFloat(), 0.5f + (0.32f * Math.sin(a)).toFloat(),
                        0.5f + (0.46f * Math.cos(a)).toFloat(), 0.5f + (0.46f * Math.sin(a)).toFloat(), paint
                    )
                }
            }
            16 -> canvas.drawPath(poly(0.38f, 0.08f, 0.62f, 0.08f, 0.62f, 0.38f, 0.92f, 0.38f, 0.92f, 0.62f, 0.62f, 0.62f, 0.62f, 0.92f, 0.38f, 0.92f, 0.38f, 0.62f, 0.08f, 0.62f, 0.08f, 0.38f, 0.38f, 0.38f), paint)
            else -> {
                canvas.drawPath(poly(0.5f, 0.04f, 0.62f, 0.4f, 0.96f, 0.5f, 0.62f, 0.6f, 0.5f, 0.96f, 0.38f, 0.6f, 0.04f, 0.5f, 0.38f, 0.4f), paint)
            }
        }
        canvas.restore()
    }

    fun bitmap(kind: Int, color: Int, side: Int = 320): Bitmap {
        val out = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        draw(Canvas(out), kind, side.toFloat(), color)
        return out
    }
}

/** Slow work on the picture itself: colour, effects, smoothing, retouching. */
object PhotoProcessor {
    fun blur(src: Bitmap, amount: Float): Bitmap {
        var factor = 1f + amount.coerceIn(0f, 1f) * 28f
        var cur = src
        while (factor > 2f && cur.width > 8 && cur.height > 8) {
            cur = Bitmap.createScaledBitmap(cur, max(1, cur.width / 2), max(1, cur.height / 2), true)
            factor /= 2f
        }
        if (factor > 1.05f) cur = Bitmap.createScaledBitmap(cur, max(1, (cur.width / factor).toInt()), max(1, (cur.height / factor).toInt()), true)
        return Bitmap.createScaledBitmap(cur, src.width, src.height, true)
    }

    private fun sharpen(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = px.copyOf()
        val a = amount * 0.9f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val c = px[i]
            val l = px[i - 1]
            val r = px[i + 1]
            val u = px[i - w]
            val d = px[i + w]
            fun ch(shift: Int): Int {
                val centre = (c shr shift) and 255
                val around = ((l shr shift) and 255) + ((r shr shift) and 255) + ((u shr shift) and 255) + ((d shr shift) and 255)
                return (centre + a * (4 * centre - around)).toInt().coerceIn(0, 255)
            }
            out[i] = (c and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun effect(src: Bitmap, kind: Int, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        when (kind) {
            1 -> {
                paint.shader = RadialGradient(
                    w / 2f, h / 2f, max(w, h) * 0.75f, intArrayOf(Color.TRANSPARENT, Color.TRANSPARENT, Color.argb((235 * amount).toInt(), 0, 0, 0)),
                    floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            }
            2 -> {
                val noise = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                val rnd = java.util.Random(7)
                val px = IntArray(256 * 256) { val v = rnd.nextInt(256); Color.argb(255, v, v, v) }
                noise.setPixels(px, 0, 256, 0, 0, 256, 256)
                paint.shader = BitmapShader(noise, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                paint.alpha = (110 * amount).toInt()
                paint.blendMode = BlendMode.OVERLAY
                canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
            }
            3 -> return blur(src, amount)
            4 -> {
                val n = max(8, (w / (4f + amount * 40f)).toInt())
                val small = Bitmap.createScaledBitmap(src, n, max(1, n * h / w), false)
                return Bitmap.createScaledBitmap(small, w, h, false)
            }
            5 -> {
                canvas.drawColor(Color.BLACK, BlendMode.CLEAR)
                val d = w * 0.03f * amount
                fun channel(r: Float, g: Float, b: Float, dx: Float) {
                    paint.colorFilter = ColorMatrixColorFilter(floatArrayOf(
                        r, 0f, 0f, 0f, 0f, 0f, g, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f
                    ))
                    paint.blendMode = BlendMode.PLUS
                    canvas.drawBitmap(src, dx, 0f, paint)
                }
                channel(1f, 0f, 0f, -d)
                channel(0f, 1f, 0f, 0f)
                channel(0f, 0f, 1f, d)
            }
            6 -> {
                val bright = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(bright).drawBitmap(src, 0f, 0f, Paint().apply {
                    colorFilter = ColorMatrixColorFilter(floatArrayOf(
                        2.2f, 0f, 0f, 0f, -260f, 0f, 2.2f, 0f, 0f, -260f, 0f, 0f, 2.2f, 0f, -260f, 0f, 0f, 0f, 1f, 0f
                    ))
                })
                val soft = blur(bright, 0.35f + amount * 0.5f)
                paint.blendMode = BlendMode.SCREEN
                paint.alpha = (255 * min(1f, amount * 1.4f)).toInt()
                canvas.drawBitmap(soft, 0f, 0f, paint)
            }
            else -> {
                val rnd = java.util.Random(11)
                val bands = 6 + (amount * 14).toInt()
                for (i in 0 until bands) {
                    val top = rnd.nextInt(h)
                    val hh = max(2, (h * (0.01f + rnd.nextFloat() * 0.05f)).toInt())
                    val shift = ((rnd.nextFloat() - 0.5f) * w * 0.2f * amount)
                    val band = Rect(0, top, w, min(h, top + hh))
                    canvas.drawBitmap(src, band, RectF(shift, band.top.toFloat(), shift + w, band.bottom.toFloat()), null)
                }
                return effect(out, 5, amount * 0.5f)
            }
        }
        return out
    }

    fun process(state: PState, retouchBase: Bitmap = state.base): Processed {
        var bmp = state.base.copy(Bitmap.Config.ARGB_8888, true)
        if (state.smooth > 0f) {
            val soft = blur(bmp, 0.12f + state.smooth * 0.18f)
            Canvas(bmp).drawBitmap(soft, 0f, 0f, Paint().apply { alpha = (255 * state.smooth).toInt() })
        }
        if (state.retouch.isNotEmpty()) {
            val soft = blur(bmp, 0.3f)
            val mask = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            val mc = Canvas(mask)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            for (s in state.retouch) {
                p.strokeWidth = s.width * bmp.width
                p.maskFilter = BlurMaskFilter(max(1f, s.width * bmp.width * 0.4f), BlurMaskFilter.Blur.NORMAL)
                val path = Path()
                s.points.forEachIndexed { i, pt ->
                    val x = pt.x * bmp.width
                    val y = pt.y * bmp.height
                    if (i == 0) { path.moveTo(x, y); path.lineTo(x + 0.1f, y) } else path.lineTo(x, y)
                }
                mc.drawPath(path, p)
            }
            Canvas(soft).drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            Canvas(bmp).drawBitmap(soft, 0f, 0f, null)
        }
        if (state.sharpen > 0f) bmp = sharpen(bmp, state.sharpen)
        // Colour: the correction and the filter in one pass
        val matrix = state.adjust.matrix()
        matrix.postConcat(PhotoFilters.matrix(state.filter, state.filterAmount))
        if (!state.adjust.isNeutral || state.filter != 0) {
            val coloured = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            Canvas(coloured).drawBitmap(bmp, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
            bmp = coloured
        }
        if (state.effect != 0) bmp = effect(bmp, state.effect, state.effectAmount)
        val tiny = Bitmap.createScaledBitmap(bmp, max(1, bmp.width / 24), max(1, bmp.height / 24), true)
        return Processed(bmp, tiny)
    }
}

/** The drawing shared by the screen and the saved file. */
object PhotoPainter {
    val ratios = listOf(0f, 1f, 4f / 5f, 9f / 16f, 16f / 9f, 3f / 4f, 4f / 3f)
    val ratioNames = listOf("اصلی", "۱:۱", "۴:۵", "۹:۱۶", "۱۶:۹", "۳:۴", "۴:۳")

    class Lay(val cw: Float, val ch: Float, val img: RectF, val frame: RectF?)

    fun layout(st: PState): Lay {
        val iw = st.base.width.toFloat()
        val ih = st.base.height.toFloat()
        val border = st.borderWidth
        if (st.fitRatio == 0) {
            val b = border * max(iw, ih)
            return Lay(iw + 2 * b, ih + 2 * b, RectF(b, b, b + iw, b + ih), if (b > 0f) RectF(0f, 0f, iw + 2 * b, ih + 2 * b) else null)
        }
        val r = ratios[st.fitRatio]
        val cw = max(iw, ih * r)
        val ch = cw / r
        val b = border * min(cw, ch)
        val pad = st.fitPad * min(cw, ch) + b
        val s = min((cw - 2 * pad) / iw, (ch - 2 * pad) / ih).coerceAtLeast(0.01f)
        val w = iw * s
        val h = ih * s
        val img = RectF((cw - w) / 2, (ch - h) / 2, (cw + w) / 2, (ch + h) / 2)
        val frame = if (b > 0f) RectF(img).apply { inset(-b, -b) } else null
        return Lay(cw, ch, img, frame)
    }

    private var checker: Bitmap? = null
    private fun checkerPaint(): Paint {
        val c = checker ?: Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).also {
            val cv = Canvas(it)
            cv.drawColor(0xFF3A3548.toInt())
            val p = Paint().apply { color = 0xFF2A2638.toInt() }
            cv.drawRect(0f, 0f, 16f, 16f, p)
            cv.drawRect(16f, 16f, 32f, 32f, p)
            checker = it
        }
        return Paint().apply { shader = BitmapShader(c, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    fun layerSize(l: PLayer, lay: Lay): Pair<Float, Float> {
        val w = l.size * lay.cw
        return w to w * l.bitmap.height / l.bitmap.width
    }

    /** Draws the whole canvas in units of base pixels. With plain only the picture is drawn (for cropping). */
    fun draw(canvas: Canvas, st: PState, pr: Processed, lay: Lay, showChecker: Boolean, plain: Boolean = false, hide: Long? = null) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (plain) {
            canvas.drawBitmap(pr.image, null, RectF(0f, 0f, st.base.width.toFloat(), st.base.height.toFloat()), paint)
            return
        }
        val all = RectF(0f, 0f, lay.cw, lay.ch)
        if (st.fitRatio != 0) {
            if (st.fitBlur) {
                val s = max(lay.cw / pr.blur.width, lay.ch / pr.blur.height)
                val w = pr.blur.width * s
                val h = pr.blur.height * s
                canvas.drawBitmap(pr.blur, null, RectF((lay.cw - w) / 2, (lay.ch - h) / 2, (lay.cw + w) / 2, (lay.ch + h) / 2), paint)
                canvas.drawColor(0x55000000)
            } else canvas.drawColor(st.fitColor)
        } else if (lay.frame == null && showChecker) canvas.drawRect(all, checkerPaint())
        val radius = st.borderRadius * 0.5f * min(lay.img.width(), lay.img.height())
        lay.frame?.let {
            paint.color = st.borderColor
            canvas.drawRoundRect(it, radius + (it.width() - lay.img.width()) / 2, radius + (it.width() - lay.img.width()) / 2, paint)
            paint.color = Color.WHITE
        }
        canvas.save()
        if (radius > 0f) canvas.clipPath(Path().apply { addRoundRect(lay.img, radius, radius, Path.Direction.CW) })
        canvas.drawBitmap(pr.image, null, lay.img, paint)
        canvas.restore()
        if (st.strokes.isNotEmpty()) {
            val saved = canvas.saveLayer(all, null)
            for (s in st.strokes) drawStroke(canvas, s, lay.cw, lay.ch)
            canvas.restoreToCount(saved)
        }
        for (l in st.layers) {
            if (l.id == hide) continue
            val (w, h) = layerSize(l, lay)
            canvas.save()
            canvas.translate(l.x * lay.cw, l.y * lay.ch)
            canvas.rotate(l.rotation)
            if (l.flip) canvas.scale(-1f, 1f)
            paint.alpha = (255 * l.alpha).toInt()
            canvas.drawBitmap(l.bitmap, null, RectF(-w / 2, -h / 2, w / 2, h / 2), paint)
            paint.alpha = 255
            canvas.restore()
        }
    }

    fun drawStroke(canvas: Canvas, s: Stroke, cw: Float, ch: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = s.width * cw
            color = s.color
            alpha = (255 * s.alpha).toInt()
            if (s.erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        val path = Path()
        s.points.forEachIndexed { i, pt ->
            val x = pt.x * cw
            val y = pt.y * ch
            if (i == 0) { path.moveTo(x, y); path.lineTo(x + 0.1f, y) } else path.lineTo(x, y)
        }
        canvas.drawPath(path, p)
    }

    /** The finished picture, at most [maxSide] pixels on its longest side. */
    fun render(st: PState, pr: Processed, maxSide: Int = 2400): Bitmap {
        val lay = layout(st)
        val k = min(1f, maxSide / max(lay.cw, lay.ch))
        val out = Bitmap.createBitmap(max(1, (lay.cw * k).toInt()), max(1, (lay.ch * k).toInt()), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.scale(k, k)
        draw(canvas, st, pr, lay, showChecker = false)
        return out
    }
}
