package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** A small square that shows what a choice does, with its name under it. */
@SuppressLint("ViewConstructor")
class Card(
    context: Context,
    private val name: String,
    private val art: (Canvas, Float, Float, Paint) -> Unit
) : View(context) {

    var chosen = false
        set(value) { field = value; invalidate() }

    /** A Pro item: shows a small "pro" badge until Pro is on. */
    var pro = false

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension((62 * dp).toInt(), (76 * dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val side = 56 * dp
        val box = RectF(3 * dp, 2 * dp, 3 * dp + side, 2 * dp + side)
        paint.reset()
        paint.isAntiAlias = true
        paint.color = Color.rgb(30, 22, 46)
        canvas.drawRoundRect(box, 10 * dp, 10 * dp, paint)

        canvas.save()
        canvas.clipRect(box)
        canvas.translate(box.left, box.top)
        // One loop of the little animation takes 1.4 seconds, with a short rest at the end
        val phase = minOf(1f, (SystemClock.uptimeMillis() % 1400) / 1000f)
        art(canvas, side, phase, paint)
        canvas.restore()

        if (pro && !Pro.on) {
            paint.reset()
            paint.isAntiAlias = true
            paint.color = Color.rgb(255, 59, 92)
            val pill = RectF(box.right - 25 * dp, box.top + 3 * dp, box.right - 3 * dp, box.top + 16 * dp)
            canvas.drawRoundRect(pill, 6 * dp, 6 * dp, paint)
            paint.color = Color.WHITE
            paint.textSize = 9 * dp
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("pro", pill.centerX(), pill.bottom - 3.5f * dp, paint)
        }
        paint.reset()
        paint.isAntiAlias = true
        if (chosen) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = Color.rgb(255, 90, 120)
            canvas.drawRoundRect(box, 10 * dp, 10 * dp, paint)
            paint.style = Paint.Style.FILL
        }
        paint.color = if (chosen) Color.rgb(255, 120, 145) else Color.rgb(222, 210, 240)
        paint.textSize = 9.5f * dp
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(name, box.centerX(), box.bottom + 13 * dp, paint)
        if (isShown) postInvalidateDelayed(50)
    }

    companion object {
        private val BLUE = Color.rgb(205, 170, 255)
        private val DEEP = Color.rgb(112, 62, 196)

        private fun nothing(canvas: Canvas, side: Float, paint: Paint) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side / 18
            paint.color = Color.GRAY
            canvas.drawCircle(side / 2, side / 2, side / 4, paint)
            canvas.drawLine(side * 0.33f, side * 0.67f, side * 0.67f, side * 0.33f, paint)
        }

        /** Two pictures pushing each other. */
        fun transition(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            if (kind == 0) nothing(canvas, side, paint)
            else if (kind >= 9) {
                val look = Transitions.look(kind, phase.coerceIn(0f, 1f))
                fun square(color: Int, letter: String, sx: Float, sy: Float, turn: Float, dx: Float, dy: Float, alpha: Float) {
                    canvas.save()
                    canvas.translate(dx * side, dy * side)
                    canvas.scale(sx, sy, side / 2, side / 2)
                    canvas.rotate(turn, side / 2, side / 2)
                    paint.color = color
                    paint.alpha = (alpha * 255).toInt()
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.color = Color.WHITE
                    paint.alpha = (alpha * 255).toInt()
                    paint.textSize = side / 3
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText(letter, side / 2, side * 0.62f, paint)
                    canvas.restore()
                }
                square(Color.rgb(214, 48, 92), "۲", look.newScaleX, look.newScaleY, look.newRotation, look.newDx, look.newDy, 1f)
                if (look.oldAlpha > 0.01f) {
                    square(DEEP, "۱", look.oldScaleX, look.oldScaleY, look.oldRotation, look.oldDx, look.oldDy, look.oldAlpha)
                }
                if (look.cover > 0f) {
                    paint.color = if (look.coverWhite) Color.WHITE else Color.BLACK
                    paint.alpha = (look.cover * 255).toInt()
                    canvas.drawRect(0f, 0f, side, side, paint)
                }
            } else if (kind >= 5) {
                val bump = sin(phase.coerceAtMost(1f) * 3.14159f)
                val newer = phase >= 0.5f
                canvas.save()
                if (kind == 6) canvas.translate(sin(phase * 30) * side * 0.08f * bump, kotlin.math.cos(phase * 37) * side * 0.08f * bump)
                if (kind == 7) canvas.rotate(phase * phase * 360f, side / 2, side / 2)
                paint.color = if (newer) Color.rgb(214, 48, 92) else DEEP
                canvas.drawRect(0f, 0f, side, side, paint)
                paint.color = Color.WHITE
                paint.textSize = side / 3
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(if (newer) "۲" else "۱", side / 2, side * 0.62f, paint)
                if (kind == 5) {
                    paint.color = Color.argb((160 * bump).toInt(), 255, 255, 255)
                    for (i in 1..4) canvas.drawRect(0f, side * i / 5f - 1.5f, side, side * i / 5f + 1.5f, paint)
                }
                if (kind == 8) {
                    paint.color = Color.argb((200 * bump).toInt(), 230, 40, 110)
                    for (i in 0..2) canvas.drawRect(side * 0.15f * i, side * (0.15f + 0.3f * i), side, side * (0.22f + 0.3f * i), paint)
                }
                canvas.restore()
            } else {
                val (dx, dy) = Transitions.direction(kind)
                val p = phase * phase * (3 - 2 * phase)
                fun picture(shift: Float, color: Int, letter: String) {
                    val x = dx * shift * side
                    val y = dy * shift * side
                    paint.color = color
                    canvas.drawRect(x, y, x + side, y + side, paint)
                    paint.color = Color.WHITE
                    paint.textSize = side / 3
                    paint.textAlign = Paint.Align.CENTER
                    canvas.drawText(letter, x + side / 2, y + side * 0.62f, paint)
                }
                picture(p, DEEP, "۱")
                picture(p - 1, Color.rgb(30, 160, 170), "۲")
            }
        }

        /** A text drawn in its style, on a grey backdrop that suits both light and dark texts. */
        fun style(sample: Bitmap): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, _, paint ->
            paint.color = Color.rgb(104, 112, 138)
            canvas.drawRect(0f, 0f, side, side, paint)
            val scale = minOf(side * 0.92f / sample.width, side * 0.7f / sample.height)
            val w = sample.width * scale
            val h = sample.height * scale
            paint.isFilterBitmap = true
            canvas.drawBitmap(sample, null, RectF((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2), paint)
        }

        fun none(): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, _, paint -> nothing(canvas, side, paint) }

        /** Bars show the speed of the video from the start to the end of the piece. */
        fun velocity(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            val profile = Velocity.profile(kind)
            val top = profile.max()
            val now = (phase.coerceAtMost(0.99f) * 16).toInt()
            for (i in 0 until 16) {
                val h = side * 0.78f * profile[i] / top
                val x = side * (0.06f + i * 0.055f)
                paint.color = if (i == now) BLUE else DEEP
                canvas.drawRect(x, side * 0.9f - h, x + side * 0.04f, side * 0.9f, paint)
            }
        }

        fun textMotion(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            val layer = TextLayer(
                "متن نمونه", 0, 0, 100000, x = 0.5f, y = 0.5f, motion = kind, motionPower = 0.8f, motionSpeed = 0.5f
            )
            val time = (phase * 1000).toLong()
            val pose = TextMotion.apply(layer, time, Pose(0.5f, 0.5f, 1f))
            val x = side * (0.5f + (pose.x - 0.5f) * 3)
            val y = side * (0.58f + (pose.y - 0.5f) * 3)
            paint.color = BLUE
            paint.alpha = (pose.alpha * 255).toInt()
            paint.textSize = side * 0.26f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.save()
            canvas.rotate(pose.rotation, x, y)
            canvas.scale(pose.zoom * pose.stretch, pose.zoom, x, y)
            canvas.drawText(TextMotion.shown(layer, time), x, y, paint)
            canvas.restore()
        }

        fun aspect(index: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, _, paint ->
            val pair = ASPECTS.getOrNull(index - 1)
            val ratio = if (pair == null) 0.8f else pair.first.toFloat() / pair.second
            val w = if (ratio >= 1) side * 0.7f else side * 0.7f * ratio
            val h = if (ratio >= 1) side * 0.7f / ratio else side * 0.7f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = side / 20
            paint.color = BLUE
            canvas.drawRect((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2, paint)
        }

        fun textAnimation(kind: Int, leaving: Boolean): (Canvas, Float, Float, Paint) -> Unit =
            { canvas, side, phase, paint ->
                if (kind == 0) nothing(canvas, side, paint)
                else {
                    val start = TextLayer("", 0, 0, 2000, animIn = if (leaving) 0 else kind,
                        animOut = if (leaving) kind else 0, x = 0.5f, y = 0.5f)
                    val time = if (leaving) 2000 - ((1 - phase) * 500).toLong() else (phase * 500).toLong()
                    val pose = Animations.pose(start, time)
                    // Movement is exaggerated so it can be seen at this size
                    val x = side * (0.5f + (pose.x - 0.5f) * 2)
                    val y = side * (0.5f + (pose.y - 0.5f) * 2)
                    canvas.rotate(pose.rotation, x, y)
                    canvas.scale(pose.zoom * pose.stretch, pose.zoom, x, y)
                    paint.color = BLUE
                    paint.alpha = (pose.alpha * 255).toInt()
                    paint.textSize = side * 0.42f
                    paint.textAlign = Paint.Align.CENTER
                    paint.isFakeBoldText = true
                    canvas.drawText("متن", x, y + side * 0.13f, paint)
                }
            }

        fun effect(kind: Int): (Canvas, Float, Float, Paint) -> Unit = { canvas, side, phase, paint ->
            fun scene(dx: Float, dy: Float, sky: Int, sun: Int, hill: Int) {
                paint.color = sky
                canvas.drawRect(dx, dy, dx + side, dy + side, paint)
                paint.color = sun
                canvas.drawCircle(dx + side * 0.68f, dy + side * 0.32f, side * 0.13f, paint)
                paint.color = hill
                val path = Path().apply {
                    moveTo(dx, dy + side)
                    lineTo(dx + side * 0.38f, dy + side * 0.48f)
                    lineTo(dx + side * 0.62f, dy + side * 0.75f)
                    lineTo(dx + side * 0.78f, dy + side * 0.62f)
                    lineTo(dx + side, dy + side)
                    close()
                }
                canvas.drawPath(path, paint)
            }
            val sky = Color.rgb(70, 130, 200)
            val sun = Color.rgb(255, 215, 80)
            val hill = Color.rgb(40, 150, 110)
            when (kind) {
                FX_GRAY -> scene(0f, 0f, Color.rgb(110, 110, 110), Color.rgb(220, 220, 220), Color.rgb(70, 70, 70))
                FX_SHAKE -> scene(sin(phase * 40) * side / 14, sin(phase * 53) * side / 14, sky, sun, hill)
                FX_VIGNETTE -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.shader = RadialGradient(
                        side / 2, side / 2, side * 0.72f, intArrayOf(0, 0, Color.BLACK),
                        floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, side, side, paint)
                }
                FX_GLOW -> {
                    scene(0f, 0f, DEEP, Color.WHITE, Color.rgb(30, 60, 90))
                    val radius = side * (0.25f + 0.15f * sin(phase * 3.14f))
                    paint.shader = RadialGradient(
                        side * 0.68f, side * 0.32f, radius, Color.argb(230, 255, 250, 200), 0, Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(side * 0.68f, side * 0.32f, radius, paint)
                }
                FX_CINEMA -> {
                    scene(0f, 0f, Color.rgb(40, 95, 120), Color.rgb(255, 170, 90), Color.rgb(20, 60, 70))
                    paint.color = Color.BLACK
                    canvas.drawRect(0f, 0f, side, side * 0.16f, paint)
                    canvas.drawRect(0f, side * 0.84f, side, side, paint)
                }
                FX_SEPIA -> scene(0f, 0f, Color.rgb(150, 115, 75), Color.rgb(235, 205, 150), Color.rgb(85, 60, 40))
                FX_COLD -> scene(0f, 0f, Color.rgb(55, 100, 190), Color.rgb(215, 240, 255), Color.rgb(25, 85, 125))
                FX_WARM -> scene(0f, 0f, Color.rgb(225, 130, 70), Color.rgb(255, 232, 130), Color.rgb(125, 80, 40))
                FX_DRAMA -> {
                    scene(0f, 0f, Color.rgb(15, 55, 150), Color.rgb(255, 235, 50), Color.rgb(0, 95, 50))
                    paint.shader = RadialGradient(
                        side / 2, side / 2, side * 0.75f, intArrayOf(0, 0, Color.argb(190, 0, 0, 0)),
                        floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.shader = null
                }
                FX_VHS, FX_TAPE -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.color = Color.argb(150, 255, 0, 60)
                    canvas.drawCircle(side * 0.68f - side * 0.04f, side * 0.32f, side * 0.13f, paint)
                    paint.color = Color.argb(150, 0, 220, 255)
                    canvas.drawCircle(side * 0.68f + side * 0.04f, side * 0.32f, side * 0.13f, paint)
                    paint.color = Color.argb(70, 0, 0, 0)
                    var y = 0f
                    while (y < side) {
                        canvas.drawRect(0f, y, side, y + side / 40, paint)
                        y += side / 20
                    }
                    paint.color = Color.argb(110, 255, 255, 255)
                    val band = side * ((phase * 1.2f) % 1f)
                    canvas.drawRect(0f, band, side, band + side / 14, paint)
                }
                FX_STROBE -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.color = Color.argb((255 * (1 - (phase * 3.3f).coerceAtMost(1f)) * 0.9f).toInt(), 255, 255, 255)
                    canvas.drawRect(0f, 0f, side, side, paint)
                }
                FX_PIXEL -> {
                    val n = 7
                    val cell = side / n
                    for (gy in 0 until n) for (gx in 0 until n) {
                        val x = (gx + 0.5f) / n
                        val y = (gy + 0.5f) / n
                        val dx = x - 0.68f
                        val dy = y - 0.32f
                        paint.color = when {
                            dx * dx + dy * dy < 0.02f -> sun
                            y > 0.78f - kotlin.math.abs(x - 0.5f) * 0.9f && y > 0.5f -> hill
                            else -> sky
                        }
                        canvas.drawRect(gx * cell, gy * cell, (gx + 1) * cell - 1f, (gy + 1) * cell - 1f, paint)
                    }
                }
                FX_MIRROR -> {
                    canvas.save()
                    canvas.clipRect(0f, 0f, side / 2, side)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                    canvas.save()
                    canvas.scale(-1f, 1f, side / 2, 0f)
                    canvas.clipRect(0f, 0f, side / 2, side)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                    paint.color = Color.argb(200, 255, 255, 255)
                    canvas.drawRect(side / 2 - 1f, 0f, side / 2 + 1f, side, paint)
                }
                FX_GRAIN -> {
                    scene(0f, 0f, sky, sun, hill)
                    val random = kotlin.random.Random((phase * 14).toInt())
                    for (i in 0 until 160) {
                        paint.color = if (random.nextBoolean()) Color.argb(120, 255, 255, 255) else Color.argb(120, 0, 0, 0)
                        val x = random.nextFloat() * side
                        val y = random.nextFloat() * side
                        canvas.drawRect(x, y, x + side / 28, y + side / 28, paint)
                    }
                }
                FX_LEAK -> {
                    scene(0f, 0f, sky, sun, hill)
                    val x = side * (-0.3f + 1.6f * phase)
                    paint.shader = LinearGradient(
                        x - side * 0.4f, 0f, x + side * 0.4f, side * 0.3f,
                        intArrayOf(0, Color.argb(200, 255, 130, 60), 0), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                    )
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.xfermode = null
                    paint.shader = null
                }
                FX_RGB -> {
                    scene(0f, 0f, Color.rgb(50, 60, 90), Color.WHITE, Color.rgb(30, 60, 90))
                    val o = side * 0.05f * (0.5f + 0.5f * sin(phase * 6))
                    paint.color = Color.argb(170, 255, 0, 0)
                    canvas.drawCircle(side * 0.68f - o, side * 0.32f, side * 0.13f, paint)
                    paint.color = Color.argb(170, 0, 255, 255)
                    canvas.drawCircle(side * 0.68f + o, side * 0.32f, side * 0.13f, paint)
                }
                FX_VELOCITY -> {
                    val w = 0.5 + 0.5 * sin(phase * 6.28)
                    val z = 1f + (w * w * w * w).toFloat() * 0.3f
                    canvas.save()
                    canvas.scale(z, z, side / 2, side / 2)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                FX_RADIAL -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 40
                    paint.color = Color.argb(150, 255, 255, 255)
                    for (i in 0 until 14) {
                        val a = i * 0.4488f
                        val near = side * (0.12f + 0.1f * phase)
                        canvas.drawLine(
                            side / 2 + kotlin.math.cos(a) * near, side / 2 + sin(a) * near,
                            side / 2 + kotlin.math.cos(a) * side, side / 2 + sin(a) * side, paint
                        )
                    }
                }
                FX_DIRECTIONAL -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 40
                    paint.color = Color.argb(150, 255, 255, 255)
                    for (i in 1..7) {
                        val shift = side * ((phase + i * 0.3f) % 1f)
                        canvas.drawLine(shift - side * 0.4f, side * i / 8f, shift, side * i / 8f, paint)
                    }
                }
                FX_ZOOM_IN -> {
                    val z = 1f + 0.9f * phase
                    canvas.save()
                    canvas.scale(z, z, side / 2, side / 2)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                FX_ZOOM_OUT -> {
                    val z = 1.9f - 0.9f * phase
                    canvas.save()
                    canvas.scale(z, z, side / 2, side / 2)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                FX_QUAKE -> {
                    val random = kotlin.random.Random((phase * 24).toInt())
                    scene((random.nextFloat() - 0.5f) * side / 4, (random.nextFloat() - 0.5f) * side / 3, sky, sun, hill)
                }
                FX_HAND -> scene(sin(phase * 6.28f) * side / 12, sin(phase * 8.1f + 2f) * side / 16, sky, sun, hill)
                FX_HIT -> {
                    val fade = kotlin.math.exp(-((phase * 3f) % 1f) * 7f)
                    scene(fade * kotlin.math.cos(phase * 120f) * side / 6, fade * sin(phase * 95f) * side / 8, sky, sun, hill)
                }
                FX_BLINK -> {
                    scene(0f, 0f, sky, sun, hill)
                    val shut = (sin(phase * 6.28f) * 0.5f + 0.5f)
                    paint.style = Paint.Style.FILL
                    paint.color = Color.BLACK
                    canvas.drawRect(0f, 0f, side, side * 0.52f * shut, paint)
                    canvas.drawRect(0f, side - side * 0.52f * shut, side, side, paint)
                }
                FX_FISHEYE -> {
                    scene(0f, 0f, sky, sun, hill)
                    canvas.save()
                    canvas.clipPath(Path().apply { addCircle(side / 2, side / 2, side * 0.42f, Path.Direction.CW) })
                    canvas.scale(1.45f, 1.45f, side / 2, side / 2)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 30
                    paint.color = Color.argb(170, 255, 255, 255)
                    canvas.drawCircle(side / 2, side / 2, side * 0.42f, paint)
                }
                FX_KALEIDO -> {
                    val mid = side / 2
                    for (k in 0 until 6) {
                        val wedge = Path().apply {
                            moveTo(mid, mid)
                            lineTo(mid + side, mid)
                            lineTo(mid + side * kotlin.math.cos(Math.PI / 3).toFloat(), mid + side * sin(Math.PI / 3).toFloat())
                            close()
                            transform(Matrix().apply { setRotate(k * 60f, mid, mid) })
                        }
                        canvas.save()
                        canvas.clipPath(wedge)
                        canvas.rotate(k * 60f + phase * 40f, mid, mid)
                        if (k % 2 == 1) canvas.scale(1f, -1f, mid, mid)
                        canvas.scale(1.6f, 1.6f, mid, mid)
                        scene(0f, 0f, sky, sun, hill)
                        canvas.restore()
                    }
                }
                FX_RIPPLE -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 40
                    for (i in 0 until 4) {
                        val reach = ((i * 0.25f + phase) % 1f)
                        paint.color = Color.argb(((1 - reach) * 170).toInt(), 255, 255, 255)
                        canvas.drawCircle(side / 2, side / 2, reach * side * 0.62f, paint)
                    }
                }
                FX_SWIRL -> {
                    for (step in 0 until 5) {
                        canvas.save()
                        canvas.clipPath(Path().apply { addCircle(side / 2, side / 2, side * 0.62f * (1 - step * 0.17f), Path.Direction.CW) })
                        canvas.rotate(step * 16f * sin(phase * 6.28f), side / 2, side / 2)
                        scene(0f, 0f, sky, sun, hill)
                        canvas.restore()
                    }
                }
                in FX_LIGHT..FX_FLOAT -> {
                    scene(0f, 0f, Color.rgb(18, 14, 36), Color.rgb(40, 30, 70), Color.rgb(12, 10, 24))
                    Particles.draw(canvas, side, side, Fx(0, kind, 0, 1000, 0.35f, 0.5f, option = particleColor(kind)), phase * 6f + 1f)
                }
                FX_HOT -> scene(0f, 0f, Color.rgb(230, 90, 40), Color.rgb(255, 235, 90), Color.rgb(150, 30, 30))
                FX_SORT -> {
                    scene(0f, 0f, sky, sun, hill)
                    for (i in 0 until 9) {
                        paint.color = if (i % 3 == 0) sun else if (i % 3 == 1) sky else hill
                        val y = side * (0.1f + i * 0.1f)
                        val len = side * (0.25f + 0.5f * ((i * 37) % 10) / 10f)
                        val x = side * ((phase * 0.3f + i * 0.13f) % 0.5f)
                        canvas.drawRect(x, y, x + len, y + side / 28, paint)
                    }
                }
                FX_RAYS -> {
                    scene(0f, 0f, DEEP, sun, Color.rgb(30, 60, 90))
                    paint.style = Paint.Style.FILL
                    paint.color = Color.argb(80, 255, 240, 170)
                    for (i in 0 until 7) {
                        val a = 0.5f + i * 0.35f + 0.1f * sin(phase * 6)
                        val path = Path().apply {
                            moveTo(side * 0.68f, side * 0.32f)
                            lineTo(side * 0.68f + kotlin.math.cos(a) * side, side * 0.32f + sin(a) * side)
                            lineTo(side * 0.68f + kotlin.math.cos(a + 0.12f) * side, side * 0.32f + sin(a + 0.12f) * side)
                            close()
                        }
                        canvas.drawPath(path, paint)
                    }
                }
                FX_DOF -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.shader = RadialGradient(
                        side / 2, side * 0.45f, side * 0.75f, intArrayOf(0, 0, Color.argb(190, 150, 160, 190)),
                        floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.shader = null
                }
                FX_LINES -> {
                    scene(0f, 0f, sky, sun, hill)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 60
                    paint.color = Color.argb(220, 255, 255, 255)
                    val random = kotlin.random.Random((phase * 6).toInt())
                    for (i in 0 until 26) {
                        val a = i * 0.2417f
                        val near = side * (0.3f + 0.15f * random.nextFloat())
                        canvas.drawLine(
                            side / 2 + kotlin.math.cos(a) * near, side / 2 + sin(a) * near,
                            side / 2 + kotlin.math.cos(a) * side, side / 2 + sin(a) * side, paint
                        )
                    }
                    paint.style = Paint.Style.FILL
                }
                FX_IMPACT -> if ((phase * 3f) % 1f < 0.45f) {
                    paint.color = Color.WHITE
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.color = Color.BLACK
                    canvas.drawCircle(side * 0.68f, side * 0.32f, side * 0.13f, paint)
                    canvas.drawRect(0f, side * 0.75f, side, side, paint)
                } else scene(0f, 0f, sky, sun, hill)
                FX_AURA -> {
                    scene(0f, 0f, Color.rgb(20, 20, 50), Color.rgb(255, 240, 200), Color.rgb(30, 40, 90))
                    val radius = side * (0.3f + 0.05f * sin(phase * 6))
                    paint.shader = RadialGradient(
                        side * 0.68f, side * 0.32f, radius, intArrayOf(Color.argb(0, 176, 102, 255), Color.argb(200, 176, 102, 255), 0),
                        floatArrayOf(0.3f, 0.5f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(side * 0.68f, side * 0.32f, radius, paint)
                    paint.shader = null
                }
                FX_GHOST -> {
                    scene(0f, 0f, sky, sun, hill)
                    for (k in 1..3) {
                        canvas.saveLayerAlpha(0f, 0f, side, side, 120 - k * 25)
                        scene(-k * side * 0.05f * (0.5f + 0.5f * sin(phase * 6)), 0f, sky, sun, hill)
                        canvas.restore()
                    }
                }
                FX_MANGA -> {
                    paint.color = Color.WHITE
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.color = Color.BLACK
                    for (gy in 0 until 6) for (gx in 0 until 6) {
                        val rr = side / 24 * (0.3f + 0.7f * (gx + gy) / 10f)
                        canvas.drawCircle((gx + 0.5f) * side / 6, (gy + 0.5f) * side / 6, rr, paint)
                    }
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 28
                    canvas.drawLine(0f, side * 0.9f, side * 0.7f, side * 0.1f, paint)
                    paint.style = Paint.Style.FILL
                }
                FX_EDGE, FX_NEON, FX_EDGEDET -> {
                    paint.color = Color.rgb(8, 6, 16)
                    canvas.drawRect(0f, 0f, side, side, paint)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = side / 30
                    paint.color = Color.rgb(61, 220, 255)
                    canvas.drawCircle(side * 0.68f, side * 0.32f, side * 0.13f, paint)
                    val path = Path().apply {
                        moveTo(0f, side * 0.95f)
                        lineTo(side * 0.38f, side * 0.48f)
                        lineTo(side * 0.62f, side * 0.75f)
                        lineTo(side * 0.78f, side * 0.62f)
                        lineTo(side, side * 0.95f)
                    }
                    canvas.drawPath(path, paint)
                    paint.style = Paint.Style.FILL
                }
                FX_MBLUR -> {
                    for (k in 0..4) {
                        canvas.saveLayerAlpha(0f, 0f, side, side, 80)
                        scene((k - 2) * side * 0.04f, 0f, sky, sun, hill)
                        canvas.restore()
                    }
                }
                FX_COPIES -> {
                    paint.color = DEEP
                    canvas.drawRect(0f, 0f, side, side, paint)
                    for (sx in listOf(0.14f, 0.86f, 0.5f)) {
                        canvas.save()
                        val scale = if (sx == 0.5f) 0.7f else 0.4f
                        canvas.scale(scale, scale, side * sx, side / 2)
                        canvas.translate(side * (sx - 0.5f), 0f)
                        scene(0f, 0f, sky, sun, hill)
                        canvas.restore()
                    }
                }
                FX_TILES -> for (gy in 0..1) for (gx in 0..1) {
                    canvas.save()
                    canvas.clipRect(gx * side / 2, gy * side / 2, (gx + 1) * side / 2, (gy + 1) * side / 2)
                    canvas.translate(gx * side / 2, gy * side / 2)
                    canvas.scale(0.5f, 0.5f)
                    scene(0f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                FX_DISPLACE -> for (i in 0 until 10) {
                    canvas.save()
                    canvas.clipRect(0f, side * i / 10f, side, side * (i + 1) / 10f)
                    scene(sin(i * 0.9f + phase * 6) * side * 0.07f, 0f, sky, sun, hill)
                    canvas.restore()
                }
                else -> {
                    scene(0f, 0f, sky, sun, hill)
                    val step = (phase * 8).toInt()
                    for (i in 0..2) {
                        val top = side * ((step * 37 + i * 29) % 80) / 100
                        canvas.save()
                        canvas.clipRect(0f, top, side, top + side / 9)
                        val shift = side / 6 * (if ((step + i) % 2 == 0) 1 else -1)
                        scene(shift, 0f, Color.rgb(230, 40, 110), Color.CYAN, Color.rgb(40, 220, 230))
                        canvas.restore()
                    }
                }
            }
        }
    }
}
