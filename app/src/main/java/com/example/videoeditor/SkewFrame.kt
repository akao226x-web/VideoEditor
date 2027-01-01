package com.example.videoeditor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.widget.FrameLayout

/** The picture frame of the preview: it can lean to the side while everything in it is drawn. */
class SkewFrame(context: Context) : FrameLayout(context) {
    /** Lean in degrees, around the middle of the frame. */
    var skewDeg = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val matrix = Matrix()

    override fun dispatchDraw(canvas: Canvas) {
        if (skewDeg == 0f) return super.dispatchDraw(canvas)
        val k = kotlin.math.tan(Math.toRadians(skewDeg.toDouble())).toFloat()
        matrix.setSkew(k, 0f, width / 2f, height / 2f)
        canvas.save()
        canvas.concat(matrix)
        super.dispatchDraw(canvas)
        canvas.restore()
    }
}
