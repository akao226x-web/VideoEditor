package com.example.videoeditor

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import kotlin.math.abs

/** The ready-made camera moves, and how a stretch between two camera keys is pictured. */
object CameraMoves {
    class Move(val name: String, val icon: Int)

    val list = listOf(
        Move("زوم به داخل", R.drawable.ic_cam_zoom_in),
        Move("زوم به بیرون", R.drawable.ic_cam_zoom_out),
        Move("پن به راست", R.drawable.ic_cam_right),
        Move("پن به چپ", R.drawable.ic_cam_left),
        Move("پن به پایین", R.drawable.ic_cam_down),
        Move("چرخش آرام", R.drawable.ic_cam_roll),
        Move("نبض", R.drawable.ic_cam_pulse),
        Move("ضربه", R.drawable.ic_cam_hit),
        Move("دوربین دستی", R.drawable.ic_cam_hand)
    )

    val soft: Ease get() = Ease.PRESETS[1].second

    /** The keys of one move between t0 and t1. */
    fun keys(name: String, t0: Long, t1: Long): List<Keyframe> {
        fun k(t: Long, zoom: Float = 1f, x: Float = 0f, y: Float = 0f, angle: Float = 0f, ease: Ease = soft) =
            Keyframe(t, zoom, x, y, angle, ease)
        val mid = (t0 + t1) / 2
        return when (name) {
            "زوم به داخل" -> listOf(k(t0), k(t1, 1.35f))
            "زوم به بیرون" -> listOf(k(t0, 1.35f), k(t1))
            "پن به راست" -> listOf(k(t0, 1.25f, -0.1f), k(t1, 1.25f, 0.1f))
            "پن به چپ" -> listOf(k(t0, 1.25f, 0.1f), k(t1, 1.25f, -0.1f))
            "پن به پایین" -> listOf(k(t0, 1.25f, 0f, -0.1f), k(t1, 1.25f, 0f, 0.1f))
            "چرخش آرام" -> listOf(k(t0, 1.15f), k(t1, 1.15f, 0f, 0f, 8f))
            "نبض" -> listOf(k(t0), k(t0 + (t1 - t0) / 4, 1.12f), k(mid), k(t0 + (t1 - t0) * 3 / 4, 1.12f), k(t1))
            "ضربه" -> listOf(k(t0, ease = Ease.HOLD), k(t0 + 120, 1.18f), k(t0 + 600))
            else -> { // handheld
                val rnd = java.util.Random(7)
                (0..((t1 - t0) / 250).toInt()).map { i ->
                    k(t0 + i * 250L, 1.06f, (rnd.nextFloat() - 0.5f) * 0.02f, (rnd.nextFloat() - 0.5f) * 0.02f, (rnd.nextFloat() - 0.5f) * 1.2f)
                }
            }
        }
    }

    /** The icon for what changes most between two keys, or null when the camera stands still. */
    fun glyph(a: Keyframe, b: Keyframe): Int? {
        val zoom = abs(b.zoom - a.zoom) / 0.3f
        val across = abs(b.x - a.x) / 0.15f
        val down = abs(b.y - a.y) / 0.15f
        val roll = abs(b.angle - a.angle) / 8f
        val most = maxOf(zoom, across, down, roll)
        return when {
            most < 0.12f -> null
            most == zoom -> if (b.zoom > a.zoom) R.drawable.ic_cam_zoom_in else R.drawable.ic_cam_zoom_out
            most == across -> if (b.x > a.x) R.drawable.ic_cam_right else R.drawable.ic_cam_left
            most == down -> if (b.y > a.y) R.drawable.ic_cam_down else R.drawable.ic_move_y
            else -> R.drawable.ic_cam_roll
        }
    }
}

/** A camera move shown on the current picture, playing over and over, with its icon in the corner. */
@SuppressLint("ViewConstructor")
class CameraTile(context: Context, private val picture: Bitmap?, private val name: String, private val icon: Drawable) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val keys = CameraMoves.keys(name, 0, 3000)
    private val length = keys.last().timeMs.coerceAtLeast(1)
    private val clip = Path()
    private val box = RectF()
    private val crop = Rect()

    init {
        contentDescription = name
        tooltipText = name
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(0f, 0f, w, h)
        clip.reset()
        clip.addRoundRect(box, 14 * dp, 14 * dp, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawColor(0xFF000000.toInt())
        // The move plays in 1.8 seconds and rests a moment before it starts again
        val part = ((SystemClock.uptimeMillis() % 2300) / 1800f).coerceAtMost(1f)
        val k = between(keys, (part * length).toLong()) ?: Keyframe(0)
        // A shaking hand is too small to see at this size, so it is shown larger
        val more = if (name == "دوربین دستی") 3f else 1f
        canvas.translate(w / 2 - k.x * more * k.zoom * w, h / 2 - k.y * more * k.zoom * h)
        canvas.rotate(-k.angle * more)
        canvas.scale(k.zoom, k.zoom)
        canvas.translate(-w / 2, -h / 2)
        val shot = picture
        if (shot != null) {
            val side = minOf(shot.width, shot.height)
            crop.set((shot.width - side) / 2, (shot.height - side) / 2, (shot.width + side) / 2, (shot.height + side) / 2)
            canvas.drawBitmap(shot, crop, box, paint)
        } else drawSample(canvas, w, h)
        canvas.restore()

        paint.style = Paint.Style.FILL
        paint.color = 0xCC07050B.toInt()
        canvas.drawCircle(w - 15 * dp, h - 15 * dp, 13 * dp, paint)
        icon.setBounds((w - 24 * dp).toInt(), (h - 24 * dp).toInt(), (w - 6 * dp).toInt(), (h - 6 * dp).toInt())
        icon.draw(canvas)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * dp
        paint.color = 0x558E5CFF
        canvas.drawRoundRect(box, 14 * dp, 14 * dp, paint)
        paint.style = Paint.Style.FILL
        postInvalidateDelayed(60)
    }

    /** Stands in for the picture when no frame can be taken: a sun over two hills. */
    private fun drawSample(canvas: Canvas, w: Float, h: Float) {
        paint.style = Paint.Style.FILL
        paint.color = 0xFF2A1F45.toInt()
        canvas.drawRect(box, paint)
        paint.color = 0xFFFF3B5C.toInt()
        canvas.drawCircle(w * 0.68f, h * 0.32f, w * 0.11f, paint)
        val hills = Path().apply {
            moveTo(0f, h); lineTo(w * 0.33f, h * 0.45f); lineTo(w * 0.55f, h * 0.75f)
            lineTo(w * 0.74f, h * 0.55f); lineTo(w, h * 0.85f); lineTo(w, h); close()
        }
        paint.color = 0xFF8E5CFF.toInt()
        canvas.drawPath(hills, paint)
    }
}

/** A speed curve drawn small; the one in use is lit. */
@SuppressLint("ViewConstructor")
class CurveIcon(context: Context, val ease: Ease, name: String) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val box = RectF()
    var chosen = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        contentDescription = name
        tooltipText = name
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        box.set(dp, dp, w - dp, h - dp)
        paint.style = Paint.Style.FILL
        paint.color = if (chosen) 0xFF5B3BA8.toInt() else 0xFF1C1428.toInt()
        canvas.drawRoundRect(box, 12 * dp, 12 * dp, paint)
        val left = 9 * dp
        val right = w - 9 * dp
        val bottom = h - 10 * dp
        val top = 11 * dp
        path.reset()
        path.moveTo(left, bottom)
        if (ease.hold) {
            path.lineTo(right, bottom)
            path.lineTo(right, top)
        } else for (i in 1..24) {
            val t = i / 24f
            path.lineTo(left + (right - left) * t, bottom - (bottom - top) * ease.at(t))
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.2f * dp
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = if (chosen) Color.WHITE else 0xFFC9A6FF.toInt()
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xFFFF3B5C.toInt()
        canvas.drawCircle(left, bottom, 2.6f * dp, paint)
        canvas.drawCircle(right, top, 2.6f * dp, paint)
    }
}
