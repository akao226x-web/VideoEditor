package com.example.videoeditor

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.Locale

/** Voice recording, a speaker that reads a typed text aloud, and the emoji list. */
class VoiceTools(private val a: AppCompatActivity, private val onFile: (Uri) -> Unit) {
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    private fun round(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private val main = Handler(Looper.getMainLooper())

    private fun pill(text: String, primary: Boolean = false, click: () -> Unit) = TextView(a).apply {
        this.text = text; textSize = 14f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
        background = round(if (primary) 0xFF8E5CFF.toInt() else 0xFF2A2236.toInt(), 20)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        setOnClickListener { click() }
    }

    // ---------- recording ----------

    private var recorder: MediaRecorder? = null
    private var recFile: File? = null

    @Suppress("DEPRECATION")
    fun recordDialog() {
        val status = TextView(a).apply { text = "آماده‌ی ضبط"; textSize = 20f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(20), dp(24), dp(8)) }
        box.addView(status)
        var started = 0L
        var running = false
        val timer = object : Runnable {
            override fun run() {
                if (!running) return
                val s = (System.currentTimeMillis() - started) / 1000
                status.text = "● در حال ضبط  %d:%02d".format(s / 60, s % 60)
                status.setTextColor(0xFFFF3B5C.toInt())
                main.postDelayed(this, 500)
            }
        }
        lateinit var dialog: AlertDialog
        fun finish(keep: Boolean) {
            running = false
            val r = recorder
            recorder = null
            val ok = runCatching { r?.stop() }.isSuccess
            runCatching { r?.release() }
            val f = recFile
            if (keep && ok && f != null && f.length() > 0) onFile(Uri.fromFile(f)) else f?.delete()
        }
        val button = pill("شروع ضبط", true) {}
        button.setOnClickListener {
            if (!running) {
                val f = File(a.cacheDir, "rec${System.currentTimeMillis()}.m4a")
                val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(a) else MediaRecorder()
                val ok = runCatching {
                    r.setAudioSource(MediaRecorder.AudioSource.MIC)
                    r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    r.setAudioEncodingBitRate(96000)
                    r.setAudioSamplingRate(44100)
                    r.setOutputFile(f.absolutePath)
                    r.prepare(); r.start()
                }.isSuccess
                if (!ok) { runCatching { r.release() }; status.text = "ضبط شروع نشد"; return@setOnClickListener }
                recorder = r; recFile = f; running = true; started = System.currentTimeMillis()
                button.text = "توقف و افزودن"
                main.post(timer)
            } else {
                finish(true)
                dialog.dismiss()
            }
        }
        box.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        dialog = AlertDialog.Builder(a).setTitle("ضبط صدا").setView(box)
            .setNegativeButton("انصراف", null)
            .setOnDismissListener { if (running) finish(false) }
            .show()
    }

    // ---------- speaker ----------

    private class Preset(val name: String, val pitch: Float, val rate: Float)

    private val presets = listOf(
        Preset("آرام", 1.0f, 0.9f), Preset("گرم", 0.85f, 0.95f), Preset("جوان", 1.15f, 1.05f),
        Preset("کودک", 1.5f, 1.1f), Preset("بم", 0.6f, 0.85f), Preset("گوینده خبر", 1.0f, 1.15f),
        Preset("آهسته", 0.9f, 0.7f), Preset("پرانرژی", 1.2f, 1.3f), Preset("رباتیک", 0.5f, 1.0f), Preset("تیز", 1.35f, 0.95f)
    )

    fun speakDialog() {
        var tts: TextToSpeech? = null
        var ready = false
        var persian = false
        var chosen = 0
        val fa = Locale("fa")
        val info = TextView(a).apply { textSize = 12f; setTextColor(0xFFC9B8E8.toInt()); text = "در حال آماده‌سازی..." }
        val input = EditText(a).apply {
            hint = "متنی که باید خوانده شود"
            setTextColor(Color.WHITE); setHintTextColor(0xFF9C93B3.toInt())
            minLines = 3; maxLines = 3; gravity = Gravity.TOP or Gravity.START
            background = round(0xFF2A2236.toInt(), 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val voices = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
        val chips = ArrayList<TextView>()
        fun paint() = chips.forEachIndexed { i, c -> c.background = round(if (i == chosen) 0xFF8E5CFF.toInt() else 0xFF2A2236.toInt(), 16) }
        presets.forEachIndexed { i, p ->
            val c = TextView(a).apply {
                text = "${i + 1}. ${p.name}"; textSize = 13f; setTextColor(Color.WHITE)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener { chosen = i; paint() }
            }
            chips.add(c)
            voices.addView(c, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        paint()
        val button = pill("ساخت صدا و افزودن", true) {}
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), 0) }
        box.addView(input, LinearLayout.LayoutParams(-1, dp(100)))
        box.addView(android.widget.HorizontalScrollView(a).apply { addView(voices); isHorizontalScrollBarEnabled = false },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        box.addView(info, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val dialog = AlertDialog.Builder(a).setTitle("صدای گوینده").setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton("بستن", null)
            .setOnDismissListener { runCatching { tts?.shutdown() } }
            .show()
        tts = TextToSpeech(a) { status ->
            main.post {
                val t = tts ?: return@post
                if (status != TextToSpeech.SUCCESS) { info.text = "موتور صدای گوشی در دسترس نیست"; return@post }
                persian = runCatching { t.isLanguageAvailable(fa) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
                ready = true
                info.text = if (persian) "صدای فارسی آماده است" else "صدای فارسی روی این گوشی نصب نیست؛ در تنظیمات گوشی ← تبدیل متن به گفتار، داده‌ی فارسی موتور Google را نصب کن."
            }
        }
        button.setOnClickListener {
            val text = input.text.toString().trim()
            val t = tts
            if (text.isEmpty() || t == null || !ready) return@setOnClickListener
            val p = presets[chosen]
            if (persian) {
                t.language = fa
                val list = runCatching { t.voices?.filter { it.locale.language == "fa" && !it.isNetworkConnectionRequired }.orEmpty() }.getOrDefault(emptyList())
                if (list.isNotEmpty()) t.voice = list[chosen % list.size]
            }
            t.setPitch(p.pitch)
            t.setSpeechRate(p.rate)
            val f = File(a.cacheDir, "tts${System.currentTimeMillis()}.wav")
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) {
                    main.post { if (f.length() > 0) { onFile(Uri.fromFile(f)); dialog.dismiss() } else info.text = "ساخت صدا ناموفق بود" }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { main.post { info.text = "ساخت صدا ناموفق بود" } }
            })
            button.text = "در حال ساخت..."
            val r = t.synthesizeToFile(text, null, f, "creative")
            if (r != TextToSpeech.SUCCESS) { button.text = "ساخت صدا و افزودن"; info.text = "ساخت صدا ناموفق بود" }
        }
    }

    // ---------- shapes ----------

    private val shapeColors = listOf(
        0xFFFFFFFF, 0xFF111111, 0xFFFF3B5C, 0xFFFF9100, 0xFFFFD600, 0xFF00C853, 0xFF00B8D4, 0xFF2979FF, 0xFF8E5CFF, 0xFFFF4FA8
    ).map { it.toInt() }

    /** Picks a shape and how it looks, then hands it over as a [ShapeSpec]. */
    fun shapeDialog(pick: (ShapeSpec) -> Unit) {
        var color = shapeColors[8]
        var mode = 0 // 0 filled, 1 outline only, 2 gradient
        lateinit var dialog: AlertDialog
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(8)); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val colorRow = LinearLayout(a)
        val modeRow = LinearLayout(a)
        val gridBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun spec(kind: Int) = ShapeSpec(
            kind = kind, color = color, color2 = if (mode == 2) 0xFFFF3B5C.toInt() else color, gradient = mode == 2,
            fill = mode != 1, outline = if (mode == 1) color else 0, outlineWidth = 0.08f, sides = if (kind == 3) 6 else 5
        )
        fun grid() {
            gridBox.removeAllViews()
            Shapes.names.indices.chunked(4).forEach { rowKinds ->
                val row = LinearLayout(a)
                rowKinds.forEach { k ->
                    row.addView(android.widget.ImageView(a).apply {
                        setImageBitmap(Shapes.render(spec(k), 140))
                        setPadding(dp(8), dp(8), dp(8), dp(8))
                        background = round(0xFF2A2236.toInt(), 12)
                        setOnClickListener { dialog.dismiss(); pick(spec(k)) }
                    }, LinearLayout.LayoutParams(0, dp(70), 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
                }
                repeat(4 - rowKinds.size) { row.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f)) }
                gridBox.addView(row)
            }
        }
        fun colors() {
            colorRow.removeAllViews()
            shapeColors.forEach { col ->
                colorRow.addView(View(a).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL; setColor(col)
                        setStroke(dp(if (col == color) 3 else 1), if (col == color) 0xFFC9A6FF.toInt() else 0x55FFFFFF)
                    }
                    setOnClickListener { color = col; colors(); grid() }
                }, LinearLayout.LayoutParams(0, dp(28), 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
            }
        }
        fun modes() {
            modeRow.removeAllViews()
            listOf("پر", "توخالی", "گرادیان").forEachIndexed { i, name ->
                modeRow.addView(TextView(a).apply {
                    text = name; textSize = 13f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    background = round(if (mode == i) 0xFF5B3BA8.toInt() else 0xFF2A2236.toInt(), 16)
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    setOnClickListener { mode = i; modes(); grid() }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(4), dp(3), dp(4)) })
            }
        }
        colors(); modes(); grid()
        box.addView(colorRow); box.addView(modeRow); box.addView(gridBox)
        dialog = AlertDialog.Builder(a).setTitle("شکل‌ها").setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton("بستن", null).show()
    }

    // ---------- emoji ----------

    private val emojis = ("😀 😁 😂 🤣 😍 😘 😎 🤩 🥳 😭 😡 🥶 🤯 😱 🤔 🙄 😴 🤗 😈 👻 💀 👽 🤖 🙈 " +
        "👍 👎 👏 🙌 🙏 💪 👀 🧠 ❤️ 🧡 💛 💚 💙 💜 🖤 💔 💯 🔥 ⭐ ✨ ⚡ 💥 💫 🌈 " +
        "☀️ 🌙 ☁️ ❄️ 🌊 🌸 🌹 🍀 🎉 🎁 🎈 🎵 🎬 📸 🏆 👑 💎 💰 🚀 ✈️ 🚗 ⚽ 🎮 " +
        "🍕 🍔 🍟 🍦 ☕ 🍎 🐶 🐱 🦁 🐼 🦋 🐉 ➡️ ⬆️ ✅ ❌ ❓ ❗ 💬 📍").split(" ")

    fun emojiDialog(pick: (String) -> Unit) {
        lateinit var dialog: AlertDialog
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)); layoutDirection = View.LAYOUT_DIRECTION_LTR }
        emojis.chunked(6).forEach { rowItems ->
            val row = LinearLayout(a)
            rowItems.forEach { e ->
                row.addView(TextView(a).apply {
                    text = e; textSize = 30f; gravity = Gravity.CENTER
                    setOnClickListener { dialog.dismiss(); pick(e) }
                }, LinearLayout.LayoutParams(0, dp(52), 1f))
            }
            repeat(6 - rowItems.size) { row.addView(View(a), LinearLayout.LayoutParams(0, 1, 1f)) }
            box.addView(row)
        }
        dialog = AlertDialog.Builder(a).setTitle("شکلک").setView(ScrollView(a).apply { addView(box) })
            .setNegativeButton("بستن", null).show()
    }
}
