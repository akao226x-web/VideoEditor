package com.example.videoeditor

import android.animation.ValueAnimator
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs
import kotlin.math.min
import kotlin.random.Random

private const val VIOLET = 0xFF8E5CFF.toInt()
private const val LILAC = 0xFFC9A6FF.toInt()
private const val DEEP = 0xFF07050B.toInt()
private const val PANEL = 0xFF1C1428.toInt()

private fun Context.px(v: Int) = (v * resources.displayMetrics.density).toInt()
private fun View.px(v: Int) = context.px(v)

private fun round(color: Int, radius: Float, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (stroke != 0) setStroke(2, stroke)
}

/** Static galaxy backdrop: deep violet gradient, two soft nebulas and a few stars. Drawn once, no animation. */
class GalaxyBg(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var stars = FloatArray(0)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val r = Random(7)
        val count = min(70, max(20, (w * h) / 9000))
        stars = FloatArray(count * 3) { i -> when (i % 3) { 0 -> r.nextFloat() * w; 1 -> r.nextFloat() * h; else -> 0.6f + r.nextFloat() * 1.6f } }
    }

    private fun max(a: Int, b: Int) = if (a > b) a else b

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        paint.shader = LinearGradient(0f, 0f, 0f, h, 0xFF0A0420.toInt(), 0xFF1B0B3C.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = RadialGradient(w * 0.85f, h * 0.15f, w * 0.6f, 0x558E5CFF, 0x008E5CFF, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = RadialGradient(w * 0.1f, h * 0.9f, w * 0.55f, 0x44FF3B5C, 0x00FF3B5C, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        paint.color = Color.WHITE
        var i = 0
        while (i < stars.size) {
            paint.alpha = if ((i / 3) % 4 == 0) 255 else 150
            canvas.drawCircle(stars[i], stars[i + 1], stars[i + 2], paint)
            i += 3
        }
    }
}

/** The floating round assistant button: a small glowing planet with a ring orbiting it. */
class GalaxyOrb(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var angle = 38f
    private var animator: ValueAnimator? = null
    private val sparkle = Path()

    private fun start() {
        if (true) return
        if (animator != null || visibility != VISIBLE) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 9000
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { angle = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun stop() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { stop(); super.onDetachedFromWindow() }
    override fun onVisibilityChanged(changed: View, visibility: Int) {
        super.onVisibilityChanged(changed, visibility)
        if (visibility == VISIBLE) start() else stop()
    }

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        val r = c * 0.62f
        paint.shader = RadialGradient(c, c, c, 0x888E5CFF.toInt(), 0x008E5CFF, Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, c, paint)
        paint.shader = RadialGradient(c - r * 0.3f, c - r * 0.3f, r * 1.4f, intArrayOf(LILAC, VIOLET, 0xFF2A1060.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        canvas.drawCircle(c, c, r, paint)
        paint.shader = null
        canvas.save()
        canvas.rotate(-22f, c, c)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = c * 0.07f
        paint.color = 0xCCFFFFFF.toInt()
        val ring = android.graphics.RectF(c - c * 0.92f, c - c * 0.3f, c + c * 0.92f, c + c * 0.3f)
        canvas.drawOval(ring, paint)
        paint.style = Paint.Style.FILL
        val rad = Math.toRadians(angle.toDouble())
        paint.color = 0xFFFF3B5C.toInt()
        canvas.drawCircle(c + (c * 0.92f * Math.cos(rad)).toFloat(), c + (c * 0.3f * Math.sin(rad)).toFloat(), c * 0.08f, paint)
        canvas.restore()
        // four-point sparkle in the middle
        sparkle.reset()
        val s = r * 0.5f
        sparkle.moveTo(c, c - s); sparkle.quadTo(c, c, c + s, c); sparkle.quadTo(c, c, c, c + s)
        sparkle.quadTo(c, c, c - s, c); sparkle.quadTo(c, c, c, c - s)
        paint.color = Color.WHITE
        canvas.drawPath(sparkle, paint)
    }
}

/** Message list + suggestion chips + input. Used in the full chat and in the floating panel. */
class ChatPanel(context: Context, private val section: () -> String) : LinearLayout(context) {
    private val scroll = ScrollView(context)
    private val list = LinearLayout(context)
    private val chipRow = LinearLayout(context)
    private val chipScroll = HorizontalScrollView(context)
    private val input = EditText(context)
    private val handler = Handler(Looper.getMainLooper())
    private var waiting = false
    private var chips: List<String> = emptyList()

    init {
        orientation = VERTICAL
        list.orientation = VERTICAL
        list.setPadding(px(10), px(8), px(10), px(8))
        scroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.isVerticalScrollBarEnabled = false
        addView(scroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        chipRow.orientation = HORIZONTAL
        chipRow.setPadding(px(8), px(2), px(8), px(2))
        chipScroll.addView(chipRow)
        chipScroll.isHorizontalScrollBarEnabled = false
        addView(chipScroll, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val bar = LinearLayout(context)
        bar.orientation = HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(px(8), px(6), px(8), px(8))
        input.hint = "از Creative AI بپرس..."
        input.setHintTextColor(0x88FFFFFF.toInt())
        input.setTextColor(Color.WHITE)
        input.textSize = 14f
        input.maxLines = 3
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setHorizontallyScrolling(false)
        input.setLines(1)
        input.setPadding(px(14), px(8), px(14), px(8))
        input.background = round(0x661C1428, px(22).toFloat(), 0x558E5CFF)
        input.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { submit(); true } else false }
        bar.addView(input, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val send = TextView(context)
        send.text = "ارسال"
        send.setTextColor(Color.WHITE)
        send.typeface = Typeface.DEFAULT_BOLD
        send.textSize = 13f
        send.gravity = Gravity.CENTER
        send.background = round(VIOLET, px(22).toFloat())
        send.setPadding(px(16), px(10), px(16), px(10))
        send.setOnClickListener { submit() }
        bar.addView(send, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = px(6) })
        addView(bar)
        reload()
    }

    private fun bubble(text: String, user: Boolean): TextView {
        val t = TextView(context)
        t.text = text
        t.textSize = 14f
        t.setLineSpacing(0f, 1.15f)
        t.setTextColor(Color.WHITE)
        t.setTextIsSelectable(true)
        t.setPadding(px(12), px(8), px(12), px(8))
        t.background = if (user) round(VIOLET, px(16).toFloat()) else round(0xCC1C1428.toInt(), px(16).toFloat(), 0x558E5CFF)
        t.maxWidth = (resources.displayMetrics.widthPixels * 0.78f).toInt()
        val lp = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = if (user) Gravity.START else Gravity.END
        lp.topMargin = px(4)
        lp.bottomMargin = px(4)
        list.addView(t, lp)
        return t
    }

    private fun setChips(items: List<String>) {
        chips = items
        chipRow.removeAllViews()
        for (c in items) {
            val v = TextView(context)
            v.text = c
            v.textSize = 12f
            v.setTextColor(LILAC)
            v.maxLines = 1
            v.setPadding(px(12), px(6), px(12), px(6))
            v.background = round(0x551C1428, px(16).toFloat(), 0x888E5CFF.toInt())
            v.setOnClickListener { send(c) }
            chipRow.addView(v, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = px(6) })
        }
    }

    private fun down() = scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

    /** Rebuilds the screen from the saved current conversation. */
    fun reload() {
        handler.removeCallbacksAndMessages(null)
        waiting = false
        list.removeAllViews()
        val conv = ChatStore.current(context)
        if (conv.msgs.isEmpty()) {
            val s = section()
            bubble(Assistant.reply("سلام", s, ChatStore.memory).text, false)
        } else {
            for (m in conv.msgs) bubble(m.text, m.user)
        }
        setChips(Assistant.starters(section()))
        down()
    }

    private fun submit() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        send(text)
    }

    fun send(text: String) {
        if (waiting) return
        if (Pro.tryCode(context, text)) {
            bubble("حالت pro فعال شد.", false)
            down()
            return
        }
        waiting = true
        ChatStore.add(context, true, text)
        bubble(text, true)
        chipRow.removeAllViews()
        val reply = Assistant.reply(text, section(), ChatStore.memory)
        ChatStore.add(context, false, reply.text)
        val view = bubble("•", false)
        down()
        var dots = 0
        val pulse = object : Runnable {
            override fun run() {
                dots = (dots + 1) % 3
                view.text = "•".repeat(dots + 1).toCharArray().joinToString(" ")
                handler.postDelayed(this, 280)
            }
        }
        handler.postDelayed(pulse, 280)
        handler.postDelayed({
            handler.removeCallbacks(pulse)
            val step = maxOf(2, reply.text.length / 36)
            var shown = 0
            val reveal = object : Runnable {
                override fun run() {
                    shown = min(reply.text.length, shown + step)
                    view.text = reply.text.substring(0, shown)
                    down()
                    if (shown < reply.text.length) handler.postDelayed(this, 24) else {
                        waiting = false
                        setChips(reply.suggestions)
                    }
                }
            }
            reveal.run()
        }, 700)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null)
        super.onDetachedFromWindow()
    }

    private var ready = false

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && ready) reload()
    }

    init { ready = true }
}

private fun headerButton(context: Context, label: String, action: () -> Unit) = TextView(context).apply {
    text = label
    textSize = 12f
    setTextColor(LILAC)
    typeface = Typeface.DEFAULT_BOLD
    gravity = Gravity.CENTER
    setPadding(context.px(10), context.px(6), context.px(10), context.px(6))
    background = round(0x551C1428, context.px(14).toFloat(), 0x668E5CFF)
    setOnClickListener { action() }
}

private fun confirmDialog(context: Context, title: String, yes: String, action: () -> Unit) {
    AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
        .setTitle(title)
        .setPositiveButton(yes) { _, _ -> action() }
        .setNegativeButton("انصراف", null)
        .show()
}

/** Small translucent black message next to the companion. Tap it to answer; it fades away if left alone. */
private class TipBubble(
    private val activity: AppCompatActivity,
    private val content: ViewGroup,
    private val orb: View,
    private val section: () -> String
) {
    private val handler = Handler(Looper.getMainLooper())
    private val root = LinearLayout(activity)
    private val scroll = ScrollView(activity)
    private val message = TextView(activity)
    private val replyRow = LinearLayout(activity)
    private val input = EditText(activity)
    private var expanded = false
    private var width = 0
    private val dismissTask = Runnable { onTimeout() }

    init {
        root.orientation = LinearLayout.VERTICAL
        root.background = round(0xCC000000.toInt(), activity.px(16).toFloat(), 0x558E5CFF)
        root.setPadding(activity.px(12), activity.px(10), activity.px(12), activity.px(10))
        root.alpha = 0f
        message.setTextColor(Color.WHITE)
        message.textSize = 12.5f
        message.setLineSpacing(0f, 1.15f)
        message.setOnClickListener { expand() }
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(message)
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        replyRow.gravity = Gravity.CENTER_VERTICAL
        replyRow.visibility = View.GONE
        input.hint = "جواب یا سؤالت..."
        input.setHintTextColor(0x88FFFFFF.toInt())
        input.setTextColor(Color.WHITE)
        input.textSize = 13f
        input.setLines(1)
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setPadding(activity.px(12), activity.px(6), activity.px(12), activity.px(6))
        input.background = round(0x66FFFFFF.and(0x33FFFFFF), activity.px(16).toFloat(), 0x558E5CFF)
        input.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { schedule(12000) }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        replyRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        replyRow.addView(TextView(activity).apply {
            text = "ارسال"
            textSize = 12f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = round(VIOLET, activity.px(16).toFloat())
            setPadding(activity.px(12), activity.px(7), activity.px(12), activity.px(7))
            setOnClickListener { send() }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.px(6) })
        root.addView(replyRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = activity.px(8) })
    }

    val visible get() = root.parent != null

    private fun place() {
        width = min(activity.px(270), (content.width * 0.72f).toInt())
        val cap = (content.height * 0.36f).toInt()
        message.measure(View.MeasureSpec.makeMeasureSpec(width - activity.px(24), View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
        val mh = message.measuredHeight
        val lp = scroll.layoutParams as LinearLayout.LayoutParams
        lp.height = if (mh > cap) cap else ViewGroup.LayoutParams.WRAP_CONTENT
        scroll.layoutParams = lp
        val bh = min(mh, cap) + activity.px(20) + (if (expanded) activity.px(48) else 0)
        val size = orb.width.takeIf { it > 0 } ?: activity.px(50)
        val orbLeft = content.width - size + orb.translationX
        val onRight = orbLeft + size / 2f > content.width / 2f
        var x = if (onRight) orbLeft - width - activity.px(8) else orbLeft + size + activity.px(8)
        x = x.coerceIn(activity.px(6).toFloat(), (content.width - width - activity.px(6)).toFloat().coerceAtLeast(activity.px(6).toFloat()))
        val maxBottom = if (expanded) content.height * 0.5f else content.height - activity.px(16).toFloat()
        val y = min(orb.translationY, maxBottom - bh).coerceAtLeast(activity.px(8).toFloat())
        if (root.parent == null) content.addView(root, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.LEFT or Gravity.TOP))
        else {
            val rp = root.layoutParams as FrameLayout.LayoutParams
            if (rp.width != width) { rp.width = width; root.layoutParams = rp }
        }
        root.translationX = x
        root.translationY = y
    }

    private fun schedule(ms: Long) {
        handler.removeCallbacks(dismissTask)
        handler.postDelayed(dismissTask, ms)
    }

    private fun lifetime(text: String) = 6000L

    fun show(text: String) = runCatching { showUnsafe(text) }

    private fun showUnsafe(text: String) {
        expanded = false
        replyRow.visibility = View.GONE
        message.text = text
        place()
        root.animate().alpha(1f).setDuration(220).start()
        schedule(lifetime(text))
    }

    private fun expand() {
        if (expanded) return
        expanded = true
        replyRow.visibility = View.VISIBLE
        place()
        schedule(12000)
        input.requestFocus()
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun send() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        if (Pro.tryCode(activity, text)) {
            message.text = "حالت pro فعال شد."
            place()
            schedule(6000)
            return
        }
        ChatStore.add(activity, true, text)
        val reply = Assistant.reply(text, section(), ChatStore.memory)
        ChatStore.add(activity, false, reply.text)
        message.text = reply.text
        place()
        schedule((9000L + reply.text.length * 50L).coerceAtMost(30000L))
    }

    private fun onTimeout() {
        if (input.hasFocus() && input.text.isNotEmpty()) { schedule(10000); return }
        dismiss()
    }

    fun dismiss() {
        handler.removeCallbacks(dismissTask)
        if (root.parent == null) return
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
        input.clearFocus()
        root.animate().alpha(0f).setDuration(260).withEndAction { dismissNow() }.start()
    }

    fun dismissNow() {
        handler.removeCallbacks(dismissTask)
        root.animate().cancel()
        (root.parent as? ViewGroup)?.removeView(root)
        root.alpha = 0f
        expanded = false
        replyRow.visibility = View.GONE
    }
}

/** Floating assistant ("companion"): follows the user into the editors and opens a compact chat on top of the screen. */
object AssistantOverlay {
    private var crashHook = false
    // Sections whose welcome message was already shown since the app was opened
    private val shown = HashSet<String>()

    private fun installCrashLog(activity: AppCompatActivity) {
        if (crashHook) return
        crashHook = true
        val old = Thread.getDefaultUncaughtExceptionHandler()
        val dir = activity.applicationContext.filesDir
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { java.io.File(dir, "last_crash.txt").writeText(android.util.Log.getStackTraceString(e).take(3500)) }
            old?.uncaughtException(t, e)
        }
    }

    fun attach(activity: AppCompatActivity, section: () -> String) {
        installCrashLog(activity)
        if (activity is MainActivity) shown.clear()
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        if (content.findViewWithTag<View>("creative_ai_orb") != null) return
        val size = activity.px(50)
        val orb = GalaxyOrb(activity)
        orb.tag = "creative_ai_orb"
        orb.visibility = View.GONE
        content.addView(orb, FrameLayout.LayoutParams(size, size, Gravity.RIGHT or Gravity.TOP))
        content.post {
            orb.translationY = content.height * 0.42f
            orb.translationX = -activity.px(4).toFloat()
        }
        val handler = Handler(Looper.getMainLooper())
        val tip = TipBubble(activity, content, orb, section)
        var scrim: FrameLayout? = null
        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { close(activity, content, orb, scrim) { scrim = null; isEnabled = false } }
        }
        activity.onBackPressedDispatcher.addCallback(activity, back)

        var lastSection = ""
        var lastOn = false
        var pending = false
        fun evaluate() {
            pending = false
            runCatching {
                val s = section()
                val on = AssistantPrefs.companion(activity)
                val wanted = on && s != "home" && s != "chat"
                if (scrim == null) {
                    val target = if (wanted) View.VISIBLE else View.GONE
                    if (orb.visibility != target) orb.visibility = target
                }
                if (s != lastSection || on != lastOn) {
                    lastSection = s
                    lastOn = on
                    if (wanted && scrim == null && shown.add(s)) tip.show(Assistant.sectionTip(s)) else tip.dismissNow()
                }
            }
        }
        content.viewTreeObserver.addOnGlobalLayoutListener {
            if (!pending) {
                pending = true
                handler.postDelayed({ evaluate() }, 300)
            }
        }

        var tipCount = 0
        val ticker = object : Runnable {
            override fun run() {
                runCatching {
                    val s = section()
                    val wanted = AssistantPrefs.companion(activity) && s != "home" && s != "chat"
                    if (wanted && scrim == null && !tip.visible && orb.visibility == View.VISIBLE) tip.show(Assistant.periodicTip(s, tipCount++))
                }
                handler.postDelayed(this, 30000)
            }
        }
        handler.postDelayed(ticker, 30000)
        activity.lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) { handler.removeCallbacks(ticker) }
        })

        fun open() {
            if (scrim != null) return
            tip.dismissNow()
            val s = FrameLayout(activity)
            s.setBackgroundColor(0x99000000.toInt())
            s.isClickable = true
            s.setOnClickListener { close(activity, content, orb, scrim) { scrim = null; back.isEnabled = false } }
            val landscape = activity.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val h = if (landscape) content.height - activity.px(16) else (content.height * 0.58f).toInt()
            val w = min(content.width - activity.px(16), activity.px(560))
            val card = FrameLayout(activity)
            card.isClickable = true
            card.clipToOutline = true
            card.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) { outline.setRoundRect(0, 0, view.width, view.height, activity.px(22).toFloat()) }
            }
            card.addView(GalaxyBg(activity), FrameLayout.LayoutParams(-1, -1))
            val column = LinearLayout(activity)
            column.orientation = LinearLayout.VERTICAL
            val chat = ChatPanel(activity, section)
            val head = LinearLayout(activity)
            head.gravity = Gravity.CENTER_VERTICAL
            head.setPadding(activity.px(12), activity.px(10), activity.px(8), activity.px(4))
            val titles = LinearLayout(activity)
            titles.orientation = LinearLayout.VERTICAL
            titles.addView(TextView(activity).apply { text = "✦ Creative AI"; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; textSize = 15f })
            titles.addView(TextView(activity).apply { text = "بخش: " + Assistant.sectionName(section()); setTextColor(LILAC); textSize = 11f })
            head.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
            head.addView(headerButton(activity, "تازه") { ChatStore.newConversation(activity); chat.reload() })
            head.addView(headerButton(activity, "پاک") { confirmDialog(activity, "گفتگوی فعلی پاک شود؟", "پاک کن") { ChatStore.clear(activity); chat.reload() } },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.px(4) })
            head.addView(headerButton(activity, "✕") { close(activity, content, orb, scrim) { scrim = null; back.isEnabled = false } },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = activity.px(4) })
            column.addView(head)
            column.addView(chat, LinearLayout.LayoutParams(-1, 0, 1f))
            card.addView(column, FrameLayout.LayoutParams(-1, -1))
            s.addView(card, FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = activity.px(8) })
            content.addView(s, FrameLayout.LayoutParams(-1, -1))
            orb.visibility = View.GONE
            back.isEnabled = true
            scrim = s
        }

        val slop = activity.px(8)
        var downX = 0f; var downY = 0f; var startTx = 0f; var startTy = 0f; var moved = false
        orb.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; startTx = v.translationX; startTy = v.translationY; moved = false }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX; val dy = ev.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        val minX = -(content.width - size).toFloat()
                        v.translationX = (startTx + dx).coerceIn(minX, 0f)
                        v.translationY = (startTy + dy).coerceIn(0f, (content.height - size).toFloat())
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) open() else {
                        val left = v.translationX < -(content.width - size) / 2f
                        v.animate().translationX(if (left) -(content.width - size).toFloat() else 0f).setDuration(150).start()
                    }
                }
            }
            true
        }
    }

    private fun close(activity: AppCompatActivity, content: ViewGroup, orb: View, scrim: FrameLayout?, done: () -> Unit) {
        if (scrim == null) return
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(scrim.windowToken, 0)
        content.removeView(scrim)
        orb.visibility = View.VISIBLE
        done()
    }
}

/** Home screen: just a writing field (plus the "همراه" switch). Sending opens the full chat with the question. */
fun assistantHomeCard(activity: AppCompatActivity): View {
    val bar = LinearLayout(activity)
    bar.gravity = Gravity.CENTER_VERTICAL
    bar.setPadding(activity.px(8), activity.px(6), activity.px(8), activity.px(6))
    bar.background = round(0xFF0E0820.toInt(), activity.px(26).toFloat(), 0x668E5CFF)
    val toggle = TextView(activity)
    fun style() {
        val on = AssistantPrefs.companion(activity)
        toggle.text = if (on) "● همراه" else "○ همراه"
        toggle.setTextColor(if (on) Color.WHITE else LILAC)
        toggle.background = if (on) round(VIOLET, activity.px(18).toFloat()) else round(0x551C1428, activity.px(18).toFloat(), 0x668E5CFF)
    }
    toggle.textSize = 12f
    toggle.typeface = Typeface.DEFAULT_BOLD
    toggle.gravity = Gravity.CENTER
    toggle.setPadding(activity.px(12), activity.px(9), activity.px(12), activity.px(9))
    toggle.setOnClickListener { AssistantPrefs.setCompanion(activity, !AssistantPrefs.companion(activity)); style() }
    style()
    val input = EditText(activity)
    input.hint = "✦ از Creative AI بپرس..."
    input.setHintTextColor(0x99C9A6FF.toInt())
    input.setTextColor(Color.WHITE)
    input.textSize = 14f
    input.setLines(1)
    input.setHorizontallyScrolling(false)
    input.imeOptions = EditorInfo.IME_ACTION_SEND
    input.background = null
    input.setPadding(activity.px(10), activity.px(8), activity.px(10), activity.px(8))
    fun go() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        val i = android.content.Intent(activity, AssistantActivity::class.java)
        i.putExtra("ask", text)
        activity.startActivity(i)
    }
    input.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { go(); true } else false }
    val send = TextView(activity)
    send.text = "ارسال"
    send.textSize = 12f
    send.setTextColor(Color.WHITE)
    send.typeface = Typeface.DEFAULT_BOLD
    send.gravity = Gravity.CENTER
    send.background = round(VIOLET, activity.px(18).toFloat())
    send.setPadding(activity.px(14), activity.px(9), activity.px(14), activity.px(9))
    send.setOnClickListener { go() }
    bar.addView(toggle)
    bar.addView(input, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = activity.px(6) })
    bar.addView(send)
    return bar
}

/** Full-screen Creative AI chat with conversation history. */
class AssistantActivity : AppCompatActivity() {
    private lateinit var chat: ChatPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this)
        root.setBackgroundColor(DEEP)
        root.addView(GalaxyBg(this), FrameLayout.LayoutParams(-1, -1))
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        chat = ChatPanel(this) { "chat" }
        val head = LinearLayout(this)
        head.gravity = Gravity.CENTER_VERTICAL
        head.setPadding(px(12), px(12), px(10), px(6))
        head.addView(TextView(this).apply { text = "✦ Creative AI"; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD; textSize = 18f },
            LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(headerButton(this, "تاریخچه") { showHistory() })
        head.addView(headerButton(this, "گفتگوی تازه") { ChatStore.newConversation(this); chat.reload() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(4) })
        head.addView(headerButton(this, "پاک کردن") { confirmDialog(this, "گفتگوی فعلی پاک شود؟", "پاک کن") { ChatStore.clear(this); chat.reload() } },
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(4) })
        head.addView(headerButton(this, "بازگشت") { finish() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = px(4) })
        column.addView(head)
        column.addView(chat, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        intent.getStringExtra("ask")?.takeIf { it.isNotBlank() && savedInstanceState == null }?.let { q ->
            ChatStore.newConversation(this)
            chat.reload()
            root.post { chat.send(q) }
        }
    }

    private fun showHistory() {
        val items = ChatStore.convs.filter { it.msgs.isNotEmpty() || it.id == ChatStore.current(this).id }
        val names = items.map { it.title }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("تاریخچه‌ی گفتگوها")
            .setItems(names) { _, i -> ChatStore.select(this, items[i].id); chat.reload() }
            .setNeutralButton("پاک کردن همه") { _, _ -> confirmDialog(this, "همه‌ی گفتگوها پاک شوند؟", "پاک کن") { ChatStore.deleteAll(this); chat.reload() } }
            .setNegativeButton("بستن", null)
            .show()
    }
}
