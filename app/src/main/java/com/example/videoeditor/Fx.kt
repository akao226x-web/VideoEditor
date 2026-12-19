package com.example.videoeditor

import android.content.Context
import android.graphics.*
import android.opengl.GLES20
import android.view.View
import androidx.annotation.OptIn
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

const val FX_GRAY = 0
const val FX_SHAKE = 1
const val FX_VIGNETTE = 2
const val FX_GLOW = 3
const val FX_GLITCH = 4
const val FX_RGB = 5
const val FX_RADIAL = 6
const val FX_DIRECTIONAL = 7
const val FX_DISPLACE = 8
const val FX_VELOCITY = 9
const val FX_CINEMA = 10
const val FX_SEPIA = 11
const val FX_COLD = 12
const val FX_WARM = 13
const val FX_DRAMA = 14
const val FX_VHS = 15
const val FX_STROBE = 16
const val FX_PIXEL = 17
const val FX_MIRROR = 18
const val FX_GRAIN = 19
const val FX_LEAK = 20
const val FX_DIGITAL = 21
const val FX_TAPE = 22
const val FX_SORT = 23
const val FX_RAYS = 24
const val FX_DOF = 25
const val FX_LINES = 26
const val FX_IMPACT = 27
const val FX_AURA = 28
const val FX_GHOST = 29
const val FX_EDGE = 30
const val FX_MBLUR = 31
const val FX_COPIES = 32
const val FX_HOT = 33
const val FX_TILES = 34
const val FX_ZOOM_IN = 35
const val FX_ZOOM_OUT = 36
const val FX_QUAKE = 37
const val FX_HAND = 38
const val FX_HIT = 39
const val FX_BLINK = 46
const val FX_FISHEYE = 47
const val FX_KALEIDO = 48
const val FX_RIPPLE = 49
const val FX_SWIRL = 50
const val FX_NEON = 51
const val FX_EDGEDET = 52
const val FX_MANGA = 53
val FX_NAMES = listOf(
    "سیاه‌وسفید", "لرزش", "هاله‌ی سیاه", "درخشش", "گلیچ",
    "RGB Split", "بلور شعاعی", "بلور جهت‌دار", "دیسپلیس", "ولاسیتی", "سینمایی",
    "قدیمی", "سرد", "گرم", "درام", "VHS", "فلاش", "موزاییک", "آینه", "دانه فیلم", "نشت نور",
    "اختلال دیجیتال", "نوار VHS", "پیکسل‌سورت", "پرتو نور", "عمق میدان", "خطوط سرعت", "فریم ضربه",
    "هاله‌ی انرژی", "ماندگاری تصویر", "درخشش لبه", "موشن بلور جهت‌دار", "کلون", "رنگ داغ", "کاشی",
    "زوم‌این", "زوم‌اوت", "لرزش زلزله", "لرزش دست", "لرزش ضربه",
    "ذرات نور", "آتش", "دود", "برق", "انرژی", "ذرات شناور",
    "فلش سیاه", "لنز ماهی", "کالیدوسکوپ", "موج آب", "گرداب",
    "نئون لبه", "تشخیص لبه", "مانگا"
)

/** English names too, so the search finds an effect by either. */
val FX_ALIASES = mapOf(
    FX_DIGITAL to "digital glitch", FX_TAPE to "vhs tape", FX_SORT to "pixel sorting", FX_RAYS to "god rays",
    FX_DOF to "depth of field dof", FX_LINES to "speed lines", FX_IMPACT to "impact frame", FX_AURA to "aura",
    FX_GHOST to "afterimage", FX_EDGE to "edge glow", FX_MBLUR to "motion blur", FX_COPIES to "clone",
    FX_HOT to "hot color", FX_TILES to "tiles mirror", FX_ZOOM_IN to "zoom in", FX_ZOOM_OUT to "zoom out",
    FX_QUAKE to "earthquake shake", FX_HAND to "handheld shake", FX_HIT to "hit shake impact",
    FX_LIGHT to "light particles sparkle", FX_FIRE to "fire flame", FX_SMOKE to "smoke", FX_LIGHTNING to "lightning thunder",
    FX_ENERGY to "energy", FX_FLOAT to "floating particles bokeh",
    FX_BLINK to "black flash blink eye", FX_FISHEYE to "fisheye lens bulge", FX_KALEIDO to "kaleidoscope",
    FX_RIPPLE to "water ripple wave", FX_SWIRL to "swirl twirl vortex",
    FX_NEON to "neon edge", FX_EDGEDET to "edge detection", FX_MANGA to "manga comic halftone"
)

/** Colours the person can pick for the aura, the edge glow and the rays. */
val FX_COLORS = intArrayOf(
    0xFFB066FF.toInt(), 0xFFFF3B5C.toInt(), 0xFF3DDCFF.toInt(), 0xFF5CFF8A.toInt(),
    0xFFFFE04A.toInt(), 0xFFFF9A3D.toInt(), 0xFFFF6BD0.toInt(), 0xFFFFFFFF.toInt()
)

fun fxRgb(option: Int): FloatArray {
    val c = FX_COLORS[option.coerceIn(0, FX_COLORS.size - 1)]
    return floatArrayOf(Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f)
}

private val IDENTITY = floatArrayOf(
    1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f
)

/** Between "no change" (t = 0) and the given colour matrix (t = 1). */
private fun lerpMatrix(target: FloatArray, t: Float) = ColorMatrix(FloatArray(20) { IDENTITY[it] + (target[it] - IDENTITY[it]) * t })

/** The strength of every effect at one moment. 0 means off. */
data class FxState(
    val gray: Float = 0f,
    val shake: Float = 0f,
    val shakeSpeed: Float = 0.5f,
    val vignette: Float = 0f,
    val glow: Float = 0f,
    val glitch: Float = 0f,
    val glitchSpeed: Float = 0.5f,
    val rgb: Float = 0f,
    val radial: Float = 0f,
    val directional: Float = 0f,
    /** 0..1 is a turn of half a circle. */
    val dirAngle: Float = 0f,
    val displace: Float = 0f,
    val displaceSpeed: Float = 0.5f,
    /** A rhythmic zoom punch with blur. It only changes the picture, never the speed or the sound. */
    val velocity: Float = 0f,
    val velocitySpeed: Float = 0.5f,
    /** Film look: black bars, teal and orange grade and darker corners. */
    val cinema: Float = 0f,
    val sepia: Float = 0f,
    val cold: Float = 0f,
    val warm: Float = 0f,
    val drama: Float = 0f,
    val vhs: Float = 0f,
    val strobe: Float = 0f,
    val strobeSpeed: Float = 0.5f,
    val pixel: Float = 0f,
    val mirror: Float = 0f,
    val grain: Float = 0f,
    val leak: Float = 0f,
    val leakSpeed: Float = 0.5f,
    val digital: Float = 0f,
    val tape: Float = 0f,
    val sort: Float = 0f,
    val rays: Float = 0f,
    val raysColor: Int = 0,
    val dof: Float = 0f,
    val speedLines: Float = 0f,
    val impact: Float = 0f,
    val aura: Float = 0f,
    val auraColor: Int = 0,
    val ghost: Float = 0f,
    val edge: Float = 0f,
    val edgeColor: Int = 0,
    val mblur: Float = 0f,
    val copies: Float = 0f,
    val hot: Float = 0f,
    val tiles: Float = 0f,
    val tilesMirror: Boolean = false,
    /** How much the picture is zoomed by the two zoom effects (1 = not at all). */
    val zoomScale: Float = 1f,
    val quake: Float = 0f,
    val quakeSpeed: Float = 0.5f,
    val hand: Float = 0f,
    val handSpeed: Float = 0.5f,
    val hit: Float = 0f,
    val hitSpeed: Float = 0.5f,
    /** Direction of the motion blur, as a half turn from 0 to 1. */
    val mblurAngle: Float = 0f,
    val fisheye: Float = 0f,
    val kaleido: Float = 0f,
    val ripple: Float = 0f,
    val swirl: Float = 0f,
    val lensSpeed: Float = 0.5f,
    /** The black flash: the picture closes like an eyelid and opens again. */
    val blink: Float = 0f,
    val blinkSpeed: Float = 0.5f,
    val neon: Float = 0f,
    val neonColor: Int = 0,
    val edgeDet: Float = 0f,
    /** Dark lines on a light picture instead of light lines on a dark one. */
    val edgeLight: Boolean = false,
    val manga: Float = 0f
) {
    /** How far the eyelids are shut (0 open, 1 closed): a quick blink every second or two. */
    fun blinkAt(time: Long): Float {
        if (blink <= 0f) return 0f
        val period = 1.7 / (0.5 + blinkSpeed * 2.0)
        val phase = (time / 1000.0 % period) / period
        val shut = 0.16
        if (phase > shut) return 0f
        return (sin(PI * phase / shut) * blink).toFloat()
    }

    fun lensPhase(time: Long): Float = (time % 100000) / 1000f * (0.5f + lensSpeed * 3f)

    /** Black and white flashes of the impact frame: a short burst a few times a second. */
    fun impactAt(time: Long): Float = if (impact > 0f && (time / 1000.0 * 3.0) % 1.0 < 0.22) impact else 0f

    /** Height (0..1) of the rolling band of the tape. */
    fun tapePos(time: Long): Float = ((time / 1000.0 * 0.25) % 1.0).toFloat()

    fun auraAt(time: Long): Float = (aura * (0.75 + 0.25 * sin(time / 1000.0 * 4))).toFloat()

    /** How far the ghost images trail behind, as fractions of the frame. */
    fun ghostDir(time: Long): FloatArray = floatArrayOf(
        (sin(time / 1000.0 * 1.7) * 0.05 * ghost).toFloat(), (cos(time / 1000.0 * 1.3) * 0.03 * ghost).toFloat()
    )

    /** Tiles across the picture. */
    val tileCount: Float get() = if (tiles > 0f) 2f + (tiles * 2.99f).toInt() else 0f

    /** The colour filters (old photo, cold, warm, dramatic) as one matrix. */
    val hasGrade: Boolean get() = sepia > 0f || cold > 0f || warm > 0f || drama > 0f || hot > 0f

    fun grade(): ColorMatrix {
        val m = ColorMatrix()
        if (sepia > 0f) m.postConcat(lerpMatrix(floatArrayOf(
            0.393f, 0.769f, 0.189f, 0f, 8f,
            0.349f, 0.686f, 0.168f, 0f, 0f,
            0.272f, 0.534f, 0.131f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        ), sepia))
        if (cold > 0f) m.postConcat(ColorMatrix(floatArrayOf(
            1f - 0.14f * cold, 0f, 0f, 0f, 0f,
            0f, 1f + 0.02f * cold, 0f, 0f, 4f * cold,
            0f, 0f, 1f + 0.22f * cold, 0f, 8f * cold,
            0f, 0f, 0f, 1f, 0f
        )))
        if (warm > 0f) m.postConcat(ColorMatrix(floatArrayOf(
            1f + 0.18f * warm, 0f, 0f, 0f, 6f * warm,
            0f, 1f + 0.04f * warm, 0f, 0f, 0f,
            0f, 0f, 1f - 0.22f * warm, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )))
        if (hot > 0f) {
            m.postConcat(ColorMatrix().apply { setSaturation(1f + hot * 0.5f) })
            m.postConcat(ColorMatrix(floatArrayOf(
                1f + 0.45f * hot, 0.1f * hot, 0f, 0f, 14f * hot,
                0f, 1f - 0.12f * hot, 0f, 0f, 0f,
                0f, 0f, 1f - 0.55f * hot, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        if (drama > 0f) {
            val s = 1f + drama * 0.4f
            val shift = 128f * (1f - s)
            m.postConcat(ColorMatrix().apply { setSaturation(1f + drama * 0.5f) })
            m.postConcat(ColorMatrix(floatArrayOf(
                s, 0f, 0f, 0f, shift, 0f, s, 0f, 0f, shift, 0f, 0f, s, 0f, shift, 0f, 0f, 0f, 1f, 0f
            )))
        }
        return m
    }

    /** Three rows and an offset for the shader, the same grade as in the preview. */
    fun gradeRows(): List<FloatArray> {
        val a = if (hasGrade) grade().array else IDENTITY
        return listOf(
            floatArrayOf(a[0], a[1], a[2]), floatArrayOf(a[5], a[6], a[7]), floatArrayOf(a[10], a[11], a[12]),
            floatArrayOf(a[4] / 255f, a[9] / 255f, a[14] / 255f)
        )
    }

    /** White flash of the strobe: sudden, then fading away. */
    fun flashAt(time: Long): Float {
        if (strobe <= 0f) return 0f
        val phase = (time / 1000.0 * (1.5 + strobeSpeed * 7)) % 1.0
        return ((1.0 - phase / 0.3).coerceAtLeast(0.0) * 0.8 * strobe).toFloat()
    }

    /** Where the band of light is, along the picture (about 0 to 1.35). */
    fun leakAt(time: Long): Float =
        (-0.1 + 1.55 * (0.5 + 0.5 * sin(time / 1000.0 * (0.4 + leakSpeed * 1.6) * 2 * PI))).toFloat()

    /** The grain moves a little every 40 ms. */
    fun grainSeed(time: Long): Float = ((time / 40) % 97).toFloat()

    /** Number of blocks across the picture. */
    val pixelCells: Float get() = 140f - 128f * pixel.coerceIn(0f, 1f)

    /** Corners get a little darker with the film look. */
    val vignetteTotal: Float get() = (vignette + cinema * 0.35f).coerceAtMost(1f)

    /** Height of each black bar as a fraction of the frame: the picture is cut to about 2.39:1, but never more than 14%. */
    fun barFraction(aspect: Float): Float =
        if (cinema <= 0f || aspect <= 0f) 0f else ((1f - aspect / 2.39f) / 2f).coerceIn(0f, 0.14f) * cinema

    /** The colours of the picture: black and white and the film grade together. */
    fun colorMatrix(): ColorMatrix {
        val m = ColorMatrix()
        m.setSaturation((1f - gray - cinema * 0.15f).coerceIn(0f, 1f))
        if (cinema > 0f) {
            val s = 1f + cinema * 0.12f
            val shift = 128f * (1f - s)
            val warm = 0.05f * cinema
            m.postConcat(ColorMatrix(floatArrayOf(
                s * (1f + warm), 0f, 0f, 0f, shift,
                0f, s, 0f, 0f, shift,
                0f, 0f, s * (1f - warm), 0f, shift,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        if (hasGrade) m.postConcat(grade())
        return m
    }

    private fun punch(time: Long): Float {
        if (velocity <= 0f) return 0f
        val wave = 0.5 + 0.5 * sin(time / 1000.0 * (0.6 + velocitySpeed * 2.4) * 2 * PI)
        return (wave * wave * wave * wave).toFloat() * velocity
    }

    fun radialAt(time: Long): Float = radial + punch(time) * 0.9f

    private fun plainShake(time: Long): Triple<Float, Float, Float> {
        val punchZoom = 1 + punch(time) * 0.2f
        if (shake <= 0f) return Triple(0f, 0f, punchZoom)
        val amount = shake * 0.04f
        val turns = time / 1000.0 * (3 + shakeSpeed * 12) * 2 * PI
        return Triple(
            (sin(turns) * amount).toFloat(), (sin(turns * 1.37 + 1.7) * amount).toFloat(), (1 + 2 * amount) * punchZoom
        )
    }

    /**
     * Offset as fractions of the frame, and the zoom that hides the edges. Four kinds of shake:
     * the smooth one, the earthquake (a new random jolt every few milliseconds), the handheld one
     * (slow and drifting) and the hit (a knock that dies away, over and over).
     */
    fun shakeAt(time: Long): Triple<Float, Float, Float> {
        var (dx, dy, zoom) = plainShake(time)
        if (quake > 0f) {
            val amount = quake * 0.05f
            val random = Random(time / (60 - (quakeSpeed * 40).toLong()))
            dx += (random.nextFloat() - 0.5f) * 2 * amount
            dy += (random.nextFloat() - 0.5f) * 2.6f * amount
            zoom *= 1 + 2.6f * amount
        }
        if (hand > 0f) {
            val amount = hand * 0.02f
            val turns = time / 1000.0 * (0.4 + handSpeed * 1.6) * 2 * PI
            dx += (amount * (sin(turns) * 0.6 + sin(turns * 2.3 + 1.0) * 0.4)).toFloat()
            dy += (amount * (sin(turns * 1.3 + 2.0) * 0.6 + sin(turns * 3.1) * 0.4)).toFloat()
            zoom *= 1 + 2.2f * amount
        }
        if (hit > 0f) {
            val amount = hit * 0.06f
            val phase = (time / 1000.0 * (1 + hitSpeed * 3)) % 1.0
            val fade = kotlin.math.exp(-phase * 7)
            dx += (amount * fade * cos(phase * 60)).toFloat()
            dy += (amount * fade * sin(phase * 47 + 0.5)).toFloat()
            zoom *= 1 + 2f * amount
        }
        return Triple(dx, dy, zoom * zoomScale)
    }

    /** Sideways jump of eight horizontal strips, as fractions of the width. */
    fun bandsAt(time: Long): FloatArray {
        val random = Random(time / (200 - (glitchSpeed * 150).toLong()))
        return FloatArray(8) {
            val jumps = random.nextFloat() < 0.4f
            val amount = (random.nextFloat() - 0.5f) * 0.25f * (glitch + digital * 1.4f)
            if (jumps) amount else 0f
        }
    }

    val split: Float get() = glitch * 0.02f + rgb * 0.03f + vhs * 0.006f + digital * 0.025f + tape * 0.004f

    /** Direction and length of the straight blur, as fractions of the frame. */
    val blurX: Float get() = cos(dirAngle * PI).toFloat() * directional * 0.08f + cos(mblurAngle * PI).toFloat() * mblur * 0.08f
    val blurY: Float get() = sin(dirAngle * PI).toFloat() * directional * 0.08f + sin(mblurAngle * PI).toFloat() * mblur * 0.08f

    fun warpPhase(time: Long): Float = (time % 100000) / 1000f * (1 + displaceSpeed * 8)

    val needsPicture: Boolean
        get() = glow > 0f || glitch > 0f || rgb > 0f || radial > 0f || directional > 0f || displace > 0f || velocity > 0f ||
            vhs > 0f || pixel > 0f || mirror > 0f || digital > 0f || tape > 0f || sort > 0f || rays > 0f || dof > 0f ||
            impact > 0f || aura > 0f || ghost > 0f || edge > 0f || mblur > 0f || copies > 0f || tiles > 0f ||
            fisheye > 0f || kaleido > 0f || ripple > 0f || swirl > 0f || neon > 0f || edgeDet > 0f || manga > 0f
}

fun Project.fxAt(time: Long): FxState {
    val active = effects.filter { !it.meta.hidden && it.visibleAt(time) }
    if (active.isEmpty()) return FxState()
    fun of(kind: Int) = active.filter { it.kind == kind }.maxByOrNull { it.intensityAt(time) }
    fun power(kind: Int) = of(kind)?.intensityAt(time) ?: 0f
    // The zoom grows the longer the effect has been running (zoom in), or shrinks towards its end (zoom out)
    fun rate(fx: Fx) = (0.04f + fx.speed * 0.4f) * (0.4f + fx.intensityAt(time) * 1.2f)
    fun zoomOf(now: Long): Float {
        var z = 1f
        of(FX_ZOOM_IN)?.takeIf { it.intensityAt(now) > 0f }?.let { z *= 1 + rate(it) * (now - it.atMs) / 1000f }
        of(FX_ZOOM_OUT)?.takeIf { it.intensityAt(now) > 0f }?.let { z *= 1 + rate(it) * (it.endMs - now) / 1000f }
        return z.coerceIn(1f, 8f)
    }
    return FxState(
        power(FX_GRAY),
        power(FX_SHAKE), of(FX_SHAKE)?.speed ?: 0.5f,
        power(FX_VIGNETTE),
        power(FX_GLOW),
        power(FX_GLITCH), of(FX_GLITCH)?.speed ?: 0.5f,
        power(FX_RGB),
        power(FX_RADIAL),
        power(FX_DIRECTIONAL), of(FX_DIRECTIONAL)?.speed ?: 0f,
        power(FX_DISPLACE), of(FX_DISPLACE)?.speed ?: 0.5f,
        power(FX_VELOCITY), of(FX_VELOCITY)?.speed ?: 0.5f,
        power(FX_CINEMA),
        power(FX_SEPIA), power(FX_COLD), power(FX_WARM), power(FX_DRAMA),
        power(FX_VHS),
        power(FX_STROBE), of(FX_STROBE)?.speed ?: 0.5f,
        power(FX_PIXEL), power(FX_MIRROR), power(FX_GRAIN),
        power(FX_LEAK), of(FX_LEAK)?.speed ?: 0.5f,
        power(FX_DIGITAL), power(FX_TAPE), power(FX_SORT),
        power(FX_RAYS), of(FX_RAYS)?.option ?: 0,
        power(FX_DOF), power(FX_LINES), power(FX_IMPACT),
        power(FX_AURA), of(FX_AURA)?.option ?: 0,
        power(FX_GHOST),
        power(FX_EDGE), of(FX_EDGE)?.option ?: 0,
        power(FX_MBLUR), power(FX_COPIES), power(FX_HOT),
        power(FX_TILES), (of(FX_TILES)?.option ?: 0) == 1,
        zoomScale = zoomOf(time),
        quake = power(FX_QUAKE), quakeSpeed = of(FX_QUAKE)?.speed ?: 0.5f,
        hand = power(FX_HAND), handSpeed = of(FX_HAND)?.speed ?: 0.5f,
        hit = power(FX_HIT), hitSpeed = of(FX_HIT)?.speed ?: 0.5f,
        mblurAngle = of(FX_MBLUR)?.speed ?: 0f,
        fisheye = power(FX_FISHEYE), kaleido = power(FX_KALEIDO), ripple = power(FX_RIPPLE), swirl = power(FX_SWIRL),
        lensSpeed = of(FX_RIPPLE)?.speed ?: of(FX_KALEIDO)?.speed ?: of(FX_SWIRL)?.speed ?: 0.5f,
        blink = power(FX_BLINK), blinkSpeed = of(FX_BLINK)?.speed ?: 0.5f,
        neon = power(FX_NEON), neonColor = of(FX_NEON)?.option ?: 0,
        edgeDet = power(FX_EDGEDET), edgeLight = (of(FX_EDGEDET)?.option ?: 0) == 1,
        manga = power(FX_MANGA)
    )
}

/** One full-screen shader pass. setUniforms runs for every frame with the time since the first frame. */
@OptIn(UnstableApi::class)
open class PassEffect(
    private val vertex: String,
    private val fragment: String,
    private val setUniforms: (GlProgram, Long, Float) -> Unit
) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram =
        object : BaseGlShaderProgram(false, 1) {
            private val program = try {
                GlProgram(vertex, fragment).apply {
                    setBufferAttribute(
                        "aPosition", GlUtil.getNormalizedCoordinateBounds(),
                        GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
                    )
                }
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e)
            }
            private var firstUs = -1L
            private var aspect = 1f

            override fun configure(inputWidth: Int, inputHeight: Int): Size {
                aspect = inputWidth.toFloat() / inputHeight
                return Size(inputWidth, inputHeight)
            }

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                if (firstUs < 0) firstUs = presentationTimeUs
                try {
                    program.use()
                    program.setSamplerTexIdUniform("uTex", inputTexId, 0)
                    setUniforms(program, (presentationTimeUs - firstUs) / 1000, aspect)
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e, presentationTimeUs)
                }
            }

            override fun release() {
                super.release()
                try {
                    program.delete()
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e)
                }
            }
        }
}

private const val VERTEX = """
attribute vec4 aPosition;
varying vec2 vTex;
void main() {
  gl_Position = aPosition;
  vTex = aPosition.xy * 0.5 + 0.5;
}
"""

private const val FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uGray, uVignette, uGlow, uDx, uDy, uZoom, uSplit, uRadial, uWarp, uPhase, uCinema, uBar;
uniform float uVhs, uFlash, uCells, uMirror, uGrain, uSeed, uLeak, uLeakPos, uAspect;
uniform float uDig, uTape, uTapePos, uSort, uRays, uDof, uLines, uImpact, uAura, uGhost, uEdge, uClone, uTiles, uTileMirror;
uniform float uFish, uKal, uRip, uSwirl, uLens, uBlink, uNeon, uEdgeDet, uEdgeLight, uManga;
uniform vec3 uNeonCol;
uniform vec3 uRaysCol, uAuraCol, uEdgeCol;
uniform vec2 uGhostDir;
uniform vec3 uRowR, uRowG, uRowB, uOff;
uniform vec2 uDir;
uniform vec4 uBandsA, uBandsB;
varying vec2 vTex;

vec3 pick(vec2 p) {
  // Past the edge the picture goes on mirrored, so a shifted strip never leaves a black gap
  return texture2D(uTex, 1.0 - abs(1.0 - mod(p, 2.0))).rgb;
}

vec3 split(vec2 p) {
  return vec3(pick(p - vec2(uSplit, 0.0)).r, pick(p).g, pick(p + vec2(uSplit, 0.0)).b);
}

float hash(float n) { return fract(sin(n * 12.9898) * 43758.5453); }
float lum(vec3 c) { return dot(c, vec3(0.213, 0.715, 0.072)); }

float band(float i) {
  if (i < 0.5) return uBandsA.x;
  if (i < 1.5) return uBandsA.y;
  if (i < 2.5) return uBandsA.z;
  if (i < 3.5) return uBandsA.w;
  if (i < 4.5) return uBandsB.x;
  if (i < 5.5) return uBandsB.y;
  if (i < 6.5) return uBandsB.z;
  return uBandsB.w;
}

void main() {
  vec2 p = (vTex - 0.5 - vec2(uDx, -uDy)) / uZoom + 0.5;
  p.x -= band(clamp(floor((1.0 - vTex.y) * 8.0), 0.0, 7.0));
  if (uWarp > 0.0) {
    p += uWarp * 0.03 * vec2(
      sin(p.y * 23.0 + uPhase) + sin(p.y * 57.0 - uPhase * 1.7) * 0.4,
      cos(p.x * 19.0 + uPhase * 1.3) + cos(p.x * 43.0 - uPhase) * 0.4);
  }
  if (uCells > 0.0) {
    vec2 cells = vec2(uCells, uCells / uAspect);
    p = (floor(p * cells) + 0.5) / cells;
  }
  if (uMirror > 0.5 && p.x > 0.5) p.x = 1.0 - p.x;
  if (uTiles > 0.5) {
    vec2 t = p * uTiles;
    vec2 f = fract(t);
    if (uTileMirror > 0.5) {
      vec2 m = mod(t, 2.0);
      f = vec2(m.x > 1.0 ? 2.0 - m.x : m.x, m.y > 1.0 ? 2.0 - m.y : m.y);
    }
    p = f;
  }
  if (uFish > 0.0) {
    vec2 q = (p - 0.5) * vec2(uAspect, 1.0);
    float r = length(q);
    q *= 1.0 - uFish * 0.65 * (1.0 - smoothstep(0.0, 0.75, r));
    p = q / vec2(uAspect, 1.0) + 0.5;
  }
  if (uKal > 0.0) {
    vec2 q = (p - 0.5) * vec2(uAspect, 1.0);
    float r = length(q);
    float a = atan(q.y, q.x) + uLens * 0.25;
    float seg = 6.28318 / 6.0;
    a = abs(mod(a, seg) - seg * 0.5);
    vec2 k = vec2(cos(a), sin(a)) * r;
    p = mix(p, k / vec2(uAspect, 1.0) + 0.5, clamp(uKal * 1.6, 0.0, 1.0));
  }
  if (uRip > 0.0) {
    vec2 q = (p - 0.5) * vec2(uAspect, 1.0);
    float r = length(q);
    vec2 d = q / max(r, 0.0001);
    p += d / vec2(uAspect, 1.0) * sin(r * 38.0 - uLens * 4.0) * 0.016 * uRip * smoothstep(0.0, 0.2, r);
  }
  if (uSwirl > 0.0) {
    vec2 q = (p - 0.5) * vec2(uAspect, 1.0);
    float r = length(q);
    float a = uSwirl * 4.5 * sin(uLens * 0.9) * (1.0 - smoothstep(0.0, 0.72, r));
    float ca = cos(a);
    float sa = sin(a);
    q = vec2(q.x * ca - q.y * sa, q.x * sa + q.y * ca);
    p = q / vec2(uAspect, 1.0) + 0.5;
  }
  if (uDig > 0.0) {
    float slot = floor(uSeed / 3.0);
    vec2 cell = floor(vec2(vTex.x * 10.0, vTex.y * 14.0));
    float h = hash(cell.x * 7.0 + cell.y * 31.0 + slot * 17.0);
    float row = hash(floor(vTex.y * 30.0) + slot * 5.0);
    if (h > 1.0 - 0.18 * uDig) p.x += (hash(h * 91.0) - 0.5) * 0.35 * uDig;
    if (row > 1.0 - 0.1 * uDig) p.x += (row - 0.95) * 2.0 * uDig;
  }
  if (uTape > 0.0) {
    float inBand = smoothstep(0.1, 0.0, abs(vTex.y - uTapePos));
    p.x += uTape * (inBand * 0.05 * sin(vTex.y * 220.0) + 0.002 * sin(vTex.y * 70.0 + uSeed * 0.5));
  }
  if (uSort > 0.0) {
    float slot = floor(uSeed / 6.0);
    float row = floor(vTex.y * 100.0);
    if (hash(row + slot * 3.0) < 0.55 * uSort) {
      float len = 0.12 + 0.5 * hash(row * 1.7 + slot);
      float xs = floor(p.x / len) * len;
      if (lum(pick(vec2(xs, p.y))) > 0.3) p.x = xs;
    }
  }
  p.x += uVhs * 0.003 * sin(vTex.y * 90.0 + uPhase * 3.0);
  vec3 c;
  if (uClone > 0.0) {
    float m = 1.0 - 0.3 * uClone;
    vec2 q = (vTex - 0.5) / m + 0.5;
    c = vec3(0.0);
    if (q.x >= 0.0 && q.x <= 1.0 && q.y >= 0.0 && q.y <= 1.0) c = split(q);
    else {
      float sc = 0.55 * m;
      vec2 l = (vTex - vec2(0.14, 0.5)) / sc + 0.5;
      vec2 r = (vTex - vec2(0.86, 0.5)) / sc + 0.5;
      if (l.x >= 0.0 && l.x <= 1.0 && l.y >= 0.0 && l.y <= 1.0) c = pick(l) * 0.75;
      else if (r.x >= 0.0 && r.x <= 1.0 && r.y >= 0.0 && r.y <= 1.0) c = pick(r) * 0.75;
    }
  } else c = split(p);
  if (uRadial > 0.0 || dot(uDir, uDir) > 0.0) {
    vec3 sum = c;
    for (int i = 1; i <= 8; i++) {
      float k = float(i) / 8.0;
      sum += split(0.5 + (p - 0.5) * (1.0 - k * uRadial * 0.18) + uDir * (k - 0.5));
    }
    c = sum / 9.0;
  }
  if (uDof > 0.0) {
    float r = uDof * 0.025 * smoothstep(0.12, 0.65, distance(vTex, vec2(0.5, 0.45)));
    vec3 sum = c;
    for (int i = 0; i < 12; i++) {
      float a = float(i) * 0.5236;
      sum += pick(p + vec2(cos(a), sin(a)) * r * (0.5 + 0.5 * mod(float(i), 2.0)));
    }
    c = sum / 13.0;
  }
  if (uGhost > 0.0) {
    for (int i = 1; i <= 3; i++) {
      c = max(c, pick(p - uGhostDir * float(i)) * (0.62 - 0.17 * float(i)) * vec3(0.85, 0.9, 1.1));
    }
  }
  if (uRays > 0.0) {
    vec2 stepv = (vec2(0.5, 0.12) - vTex) / 14.0;
    vec2 s = vTex;
    float w = 1.0;
    float a = 0.0;
    for (int i = 0; i < 14; i++) {
      s += stepv;
      a += lum(max(pick(s) - 0.5, 0.0)) * w;
      w *= 0.92;
    }
    c += uRaysCol * a * uRays * 0.35;
  }
  if (uAura > 0.0) {
    float a = 0.0;
    for (int i = 0; i < 12; i++) {
      float ang = float(i) * 0.5236;
      vec2 d = vec2(cos(ang), sin(ang));
      a += lum(max(pick(p + d * 0.03) - 0.4, 0.0)) + lum(max(pick(p + d * 0.07) - 0.4, 0.0));
    }
    c += uAuraCol * (a / 24.0) * 2.5 * uAura;
  }
  if (uEdge > 0.0) {
    float gx = lum(pick(p + vec2(0.004, 0.0))) - lum(pick(p - vec2(0.004, 0.0)));
    float gy = lum(pick(p + vec2(0.0, 0.004 * uAspect))) - lum(pick(p - vec2(0.0, 0.004 * uAspect)));
    float e = smoothstep(0.04, 0.22, length(vec2(gx, gy)));
    c = c * (1.0 - 0.4 * uEdge) + uEdgeCol * e * 1.6 * uEdge;
  }
  if (uNeon > 0.0 || uEdgeDet > 0.0 || uManga > 0.0) {
    vec2 o = vec2(0.0035, 0.0035 * uAspect);
    float sa = lum(pick(p + vec2(-o.x, -o.y)));
    float sb = lum(pick(p + vec2(0.0, -o.y)));
    float sc = lum(pick(p + vec2(o.x, -o.y)));
    float sd = lum(pick(p + vec2(-o.x, 0.0)));
    float sf = lum(pick(p + vec2(o.x, 0.0)));
    float sg = lum(pick(p + vec2(-o.x, o.y)));
    float sh = lum(pick(p + vec2(0.0, o.y)));
    float si = lum(pick(p + o));
    float gx = (sc + 2.0 * sf + si) - (sa + 2.0 * sd + sg);
    float gy = (sg + 2.0 * sh + si) - (sa + 2.0 * sb + sc);
    float e = clamp(length(vec2(gx, gy)), 0.0, 1.0);
    if (uNeon > 0.0) {
      vec3 n = uNeonCol * smoothstep(0.05, 0.45, e) * 2.2;
      c = mix(c, c * 0.1 + n, min(uNeon, 1.0));
    }
    if (uEdgeDet > 0.0) {
      float l = smoothstep(0.06, 0.4, e);
      vec3 line = uEdgeLight > 0.5 ? vec3(1.0 - l) : vec3(l);
      c = mix(c, line, min(uEdgeDet, 1.0));
    }
    if (uManga > 0.0) {
      float lm = lum(c);
      vec2 rot = vec2(p.x * 0.7071 + p.y * 0.7071, -p.x * 0.7071 + p.y * 0.7071) * 70.0;
      float dots = step(length(fract(rot) - 0.5), (1.0 - lm) * 0.7);
      float m = lm > 0.72 ? 1.0 : (lm < 0.22 ? 0.0 : 1.0 - dots);
      m = min(m, 1.0 - smoothstep(0.1, 0.4, e));
      c = mix(c, vec3(m), min(uManga, 1.0));
    }
  }
  if (uGlow > 0.0) {
    // Bloom: the bright parts spread wide and soft, and the whole picture goes a little dreamy
    vec3 bloom = vec3(0.0);
    vec3 soft = vec3(0.0);
    for (int i = 0; i < 12; i++) {
      float a = float(i) * 0.5236;
      vec2 d = vec2(cos(a), sin(a));
      vec3 s1 = pick(p + d * 0.012);
      vec3 s2 = pick(p + d * 0.032);
      vec3 s3 = pick(p + d * 0.065);
      soft += s1 + s2 + s3;
      bloom += max(s1 - 0.4, 0.0) + max(s2 - 0.4, 0.0) * 1.2 + max(s3 - 0.4, 0.0) * 1.4;
    }
    c = mix(c, soft / 36.0, 0.3 * uGlow);
    c += bloom / 36.0 * 2.8 * uGlow;
  }
  if (uCinema > 0.0) {
    float l = dot(c, vec3(0.213, 0.715, 0.072));
    c = mix(vec3(l), c, 1.0 - uCinema * 0.15);
    float s = 1.0 + uCinema * 0.12;
    c = c * vec3(s * (1.0 + 0.05 * uCinema), s, s * (1.0 - 0.05 * uCinema)) + (1.0 - s) * 0.5;
  }
  c = mix(c, vec3(dot(c, vec3(0.213, 0.715, 0.072))), uGray);
  c = vec3(dot(uRowR, c), dot(uRowG, c), dot(uRowB, c)) + uOff;
  if (uVhs > 0.0) {
    c *= 1.0 - uVhs * 0.22 * (0.5 + 0.5 * sin(vTex.y * 480.0));
    c = mix(c, vec3(dot(c, vec3(0.213, 0.715, 0.072))), uVhs * 0.2);
  }
  if (uTape > 0.0) {
    c += smoothstep(0.05, 0.0, abs(vTex.y - uTapePos)) * 0.25 * uTape;
    float n = hash(floor(vTex.y * 240.0) + uSeed);
    c += (n - 0.5) * 0.2 * uTape * step(0.8, hash(floor(vTex.y * 60.0) + uSeed * 0.5));
    c *= 1.0 - uTape * 0.2 * (0.5 + 0.5 * sin(vTex.y * 480.0));
    c = mix(c, vec3(lum(c)), uTape * 0.25);
  }
  if (uGrain > 0.0) {
    float n = fract(sin(dot(floor(vTex * vec2(320.0, 180.0)), vec2(12.9898, 78.233)) + uSeed) * 43758.5453);
    c += (n - 0.5) * 0.35 * uGrain;
  }
  if (uLeak > 0.0) {
    float d = abs(vTex.x + (1.0 - vTex.y) * 0.35 - uLeakPos);
    c += vec3(1.0, 0.5, 0.22) * smoothstep(0.35, 0.0, d) * 0.7 * uLeak
       + vec3(0.9, 0.1, 0.5) * smoothstep(0.7, 0.0, d) * 0.25 * uLeak;
  }
  if (uLines > 0.0) {
    vec2 q = (vTex - 0.5) * vec2(uAspect, 1.0);
    float id = floor((atan(q.y, q.x) + 3.14159) / 6.28318 * 80.0);
    float h = hash(id + floor(uSeed / 3.0) * 7.0);
    c = mix(c, vec3(1.0), smoothstep(0.28, 0.62, length(q)) * step(0.55, h) * uLines * 0.9);
  }
  if (uImpact > 0.0) {
    float v = step(0.5, lum(c));
    c = mix(c, vec3(1.0 - v), uImpact);
  }
  if (uBlink > 0.0) {
    float lid = uBlink * 0.52;
    float open = smoothstep(lid - 0.02, lid + 0.05, vTex.y) * smoothstep(lid - 0.02, lid + 0.05, 1.0 - vTex.y);
    c *= open * (1.0 - 0.35 * uBlink);
  }
  c = mix(c, vec3(1.0), uFlash);
  c *= 1.0 - uVignette * smoothstep(0.3, 0.72, distance(vTex, vec2(0.5)));
  if (vTex.y < uBar || vTex.y > 1.0 - uBar) c = vec3(0.0);
  gl_FragColor = vec4(c, 1.0);
}
"""

private const val TRANSITION_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uKind, uP, uAspect;
varying vec2 vTex;

vec3 pick(vec2 p) {
  if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0) return vec3(0.0);
  return texture2D(uTex, p).rgb;
}

void main() {
  float bump = sin(uP * 3.14159);
  vec2 p = vTex;
  vec3 c = vec3(0.0);
  if (uKind < 5.5) {
    for (int i = 0; i < 9; i++) c += pick(p + vec2((float(i) - 4.0) * 0.03 * bump, 0.0));
    c /= 9.0;
  } else if (uKind < 6.5) {
    vec2 q = (p - 0.5) / (1.0 + 0.2 * bump) + 0.5 + vec2(sin(uP * 47.0), cos(uP * 61.0)) * 0.05 * bump;
    c = pick(q);
  } else if (uKind < 7.5) {
    float angle = uP < 0.5 ? uP * uP * 12.566 : -(1.0 - uP) * (1.0 - uP) * 12.566;
    float zoom = 1.0 + 1.2 * bump;
    for (int i = 0; i < 5; i++) {
      float a = angle + (float(i) - 2.0) * 0.05 * bump;
      vec2 q = (p - 0.5) * vec2(uAspect, 1.0) / zoom;
      q = vec2(q.x * cos(a) - q.y * sin(a), q.x * sin(a) + q.y * cos(a));
      c += pick(q / vec2(uAspect, 1.0) + 0.5);
    }
    c /= 5.0;
  } else {
    float strip = floor((1.0 - p.y) * 8.0);
    float jump = (fract(sin(strip * 91.7 + floor(uP * 9.0) * 13.3) * 437.5) - 0.5) * 0.45 * bump;
    float s = 0.05 * bump;
    vec2 q = vec2(fract(p.x + jump), p.y);
    c = vec3(pick(q - vec2(s, 0.0)).r, pick(q).g, pick(q + vec2(s, 0.0)).b);
  }
  gl_FragColor = vec4(c, 1.0);
}
"""

/** The effects in the exported video. timelineStart is where the clip being processed begins. */
@OptIn(UnstableApi::class)
class FxEffect(project: Project, timelineStart: Long) : PassEffect(VERTEX, FRAGMENT, { program, since, aspect ->
    val time = timelineStart + since
    val state = project.fxAt(time)
    val (dx, dy, zoom) = state.shakeAt(time)
    val bands = state.bandsAt(time)
    val rows = state.gradeRows()
    program.setFloatsUniform("uRowR", rows[0])
    program.setFloatsUniform("uRowG", rows[1])
    program.setFloatsUniform("uRowB", rows[2])
    program.setFloatsUniform("uOff", rows[3])
    program.setFloatUniform("uVhs", state.vhs)
    program.setFloatUniform("uFlash", state.flashAt(time))
    program.setFloatUniform("uCells", if (state.pixel > 0f) state.pixelCells else 0f)
    program.setFloatUniform("uMirror", state.mirror)
    program.setFloatUniform("uGrain", state.grain)
    program.setFloatUniform("uSeed", state.grainSeed(time))
    program.setFloatUniform("uLeak", state.leak)
    program.setFloatUniform("uLeakPos", state.leakAt(time))
    program.setFloatUniform("uAspect", aspect)
    program.setFloatUniform("uDig", state.digital)
    program.setFloatUniform("uTape", state.tape)
    program.setFloatUniform("uTapePos", state.tapePos(time))
    program.setFloatUniform("uSort", state.sort)
    program.setFloatUniform("uRays", state.rays)
    program.setFloatsUniform("uRaysCol", fxRgb(state.raysColor))
    program.setFloatUniform("uDof", state.dof)
    program.setFloatUniform("uLines", state.speedLines)
    program.setFloatUniform("uImpact", state.impactAt(time))
    program.setFloatUniform("uAura", state.auraAt(time))
    program.setFloatsUniform("uAuraCol", fxRgb(state.auraColor))
    program.setFloatUniform("uGhost", state.ghost)
    program.setFloatsUniform("uGhostDir", state.ghostDir(time))
    program.setFloatUniform("uEdge", state.edge)
    program.setFloatsUniform("uEdgeCol", fxRgb(state.edgeColor))
    program.setFloatUniform("uClone", state.copies)
    program.setFloatUniform("uTiles", state.tileCount)
    program.setFloatUniform("uTileMirror", if (state.tilesMirror) 1f else 0f)
    program.setFloatUniform("uGray", state.gray)
    program.setFloatUniform("uVignette", state.vignetteTotal)
    program.setFloatUniform("uCinema", state.cinema)
    program.setFloatUniform("uBar", state.barFraction(aspect))
    program.setFloatUniform("uGlow", state.glow)
    program.setFloatUniform("uDx", dx)
    program.setFloatUniform("uDy", dy)
    program.setFloatUniform("uZoom", zoom)
    program.setFloatUniform("uSplit", state.split)
    program.setFloatUniform("uRadial", state.radialAt(time))
    program.setFloatUniform("uWarp", state.displace)
    program.setFloatUniform("uFish", state.fisheye)
    program.setFloatUniform("uKal", state.kaleido)
    program.setFloatUniform("uRip", state.ripple)
    program.setFloatUniform("uSwirl", state.swirl)
    program.setFloatUniform("uNeon", state.neon)
    program.setFloatsUniform("uNeonCol", fxRgb(state.neonColor))
    program.setFloatUniform("uEdgeDet", state.edgeDet)
    program.setFloatUniform("uEdgeLight", if (state.edgeLight) 1f else 0f)
    program.setFloatUniform("uManga", state.manga)
    program.setFloatUniform("uLens", state.lensPhase(time))
    program.setFloatUniform("uBlink", state.blinkAt(time))
    program.setFloatUniform("uPhase", state.warpPhase(time))
    program.setFloatsUniform("uDir", floatArrayOf(state.blurX, state.blurY))
    program.setFloatsUniform("uBandsA", bands.copyOfRange(0, 4))
    program.setFloatsUniform("uBandsB", bands.copyOfRange(4, 8))
})

/** Blur swipe, shake, spin and glitch cuts; the old picture has already been laid over the new one. */
@OptIn(UnstableApi::class)
class TransitionEffect(clip: Clip) : PassEffect(VERTEX, TRANSITION_FRAGMENT, { program, since, aspect ->
    program.setFloatUniform("uKind", clip.transition.toFloat())
    program.setFloatUniform("uP", Transitions.progress(clip, since) ?: 0f)
    program.setFloatUniform("uAspect", aspect)
})

/** Preview of the picture effects, drawn from a small copy of the video picture. */
class FxLayer(context: Context) : View(context) {
    private var picture: Bitmap? = null
    private var state = FxState()
    private var time = 0L
    private var gray: ColorFilter? = null

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var tiny: Bitmap? = null
    private val blocky = Paint()
    private val channelPaints = listOf(0, 1, 2).map { channel ->
        Paint(Paint.FILTER_BITMAP_FLAG).apply {
            val keep = ColorMatrix(FloatArray(20))
            keep.array[channel * 6] = 1f
            keep.array[18] = 1f
            colorFilter = ColorMatrixColorFilter(keep)
            xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        }
    }
    private val glowPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        // Keep only the bright parts
        colorFilter = ColorMatrixColorFilter(
            floatArrayOf(
                2f, 0f, 0f, 0f, -255f,
                0f, 2f, 0f, 0f, -255f,
                0f, 0f, 2f, 0f, -255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
    }

    private var plainDraw = false

    fun show(picture: Bitmap?, state: FxState, time: Long, gray: ColorFilter?, plainPicture: Boolean = false) {
        this.plainDraw = plainPicture
        this.picture = picture
        this.state = state
        this.time = time
        this.gray = gray
        invalidate()
    }

    private val lidPaint = Paint().apply { color = Color.BLACK }

    /** The black flash: two lids close from the top and the bottom and open again. */
    private fun lids(canvas: Canvas) {
        val shut = state.blinkAt(time)
        if (shut <= 0f) return
        val h = height.toFloat()
        val w = width.toFloat()
        val lid = shut * 0.52f * h
        canvas.drawRect(0f, 0f, w, lid + h * 0.015f, lidPaint)
        canvas.drawRect(0f, h - lid - h * 0.015f, w, h, lidPaint)
        lidPaint.alpha = (shut * 0.35f * 255).toInt()
        canvas.drawRect(0f, 0f, w, h, lidPaint)
        lidPaint.alpha = 255
    }

    private fun smooth(from: Float, to: Float, x: Float): Float {
        val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    override fun onDraw(canvas: Canvas) {
        val source = picture
        if (source == null) {
            lids(canvas)
            return
        }
        val w = width.toFloat()
        val h = height.toFloat()
        val all = RectF(0f, 0f, w, h)
        // The edge of the captured picture can hold a stray green line, so the outer pixels are left out
        val inner = Rect(2, 2, source.width - 2, source.height - 2)
        paint.colorFilter = gray
        when {
            state.tiles > 0f -> {
                val n = state.tileCount.toInt()
                for (gy in 0 until n) for (gx in 0 until n) {
                    canvas.save()
                    val cx = (gx + 0.5f) * w / n
                    val cy = (gy + 0.5f) * h / n
                    if (state.tilesMirror) canvas.scale(if (gx % 2 == 1) -1f else 1f, if (gy % 2 == 1) -1f else 1f, cx, cy)
                    canvas.drawBitmap(source, inner, RectF(gx * w / n, gy * h / n, (gx + 1) * w / n, (gy + 1) * h / n), paint)
                    canvas.restore()
                }
            }
            state.copies > 0f -> {
                canvas.drawColor(Color.BLACK)
                val m = 1f - 0.3f * state.copies
                val side = Paint(paint).apply { alpha = 190 }
                for (sx in listOf(0.14f, 0.86f)) {
                    canvas.save()
                    canvas.scale(0.55f * m, 0.55f * m, w * sx, h / 2)
                    canvas.drawBitmap(source, inner, all, side)
                    canvas.restore()
                }
                canvas.save()
                canvas.scale(m, m, w / 2, h / 2)
                canvas.drawBitmap(source, inner, all, paint)
                canvas.restore()
            }
            state.pixel > 0f -> {
                val across = state.pixelCells.toInt().coerceAtLeast(4)
                val down = maxOf(2, (across * h / w).toInt())
                val small = tiny?.takeIf { it.width == across && it.height == down }
                    ?: Bitmap.createBitmap(across, down, Bitmap.Config.ARGB_8888).also { tiny = it }
                Canvas(small).drawBitmap(source, inner, Rect(0, 0, across, down), paint)
                canvas.drawBitmap(small, null, all, blocky)
            }
            state.mirror > 0f -> {
                val half = source.width / 2
                val left = Rect(2, 2, half, source.height - 2)
                canvas.drawBitmap(source, left, RectF(0f, 0f, w / 2, h), paint)
                canvas.save()
                canvas.scale(-1f, 1f, w / 2, 0f)
                canvas.drawBitmap(source, left, RectF(0f, 0f, w / 2, h), paint)
                canvas.restore()
            }
            state.radialAt(time) > 0f || state.blurX != 0f || state.blurY != 0f -> {
                canvas.drawColor(Color.BLACK)
                // Copies with weight 1/(n+1) add up to an average, which is a blur
                for (j in 0 until 7) {
                    val k = j / 6f
                    paint.alpha = 255 / (j + 1)
                    canvas.save()
                    val grow = 1 + k * state.radialAt(time) * 0.18f
                    canvas.scale(grow, grow, w / 2, h / 2)
                    canvas.translate(state.blurX * w * (k - 0.5f), state.blurY * h * (k - 0.5f))
                    canvas.drawBitmap(source, inner, all, paint)
                    canvas.restore()
                }
                paint.alpha = 255
            }
            state.kaleido > 0f -> {
                canvas.drawColor(Color.BLACK)
                val centerX = w / 2
                val centerY = h / 2
                val reach = maxOf(w, h)
                for (k in 0 until 6) {
                    val wedge = Path().apply {
                        moveTo(centerX, centerY)
                        lineTo(centerX + reach, centerY)
                        lineTo(centerX + reach * cos(PI / 3).toFloat(), centerY + reach * sin(PI / 3).toFloat())
                        close()
                        transform(Matrix().apply { setRotate(k * 60f, centerX, centerY) })
                    }
                    canvas.save()
                    canvas.clipPath(wedge)
                    canvas.rotate(k * 60f + state.lensPhase(time) * 14f, centerX, centerY)
                    if (k % 2 == 1) canvas.scale(1f, -1f, centerX, centerY)
                    canvas.scale(1.5f, 1.5f, centerX, centerY)
                    canvas.drawBitmap(source, inner, all, paint)
                    canvas.restore()
                }
            }
            state.fisheye > 0f || state.ripple > 0f || state.swirl > 0f -> {
                canvas.drawColor(Color.BLACK)
                val n = 20
                val phase = state.lensPhase(time)
                val aspect = w / h
                val verts = FloatArray((n + 1) * (n + 1) * 2)
                for (j in 0..n) for (i in 0..n) {
                    var qx = (i / n.toFloat() - 0.5f) * aspect
                    var qy = j / n.toFloat() - 0.5f
                    val r = kotlin.math.sqrt(qx * qx + qy * qy)
                    if (state.fisheye > 0f) {
                        val grow = 1f + state.fisheye * 0.65f * (1f - smooth(0f, 0.75f, r))
                        qx *= grow
                        qy *= grow
                    }
                    if (state.ripple > 0f && r > 0.0001f) {
                        val push = sin(r * 38f - phase * 4f) * 0.016f * state.ripple * smooth(0f, 0.2f, r)
                        qx -= qx / r * push
                        qy -= qy / r * push
                    }
                    if (state.swirl > 0f) {
                        val a = -state.swirl * 4.5f * sin(phase * 0.9f) * (1f - smooth(0f, 0.72f, r))
                        val rx = qx * cos(a) - qy * sin(a)
                        qy = qx * sin(a) + qy * cos(a)
                        qx = rx
                    }
                    val at = (j * (n + 1) + i) * 2
                    verts[at] = (qx / aspect + 0.5f) * w
                    verts[at + 1] = (qy + 0.5f) * h
                }
                canvas.drawBitmapMesh(source, n, n, verts, 0, null, 0, paint)
            }
            state.displace > 0f -> {
                canvas.drawColor(Color.BLACK)
                val n = 12
                val phase = state.warpPhase(time)
                val verts = FloatArray((n + 1) * (n + 1) * 2)
                for (j in 0..n) for (i in 0..n) {
                    val at = (j * (n + 1) + i) * 2
                    verts[at] = i * w / n + sin(j * 0.9f + phase) * state.displace * 0.03f * w
                    verts[at + 1] = j * h / n + cos(i * 0.8f + phase * 1.3f) * state.displace * 0.03f * h
                }
                canvas.drawBitmapMesh(source, n, n, verts, 0, null, 0, paint)
            }
            state.glitch > 0f || state.rgb > 0f || state.vhs > 0f || state.digital > 0f || state.tape > 0f -> {
                canvas.drawColor(Color.BLACK)
                val bands = state.bandsAt(time)
                for (i in 0 until 8) {
                    val part = Rect(2, maxOf(2, source.height * i / 8), source.width - 2, minOf(source.height - 2, source.height * (i + 1) / 8))
                    if (gray != null) {
                        // Black and white leaves no colours to split
                        strip(canvas, source, part, bands[i] * w, h * i / 8f, h * (i + 1) / 8f, w, paint)
                        continue
                    }
                    channelPaints.forEachIndexed { channel, channelPaint ->
                        val shift = (bands[i] + (channel - 1) * state.split) * w
                        strip(canvas, source, part, shift, h * i / 8f, h * (i + 1) / 8f, w, channelPaint)
                    }
                }
            }
            plainDraw -> canvas.drawBitmap(source, inner, all, paint)
        }
        if (state.glow > 0f) {
            // A blurred copy: laid over softly, and its bright parts added as bloom
            val sw = maxOf(4, source.width / 6)
            val sh = maxOf(4, source.height / 6)
            val small = glowSmall?.takeIf { it.width == sw && it.height == sh }
                ?: Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).also { glowSmall = it }
            Canvas(small).drawBitmap(source, inner, Rect(0, 0, sw, sh), paint)
            plain.alpha = (state.glow * 0.3f * 255).toInt()
            canvas.drawBitmap(small, null, all, plain)
            plain.alpha = 255
            bloomPaint.alpha = (state.glow * 255).toInt()
            canvas.drawBitmap(small, null, all, bloomPaint)
            for (spread in listOf(w * 0.03f, w * 0.07f)) {
                bloomPaint.alpha = (state.glow * 140).toInt()
                canvas.drawBitmap(small, null, RectF(all).apply { inset(-spread, -spread) }, bloomPaint)
            }
        }
        extras(canvas, source, inner, all)
        lids(canvas)
    }

    /** A strip of the picture shifted sideways; what leaves on one side comes back on the other. */
    private fun strip(canvas: Canvas, source: Bitmap, part: Rect, shift: Float, top: Float, bottom: Float, w: Float, p: Paint) {
        canvas.drawBitmap(source, part, RectF(shift, top, w + shift, bottom), p)
        if (shift > 0f) canvas.drawBitmap(source, part, RectF(shift - w, top, shift, bottom), p)
        else if (shift < 0f) canvas.drawBitmap(source, part, RectF(w + shift, top, 2 * w + shift, bottom), p)
    }

    private val addPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val plain = Paint(Paint.FILTER_BITMAP_FLAG)
    private val difference = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.DIFFERENCE }
    private var blurred: Bitmap? = null
    private var glowSmall: Bitmap? = null
    private val bloomPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        colorFilter = ColorMatrixColorFilter(floatArrayOf(
            2.2f, 0f, 0f, 0f, -224f,
            0f, 2.2f, 0f, 0f, -224f,
            0f, 0f, 2.2f, 0f, -224f,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    /** Keeps the bright parts of the picture and paints them in one colour. */
    private fun brightPass(color: Int, gain: Float): ColorMatrixColorFilter {
        val r = Color.red(color) / 255f * gain
        val g = Color.green(color) / 255f * gain
        val b = Color.blue(color) / 255f * gain
        return ColorMatrixColorFilter(floatArrayOf(
            0.6f * r, 1.2f * r, 0.2f * r, 0f, -150f * r,
            0.6f * g, 1.2f * g, 0.2f * g, 0f, -150f * g,
            0.6f * b, 1.2f * b, 0.2f * b, 0f, -150f * b,
            0f, 0f, 0f, 1f, 0f
        ))
    }

    /** The newer effects, drawn over what is already there. */
    private fun extras(canvas: Canvas, source: Bitmap, inner: Rect, all: RectF) {
        val w = all.width()
        val h = all.height()
        if (state.dof > 0f) {
            val sw = maxOf(4, source.width / 5)
            val sh = maxOf(4, source.height / 5)
            val small = blurred?.takeIf { it.width == sw && it.height == sh }
                ?: Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888).also { blurred = it }
            Canvas(small).drawBitmap(source, inner, Rect(0, 0, sw, sh), paint)
            canvas.saveLayer(all, null)
            canvas.drawBitmap(small, null, all, plain)
            val mask = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
                shader = RadialGradient(
                    w / 2, h * 0.45f, w * 0.75f, intArrayOf(0, 0, Color.argb((state.dof * 255).toInt(), 0, 0, 0)),
                    floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(all, mask)
            canvas.restore()
        }
        if (state.sort > 0f) {
            val random = Random(time / 160)
            repeat((6 + state.sort * 18).toInt()) {
                val y = random.nextInt(2, maxOf(3, source.height - 3))
                val x0 = random.nextInt(2, maxOf(3, source.width / 2))
                val length = (source.width * (0.15f + 0.5f * random.nextFloat())).toInt()
                val sx = w / source.width
                val sy = h / source.height
                canvas.drawBitmap(source, Rect(x0, y, x0 + 2, y + 2), RectF(x0 * sx, y * sy, (x0 + length) * sx, (y + 1.6f) * sy), paint)
            }
        }
        if (state.rays > 0f) {
            val color = FX_COLORS[state.raysColor.coerceIn(0, FX_COLORS.size - 1)]
            addPaint.colorFilter = brightPass(color, state.rays * 0.7f)
            for (k in 1..5) {
                addPaint.alpha = 255 / (k + 1)
                canvas.save()
                canvas.scale(1f + k * 0.07f, 1f + k * 0.07f, w * 0.5f, h * 0.12f)
                canvas.drawBitmap(source, inner, all, addPaint)
                canvas.restore()
            }
        }
        if (state.aura > 0f) {
            val color = FX_COLORS[state.auraColor.coerceIn(0, FX_COLORS.size - 1)]
            addPaint.colorFilter = brightPass(color, state.auraAt(time) * 1.6f)
            addPaint.alpha = 160
            for (spread in listOf(w * 0.015f, w * 0.035f, w * 0.06f)) {
                canvas.drawBitmap(source, inner, RectF(all).apply { inset(-spread, -spread) }, addPaint)
            }
        }
        if (state.edge > 0f) {
            val color = FX_COLORS[state.edgeColor.coerceIn(0, FX_COLORS.size - 1)]
            val r = Color.red(color) / 255f * 6f * state.edge
            val g = Color.green(color) / 255f * 6f * state.edge
            val b = Color.blue(color) / 255f * 6f * state.edge
            val layer = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
                colorFilter = ColorMatrixColorFilter(floatArrayOf(
                    0.3f * r, 0.6f * r, 0.1f * r, 0f, 0f,
                    0.3f * g, 0.6f * g, 0.1f * g, 0f, 0f,
                    0.3f * b, 0.6f * b, 0.1f * b, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
            val d = w * 0.004f
            canvas.saveLayer(all, layer)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(source, inner, RectF(all).apply { offset(d, 0f) }, plain)
            canvas.drawBitmap(source, inner, RectF(all).apply { offset(-d, 0f) }, difference)
            canvas.restore()
        }
        if (state.neon > 0f || state.edgeDet > 0f) {
            val dark = state.edgeDet > 0f
            val amount = if (dark) state.edgeDet else state.neon
            val color = if (dark) Color.WHITE else FX_COLORS[state.neonColor.coerceIn(0, FX_COLORS.size - 1)]
            val r = Color.red(color) / 255f * 6f * amount
            val g = Color.green(color) / 255f * 6f * amount
            val b = Color.blue(color) / 255f * 6f * amount
            canvas.drawColor(if (dark) Color.BLACK else 0xE6000000.toInt())
            val layer = Paint().apply {
                xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
                colorFilter = ColorMatrixColorFilter(floatArrayOf(
                    0.3f * r, 0.6f * r, 0.1f * r, 0f, 0f,
                    0.3f * g, 0.6f * g, 0.1f * g, 0f, 0f,
                    0.3f * b, 0.6f * b, 0.1f * b, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f
                ))
            }
            val d = w * 0.004f
            canvas.saveLayer(all, layer)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(source, inner, RectF(all).apply { offset(d, 0f) }, plain)
            canvas.drawBitmap(source, inner, RectF(all).apply { offset(-d, 0f) }, difference)
            canvas.restore()
            if (dark && state.edgeLight) canvas.drawColor(Color.WHITE, PorterDuff.Mode.DIFFERENCE)
        }
        if (state.manga > 0f) {
            val contrast = Paint().apply {
                colorFilter = ColorMatrixColorFilter(floatArrayOf(
                    0.9f, 1.8f, 0.3f, 0f, -255f,
                    0.9f, 1.8f, 0.3f, 0f, -255f,
                    0.9f, 1.8f, 0.3f, 0f, -255f,
                    0f, 0f, 0f, 1f, 0f
                ))
                alpha = (255 * state.manga.coerceAtMost(1f)).toInt()
            }
            canvas.drawBitmap(source, inner, all, contrast)
        }
        if (state.ghost > 0f) {
            val dir = state.ghostDir(time)
            for (k in 1..3) {
                canvas.save()
                canvas.translate(-dir[0] * k * w, -dir[1] * k * h)
                plain.alpha = (state.ghost * (150 - k * 35)).toInt()
                canvas.drawBitmap(source, inner, all, plain)
                canvas.restore()
            }
            plain.alpha = 255
        }
        val flash = state.impactAt(time)
        if (flash > 0f) {
            val k = 6f
            val inverted = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                colorFilter = ColorMatrixColorFilter(floatArrayOf(
                    -k * 0.213f, -k * 0.715f, -k * 0.072f, 0f, 127f + 128f * k,
                    -k * 0.213f, -k * 0.715f, -k * 0.072f, 0f, 127f + 128f * k,
                    -k * 0.213f, -k * 0.715f, -k * 0.072f, 0f, 127f + 128f * k,
                    0f, 0f, 0f, 1f, 0f
                ))
                alpha = (flash * 255).toInt()
            }
            canvas.drawBitmap(source, inner, all, inverted)
        }
        if (state.tape > 0f) {
            plain.color = Color.argb((state.tape * 70).toInt(), 255, 255, 255)
            canvas.drawRect(0f, h * state.tapePos(time) - h * 0.03f, w, h * state.tapePos(time) + h * 0.03f, plain)
            plain.color = Color.WHITE
        }
    }
}

/** What lies over the picture in the preview: dark corners, black bars, flash, grain, scan lines and light. */
class VignetteView(context: Context) : View(context) {
    var strength = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    /** Strength of the film look; it adds the black bars at the top and bottom. */
    var cinema = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var flash = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var grain = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var grainSeed = 0f
        set(value) { if (field != value) { field = value; if (grain > 0f || speedLines > 0f) invalidate() } }
    var lines = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var speedLines = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var leak = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var leakPos = 0f
        set(value) { if (field != value) { field = value; if (leak > 0f) invalidate() } }
    var particles: List<Fx> = emptyList()
        private set
    private var particleTime = 0L

    fun setParticles(list: List<Fx>, time: Long) {
        if (list.isEmpty() && particles.isEmpty()) return
        particles = list
        particleTime = time
        invalidate()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val noise: BitmapShader by lazy {
        val random = Random(7)
        val pixels = IntArray(128 * 128) {
            val shade = if (random.nextBoolean()) 255 else 0
            Color.argb(random.nextInt(256), shade, shade, shade)
        }
        BitmapShader(
            Bitmap.createBitmap(pixels, 128, 128, Bitmap.Config.ARGB_8888),
            Shader.TileMode.REPEAT, Shader.TileMode.REPEAT
        )
    }
    private val additive = PorterDuffXfermode(PorterDuff.Mode.ADD)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (h <= 0f) return
        if (cinema > 0f) {
            val bar = FxState(cinema = cinema).barFraction(w / h) * h
            paint.shader = null
            paint.color = Color.BLACK
            canvas.drawRect(0f, 0f, w, bar, paint)
            canvas.drawRect(0f, h - bar, w, h, paint)
        }
        if (leak > 0f) {
            // A band of warm light, tilted like the one in the export (position = x + (1 - y) * 0.35)
            val nx = 1f / w
            val ny = -0.35f / h
            val norm = nx * nx + ny * ny
            val x0 = (leakPos - 0.7f) * w
            val warm = Color.argb((leak * 190).toInt(), 255, 128, 56)
            val pink = Color.argb((leak * 70).toInt(), 230, 26, 128)
            paint.shader = LinearGradient(
                x0, 0f, x0 + nx / norm, ny / norm,
                intArrayOf(0, pink, warm, pink, 0), floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f), Shader.TileMode.CLAMP
            )
            paint.xfermode = additive
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.xfermode = null
        }
        for (fx in particles) Particles.draw(canvas, w, h, fx, (particleTime - fx.atMs) / 1000f)
        if (speedLines > 0f) {
            val random = Random((grainSeed / 3).toInt())
            paint.shader = null
            paint.style = Paint.Style.FILL
            paint.color = Color.argb((speedLines * 0.85f * 255).toInt(), 255, 255, 255)
            val path = Path()
            for (i in 0 until 80) {
                if (random.nextFloat() < 0.45f) continue
                val angle = i * (2 * PI / 80).toFloat()
                val inner = 0.62f + 0.2f * random.nextFloat()
                path.rewind()
                path.moveTo(w / 2 + cos(angle) * w / 2 * inner * 1.15f, h / 2 + sin(angle) * h / 2 * inner * 1.15f)
                path.lineTo(w / 2 + cos(angle - 0.025f) * w / 2 * 1.4f, h / 2 + sin(angle - 0.025f) * h / 2 * 1.4f)
                path.lineTo(w / 2 + cos(angle + 0.025f) * w / 2 * 1.4f, h / 2 + sin(angle + 0.025f) * h / 2 * 1.4f)
                path.close()
                canvas.drawPath(path, paint)
            }
        }
        if (lines > 0f) {
            paint.shader = null
            paint.color = Color.argb((lines * 0.22f * 255).toInt(), 0, 0, 0)
            val step = h / 76f
            var y = step * 0.5f
            while (y < h) {
                canvas.drawRect(0f, y, w, y + step * 0.45f, paint)
                y += step
            }
        }
        if (grain > 0f) {
            val seed = grainSeed.toInt()
            canvas.save()
            canvas.translate((seed * 37 % 128).toFloat(), (seed * 91 % 128).toFloat())
            paint.shader = noise
            paint.alpha = (grain * 0.35f * 255).toInt()
            canvas.drawRect(-128f, -128f, w + 128f, h + 128f, paint)
            canvas.restore()
            paint.alpha = 255
        }
        if (flash > 0f) {
            paint.shader = null
            paint.color = Color.argb((flash * 255).toInt().coerceIn(0, 255), 255, 255, 255)
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        if (strength <= 0f) return
        val dark = Color.argb((strength * 255).toInt(), 0, 0, 0)
        paint.shader = RadialGradient(
            0.5f, 0.5f, 0.72f, intArrayOf(0, 0, dark), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        canvas.scale(w, h)
        canvas.drawRect(0f, 0f, 1f, 1f, paint)
        paint.shader = null
    }
}


private const val CUT_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uAspect, uBlur, uSpin, uStreak, uRgb, uGlitch, uPixel, uManga, uLines, uBurst, uSeed;
uniform vec2 uDir;
varying vec2 vTex;

float hash(vec2 p) { return fract(sin(dot(p, vec2(127.1, 311.7)) + uSeed * 17.3) * 43758.5453); }

vec3 pick(vec2 q) {
  vec3 c = texture2D(uTex, clamp(q, 0.001, 0.999)).rgb;
  return c;
}

vec3 take(vec2 q) {
  if (uRgb > 0.001) {
    vec2 o = uDir * uRgb;
    return vec3(pick(q + o).r, pick(q).g, pick(q - o).b);
  }
  return pick(q);
}

void main() {
  vec2 uv = vTex;
  vec2 d0 = (uv - 0.5) * vec2(uAspect, 1.0);
  float r0 = length(d0);
  if (uBurst >= 0.0) {
    float ring0 = exp(-pow((r0 - uBurst * 1.3) * 7.0, 2.0));
    uv += normalize(d0 + 0.0001) / vec2(uAspect, 1.0) * ring0 * 0.04;
  }
  if (uPixel > 0.01) {
    float n = mix(240.0, 16.0, clamp(uPixel * 0.7, 0.0, 1.0));
    vec2 cells = vec2(n * uAspect, n);
    vec2 cell = floor(uv * cells);
    float h = hash(floor(cell / 3.0));
    if (h > 0.7) uv.x += (hash(cell.yy) - 0.5) * 0.25 * uPixel;
    uv = (floor(uv * cells) + 0.5) / cells;
  }
  if (uGlitch > 0.01) {
    float strip = floor(uv.y * 16.0);
    if (hash(vec2(strip, 3.0)) < 0.5 * uGlitch) uv.x = fract(uv.x + (hash(vec2(strip, 9.0)) - 0.5) * 0.3 * uGlitch);
  }
  vec3 col;
  if (uBlur + uSpin + uStreak > 0.002) {
    col = vec3(0.0);
    for (int i = 0; i < 8; i++) {
      float t = float(i) / 7.0;
      vec2 q = vec2(0.5) + (uv - 0.5) * (1.0 - uBlur * t);
      vec2 d = (q - 0.5) * vec2(uAspect, 1.0);
      float a = uSpin * (t - 0.5) * 0.6;
      d = vec2(d.x * cos(a) - d.y * sin(a), d.x * sin(a) + d.y * cos(a));
      q = vec2(0.5) + d / vec2(uAspect, 1.0) + uDir * uStreak * (t - 0.5);
      col += take(q);
    }
    col /= 8.0;
  } else {
    col = take(uv);
  }
  if (uManga > 0.01) {
    float l = dot(col, vec3(0.299, 0.587, 0.114));
    vec2 g = vec2(uv.x * uAspect + uv.y, uv.y - uv.x * uAspect) * 60.0;
    float dots = step(length(fract(g) - 0.5), (1.0 - l) * 0.75);
    float m = l > 0.72 ? 1.0 : (l < 0.22 ? 0.0 : 1.0 - dots);
    col = mix(col, vec3(m), uManga);
  }
  vec2 d = (vTex - 0.5) * vec2(uAspect, 1.0);
  float r = length(d);
  if (uLines > 0.01) {
    float ang = atan(d.y, d.x);
    float line = step(0.55, hash(vec2(floor(ang * 45.0), 5.0))) * smoothstep(0.12, 0.5, r) * uLines;
    col = mix(col * (1.0 - 0.25 * uLines * (1.0 - smoothstep(0.0, 0.6, r))), vec3(1.0), line);
  }
  if (uBurst >= 0.0) {
    float ring = exp(-pow((r - uBurst * 1.3) * 9.0, 2.0));
    float ray = pow(max(0.0, sin(atan(d.y, d.x) * 14.0 + uSeed)), 8.0) * exp(-r * 2.5) * (1.0 - uBurst);
    col += vec3(0.75, 0.55, 1.0) * ring * 1.4 + vec3(1.0) * ring * 0.5 + vec3(0.9, 0.8, 1.0) * ray * 0.8;
  }
  gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
}
"""

/** Blur, colour split, glitch, manga, speed lines and energy of the new cuts, on the two pictures laid over each other. */
@OptIn(UnstableApi::class)
class CutEffect(clip: Clip) : PassEffect(VERTEX, CUT_FRAGMENT, { program, since, aspect ->
    val look = Transitions.progress(clip, since)?.let { Transitions.look(clip, it) }
    program.setFloatUniform("uAspect", aspect)
    program.setFloatUniform("uBlur", look?.blur ?: 0f)
    program.setFloatUniform("uSpin", look?.spin ?: 0f)
    program.setFloatUniform("uStreak", look?.streak ?: 0f)
    program.setFloatUniform("uRgb", look?.rgb ?: 0f)
    program.setFloatUniform("uGlitch", look?.glitch ?: 0f)
    program.setFloatUniform("uPixel", look?.pixel ?: 0f)
    program.setFloatUniform("uManga", look?.manga ?: 0f)
    program.setFloatUniform("uLines", look?.lines ?: 0f)
    program.setFloatUniform("uBurst", look?.burst ?: -1f)
    program.setFloatUniform("uSeed", look?.seed ?: 0f)
    program.setFloatsUniform("uDir", floatArrayOf(look?.dirX ?: 1f, look?.dirY ?: 0f))
})
