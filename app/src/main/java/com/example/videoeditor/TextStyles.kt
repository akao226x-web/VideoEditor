package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Twenty text looks that are drawn completely here, with their own gradients, outlines, glows and shapes.
 * They do not use the colour, border, shadow, glow or background settings of the text.
 */
object TextStyles {
    class Style(
        val name: String,
        /** The font this look was made for, an index of the fonts in TextRender. */
        val font: Int,
        /** Room around the letters in text sizes: at the sides, and above and below. */
        val padX: Float,
        val padY: Float,
        /** More room at the sides as a share of the text width, for shapes that grow with the text. */
        val padWidth: Float = 0f,
        /** A look that moves by itself: it is drawn again for every moment of the video. */
        val live: Boolean = false,
        val draw: Scene.() -> Unit
    )

    private fun c(value: Long): Int = value.toInt()

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun part(x: Int, y: Int) = (x + (y - x) * t).toInt().coerceIn(0, 255)
        return Color.argb(
            part(Color.alpha(a), Color.alpha(b)), part(Color.red(a), Color.red(b)),
            part(Color.green(a), Color.green(b)), part(Color.blue(a), Color.blue(b))
        )
    }

    /** Everything a look needs to draw: the outline of the letters, their box and a few brushes. */
    class Scene(
        val canvas: Canvas,
        /** The letters as one shape. */
        val path: Path,
        /** The box around the letters. */
        val b: RectF,
        /** The text size. */
        val s: Float,
        /** The whole picture, in the same coordinates as the letters. */
        val full: RectF,
        seed: Long
    ) {
        val w: Float get() = b.width()
        val h: Float get() = b.height()
        val cx: Float get() = b.centerX()
        val cy: Float get() = b.centerY()
        val rnd = java.util.Random(seed)
        /** Milliseconds since the text appeared; only the moving looks use it. */
        var t: Long = 0L
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)

        private fun fresh(): Paint {
            p.reset()
            p.isAntiAlias = true
            return p
        }

        fun shift(dx: Float, dy: Float, block: () -> Unit) {
            if (dx == 0f && dy == 0f) {
                block()
                return
            }
            canvas.save()
            canvas.translate(dx, dy)
            block()
            canvas.restore()
        }

        fun fill(color: Int, dx: Float = 0f, dy: Float = 0f, blur: Float = 0f, target: Path = path) {
            val q = fresh()
            q.color = color
            if (blur > 0f) q.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            shift(dx, dy) { canvas.drawPath(target, q) }
        }

        fun stroke(width: Float, color: Int, dx: Float = 0f, dy: Float = 0f, blur: Float = 0f, target: Path = path) {
            val q = fresh()
            q.style = Paint.Style.STROKE
            q.strokeWidth = width
            q.strokeJoin = Paint.Join.ROUND
            q.strokeCap = Paint.Cap.ROUND
            q.color = color
            if (blur > 0f) q.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            shift(dx, dy) { canvas.drawPath(target, q) }
        }

        fun fillWith(shader: Shader, dx: Float = 0f, dy: Float = 0f, target: Path = path) {
            val q = fresh()
            q.shader = shader
            shift(dx, dy) { canvas.drawPath(target, q) }
        }

        fun strokeWith(width: Float, shader: Shader, target: Path = path) {
            val q = fresh()
            q.style = Paint.Style.STROKE
            q.strokeWidth = width
            q.strokeJoin = Paint.Join.ROUND
            q.strokeCap = Paint.Cap.ROUND
            q.shader = shader
            canvas.drawPath(target, q)
        }

        fun linearIn(r: RectF, angle: Float, vararg stops: Pair<Float, Int>): Shader {
            val a = Math.toRadians(angle.toDouble())
            val ux = cos(a).toFloat()
            val uy = sin(a).toFloat()
            val half = abs(r.width() / 2 * ux) + abs(r.height() / 2 * uy)
            return LinearGradient(
                r.centerX() - ux * half, r.centerY() - uy * half, r.centerX() + ux * half, r.centerY() + uy * half,
                IntArray(stops.size) { stops[it].second }, FloatArray(stops.size) { stops[it].first }, Shader.TileMode.CLAMP
            )
        }

        /** A gradient over the letters; 0 degrees runs left to right, 90 top to bottom. */
        fun linear(angle: Float, vararg stops: Pair<Float, Int>): Shader = linearIn(b, angle, *stops)

        fun clipped(target: Path = path, block: () -> Unit) {
            canvas.save()
            canvas.clipPath(target)
            block()
            canvas.restore()
        }

        fun line(x0: Float, y0: Float, x1: Float, y1: Float, width: Float, color: Int, blur: Float = 0f) {
            val q = fresh()
            q.style = Paint.Style.STROKE
            q.strokeWidth = width
            q.strokeCap = Paint.Cap.ROUND
            q.color = color
            if (blur > 0f) q.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            canvas.drawLine(x0, y0, x1, y1, q)
        }

        fun box(r: RectF, radius: Float, color: Int, dx: Float = 0f, dy: Float = 0f, blur: Float = 0f) {
            val q = fresh()
            q.color = color
            if (blur > 0f) q.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            shift(dx, dy) { canvas.drawRoundRect(r, radius, radius, q) }
        }

        fun boxWith(r: RectF, radius: Float, shader: Shader) {
            val q = fresh()
            q.shader = shader
            canvas.drawRoundRect(r, radius, radius, q)
        }

        fun boxStroke(r: RectF, radius: Float, width: Float, color: Int, dash: Float = 0f) {
            val q = fresh()
            q.style = Paint.Style.STROKE
            q.strokeWidth = width
            q.color = color
            if (dash > 0f) q.pathEffect = DashPathEffect(floatArrayOf(dash, dash * 0.7f), 0f)
            canvas.drawRoundRect(r, radius, radius, q)
        }

        fun dot(x: Float, y: Float, r: Float, color: Int, blur: Float = 0f) {
            val q = fresh()
            q.color = color
            if (blur > 0f) q.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            canvas.drawCircle(x, y, r, q)
        }

        fun glowDot(x: Float, y: Float, r: Float, color: Int) {
            val q = fresh()
            q.shader = RadialGradient(x, y, r, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
            canvas.drawCircle(x, y, r, q)
        }

        /** A four-pointed sparkle. */
        fun star(x: Float, y: Float, r: Float, color: Int, glow: Float = 0f) {
            val sp = Path()
            for (i in 0 until 8) {
                val a = i * PI / 4 - PI / 2
                val rr = if (i % 2 == 0) r else r * 0.22f
                val px = x + cos(a).toFloat() * rr
                val py = y + sin(a).toFloat() * rr
                if (i == 0) sp.moveTo(px, py) else sp.lineTo(px, py)
            }
            sp.close()
            if (glow > 0f) fill((color and 0x00FFFFFF) or 0x77000000, blur = glow, target = sp)
            fill(color, target = sp)
        }

        fun polygon(vararg points: Float): Path {
            val q = Path()
            for (i in points.indices step 2) {
                if (i == 0) q.moveTo(points[i], points[i + 1]) else q.lineTo(points[i], points[i + 1])
            }
            q.close()
            return q
        }

        /** The area around the letters, grown by the given amounts. */
        fun around(x: Float, y: Float): RectF = RectF(b.left - x, b.top - y, b.right + x, b.bottom + y)
    }

    /** The neon tube look in another colour: tube, bright core and the colour of the glow. */
    private fun neon(name: String, tube: Int, core: Int, glow: Int, font: Int = 14) = Style(name, font, 0.8f, 0.8f) {
        val halo = glow and 0x00FFFFFF
        stroke(s * 0.34f, halo or c(0x66000000), blur = s * 0.5f)
        stroke(s * 0.18f, halo or c(0xAA000000), blur = s * 0.22f)
        fill((tube and 0x00FFFFFF) or c(0x33000000))
        stroke(s * 0.09f, tube)
        stroke(s * 0.035f, core)
    }

    val styles: List<Style> by lazy { base + MoreStyles.all + DecorStyles.all + LiveStyles.all }

    /** The styles that are offered. The rest stay in the list so that old projects keep their look. */
    private val offered: Set<String> = setOf(
        "نئون آسمانی",
        "نئون لیمویی",
        "غروب گرم",
        "اقیانوس",
        "سه‌بعدی آبی",
        "سه‌بعدی زرد",
        "برچسب زرد",
        "خطی سفید",
        "خطی صورتی",
        "گلیچ سبز و بنفش",
        "سایه بلند قرمز",
        "سایه بلند آبی",
        "درخشش نرم سفید",
        "درخشش نرم صورتی",
        "روبان طلایی",
        "حباب گفتگوی سفید",
        "حباب گفتگوی زرد",
        "انفجار صورتی",
        "قلم‌مو سیاه",
        "قلم‌مو قرمز",
        "ماژیک زرد",
        "ماژیک صورتی",
        "بلیت نارنجی",
        "بلیت بنفش",
        "چارچوب دوربین",
        "چارچوب سبز",
        "جرقه طلایی",
        "جرقه صورتی",
        "قلب‌دار قرمز",
        "قلب‌دار بنفش",
        "کاغذ پاره کرافت",
        "قاب نئون صورتی",
        "قاب نئون سبز",
        "مهر قرمز",
        "مهر آبی",
        "ستاره‌دار طلایی",
        "ستاره‌دار سفید",
        "ستاره‌های چشمک‌زن طلایی",
        "ستاره‌های چشمک‌زن آبی",
        "قلب‌های شناور قرمز",
        "حباب‌های شناور",
        "ماژیک کشیده‌شونده زرد",
        "رعد و برق آبی",
        "رعد و برق بنفش",
        "برف",
        "خاکستر طلایی",
        "موج رنگین‌کمانی",
        "موج غروب",
        "درخشش عبوری سفید",
        "قاب چراغ‌دار زرد",
        "موج دایره‌ای آبی",
        "آتشین",
        "حروف جهنده سفید"
    )

    fun listed(i: Int): Boolean = i < base.size || styles[i].name in offered

    private val base: List<Style> = listOf(
        // 1
        Style("طلای مذاب", 1, 0.5f, 0.6f) {
            stroke(s * 0.2f, c(0x66000000), dy = s * 0.07f, blur = s * 0.08f)
            stroke(s * 0.17f, c(0xFF4A2800))
            stroke(s * 0.1f, c(0xFFFFE9A6))
            fillWith(
                linear(
                    90f, 0f to c(0xFFFFF6C9), 0.3f to c(0xFFFFD95F), 0.47f to c(0xFFFFB300), 0.5f to c(0xFF8A5500),
                    0.53f to c(0xFFFFD54F), 0.8f to c(0xFFFFC107), 1f to c(0xFFFFF1A0)
                )
            )
            clipped {
                stroke(s * 0.045f, c(0xAAFFFFFF), dx = -s * 0.015f, dy = -s * 0.02f)
                stroke(s * 0.05f, c(0x66803C00), dx = s * 0.02f, dy = s * 0.03f)
            }
            star(b.right - w * 0.06f, b.top + h * 0.08f, s * 0.3f, c(0xFFFFFFFF), s * 0.15f)
            star(b.left + w * 0.14f, b.bottom - h * 0.2f, s * 0.16f, c(0xFFFFF3C0), s * 0.1f)
        },
        // 2
        Style("کروم", 1, 0.5f, 0.6f) {
            stroke(s * 0.22f, c(0x77000000), dy = s * 0.07f, blur = s * 0.07f)
            stroke(s * 0.2f, c(0xFF0B1B2E))
            stroke(s * 0.11f, c(0xFFFFFFFF))
            fillWith(
                linear(
                    90f, 0f to c(0xFFFFFFFF), 0.3f to c(0xFFB9D7F2), 0.48f to c(0xFF3F7FC1), 0.5f to c(0xFF0A2038),
                    0.53f to c(0xFF9C7B4F), 0.78f to c(0xFFF2D9A6), 1f to c(0xFFFFFFFF)
                )
            )
            clipped {
                stroke(s * 0.04f, c(0xAAFFFFFF), dy = -s * 0.02f)
            }
            star(b.left + w * 0.1f, b.top + h * 0.1f, s * 0.26f, c(0xFFFFFFFF), s * 0.12f)
        },
        // 3
        Style("نئون صورتی", 14, 0.8f, 0.8f) {
            stroke(s * 0.34f, c(0x66FF2E93), blur = s * 0.5f)
            stroke(s * 0.18f, c(0xAAFF2E93), blur = s * 0.22f)
            fill(c(0x33FF2E93))
            stroke(s * 0.09f, c(0xFFFF4FA8))
            stroke(s * 0.035f, c(0xFFFFE3F1))
        },
        // 4
        Style("نئون دوگانه", 14, 0.8f, 0.9f) {
            stroke(s * 0.24f, c(0x99D500F9), dx = s * 0.06f, dy = s * 0.06f, blur = s * 0.2f)
            stroke(s * 0.28f, c(0x8800E5FF), blur = s * 0.3f)
            fill(c(0x2200E5FF))
            stroke(s * 0.075f, c(0xFF18FFFF))
            stroke(s * 0.03f, c(0xFFFFFFFF))
            val y = b.bottom + s * 0.2f
            line(b.left + w * 0.08f, y, b.right - w * 0.08f, y, s * 0.16f, c(0xAA00E5FF), s * 0.12f)
            line(b.left + w * 0.08f, y, b.right - w * 0.08f, y, s * 0.06f, c(0xFFE0FFFF))
        },
        // 5
        Style("سه‌بعدی ریترو", 6, 0.6f, 0.6f) {
            val depth = 16
            val dx = s * 0.014f
            val dy = s * 0.017f
            fill(c(0x66000000), dx = dx * depth + s * 0.04f, dy = dy * depth + s * 0.05f, blur = s * 0.08f)
            for (i in depth downTo 1) {
                val color = mix(c(0xFFD32F2F), c(0xFF2B0505), i / depth.toFloat())
                stroke(s * 0.08f, color, dx = dx * i, dy = dy * i)
                fill(color, dx = dx * i, dy = dy * i)
            }
            stroke(s * 0.17f, c(0xFFFFFFFF))
            fillWith(linear(90f, 0f to c(0xFFFFF59D), 0.5f to c(0xFFFFEB3B), 1f to c(0xFFFF9800)))
            clipped { stroke(s * 0.05f, c(0x99FFFFFF), dx = -s * 0.012f, dy = -s * 0.02f) }
        },
        // 6
        Style("کمیک انفجار", 6, 0.9f, 0.9f, 0.14f) {
            val rx = w * 0.62f + s * 0.55f
            val ry = h * 0.72f + s * 0.5f
            val burst = Path()
            val spikes = 16
            for (i in 0 until spikes * 2) {
                val a = i * PI / spikes
                val r = if (i % 2 == 0) 1f else 0.74f
                val px = cx + cos(a).toFloat() * rx * r
                val py = cy + sin(a).toFloat() * ry * r
                if (i == 0) burst.moveTo(px, py) else burst.lineTo(px, py)
            }
            burst.close()
            fill(c(0xFF000000), dx = s * 0.09f, dy = s * 0.11f, target = burst)
            val q = Paint(Paint.ANTI_ALIAS_FLAG)
            q.shader = RadialGradient(
                cx, cy, max(rx, ry), intArrayOf(c(0xFFFFF59D), c(0xFFFFD600), c(0xFFFF8F00)),
                floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawPath(burst, q)
            clipped(burst) {
                val step = s * 0.2f
                var yy = cy - ry
                var row = 0
                while (yy < cy + ry) {
                    var xx = cx - rx + (if (row % 2 == 0) 0f else step / 2)
                    while (xx < cx + rx) {
                        val dist = min(1f, (abs(xx - cx) / rx + abs(yy - cy) / ry) / 1.4f)
                        dot(xx, yy, s * 0.055f * dist, c(0x55E53935))
                        xx += step
                    }
                    yy += step * 0.55f
                    row++
                }
            }
            stroke(s * 0.07f, c(0xFF000000), target = burst)
            stroke(s * 0.22f, c(0xFF000000))
            stroke(s * 0.12f, c(0xFFFFFFFF))
            fillWith(linear(90f, 0f to c(0xFFFF5252), 1f to c(0xFFC50000)))
            clipped { stroke(s * 0.04f, c(0x77FFFFFF), dy = -s * 0.025f) }
        },
        // 7
        Style("یخ‌زده", 11, 0.7f, 0.9f) {
            stroke(s * 0.26f, c(0x8829B6F6), blur = s * 0.3f)
            stroke(s * 0.18f, c(0xFF0B3C8C))
            stroke(s * 0.09f, c(0xFFB3E5FC))
            // Icicles hang from the letters
            val drops = 10
            for (i in 0 until drops) {
                val x = b.left + w * (i + 0.3f + rnd.nextFloat() * 0.4f) / drops
                val len = s * (0.12f + rnd.nextFloat() * 0.26f)
                val tip = polygon(x - s * 0.05f, b.bottom - s * 0.1f, x + s * 0.05f, b.bottom - s * 0.1f, x, b.bottom + len)
                fillWith(
                    LinearGradient(x, b.bottom, x, b.bottom + len, c(0xFFE1F5FE), c(0xAA4FC3F7), Shader.TileMode.CLAMP),
                    target = tip
                )
            }
            fillWith(linear(90f, 0f to c(0xFFFFFFFF), 0.45f to c(0xFFE1F5FE), 1f to c(0xFF4FC3F7)))
            clipped {
                stroke(s * 0.035f, c(0xCCFFFFFF), dx = -s * 0.02f, dy = -s * 0.025f)
                for (i in 0..6) {
                    val x = b.left + w * i / 6f
                    line(x, b.top, x + h * 0.4f, b.bottom, s * 0.012f, c(0x55FFFFFF))
                }
            }
            star(b.left + w * 0.12f, b.top + h * 0.05f, s * 0.24f, c(0xFFFFFFFF), s * 0.12f)
            star(b.right - w * 0.1f, b.top + h * 0.25f, s * 0.18f, c(0xFFE1F5FE), s * 0.1f)
            star(b.left + w * 0.55f, b.bottom - h * 0.1f, s * 0.14f, c(0xFFFFFFFF), s * 0.08f)
        },
        // 8
        Style("گلیچ", 14, 0.7f, 0.6f) {
            fill(c(0xDDFF1744), dx = -s * 0.05f)
            fill(c(0xDD00E5FF), dx = s * 0.05f, dy = s * 0.012f)
            // Three bands slide sideways
            val bands = listOf(
                RectF(full.left, b.top + h * 0.18f, full.right, b.top + h * 0.3f),
                RectF(full.left, b.top + h * 0.52f, full.right, b.top + h * 0.62f),
                RectF(full.left, b.top + h * 0.78f, full.right, b.top + h * 0.86f)
            )
            canvas.save()
            for (band in bands) canvas.clipOutRect(band)
            fill(c(0xFFFFFFFF))
            canvas.restore()
            bands.forEachIndexed { i, band ->
                canvas.save()
                canvas.clipRect(band)
                val move = s * (if (i % 2 == 0) 0.1f else -0.09f)
                fill(c(0xFF00E5FF), dx = move + s * 0.03f)
                fill(c(0xFFFF1744), dx = move - s * 0.03f)
                fill(c(0xFFFFFFFF), dx = move)
                canvas.restore()
            }
            clipped {
                var y = b.top
                while (y < b.bottom) {
                    canvas.drawRect(b.left - s, y, b.right + s, y + s * 0.02f, Paint().apply { color = c(0x33000000) })
                    y += s * 0.07f
                }
            }
            for (i in 0 until 5) {
                val x = if (rnd.nextBoolean()) b.left - s * 0.1f - rnd.nextFloat() * s * 0.3f else b.right + rnd.nextFloat() * s * 0.3f
                val y = b.top + rnd.nextFloat() * h
                box(RectF(x, y, x + s * (0.12f + rnd.nextFloat() * 0.2f), y + s * 0.045f), 0f, if (i % 2 == 0) c(0xFF00E5FF) else c(0xFFFF1744))
            }
        },
        // 9
        Style("استیکر", 2, 0.7f, 0.7f) {
            stroke(s * 0.36f, c(0x77000000), dy = s * 0.08f, blur = s * 0.09f)
            stroke(s * 0.36f, c(0xFFD6D6D6))
            stroke(s * 0.31f, c(0xFFFFFFFF))
            fillWith(linear(25f, 0f to c(0xFFFF8A65), 0.5f to c(0xFFF06292), 1f to c(0xFF9575CD)))
            clipped {
                canvas.save()
                canvas.rotate(-18f, cx, cy)
                canvas.drawRect(
                    b.left - s, b.top + h * 0.08f, b.right + s, b.top + h * 0.3f,
                    Paint().apply { color = c(0x44FFFFFF) }
                )
                canvas.restore()
                stroke(s * 0.035f, c(0x66FFFFFF), dx = -s * 0.015f, dy = -s * 0.02f)
            }
            star(b.right + s * 0.1f, b.top - s * 0.05f, s * 0.2f, c(0xFFFFFFFF), s * 0.08f)
        },
        // 10
        Style("روبان قرمز", 1, 1.4f, 0.8f) {
            val body = around(s * 0.55f, s * 0.26f)
            val tail = s * 0.6f
            val drop = s * 0.2f
            val mid = body.centerY() + drop
            val leftTail = polygon(
                body.left - tail, body.top + drop, body.left + s * 0.1f, body.top + drop, body.left + s * 0.1f, body.bottom + drop,
                body.left - tail, body.bottom + drop, body.left - tail + s * 0.24f, mid
            )
            val rightTail = polygon(
                body.right + tail, body.top + drop, body.right - s * 0.1f, body.top + drop, body.right - s * 0.1f, body.bottom + drop,
                body.right + tail, body.bottom + drop, body.right + tail - s * 0.24f, mid
            )
            fill(c(0x66000000), dy = s * 0.08f, blur = s * 0.08f, target = leftTail)
            fill(c(0x66000000), dy = s * 0.08f, blur = s * 0.08f, target = rightTail)
            fill(c(0xFF8E0000), target = leftTail)
            fill(c(0xFF8E0000), target = rightTail)
            fill(c(0xFF4A0000), target = polygon(body.left, body.bottom, body.left, body.bottom + drop, body.left + s * 0.3f, body.bottom))
            fill(c(0xFF4A0000), target = polygon(body.right, body.bottom, body.right, body.bottom + drop, body.right - s * 0.3f, body.bottom))
            fill(c(0x66000000), dy = s * 0.05f, blur = s * 0.06f, target = Path().apply { addRoundRect(body, s * 0.08f, s * 0.08f, Path.Direction.CW) })
            boxWith(body, s * 0.08f, linearIn(body, 90f, 0f to c(0xFFFF5252), 0.5f to c(0xFFE53935), 1f to c(0xFFB71C1C)))
            boxStroke(body, s * 0.08f, s * 0.035f, c(0xFFFFD54F))
            line(body.left + s * 0.15f, body.top + s * 0.07f, body.right - s * 0.15f, body.top + s * 0.07f, s * 0.03f, c(0x66FFFFFF))
            stroke(s * 0.14f, c(0xFF5A0000))
            fill(c(0x66000000), dy = s * 0.05f, blur = s * 0.04f)
            fill(c(0xFFFFFFFF))
        },
        // 11
        Style("برچسب قیمت", 0, 0.9f, 1.0f) {
            val r = around(s * 0.55f, s * 0.3f)
            val cut = r.height() * 0.32f
            val tag = polygon(
                r.left, r.top, r.right - cut, r.top, r.right, r.top + cut, r.right, r.bottom - cut,
                r.right - cut, r.bottom, r.left, r.bottom
            )
            val q = Paint(Paint.ANTI_ALIAS_FLAG)
            q.pathEffect = CornerPathEffect(s * 0.1f)
            q.color = c(0x66000000)
            q.maskFilter = BlurMaskFilter(s * 0.08f, BlurMaskFilter.Blur.NORMAL)
            canvas.save()
            canvas.translate(s * 0.03f, s * 0.08f)
            canvas.drawPath(tag, q)
            canvas.restore()
            q.reset()
            q.isAntiAlias = true
            q.pathEffect = CornerPathEffect(s * 0.1f)
            q.shader = linearIn(r, 90f, 0f to c(0xFFFFF59D), 1f to c(0xFFFFC107))
            canvas.drawPath(tag, q)
            q.reset()
            q.isAntiAlias = true
            q.style = Paint.Style.STROKE
            q.strokeWidth = s * 0.05f
            q.color = c(0xFFF9A825)
            q.pathEffect = CornerPathEffect(s * 0.1f)
            canvas.drawPath(tag, q)
            val inner = RectF(r.left + s * 0.14f, r.top + s * 0.14f, r.right - cut * 0.55f, r.bottom - s * 0.14f)
            boxStroke(inner, s * 0.08f, s * 0.028f, c(0x998D6E63), dash = s * 0.14f)
            val hx = r.right - cut * 0.5f
            dot(hx, r.centerY(), s * 0.1f, c(0xFFF9A825))
            dot(hx, r.centerY(), s * 0.065f, c(0xFF3E2723))
            val string = Path()
            string.moveTo(hx, r.centerY())
            string.quadTo(hx + s * 0.4f, r.top - s * 0.3f, hx + s * 0.1f, r.top - s * 0.6f)
            stroke(s * 0.035f, c(0xFF6D4C41), target = string)
            fill(c(0xAAFFFFFF), dx = s * 0.02f, dy = s * 0.025f)
            fill(c(0xFF3E2723))
        },
        // 12
        Style("غروب سینت‌ویو", 1, 0.7f, 0.7f) {
            stroke(s * 0.3f, c(0x77D500F9), blur = s * 0.32f)
            stroke(s * 0.11f, c(0xFFFFFFFF))
            stroke(s * 0.06f, c(0xFF00E5FF), dy = s * 0.012f)
            val layer = canvas.saveLayer(full.left, full.top, full.right, full.bottom, null)
            fillWith(
                linear(
                    90f, 0f to c(0xFFFFF176), 0.35f to c(0xFFFFA726), 0.6f to c(0xFFFF4081), 1f to c(0xFF651FFF)
                )
            )
            val cut = Paint(Paint.ANTI_ALIAS_FLAG)
            cut.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
            var y = b.top + h * 0.52f
            var thick = s * 0.025f
            while (y < b.bottom) {
                canvas.drawRect(b.left - s, y, b.right + s, y + thick, cut)
                y += thick * 3.4f
                thick *= 1.28f
            }
            canvas.restoreToCount(layer)
            val sunX = b.right - w * 0.08f
            glowDot(sunX, b.top - s * 0.08f, s * 0.3f, c(0x88FFEB3B))
        },
        // 13
        Style("شیشه‌ای", 0, 0.8f, 0.6f) {
            val card = around(s * 0.6f, s * 0.32f)
            val radius = s * 0.45f
            box(card, radius, c(0x55000000), dy = s * 0.09f, blur = s * 0.12f)
            boxWith(card, radius, linearIn(card, 90f, 0f to c(0x66FFFFFF), 1f to c(0x22FFFFFF)))
            val cardPath = Path().apply { addRoundRect(card, radius, radius, Path.Direction.CW) }
            clipped(cardPath) {
                val top = RectF(card.left, card.top, card.right, card.centerY())
                val q = Paint(Paint.ANTI_ALIAS_FLAG)
                q.shader = linearIn(top, 90f, 0f to c(0x44FFFFFF), 1f to c(0x00FFFFFF))
                canvas.drawRect(top, q)
            }
            val edge = Paint(Paint.ANTI_ALIAS_FLAG)
            edge.style = Paint.Style.STROKE
            edge.strokeWidth = s * 0.04f
            edge.shader = linearIn(card, 40f, 0f to c(0xDDFFFFFF), 0.5f to c(0x33FFFFFF), 1f to c(0x99FFFFFF))
            canvas.drawRoundRect(card, radius, radius, edge)
            fill(c(0x66000000), dy = s * 0.05f, blur = s * 0.05f)
            fillWith(linear(90f, 0f to c(0xFFFFFFFF), 1f to c(0xFFDDEBFF)))
        },
        // 14
        Style("اسپرت", 6, 1.0f, 0.6f) {
            val speed = listOf(0.22f to 0.9f, 0.5f to 1.25f, 0.78f to 0.75f)
            for ((at, length) in speed) {
                val y = b.top + h * at
                line(b.left - s * 0.1f - s * length, y, b.left - s * 0.15f, y, s * 0.07f, c(0xCCFFFFFF))
                line(b.left - s * 0.1f - s * length * 0.7f, y + s * 0.09f, b.left - s * 0.2f, y + s * 0.09f, s * 0.04f, c(0xAA29B6F6))
            }
            canvas.save()
            canvas.translate(cx, b.bottom)
            canvas.skew(-0.22f, 0f)
            canvas.translate(-cx, -b.bottom)
            stroke(s * 0.26f, c(0x66000000), dx = s * 0.05f, dy = s * 0.07f, blur = s * 0.04f)
            stroke(s * 0.24f, c(0xFF0A1A5C))
            stroke(s * 0.14f, c(0xFFFFFFFF))
            fillWith(linear(90f, 0f to c(0xFFFF5252), 1f to c(0xFFC62828)))
            clipped {
                canvas.drawRect(b.left - s, b.top + h * 0.4f, b.right + s, b.top + h * 0.47f, Paint().apply { color = c(0x55FFFFFF) })
            }
            canvas.restore()
        },
        // 15
        Style("گچ و تخته", 8, 0.9f, 0.7f) {
            val board = around(s * 0.6f, s * 0.38f)
            box(board, s * 0.2f, c(0x77000000), dy = s * 0.08f, blur = s * 0.08f)
            boxWith(board, s * 0.2f, linearIn(board, 90f, 0f to c(0xFF2F4B3D), 1f to c(0xFF1B3226)))
            for (i in 0 until 40) {
                dot(
                    board.left + rnd.nextFloat() * board.width(), board.top + rnd.nextFloat() * board.height(),
                    s * (0.01f + rnd.nextFloat() * 0.03f), c(0x14FFFFFF), s * 0.02f
                )
            }
            boxStroke(board, s * 0.2f, s * 0.13f, c(0xFF8D6E63))
            boxStroke(RectF(board.left + s * 0.14f, board.top + s * 0.14f, board.right - s * 0.14f, board.bottom - s * 0.14f), s * 0.1f, s * 0.02f, c(0x66FFFFFF), dash = s * 0.1f)
            val rough = Paint(Paint.ANTI_ALIAS_FLAG)
            rough.pathEffect = DiscretePathEffect(s * 0.07f, s * 0.02f)
            rough.color = c(0x55FFFFFF)
            canvas.save()
            canvas.translate(s * 0.015f, s * 0.02f)
            canvas.drawPath(path, rough)
            canvas.restore()
            rough.color = c(0xF2FFFFFF)
            canvas.drawPath(path, rough)
            rough.style = Paint.Style.STROKE
            rough.strokeWidth = s * 0.03f
            rough.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(path, rough)
        },
        // 16
        Style("ماگما", 6, 0.8f, 0.8f) {
            stroke(s * 0.32f, c(0x88FF6D00), blur = s * 0.4f)
            stroke(s * 0.16f, c(0xCCFF3D00), blur = s * 0.12f)
            strokeWith(s * 0.11f, linear(90f, 0f to c(0xFFFFEA00), 0.5f to c(0xFFFF6D00), 1f to c(0xFFDD2C00)))
            fillWith(linear(90f, 0f to c(0xFF3B1A10), 1f to c(0xFF120805)))
            clipped {
                for (i in 0 until 9) {
                    var x = b.left + rnd.nextFloat() * w
                    var y = b.top + rnd.nextFloat() * h * 0.4f
                    val crack = Path()
                    crack.moveTo(x, y)
                    for (k in 0 until 4) {
                        x += (rnd.nextFloat() - 0.5f) * s * 0.4f
                        y += rnd.nextFloat() * s * 0.3f
                        crack.lineTo(x, y)
                    }
                    stroke(s * 0.05f, c(0x66FF6D00), blur = s * 0.04f, target = crack)
                    stroke(s * 0.02f, c(0xFFFFB300), target = crack)
                }
                stroke(s * 0.05f, c(0x55FF8F00), dy = s * 0.03f)
            }
        },
        // 17
        Style("کهکشان", 1, 0.8f, 0.8f) {
            stroke(s * 0.3f, c(0x77651FFF), blur = s * 0.35f)
            stroke(s * 0.12f, c(0xFFFFFFFF))
            fillWith(
                linear(
                    30f, 0f to c(0xFF4A148C), 0.35f to c(0xFF283593), 0.65f to c(0xFFAD1457), 1f to c(0xFFFF6F91)
                )
            )
            clipped {
                glowDot(b.left + w * 0.25f, cy, s * 0.7f, c(0x6600E5FF))
                glowDot(b.left + w * 0.75f, cy + h * 0.2f, s * 0.6f, c(0x66FF80AB))
                for (i in 0 until 80) {
                    val r = s * (0.008f + rnd.nextFloat() * 0.022f)
                    dot(b.left + rnd.nextFloat() * w, b.top + rnd.nextFloat() * h, r, c(0xFFFFFFFF), if (r > s * 0.02f) r else 0f)
                }
            }
            star(b.left - s * 0.05f, b.top + h * 0.2f, s * 0.22f, c(0xFFFFFFFF), s * 0.12f)
            star(b.right + s * 0.05f, b.bottom - h * 0.2f, s * 0.26f, c(0xFFFFFFFF), s * 0.14f)
            star(b.left + w * 0.5f, b.top - s * 0.1f, s * 0.16f, c(0xFFE1BEE7), s * 0.08f)
        },
        // 18
        Style("پیکسلی", 14, 0.45f, 0.45f) {
            val px = max(2f, s / 11f)
            val sw = ceil(full.width() / px).toInt().coerceAtLeast(1)
            val sh = ceil(full.height() / px).toInt().coerceAtLeast(1)
            val mask = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            val mc = Canvas(mask)
            mc.scale(1 / px, 1 / px)
            mc.translate(-full.left, -full.top)
            mc.drawPath(path, Paint().apply { isAntiAlias = false; color = Color.WHITE })
            fun stamp(color: Int, dx: Int, dy: Int) {
                val q = Paint()
                q.isFilterBitmap = false
                q.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
                canvas.drawBitmap(
                    mask, null,
                    RectF(full.left + dx * px, full.top + dy * px, full.left + (sw + dx) * px, full.top + (sh + dy) * px), q
                )
            }
            stamp(c(0x99000000), 2, 3)
            for (ox in -1..1) for (oy in -1..1) if (ox != 0 || oy != 0) stamp(c(0xFF1A1033), ox, oy)
            val layer = canvas.saveLayer(full.left, full.top, full.right, full.bottom, null)
            stamp(Color.WHITE, 0, 0)
            val tint = Paint()
            tint.shader = linear(90f, 0f to c(0xFFFFEE58), 0.5f to c(0xFFFFB300), 0.52f to c(0xFFFF7043), 1f to c(0xFFE53935))
            tint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawRect(full, tint)
            canvas.restoreToCount(layer)
            mask.recycle()
        },
        // 19
        Style("خبر فوری", 0, 1.3f, 0.6f) {
            val r = around(s * 0.55f, s * 0.24f)
            val slant = s * 0.3f
            val accent = s * 0.5f
            val bar = polygon(r.left + slant, r.top, r.right + slant, r.top, r.right, r.bottom, r.left, r.bottom)
            fill(c(0x77000000), dy = s * 0.07f, blur = s * 0.07f, target = bar)
            fillWith(linearIn(r, 90f, 0f to c(0xFF222633), 1f to c(0xFF0A0C12)), target = bar)
            val block = polygon(
                r.right - accent + slant, r.top, r.right + slant, r.top, r.right, r.bottom, r.right - accent, r.bottom
            )
            fillWith(linearIn(r, 90f, 0f to c(0xFFFF5252), 1f to c(0xFFB71C1C)), target = block)
            line(r.left + slant + s * 0.05f, r.top + s * 0.02f, r.right - accent + slant - s * 0.1f, r.top + s * 0.02f, s * 0.03f, c(0xCCFFFFFF))
            dot(r.right - accent * 0.42f + slant * 0.5f, r.centerY(), s * 0.09f, c(0xFFFFFFFF), s * 0.05f)
            fill(c(0x88000000), dy = s * 0.04f, blur = s * 0.04f)
            fill(c(0xFFFFFFFF))
        },
        // 20
        Style("کاغذ پاره", 8, 0.9f, 0.9f) {
            canvas.save()
            canvas.rotate(-2.2f, cx, cy)
            val r = around(s * 0.6f, s * 0.42f)
            val paper = Path()
            val stepX = s * 0.15f
            var x = r.left
            paper.moveTo(r.left, r.top)
            while (x < r.right) {
                x += stepX
                paper.lineTo(min(x, r.right), r.top + (rnd.nextFloat() - 0.5f) * s * 0.12f)
            }
            paper.lineTo(r.right + (rnd.nextFloat() - 0.5f) * s * 0.04f, r.bottom)
            x = r.right
            while (x > r.left) {
                x -= stepX
                paper.lineTo(max(x, r.left), r.bottom + (rnd.nextFloat() - 0.5f) * s * 0.12f)
            }
            paper.close()
            fill(c(0x66000000), dx = s * 0.04f, dy = s * 0.08f, blur = s * 0.07f, target = paper)
            fillWith(linearIn(r, 90f, 0f to c(0xFFFFFDE7), 1f to c(0xFFFFF0BF)), target = paper)
            clipped(paper) {
                var y = r.top + s * 0.4f
                while (y < r.bottom) {
                    line(r.left, y, r.right, y, s * 0.012f, c(0x1F1565C0))
                    y += s * 0.3f
                }
            }
            box(RectF(b.left - s * 0.1f, b.top + h * 0.42f, b.right + s * 0.1f, b.bottom + s * 0.02f), s * 0.05f, c(0x99FFEB3B))
            for (side in listOf(-1f, 1f)) {
                canvas.save()
                canvas.rotate(side * 24f, if (side < 0) r.left + s * 0.15f else r.right - s * 0.15f, r.top)
                val tape = RectF(
                    (if (side < 0) r.left else r.right) - s * 0.3f, r.top - s * 0.12f,
                    (if (side < 0) r.left else r.right) + s * 0.3f, r.top + s * 0.1f
                )
                box(tape, s * 0.02f, c(0xAAF5E6B8))
                boxStroke(tape, s * 0.02f, s * 0.01f, c(0x558D6E63))
                canvas.restore()
            }
            fill(c(0xFF2A2118))
            canvas.restore()
        },
        // 21 to 26: the neon tube in other colours
        neon("نئون آبی", c(0xFF2979FF), c(0xFFE3F2FF), c(0xFF2979FF)),
        neon("نئون فیروزه‌ای", c(0xFF00E5FF), c(0xFFE0FFFF), c(0xFF00B8D4)),
        neon("نئون سبز", c(0xFF00E676), c(0xFFE8FFF1), c(0xFF00C853)),
        neon("نئون زرد", c(0xFFFFEA00), c(0xFFFFFDE7), c(0xFFFFC400)),
        neon("نئون نارنجی", c(0xFFFF9100), c(0xFFFFF3E0), c(0xFFFF6D00)),
        neon("نئون بنفش", c(0xFFB388FF), c(0xFFF3E5FF), c(0xFF7C4DFF)),
        neon("نئون قرمز", c(0xFFFF1744), c(0xFFFFE5EA), c(0xFFD50000)),
        // 27
        Style("گلیچ قرمز و سیاه", 14, 0.8f, 0.7f) {
            stroke(s * 0.22f, c(0x88FF1744), blur = s * 0.28f)
            fill(c(0xDDFF1744), dx = -s * 0.07f, dy = -s * 0.01f)
            fill(c(0xCC6B0010), dx = s * 0.065f, dy = s * 0.022f)
            stroke(s * 0.1f, c(0xFFFF1744))
            val bands = listOf(
                RectF(full.left, b.top + h * 0.14f, full.right, b.top + h * 0.27f),
                RectF(full.left, b.top + h * 0.5f, full.right, b.top + h * 0.6f),
                RectF(full.left, b.top + h * 0.76f, full.right, b.top + h * 0.85f)
            )
            canvas.save()
            for (band in bands) canvas.clipOutRect(band)
            fill(c(0xFF000000))
            canvas.restore()
            bands.forEachIndexed { i, band ->
                canvas.save()
                canvas.clipRect(band)
                val move = s * (if (i % 2 == 0) 0.12f else -0.1f)
                stroke(s * 0.1f, c(0xFFFF1744), dx = move)
                fill(c(0xFF000000), dx = move)
                fill(c(0xFFFF1744), dx = move + s * 0.05f, dy = s * 0.01f, blur = s * 0.01f)
                fill(c(0xFF000000), dx = move)
                canvas.restore()
            }
            clipped {
                var y = b.top
                while (y < b.bottom) {
                    canvas.drawRect(b.left - s, y, b.right + s, y + s * 0.022f, Paint().apply { color = c(0x55FF1744) })
                    y += s * 0.075f
                }
            }
            for (i in 0 until 7) {
                val left = rnd.nextBoolean()
                val x = if (left) b.left - s * 0.1f - rnd.nextFloat() * s * 0.4f else b.right + rnd.nextFloat() * s * 0.4f
                val y = b.top + rnd.nextFloat() * h
                box(RectF(x, y, x + s * (0.1f + rnd.nextFloat() * 0.3f), y + s * 0.05f), 0f, if (i % 2 == 0) c(0xFFFF1744) else c(0xFF000000))
            }
        }
    )

    fun isLive(layer: TextLayer): Boolean = layer.style > 0 && styles[(layer.style - 1).coerceIn(0, styles.size - 1)].live

    private fun style(layer: TextLayer): Style = styles[(layer.style - 1).coerceIn(0, styles.size - 1)]

    val names: List<String> get() = styles.map { it.name }

    /** Puts a look on a text: its own font, and none of the old border, shadow, glow or background. */
    fun apply(layer: TextLayer, index: Int): TextLayer = layer.copy(
        style = index + 1, font = styles[index].font, background = 0, stroke = 0, glow = false, shadow = 0
    )

    /** Takes every look off a text: no style, border, shadow, glow or background. The animations stay. */
    fun plain(layer: TextLayer): TextLayer = layer.copy(
        style = 0, background = 0, stroke = 0, glow = false, shadow = 0, shadowBlur = 0.3f, shadowX = 0.05f,
        shadowY = 0.08f, strokeWidth = 0.14f, bgPadding = 0.3f, bgRadius = 0.3f
    )

    /** The text in the look of its style, drawn once for the preview and the exported video. */
    fun render(context: Context, layer: TextLayer, frameWidth: Int, timeMs: Long = 0L): Bitmap {
        val look = style(layer)
        val size = layer.size
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = TextRender.typeface(context, layer.font)
            textSize = size
            fontVariationSettings = "'wght' 700"
        }
        val sidePad = look.padX * size
        val limit = (frameWidth * 0.95f - 2 * sidePad).toInt().coerceAtLeast(1)
        val wanted = ceil(Layout.getDesiredWidth(layer.content, paint)).toInt()
        val width = wanted.coerceIn(1, limit)
        val layout = StaticLayout.Builder.obtain(layer.content, 0, layer.content.length, paint, width)
            .setAlignment(TextRender.alignment(layer))
            .setLineSpacing(0f, layer.lineGap)
            .build()
        val path = Path()
        for (i in 0 until layout.lineCount) {
            var end = layout.getLineEnd(i)
            while (end > layout.getLineStart(i) && layer.content[end - 1] == '\n') end--
            val part = Path()
            paint.getTextPath(layer.content, layout.getLineStart(i), end, layout.getLineLeft(i), layout.getLineBaseline(i).toFloat(), part)
            path.addPath(part)
        }
        val box = RectF()
        path.computeBounds(box, true)
        if (box.isEmpty) box.set(0f, 0f, width.toFloat(), layout.height.toFloat())
        val padX = sidePad + look.padWidth * box.width()
        val padY = look.padY * size
        val bitmap = Bitmap.createBitmap(
            (width + 2 * padX).toInt().coerceAtLeast(1), (layout.height + 2 * padY).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        val canvas = Canvas(bitmap)
        canvas.translate(padX, padY)
        val whole = RectF(-padX, -padY, bitmap.width - padX, bitmap.height - padY)
        look.draw(Scene(canvas, path, box, size, whole, layer.content.hashCode().toLong()).also { it.t = timeMs })
        return bitmap
    }
}
