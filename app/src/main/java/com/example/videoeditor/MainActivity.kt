package com.example.videoeditor

import android.content.ContentValues
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.content.res.ColorStateList
import android.graphics.drawable.BitmapDrawable
import android.view.MotionEvent
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private var project = Project()
    private val history = ArrayDeque<Project>()
    private var positionMs = 0L

    private lateinit var player: ExoPlayer
    private lateinit var musicPlayer: ExoPlayer

    private lateinit var stage: FrameLayout
    private lateinit var screen: FrameLayout
    private lateinit var mover: FrameLayout
    private lateinit var texture: TextureView
    private class Caption(val view: ImageView, var drawn: Pair<TextLayer, Int>? = null)
    private val captions = HashMap<Long, Caption>()
    private var editingId: Long? = null
    private var selectedId: Long? = null
    private lateinit var editChip: TextView
    private lateinit var loading: TextView
    private lateinit var effectsSheet: LinearLayout
    private var waveformUri: Uri? = null
    private var started = false
    private lateinit var timeLabel: TextView
    private lateinit var playButton: ImageView
    private lateinit var timeline: TimelineView
    private lateinit var toolbar: View
    private lateinit var panel: LinearLayout
    private lateinit var panelScroll: ScrollView
    private lateinit var busy: LinearLayout
    private lateinit var progressBar: ProgressBar

    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())

    private val videoPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) addVideo(uri)
        }
    private val musicPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) addMusic(uri)
        }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 33)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this).build()
        musicPlayer = ExoPlayer.Builder(this).build()
        musicPlayer.repeatMode = Player.REPEAT_MODE_ONE
        project = Store.load(this)
        positionMs = Store.loadPosition(this).coerceIn(0, project.lengthMs)
        Media.cleanUp(this, project)
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    transformer != null -> {}
                    effectsSheet.visibility == View.VISIBLE -> closeEffects()
                    panelScroll.visibility == View.VISIBLE -> closePanel()
                    // Leave the app running, so nothing is lost
                    else -> moveTaskToBack(true)
                }
            }
        })
        player.setVideoTextureView(texture)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                toast("پخش این ویدیو ممکن نیست: ${error.errorCodeName}")
            }
        })
        refresh()
        handler.post(ticker)
    }

    // ---------- UI ----------

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun rounded(color: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    /** A pill-shaped button; primary ones are filled with light blue. */
    private fun button(label: String, primary: Boolean = false, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(if (primary) INK else ACCENT)
        background = rounded(if (primary) ACCENT else SURFACE, 20)
        setPadding(dp(16), dp(9), dp(16), dp(9))
        setOnClickListener { action() }
    }

    private fun LinearLayout.addSpaced(view: View) {
        addView(view, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        })
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(INK)
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(column, MATCH_PARENT, MATCH_PARENT)

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        top.addSpaced(button("خروجی", primary = true) { export() })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        top.addSpaced(button("پروژه جدید") { newProject() })
        column.addView(top)

        stage = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        screen = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            foreground = GradientDrawable().apply { setStroke(dp(2), Color.WHITE) }
        }
        mover = FrameLayout(this)
        texture = TextureView(this)
        mover.addView(texture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        screen.addView(mover, MATCH_PARENT, MATCH_PARENT)
        stage.addView(screen, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        playButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            background = rounded(0xAA05080C.toInt(), 32)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { togglePlay() }
        }
        stage.addView(playButton, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER))
        editChip = button("✎ ویرایش متن", primary = true) {
            selectedId?.let { textPanel(it) }
        }
        editChip.visibility = View.GONE
        stage.addView(editChip, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        loading = TextView(this).apply {
            text = "در حال وارد کردن…"
            setTextColor(Color.WHITE)
            background = rounded(0xEE141A23.toInt())
            setPadding(dp(16), dp(10), dp(16), dp(10))
            visibility = View.GONE
        }
        stage.addView(loading, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        stage.setOnTouchListener { _, event -> onStageTouch(event) }
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) stage.post { updatePreview() }
        }
        column.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        timeLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            textDirection = View.TEXT_DIRECTION_LTR
        }
        column.addView(timeLabel, MATCH_PARENT, WRAP_CONTENT)

        timeline = TimelineView(this) { time ->
            pause()
            closePanel()
            seek(time)
        }
        timeline.layoutDirection = View.LAYOUT_DIRECTION_LTR
        column.addView(timeline, MATCH_PARENT, dp(132))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        panelScroll = ScrollView(this).apply {
            background = rounded(0xFF0E131A.toInt(), 18)
            visibility = View.GONE
            addView(panel)
        }
        column.addView(panelScroll, MATCH_PARENT, WRAP_CONTENT)

        toolbar = buildToolbar()
        column.addView(toolbar)

        busy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
            setBackgroundColor(0xF007090D.toInt())
            isClickable = true
            visibility = View.GONE
        }
        busy.addView(TextView(this).apply {
            text = "در حال ساخت ویدیو… برنامه را نبند"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progressBar.progressTintList = ColorStateList.valueOf(ACCENT)
        busy.addView(progressBar, MATCH_PARENT, WRAP_CONTENT)
        busy.addSpaced(button("لغو") {
            transformer?.cancel()
            transformer = null
            setBusy(false)
        })
        effectsSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            background = rounded(0xFF101720.toInt(), 24)
            isClickable = true
            visibility = View.GONE
        }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "افکت‌ها"
            textSize = 18f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        header.addView(button("بستن ✕") { closeEffects() })
        effectsSheet.addView(header)
        effectsSheet.addView(TextView(this).apply {
            text = "به‌زودی…"
            setTextColor(0xFF8FA6BC.toInt())
            gravity = Gravity.CENTER
        }, MATCH_PARENT, MATCH_PARENT)
        root.addView(effectsSheet, FrameLayout.LayoutParams(MATCH_PARENT, 0, Gravity.BOTTOM))

        root.addView(busy, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
    }

    private fun buildToolbar(): View {
        val row = LinearLayout(this).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) }
        fun tool(icon: Int, label: String, action: () -> Unit) {
            val square = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = rounded(SURFACE)
                setOnClickListener {
                    pause()
                    closePanel()
                    action()
                }
            }
            square.addView(ImageView(this).apply { setImageResource(icon) }, dp(28), dp(28))
            square.addView(TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(0xFFD6ECFF.toInt())
            })
            row.addView(square, LinearLayout.LayoutParams(dp(72), dp(72)).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        tool(R.drawable.ic_add, "ویدیو") {
            videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        tool(R.drawable.ic_cut, "برش") { split() }
        tool(R.drawable.ic_delete, "حذف") { deleteClip() }
        tool(R.drawable.ic_key, "کی‌فریم") { toggleKeyframe() }
        tool(R.drawable.ic_text, "متن") { if (currentIndex() != null) textDialog(null) }
        tool(R.drawable.ic_effect, "افکت") { openEffects() }
        tool(R.drawable.ic_music, "آهنگ") { chooseMusic() }
        tool(R.drawable.ic_volume, "صدا") { volumePanel() }
        tool(R.drawable.ic_speed, "سرعت") { speedPanel() }
        tool(R.drawable.ic_rotate, "چرخش") { editClip { it.copy(rotation = (it.rotation + 90) % 360) } }
        tool(R.drawable.ic_filter, "سیاه‌وسفید") { editClip { it.copy(gray = !it.gray) } }
        tool(R.drawable.ic_reset, "اندازه اول") { editClip { it.copy(keyframes = emptyList(), base = Keyframe(0)) } }
        tool(R.drawable.ic_undo, "برگشت") { undo() }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    // ---------- Panels ----------

    private fun openPanel(height: Int = WRAP_CONTENT) {
        panel.removeAllViews()
        panelScroll.layoutParams = panelScroll.layoutParams.also { it.height = height }
        panelScroll.scrollTo(0, 0)
        panelScroll.visibility = View.VISIBLE
        toolbar.visibility = View.GONE
    }

    private fun closePanel() {
        val wasOpen = panelScroll.visibility == View.VISIBLE
        panelScroll.visibility = View.GONE
        toolbar.visibility = View.VISIBLE
        editingId = null
        hideChip()
        if (wasOpen) {
            Store.save(this, project)
            updatePreview()
        }
    }

    private fun hideChip() {
        selectedId = null
        editChip.visibility = View.GONE
    }

    private fun openEffects() {
        val height = (effectsSheet.parent as View).height / 2
        effectsSheet.layoutParams = effectsSheet.layoutParams.also { it.height = height }
        effectsSheet.visibility = View.VISIBLE
        effectsSheet.translationY = height.toFloat()
        effectsSheet.animate().translationY(0f).setDuration(250).withEndAction(null).start()
    }

    private fun closeEffects() {
        effectsSheet.animate().translationY(effectsSheet.height.toFloat()).setDuration(200)
            .withEndAction { effectsSheet.visibility = View.GONE }.start()
    }

    private fun slider(label: String, min: Int, max: Int, value: Int, onChange: (Int) -> Unit) {
        val title = TextView(this).apply {
            setTextColor(Color.WHITE)
            text = "$label: $value"
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = value - min
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                title.text = "$label: ${progress + min}"
                onChange(progress + min)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        panel.addView(title)
        panel.addView(bar, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun volumePanel() {
        val index = currentIndex() ?: return
        remember()
        openPanel()
        slider("صدای این تکه (٪)", 0, 100, (project.clips[index].volume * 100).roundToInt()) { v ->
            replaceClip(index, project.clips[index].copy(volume = v / 100f))
        }
        if (project.music != null) {
            slider("صدای آهنگ (٪)", 0, 100, (project.musicVolume * 100).roundToInt()) { v ->
                project = project.copy(musicVolume = v / 100f)
                timeline.project = project
            }
        }
        panel.addView(button("تأیید ✓", primary = true) { closePanel() })
    }

    private fun speedPanel() {
        val index = currentIndex() ?: return
        remember()
        openPanel()
        slider("سرعت (٪)", 25, 300, (project.clips[index].speed * 100).roundToInt()) { v ->
            replaceClip(index, project.clips[index].copy(speed = v / 100f))
            timeline.project = project
            seek(project.startOf(index))
        }
        panel.addView(button("تأیید ✓", primary = true) { closePanel() })
    }

    // ---------- Keyframes ----------

    private fun toggleKeyframe() {
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        val time = sourceTime(index)
        val others = clip.keyframes.filter { abs(it.timeMs - time) > 150 }
        remember()
        if (others.size < clip.keyframes.size) {
            replaceClip(index, clip.copy(keyframes = others))
            toast("کی‌فریم حذف شد")
        } else {
            val new = clip.transformAt(time).copy(timeMs = time)
            replaceClip(index, clip.copy(keyframes = (others + new).sortedBy { it.timeMs }))
            toast("کی‌فریم اضافه شد. حالا ویدیو را با انگشت جابه‌جا کن")
        }
        timeline.project = project
        updatePreview()
        Store.save(this, project)
    }

    /** Without keyframes a gesture moves the whole clip; with them it sets one at the playhead. */
    private fun setTransform(index: Int, value: Keyframe) {
        val clip = project.clips[index]
        if (clip.keyframes.isEmpty()) {
            replaceClip(index, clip.copy(base = value.copy(timeMs = 0)))
        } else {
            val time = sourceTime(index)
            val keys = clip.keyframes.filter { abs(it.timeMs - time) > 100 } + value.copy(timeMs = time)
            replaceClip(index, clip.copy(keyframes = keys.sortedBy { it.timeMs }))
            timeline.project = project
        }
    }

    // ---------- Gestures on the preview ----------

    private var onText = false
    private var moved = false
    private var startX = 0f
    private var startY = 0f
    private var startSpread = 1f
    private var startTurn = 0f
    private var startVideo = Keyframe(0)
    private var startText: TextLayer? = null

    private fun centre(e: MotionEvent, skip: Int): Pair<Float, Float> {
        val used = (0 until e.pointerCount).filter { it != skip }.take(2)
        return used.map { e.getX(it) }.average().toFloat() to used.map { e.getY(it) }.average().toFloat()
    }

    /** Remembers where the fingers and the object are, whenever the number of fingers changes. */
    private fun anchor(e: MotionEvent, skip: Int = -1) {
        val (cx, cy) = centre(e, skip)
        startX = cx
        startY = cy
        val used = (0 until e.pointerCount).filter { it != skip }
        if (used.size > 1) {
            val dx = e.getX(used[1]) - e.getX(used[0])
            val dy = e.getY(used[1]) - e.getY(used[0])
            startSpread = hypot(dx, dy).coerceAtLeast(1f)
            startTurn = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
        }
        startText = project.texts.find { it.id == editingId }
        val index = project.indexAt(positionMs)
        startVideo = project.clips[index].transformAt(sourceTime(index))
    }

    private fun onStageTouch(e: MotionEvent): Boolean {
        if (project.clips.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (player.playWhenReady) {
                    pause()
                    return false
                }
                onText = editingId != null && textAt(e) == editingId
                moved = false
                anchor(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> anchor(e)
            MotionEvent.ACTION_POINTER_UP -> anchor(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> drag(e)
            MotionEvent.ACTION_UP -> {
                val tapped = textAt(e)
                if (moved) Store.save(this, project)
                else if (editingId != null) {}
                else if (tapped != null) {
                    // Confirmed text is locked; tapping it only offers to edit
                    selectedId = tapped
                    editChip.visibility = View.VISIBLE
                } else if (selectedId != null) hideChip()
                else togglePlay()
            }
        }
        return true
    }

    /** The id of the topmost text under the finger. */
    private fun textAt(e: MotionEvent): Long? {
        val x = e.x - screen.left
        val y = e.y - screen.top
        return project.texts.lastOrNull {
            val view = captions[it.id]?.view ?: return@lastOrNull false
            x - view.translationX in 0f..view.width.toFloat() && y - view.translationY in 0f..view.height.toFloat()
        }?.id
    }

    private fun drag(e: MotionEvent) {
        val (cx, cy) = centre(e, -1)
        var zoom = 1f
        var turn = 0f
        if (e.pointerCount > 1) {
            val dx = e.getX(1) - e.getX(0)
            val dy = e.getY(1) - e.getY(0)
            zoom = hypot(dx, dy) / startSpread
            turn = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() - startTurn
            turn = (turn + 540) % 360 - 180
            // Ignore the small twist that comes with a pinch
            if (abs(turn) < 8) turn = 0f
        }
        if (!moved) {
            if (e.pointerCount == 1 && hypot(cx - startX, cy - startY) < dp(8)) return
            moved = true
            remember()
        }
        val moveX = (cx - startX) / screen.width
        val moveY = (cy - startY) / screen.height
        val text = startText
        if (onText && text != null) {
            editText {
                text.copy(
                    x = (text.x + moveX).coerceIn(0f, 1f),
                    y = (text.y + moveY).coerceIn(0f, 1f),
                    size = (text.size * zoom).coerceIn(24f, 220f)
                )
            }
        } else {
            setTransform(
                project.indexAt(positionMs),
                startVideo.copy(
                    zoom = (startVideo.zoom * zoom).coerceIn(0.2f, 6f),
                    x = (startVideo.x + moveX).coerceIn(-1.5f, 1.5f),
                    y = (startVideo.y + moveY).coerceIn(-1.5f, 1.5f),
                    angle = startVideo.angle + turn
                )
            )
        }
        updatePreview()
    }

    // ---------- Text ----------

    /** With no id a new text is added. */
    private fun textDialog(id: Long?) {
        val old = project.texts.find { it.id == id }
        val input = EditText(this).apply { setText(old?.content.orEmpty()) }
        AlertDialog.Builder(this)
            .setTitle(if (old == null) "متن جدید" else "ویرایش متن")
            .setView(input)
            .setPositiveButton("تأیید") { _, _ ->
                val content = input.text.toString().trim()
                if (content.isEmpty()) return@setPositiveButton
                remember()
                // New texts start a little higher each time so they do not hide each other
                val layer = old?.copy(content = content)
                    ?: TextLayer(content, System.currentTimeMillis(), y = 0.82f - (project.texts.size % 6) * 0.12f)
                project = project.copy(
                    texts = if (old == null) project.texts + layer
                    else project.texts.map { if (it.id == layer.id) layer else it }
                )
                Store.save(this, project)
                textPanel(layer.id)
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun editText(edit: (TextLayer) -> TextLayer) {
        project = project.copy(texts = project.texts.map { if (it.id == editingId) edit(it) else it })
        updatePreview()
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        setTextColor(Color.WHITE)
        setPadding(0, dp(6), 0, dp(2))
    }

    private fun strip(views: List<View>) {
        val row = LinearLayout(this)
        views.forEach { row.addSpaced(it) }
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        })
    }

    private fun swatch(color: Int, action: () -> Unit) = TextView(this).apply {
        gravity = Gravity.CENTER
        if (color == 0) {
            text = "بدون"
            textSize = 11f
            setTextColor(Color.WHITE)
        }
        background = rounded(color, 18).apply { setStroke(dp(1), ACCENT) }
        width = dp(40)
        height = dp(40)
        setOnClickListener { action() }
    }

    private fun textPanel(id: Long) {
        val layer = project.texts.find { it.id == id } ?: return
        pause()
        hideChip()
        editingId = id
        remember()
        openPanel(dp(230))
        val actions = LinearLayout(this)
        actions.addSpaced(button("تأیید ✓", primary = true) {
            closePanel()
            toast("متن ثابت شد. برای تغییر، روی آن بزن")
        })
        actions.addSpaced(button("ویرایش متن") { closePanel(); textDialog(id) })
        actions.addSpaced(button("حذف متن") {
            project = project.copy(texts = project.texts.filter { it.id != id })
            closePanel()
        })
        panel.addView(actions)
        panel.addView(label("با انگشت روی تصویر متن را جابه‌جا کن"))
        slider("اندازه", 24, 220, layer.size.roundToInt()) { v -> editText { it.copy(size = v.toFloat()) } }

        panel.addView(label("رنگ متن"))
        strip(COLORS.map { c -> swatch(c) { editText { it.copy(color = c) } } })
        panel.addView(label("رنگ پس‌زمینه"))
        strip((listOf(0, 0x99000000.toInt()) + COLORS).map { c -> swatch(c) { editText { it.copy(background = c) } } })
        panel.addView(label("فونت"))
        updatePreview()
        strip(TextRender.fontNames.mapIndexed { i, name ->
            button(name) { editText { it.copy(font = i) } }.apply { typeface = TextRender.typeface(this@MainActivity, i) }
        })
    }

    // ---------- Editing ----------

    private fun currentIndex(): Int? {
        if (project.clips.isEmpty()) {
            toast("اول یک ویدیو اضافه کن")
            return null
        }
        return project.indexAt(positionMs)
    }

    private fun sourceTime(index: Int): Long {
        val clip = project.clips[index]
        val local = ((positionMs - project.startOf(index)) * clip.speed).toLong()
        return (clip.startMs + local).coerceIn(clip.startMs, clip.endMs)
    }

    private fun remember() {
        history.addLast(project)
        if (history.size > 30) history.removeFirst()
    }

    private fun change(new: Project) {
        remember()
        project = new
        refresh()
    }

    private fun replaceClip(index: Int, clip: Clip) {
        project = project.copy(clips = project.clips.toMutableList().also { it[index] = clip })
    }

    private fun editClip(edit: (Clip) -> Clip) {
        val index = currentIndex() ?: return
        remember()
        replaceClip(index, edit(project.clips[index]))
        refresh()
    }

    private fun split() {
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        val at = sourceTime(index)
        if (at - clip.startMs < 200 || clip.endMs - at < 200) {
            toast("خط سفید را به وسط تکه ببر، بعد برش بزن")
            return
        }
        val clips = project.clips.toMutableList()
        clips[index] = clip.copy(endMs = at)
        clips.add(index + 1, clip.copy(startMs = at))
        change(project.copy(clips = clips))
    }

    private fun deleteClip() {
        val index = currentIndex() ?: return
        change(project.copy(clips = project.clips.filterIndexed { i, _ -> i != index }))
    }

    private fun undo() {
        val previous = history.removeLastOrNull() ?: return toast("چیزی برای برگشت نیست")
        project = previous
        refresh()
    }

    private fun addVideo(uri: Uri) {
        loading.visibility = View.VISIBLE
        thread {
            val local = Media.import(this, uri)
            val retriever = MediaMetadataRetriever()
            val clip = runCatching {
                retriever.setDataSource(this, local!!)
                fun read(key: Int) = retriever.extractMetadata(key)!!.toInt()
                var width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                var height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val turn = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                if (turn == "90" || turn == "270") width = height.also { height = width }
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                Clip(local, duration, width, height)
            }.getOrNull()
            runCatching { retriever.release() }
            runOnUiThread {
                loading.visibility = View.GONE
                if (clip == null) toast("این ویدیو وارد نشد. حافظه‌ی گوشی را بررسی کن")
                else {
                    // Show the new clip straight away
                    positionMs = project.lengthMs
                    change(project.copy(clips = project.clips + clip))
                }
            }
        }
    }

    private fun newProject() {
        AlertDialog.Builder(this)
            .setTitle("پروژه جدید؟")
            .setMessage("ویرایش فعلی پاک می‌شود.")
            .setPositiveButton("بله") { _, _ ->
                closePanel()
                positionMs = 0
                change(Project())
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun chooseMusic() {
        if (project.music == null) {
            musicPicker.launch(arrayOf("audio/*"))
            return
        }
        AlertDialog.Builder(this)
            .setTitle("آهنگ")
            .setPositiveButton("آهنگ دیگر") { _, _ -> musicPicker.launch(arrayOf("audio/*")) }
            .setNegativeButton("حذف آهنگ") { _, _ -> change(project.copy(music = null)) }
            .show()
    }

    private fun addMusic(uri: Uri) {
        loading.visibility = View.VISIBLE
        thread {
            val local = Media.import(this, uri)
            val retriever = MediaMetadataRetriever()
            val duration = runCatching {
                retriever.setDataSource(this, local!!)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            }.getOrDefault(0L)
            runCatching { retriever.release() }
            runOnUiThread {
                loading.visibility = View.GONE
                if (local == null || duration <= 0) toast("این آهنگ وارد نشد")
                else change(project.copy(music = local, musicDurationMs = duration))
            }
        }
    }

    private fun loadWaveform() {
        val uri = project.music
        if (uri == waveformUri) return
        waveformUri = uri
        timeline.waveform = null
        if (uri == null) return
        thread {
            val peaks = runCatching { Media.waveform(this, uri) }.getOrDefault(FloatArray(1))
            runOnUiThread { if (waveformUri == uri) timeline.waveform = peaks }
        }
    }

    // ---------- Preview ----------

    /** Reloads both players after the project changes. */
    private fun refresh() {
        pause()
        timeline.project = project
        Store.save(this, project)
        loadWaveform()
        player.setMediaItems(project.clips.map { it.toMediaItem() })
        player.prepare()
        val music = project.music
        if (music == null) musicPlayer.clearMediaItems()
        else {
            musicPlayer.setMediaItem(MediaItem.fromUri(music))
            musicPlayer.prepare()
        }
        seek(positionMs)
    }

    private fun seek(time: Long) {
        positionMs = time.coerceIn(0, project.lengthMs)
        if (project.clips.isNotEmpty()) {
            val index = project.indexAt(positionMs)
            val clip = project.clips[index]
            val local = ((positionMs - project.startOf(index)) * clip.speed).toLong()
            player.seekTo(index, local.coerceIn(0, maxOf(0, clip.endMs - clip.startMs - 1)))
        }
        updatePreview()
    }

    private fun togglePlay() {
        if (player.playWhenReady) return pause()
        if (project.clips.isEmpty()) return toast("اول یک ویدیو اضافه کن")
        closePanel()
        if (positionMs >= project.lengthMs - 100) seek(0)
        player.play()
        playButton.visibility = View.GONE
    }

    private fun pause() {
        player.pause()
        musicPlayer.pause()
        playButton.visibility = View.VISIBLE
    }

    private fun tick() {
        val index = player.currentMediaItemIndex
        val clip = project.clips.getOrNull(index)
        if (clip != null) {
            if (player.playbackParameters.speed != clip.speed) {
                player.playbackParameters = PlaybackParameters(clip.speed, clip.speed)
            }
            player.volume = clip.volume
            if (player.playWhenReady) {
                positionMs = (project.startOf(index) + (player.currentPosition / clip.speed).toLong())
                    .coerceIn(0, project.lengthMs)
                if (player.playbackState == Player.STATE_ENDED) {
                    positionMs = project.lengthMs
                    pause()
                }
                updatePreview()
            }
        }
        syncMusic()
    }

    private fun syncMusic() {
        if (project.music == null || project.musicDurationMs <= 0) return
        musicPlayer.volume = project.musicVolume
        if (!player.isPlaying) {
            musicPlayer.pause()
            return
        }
        val expected = positionMs % project.musicDurationMs
        if (!musicPlayer.playWhenReady || abs(musicPlayer.currentPosition - expected) > 400) {
            musicPlayer.seekTo(expected)
            musicPlayer.play()
        }
    }

    /** Lays out the preview the same way the exported video will look. */
    private fun updatePreview() {
        timeline.positionMs = positionMs
        timeLabel.text = "${clock(positionMs)}  /  ${clock(project.lengthMs)}"
        playButton.visibility = if (player.playWhenReady || project.clips.isEmpty()) View.GONE else View.VISIBLE
        screen.visibility = if (project.clips.isEmpty()) View.INVISIBLE else View.VISIBLE
        if (project.clips.isEmpty() || stage.width == 0) return

        val (outWidth, outHeight) = project.canvasSize()
        val scale = minOf(
            (stage.width - stage.paddingLeft - stage.paddingRight).toFloat() / outWidth,
            (stage.height - stage.paddingTop - stage.paddingBottom).toFloat() / outHeight
        )
        val width = (outWidth * scale).toInt()
        val height = (outHeight * scale).toInt()
        resize(screen, width, height)

        val index = project.indexAt(positionMs)
        val clip = project.clips[index]
        val turned = clip.rotation % 180 != 0
        val fit = minOf(
            width.toFloat() / (if (turned) clip.height else clip.width),
            height.toFloat() / (if (turned) clip.width else clip.height)
        )
        resize(texture, (clip.width * fit).toInt(), (clip.height * fit).toInt())
        texture.rotation = clip.rotation.toFloat()
        texture.setLayerPaint(if (clip.gray) Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        } else null)

        val key = clip.transformAt(sourceTime(index))
        mover.scaleX = key.zoom
        mover.scaleY = key.zoom
        mover.rotation = key.angle
        mover.translationX = key.x * width
        mover.translationY = key.y * height

        updateCaptions(outWidth, width, height, scale)
    }

    private fun updateCaptions(outWidth: Int, width: Int, height: Int, scale: Float) {
        val ids = project.texts.map { it.id }.toSet()
        captions.keys.filter { it !in ids }.forEach { screen.removeView(captions.remove(it)!!.view) }
        for (layer in project.texts) {
            val caption = captions.getOrPut(layer.id) {
                val view = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
                screen.addView(view, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.LEFT))
                Caption(view)
            }
            // Position does not change the picture, so dragging does not redraw it
            val drawn = layer.copy(x = 0f, y = 0f) to outWidth
            if (drawn != caption.drawn) {
                caption.drawn = drawn
                caption.view.setImageBitmap(TextRender.bitmap(this, layer, outWidth))
            }
            val bitmap = (caption.view.drawable as BitmapDrawable).bitmap
            val textWidth = (bitmap.width * scale).toInt()
            val textHeight = (bitmap.height * scale).toInt()
            resize(caption.view, textWidth, textHeight)
            caption.view.translationX = layer.x * width - textWidth / 2f
            caption.view.translationY = layer.y * height - textHeight / 2f
            caption.view.foreground =
                if (layer.id == editingId) GradientDrawable().apply { setStroke(dp(1), ACCENT) } else null
        }
    }

    private fun resize(view: View, width: Int, height: Int) {
        val params = view.layoutParams
        if (params.width != width || params.height != height) {
            params.width = width
            params.height = height
            view.layoutParams = params
        }
    }

    private fun clock(ms: Long) = "%02d:%02d.%d".format(ms / 60000, ms / 1000 % 60, ms / 100 % 10)

    // ---------- Export ----------

    private fun export() {
        pause()
        closePanel()
        if (project.clips.isEmpty()) return toast("اول یک ویدیو اضافه کن")
        val output = File(cacheDir, "export_${System.currentTimeMillis()}.mp4")
        // Free the phone's video decoders for the export
        player.stop()
        musicPlayer.stop()
        setBusy(true)

        val exporter = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    saveToGallery(output)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    transformer = null
                    output.delete()
                    setBusy(false)
                    toast("خطا: ${exportException.errorCodeName}")
                }
            })
            .build()
        transformer = exporter
        exporter.start(Exporter.composition(this, project), output.absolutePath)
        trackProgress()
    }

    private fun trackProgress() {
        val holder = ProgressHolder()
        handler.post(object : Runnable {
            override fun run() {
                val current = transformer ?: return
                if (current.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                    progressBar.progress = holder.progress
                }
                handler.postDelayed(this, 300)
            }
        })
    }

    private fun saveToGallery(file: File) {
        thread {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VideoEditor")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            var target: Uri? = null
            val saved = runCatching {
                target = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
                contentResolver.openOutputStream(target!!)!!.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                contentResolver.update(target!!, values, null, null)
            }.isSuccess
            if (!saved) target?.let { contentResolver.delete(it, null, null) }
            file.delete()
            runOnUiThread {
                setBusy(false)
                toast(if (saved) "ذخیره شد: Movies/VideoEditor" else "ذخیره ناموفق بود")
            }
        }
    }

    private fun setBusy(isBusy: Boolean) {
        progressBar.progress = 0
        busy.visibility = if (isBusy) View.VISIBLE else View.GONE
        if (isBusy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            refresh()
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onStart() {
        super.onStart()
        // Coming back to the app: reload the players so the picture is not left blank
        if (started && transformer == null) refresh()
        started = true
    }

    override fun onStop() {
        super.onStop()
        Store.save(this, project)
        Store.savePosition(this, positionMs)
        pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        transformer?.cancel()
        timeline.release()
        player.release()
        musicPlayer.release()
        super.onDestroy()
    }

    private companion object {
        val ACCENT = 0xFF9FD8FF.toInt()
        val INK = 0xFF07090D.toInt()
        val SURFACE = 0xFF141A23.toInt()
        val COLORS = listOf(
            0xFFFFFFFF, 0xFF000000, 0xFF9FD8FF, 0xFF1E88E5, 0xFFFFEB3B,
            0xFFFF9800, 0xFFE53935, 0xFFEC407A, 0xFF8E24AA, 0xFF43A047
        ).map { it.toInt() }
    }
}
