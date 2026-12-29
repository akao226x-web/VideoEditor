package com.example.videoeditor

import android.graphics.*
import kotlin.math.max
import kotlin.math.min

/** A line drawn with the finger. Points are fractions: of the canvas for drawing, of the picture for retouching. */
data class Stroke(
    val points: List<PointF>, val color: Int, val width: Float, val alpha: Float = 1f, val erase: Boolean = false,
    /** 0 pen, 1 marker, 2 neon, 3 dashes, 4 spray. */
    val brush: Int = 0,
    /** 0 free hand, 1 line, 2 rectangle, 3 ellipse, 4 arrow (from the first point to the last). */
    val shape: Int = 0,
    val fill: Boolean = false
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
    val shape: ShapeSpec? = null,
    /** When above 0 the bitmap is a cropped piece of a square of this many pixels and size counts for the whole square. */
    val ref: Int = 0,
    val text: TextLayer? = null,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val filter: Int = 0,
    val filterAmount: Float = 1f,
    val bright: Float = 0f,
    val contrast: Float = 0f,
    val sat: Float = 0f,
    /** For texts: the width in pixels at which a long line wraps. */
    val wrap: Int = 1080
) {
    companion object {
        const val SHAPE = 0
        const val TEXT = 1
        const val PHOTO = 2
    }
}

/** Everything the person has done to the picture. Cheap to copy: the pictures inside are shared. */
/** A small piece of picture that replaces part of the base, such as the place where a text was taken away. */
class Patch(val left: Int, val top: Int, val bitmap: Bitmap)

data class PState(
    val base: Bitmap,
    /** Pieces laid over the base before any look is applied. They are small, so every step of history can keep them. */
    val patches: List<Patch> = emptyList(),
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
    fun lookKey(): List<Any> = listOf(base, patches, adjust, filter, filterAmount, effect, effectAmount, smooth, sharpen, retouch)

    /** The base with its patches laid on, for tools that change the base itself (crop, turn, background). */
    fun bakedBase(): Bitmap {
        if (patches.isEmpty()) return base
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(out)
        for (p in patches) canvas.drawBitmap(p.bitmap, p.left.toFloat(), p.top.toFloat(), null)
        return out
    }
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

/** Everything that decides how a geometric shape looks. */
data class ShapeSpec(
    val kind: Int = 0,
    val color: Int = 0xFF8E5CFF.toInt(),
    val color2: Int = 0xFFFF3B5C.toInt(),
    val gradient: Boolean = false,
    val fill: Boolean = true,
    /** Colour of the outline, 0 for none, and its thickness. */
    val outline: Int = 0,
    val outlineWidth: Float = 0.3f,
    val corner: Float = 0f,
    val sides: Int = 5,
    val inner: Float = 0.45f,
    /** Width divided by height. */
    val aspect: Float = 1f,
    /** How far the shape is pushed back to look solid, and in which direction (degrees). */
    val depth: Float = 0f,
    val depthAngle: Float = 45f,
    /** Turning the shape away from the viewer, in degrees. */
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    val shadow: Float = 0f
)

/** Geometric shapes drawn in code: any colour, outline, corner, number of sides, thickness and view angle. */
object Shapes {
    const val SIDE = 640
    val names = listOf(
        "مستطیل", "بیضی", "مثلث", "چندضلعی", "ستاره", "لوزی", "فلش", "حلقه", "بعلاوه", "نیم‌دایره", "متوازی‌الاضلاع", "ذوزنقه", "هلال"
    )
    private val icons = HashMap<Int, Bitmap>()

    fun icon(kind: Int): Bitmap = icons.getOrPut(kind) { render(ShapeSpec(kind = kind, color = 0xFFC9A6FF.toInt(), sides = if (kind == 3) 6 else 5), 160) }

    private fun poly(vararg p: Float): Path = Path().apply {
        moveTo(p[0], p[1])
        var i = 2
        while (i < p.size) { lineTo(p[i], p[i + 1]); i += 2 }
        close()
    }

    private fun outline(spec: ShapeSpec, w: Float, h: Float): Path {
        val x = w / 2
        val y = h / 2
        return when (spec.kind) {
            0 -> Path().apply { addRect(-x, -y, x, y, Path.Direction.CW) }
            1 -> Path().apply { addOval(RectF(-x, -y, x, y), Path.Direction.CW) }
            2 -> poly(0f, -y, x, y, -x, y)
            3 -> Path().apply {
                for (i in 0 until spec.sides) {
                    val a = Math.toRadians(-90.0 + 360.0 * i / spec.sides)
                    val px = (x * Math.cos(a)).toFloat()
                    val py = (y * Math.sin(a)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            4 -> Path().apply {
                val n = spec.sides * 2
                for (i in 0 until n) {
                    val a = Math.toRadians(-90.0 + 360.0 * i / n)
                    val r = if (i % 2 == 0) 1f else spec.inner
                    val px = (x * r * Math.cos(a)).toFloat()
                    val py = (y * r * Math.sin(a)).toFloat()
                    if (i == 0) moveTo(px, py) else lineTo(px, py)
                }
                close()
            }
            5 -> poly(0f, -y, x, 0f, 0f, y, -x, 0f)
            6 -> poly(-x, -h * 0.18f, w * 0.1f, -h * 0.18f, w * 0.1f, -y, x, 0f, w * 0.1f, y, w * 0.1f, h * 0.18f, -x, h * 0.18f)
            7 -> Path().apply {
                addOval(RectF(-x, -y, x, y), Path.Direction.CW)
                val hole = Path().apply { addOval(RectF(-x * spec.inner, -y * spec.inner, x * spec.inner, y * spec.inner), Path.Direction.CW) }
                op(hole, Path.Op.DIFFERENCE)
            }
            8 -> {
                val tx = w * 0.17f
                val ty = h * 0.17f
                poly(-tx, -y, tx, -y, tx, -ty, x, -ty, x, ty, tx, ty, tx, y, -tx, y, -tx, ty, -x, ty, -x, -ty, -tx, -ty)
            }
            9 -> Path().apply {
                addArc(RectF(-x, -y, x, y), 180f, 180f)
                close()
                offset(0f, h / 4)
            }
            10 -> poly(-x + w * 0.22f, -y, x, -y, x - w * 0.22f, y, -x, y)
            11 -> poly(-w * 0.3f, -y, w * 0.3f, -y, x, y, -x, y)
            else -> Path().apply {
                addOval(RectF(-x, -y, x, y), Path.Direction.CW)
                val bite = Path().apply { addOval(RectF(-x * 0.55f + x * spec.inner, -y * 0.92f, x * 1.25f + x * spec.inner, y * 0.92f), Path.Direction.CW) }
                op(bite, Path.Op.DIFFERENCE)
            }
        }
    }

    private fun shade(color: Int, k: Float) = Color.argb(Color.alpha(color), (Color.red(color) * k).toInt(), (Color.green(color) * k).toInt(), (Color.blue(color) * k).toInt())

    fun render(spec: ShapeSpec, side: Int = SIDE): Bitmap {
        val big = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(big)
        val s = side.toFloat()
        val base = s * 0.5f
        val w = if (spec.aspect >= 1f) base else base * spec.aspect
        val h = if (spec.aspect >= 1f) base / spec.aspect else base
        canvas.translate(s / 2, s / 2)
        if (spec.tiltX != 0f || spec.tiltY != 0f) {
            val camera = Camera()
            camera.setLocation(0f, 0f, -s / 72f * 1.6f)
            camera.rotateX(spec.tiltX)
            camera.rotateY(spec.tiltY)
            val m = Matrix()
            camera.getMatrix(m)
            canvas.concat(m)
        }
        val path = outline(spec, w, h)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        if (spec.corner > 0f && spec.kind != 1) paint.pathEffect = CornerPathEffect(spec.corner * base * 0.25f)
        val front: Shader? = if (spec.gradient) LinearGradient(-w / 2, -h / 2, w / 2, h / 2, spec.color, spec.color2, Shader.TileMode.CLAMP) else null
        val wire = spec.outline != 0 || !spec.fill
        val wireColor = if (spec.outline != 0) spec.outline else spec.color
        val wireWidth = max(1f, (if (spec.outline != 0) spec.outlineWidth else 0.25f) * base * 0.2f)
        if (spec.depth > 0f) {
            val steps = 28
            val reach = spec.depth * s * 0.0009f * 100f
            val angle = Math.toRadians(spec.depthAngle.toDouble())
            val dark = shade(if (spec.gradient) spec.color2 else spec.color, 0.5f)
            for (i in steps downTo 1) {
                val t = i / steps.toFloat()
                canvas.save()
                canvas.translate((Math.cos(angle) * reach * t).toFloat(), (Math.sin(angle) * reach * t).toFloat())
                paint.style = Paint.Style.FILL_AND_STROKE
                paint.strokeWidth = if (wire) wireWidth else 0f
                paint.color = dark
                if (i == steps && spec.shadow > 0f) paint.setShadowLayer(spec.shadow * s * 0.05f, s * 0.02f, s * 0.03f, 0xAA000000.toInt())
                else paint.clearShadowLayer()
                canvas.drawPath(path, paint)
                canvas.restore()
            }
            paint.clearShadowLayer()
        } else if (spec.shadow > 0f) {
            paint.style = Paint.Style.FILL
            paint.color = spec.color
            paint.setShadowLayer(spec.shadow * s * 0.05f, s * 0.02f, s * 0.03f, 0xAA000000.toInt())
            canvas.drawPath(path, paint)
            paint.clearShadowLayer()
        }
        if (spec.fill) {
            paint.style = Paint.Style.FILL
            paint.shader = front
            paint.color = spec.color
            canvas.drawPath(path, paint)
            paint.shader = null
        }
        if (wire) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = wireWidth
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = wireColor
            canvas.drawPath(path, paint)
        }
        return crop(big)
    }

    /** Takes off the empty edge, so the selection box fits the shape. */
    private fun crop(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val px = IntArray(w * h)
        source.getPixels(px, 0, w, 0, 0, w, h)
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (y in 0 until h) for (x in 0 until w) if (px[y * w + x] ushr 24 > 8) {
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
        }
        if (x1 < 0) return source
        val pad = 3
        x0 = max(0, x0 - pad); y0 = max(0, y0 - pad); x1 = min(w - 1, x1 + pad); y1 = min(h - 1, y1 + pad)
        return Bitmap.createBitmap(source, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }
}

/** Slow work on the picture itself: colour, effects, smoothing, retouching. */
object PhotoProcessor {
    fun blur(src: Bitmap, amount: Float): Bitmap {
        var factor = 1f + amount.coerceIn(0f, 1f) * 28f
        var cur = src
        // Each smaller copy replaces the one before it, which is given back to the system at once
        fun next(made: Bitmap) {
            if (made !== cur) {
                if (cur !== src) cur.recycle()
                cur = made
            }
        }
        while (factor > 2f && cur.width > 8 && cur.height > 8) {
            next(Bitmap.createScaledBitmap(cur, max(1, cur.width / 2), max(1, cur.height / 2), true))
            factor /= 2f
        }
        if (factor > 1.05f) next(Bitmap.createScaledBitmap(cur, max(1, (cur.width / factor).toInt()), max(1, (cur.height / factor).toInt()), true))
        val out = Bitmap.createScaledBitmap(cur, src.width, src.height, true)
        if (cur !== src && cur !== out) cur.recycle()
        return out
    }

    private fun sharpen(src: Bitmap, amount: Float): Bitmap {
        val w = src.width
        val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = px.copyOf()
        val k = (amount * 0.9f * 256).toInt()
        for (y in 1 until h - 1) {
            var i = y * w + 1
            for (x in 1 until w - 1) {
                val c = px[i]
                val l = px[i - 1]
                val r = px[i + 1]
                val u = px[i - w]
                val d = px[i + w]
                val cr = (c shr 16) and 255
                val cg = (c shr 8) and 255
                val cb = c and 255
                var nr = cr + (k * (4 * cr - ((l shr 16) and 255) - ((r shr 16) and 255) - ((u shr 16) and 255) - ((d shr 16) and 255)) shr 8)
                var ng = cg + (k * (4 * cg - ((l shr 8) and 255) - ((r shr 8) and 255) - ((u shr 8) and 255) - ((d shr 8) and 255)) shr 8)
                var nb = cb + (k * (4 * cb - (l and 255) - (r and 255) - (u and 255) - (d and 255)) shr 8)
                if (nr < 0) nr = 0 else if (nr > 255) nr = 255
                if (ng < 0) ng = 0 else if (ng > 255) ng = 255
                if (nb < 0) nb = 0 else if (nb > 255) nb = 255
                out[i] = (c and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
                i++
            }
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
        // The picture is copied only when something has to be drawn into it; every step that makes a new
        // picture gives the old one back at once, which keeps memory low on small phones
        val draws = state.patches.isNotEmpty() || state.smooth > 0f || state.retouch.isNotEmpty()
        var bmp = if (draws) state.base.copy(Bitmap.Config.ARGB_8888, true) else state.base
        var owned = draws
        fun replace(made: Bitmap) {
            if (made !== bmp) {
                if (owned) bmp.recycle()
                bmp = made
                owned = true
            }
        }
        if (state.patches.isNotEmpty()) {
            val c = Canvas(bmp)
            for (p in state.patches) c.drawBitmap(p.bitmap, p.left.toFloat(), p.top.toFloat(), null)
        }
        if (state.smooth > 0f) {
            val soft = blur(bmp, 0.12f + state.smooth * 0.18f)
            Canvas(bmp).drawBitmap(soft, 0f, 0f, Paint().apply { alpha = (255 * state.smooth).toInt() })
            if (soft !== bmp) soft.recycle()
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
            soft.recycle()
            mask.recycle()
        }
        if (state.sharpen > 0f) replace(sharpen(bmp, state.sharpen))
        // Colour: the correction and the filter in one pass
        val matrix = state.adjust.matrix()
        matrix.postConcat(PhotoFilters.matrix(state.filter, state.filterAmount))
        if (!state.adjust.isNeutral || state.filter != 0) {
            val coloured = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
            Canvas(coloured).drawBitmap(bmp, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) })
            replace(coloured)
        }
        if (state.effect != 0) replace(effect(bmp, state.effect, state.effectAmount))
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
        val w = l.size * lay.cw * (if (l.ref > 0) l.bitmap.width / l.ref.toFloat() else 1f)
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
            if (l.id == hide || l.hidden) continue
            val (w, h) = layerSize(l, lay)
            canvas.save()
            canvas.translate(l.x * lay.cw, l.y * lay.ch)
            canvas.rotate(l.rotation)
            if (l.flip) canvas.scale(-1f, 1f)
            paint.alpha = (255 * l.alpha).toInt()
            paint.colorFilter = layerFilter(l)
            canvas.drawBitmap(l.bitmap, null, RectF(-w / 2, -h / 2, w / 2, h / 2), paint)
            paint.alpha = 255
            paint.colorFilter = null
            canvas.restore()
        }
    }

    fun layerFilter(l: PLayer): android.graphics.ColorFilter? {
        if (l.filter == 0 && l.bright == 0f && l.contrast == 0f && l.sat == 0f) return null
        val m = PhotoFilters.matrix(l.filter, l.filterAmount)
        m.postConcat(ColorMatrix().apply { setSaturation(1f + l.sat) })
        val c = 1f + l.contrast
        val t = 255f * l.bright + 128f * (1f - c)
        m.postConcat(ColorMatrix(floatArrayOf(c, 0f, 0f, 0f, t, 0f, c, 0f, 0f, t, 0f, 0f, c, 0f, t, 0f, 0f, 0f, 1f, 0f)))
        return android.graphics.ColorMatrixColorFilter(m)
    }

    fun drawStroke(canvas: Canvas, s: Stroke, cw: Float, ch: Float) {
        val width = s.width * cw * (if (s.brush == 1) 1.7f else 1f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = if (s.shape != 0 && s.fill) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            strokeCap = if (s.brush == 1) Paint.Cap.SQUARE else Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = width
            color = s.color
            alpha = (255 * s.alpha * (if (s.brush == 1) 0.55f else 1f)).toInt()
            if (s.erase) xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
            if (s.brush == 3) pathEffect = DashPathEffect(floatArrayOf(width * 2f, width * 1.8f), 0f)
        }
        val path = Path()
        if (s.shape != 0 && s.points.size >= 2) {
            val a = s.points.first()
            val b = s.points.last()
            val x0 = a.x * cw
            val y0 = a.y * ch
            val x1 = b.x * cw
            val y1 = b.y * ch
            when (s.shape) {
                1 -> { path.moveTo(x0, y0); path.lineTo(x1, y1) }
                2 -> path.addRect(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1), Path.Direction.CW)
                3 -> path.addOval(RectF(min(x0, x1), min(y0, y1), max(x0, x1), max(y0, y1)), Path.Direction.CW)
                else -> {
                    path.moveTo(x0, y0)
                    path.lineTo(x1, y1)
                    val angle = Math.atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())
                    val head = max(width * 3f, 12f)
                    for (side in doubleArrayOf(0.5, -0.5)) {
                        path.moveTo(x1, y1)
                        path.lineTo(x1 - (head * Math.cos(angle + side)).toFloat(), y1 - (head * Math.sin(angle + side)).toFloat())
                    }
                }
            }
            if (s.brush == 2) glow(canvas, path, s, p, width)
            canvas.drawPath(path, p)
            return
        }
        s.points.forEachIndexed { i, pt ->
            val x = pt.x * cw
            val y = pt.y * ch
            if (i == 0) { path.moveTo(x, y); path.lineTo(x + 0.1f, y) } else path.lineTo(x, y)
        }
        if (s.brush == 4) {
            // Spray: little dots scattered around the line, the same every time
            val rnd = java.util.Random(s.points.size.toLong() * 31 + (s.points.firstOrNull()?.x?.times(1000)?.toLong() ?: 0L))
            p.style = Paint.Style.FILL
            val radius = max(1f, width * 0.5f)
            s.points.forEach { pt ->
                repeat(9) {
                    val ang = rnd.nextDouble() * Math.PI * 2
                    val d = rnd.nextFloat() * radius
                    canvas.drawCircle(pt.x * cw + (Math.cos(ang) * d).toFloat(), pt.y * ch + (Math.sin(ang) * d).toFloat(), max(0.8f, radius * 0.08f), p)
                }
            }
            return
        }
        if (s.brush == 2) glow(canvas, path, s, p, width)
        canvas.drawPath(path, p)
    }

    /** A neon line: a soft wide glow with a bright thin core on top. */
    private fun glow(canvas: Canvas, path: Path, s: Stroke, line: Paint, width: Float) {
        val halo = Paint(line).apply {
            strokeWidth = width * 2.2f
            alpha = (180 * s.alpha).toInt()
            maskFilter = BlurMaskFilter(max(1f, width * 1.4f), BlurMaskFilter.Blur.NORMAL)
        }
        canvas.drawPath(path, halo)
        line.color = Color.argb(255, min(255, Color.red(s.color) + 110), min(255, Color.green(s.color) + 110), min(255, Color.blue(s.color) + 110))
        line.strokeWidth = max(1f, width * 0.45f)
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
