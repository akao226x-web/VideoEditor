package com.example.videoeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * A galaxy made of thousands of stars in three dimensions. The stars sit on spiral arms with a bright core and a
 * little dust, and the whole galaxy turns slowly in front of the eye. The colours follow the app: white, purple, red.
 */
class GalaxyView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val count = 2600
    private val px = FloatArray(count)
    private val py = FloatArray(count)
    private val pz = FloatArray(count)
    private val size = FloatArray(count)
    private val glow = FloatArray(count)
    private val colour = IntArray(count)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val coreGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private var yaw = 0f
    private var clock = 0f
    private var lastFrame = 0L
    private var coreShader: RadialGradient? = null
    private var coreShaderSize = 0f

    init {
        generate()
    }

    /** The stars, placed once: most on the spiral arms, some in the core, a few loose. */
    private fun generate() {
        val random = Random(20261231)
        for (i in 0 until count) {
            val inCore = random.nextFloat() < 0.18f
            val r: Float
            val angle: Float
            if (inCore) {
                r = 0.18f * random.nextFloat().pow(0.6f)
                angle = random.nextFloat() * 2f * PI.toFloat()
            } else {
                // Three arms, each one wound round the centre; the stars spread out from the arm
                val arm = random.nextInt(3) * (2f * PI.toFloat() / 3f)
                r = 0.18f + 0.82f * random.nextFloat().pow(0.7f)
                angle = arm + r * 4.2f + gauss(random) * (0.18f + 0.25f * r)
            }
            val spread = 0.04f + 0.10f * (1f - r)
            px[i] = r * cos(angle) + gauss(random) * spread * 0.4f
            pz[i] = r * sin(angle) + gauss(random) * spread * 0.4f
            py[i] = gauss(random) * (0.025f + 0.05f * (1f - r)) + if (inCore) gauss(random) * 0.08f else 0f

            size[i] = 0.9f + random.nextFloat() * 1.8f
            glow[i] = 0.35f + random.nextFloat() * 0.65f
            colour[i] = when {
                inCore && random.nextFloat() < 0.5f -> 0xFFFFF4FA.toInt()   // a warm white core
                random.nextFloat() < 0.12f -> 0xFFFF3B5C.toInt()             // a few red stars
                random.nextFloat() < 0.45f -> 0xFFC9A6FF.toInt()             // purple
                else -> 0xFFFFFFFF.toInt()
            }
        }
    }

    companion object {
        /** Seconds spent gliding from one viewing angle to the next */
        private const val ANGLE_TIME = 7f
        /** Tilt toward the eye, in radians: 0 is seen face-on, about 1.57 is edge-on */
        private val TILTS = floatArrayOf(0.25f, 0.95f, 1.5f, 0.6f, 1.25f)
    }

    private fun gauss(random: Random): Float {
        // Two uniform numbers into one roughly normal one
        val u = max(random.nextFloat(), 1e-4f)
        val v = random.nextFloat()
        return sqrt(-2f * kotlin.math.ln(u)) * cos(2f * PI.toFloat() * v)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.nanoTime()
        // A long pause (the view was hidden) must not jump the galaxy forward
        val dt = if (lastFrame == 0L) 0f else ((now - lastFrame) / 1_000_000_000f).coerceAtMost(0.05f)
        lastFrame = now
        yaw += dt * 0.12f
        clock = (clock + dt) % (ANGLE_TIME * TILTS.size)

        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h * 0.6f
        val scale = max(w, h) * 0.46f
        val cosY = cos(yaw)
        val sinY = sin(yaw)
        // The view glides between tilts: face-on, sideways, edge-on, and back
        val step = clock / ANGLE_TIME
        val from = step.toInt() % TILTS.size
        val to = (from + 1) % TILTS.size
        val f = step - step.toInt()
        val smooth = f * f * (3f - 2f * f)
        val tilt = TILTS[from] + (TILTS[to] - TILTS[from]) * smooth
        val cosX = cos(tilt)
        val sinX = sin(tilt)
        val focal = 1.9f

        // A soft purple light at the centre, drawn under the stars
        if (coreShader == null || coreShaderSize != scale) {
            coreShaderSize = scale
            coreShader = RadialGradient(
                cx, cy, scale * 0.42f,
                intArrayOf(0x66C9A6FF, 0x33FF3B5C, 0x00000000), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
            )
        }
        coreGlow.shader = coreShader
        canvas.drawCircle(cx, cy, scale * 0.42f, coreGlow)

        for (i in 0 until count) {
            // Turn round the vertical axis, then tip the whole galaxy toward the eye
            val x1 = px[i] * cosY + pz[i] * sinY
            val z1 = -px[i] * sinY + pz[i] * cosY
            val y2 = py[i] * cosX - z1 * sinX
            val z2 = py[i] * sinX + z1 * cosX
            val depth = focal / (focal - z2)
            val sx = cx + x1 * scale * depth
            val sy = cy + y2 * scale * depth
            if (sx < -4f || sx > w + 4f || sy < -4f || sy > h + 4f) continue
            // Stars at the back are dimmer and smaller
            val near = ((z2 + 1f) / 2f).coerceIn(0.15f, 1f)
            paint.color = colour[i]
            paint.alpha = (255f * glow[i] * near).toInt().coerceIn(0, 255)
            canvas.drawCircle(sx, sy, size[i] * depth * resources.displayMetrics.density * 0.6f, paint)
        }
        if (isAttachedToWindow() && visibility == VISIBLE) postInvalidateOnAnimation()
    }
}
