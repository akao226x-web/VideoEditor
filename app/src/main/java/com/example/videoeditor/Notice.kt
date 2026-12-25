package com.example.videoeditor

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView

/**
 * A short message drawn inside the app's own screen, under the top edge. It fades in and out by itself,
 * never blocks touches, shows at most one at a time, and skips a repeat of the same text within 3 seconds.
 * Success uses violet, a warning uses the dark surface with a lilac border, and an error uses red.
 */
object Notice {
    enum class Kind { SUCCESS, WARNING, ERROR }

    private const val TAG = "creative_notice"
    private var lastText = ""
    private var lastAt = 0L

    fun show(activity: Activity, text: String, kind: Kind = Kind.WARNING) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            activity.runOnUiThread { show(activity, text, kind) }
            return
        }
        if (activity.isFinishing || activity.isDestroyed) return
        val now = SystemClock.uptimeMillis()
        if (text == lastText && now - lastAt < 3000) return
        lastText = text
        lastAt = now

        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        root.findViewWithTag<View>(TAG)?.let { root.removeView(it) }
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val view = TextView(activity).apply {
            tag = TAG
            this.text = text
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(when (kind) {
                    Kind.SUCCESS -> 0xF08E5CFF.toInt()   // violet: done
                    Kind.WARNING -> 0xF01C1428.toInt()   // dark surface: blocked or needs a step
                    Kind.ERROR -> 0xF0FF3B5C.toInt()     // red: failed
                })
                if (kind == Kind.WARNING) setStroke(dp(1), 0xFFC9A6FF.toInt())
            }
            isClickable = false
            isFocusable = false
        }
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply { topMargin = dp(56) }
        root.addView(view, lp)
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(150).start()
        view.postDelayed({
            view.animate().alpha(0f).setDuration(200).withEndAction { (view.parent as? ViewGroup)?.removeView(view) }.start()
        }, if (kind == Kind.ERROR) 4200L else 2400L)
    }
}
