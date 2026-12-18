package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.GlProgram
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Colour correction of a video or picture. Every value runs from -1 to 1; 0 changes nothing. */
data class Adjust(
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val saturation: Float = 0f,
    val warmth: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val hue: Float = 0f,
    val exposure: Float = 0f
) {
    val isNeutral get() = this == Adjust()

    /** One 4x5 colour matrix; the preview (a colour filter), the pictures and the export shader all use it. */
    fun matrix(): ColorMatrix {
        val m = ColorMatrix()
        if (hue != 0f) {
            val a = hue * PI.toFloat()
            val c = cos(a)
            val s = sin(a)
            val r = 0.213f
            val g = 0.715f
            val b = 0.072f
            m.postConcat(ColorMatrix(floatArrayOf(
                r + c * (1 - r) - s * r, g - c * g - s * g, b - c * b + s * (1 - b), 0f, 0f,
                r - c * r + s * 0.143f, g + c * (1 - g) + s * 0.14f, b - c * b - s * 0.283f, 0f, 0f,
                r - c * r - s * (1 - r), g - c * g + s * g, b + c * (1 - b) + s * b, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )))
        }
        if (saturation != 0f) m.postConcat(ColorMatrix().apply { setSaturation((1f + saturation).coerceAtLeast(0f)) })
        // Exposure and white balance are gains on the channels
        val gain = 1f + exposure * 0.6f
        val gr = gain * (1f + warmth * 0.25f + tint * 0.08f)
        val gg = gain * (1f - tint * 0.2f)
        val gb = gain * (1f - warmth * 0.25f + tint * 0.08f)
        m.postConcat(ColorMatrix(floatArrayOf(
            gr, 0f, 0f, 0f, 0f, 0f, gg, 0f, 0f, 0f, 0f, 0f, gb, 0f, 0f, 0f, 0f, 0f, 1f, 0f
        )))
        val k = 1f + contrast
        val lift = 128f * (1f - k) + brightness * 76f
        m.postConcat(ColorMatrix(floatArrayOf(
            k, 0f, 0f, 0f, lift, 0f, k, 0f, 0f, lift, 0f, 0f, k, 0f, lift, 0f, 0f, 0f, 1f, 0f
        )))
        if (fade != 0f) {
            val f = 1f - fade * 0.25f
            val up = fade * 255f * 0.12f
            m.postConcat(ColorMatrix(floatArrayOf(
                f, 0f, 0f, 0f, up, 0f, f, 0f, 0f, up, 0f, 0f, f, 0f, up, 0f, 0f, 0f, 1f, 0f
            )))
        }
        return m
    }

    fun filter() = ColorMatrixColorFilter(matrix())

    /** A new picture with the correction. */
    fun apply(source: Bitmap): Bitmap {
        if (isNeutral) return source
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(source, 0f, 0f, Paint().apply { colorFilter = filter() })
        return out
    }

    companion object {
        val presets = listOf(
            "بدون تغییر" to Adjust(),
            "روشن" to Adjust(brightness = 0.35f, contrast = -0.05f),
            "تیره" to Adjust(brightness = -0.35f, contrast = 0.1f),
            "پررنگ" to Adjust(saturation = 0.55f, contrast = 0.15f),
            "کم‌رنگ" to Adjust(saturation = -0.5f),
            "سیاه‌وسفید" to Adjust(saturation = -1f, contrast = 0.1f),
            "گرم" to Adjust(warmth = 0.5f, saturation = 0.1f),
            "سرد" to Adjust(warmth = -0.5f, saturation = 0.05f),
            "سینمایی" to Adjust(contrast = 0.2f, saturation = -0.15f, warmth = 0.15f, fade = 0.3f),
            "رؤیایی" to Adjust(brightness = 0.15f, contrast = -0.15f, saturation = 0.2f, fade = 0.4f, tint = 0.2f)
        )
    }
}

private const val ADJUST_VERTEX = """
attribute vec4 aPosition;
varying vec2 vTex;
void main() {
  gl_Position = aPosition;
  vTex = aPosition.xy * 0.5 + 0.5;
}
"""

private const val ADJUST_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform vec4 uR;
uniform vec4 uG;
uniform vec4 uB;
varying vec2 vTex;
void main() {
  vec4 c = texture2D(uTex, vTex);
  vec3 o = vec3(dot(uR.xyz, c.rgb) + uR.w, dot(uG.xyz, c.rgb) + uG.w, dot(uB.xyz, c.rgb) + uB.w);
  gl_FragColor = vec4(clamp(o, 0.0, 1.0), c.a);
}
"""

/** The colour correction in the export. */
@OptIn(UnstableApi::class)
class AdjustEffect(adjust: Adjust) : PassEffect(ADJUST_VERTEX, ADJUST_FRAGMENT, run {
    val v = adjust.matrix().array
    val r = floatArrayOf(v[0], v[1], v[2], v[4] / 255f)
    val g = floatArrayOf(v[5], v[6], v[7], v[9] / 255f)
    val b = floatArrayOf(v[10], v[11], v[12], v[14] / 255f)
    ({ program: GlProgram, _: Long, _: Float ->
        program.setFloatsUniform("uR", r)
        program.setFloatsUniform("uG", g)
        program.setFloatsUniform("uB", b)
    })
})

private const val FADE_FRAGMENT = """
precision mediump float;
uniform sampler2D uTex;
uniform float uA;
varying vec2 vTex;
void main() {
  vec4 c = texture2D(uTex, vTex);
  gl_FragColor = vec4(c.rgb * uA, c.a);
}
"""

/** A video that fades away through its keyframes: it goes to black. */
@OptIn(UnstableApi::class)
class FadeEffect(clip: Clip) : PassEffect(ADJUST_VERTEX, FADE_FRAGMENT, { program: GlProgram, since: Long, _: Float ->
    program.setFloatUniform("uA", clip.transformAt(clip.startMs + clip.srcFromLocal(since)).alpha.coerceIn(0f, 1f))
})
