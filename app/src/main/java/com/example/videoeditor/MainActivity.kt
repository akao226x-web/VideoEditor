package com.example.videoeditor

import android.content.Intent
import android.app.Dialog
import android.graphics.Path
import android.graphics.RectF
import android.widget.PopupMenu
import android.widget.ProgressBar
import java.util.concurrent.ConcurrentHashMap
import android.content.ContentValues
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.view.Choreographer
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.VideoEncoderSettings
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private var project = Project()
    private val history = ArrayDeque<Project>()
    private var positionMs = 0L
    private var playing = false
    private var lastTick = 0L
    private var selected: Long? = null
    private var editingId: Long? = null
    private lateinit var home: FrameLayout
    private lateinit var homeList: LinearLayout
    /** 0 newest, 1 oldest, 2 by name, 3 longest. */
    private var homeSort = 0
    private var homeCategory: String? = null
    private var homeRows: List<Triple<ProjectInfo, Project, Bitmap?>> = emptyList()
    private val homeThumbs = ConcurrentHashMap<String, Bitmap>()
    private lateinit var maskFrame: MaskFrame
    private lateinit var maskImage: ImageView
    private var maskShown = ""
    private val future = ArrayDeque<Project>()
    private lateinit var pick: PickView
    private lateinit var pickBar: LinearLayout
    private lateinit var pickAction: TextView
    private lateinit var pickSwatches: LinearLayout
    /** 0 nothing, 1 choosing a subject, 2 drawing the shape that stays. */
    private var pickMode = 0
    private var cutoutColor = 0xFF000000.toInt()
    private class Following(val keys: List<Keyframe>, val start: Long, val end: Long)
    private var pendingFollow: Following? = null
    private var textTab = 0
    private var started = false
    /** When previewing a cut, playback stops here. */
    private var stopAt: Long? = null
    private lateinit var swipeView: ImageView
    private lateinit var cover: View
    private lateinit var videoGroup: FrameLayout
    private lateinit var scene: FrameLayout
    private lateinit var fxLayer: FxLayer
    private lateinit var vignette: VignetteView
    /** Small copy of the video picture, used to preview glow and glitch. */
    private var fxPicture: Bitmap? = null
    /** Last pictures of clips, prepared ahead so a swipe starts without a pause. */
    private val swipePictures = HashMap<List<Any>, Bitmap?>()
    private var gradeKey: List<Float>? = null
    private var grayFilter: ColorMatrixColorFilter? = null
    private val editBorder by lazy { GradientDrawable().apply { setStroke(dp(1), ACCENT) } }

    /** Neighbouring pieces of the same file play as one, so cuts do not make the player stop. */
    private class Segment(val uri: Uri, val from: Long, val to: Long, val speed: Float, val atMs: Long, val clip: Clip)
    private lateinit var photoView: ImageView
    private var adjustShown: Adjust? = null
    private var photoShown: Pair<Uri, Bitmap?>? = null
    private var segments = emptyList<Segment>()
    private var loadedPieces: List<Triple<Uri, Long, Long>> = emptyList()
    /** The preview keeps drawing effects for a moment after a change, then rests while paused. */
    private var settleUntil = 0L
    /** Scrubbing jumps to the nearest key picture, which is fast; a moment later the exact one is shown. */
    private var lastScrubSeek = 0L
    private val scrubSeek = Runnable {
        lastScrubSeek = SystemClock.uptimeMillis()
        if (!playing && project.clips.isNotEmpty()) seekVideo()
    }
    private val exactSeek = Runnable {
        player.setSeekParameters(SeekParameters.EXACT)
        if (!playing && project.clips.isNotEmpty()) seekVideo()
    }

    private lateinit var player: ExoPlayer
    /** Reloads of the picture player after an error; a few tries, then it waits for the next change. */
    private var playRetries = 0
    /** When the picture started to wait for data; the sound only stops for a long wait. */
    private var bufferingSince = 0L
    /** One small player for the sound of every song and overlay video. */
    private val audioPlayers = HashMap<Long, ExoPlayer>()

    private lateinit var stage: FrameLayout
    private lateinit var screen: FrameLayout
    private lateinit var mover: FrameLayout
    private lateinit var texture: TextureView
    private lateinit var layers: FrameLayout
    private lateinit var timeLabel: TextView
    private lateinit var playButton: ImageView
    private lateinit var keyButton: ImageView
    private var keyButtonOn = false
    private lateinit var quickBox: LinearLayout
    private lateinit var quickArrow: ImageView
    private var quickOpen = false
    // The wide (landscape) layout: tools on the left, settings on the right, the timeline across the bottom
    private var landscape = false
    private var nextWide = false
    private lateinit var uiRoot: FrameLayout
    private lateinit var uiColumn: LinearLayout
    private var wideRoot: LinearLayout? = null
    private lateinit var topBar: LinearLayout
    private lateinit var exportButton: View
    private lateinit var menuButton: View
    private lateinit var underRow: FrameLayout
    private lateinit var underLeft: LinearLayout
    private lateinit var underRight: LinearLayout
    private lateinit var pickBarView: View
    private lateinit var toolRow: LinearLayout
    private val toolItems = ArrayList<Pair<View, Boolean>>()
    private lateinit var curveButton: View
    private lateinit var audioButton: View
    private lateinit var layerButton: View
    private lateinit var cameraButton: View
    private lateinit var sizeButton: View
    private lateinit var quickStrip: View
    /** While on, tapping a bar on the timeline adds it to the chosen bars or takes it out. */
    private var multiMode = false
    private var multi: Set<Long> = emptySet()
    private var layerPanelOpen = false
    /** The bars as they were when a drag began, so a group can move together. */
    private var dragOrigin: Map<Long, Timed> = emptyMap()
    private var lastManage = 0L
    private val lastAudioSeek = HashMap<Long, Long>()
    private var lastSpeedSet = 0L

    /** The keyframe being edited: the bar (or VIDEO), the piece of the video and the time of the key. */
    private var keyOwner: Long? = null
    private var keyIndex = 0
    private var keyTime = 0L
    private lateinit var timeline: TimelineView
    private lateinit var toolbar: View
    private lateinit var panel: LinearLayout
    private lateinit var panelScroll: ScrollView
    private lateinit var busy: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var editChip: TextView
    private lateinit var loading: TextView
    private lateinit var effectsSheet: LinearLayout

    private class LayerView(val view: ImageView) {
        var drawn: Any? = null
        var wanted: Any? = null
    }
    private val layerViews = HashMap<Long, LayerView>()
    /** At most six open video readers; the one used longest ago is closed, so many layers fit in memory. */
    private val retrievers = object : LinkedHashMap<Long, MediaMetadataRetriever>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, MediaMetadataRetriever>?): Boolean {
            if (size <= 6) return false
            runCatching { eldest?.value?.release() }
            return true
        }
    }
    private val frameLoader = Executors.newSingleThreadExecutor()
    private val waveforms = HashMap<Uri, FloatArray>()
    private val wavesLoading = HashSet<Uri>()

    private var transformer: Transformer? = null
    private var exporter: Exporter? = null
    private val handler = Handler(Looper.getMainLooper())

    private val photoGallery = GalleryPicker(this)
    private fun photoEdit(uri: Uri) {
            run {
            thread {
                val local = Media.import(this, uri)
                runOnUiThread {
                    if (local != null) startActivity(android.content.Intent(this, PhotoEditorActivity::class.java).setData(local))
                }
            }
        }
    }
    private val mixedPicker =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
            uris.forEach { uri ->
                if (contentResolver.getType(uri)?.startsWith("video") == true) addVideo(uri) else addMainPhoto(uri)
            }
        }
    private val galleryPermission =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            if (granted.values.any { it }) showGallery()
            else mixedPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
    private val videoPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) addVideo(uri)
        }
    private val mainPhotoPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) addMainPhoto(uri)
        }
    private val photoLayerPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) addOverlay(uri, false) else pendingFollow = null
        }
    private val videoLayerPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) addOverlay(uri, true) else pendingFollow = null
        }
    private val chromaBackPicker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                val copy = Media.import(this, uri)
                if (copy == null) toast("عکس خوانده نشد")
                else {
                    editChroma { (it ?: Chroma()).copy(background = copy) }
                    chromaPanel(false)
                }
            }
        }
    private val voiceTools by lazy { VoiceTools(this) { uri -> addSound(uri) } }
    private val micPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) voiceTools.recordDialog() }

    private val templateExec = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val templateAnimators = ArrayList<android.animation.ValueAnimator>()
    private val templateBase = TextLayer("متن", 0, 0, 1000, size = 52f)

    private fun stopTemplates() {
        templateAnimators.forEach { it.cancel() }
        templateAnimators.clear()
    }

    /** One moving text look; its tile plays a small preview of how the text comes in and moves. */
    private fun templateTile(t: Templates.T, pick: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(0xFF1C1428.toInt(), 14)
            setPadding(dp(6), dp(6), dp(6), dp(8))
        }
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = rounded(0xFF0D0916.toInt(), 10)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        box.addView(picture, LinearLayout.LayoutParams(MATCH_PARENT, dp(96)))
        box.addView(TextView(this).apply {
            text = t.name
            setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER; maxLines = 2; setPadding(0, dp(6), 0, 0)
        })
        // Twelve real frames of the template, drawn once and played in a loop
        val frames = ArrayList<Bitmap>()
        templateExec.execute {
            val look = TextStyles.apply(templateBase.copy(content = t.text), t.style)
            for (i in 0 until 12) {
                val frame = runCatching { TextRender.bitmap(this, look, 300, i * 250L) }.getOrNull() ?: break
                synchronized(frames) { frames.add(frame) }
                if (i == 0) runOnUiThread { picture.setImageBitmap(frame) }
            }
        }
        templateAnimators.add(android.animation.ValueAnimator.ofInt(0, 11).apply {
            duration = 3000; repeatCount = android.animation.ValueAnimator.INFINITE; interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { a ->
                val shown = synchronized(frames) { frames.getOrNull(a.animatedValue as Int) }
                if (shown != null) picture.setImageBitmap(shown)
            }
            start()
        })
        box.setOnClickListener {
            pick()
        }
        return box
    }

    /** A drawn shape goes on the video like a picture, so it can move, grow and fade with keyframes. */
    private fun addShape(spec: ShapeSpec) {
        if (currentIndex() == null) return
        val bitmap = Shapes.render(spec, Shapes.SIDE)
        val uri = Media.saveBitmap(this, bitmap) ?: return
        val (at, end) = newSpan()
        val overlay = withFollow(Overlay(newId(), uri, false, false, bitmap.width, bitmap.height, Long.MAX_VALUE, at, end, scale = 0.35f)) as Overlay
        change(project.add(overlay))
        select(overlay.id)
    }

    private val musicPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) addSound(uri)
        }

    /** A font picked from the gallery; done redraws the tab that asked for it. */
    private var fontDone: (() -> Unit)? = null
    private val fontPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null && UserFonts.add(this, uri)) fontDone?.invoke()
        }

    /** Runs once for every screen refresh, which keeps movement smooth. */
    private val ticker = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (home.visibility != View.VISIBLE) tick()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        player = ExoPlayer.Builder(this)
            .setRenderersFactory(DefaultRenderersFactory(this).setEnableDecoderFallback(true))
            .build()
        // The app opens on the menu; no project is being edited until one is chosen
        Store.close(this)
        project = Project()
        positionMs = 0
        cleanUpMedia()
        buildUi()
        AssistantOverlay.attach(this) { if (home.visibility == View.VISIBLE) "home" else "video" }
        player.setVideoTextureView(texture)
        // Gets the next video ready before the cut reaches it
        player.setPreloadConfiguration(ExoPlayer.PreloadConfiguration(4_000_000L))
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                // A failed player drops to idle and would stay blank until the project is reopened; reload it a few times
                if (playRetries < 3 && project.clips.isNotEmpty()) {
                    playRetries++
                    loadedPieces = emptyList()
                    handler.postDelayed({ refresh() }, 300L * playRetries)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) playRetries = 0
            }
        })
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    home.visibility == View.VISIBLE -> moveTaskToBack(true)
                    transformer != null -> {}
                    pickMode != 0 -> exitPick()
                    effectsSheet.visibility == View.VISIBLE -> closeEffects()
                    panelScroll.visibility == View.VISIBLE -> closePanel()
                    // Back to the first screen; the project stays as it is
                    else -> goHome()
                }
            }
        })
        refresh()
        refreshHome()
        Choreographer.getInstance().postFrameCallback(ticker)
    }

    // ---------- UI ----------

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    /** A button that shrinks a little while it is pressed, and springs back when it is let go. */
    private fun View.pressFeedback() {
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(0.96f).scaleY(0.96f).setDuration(90).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
            false
        }
    }

    private fun rounded(color: Int, radius: Int = 14) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }

    /** A pill-shaped button; primary ones are filled with light blue. */
    private fun button(label: String, primary: Boolean = false, action: () -> Unit) = TextView(this).apply {
        textSize = 14f
        gravity = Gravity.CENTER
        paintPill(this, primary)
        IconLabels.set(this, label, if (primary) Color.WHITE else ACCENT)
        setPadding(dp(16), dp(9), dp(16), dp(9))
        setOnClickListener { action() }
    }

    /** A pill that shows [icon]; [name] is what it is called for long press and screen readers. */
    private fun iconButton(icon: Int, name: String, on: Boolean = false, action: () -> Unit) =
        button(name, on, action).also { IconLabels.show(it, icon, name, if (on) Color.WHITE else ACCENT) }

    private fun paintPill(view: TextView, primary: Boolean) {
        view.setTextColor(if (primary) Color.WHITE else ACCENT)
        view.background = if (primary) {
            GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, RED)).apply {
                cornerRadius = dp(20).toFloat()
            }
        } else rounded(SURFACE, 20).apply { setStroke(dp(1), 0x44C9A6FF) }
    }

    /** A small round button with a white icon. */
    private fun roundButton(icon: Int, closes: Boolean = true, action: () -> Unit) = ImageView(this).apply {
        setImageResource(icon)
        setColorFilter(Color.WHITE)
        background = rounded(SURFACE, 18).apply { setStroke(dp(1), 0x44C9A6FF) }
        setPadding(dp(8), dp(8), dp(8), dp(8))
        setOnClickListener {
            pause()
            if (closes) closePanel()
            action()
        }
    }

    private fun LinearLayout.addSpaced(view: View) {
        addView(view, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        })
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            fitsSystemWindows = true
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF0B0712.toInt(), 0xFF170B20.toInt()))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(column, MATCH_PARENT, MATCH_PARENT)
        uiRoot = root
        uiColumn = column

        val top = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        topBar = top
        exportButton = button("خروجی", primary = true) { export() }
        menuButton = button("منو") { goHome() }
        timeLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            textDirection = View.TEXT_DIRECTION_LTR
            background = rounded(0x33FFFFFF, 14)
            setPadding(dp(12), dp(5), dp(12), dp(5))
        }
        fillTopBar()
        column.addView(top)

        buildStage()
        column.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, previewHeight()))

        // Under the frame, one row: undo and forward | play | zoom
        val under = FrameLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val left = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        underRow = under
        underLeft = left
        fun small(button: View, first: Boolean = false) = left.addView(
            button, LinearLayout.LayoutParams(dp(36), dp(36)).apply { if (!first) leftMargin = dp(5) }
        )
        small(roundButton(R.drawable.ic_undo) { undo() }, true)
        // Goes forward again after going back
        small(roundButton(R.drawable.ic_redo) { redo() })
        // The keyframe button lives in the box that the arrow opens (see buildQuickTools)
        keyButton = roundButton(R.drawable.ic_key, closes = false) { toggleKeyframe() }
        under.addView(left, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.LEFT or Gravity.CENTER_VERTICAL))

        playButton = ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(VIOLET, 0xFFB43C9E.toInt())
                orientation = GradientDrawable.Orientation.TL_BR
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnClickListener { togglePlay() }
        }
        under.addView(playButton, FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER))

        // Zoom of the timeline, on the right of the same row
        val right = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        underRight = right
        right.addView(keyButton, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(16) })
        right.addView(
            roundButton(R.drawable.ic_zoom_out, closes = false) { timeline.zoomStep(false) },
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) }
        )
        right.addView(
            roundButton(R.drawable.ic_zoom_in, closes = false) { timeline.zoomStep(true) },
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) }
        )
        under.addView(right, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.RIGHT or Gravity.CENTER_VERTICAL))
        column.addView(under, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            setMargins(dp(10), dp(2), dp(10), dp(4))
        })

        // Shown while a subject is chosen or a shape is drawn
        pickBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(8), dp(2), dp(8), dp(6))
        }
        pickBar.addSpaced(button("انصراف") { exitPick() })
        pickBar.addSpaced(button("پاک کردن") { pick.clear() })
        pickSwatches = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        listOf(0xFF000000, 0xFFFFFFFF, 0xFF7C4DFF, 0xFFFF3B5C, 0xFF00C853).forEach { c ->
            pickSwatches.addView(View(this).apply {
                background = rounded(c.toInt(), 12).apply { setStroke(dp(1), Color.GRAY) }
                setOnClickListener { cutoutColor = c.toInt() }
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        pickBar.addView(pickSwatches)
        pickBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        pickAction = button("", primary = true) { confirmPick() }
        pickAction.visibility = View.GONE
        pickBar.addView(pickAction)
        pickBarView = pickBar
        column.addView(pickBar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        timeline = TimelineView(this, object : TimelineView.Listener {
            override fun onScrub(time: Long) {
                pause()
                if (!cameraEditing) closePanel()
                if (dockOpen && !landscape && !cameraEditing) { dockOpen = false; refreshDock() }
                // Every frame is shown while the timeline moves; seeks are spaced so that the decoder can keep up
                player.setSeekParameters(SeekParameters.EXACT)
                handler.removeCallbacks(exactSeek)
                positionMs = time.coerceIn(0, project.lengthMs)
                updatePreview()
                val wait = 60 - (SystemClock.uptimeMillis() - lastScrubSeek)
                handler.removeCallbacks(scrubSeek)
                if (wait <= 0) scrubSeek.run() else handler.postDelayed(scrubSeek, wait)
            }

            override fun onSelect(id: Long?) {
                pause()
                // While the camera is being set, touching the video only moves the white line
                if (cameraEditing && (id == null || id == VIDEO)) return
                if (multiMode && id != null && id != VIDEO) return toggleMulti(id)
                closePanel()
                clearMulti()
                select(id)
                if (id != null) dockCategory = 6
                dockOpen = id != null && !landscape
                refreshDock()
            }

            override fun onEditStart() {
                pause()
                closePanel()
                remember()
                dragOrigin = project.items.associateBy { it.id }
            }

            override fun onEdit(item: Timed) {
                val current = project.find(item.id) ?: return
                val moved = current.retimed(item.atMs, item.endMs, item.fromMs)
                var next = project.replace(
                    if (item.meta.lane != current.meta.lane) moved.withMeta(moved.meta.copy(lane = item.meta.lane)) else moved
                )
                val origin = dragOrigin[item.id]
                // A bar that is only moved takes its group and the other chosen bars along
                if (origin != null && item.atMs != origin.atMs && item.endMs - item.atMs == origin.endMs - origin.atMs &&
                    item.fromMs == origin.fromMs
                ) {
                    val shift = item.atMs - origin.atMs
                    for (mate in dragOrigin.values) {
                        val together = (origin.meta.group != 0L && mate.meta.group == origin.meta.group) ||
                            (origin.id in multi && mate.id in multi)
                        if (mate.id == origin.id || mate.meta.locked || !together) continue
                        val now = next.find(mate.id) ?: continue
                        val at = (mate.atMs + shift).coerceAtLeast(0)
                        next = next.replace(now.retimed(at, at + mate.endMs - mate.atMs, mate.fromMs))
                    }
                }
                project = next
                updatePreview()
            }

            override fun onTransition(index: Int) = transitionPanel(index)

            override fun onKeyTap(owner: Long, clipIndex: Int, timeMs: Long) {
                pause()
                closePanel()
                select(owner, jump = false)
                openKey(owner, clipIndex, timeMs)
            }

            override fun onTrimStart() {
                pause()
                closePanel()
                remember()
            }

            override fun onTrim(index: Int, startMs: Long, endMs: Long) {
                val clip = project.clips.getOrNull(index) ?: return
                replaceClip(index, clip.copy(startMs = startMs, endMs = endMs))
                positionMs = positionMs.coerceIn(0, project.lengthMs)
                timeline.project = project
            }

            override fun onTrimEnd() {
                refresh()
            }

            override fun onHold(id: Long) {
                pause()
                if (multiMode) return toggleMulti(id)
                closePanel()
                select(id, jump = false)
            }

            override fun onReorder(from: Int, to: Int) {
                val list = project.clips.toMutableList()
                if (from == to || from !in list.indices) return
                val joints = list.map { it }
                val piece = list.removeAt(from)
                val place = to.coerceIn(0, list.size)
                list.add(place, piece)
                // The cuts stay on the joints between positions, not on the pieces that moved
                val moved = list.mapIndexed { i, c ->
                    val j = joints[i]
                    if (i == 0) c.copy(transition = 0)
                    else c.copy(
                        transition = j.transition, transitionMs = j.transitionMs, transitionPower = j.transitionPower,
                        transitionAmount = j.transitionAmount, transitionDir = j.transitionDir
                    )
                }
                project = project.copy(clips = moved)
                refresh()
                seek(project.startOf(place))
                toast("جای تکه عوض شد")
            }

            override fun onEditEnd() = refresh()

            override fun onCameraTap(time: Long) {
                pause()
                if (cameraEditing) return seek(time)
                closePanel()
                clearMulti()
                seek(time)
                cameraPanel()
            }

            override fun onCameraKeyStart() {
                pause()
                remember()
            }

            override fun onCameraKeyMove(from: Long, to: Long) {
                project = project.copy(camera = project.camera.map { if (it.timeMs == from) it.copy(timeMs = to) else it }.sortedBy { it.timeMs })
                updatePreview()
            }

            override fun onCameraKeyEnd() = saveSoon()
        })
        timeline.layoutDirection = View.LAYOUT_DIRECTION_LTR
        // "+" sits at the bottom of the timeline and opens the dock
        dockPlus = neonPlus()
        timelineHolder = FrameLayout(this).apply {
            addView(timeline, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        column.addView(timelineHolder, MATCH_PARENT, idleTimelineHeight())

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        // A panel never takes more than a third of the screen, so the video frame stays big
        panelScroll = object : ScrollView(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                val cap = if (landscape) resources.displayMetrics.heightPixels - dp(WIDE_TIMELINE + 14)
                else (resources.displayMetrics.heightPixels * panelCap).toInt()
                val limited = if (View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.EXACTLY) heightSpec
                else View.MeasureSpec.makeMeasureSpec(
                    minOf(cap, View.MeasureSpec.getSize(heightSpec).takeIf { it > 0 } ?: cap), View.MeasureSpec.AT_MOST
                )
                super.onMeasure(widthSpec, limited)
            }
        }.apply {
            background = rounded(0xFF140D1F.toInt(), 18).apply { setStroke(dp(1), 0x33C9A6FF) }
            visibility = View.GONE
            addView(panel)
        }
        toolbar = buildToolbar()
        // The bottom area has a fixed height, so opening the dock never changes the preview
        bottomArea = FrameLayout(this).apply {
            addView(buildDock(), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            addView(dockPlus, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, dp(12), dp(12)) })
        }
        column.addView(bottomArea, MATCH_PARENT, dp(120))
        buildQuickTools(root, column, under)

        buildEffectsSheet()
        root.addView(effectsSheet, FrameLayout.LayoutParams(MATCH_PARENT, 0, Gravity.BOTTOM))
        buildBusy()
        root.addView(busy, MATCH_PARENT, MATCH_PARENT)
        buildHome()
        root.addView(home, MATCH_PARENT, MATCH_PARENT)
        buildSettings()
        root.addView(settingsScreen, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
    }

    private fun detach(view: View) {
        (view.parent as? android.view.ViewGroup)?.removeView(view)
    }

    private fun fillTopBar() {
        topBar.removeAllViews()
        listOf(exportButton, timeLabel, menuButton).forEach { detach(it) }
        topBar.addSpaced(exportButton)
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topBar.addView(timeLabel)
        topBar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        topBar.addSpaced(menuButton)
    }

    private fun fillToolRow() {
        toolRow.removeAllViews()
        for ((item, _) in toolItems) {
            detach(item)
            toolRow.addView(item, LinearLayout.LayoutParams(dp(54), WRAP_CONTENT))
        }
    }

    private fun fillQuickBox() {
        quickBox.removeAllViews()
        listOf(cameraButton, audioButton, curveButton, layerButton, sizeButton).forEachIndexed { i, b ->
            detach(b)
            quickBox.addView(b, LinearLayout.LayoutParams(dp(36), dp(36)).apply { if (i > 0) leftMargin = dp(6) })
        }
    }

    /** The wide layout lies the phone on its side: tools on the left, settings on the right, timeline below. */
    private fun applyMode(wide: Boolean) {
        hideBars(wide)
        requestedOrientation = if (wide) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        if (wide == landscape) return
        landscape = wide
        listOf(topBar, stage, underRow, pickBarView, timeline, timelineHolder, panelScroll, toolbar).forEach { detach(it) }
        if (::bottomArea.isInitialized) detach(bottomArea)
        detach(uiColumn)
        wideRoot?.let { detach(it) }
        if (!wide) {
            fillTopBar()
            fillToolRow()
            fillQuickBox()
            quickStrip.visibility = View.VISIBLE
            detach(timeLabel)
            fillTopBar()
            uiColumn.addView(topBar)
            uiColumn.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, previewHeight()))
            uiColumn.addView(underRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                setMargins(dp(10), dp(2), dp(10), dp(4))
            })
            uiColumn.addView(pickBarView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            if (timeline.parent == null) timelineHolder.addView(timeline, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            uiColumn.addView(timelineHolder, MATCH_PARENT, idleTimelineHeight())
            uiColumn.addView(bottomArea, MATCH_PARENT, dp(120))
            refreshDock()
            uiRoot.addView(uiColumn, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
            stage.post { updatePreview() }
            return
        }
        // Every tool is on the left, two to a row; the panels open over the same side
        fun leftRail(): View {
            val list = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), dp(6), dp(4), dp(6))
            }
            fun single(view: View) {
                detach(view)
                list.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
            }
            single(menuButton)
            single(exportButton)
            toolItems.map { it.first }.chunked(2).forEach { pair ->
                val row = LinearLayout(this)
                pair.forEachIndexed { index, item ->
                    detach(item)
                    row.addView(item, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (index > 0) marginStart = dp(4) })
                }
                if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(4) })
                list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
            }
            return ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                background = rounded(0xFF110E18.toInt(), 18).apply { setStroke(dp(1), 0x2E8E5CFF) }
                addView(list)
            }
        }
        topBar.removeAllViews()
        // The time sits on the video, the menu and export buttons head the two columns
        detach(timeLabel)
        stage.addView(timeLabel, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.LEFT).apply {
            setMargins(dp(8), dp(6), 0, 0)
        })
        val centre = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        centre.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        centre.addView(underRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(6), dp(2), dp(6), dp(2)) })
        centre.addView(pickBarView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val middle = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        middle.addView(leftRail(), LinearLayout.LayoutParams(dp(132), MATCH_PARENT).apply { setMargins(dp(4), dp(4), dp(2), dp(2)) })
        middle.addView(centre, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(0, 0, dp(4), 0) })
        val whole = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        whole.addView(middle, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        whole.addView(timeline, MATCH_PARENT, idleTimelineHeight())
        wideRoot = whole
        uiRoot.addView(whole, 0, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        // Panels float over the left side, above the timeline, so the video does not jump when one opens
        uiRoot.addView(panelScroll, 1, FrameLayout.LayoutParams(dp(260), WRAP_CONTENT, Gravity.TOP or Gravity.LEFT).apply {
            setMargins(dp(4), dp(4), 0, dp(WIDE_TIMELINE + 6))
        })
        // The keyframe, curve, layer and frame size buttons sit in the control row
        listOf(keyButton, audioButton, curveButton).forEach {
            detach(it)
            underLeft.addView(it, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        }
        listOf(cameraButton, layerButton, sizeButton).forEach {
            detach(it)
            underRight.addView(it, LinearLayout.LayoutParams(dp(36), dp(36)).apply { leftMargin = dp(5) })
        }
        quickStrip.visibility = View.GONE
        stage.post { updatePreview() }
    }

    /** A small arrow at the right edge above the control row; it opens a box with keyframe, layer and frame size. */
    private fun buildQuickTools(root: FrameLayout, column: LinearLayout, under: View) {
        quickBox = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(0xEE140D1F.toInt(), 16).apply { setStroke(dp(1), 0x44C9A6FF) }
            setPadding(dp(6), dp(6), dp(6), dp(6))
            visibility = View.GONE
        }
        fun add(button: View, first: Boolean = false) = quickBox.addView(
            button, LinearLayout.LayoutParams(dp(36), dp(36)).apply { if (!first) leftMargin = dp(6) }
        )
        curveButton = roundButton(R.drawable.ic_curve, closes = false) { curvePanel() }
        audioButton = roundButton(R.drawable.ic_extract_audio, closes = false) { videoToSound() }
        cameraButton = roundButton(R.drawable.ic_camera, closes = false) { setQuick(false); closePanel(); cameraPanel() }
            .apply { contentDescription = "دوربین" }
        layerButton = roundButton(R.drawable.ic_layer) { setQuick(false); chooseLayer() }
        sizeButton = roundButton(R.drawable.ic_resize) { setQuick(false); aspectPanel() }
        fillQuickBox()

        quickArrow = ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(0xEE2A1F3D.toInt())
                val r = dp(14).toFloat()
                cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
                setStroke(dp(1), 0x44C9A6FF)
            }
            setPadding(dp(2), dp(8), dp(2), dp(8))
            setOnClickListener { setQuick(!quickOpen) }
        }

        val strip = LinearLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        strip.addView(quickBox, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(4) })
        strip.addView(quickArrow, LinearLayout.LayoutParams(dp(22), dp(40)))
        val params = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.RIGHT)
        quickStrip = strip
        // Stay just above the control row, wherever the panels push it
        under.addOnLayoutChangeListener { _, _, top, _, _, _, _, _, _ ->
            strip.post {
                val margin = column.height - top + dp(8)
                if (params.bottomMargin != margin) {
                    params.bottomMargin = margin
                    strip.layoutParams = params
                }
            }
        }
    }

    private fun setQuick(open: Boolean) {
        quickOpen = open
        quickBox.visibility = if (open) View.VISIBLE else View.GONE
        quickArrow.animate().rotation(if (open) 180f else 0f).setDuration(150).start()
    }

    /** The first screen: three big white buttons on top, and the list of projects under them. */
    private fun buildHome() {
        home = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
        }
        // The background: a galaxy turning slowly in three dimensions
        home.addView(GalaxyView(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            fitsSystemWindows = true
            setPadding(dp(16), dp(18), dp(16), dp(10))
        }
        column.addView(roundButton(R.drawable.ic_settings, closes = false) { openSettings() },
            LinearLayout.LayoutParams(dp(44), dp(44)).apply { bottomMargin = dp(6) })
        column.addView(TextView(this).apply {
            text = "Creative"
            setTextColor(Color.WHITE)
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            gravity = Gravity.CENTER
            setShadowLayer(dp(14).toFloat(), 0f, 0f, 0xAA8E5CFF.toInt())
            setPadding(0, dp(4), 0, dp(14))
        })
        val soon = { toast("این بخش به زودی اضافه می‌شود") }
        // Top: a wide video button (two buttons wide) and the photo button beside it
        val top = LinearLayout(this)
        val video = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(18), 0)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF8E5CFF.toInt(), 0xFFFF3B5C.toInt()))
                .apply {
                    cornerRadius = dp(26).toFloat()
                    setStroke(dp(1), 0x66FFFFFF)
                }
            elevation = dp(8).toFloat()
            setOnClickListener { startProject() }
            pressFeedback()
        }
        video.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_play)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33FFFFFF) }
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }, LinearLayout.LayoutParams(dp(58), dp(58)))
        val videoText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        videoText.addView(TextView(this).apply {
            text = "ساخت ویدیو"
            setTextColor(Color.WHITE)
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
        })
        videoText.addView(TextView(this).apply {
            text = "پروژه‌ی تازه را شروع کن"
            setTextColor(0xCCFFFFFF.toInt())
            textSize = 12f
        })
        video.addView(videoText, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(14) })
        top.addView(video, LinearLayout.LayoutParams(0, dp(104), 2f).apply { marginEnd = dp(8) })
        fun tile(
            title: String, icon: Int, height: Int, titleSize: Float, row: LinearLayout, weight: Float,
            note: String = "به زودی", action: () -> Unit
        ): TextView {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF261241.toInt(), 0xFF0C0814.toInt()))
                    .apply {
                        cornerRadius = dp(22).toFloat()
                        setStroke(dp(1), 0x668E5CFF)
                    }
                setOnClickListener { action() }
                pressFeedback()
            }
            val disc = if (height > 90) 56 else 40
            box.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(Color.WHITE)
                setPadding(dp(disc / 4), dp(disc / 4), dp(disc / 4), dp(disc / 4))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(0x338E5CFF)
                    setStroke(dp(1), 0x88FF3B5C.toInt())
                }
            }, LinearLayout.LayoutParams(dp(disc), dp(disc)))
            box.addView(TextView(this).apply {
                text = title
                setTextColor(Color.WHITE)
                textSize = titleSize
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, dp(4), 0, 0)
            })
            val noteView = TextView(this).apply {
                text = note
                setTextColor(if (note == "به زودی") 0xFFFF6B88.toInt() else 0xFFC9A6FF.toInt())
                textSize = if (height > 90) 11f else 9f
                gravity = Gravity.CENTER
            }
            box.addView(noteView)
            row.addView(box, LinearLayout.LayoutParams(0, dp(height), weight).apply { setMargins(dp(3), 0, dp(3), 0) })
            return noteView
        }
        tile("عکس", R.drawable.ic_layer, 104, 17f, top, 1f, "") { photoGallery.open { photoEdit(it.first()) } }
        column.addView(top)
        // Under them: four smaller options in a row
        val small = LinearLayout(this)
        tile("ویدیو افقی", R.drawable.ic_resize, 76, 11f, small, 1f, "") { startProject(true) }
        tile("سی‌جی‌آی", R.drawable.ic_cgi_cube, 76, 11f, small, 1f, "") {
            startActivity(android.content.Intent(this, CgiActivity::class.java))
        }
        column.addView(small, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        column.addView(assistantHomeCard(this), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12) })
        column.addView(TextView(this).apply {
            text = "پروژه‌های من"
            setTextColor(0xFFC9B2FF.toInt())
            typeface = Typeface.DEFAULT_BOLD
            textSize = 16f
            setPadding(dp(4), dp(22), dp(4), dp(8))
        })
        homeList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homeSort = getSharedPreferences("home", MODE_PRIVATE).getInt("sort", 0)
        column.addView(ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(homeList)
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        home.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private val aiHandle: (String) -> String? = { aiRun(it) }

    override fun onResume() {
        super.onResume()
        AiBridge.control = aiHandle
    }

    override fun onPause() {
        super.onPause()
        if (AiBridge.control === aiHandle) AiBridge.control = null
    }

    /** What the assistant can do in the video editor. */
    private fun aiRun(q: String): String? {
        if (home.visibility == View.VISIBLE) return null
        val n = Lang.normalize(q)
        fun needVideo(): String? = if (project.clips.isEmpty()) "اول یک ویدیو اضافه کن، بعد این کار را انجام می‌دهم." else null
        when {
            Lang.has(q, "برگرد", "برگردون", "لغو کن", "undo") -> { undo(); return "یک مرحله برگشتم." }
            Lang.has(q, "خروجی") -> { needVideo()?.let { return it }; export(); return "صفحه‌ی خروجی را باز کردم؛ کیفیت را انتخاب کن." }
            Lang.has(q, "پخش کن", "پلی کن", "پخش بزن") -> { needVideo()?.let { return it }; togglePlay(); return "پخش را زدم." }
            Lang.has(q, "برش بزن", "برش بده", "ببرش", "برش کن", "تکه کن") -> { needVideo()?.let { return it }; split(); return "در جای خط سفید برش زدم." }
            Lang.has(q, "تشخیص ضرب") -> {
                val sound = (selected?.let { project.find(it) } as? Sound) ?: project.sounds.firstOrNull() ?: return "اول یک آهنگ اضافه کن."
                detectBeats(sound.id); return "ضرب آهنگ را تحلیل می‌کنم."
            }
            Lang.has(q, "ضبط صدا", "ضبط کن", "صدا ضبط") -> {
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) voiceTools.recordDialog()
                else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                return "ضبط صدا را باز کردم."
            }
            Lang.has(q, "گوینده", "بخون", "صدای هوش") -> { needVideo()?.let { return it }; voiceTools.speakDialog(); return "گوینده را باز کردم؛ متن را بنویس و صدا را انتخاب کن." }
            Lang.has(q, "سرعت") -> {
                needVideo()?.let { return it }
                val v = AiBridge.number(q) ?: when {
                    Lang.has(q, "سه برابر") -> 300
                    Lang.has(q, "دو برابر", "تند", "سریع") -> 200
                    Lang.has(q, "نصف", "آهسته", "کند", "اسلو") -> 50
                    else -> return "سرعت چند درصد باشد؟ مثلاً بگو «سرعت 150»."
                }
                editClip { it.copy(speed = (v / 100f).coerceIn(0.25f, 3f)) }
                return "سرعت کلیپ را روی ${v.coerceIn(25, 300)} درصد گذاشتم."
            }
            Lang.has(q, "تنظیم رنگ") -> { needVideo()?.let { return it }; adjustPanel(); return "تنظیم رنگ را باز کردم." }
            Lang.has(q, "آهنگ") && Lang.has(q, "اضافه", "بذار", "بزار") -> { needVideo()?.let { return it }; musicPicker.launch(arrayOf("audio/*")); return "فهرست آهنگ‌ها را باز کردم." }
            Lang.has(q, "لایه") -> { needVideo()?.let { return it }; layerPanel(); return "لایه‌ها را باز کردم." }
            Lang.has(q, "افکت") || FX_NAMES.indices.any { n.contains(Lang.normalize(FX_NAMES[it])) && Lang.has(q, "بذار", "بزار", "بزن", "اضافه", "اعمال", "بگذار") } -> {
                needVideo()?.let { return it }
                val hit = FX_NAMES.indices.filter { n.contains(Lang.normalize(FX_NAMES[it])) || (FX_ALIASES[it]?.split(" ")?.let { a -> a.size > 1 && n.contains(a.joinToString(" ")) } == true) }
                    .maxByOrNull { FX_NAMES[it].length }
                    ?: return "کدام افکت؟ مثلاً بگو «افکت درخشش بذار» یا «افکت گلیچ بذار»."
                addFx(hit)
                return "افکت «${FX_NAMES[hit]}» را روی بخش فعلی گذاشتم؛ شدتش را در پنل تنظیم کن."
            }
            Lang.has(q, "متن", "بنویس") -> {
                needVideo()?.let { return it }
                val t = AiBridge.textToWrite(q) ?: return "چه متنی بنویسم؟ مثلاً بگو «متن سلام بنویس»."
                remember()
                val (at, end) = newSpan()
                val layer = withFollow(TextLayer(t, newId(), at, end, y = 0.82f - (project.texts.size % 6) * 0.12f)) as TextLayer
                project = project.add(layer)
                timeline.project = project
                Store.save(this, project)
                select(layer.id)
                return "متن «$t» را روی ویدیو گذاشتم؛ برای استایل و فونت روی «✎ ویرایش متن» بزن."
            }
        }
        return null
    }

    private fun firstFrame(project: Project): Bitmap? {
        val clip = project.clips.firstOrNull() ?: return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(this, clip.uri)
            Media.frame(retriever, clip.startMs, 160, 120)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Fills the list under the big buttons with every saved project, finished or not. */
    private fun refreshHome() {
        thread {
            val rows = Store.list(this).map { info ->
                val saved = Store.loadById(this, info.id)
                val key = "${info.id}@${info.modified}"
                if (!homeThumbs.containsKey(key)) firstFrame(saved)?.let { homeThumbs[key] = it }
                Triple(info, saved, homeThumbs[key])
            }
            runOnUiThread {
                homeRows = rows
                fillHome(rows)
            }
        }
    }

    private fun fillHome(rows: List<Triple<ProjectInfo, Project, Bitmap?>>) {
        homeList.removeAllViews()
        if (rows.isEmpty()) {
            homeList.addView(TextView(this).apply {
                text = "هنوز پروژه‌ای نداری"
                setTextColor(0xFF9D93B5.toInt())
                gravity = Gravity.CENTER
                setPadding(0, dp(30), 0, 0)
            })
            return
        }
        val format = java.text.SimpleDateFormat("MM/dd  HH:mm", java.util.Locale.US)
        val categories = rows.map { it.first.category }.filter { it.isNotEmpty() }.distinct().sorted()
        if (homeCategory != null && homeCategory !in categories) homeCategory = null
        homeList.addView(homeHeader(categories))
        val shown = rows.filter { homeCategory == null || it.first.category == homeCategory }.let { list ->
            when (homeSort) {
                1 -> list.sortedBy { it.first.modified }
                2 -> list.sortedBy { it.first.name }
                3 -> list.sortedByDescending { it.second.lengthMs }
                else -> list.sortedByDescending { it.first.modified }
            }
        }
        for ((info, saved, thumb) in shown) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(SURFACE, 18).apply { setStroke(dp(1), 0x33C9A6FF) }
                setPadding(dp(10), dp(10), dp(6), dp(10))
                setOnClickListener { openProject(info.id) }
            }
            val picture = FrameLayout(this).apply {
                background = rounded(0xFF2A1F3D.toInt(), 12)
                clipToOutline = true
            }
            picture.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                thumb?.let { setImageBitmap(it) }
            }, MATCH_PARENT, MATCH_PARENT)
            if (saved.clips.isNotEmpty()) picture.addView(TextView(this).apply {
                text = clock(saved.lengthMs)
                setTextColor(Color.WHITE)
                textSize = 10f
                background = rounded(0xAA000000.toInt(), 8)
                setPadding(dp(5), dp(1), dp(5), dp(1))
            }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.LEFT).apply { setMargins(dp(4), 0, 0, dp(4)) })
            row.addView(picture, LinearLayout.LayoutParams(dp(88), dp(62)))
            val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            text.addView(TextView(this).apply {
                this.text = info.name
                setTextColor(Color.WHITE)
                textSize = 16f
            })
            text.addView(TextView(this).apply {
                val date = format.format(java.util.Date(info.modified))
                val tag = if (info.category.isEmpty()) "" else "  ·  ${info.category}"
                this.text = if (saved.clips.isEmpty()) "خالی  ·  $date$tag" else "${saved.clips.size} تکه  ·  $date$tag"
                setTextColor(0xFF9D93B5.toInt())
                textSize = 12f
            })
            row.addView(text, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
            val more = TextView(this).apply {
                this.text = "⋮"
                setTextColor(Color.WHITE)
                textSize = 24f
                gravity = Gravity.CENTER
                setOnClickListener { view ->
                    PopupMenu(this@MainActivity, view).apply {
                        menu.add("ویرایش")
                        menu.add("ویرایش افقی")
                        menu.add("دسته‌بندی")
                        menu.add("حذف")
                        setOnMenuItemClickListener { choice ->
                            when (choice.title.toString()) {
                                "ویرایش" -> openProject(info.id)
                "ویرایش افقی" -> openProject(info.id, true)
                                "دسته‌بندی" -> chooseCategory(info)
                                else -> confirmDelete(info)
                            }
                            true
                        }
                        show()
                    }
                }
            }
            row.addView(more, LinearLayout.LayoutParams(dp(44), dp(44)))
            homeList.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(8)) })
        }
    }

    /** Sort button and the categories to filter by, above the list of projects. */
    /** The door to the CGI studio, shown on the home screen whether or not there are projects. */
    private fun cgiButton(): ImageView = ImageView(this).apply {
        setImageResource(R.drawable.ic_cgi_cube)
        setColorFilter(0xFFC9A6FF.toInt())
        setPadding(dp(8), dp(6), dp(8), dp(6))
        contentDescription = "استودیو سه‌بعدی"
        tooltipText = "استودیو سه‌بعدی"
        background = rounded(SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
        setOnClickListener { startActivity(android.content.Intent(this@MainActivity, CgiActivity::class.java)) }
    }

    private fun homeHeader(categories: List<String>): View {
        val sorts = listOf("جدیدترین", "قدیمی‌ترین", "نام", "طولانی‌ترین")
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }
        header.addView(TextView(this).apply {
            text = "↕ ${sorts[homeSort]}"
            setTextColor(Color.WHITE)
            textSize = 13f
            background = rounded(SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { view ->
                PopupMenu(this@MainActivity, view).apply {
                    sorts.forEachIndexed { i, name -> menu.add(0, i, i, name) }
                    setOnMenuItemClickListener { choice ->
                        homeSort = choice.itemId
                        getSharedPreferences("home", MODE_PRIVATE).edit().putInt("sort", homeSort).apply()
                        fillHome(homeRows)
                        true
                    }
                    show()
                }
            }
        })
        if (categories.isNotEmpty()) {
            val chips = LinearLayout(this)
            fun chip(name: String, value: String?) = chips.addView(TextView(this).apply {
                text = name
                textSize = 13f
                val on = homeCategory == value
                setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
                background = rounded(if (on) 0xFF5B3BA8.toInt() else SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    homeCategory = value
                    fillHome(homeRows)
                }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
            chip("همه", null)
            categories.forEach { chip(it, it) }
            header.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(chips)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        header.addView(cgiButton(), LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginStart = dp(8) })
        return header
    }

    private fun chooseCategory(info: ProjectInfo) {
        val existing = homeRows.map { it.first.category }.filter { it.isNotEmpty() }.distinct().sorted()
        val options = existing + listOf("دسته‌ی جدید…", "بدون دسته")
        AlertDialog.Builder(this)
            .setTitle("دسته‌بندی «${info.name}»")
            .setItems(options.toTypedArray()) { _, i ->
                when {
                    i < existing.size -> setCategory(info, existing[i])
                    i == existing.size -> newCategory(info)
                    else -> setCategory(info, "")
                }
            }
            .show()
    }

    private fun newCategory(info: ProjectInfo) {
        val input = EditText(this).apply {
            hint = "نام دسته"
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("دسته‌ی جدید")
            .setView(input)
            .setPositiveButton("تأیید") { _, _ ->
                input.text.toString().trim().takeIf { it.isNotEmpty() }?.let { setCategory(info, it) }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun setCategory(info: ProjectInfo, category: String) {
        Store.setCategory(this, info.id, category)
        refreshHome()
    }

    private fun confirmDelete(info: ProjectInfo) {
        AlertDialog.Builder(this)
            .setTitle("«${info.name}» حذف شود؟")
            .setPositiveButton("حذف") { _, _ ->
                Store.delete(this, info.id)
                cleanUpMedia()
                refreshHome()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun startProject(wide: Boolean = false) {
        Store.create(this)
        project = Project()
        positionMs = 0
        nextWide = wide
        openEditor()
    }

    private fun openProject(id: String, wide: Boolean = false) {
        Store.open(this, id)
        project = Store.loadById(this, id)
        positionMs = Store.loadPosition(this).coerceIn(0, project.lengthMs)
        nextWide = wide
        openEditor()
    }

    private fun openEditor() {
        applyMode(nextWide)
        applyUiSizes()
        history.clear()
        future.clear()
        selected = null
        timeline.selected = null
        editingId = null
        home.visibility = View.GONE
        refresh()
        seek(positionMs)
    }

    /** Back to the menu. A project that never got a video is dropped from the list. */
    private fun goHome() {
        pause()
        if (pickMode != 0) exitPick()
        if (effectsSheet.visibility == View.VISIBLE) closeEffects()
        closePanel()
        if (project.clips.isEmpty()) Store.currentId(this)?.let { Store.delete(this, it) }
        else {
            Store.save(this, project)
            Store.savePosition(this, positionMs)
        }
        Store.close(this)
        project = Project()
        positionMs = 0
        applyMode(false)
        refresh()
        home.visibility = View.VISIBLE
        refreshHome()
    }

    private fun buildStage() {
        stage = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            setPadding(0, dp(2), 0, dp(2))
        }
        // Only the frame is seen: whatever the picture spills over it is clipped
        screen = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BOUNDS
        }
        mover = SkewFrame(this)
        texture = TextureView(this)
        mover.addView(texture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        photoView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = View.GONE
        }
        mover.addView(photoView, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        fxLayer = FxLayer(this)
        mover.addView(fxLayer, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        maskFxView = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY; visibility = View.GONE }
        mover.addView(maskFxView, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        maskEdit = MaskEditView(this).apply { visibility = View.GONE; onMove = ::maskMoved; onScale = ::maskScaled }
        mover.addView(maskEdit, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        // The video and the old picture of a cut move together inside this group
        videoGroup = FrameLayout(this)
        videoGroup.addView(mover, MATCH_PARENT, MATCH_PARENT)
        swipeView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = View.GONE
        }
        videoGroup.addView(swipeView, MATCH_PARENT, MATCH_PARENT)
        // A black or white sheet for the cuts that dip to a colour
        cover = View(this).apply { visibility = View.GONE }
        videoGroup.addView(cover, MATCH_PARENT, MATCH_PARENT)
        maskFrame = MaskFrame(this)
        maskFrame.addView(videoGroup, MATCH_PARENT, MATCH_PARENT)
        // Everything the viewer sees lives in the scene; the virtual camera moves the scene
        scene = FrameLayout(this)
        screen.addView(scene, MATCH_PARENT, MATCH_PARENT)
        scene.addView(maskFrame, MATCH_PARENT, MATCH_PARENT)
        maskImage = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            visibility = View.GONE
        }
        scene.addView(maskImage, MATCH_PARENT, MATCH_PARENT)
        vignette = VignetteView(this)
        scene.addView(vignette, MATCH_PARENT, MATCH_PARENT)
        layers = FrameLayout(this)
        scene.addView(layers, MATCH_PARENT, MATCH_PARENT)
        stage.addView(screen, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))

        editChip = button("", primary = true) {
            when (val item = selected?.let { project.find(it) }) {
                is TextLayer -> textPanel(item.id)
                is Fx -> fxPanel(item.id)
                else -> {}
            }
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
        pick = PickView(this) { onPickChanged() }
        pick.visibility = View.GONE
        stage.addView(pick, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) stage.post { updatePreview() }
        }
    }

    private fun chooseLayer() {
        if (currentIndex() == null) return
        AlertDialog.Builder(this)
            .setTitle("چه چیزی روی ویدیو بیاید؟")
            .setItems(arrayOf("عکس", "ویدیو")) { _, choice ->
                if (choice == 0) photoLayerPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
                else videoLayerPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            }
            .show()
    }

    private fun galleryPermissions(): Array<String> =
        if (android.os.Build.VERSION.SDK_INT >= 33) arrayOf(
            android.Manifest.permission.READ_MEDIA_IMAGES, android.Manifest.permission.READ_MEDIA_VIDEO
        ) else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)

    private fun openGallery() {
        val allowed = galleryPermissions().all {
            checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (allowed) showGallery() else galleryPermission.launch(galleryPermissions())
    }

    private class GalleryItem(val uri: Uri, val video: Boolean, val added: Long, val durationMs: Long)

    /** The gallery of the app: every video and picture of the phone, tap several and add them together. */
    private fun showGallery() {
        val dialog = android.app.Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val items = ArrayList<GalleryItem>()
        val shown = ArrayList<GalleryItem>()
        val chosen = ArrayList<GalleryItem>()
        var filter = 0
        val thumbs = android.util.LruCache<Uri, Bitmap>(160)
        val loader = Executors.newFixedThreadPool(2)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(INK)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val head = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        head.addView(TextView(this).apply {
            text = "گالری"
            textSize = 18f
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(button("بستن ✕") { dialog.dismiss() })
        root.addView(head)
        val grid = android.widget.GridView(this).apply {
            numColumns = 3
            horizontalSpacing = dp(3)
            verticalSpacing = dp(3)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
        }
        val confirm = button("افزودن", primary = true) {
            val list = chosen.toList()
            dialog.dismiss()
            list.forEach { if (it.video) addVideo(it.uri) else addMainPhoto(it.uri) }
        } as TextView
        fun updateConfirm() {
            IconLabels.show(confirm, R.drawable.ic_check, "افزودن", Color.WHITE, after = if (chosen.isEmpty()) "" else " ${chosen.size}")
            confirm.alpha = if (chosen.isEmpty()) 0.4f else 1f
            confirm.isEnabled = chosen.isNotEmpty()
        }
        val side = resources.displayMetrics.widthPixels / 3
        val adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = shown.size
            override fun getItem(i: Int) = shown[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: android.view.ViewGroup): View {
                val item = shown[i]
                val cell = (old as? FrameLayout) ?: FrameLayout(this@MainActivity).apply {
                    addView(ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(SURFACE) },
                        FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                    addView(TextView(context).apply {
                        setTextColor(Color.WHITE); textSize = 11f
                        setPadding(dp(5), dp(1), dp(5), dp(1))
                        background = rounded(0x99000000.toInt(), 8)
                    }, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.LEFT).apply { setMargins(dp(4), 0, 0, dp(4)) })
                    addView(TextView(context).apply {
                        setTextColor(Color.WHITE); textSize = 12f; gravity = Gravity.CENTER
                    }, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.RIGHT).apply { setMargins(0, dp(4), dp(4), 0) })
                    layoutParams = android.widget.AbsListView.LayoutParams(side, side)
                }
                val image = cell.getChildAt(0) as ImageView
                val length = cell.getChildAt(1) as TextView
                val mark = cell.getChildAt(2) as TextView
                image.tag = item.uri
                val cached = thumbs.get(item.uri)
                if (cached != null) image.setImageBitmap(cached) else {
                    image.setImageDrawable(null)
                    loader.execute {
                        val bitmap = runCatching {
                            contentResolver.loadThumbnail(item.uri, android.util.Size(240, 240), null)
                        }.getOrNull()
                        if (bitmap != null) {
                            thumbs.put(item.uri, bitmap)
                            runOnUiThread { if (image.tag == item.uri) image.setImageBitmap(bitmap) }
                        }
                    }
                }
                length.visibility = if (item.video) View.VISIBLE else View.GONE
                length.text = "%d:%02d".format(item.durationMs / 60000, item.durationMs / 1000 % 60)
                val order = chosen.indexOf(item)
                mark.text = if (order >= 0) (order + 1).toString() else ""
                mark.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (order >= 0) setColor(VIOLET) else { setColor(0x55000000); setStroke(dp(2), Color.WHITE) }
                }
                return cell
            }
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, i, _ ->
            val item = shown[i]
            if (!chosen.remove(item)) chosen.add(item)
            adapter.notifyDataSetChanged()
            updateConfirm()
        }
        fun apply() {
            shown.clear()
            shown.addAll(items.filter { filter == 0 || (filter == 1 && it.video) || (filter == 2 && !it.video) })
            adapter.notifyDataSetChanged()
        }
        val chips = LinearLayout(this).apply { setPadding(dp(8), 0, dp(8), dp(4)) }
        fun showChips() {
            chips.removeAllViews()
            listOf("همه", "ویدیو", "عکس").forEachIndexed { i, name ->
                chips.addView(TextView(this).apply {
                    text = name
                    textSize = 13f
                    val on = filter == i
                    setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
                    background = rounded(if (on) 0xFF5B3BA8.toInt() else SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    setOnClickListener { filter = i; showChips(); apply() }
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
            }
        }
        showChips()
        root.addView(chips)
        root.addView(grid, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(confirm, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { setMargins(dp(12), dp(6), dp(12), dp(10)) })
        updateConfirm()
        dialog.setContentView(root)
        dialog.setOnDismissListener { loader.shutdownNow() }
        dialog.show()
        thread {
            val found = ArrayList<GalleryItem>()
            fun read(collection: Uri, video: Boolean) {
                val columns = if (video) arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED, MediaStore.Video.VideoColumns.DURATION)
                else arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED)
                runCatching {
                    contentResolver.query(collection, columns, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { c ->
                        var n = 0
                        while (c.moveToNext() && n++ < 500) {
                            found.add(
                                GalleryItem(
                                    android.content.ContentUris.withAppendedId(collection, c.getLong(0)), video,
                                    c.getLong(1), if (video) c.getLong(2) else 0L
                                )
                            )
                        }
                    }
                }
            }
            read(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
            read(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            found.sortByDescending { it.added }
            runOnUiThread { items.addAll(found); apply() }
        }
    }

    /** A small menu that opens right above a button of the tool row. */
    private fun showToolMenu(anchor: View, entries: List<Triple<Int, String, () -> Unit>>) {
        lateinit var window: PopupWindow
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = rounded(0xFF1C1428.toInt(), 18).apply { setStroke(dp(1), 0x558E5CFF) }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        entries.forEach { (icon, name, action) ->
            list.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(16), dp(10))
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(icon)
                    setColorFilter(ACCENT)
                }, LinearLayout.LayoutParams(dp(22), dp(22)))
                addView(TextView(this@MainActivity).apply {
                    text = name
                    textSize = 14f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
                setOnClickListener {
                    window.dismiss()
                    action()
                }
            }, LinearLayout.LayoutParams(dp(170), WRAP_CONTENT))
        }
        window = PopupWindow(list, WRAP_CONTENT, WRAP_CONTENT, true).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
            elevation = dp(8).toFloat()
        }
        list.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        window.showAsDropDown(anchor, -(list.measuredWidth - anchor.width) / 2, -(anchor.height + list.measuredHeight + dp(8)))
    }

    private fun buildToolbar(): View {
        val row = LinearLayout(this).apply { setPadding(dp(8), dp(6), dp(8), dp(8)) }
        toolRow = row
        toolItems.clear()
        // A flat tool: the icon with its name under it, no box around it. In the wide layout the
        // ones marked right go to the settings column on the right.
        fun tool(icon: Int, label: String, right: Boolean = false, action: () -> Unit) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setOnClickListener {
                    pause()
                    if (pickMode != 0) exitPick()
                    closePanel()
                    action()
                }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(0xFFC9A6FF.toInt())
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = rounded(0x228E5CFF, 14).apply { setStroke(dp(1), 0x448E5CFF) }
            }, dp(38), dp(38))
            item.addView(TextView(this).apply {
                text = label
                textSize = 10f
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(0xFFB9B3C9.toInt())
                setPadding(0, dp(3), 0, 0)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            toolItems.add(item to right)
        }
        tool(R.drawable.ic_add, "افزودن") { openGallery() }
        tool(R.drawable.ic_effect, "افکت") { openEffects() }
        tool(R.drawable.ic_cut, "برش") { split() }
        tool(R.drawable.ic_delete, "حذف") { delete() }
        tool(R.drawable.ic_copy, "کپی") { copyItem() }
        tool(R.drawable.ic_layers, "لایه") { layerPanel() }
        tool(R.drawable.ic_swap, "انتقال") { moveVideoLane() }
        tool(R.drawable.ic_text, "متن") { if (currentIndex() != null) textDialog(null) }
        tool(R.drawable.ic_shapes, "شکل") { if (currentIndex() != null) voiceTools.shapeDialog { addShape(it) } }
        tool(R.drawable.ic_mic, "ضبط") {
            if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) voiceTools.recordDialog()
            else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
        }
        tool(R.drawable.ic_voice, "گوینده") { if (currentIndex() != null) voiceTools.speakDialog() }
        tool(R.drawable.ic_music, "آهنگ") { if (currentIndex() != null) musicPicker.launch(arrayOf("audio/*")) }
        tool(R.drawable.ic_volume, "صدا", true) { volumePanel() }
        tool(R.drawable.ic_speed, "سرعت", true) { speedPanel() }
        // Two buttons that open a small menu above the row
        fun menuTool(icon: Int, label: String, right: Boolean, entries: List<Triple<Int, String, () -> Unit>>) {
            val position = toolItems.size
            tool(icon, label, right) { showToolMenu(toolItems[position].first, entries) }
        }
        menuTool(R.drawable.ic_cutout, "حذف زمینه", true, listOf(
            Triple(R.drawable.ic_chroma, "حذف رنگ") { chromaPanel() },
            Triple(R.drawable.ic_cutout, "حذف بک‌گراند") { cutoutTool() }
        ))
        tool(R.drawable.ic_adjust, "تنظیم رنگ", true) { adjustPanel() }
        tool(R.drawable.ic_track, "افکت ردیابی", true) { maskPanel() }
        menuTool(R.drawable.ic_expand, "بیشتر", true, listOf(
            Triple(R.drawable.ic_freeze, "فریز") { freezeFrame() },
            Triple(R.drawable.ic_rotate, "چرخش") { editClip { it.copy(rotation = (it.rotation + 90) % 360) } },
            Triple(R.drawable.ic_reset, "اندازه اول") { editClip { it.copy(keyframes = emptyList(), base = Keyframe(0)) } },
            Triple(R.drawable.ic_follow, "تعقیب سوژه") { enterPick(1) }
        ))
        fillToolRow()
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            background = GradientDrawable().apply {
                setColor(0xFF120F1D.toInt())
                setStroke(dp(1), 0x2E8E5CFF)
                cornerRadii = floatArrayOf(dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), dp(22).toFloat(), 0f, 0f, 0f, 0f)
            }
            addView(row)
        }
    }

    private fun buildEffectsSheet() {
        effectsSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(12), dp(16), dp(16))
            background = rounded(0xFF140D1F.toInt(), 24).apply { setStroke(dp(1), 0x33C9A6FF) }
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
        var query = ""
        var refreshFx: () -> Unit = {}
        effectsSheet.addView(searchField("جستجوی افکت…") { query = it; refreshFx() },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        effectsSheet.addView(TextView(this).apply {
            text = "برای افزودن به علاقه‌مندی‌ها، روی افکت نگه دار"
            setTextColor(0xFF9D93B5.toInt())
            textSize = 11f
            setPadding(dp(2), dp(6), 0, 0)
        })
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val groups = listOf(
            "رنگ و نور" to listOf(FX_CINEMA, FX_GRAY, FX_VIGNETTE, FX_GLOW, FX_DRAMA),
            "فیلتر رنگ" to listOf(FX_SEPIA, FX_COLD, FX_WARM, FX_HOT),
            "زوم" to listOf(FX_ZOOM_IN, FX_ZOOM_OUT),
            "اختلال دیجیتال" to listOf(FX_DIGITAL, FX_TAPE),
            "انرژی و نور" to listOf(FX_RAYS, FX_EDGE, FX_IMPACT, FX_LINES),
            "لنز و حرکت" to listOf(FX_DOF, FX_MBLUR),
            "چیدمان" to listOf(FX_TILES),
            "نور و فلاش" to listOf(FX_LEAK, FX_STROBE, FX_BLINK),
            "لنز و ترند" to listOf(FX_FISHEYE, FX_KALEIDO, FX_RIPPLE, FX_SWIRL),
            "لبه و انیمه" to listOf(FX_NEON, FX_EDGEDET, FX_MANGA),
            "قدیمی" to listOf(FX_VHS, FX_GRAIN),
            "لرزش و حرکت" to listOf(FX_SHAKE, FX_QUAKE, FX_HAND, FX_HIT, FX_VELOCITY),
            "ذرات" to listOf(FX_LIGHT, FX_SMOKE, FX_LIGHTNING, FX_ENERGY, FX_FLOAT),
            "تاری" to listOf(FX_RADIAL, FX_DIRECTIONAL),
            "اعوجاج" to listOf(FX_GLITCH, FX_RGB, FX_DISPLACE, FX_MIRROR, FX_PIXEL)
        )
        fun category(title: String, kinds: List<Int>) {
            rows.addView(label(title))
            val favorites = favoriteFx()
            val row = LinearLayout(this)
            kinds.forEach { kind ->
                val card = Card(this, FX_NAMES[kind], Card.effect(kind)).apply {
                    chosen = kind in favorites
                    setOnClickListener { addFx(kind) }
                    setOnLongClickListener { toggleFavoriteFx(kind); refreshFx(); true }
                }
                row.addView(card, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            }
            rows.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        refreshFx = {
            rows.removeAllViews()
            val text = query.trim()
            val all = groups.flatMap { it.second }
            if (text.isEmpty()) {
                val favorites = favoriteFx()
                all.filter { it in favorites }.takeIf { it.isNotEmpty() }?.let { category("⭐ علاقه‌مندی‌ها", it) }
                groups.forEach { (title, kinds) -> category(title, kinds) }
            } else {
                val found = all.filter { FX_NAMES[it].contains(text) || FX_ALIASES[it]?.contains(text.lowercase()) == true }
                if (found.isEmpty()) rows.addView(label("افکتی با این اسم پیدا نشد")) else category("نتیجه", found)
            }
        }
        refreshFx()
        effectsSheet.addView(ScrollView(this).apply { addView(rows) }, MATCH_PARENT, MATCH_PARENT)
    }

    // ---------- Layers: name, colour, lock, hide, group ----------

    /** The chosen bars: all of the multiple choice, or else the one that is selected. */
    private fun targets(): List<Timed> {
        val ids = if (multi.isNotEmpty()) multi else setOfNotNull(selected?.takeIf { it != VIDEO })
        return ids.mapNotNull { project.find(it) }
    }

    private fun clearMulti() {
        multi = emptySet()
        timeline.multi = emptySet()
    }

    private fun editMeta(edit: (Meta) -> Meta) {
        var next = project
        for (item in targets()) next = next.replace(item.withMeta(edit(item.meta)))
        project = next
        timeline.project = project
        updatePreview()
    }

    private fun toggleMulti(id: Long) {
        multi = if (id in multi) multi - id else multi + id
        timeline.multi = multi
        selected = multi.lastOrNull()
        timeline.selected = selected
        if (layerPanelOpen) layerPanel(false)
    }

    private fun layerPanel(fresh: Boolean = true) {
        if (fresh) {
            pause()
            if (targets().isEmpty()) return toast("اول یک لایه را انتخاب کن")
            closePanel()
            remember()
        }
        layerPanelOpen = true
        openPanel(WRAP_CONTENT, 0.45f)
        val items = targets()
        val single = items.singleOrNull()
        panel.addView(label(when {
            multiMode -> "روی نوارها بزن تا اضافه یا کم شوند  (${items.size} انتخاب)"
            single != null -> "لایه‌ی انتخاب‌شده"
            else -> "${items.size} لایه انتخاب شده"
        }))
        fun line(vararg views: View) {
            val row = LinearLayout(this)
            views.forEachIndexed { i, view ->
                row.addView(view, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
            }
            panel.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        if (single != null) {
            panel.addView(
                searchField("نام لایه", single.meta.name) { name -> editMeta { it.copy(name = name) } },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            )
        }
        if (items.isNotEmpty()) {
            val colors = listOf(
                0, 0xFFE53935.toInt(), 0xFFFB8C00.toInt(), 0xFFFDD835.toInt(), 0xFF43A047.toInt(),
                0xFF00ACC1.toInt(), 0xFF1E88E5.toInt(), 0xFF8E24AA.toInt(), 0xFFD81B60.toInt()
            )
            val swatches = LinearLayout(this)
            colors.forEach { color ->
                swatches.addView(TextView(this).apply {
                    text = if (color == 0) "✕" else ""
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(if (color == 0) 0xFF2A1F3D.toInt() else color)
                        if (items.all { it.meta.color == color }) setStroke(dp(2), Color.WHITE)
                    }
                    setOnClickListener {
                        editMeta { it.copy(color = color) }
                        layerPanel(false)
                    }
                }, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) })
            }
            panel.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(swatches)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })

            val locked = items.all { it.meta.locked }
            val hidden = items.all { it.meta.hidden }
            line(
                iconButton(if (locked) R.drawable.ic_lock else R.drawable.ic_unlock, if (locked) "باز کردن قفل" else "قفل", locked) {
                    editMeta { it.copy(locked = !locked) }
                    layerPanel(false)
                },
                iconButton(if (hidden) R.drawable.ic_eye_off else R.drawable.ic_eye, if (hidden) "نمایش" else "مخفی", hidden) {
                    editMeta { it.copy(hidden = !hidden) }
                    layerPanel(false)
                }
            )
            line(
                button("🔗 گروه کردن") {
                    if (items.size < 2) return@button toast("برای گروه، اول چند لایه را با «انتخاب چندتایی» انتخاب کن")
                    val group = newId()
                    editMeta { it.copy(group = group) }
                    toast("گروه ساخته شد، با هم جابه‌جا می‌شوند")
                    layerPanel(false)
                },
                button("جدا کردن گروه") {
                    editMeta { it.copy(group = 0) }
                    layerPanel(false)
                }
            )
        }
        line(iconButton(R.drawable.ic_multi, "انتخاب چندتایی", multiMode) {
            multiMode = !multiMode
            timeline.multiMode = multiMode
            multi = if (multiMode) targets().map { it.id }.toSet() else emptySet()
            timeline.multi = multi
            layerPanel(false)
        })
        done()
    }

    /** Songs and videos have a player only while their bar is near the white line, and never more than ten. */
    private fun manageAudio() {
        val from = positionMs - 2000
        val to = positionMs + 10000
        fun near(item: Timed) = !item.meta.hidden && item.endMs > from && item.atMs < to
        fun distance(item: Timed) = if (positionMs in item.atMs until item.endMs) 0L
        else minOf(abs(item.atMs - positionMs), abs(item.endMs - positionMs))
        val candidates: List<Pair<Timed, Uri>> = project.sounds.filter { near(it) }.map { (it as Timed) to it.uri } +
            project.overlays.filter { it.isVideo && it.hasSound && near(it) }.map { (it as Timed) to it.uri }
        val wanted = candidates.sortedBy { distance(it.first) }.take(10).associate { it.first.id to it.second }
        audioPlayers.keys.filter { it !in wanted }.forEach { audioPlayers.remove(it)!!.release() }
        for ((id, uri) in wanted) {
            val audio = audioPlayers.getOrPut(id) {
                ExoPlayer.Builder(this).build().apply {
                    trackSelectionParameters = trackSelectionParameters.buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
                    setMediaItem(MediaItem.fromUri(uri))
                }
            }
            if (audio.playbackState == Player.STATE_IDLE) audio.prepare()
        }
    }

    private fun favoriteFx(): Set<Int> =
        getSharedPreferences("favorites", MODE_PRIVATE).getStringSet("fx", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    private fun toggleFavoriteFx(kind: Int) {
        val now = favoriteFx().toMutableSet()
        val added = now.add(kind)
        if (!added) now.remove(kind)
        getSharedPreferences("favorites", MODE_PRIVATE).edit().putStringSet("fx", now.map { it.toString() }.toSet()).apply()
        toast(if (added) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها برداشته شد")
    }

    /** A one-line box for typing a search; change gets the text every time it changes. */
    private fun searchField(hint: String, initial: String = "", change: (String) -> Unit) = EditText(this).apply {
        this.hint = hint
        setText(initial)
        setSingleLine()
        textSize = 14f
        setTextColor(Color.WHITE)
        setHintTextColor(0xFF9D93B5.toInt())
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = rounded(0x22C9A6FF, 14).apply { setStroke(dp(1), 0x66C9A6FF) }
        addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) = change(s?.toString().orEmpty())
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })
    }

    private fun buildBusy() {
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
            finishExport()
        })
    }

    // ---------- Panels ----------

    private var panelCap = 0.30f

    /** Height of the timeline in the wide layout, in dp. */
    private val WIDE_TIMELINE = 112

    private fun openPanel(height: Int = WRAP_CONTENT, capFraction: Float = 0.30f) {
        panel.removeAllViews()
        panelCap = capFraction
        val cap = (resources.displayMetrics.heightPixels * capFraction).toInt()
        // On the phone the panel takes what the fixed dock has left
        panelScroll.layoutParams = if (landscape) panelScroll.layoutParams.also { it.height = WRAP_CONTENT }
        else LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)
        panelScroll.scrollTo(0, 0)
        panelScroll.visibility = View.VISIBLE
        if (::dockPlus.isInitialized) dockPlus.visibility = View.GONE
        toolbar.visibility = View.GONE
        if (!landscape) {
            dockOpen = true
            refreshDock()
        }
        setTimelineHeight(timelineHeightNow())
    }

    private var timelineExpanded = false

    /** On the phone the timeline is a thin strip while the dock is open. */
    private fun timelineHeightNow() = idleTimelineHeight()

    // ----- the dock: categories on the right; above the panel, the tiles of the chosen category -----
    // A selected item shows its own row first, then its own tiles; the categories hide then.

    private class Act(val icon: Int, val label: String, val run: () -> Unit)

    private lateinit var dockPlus: View
    private lateinit var bottomArea: FrameLayout
    private lateinit var timelineHolder: FrameLayout
    private lateinit var dock: LinearLayout
    private lateinit var dockCategoriesView: View
    private lateinit var dockTop: LinearLayout
    private lateinit var dockActions: LinearLayout
    private lateinit var dockCategoryBar: LinearLayout
    private var dockOpen = false
    private var dockCategory = 0

    private val dockCategories = listOf(
        R.drawable.ic_add to "افزودن", R.drawable.ic_effect to "افکت", R.drawable.ic_resize to "اندازه",
        R.drawable.ic_volume to "صدا", R.drawable.ic_camera to "کمرا", R.drawable.ic_text to "متن",
        R.drawable.ic_cut to "برش"
    )

    /** An icon-only tile; its name is kept as the content description. */
    private fun dockTile(icon: Int, label: String, action: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        contentDescription = label
        isClickable = true
        setOnClickListener { action() }
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            setColorFilter(0xFFE6E0F0.toInt())
        }, LinearLayout.LayoutParams(dp(UiPrefs.buttonDp(this@MainActivity)), dp(UiPrefs.buttonDp(this@MainActivity))))
        addView(TextView(this@MainActivity).apply {
            text = label
            textSize = 9f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(0xFFB9B3C9.toInt())
        })
    }

    /** A category tab: the icon with its name under it; the chosen one is filled purple. */
    private fun dockTab(icon: Int, label: String, on: Boolean, action: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = if (on) rounded(0xFF8E5CFF.toInt(), 14) else null
        setPadding(dp(2), dp(6), dp(2), dp(6))
        contentDescription = label
        setOnClickListener { action() }
        addView(ImageView(this@MainActivity).apply {
            setImageResource(icon)
            setColorFilter(Color.WHITE)
        }, LinearLayout.LayoutParams(dp(30), dp(30)))
        addView(TextView(this@MainActivity).apply {
            text = label
            textSize = 11f
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(if (on) Color.WHITE else 0xFFB9B3C9.toInt())
        })
    }

    /** The tiles in rows of [columns] (five in a row, as on the reference panel). */
    private fun dockGrid(acts: List<Act>, columns: Int = 5): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        acts.chunked(columns).forEach { row ->
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                row.forEach { act ->
                    addView(dockTile(act.icon, act.label) { runDock(act.run) }, LinearLayout.LayoutParams(0, dp(56), 1f))
                }
                repeat(columns - row.size) { addView(View(this@MainActivity), LinearLayout.LayoutParams(0, 0, 1f)) }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    /** Runs an action the way a tool does: playback stops and the open panel closes first. */
    private fun runDock(action: () -> Unit) {
        pause()
        if (pickMode != 0) exitPick()
        closePanel()
        action()
        refreshDock()
    }

    private fun toggleDock() {
        dockOpen = !dockOpen
        if (!dockOpen) closePanel()
        refreshDock()
    }

    private fun dockActionsFor(index: Int): List<Act> = when (index) {
        0 -> listOf(
            Act(R.drawable.ic_add, "ویدیو یا عکس") { openGallery() },
            Act(R.drawable.ic_add, "روی ویدیو") { chooseLayer() }
        )
        1 -> listOf(
            Act(R.drawable.ic_shapes, "شکل") { if (currentIndex() != null) voiceTools.shapeDialog { addShape(it) } },
            Act(R.drawable.ic_effect, "فهرست افکت") { openEffects() },
            Act(R.drawable.ic_adjust, "تنظیم رنگ") { adjustPanel() },
            Act(R.drawable.ic_follow, "ردیابی سوژه") { enterPick(1) },
            Act(R.drawable.ic_track, "ردیابی افکت") { maskPanel() },
            Act(R.drawable.ic_cutout, "حذف بک‌گراند") { cutoutTool() },
            Act(R.drawable.ic_chroma, "حذف رنگ") { chromaPanel() }
        )
        2 -> listOf(
            Act(R.drawable.ic_freeze, "فریز") { freezeFrame() },
            Act(R.drawable.ic_rotate, "چرخش") { editClip { it.copy(rotation = (it.rotation + 90) % 360) } },
            Act(R.drawable.ic_reset, "اندازه اول") { editClip { it.copy(keyframes = emptyList(), base = Keyframe(0)) } },
            Act(R.drawable.ic_resize, "نسبت تصویر") { aspectPanel() },
            Act(R.drawable.ic_backward, "معکوس کردن ویدیو") { reverseVideo() }
        )
        3 -> listOf(
            Act(R.drawable.ic_voice, "گوینده") { if (currentIndex() != null) voiceTools.speakDialog() },
            Act(R.drawable.ic_mic, "ضبط") {
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) voiceTools.recordDialog()
                else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            },
            Act(R.drawable.ic_music, "آهنگ") { if (currentIndex() != null) musicPicker.launch(arrayOf("audio/*")) },
            Act(R.drawable.ic_extract_audio, "تبدیل ویدیو به صدا") { videoToSound() },
            Act(R.drawable.ic_volume, "میزان صدا") { volumePanel() }
        )
        4 -> listOf(
            Act(R.drawable.ic_camera, "دوربین") { cameraPanel() },
            Act(R.drawable.ic_settings, "کنترل ویژه") { specialControl() },
            Act(R.drawable.ic_curve, "تغییر سرعت کیفریم") { curvePanel() }
        )
        5 -> listOf(
            Act(R.drawable.ic_text, "متن") { if (currentIndex() != null) textDialog(null) }
        )
        else -> listOf(
            Act(R.drawable.ic_cut, "برش") { split() },
            Act(R.drawable.ic_delete, "حذف") { delete() },
            Act(R.drawable.ic_copy, "کپی") { copyItem() },
            Act(R.drawable.ic_speed, "سرعت") { speedPanel() },
            Act(R.drawable.ic_layer, "لایه") { layerPanel() },
            Act(R.drawable.ic_swap, "انتقال") { moveVideoLane() }
        )
    }

    /** The round "+": purple, with a glow that breathes. */
    private fun neonPlus(): View = ImageView(this).apply {
        setImageResource(R.drawable.ic_add)
        setColorFilter(Color.WHITE)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        contentDescription = "افزودن"
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(0xFF8E5CFF.toInt())
            setStroke(dp(2), 0xFFE0CCFF.toInt())
        }
        elevation = dp(12).toFloat()
        outlineAmbientShadowColor = 0xFFB07CFF.toInt()
        outlineSpotShadowColor = 0xFFB07CFF.toInt()
        setOnClickListener { toggleDock() }
        android.animation.ObjectAnimator.ofFloat(this, "alpha", 0.7f, 1f).apply {
            duration = 1100
            repeatCount = android.animation.ObjectAnimator.INFINITE
            repeatMode = android.animation.ObjectAnimator.REVERSE
            start()
        }
    }

    /** The preview keeps the same size whatever panel is open: the rest of the screen is fixed. */
    /** Sizes from the menu's settings; a zero preview height keeps the automatic size. */
    private fun previewHeight(): Int {
        val screenPx = resources.displayMetrics.heightPixels
        val bottom = if (dockOpen) dp(170) else dp(56)
        val custom = UiPrefs.previewDp(this)
        if (custom > 0) return maxOf(dp(120), minOf(dp(custom), screenPx - dp(302) - bottom))
        return maxOf(dp(200), screenPx - dp(302) - bottom)
    }

    /** Applies the sizes again, so a change in the settings shows in the editor at once. */
    private fun applyUiSizes() {
        if (landscape || !::bottomArea.isInitialized) return
        setTimelineHeight(idleTimelineHeight())
        if (::dock.isInitialized) refreshDock() else fitBottom()
    }

    /** The bottom area is only as tall as what it shows; the preview takes the rest. */
    private fun fitBottom() {
        if (landscape || !::bottomArea.isInitialized) return
        bottomArea.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, if (dockOpen) dp(170) else dp(56))
        stage.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, previewHeight())
        stage.requestLayout()
    }

    private lateinit var settingsScreen: FrameLayout

    private fun openSettings() {
        settingsScreen.visibility = View.VISIBLE
    }

    private fun buildSettings() {
        settingsScreen = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            visibility = View.GONE
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            fitsSystemWindows = true
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        col.addView(roundButton(R.drawable.ic_chevron, closes = false) { settingsScreen.visibility = View.GONE },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(TextView(this).apply {
            text = "تنظیمات"
            setTextColor(Color.WHITE)
            textSize = 26f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10), 0, dp(18))
        })
        col.addView(TextView(this).apply {
            text = "ویدیو"
            setTextColor(0xFFC9A6FF.toInt())
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(6))
        })
        col.addView(settingRow("اندازه پیش‌نمایش (dp، ۰ = خودکار)", UiPrefs.previewDp(this)) { UiPrefs.setPreviewDp(this, it) })
        col.addView(settingRow("اندازه آیکون دکمه‌های پنل (dp)", UiPrefs.buttonDp(this)) { UiPrefs.setButtonDp(this, it) })
        settingsScreen.addView(col, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    /** A label, a number and a save word; the saved number is the one shown afterwards (it is kept within its limits). */
    private fun settingRow(label: String, value: Int, save: (Int) -> Int): View {
        val field = EditText(this).apply {
            setText(value.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            textSize = 15f
            gravity = Gravity.CENTER
            setSingleLine()
            background = rounded(0xFF1C1428.toInt(), 10)
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        val saveWord = TextView(this).apply {
            text = "ذخیره"
            setTextColor(0xFFC9A6FF.toInt())
            textSize = 15f
            setPadding(dp(12), dp(6), 0, dp(6))
            setOnClickListener {
                val typed = field.text.toString().toIntOrNull() ?: 0
                field.setText(save(typed).toString())
                applyUiSizes()
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(TextView(this@MainActivity).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 14f
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(field, LinearLayout.LayoutParams(dp(90), WRAP_CONTENT))
            addView(saveWord)
        }
    }


    private var specialSection = 0

    /** Camera > کنترل ویژه: move, size and rotation of the frame. Skew and stretch need the renderer first. */
    private fun specialControl() {
        if (project.clips.isEmpty()) return
        if (selected != null) select(null)
        openPanel(dp(344), 0.44f)
        cameraEditing = true
        timeline.cameraMode = true
        cameraBars.clear()
        cameraNumbers.clear()
        cameraCurves.clear()
        renderSpecial()
    }

    private fun renderSpecial() {
        panel.removeAllViews()
        val tabs = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL }
        listOf("حرکت", "اندازه", "چرخش", "زاویه", "کش").forEachIndexed { i, name ->
            tabs.addView(TextView(this).apply {
                text = name
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(if (i == specialSection) Color.WHITE else 0xFFB9B3C9.toInt())
                background = if (i == specialSection) rounded(0xFF8E5CFF.toInt(), 12) else null
                setPadding(dp(4), dp(8), dp(4), dp(8))
                setOnClickListener { specialSection = i; renderSpecial() }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        panel.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        when (specialSection) {
            0 -> panel.addView(movePad(), LinearLayout.LayoutParams(MATCH_PARENT, dp(200)).apply { topMargin = dp(10) })
            1 -> specialSlider("اندازه", 30, 400, 100, "%") { v -> cameraKey { it.copy(zoom = v / 100f) } }
            2 -> specialSlider("چرخش", -180, 180, 0, "°") { v -> cameraKey { it.copy(angle = v.toFloat()) } }
            3 -> specialSlider("زاویه", -45, 45, 0, "°") { v -> cameraKey { it.copy(skew = v.toFloat()) } }
            4 -> {
                specialSlider("افقی", 20, 300, 100, "%") { v -> cameraKey { it.copy(stretchX = v / 100f) } }
                specialSlider("عمودی", 20, 300, 100, "%") { v -> cameraKey { it.copy(stretchY = v / 100f) } }
            }
            else -> Unit
        }
    }

    private fun specialSlider(name: String, min: Int, max: Int, start: Int, unit: String, change: (Int) -> Unit) {
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_LTR }
        val number = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            text = "$start$unit"
            contentDescription = name
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = start - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    number.text = "${progress + min}$unit"
                    change(progress + min)
                }
                override fun onStartTrackingTouch(s: SeekBar) = pause()
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        line.addView(bar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(number, LinearLayout.LayoutParams(dp(60), WRAP_CONTENT))
        panel.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, dp(44)))
    }

    /** A touch pad: the dot's place is the move of the frame, from -100% to 100% on both axes. */
    private fun movePad(): View = object : View(this) {
        private var dotX = 0.5f
        private var dotY = 0.5f
        private val frame = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
            color = 0x88C9A6FF.toInt()
        }
        private val dot = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8E5CFF.toInt() }

        init { background = rounded(0xFF1C1428.toInt(), 14) }

        override fun onDraw(c: android.graphics.Canvas) {
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(14).toFloat(), dp(14).toFloat(), frame)
            c.drawCircle(dotX * width, dotY * height, dp(9).toFloat(), dot)
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_MOVE -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    pause()
                    dotX = (e.x / width).coerceIn(0f, 1f)
                    dotY = (e.y / height).coerceIn(0f, 1f)
                    invalidate()
                    val x = ((dotX - 0.5f) * 200).roundToInt()
                    val y = ((dotY - 0.5f) * 200).roundToInt()
                    cameraKey { it.copy(x = x / 100f, y = y / 100f) }
                }
            }
            return true
        }
    }

    /** Reverse playback is not wired yet: it needs the frames decoded backwards. */
    private fun reverseVideo() = Unit

    private fun buildDock(): View {
        dockActions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // The categories run along the top; the first one sits on the right
        dockCategoryBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            gravity = Gravity.CENTER_VERTICAL
        }
        dockCategoriesView = dockCategoryBar
        val divider = View(this).apply { setBackgroundColor(0x668E5CFF.toInt()) }
        val actionsBar = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(dockActions)
        }
        dock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0xFF110E18.toInt(), 18).apply { setStroke(dp(1), 0x2E8E5CFF) }
            setPadding(dp(6), dp(6), dp(6), dp(6))
            visibility = View.GONE
            dockTop = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(dockCategoriesView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
                addView(divider, LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { setMargins(dp(4), dp(6), dp(4), dp(6)) })
                addView(actionsBar, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
            addView(dockTop, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(panelScroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        return dock
    }

    /** Fills the dock for the chosen category; hidden when the dock is closed. */
    private fun refreshDock() {
        if (landscape || !::dock.isInitialized) return
        dockActions.removeAllViews()
        dockActions.addView(
            dockGrid(dockActionsFor(dockCategory), columns = if (dockCategory == 6) 6 else 5),
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        )
        dockCategoryBar.removeAllViews()
        dockCategories.forEachIndexed { i, (icon, label) ->
            dockCategoryBar.addView(
                dockTab(icon, label, i == dockCategory) { dockCategory = i; refreshDock() },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            )
        }
        dock.visibility = if (dockOpen) View.VISIBLE else View.GONE
        val panelOpen = panelScroll.visibility == View.VISIBLE
        dockTop.visibility = if (panelOpen) View.GONE else View.VISIBLE
        dockPlus.visibility = if (panelOpen) View.GONE else View.VISIBLE
        setTimelineHeight(timelineHeightNow())
        fitBottom()
    }

    /** Normal height of the timeline; opened up it shows six rows or more. */
    private fun idleTimelineHeight() = dp(
        if (landscape) (if (timelineExpanded) 190 else WIDE_TIMELINE) else 130
    )

    private fun toggleTimelineSize() {
        timelineExpanded = !timelineExpanded
        if (panelScroll.visibility != View.VISIBLE) setTimelineHeight(idleTimelineHeight())
        toast(if (timelineExpanded) "تایم‌لاین باز شد" else "تایم‌لاین جمع شد")
    }

    /** The timeline is shorter while a panel is open, which leaves more room for the video. */
    private fun setTimelineHeight(height: Int) {
        val box: View = if (landscape) timeline else timelineHolder
        val params = box.layoutParams ?: return
        if (params.height != height) {
            params.height = height
            box.layoutParams = params
        }
    }

    private fun closePanel() {
        stopTemplates()
        if (maskEditing) {
            maskEditing = false
            maskEdit.visibility = View.GONE
        }
        cameraEditing = false
        timeline.cameraMode = false
        cameraBars.clear()
        timeline.visibility = View.VISIBLE
        layerPanelOpen = false
        if (multiMode) {
            multiMode = false
            timeline.multiMode = false
        }
        val wasOpen = panelScroll.visibility == View.VISIBLE
        timeline.selectedKey = null
        panelCap = 0.30f
        setTimelineHeight(timelineHeightNow())
        panelScroll.visibility = View.GONE
        refreshDock()
        toolbar.visibility = View.VISIBLE
        editingId = null
        editChip.visibility = View.GONE
        if (wasOpen) {
            Store.save(this, project)
            updatePreview()
        }
    }

    private fun openEffects() {
        val parent = effectsSheet.parent as View
        if (landscape) {
            val width = dp(280)
            effectsSheet.layoutParams = (effectsSheet.layoutParams as FrameLayout.LayoutParams).also {
                it.width = width
                it.height = parent.height - parent.paddingTop - parent.paddingBottom - dp(WIDE_TIMELINE + 6)
                it.gravity = Gravity.TOP or Gravity.LEFT
            }
            effectsSheet.visibility = View.VISIBLE
            effectsSheet.translationY = 0f
            effectsSheet.translationX = -width.toFloat()
            effectsSheet.animate().translationX(0f).setDuration(250).withEndAction(null).start()
            return
        }
        val height = parent.height * 3 / 5
        effectsSheet.layoutParams = (effectsSheet.layoutParams as FrameLayout.LayoutParams).also {
            it.width = MATCH_PARENT
            it.height = height
            it.gravity = Gravity.BOTTOM
        }
        effectsSheet.visibility = View.VISIBLE
        effectsSheet.translationX = 0f
        effectsSheet.translationY = height.toFloat()
        effectsSheet.animate().translationY(0f).setDuration(250).withEndAction(null).start()
    }

    private fun closeEffects() {
        (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
            .hideSoftInputFromWindow(effectsSheet.windowToken, 0)
        effectsSheet.clearFocus()
        if (landscape) {
            effectsSheet.animate().translationX(-effectsSheet.width.toFloat()).setDuration(200)
                .withEndAction { effectsSheet.visibility = View.GONE }.start()
            return
        }
        effectsSheet.animate().translationY(effectsSheet.height.toFloat()).setDuration(200)
            .withEndAction { effectsSheet.visibility = View.GONE }.start()
    }

    /** The wide layout hides the status and navigation bars (a swipe from the edge shows them), so the video gets all the height. */
    private fun hideBars(on: Boolean) {
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)?.apply {
            if (on) {
                systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            } else {
                show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && landscape) hideBars(true)
    }

    private fun slider(
        label: String, min: Int, max: Int, value: Int,
        format: (Int) -> String = { it.toString() },
        onRelease: () -> Unit = {},
        onChange: (Int) -> Unit
    ) {
        val name = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            text = label
        }
        val shown = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 12f
            textDirection = View.TEXT_DIRECTION_LTR
            background = rounded(0xFF3A2A5C.toInt(), 10)
            setPadding(dp(10), dp(2), dp(10), dp(2))
            text = format(value)
        }
        val title = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(6), dp(2), 0)
            addView(name, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(shown)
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
                shown.text = format(progress + min)
                onChange(progress + min)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) = onRelease()
        })
        panel.addView(title)
        panel.addView(bar, MATCH_PARENT, WRAP_CONTENT)
    }

    private fun seconds(tenths: Int) = "${tenths / 10}.${tenths % 10} ثانیه"

    /** A row of picture cards of which one is chosen. */
    private fun cards(
        names: List<String>, chosen: Int, art: (Int) -> (Canvas, Float, Float, Paint) -> Unit,
        pick: (Int) -> Unit
    ) {
        val views = names.mapIndexed { i, name -> Card(this, name, art(i)).apply { this.chosen = i == chosen } }
        views.forEachIndexed { i, card ->
            card.setOnClickListener {
                views.forEachIndexed { j, other -> other.chosen = i == j }
                pick(i)
            }
        }
        strip(views)
    }

    // ---------- Effects ----------

    private fun addFx(kind: Int) {
        closeEffects()
        if (currentIndex() == null) return
        val (at, end) = newSpan()
        val fx = Fx(newId(), kind, at, end, option = if (isParticle(kind)) particleColor(kind) else 0)
        change(project.add(fx))
        fxPanel(fx.id)
    }

    private fun fxPanel(id: Long) {
        val fx = project.find(id) as? Fx ?: return
        if (fx.meta.locked) return toast("این لایه قفل است")
        pause()
        closePanel()
        if (!fx.visibleAt(positionMs)) seek(fx.atMs)
        selected = id
        timeline.selected = id
        remember()
        val hasColor = fx.kind == FX_AURA || fx.kind == FX_EDGE || fx.kind == FX_NEON || fx.kind == FX_RAYS || isParticle(fx.kind)
        openPanel(dp(if (isParticle(fx.kind)) 340 else if (hasColor || fx.kind == FX_TILES || fx.kind == FX_EDGEDET) 270 else 210))
        fun edit(change: (Fx) -> Fx) {
            val current = project.find(id) as? Fx ?: return
            project = project.replace(change(current))
            updatePreview()
        }
        val actions = LinearLayout(this)
        actions.addSpaced(button("تأیید ✓", primary = true) { closePanel() })
        actions.addSpaced(button("▶ پیش‌نمایش") {
            val current = project.find(id) ?: return@button
            playRange(current.atMs, current.endMs)
        })
        actions.addSpaced(button("حذف") {
            project = project.remove(id)
            closePanel()
            select(null)
            refresh()
        }.apply { setTextColor(0xFFFF6B88.toInt()) })
        panel.addView(actions)
        panel.addView(label(FX_NAMES[fx.kind]))
        val shownPower = if (fx.visibleAt(positionMs)) fx.intensityAt(positionMs) else fx.intensity
        slider(if (isParticle(fx.kind)) "تعداد" else "شدت", 0, 100, (shownPower * 100).roundToInt()) { v ->
            edit {
                if (it.keys.isEmpty() || !it.visibleAt(positionMs)) it.copy(intensity = v / 100f)
                else it.keyed(Keyframe(0, zoom = v / 100f), positionMs) as Fx
            }
        }
        if (fx.kind == FX_SHAKE || fx.kind == FX_GLITCH || fx.kind == FX_DISPLACE || fx.kind == FX_DIRECTIONAL || fx.kind == FX_VELOCITY ||
            fx.kind == FX_STROBE || fx.kind == FX_LEAK || fx.kind == FX_ZOOM_IN || fx.kind == FX_ZOOM_OUT ||
            fx.kind == FX_QUAKE || fx.kind == FX_HAND || fx.kind == FX_HIT || fx.kind == FX_MBLUR || isParticle(fx.kind) ||
            fx.kind == FX_BLINK || fx.kind == FX_KALEIDO || fx.kind == FX_RIPPLE || fx.kind == FX_SWIRL
        ) {
            val name = if (fx.kind == FX_DIRECTIONAL || fx.kind == FX_MBLUR) "زاویه" else "سرعت"
            slider(name, 0, 100, (fx.speed * 100).roundToInt()) { v -> edit { it.copy(speed = v / 100f) } }
        }
        if (isParticle(fx.kind)) {
            slider("اندازه", 0, 100, (fx.size * 100).roundToInt()) { v -> edit { it.copy(size = v / 100f) } }
        }
        if (hasColor) {
            panel.addView(label("رنگ"))
            val dots = ArrayList<TextView>()
            val row = LinearLayout(this)
            FX_COLORS.forEachIndexed { i, color ->
                fun look(on: Boolean) = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (on) setStroke(dp(3), Color.WHITE)
                }
                val dot = TextView(this).apply {
                    background = look(i == fx.option)
                    setOnClickListener {
                        edit { it.copy(option = i) }
                        dots.forEachIndexed { j, d -> d.background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(FX_COLORS[j])
                            if (j == i) setStroke(dp(3), Color.WHITE)
                        } }
                    }
                }
                dots.add(dot)
                row.addView(dot, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginEnd = dp(8) })
            }
            panel.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        }
        if (fx.kind == FX_TILES || fx.kind == FX_EDGEDET) {
            lateinit var toggle: TextView
            fun show(on: Boolean) {
                paintPill(toggle, on)
                val name = if (fx.kind == FX_TILES) "آینه" else if (on) "خط تیره روی زمینه روشن" else "خط روشن روی زمینه تیره"
                val icon = if (fx.kind == FX_TILES) R.drawable.ic_flip_h else R.drawable.ic_invert
                IconLabels.show(toggle, icon, name, if (on) Color.WHITE else ACCENT)
            }
            toggle = button("") {
                val on = (project.find(id) as? Fx)?.option != 1
                edit { it.copy(option = if (on) 1 else 0) }
                show(on)
            }
            show(fx.option == 1)
            panel.addView(toggle, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
        }
    }

    private fun aspectPanel() {
        if (currentIndex() == null) return
        openPanel(dp(190))
        done()
        cards(ASPECT_NAMES, project.aspect, { Card.aspect(it) }) { i ->
            remember()
            project = project.copy(aspect = i)
            updatePreview()
            Store.save(this, project)
        }
        lateinit var toggle: TextView
        fun show() {
            val name = if (project.fill) "ویدیو کادر را پر کند" else "ویدیو کامل دیده شود (با حاشیه سیاه)"
            IconLabels.show(toggle, if (project.fill) R.drawable.ic_ratio_fill else R.drawable.ic_ratio_fit, name, ACCENT)
        }
        toggle = button("") {
            remember()
            project = project.copy(fill = !project.fill)
            show()
            updatePreview()
            Store.save(this, project)
        }
        show()
        panel.addView(toggle, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun playRange(from: Long, to: Long) {
        pause()
        handler.removeCallbacks(exactSeek)
        player.setSeekParameters(SeekParameters.EXACT)
        seek(from)
        stopAt = to.coerceAtMost(project.lengthMs)
        manageAudio()
        playing = true
        lastTick = SystemClock.elapsedRealtime()
        if (positionMs < project.videoMs) player.play()
        updatePreview()
    }

    private fun done() {
        panel.addView(button("تأیید ✓", primary = true) { closePanel() })
    }

    /** Volume of whatever is selected: a song, an overlay video, or else the current video piece. */
    private fun lockedItem(item: Timed?): Boolean {
        if (item?.meta?.locked != true) return false
        toast("این لایه قفل است")
        return true
    }

    private fun volumePanel() {
        val item = selected?.let { project.find(it) }
        if (lockedItem(item)) return
        if (item is Sound) {
            remember()
            openPanel()
            val shown = if (item.visibleAt(positionMs)) item.volumeAt(positionMs) else item.volume
            slider("صدای این تکه از آهنگ (٪)", 0, 100, (shown * 100).roundToInt()) { v ->
                val sound = project.find(item.id) as? Sound ?: return@slider
                // With keyframes the slider sets the volume at the playhead
                project = project.replace(
                    if (sound.keys.isEmpty() || !sound.visibleAt(positionMs)) sound.copy(volume = v / 100f)
                    else sound.keyed(Keyframe(0, zoom = v / 100f), positionMs)
                )
                updatePreview()
            }
            fun edit(change: (Sound) -> Sound) {
                val now = project.find(item.id) as? Sound ?: return
                project = project.replace(change(now))
                timeline.project = project
                updatePreview()
            }
            fun seconds(v: Int) = String.format(java.util.Locale.US, "%.1f s", v / 10f)
            slider("Fade In", 0, 100, (item.fadeInMs / 100).toInt(), ::seconds) { v -> edit { it.copy(fadeInMs = v * 100L) } }
            slider("Fade Out", 0, 100, (item.fadeOutMs / 100).toInt(), ::seconds) { v -> edit { it.copy(fadeOutMs = v * 100L) } }
            panel.addView(label(if (item.beats.isEmpty()) "ضرب‌آهنگ" else "ضرب‌آهنگ: ${item.beats.size} ضرب روی نوار علامت خورده"))
            val beats = LinearLayout(this)
            beats.addSpaced(button("تشخیص ضرب") { detectBeats(item.id) })
            if (item.beats.isNotEmpty()) {
                beats.addSpaced(button("◀ قبلی") { jumpBeat(item.id, false) })
                beats.addSpaced(button("بعدی ▶") { jumpBeat(item.id, true) })
                beats.addSpaced(button("پاک") {
                    edit { it.copy(beats = emptyList()) }
                    volumePanel()
                })
            }
            panel.addView(beats)
            val row = LinearLayout(this)
            row.addSpaced(button("تأیید ✓", primary = true) { closePanel() })
            panel.addView(row)
        } else if (item is Overlay && item.hasSound) {
            remember()
            openPanel()
            val shown = if (item.visibleAt(positionMs)) item.volumeAt(positionMs) else item.volume
            slider("صدای ویدیوی رویی (٪)", 0, 100, (shown * 100).roundToInt()) { v ->
                val now = project.find(item.id) as? Overlay ?: return@slider
                project = project.replace(
                    if (now.volumeKeys.isEmpty() || !now.visibleAt(positionMs)) now.copy(volume = v / 100f)
                    else now.withVolumeKey(v / 100f, positionMs)
                )
            }
            val row = LinearLayout(this)
            row.addSpaced(button("تأیید ✓", primary = true) { closePanel() })
            panel.addView(row)
        } else {
            val index = currentIndex() ?: return
            remember()
            openPanel()
            val clip = project.clips[index]
            val shown = clip.volumeAt(sourceTime(index))
            slider("صدای این تکه از ویدیو (٪)", 0, 100, (shown * 100).roundToInt()) { v ->
                val now = project.clips[index]
                replaceClip(
                    index,
                    if (now.volumeKeys.isEmpty()) now.copy(volume = v / 100f)
                    else now.withVolumeKey(v / 100f, sourceTime(index))
                )
            }
            val row = LinearLayout(this)
            row.addSpaced(button("تأیید ✓", primary = true) { closePanel() })
            panel.addView(row)
        }
    }

    private fun detectBeats(id: Long) {
        val sound = project.find(id) as? Sound ?: return
        toast("در حال تحلیل ضرب‌آهنگ…")
        Thread {
            val found = runCatching { Beats.detect(Media.envelope(this, sound.uri, 20), 20) }.getOrNull()
            runOnUiThread {
                val now = project.find(id) as? Sound
                if (found == null || now == null) {
                    toast("آهنگ تحلیل نشد")
                } else {
                    remember()
                    project = project.replace(now.copy(beats = found))
                    timeline.project = project
                    Store.save(this, project)
                    toast(if (found.isEmpty()) "ضربی پیدا نشد" else "${found.size} ضرب پیدا شد")
                    volumePanel()
                }
            }
        }.start()
    }

    /** Moves the white line to the next or the previous beat of the song. */
    private fun jumpBeat(id: Long, forward: Boolean) {
        val sound = project.find(id) as? Sound ?: return
        val times = sound.beats.map { sound.atMs + it - sound.fromMs }.filter { it in sound.atMs..sound.endMs }
        val target = if (forward) times.firstOrNull { it > positionMs + 20 } else times.lastOrNull { it < positionMs - 20 }
        if (target == null) toast("ضرب دیگری نیست") else seek(target)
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
        done()
    }

    // ---------- Keyframes ----------

    private fun toggleItemKeyframe(item: Timed) {
        if (lockedItem(item)) return
        if (!item.visibleAt(positionMs)) return toast("خط سفید باید روی نوار انتخاب‌شده باشد")
        val local = item.localTime(positionMs)
        val existing = item.keys.firstOrNull { abs(it.timeMs - local) <= 150 }
        if (existing != null) {
            keyOwner = item.id
            keyIndex = 0
            keyTime = existing.timeMs
            remember()
            return deleteKey()
        }
        remember()
        run {
            val value = when (item) {
                is Sound -> Keyframe(0, zoom = item.volumeAt(positionMs))
                is Fx -> Keyframe(0, zoom = item.intensityAt(positionMs))
                else -> Animations.rest(item, positionMs).let { Keyframe(0, it.zoom, it.x, it.y, alpha = it.alpha) }
            }
            project = project.replace(item.keyed(value, positionMs))
            (project.find(item.id) as? Overlay)?.takeIf { it.hasSound }?.let {
                project = project.replace(it.withVolumeKey(it.volumeAt(positionMs), positionMs))
            }
            toast("کی‌فریم اضافه شد")
        }
        updatePreview()
        Store.save(this, project)
    }

    // ---------- Editing a keyframe ----------

    private fun keyList(): List<Keyframe> = when (val owner = keyOwner) {
        null -> emptyList()
        VIDEO -> project.clips.getOrNull(keyIndex)?.keyframes ?: emptyList()
        else -> project.find(owner)?.keys ?: emptyList()
    }

    private fun setKeyList(list: List<Keyframe>) {
        when (val owner = keyOwner ?: return) {
            VIDEO -> project.clips.getOrNull(keyIndex)?.let { replaceClip(keyIndex, it.copy(keyframes = list)) }
            else -> project.find(owner)?.let { project = project.replace(it.withKeys(list)) }
        }
    }

    /** The volume key that was made together with this keyframe, if there is one. */
    private fun volumeKeyNear(): Keyframe? = when (val owner = keyOwner) {
        null -> null
        VIDEO -> project.clips.getOrNull(keyIndex)?.volumeKeys?.firstOrNull { abs(it.timeMs - keyTime) <= 150 }
        else -> (project.find(owner) as? Overlay)?.volumeKeys?.firstOrNull { abs(it.timeMs - keyTime) <= 150 }
    }

    private fun setVolumeKeys(change: (List<Keyframe>) -> List<Keyframe>) {
        when (val owner = keyOwner ?: return) {
            VIDEO -> project.clips.getOrNull(keyIndex)?.let {
                replaceClip(keyIndex, it.copy(volumeKeys = change(it.volumeKeys)))
            }
            else -> (project.find(owner) as? Overlay)?.let { project = project.replace(it.copy(volumeKeys = change(it.volumeKeys))) }
        }
    }

    /** Where the key is on the timeline. */
    private fun keyPosition(): Long {
        val owner = keyOwner ?: return positionMs
        if (owner == VIDEO) {
            val clip = project.clips.getOrNull(keyIndex) ?: return positionMs
            return project.startOf(keyIndex) + clip.localFromSrc(keyTime - clip.startMs)
        }
        val item = project.find(owner) ?: return positionMs
        return item.timeOfLocal(keyTime)
    }

    private fun openKey(owner: Long, index: Int, time: Long) {
        pause()
        keyOwner = owner
        keyIndex = index
        keyTime = time
        remember()
        seek(keyPosition())
        keyPanel()
    }

    private fun jumpKey(to: Int) {
        val key = keyList().getOrNull(to) ?: return
        keyTime = key.timeMs
        seek(keyPosition())
        keyPanel()
    }

    private fun editKey(change: (Keyframe) -> Keyframe) {
        setKeyList(keyList().map { if (it.timeMs == keyTime) change(it) else it })
        updatePreview()
    }

    private fun setEase(ease: Ease, final: Boolean) {
        editKey { it.copy(ease = ease) }
        // The volume made together with the key moves the same way
        volumeKeyNear()?.let { v -> setVolumeKeys { list -> list.map { if (it.timeMs == v.timeMs) it.copy(ease = ease) else it } } }
        if (final) Store.save(this, project)
    }

    private fun deleteKey() {
        val volume = volumeKeyNear()
        setKeyList(keyList().filter { it.timeMs != keyTime })
        if (volume != null) setVolumeKeys { list -> list.filter { it.timeMs != volume.timeMs } }
        closePanel()
        updatePreview()
        Store.save(this, project)
        toast("کی‌فریم حذف شد")
    }

    private fun savedCurves(): List<Pair<String, Ease>> = runCatching {
        val array = org.json.JSONArray(getSharedPreferences("settings", MODE_PRIVATE).getString("curves", "[]"))
        (0 until array.length()).map {
            val o = array.getJSONObject(it)
            o.getString("name") to Ease(
                o.getDouble("x1").toFloat(), o.getDouble("y1").toFloat(), o.getDouble("x2").toFloat(), o.getDouble("y2").toFloat()
            )
        }
    }.getOrDefault(emptyList())

    private fun storeCurves(list: List<Pair<String, Ease>>) {
        val array = org.json.JSONArray()
        list.forEach { (name, e) ->
            array.put(
                org.json.JSONObject().put("name", name).put("x1", e.x1.toDouble()).put("y1", e.y1.toDouble())
                    .put("x2", e.x2.toDouble()).put("y2", e.y2.toDouble())
            )
        }
        getSharedPreferences("settings", MODE_PRIVATE).edit().putString("curves", array.toString()).apply()
    }

    /** Adds the graph, the ready-made curves and the saved ones to the panel, for the key at keyTime. */
    private fun curveEditor(key: Keyframe) {
            val chips = mutableListOf<CurveChip>()
            lateinit var graph: CurveView
            fun choose(ease: Ease, final: Boolean) {
                setEase(ease, final)
                if (final) chips.forEach { it.on = it.ease == ease }
            }
            graph = CurveView(this) { ease, final -> choose(ease, final) }.apply { ease = key.ease }
            panel.addView(graph, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            fun chip(name: String, ease: Ease) = CurveChip(this, name, ease, key.ease == ease).also { chip ->
                chips += chip
                chip.setOnClickListener {
                    graph.ease = ease
                    choose(ease, true)
                }
            }
            val views = mutableListOf<View>()
            Ease.PRESETS.forEach { (name, ease) -> views += chip(name, ease) }
            val mine = savedCurves()
            mine.forEachIndexed { i, (name, ease) ->
                views += chip(name, ease).also { chip ->
                    chip.setOnLongClickListener {
                        AlertDialog.Builder(this)
                            .setTitle("«$name» پاک شود؟")
                            .setPositiveButton("پاک شود") { _, _ -> storeCurves(mine.filterIndexed { j, _ -> j != i }); curvePanel() }
                            .setNegativeButton("نه", null)
                            .show()
                        true
                    }
                }
            }
            views += button("＋ ذخیره منحنی") {
                val input = EditText(this).apply {
                    setText("منحنی ${mine.size + 1}")
                    setSingleLine()
                    selectAll()
                }
                AlertDialog.Builder(this)
                    .setTitle("اسم منحنی")
                    .setView(input)
                    .setPositiveButton("ذخیره") { _, _ ->
                        val name = input.text.toString().trim().ifEmpty { "منحنی ${mine.size + 1}" }
                        val current = keyList().firstOrNull { it.timeMs == keyTime }?.ease ?: Ease.LINEAR
                        storeCurves(mine + (name to current.copy(hold = false)))
                        curvePanel()
                    }
                    .setNegativeButton("انصراف", null)
                    .show()
            }
            strip(views)
    }

    /** Where a key (given by its time) is on the timeline. */
    private fun positionOfKey(time: Long): Long {
        val owner = keyOwner ?: return positionMs
        if (owner == VIDEO) {
            val clip = project.clips.getOrNull(keyIndex) ?: return positionMs
            return project.startOf(keyIndex) + clip.localFromSrc(time - clip.startMs)
        }
        val item = project.find(owner) ?: return positionMs
        return item.timeOfLocal(time)
    }

    /**
     * The speed curve of the stretch the white line is in: the one between two keyframes of the chosen bar,
     * or of the video piece when no bar is chosen.
     */
    private fun curvePanel() {
        pause()
        val item = selected?.let { project.find(it) }
        val keys: List<Keyframe>
        val time: Long
        if (item != null) {
            keys = item.keys
            time = item.localTime(positionMs)
            if (!item.visibleAt(positionMs)) return toast("خط سفید باید روی نوار انتخاب‌شده باشد")
            keyOwner = item.id
            keyIndex = 0
        } else {
            if (project.clips.isEmpty() || positionMs >= project.videoMs) return toast("خط سفید باید روی ویدیو باشد")
            val index = project.indexAt(positionMs)
            keys = project.clips[index].keyframes
            time = sourceTime(index)
            keyOwner = VIDEO
            keyIndex = index
        }
        val start = keys.indexOfLast { it.timeMs <= time + 20 }
        if (start < 0 || start >= keys.size - 1) return toast("خط سفید باید بین دو کی‌فریم باشد")
        val from = keys[start]
        val to = keys[start + 1]
        keyTime = from.timeMs
        remember()
        openPanel(dp(420), 0.42f)
        timeline.selectedKey = (keyOwner ?: VIDEO) to keyTime

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addSpaced(button("تأیید ✓", primary = true) { closePanel() })
        actions.addSpaced(button("پخش این بازه") { playRange(positionOfKey(from.timeMs), positionOfKey(to.timeMs)) })
        panel.addView(actions)
        panel.addView(label("منحنی سرعت بین کی‌فریم ${start + 1} و ${start + 2}"))
        curveEditor(from)
    }

    private fun keyPanel() {
        val keys = keyList()
        val at = keys.indexOfFirst { it.timeMs == keyTime }
        if (at < 0) return closePanel()
        val key = keys[at]
        openPanel(dp(600), 0.46f)
        timeline.selectedKey = (keyOwner ?: VIDEO) to keyTime

        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        actions.addSpaced(button("تأیید ✓", primary = true) { closePanel() })
        actions.addSpaced(button("قبلی") { jumpKey(at - 1) }.apply { alpha = if (at > 0) 1f else 0.4f })
        actions.addSpaced(button("بعدی") { jumpKey(at + 1) }.apply { alpha = if (at < keys.size - 1) 1f else 0.4f })
        actions.addSpaced(button("حذف") { deleteKey() }.apply { setTextColor(0xFFFF6B88.toInt()) })
        panel.addView(actions)
        panel.addView(label("کی‌فریم ${at + 1} از ${keys.size}"))

        panel.addView(label("مقدار در این کی‌فریم"))
        fun keySlider(name: String, min: Int, max: Int, value: Int, change: (Keyframe, Int) -> Keyframe) {
            slider(name, min, max, value.coerceIn(min, max), onRelease = { Store.save(this, project) }) { v ->
                editKey { change(it, v) }
            }
        }
        val owner = keyOwner
        val item = owner?.let { project.find(it) }
        when {
            owner == VIDEO -> {
                keySlider("موقعیت افقی", -100, 100, (key.x * 100).roundToInt()) { k, v -> k.copy(x = v / 100f) }
                keySlider("موقعیت عمودی", -100, 100, (key.y * 100).roundToInt()) { k, v -> k.copy(y = v / 100f) }
                keySlider("زوم", 20, 500, (key.zoom * 100).roundToInt()) { k, v -> k.copy(zoom = v / 100f) }
                keySlider("چرخش", -180, 180, key.angle.roundToInt()) { k, v -> k.copy(angle = v.toFloat()) }
                keySlider("شفافیت (محو شدن)", 0, 100, (key.alpha * 100).roundToInt()) { k, v -> k.copy(alpha = v / 100f) }
            }
            item is Sound -> keySlider("صدا", 0, 100, (key.zoom * 100).roundToInt()) { k, v -> k.copy(zoom = v / 100f) }
            item is Fx -> keySlider("شدت", 0, 100, (key.zoom * 100).roundToInt()) { k, v -> k.copy(zoom = v / 100f) }
            else -> {
                keySlider("موقعیت افقی", 0, 100, (key.x * 100).roundToInt()) { k, v -> k.copy(x = v / 100f) }
                keySlider("موقعیت عمودی", 0, 100, (key.y * 100).roundToInt()) { k, v -> k.copy(y = v / 100f) }
                keySlider("زوم", 20, 500, (key.zoom * 100).roundToInt()) { k, v -> k.copy(zoom = v / 100f) }
                keySlider("شفافیت (محو شدن)", 0, 100, (key.alpha * 100).roundToInt()) { k, v -> k.copy(alpha = v / 100f) }
            }
        }
        volumeKeyNear()?.let { v ->
            slider("صدا در این کی‌فریم", 0, 100, (v.zoom * 100).roundToInt().coerceIn(0, 100), onRelease = { Store.save(this, project) }) { value ->
                setVolumeKeys { list -> list.map { if (it.timeMs == v.timeMs) it.copy(zoom = value / 100f) else it } }
                updatePreview()
            }
        }
    }

    private fun toggleKeyframe() {
        selected?.let { project.find(it) }?.let { return toggleItemKeyframe(it) }
        val index = currentIndex() ?: return
        if (positionMs >= project.videoMs) return toast("خط سفید باید روی ویدیو باشد")
        val clip = project.clips[index]
        val time = sourceTime(index)
        val existing = clip.keyframes.firstOrNull { abs(it.timeMs - time) <= 150 }
        if (existing != null) {
            keyOwner = VIDEO
            keyIndex = index
            keyTime = existing.timeMs
            remember()
            return deleteKey()
        }
        remember()
        run {
            val new = clip.transformAt(time).copy(timeMs = time, ease = Ease.LINEAR)
            replaceClip(
                index,
                clip.copy(keyframes = clip.keyframes.withKey(new)).withVolumeKey(clip.volumeAt(time), time)
            )
            toast("کی‌فریم اضافه شد")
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
            replaceClip(index, clip.copy(keyframes = clip.keyframes.withKey(value.copy(timeMs = time, ease = Ease.LINEAR))))
            timeline.project = project
        }
    }

    // ---------- Gestures inside the frame ----------

    private var held: Long? = null
    private var moved = false
    private var startX = 0f
    private var startY = 0f
    private var startSpread = 1f
    private var startTurn = 0f
    private var startVideo = Keyframe(0)
    private var startItem: Timed? = null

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
        startItem = held?.let { project.find(it) }
        val index = project.indexAt(positionMs)
        startVideo = project.clips[index].transformAt(sourceTime(index))
    }

    /** The topmost text or overlay under the finger. */
    private fun layerAt(e: MotionEvent): Long? {
        val x = e.x - screen.left
        val y = e.y - screen.top
        return (project.overlays + project.texts).lastOrNull {
            val view = layerViews[it.id]?.view ?: return@lastOrNull false
            view.visibility == View.VISIBLE &&
                x - view.translationX in 0f..view.width.toFloat() && y - view.translationY in 0f..view.height.toFloat()
        }?.id
    }

    private fun onStageTouch(e: MotionEvent): Boolean {
        if (project.clips.isEmpty()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Only touches that start inside the frame do anything
                val inside = e.x >= screen.left && e.x <= screen.right && e.y >= screen.top && e.y <= screen.bottom
                if (!inside) return false
                if (playing) {
                    pause()
                    return false
                }
                // Text moves only while it is being edited; a selected overlay can always move
                val under = layerAt(e)
                held = under?.takeIf { id ->
                    val item = project.find(id)
                    id == editingId || (id == selected && (item is Overlay || item?.keys?.isNotEmpty() == true))
                }
                moved = false
                anchor(e)
            }
            MotionEvent.ACTION_POINTER_DOWN -> anchor(e)
            MotionEvent.ACTION_POINTER_UP -> anchor(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> drag(e)
            MotionEvent.ACTION_UP -> {
                val tapped = layerAt(e)
                if (moved) Store.save(this, project)
                else if (editingId != null) {}
                else if (tapped != null) select(tapped)
                else if (selected != null) select(null)
                else togglePlay()
            }
        }
        return true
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
            if (held == null && positionMs >= project.videoMs) return
            moved = true
            remember()
        }
        val moveX = (cx - startX) / screen.width
        val moveY = (cy - startY) / screen.height
        when (val item = startItem) {
            is TextLayer, is Overlay -> moveLayer(item, moveX, moveY, zoom)
            else -> setTransform(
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

    private fun moveLayer(item: Timed, moveX: Float, moveY: Float, zoom: Float) {
        val pose = Animations.rest(item, positionMs)
        val x = (pose.x + moveX).coerceIn(0f, 1f)
        val y = (pose.y + moveY).coerceIn(0f, 1f)
        val spot = Follow.between(item.follow, positionMs)
        project = project.replace(
            when {
                item.follow.isNotEmpty() -> when (item) {
                    is TextLayer -> item.copy(
                        followDx = x - spot.first, followDy = y - spot.second,
                        size = (item.size * zoom).coerceIn(24f, 220f)
                    )
                    is Overlay -> item.copy(
                        followDx = x - spot.first, followDy = y - spot.second,
                        scale = (item.scale * zoom).coerceIn(0.1f, 1.5f)
                    )
                    else -> item
                }
                item.keys.isNotEmpty() && item.visibleAt(positionMs) ->
                    item.keyed(Keyframe(0, (pose.zoom * zoom).coerceIn(0.2f, 5f), x, y, alpha = Animations.rest(item, positionMs).alpha), positionMs)
                item is TextLayer -> item.copy(x = x, y = y, size = (item.size * zoom).coerceIn(24f, 220f))
                item is Overlay -> item.copy(x = x, y = y, scale = (item.scale * zoom).coerceIn(0.1f, 1.5f))
                else -> item
            }
        )
    }

    // ---------- Transitions ----------

    private var cutCategory: String? = null

    private fun favoriteCuts(): Set<Int> =
        getSharedPreferences("favorites", MODE_PRIVATE).getStringSet("cuts", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet()

    private fun toggleFavoriteCut(id: Int) {
        val now = favoriteCuts().toMutableSet()
        if (!now.add(id)) now.remove(id)
        getSharedPreferences("favorites", MODE_PRIVATE).edit().putStringSet("cuts", now.map { it.toString() }.toSet()).apply()
    }

    private fun transitionPanel(index: Int) {
        pause()
        closePanel()
        select(null)
        remember()
        openPanel(dp(280))
        fun edit(change: (Clip) -> Clip) {
            replaceClip(index, change(project.clips[index]))
            timeline.project = project
        }
        done()
        var query = ""
        val holder = FrameLayout(this)
        val chips = LinearLayout(this)
        var fixed = 0
        lateinit var showTransitions: () -> Unit

        fun settings() {
            while (panel.childCount > fixed) panel.removeViewAt(panel.childCount - 1)
            val clip = project.clips[index]
            val spec = Transitions.spec(clip.transition) ?: return
            if (spec.direction) {
                val row = LinearLayout(this)
                listOf("چپ", "راست", "بالا", "پایین").forEachIndexed { dir, name ->
                    row.addView(TextView(this).apply {
                        text = name
                        textSize = 13f
                        val on = clip.transitionDir == dir
                        setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
                        background = rounded(if (on) 0xFF5B3BA8.toInt() else SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
                        setPadding(dp(14), dp(6), dp(14), dp(6))
                        setOnClickListener {
                            edit { it.copy(transitionDir = dir) }
                            settings()
                            previewCut(index)
                        }
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6); topMargin = dp(6) })
                }
                panel.addView(label("جهت"))
                panel.addView(row)
            }
            slider("شدت", 0, 100, (clip.transitionAmount * 100).roundToInt(), onRelease = { previewCut(index) }) { v ->
                edit { it.copy(transitionAmount = v / 100f) }
            }
            slider("تندی حرکت", 0, 100, (clip.transitionPower * 100).roundToInt(), onRelease = { previewCut(index) }) { v ->
                edit { it.copy(transitionPower = v / 100f) }
            }
            slider("مدت", 1, 10, clip.transitionMs / 100, ::seconds, { previewCut(index) }) { v ->
                edit { it.copy(transitionMs = v * 100) }
            }
        }

        fun showChips() {
            chips.removeAllViews()
            fun chip(name: String, value: String?) = chips.addView(TextView(this).apply {
                text = name
                textSize = 13f
                val on = cutCategory == value
                setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
                background = rounded(if (on) 0xFF5B3BA8.toInt() else SURFACE, 16).apply { setStroke(dp(1), 0x44C9A6FF) }
                setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener {
                    cutCategory = value
                    showChips()
                    showTransitions()
                }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
            chip("همه", null)
            chip("⭐", "⭐")
            Transitions.categories.forEach { chip(it, it) }
        }

        showTransitions = {
            holder.removeAllViews()
            val favorites = favoriteCuts()
            val found = Transitions.specs.filter { spec ->
                (query.isBlank() || spec.name.contains(query.trim())) &&
                    (cutCategory == null || (cutCategory == "⭐" && spec.id in favorites) || spec.category == cutCategory)
            }
            val ids = (if (query.isBlank() && cutCategory == null) listOf(0) else emptyList()) + found.map { it.id }
            val views = ids.map { id ->
                Card(this, if (id == 0) "بدون" else Transitions.spec(id)!!.name, Card.transition(id)).apply {
                    chosen = id == project.clips[index].transition
                }
            }
            views.forEachIndexed { i, card ->
                card.setOnClickListener {
                    views.forEach { it.chosen = false }
                    card.chosen = true
                    edit { it.copy(transition = ids[i]) }
                    settings()
                    previewCut(index)
                }
                if (ids[i] != 0) card.setOnLongClickListener {
                    toggleFavoriteCut(ids[i])
                    toast(if (ids[i] in favoriteCuts()) "به علاقه‌مندی‌ها اضافه شد" else "از علاقه‌مندی‌ها برداشته شد")
                    if (cutCategory == "⭐") showTransitions()
                    true
                }
            }
            val row = LinearLayout(this)
            views.forEach { row.addSpaced(it) }
            holder.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        panel.addView(searchField("جستجوی ترنزیشن…") { query = it; showTransitions() },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) })
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })
        panel.addView(holder)
        fixed = panel.childCount
        showChips()
        showTransitions()
        settings()
        seek(project.startOf(index))
    }

    private fun previewCut(index: Int) {
        val cut = project.startOf(index)
        playRange(cut - 800, cut + project.clips[index].transitionMs + 400)
    }

    // ---------- Text ----------

    /** With no id a new text is added. */
    private fun textDialog(id: Long?) {
        val old = project.texts.find { it.id == id }
        if (old?.meta?.locked == true) return toast("این لایه قفل است")
        val input = EditText(this).apply {
            setText(old?.content.orEmpty())
            hint = "متن را اینجا بنویس"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(0x22C9A6FF, 14).apply { setStroke(dp(1), 0x66C9A6FF) }
        }
        // A box of fixed size, so it does not shrink or grow while typing
        val box = FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(input, FrameLayout.LayoutParams(MATCH_PARENT, dp(150)))
        AlertDialog.Builder(this)
            .setTitle(if (old == null) "متن جدید" else "ویرایش متن")
            .setView(box)
            .setPositiveButton("تأیید") { _, _ ->
                val content = input.text.toString().trim()
                if (content.isEmpty()) return@setPositiveButton
                remember()
                val layer = if (old != null) old.copy(content = content) else {
                    val (at, end) = newSpan()
                    // New texts start a little higher each time so they do not hide each other
                    withFollow(TextLayer(content, newId(), at, end, y = 0.82f - (project.texts.size % 6) * 0.12f)) as TextLayer
                }
                project = if (old == null) project.add(layer) else project.replace(layer)
                timeline.project = project
                Store.save(this, project)
                textPanel(layer.id)
            }
            .setNegativeButton("انصراف") { _, _ -> pendingFollow = null }
            .setOnCancelListener { pendingFollow = null }
            .show()
    }

    /** A new layer that is to follow the subject gets its place and time from the track. */
    private fun withFollow(item: Timed): Timed {
        val f = pendingFollow ?: return item
        pendingFollow = null
        val end = if (item is Overlay && item.isVideo) minOf(f.start + (item.endMs - item.atMs), f.end) else f.end
        return when (item) {
            is TextLayer -> item.copy(atMs = f.start, endMs = f.end, follow = f.keys)
            is Overlay -> item.copy(atMs = f.start, endMs = end, follow = f.keys, scale = 0.3f)
            else -> item
        }
    }

    /** Three seconds from the playhead, kept inside the video where possible. */
    private fun newSpan(longest: Long = 3000): Pair<Long, Long> {
        val at = if (positionMs > project.videoMs - 500) maxOf(0, project.videoMs - longest) else positionMs
        return at to minOf(at + longest, maxOf(project.videoMs, at + 500))
    }

    private fun editText(edit: (TextLayer) -> TextLayer) {
        val layer = project.texts.find { it.id == editingId } ?: return
        project = project.replace(edit(layer))
        updatePreview()
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        setTextColor(0xFFC9B8E8.toInt())
        textSize = 13f
        setPadding(dp(2), dp(8), 0, dp(4))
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
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
            setStroke(dp(2), 0x88FFFFFF.toInt())
        }
        width = dp(38)
        height = dp(38)
        setOnClickListener { action() }
    }

    private fun textPanel(id: Long) {
        val layer = project.texts.find { it.id == id } ?: return
        if (layer.meta.locked) return toast("این لایه قفل است")
        pause()
        // The text must be on screen while it is edited
        if (!layer.visibleAt(positionMs)) seek(layer.atMs)
        selected = id
        timeline.selected = id
        editChip.visibility = View.GONE
        editingId = id
        remember()
        textTabs(id)
    }

    private fun tabChip(name: String, on: Boolean, action: () -> Unit) = TextView(this).apply {
        text = name
        textSize = 14f
        gravity = Gravity.CENTER
        setTextColor(if (on) Color.WHITE else 0xFFC9B8E8.toInt())
        typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        background = if (on) GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, 0xFFB43C9E.toInt()))
            .apply { cornerRadius = dp(20).toFloat() }
        else rounded(0xFF241A36.toInt(), 20)
        setPadding(dp(16), dp(8), dp(16), dp(8))
        setOnClickListener { action() }
    }

    private var textSub = 0
    private val textSamples = HashMap<String, Bitmap>()

    private fun sample(key: String, layer: TextLayer) = textSamples.getOrPut(key) { TextRender.bitmap(this, layer, 360) }

    /** A small rounded picture with a name under it; the chosen one has a bright border. */
    private fun textTile(picture: Bitmap?, caption: String, on: Boolean, none: Boolean = false, height: Int = 58, action: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val face: View = if (none) TextView(this).apply {
            text = "⊘"
            textSize = 26f
            setTextColor(0xFFC9B8E8.toInt())
            gravity = Gravity.CENTER
        } else ImageView(this).apply {
            setImageBitmap(picture)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        face.background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(0xFF2A2236.toInt())
            if (on) setStroke(dp(2), 0xFF3DE0D0.toInt())
        }
        box.addView(face, LinearLayout.LayoutParams(MATCH_PARENT, dp(height)))
        box.addView(TextView(this).apply {
            text = caption
            textSize = 10f
            maxLines = 1
            setTextColor(if (on) Color.WHITE else 0xFFB9AED0.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, 0)
        })
        box.setOnClickListener { action() }
        return box
    }

    private fun grid(views: List<View>, columns: Int = 4) {
        for (rowViews in views.chunked(columns)) {
            val row = LinearLayout(this)
            for (view in rowViews) {
                row.addView(view, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            repeat(columns - rowViews.size) { row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f)) }
            panel.addView(row)
        }
    }

    /** One tab of the text panel: a single tappable label with its icon, the chosen one is marked underneath. */
    private fun mainTab(name: String, on: Boolean, action: () -> Unit): View = TextView(this).apply {
        gravity = Gravity.CENTER
        setPadding(0, dp(8), 0, dp(8))
        IconLabels.set(this, name, if (on) Color.WHITE else 0xFF9C93B3.toInt(), 24)
        contentDescription = name
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            setColor(if (on) 0x333DE0D0 else 0)
            setStroke(if (on) dp(2) else 0, if (on) 0xFF3DE0D0.toInt() else 0)
        }
        setOnClickListener { action() }
    }

    private fun textTabs(id: Long) {
        stopTemplates()
        val layer = project.texts.find { it.id == id } ?: return
        openPanel(dp(400), 0.5f)
        // The timeline is not needed while the look is set, so the picture gets the room
        timeline.visibility = View.GONE
        editingId = id
        // The text itself is written right here, then the tabs change how it looks
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val input = EditText(this).apply {
            setText(layer.content)
            setTextColor(Color.WHITE)
            setHintTextColor(0xFF9C93B3.toInt())
            hint = "متن را بنویس"
            textSize = 15f
            maxLines = 3
            background = rounded(0xFF2A2236.toInt(), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    val now = s.toString()
                    if (project.texts.find { it.id == id }?.content != now) editText { it.copy(content = now.ifEmpty { " " }) }
                }
            })
        }
        top.addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        top.addView(button("✓", primary = true) {
            closePanel()
            select(null)
        })
        top.addView(button("حذف") {
            project = project.remove(id)
            closePanel()
            select(null)
            refresh()
        }.apply { setTextColor(0xFFFF6B88.toInt()) })
        panel.addView(top, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
        val tabs = LinearLayout(this)
        TEXT_MAIN.forEachIndexed { i, name ->
            tabs.addView(
                mainTab(name, i == textTab) { textTab = i; textSub = 0; textTabs(id) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            )
        }
        panel.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        val base = TextLayer("متن", 0, 0, 1000, size = 52f)
        when (textTab) {
            0 -> grid(
                listOf(textTile(null, "بدون", layer.style == 0, none = true, height = 72) { editText { TextStyles.plain(it) }; textTabs(id) }) +
                    TextStyles.styles.withIndex().filter { !it.value.live && TextStyles.listed(it.index) }.map { (i, look) ->
                        textTile(sample("style$i", TextStyles.apply(base, i)), look.name, layer.style == i + 1, height = 72) {
                                editText { TextStyles.apply(it, i) }
                            textTabs(id)
                        }
                    },
                3
            )
            1 -> {
                button("افزودن فونت") { fontDone = { textTabs(id) }; fontPicker.launch(UserFonts.MIME) }
                    .also { panel.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
                grid(
                    TextRender.fontChoices(this).map { (i, name) ->
                        textTile(sample("font$i", base.copy(font = i)), name, layer.font == i) {
                            editLook { it.copy(font = i) }; textTabs(id)
                        }
                    },
                    3
                )
            }
            4 -> Templates.all.chunked(2).forEach { pair ->
                val row = LinearLayout(this)
                pair.forEach { t ->
                    row.addView(templateTile(t) {
                        editText { TextStyles.apply(it, t.style) }
                        textTabs(id)
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                }
                if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                panel.addView(row)
            }
            else -> {
                val subs = if (textTab == 2) listOf("ورود", "خروج", "حرکت") else listOf("اندازه", "رنگ", "حاشیه", "بک‌گراند", "سایه")
                strip(subs.mapIndexed { i, name -> tabChip(name, i == textSub) { textSub = i; textTabs(id) } })
                legacyTab(id, layer, if (textTab == 2) 7 + textSub else textSub)
            }
        }
        updatePreview()
    }

    /** Changing the look by hand takes a ready style off first, so the change shows on the picture. */
    private fun editLook(edit: (TextLayer) -> TextLayer) = editText { layer ->
        edit(if (layer.style != 0) TextStyles.plain(layer) else layer)
    }

    private fun legacyTab(id: Long, layer: TextLayer, legacy: Int) {
        when (legacy) {
            0 -> {
                slider("اندازه", 24, 220, layer.size.roundToInt()) { v -> editLook { it.copy(size = v.toFloat()) } }
            }
            1 -> {
                panel.addView(label("رنگ متن"))
                colorRow(listOf(), { it.color }) { c -> editLook { it.copy(color = c) } }
            }
            2 -> {
                panel.addView(label("رنگ حاشیه"))
                colorRow(listOf(0), { it.stroke }) { c -> editLook { it.copy(stroke = c) } }
                slider("ضخامت حاشیه", 2, 40, (layer.strokeWidth * 100).roundToInt()) { v ->
                    editLook { it.copy(strokeWidth = v / 100f) }
                }
            }
            3 -> {
                panel.addView(label("رنگ پس‌زمینه"))
                colorRow(listOf(0, 0x99000000.toInt()), { it.background }) { c -> editLook { it.copy(background = c) } }
                slider("فاصله از متن", 5, 80, (layer.bgPadding * 100).roundToInt()) { v ->
                    editLook { it.copy(bgPadding = v / 100f) }
                }
                slider("گردی گوشه‌ها", 0, 100, (layer.bgRadius * 100).roundToInt()) { v ->
                    editLook { it.copy(bgRadius = v / 100f) }
                }
            }
            4 -> {
                panel.addView(label("رنگ سایه"))
                colorRow(listOf(0), { it.shadow }) { c -> editLook { it.copy(shadow = c) } }
                slider("نرمی سایه", 0, 100, (layer.shadowBlur * 100).roundToInt()) { v ->
                    editLook { it.copy(shadowBlur = v / 100f) }
                }
                slider("جابه‌جایی افقی", 0, 100, (layer.shadowX / 0.3f * 100 + 50).roundToInt()) { v ->
                    editLook { it.copy(shadowX = (v - 50) / 100f * 0.3f) }
                }
                slider("جابه‌جایی عمودی", 0, 100, (layer.shadowY / 0.3f * 100 + 50).roundToInt()) { v ->
                    editLook { it.copy(shadowY = (v - 50) / 100f * 0.3f) }
                }
            }
            6 -> {
                strip(TextRender.fontChoices(this).map { (i, name) ->
                    button(name) { editLook { it.copy(font = i) } }.apply { typeface = TextRender.typeface(this@MainActivity, i) }
                })
            }
            7, 8 -> animationTab(id, legacy == 8, layer)
            else -> {
                cards(TextMotion.names, layer.motion, { if (it == 0) Card.none() else Card.textMotion(it) }) { k ->
                    editText { it.copy(motion = k) }
                    val now = project.texts.find { it.id == id } ?: return@cards
                    playRange(now.atMs, minOf(now.endMs, now.atMs + 2500))
                }
                slider("شدت", 0, 100, (layer.motionPower * 100).roundToInt()) { v -> editText { it.copy(motionPower = v / 100f) } }
                slider("سرعت", 0, 100, (layer.motionSpeed * 100).roundToInt()) { v -> editText { it.copy(motionSpeed = v / 100f) } }
            }
        }
        updatePreview()
    }

    private fun animationTab(id: Long, leaving: Boolean, layer: TextLayer) {
        val names = if (leaving) Animations.outNames else Animations.inNames
        val kind = if (leaving) layer.animOut else layer.animIn
        panel.addView(label("${if (leaving) "انیمیشن خروج" else "انیمیشن ورود"}: ${names[kind]}"))
        panel.addView(
            button("باز کردن صفحه انیمیشن‌ها ▸", primary = true) { animationDialog(id, leaving) },
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
        )
        if (leaving) {
            slider("مدت خروج", 2, 15, layer.outMs / 100, ::seconds, { showAnimation(id, true) }) { v ->
                editText { it.copy(outMs = v * 100) }
            }
            slider("شدت خروج", 0, 100, (layer.outPower * 100).roundToInt(), onRelease = { showAnimation(id, true) }) { v ->
                editText { it.copy(outPower = v / 100f) }
            }
        } else {
            slider("مدت ورود", 2, 15, layer.inMs / 100, ::seconds, { showAnimation(id, false) }) { v ->
                editText { it.copy(inMs = v * 100) }
            }
            slider("شدت ورود", 0, 100, (layer.inPower * 100).roundToInt(), onRelease = { showAnimation(id, false) }) { v ->
                editText { it.copy(inPower = v / 100f) }
            }
        }
    }

    /** A whole page of animations, sorted by kind. */
    private fun animationDialog(id: Long, leaving: Boolean) {
        val layer = project.texts.find { it.id == id } ?: return
        val names = if (leaving) Animations.outNames else Animations.inNames
        val chosen = if (leaving) layer.animOut else layer.animIn
        val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(INK)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(this).apply {
            text = if (leaving) "انیمیشن‌های خروج" else "انیمیشن‌های ورود"
            setTextColor(Color.WHITE)
            textSize = 20f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(button("بستن") { dialog.dismiss() })
        page.addView(head)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Animations.categories.forEach { (title, kinds) ->
            list.addView(TextView(this).apply {
                text = title
                setTextColor(0xFFC9B2FF.toInt())
                textSize = 15f
                setPadding(0, dp(14), 0, dp(4))
            })
            val row = LinearLayout(this)
            kinds.forEach { k ->
                val card = Card(this, names[k], Card.textAnimation(k, leaving)).apply { this.chosen = k == chosen }
                card.setOnClickListener {
                    editText { if (leaving) it.copy(animOut = k) else it.copy(animIn = k) }
                    dialog.dismiss()
                    textTabs(id)
                    if (k != 0) showAnimation(id, leaving)
                }
                row.addView(card)
            }
            list.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(row)
            })
        }
        page.addView(ScrollView(this).apply { addView(list) }, MATCH_PARENT, 0)
        (page.getChildAt(page.childCount - 1).layoutParams as LinearLayout.LayoutParams).weight = 1f
        dialog.setContentView(page)
        dialog.show()
    }

    private fun colorRow(extra: List<Int>, current: (TextLayer) -> Int, apply: (Int) -> Unit) {
        val custom = button("＋ دلخواه") {
            val now = project.texts.find { it.id == editingId }?.let(current) ?: -1
            colorDialog(now, apply)
        }
        strip(listOf<View>(custom) + (extra + COLORS).map { c -> swatch(c) { apply(c) } })
    }

    /** Hue, saturation, brightness and opacity sliders with a sample of the result. */
    private fun colorDialog(start: Int, apply: (Int) -> Unit) {
        val begin = if (start == 0) 0xFF8E5CFF.toInt() else start
        val hsv = FloatArray(3).also { Color.colorToHSV(begin, it) }
        var alpha = Color.alpha(begin)
        val sample = View(this)
        fun colour() = Color.HSVToColor(alpha, hsv)
        fun show() { sample.background = rounded(colour()) }
        show()

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        box.addView(sample, MATCH_PARENT, dp(44))
        fun row(title: String, max: Int, value: Int, set: (Int) -> Unit) {
            box.addView(label(title))
            val bar = SeekBar(this).apply {
                this.max = max
                progress = value
                layoutDirection = View.LAYOUT_DIRECTION_LTR
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                    set(progress)
                    show()
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            box.addView(bar, MATCH_PARENT, WRAP_CONTENT)
        }
        row("رنگ", 360, hsv[0].toInt()) { hsv[0] = it.toFloat() }
        row("غلظت", 100, (hsv[1] * 100).toInt()) { hsv[1] = it / 100f }
        row("روشنایی", 100, (hsv[2] * 100).toInt()) { hsv[2] = it / 100f }
        row("شفافیت", 255, alpha) { alpha = it }

        AlertDialog.Builder(this)
            .setTitle("رنگ دلخواه")
            .setView(box)
            .setPositiveButton("تأیید") { _, _ -> apply(colour()) }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /** Plays the start or end of a text so the chosen animation can be seen. */
    private fun showAnimation(id: Long, leaving: Boolean) {
        val layer = project.texts.find { it.id == id } ?: return
        val length = (if (leaving) layer.outMs else layer.inMs) + 400L
        val from = if (leaving) maxOf(layer.atMs, layer.endMs - length) else layer.atMs
        playRange(from, minOf(from + length, layer.endMs - 20))
    }

    // ---------- Editing ----------

    private fun select(id: Long?, jump: Boolean = true) {
        selected = id
        timeline.selected = id
        val item = id?.let { project.find(it) }
        if (item is Fx) IconLabels.show(editChip, R.drawable.ic_settings, "تنظیم افکت", Color.WHITE)
        else IconLabels.show(editChip, R.drawable.ic_edit, "ویرایش متن", Color.WHITE)
        editChip.visibility = if (item is TextLayer || item is Fx) View.VISIBLE else View.GONE
        // Jump to the item so it can be seen
        if (jump && (item is TextLayer || item is Overlay) && !item.visibleAt(positionMs)) seek(item.atMs)
        updatePreview()
    }

    private fun currentIndex(): Int? {
        if (project.clips.isEmpty()) {
            toast("اول یک ویدیو اضافه کن")
            return null
        }
        return project.indexAt(positionMs)
    }

    private fun sourceTime(index: Int): Long {
        val clip = project.clips[index]
        val local = clip.srcFromLocal(positionMs - project.startOf(index))
        return (clip.startMs + local).coerceIn(clip.startMs, clip.endMs)
    }

    private fun remember() {
        history.addLast(project)
        if (history.size > 30) history.removeFirst()
        future.clear()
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

    /**
     * One button, two directions: a video bar of the main timeline goes down to a layer row and becomes an
     * added video; an added video that is chosen goes back to the main timeline.
     */
    private fun moveVideoLane() {
        val item = selected?.let { project.find(it) }
        if (item is Overlay) {
            if (!item.isVideo) return toast("فقط ویدیو به نوار اصلی می‌رود، عکس نمی‌رود")
            if (lockedItem(item)) return
            return overlayToMain(item)
        }
        clipToOverlay()
    }

    private fun clipToOverlay() {
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        if (project.clips.size < 2) return toast("حداقل یک ویدیو باید روی نوار اصلی بماند")
        val turned = clip.rotation % 180 != 0
        val width = if (turned) clip.height else clip.width
        val height = if (turned) clip.width else clip.height
        val (canvasWidth, canvasHeight) = project.canvasSize()
        val at = project.startOf(index)
        val fit = minOf(1f, canvasHeight.toFloat() * width / (canvasWidth.toFloat() * height))
        // The position and zoom before the first keyframe become the place of the layer; the keyframes keep their times
        val base = clip.base
        val overlay = Overlay(
            newId(), clip.uri, !clip.photo, !clip.photo, width, height,
            if (clip.photo) Long.MAX_VALUE else clip.sourceDurationMs, at, at + clip.lengthMs, if (clip.photo) 0 else clip.startMs,
            0.5f + base.x, 0.5f + base.y, fit * base.zoom, clip.volume,
            clip.keyframes.map { it.copy(x = 0.5f + it.x, y = 0.5f + it.y) }, clip.volumeKeys,
            chroma = clip.chroma, speed = clip.speed, velocity = clip.velocity, cutout = clip.cutout, adjust = clip.adjust
        )
        change(project.copy(clips = project.clips.filterIndexed { i, _ -> i != index }, overlays = project.overlays + overlay))
        select(overlay.id, jump = false)
        toast("به لایه‌ی پایین رفت؛ برای برگرداندن، انتخابش کن و دوباره «انتقال» را بزن")
    }

    private fun overlayToMain(overlay: Overlay) {
        val length = overlay.endMs - overlay.atMs
        val (canvasWidth, canvasHeight) = project.canvasSize()
        val fit = minOf(1f, canvasHeight.toFloat() * overlay.width / (canvasWidth.toFloat() * overlay.height))
        val base = Keyframe(0, zoom = if (fit > 0f) overlay.scale / fit else 1f, x = overlay.x - 0.5f, y = overlay.y - 0.5f)
        val moves = overlay.keys.map { it.copy(x = it.x - 0.5f, y = it.y - 0.5f) }
        val clip = if (!overlay.isVideo) {
            Clip(
                overlay.uri, 600_000, overlay.width, overlay.height, 0, length,
                keyframes = moves, base = base, chroma = overlay.chroma, photo = true, adjust = overlay.adjust
            )
        } else {
            Clip(
                overlay.uri, overlay.limitMs, overlay.width, overlay.height, overlay.fromMs,
                (overlay.fromMs + (length * overlay.speed).toLong()).coerceAtMost(overlay.limitMs),
                overlay.speed, overlay.volume, 0, false, moves, base, 0, 300, 0.35f, overlay.velocity,
                overlay.volumeKeys, overlay.cutout, overlay.chroma, adjust = overlay.adjust
            )
        }
        // It goes in at the join of the main videos that is nearest to where it started
        var at = project.clips.size
        var gap = Long.MAX_VALUE
        for (i in 0..project.clips.size) {
            val distance = abs(project.startOf(i) - overlay.atMs)
            if (distance < gap) {
                gap = distance
                at = i
            }
        }
        select(null)
        change(project.remove(overlay.id).copy(clips = project.clips.toMutableList().also { it.add(at, clip) }))
        seek(project.startOf(at))
        toast("به نوار اصلی برگشت")
    }

    private fun split() {
        val item = selected?.let { project.find(it) }
        if (item != null) {
            if (item.meta.locked) return toast("این لایه قفل است")
            if (positionMs - item.atMs < 200 || item.endMs - positionMs < 200) {
                return toast("خط سفید را به وسط نوار انتخاب‌شده ببر")
            }
            val first = item.retimed(item.atMs, positionMs, item.fromMs)
            val second = item.retimed(positionMs, item.endMs, item.localTime(positionMs), newId())
            change(project.replace(first).add(second))
            select(second.id)
            return
        }
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        val at = sourceTime(index)
        if (positionMs >= project.videoMs || at - clip.startMs < 200 || clip.endMs - at < 200) {
            return toast("خط سفید را به وسط تکه ببر، یا آهنگ را انتخاب کن")
        }
        val clips = project.clips.toMutableList()
        clips[index] = clip.copy(endMs = at)
        clips.add(index + 1, clip.copy(startMs = at, transition = 0))
        change(project.copy(clips = clips))
    }

    /** The sound of the video piece under the white line becomes a song bar; the piece itself goes quiet. */
    private fun videoToSound() {
        val index = currentIndex() ?: return toast("اول یک ویدیو اضافه کن")
        val clip = project.clips[index]
        if (clip.photo) return toast("عکس صدا ندارد")
        if (clip.volume <= 0f && clip.volumeKeys.isEmpty()) return toast("صدای این تکه قبلاً جدا شده")
        val at = project.startOf(index)
        val sound = Sound(newId(), clip.uri, clip.sourceDurationMs, at, at + clip.lengthMs, clip.startMs, clip.volume)
        val clips = project.clips.toMutableList()
        clips[index] = clip.copy(volume = 0f, volumeKeys = emptyList())
        change(project.copy(clips = clips).add(sound))
        select(sound.id)
        toast(if (clip.speed != 1f) "صدا جدا شد (با سرعت عادی پخش می‌شود)" else "صدا جدا شد و روی نوار آهنگ آمد")
    }

    /** Stops the picture of the video piece for 2 seconds: the frame under the white line becomes a picture in between. */
    private fun freezeFrame() {
        val index = currentIndex() ?: return toast("اول یک ویدیو اضافه کن")
        val clip = project.clips[index]
        if (clip.photo || positionMs >= project.videoMs) return toast("خط سفید را روی یک ویدیو ببر")
        val at = sourceTime(index)
        pause()
        loading.visibility = View.VISIBLE
        thread {
            val result = runCatching {
                val retriever = MediaMetadataRetriever()
                val bitmap = try {
                    retriever.setDataSource(this, clip.uri)
                    retriever.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST)!!
                } finally {
                    runCatching { retriever.release() }
                }
                val file = java.io.File(filesDir, "freeze_${newId()}.jpg")
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                Triple(Uri.fromFile(file), bitmap.width, bitmap.height)
            }
            runOnUiThread {
                loading.visibility = View.GONE
                result.fold({ (uri, w, h) ->
                    val still = Clip(
                        uri, 600_000, w, h, 0, 2000, rotation = clip.rotation, photo = true,
                        adjust = clip.adjust, base = clip.base.copy(timeMs = 0)
                    )
                    val clips = project.clips.toMutableList()
                    val place: Int
                    if (at - clip.startMs < 200) place = index
                    else if (clip.endMs - at < 200) place = index + 1
                    else {
                        clips[index] = clip.copy(endMs = at)
                        clips.add(index + 1, clip.copy(startMs = at, transition = 0))
                        place = index + 1
                    }
                    clips.add(place, still)
                    positionMs = project.startOf(index).let { start ->
                        // The white line goes to the start of the frozen picture
                        start + clips.take(place).sumOf { it.lengthMs } - clips.take(index).sumOf { it.lengthMs }
                    }
                    change(project.copy(clips = clips))
                    toast("فریم ثابت شد. لبه‌ها را بکش تا مدتش تغییر کند")
                }, { toast("فریم گرفته نشد") })
            }
        }
    }

    /** Copies the chosen text, picture, video, song or effect to the white line. */
    private fun copyItem() {
        val items = targets()
        if (items.isEmpty()) {
            // No bar is chosen: the video piece under the white line is copied, right after itself
            if (project.clips.isEmpty() || positionMs >= project.videoMs) return toast("اول یک متن، آهنگ، افکت، عکس یا ویدیو را انتخاب کن")
            val index = project.indexAt(positionMs)
            val clips = project.clips.toMutableList()
            clips.add(index + 1, clips[index].copy(transition = 0))
            change(project.copy(clips = clips))
            return
        }
        val first = items.minOf { it.atMs }
        val groups = HashMap<Long, Long>()
        var next = project
        var last: Timed? = null
        for (item in items) {
            val at = positionMs + item.atMs - first
            val moved = item.retimed(at, at + item.endMs - item.atMs, item.fromMs, newId())
            val group = if (item.meta.group == 0L) 0L else groups.getOrPut(item.meta.group) { newId() }
            val copy = moved.withMeta(item.meta.copy(group = group, locked = false))
            next = next.add(copy)
            last = copy
        }
        change(next)
        clearMulti()
        select(last?.id, jump = false)
        toast(if (items.size == 1) "کپی شد، روی خط سفید گذاشته شد" else "${items.size} لایه کپی شد")
    }

    private fun delete() {
        val items = targets()
        if (items.isNotEmpty()) {
            val removable = items.filter { !it.meta.locked }
            if (removable.isEmpty()) return toast("این لایه قفل است")
            select(null)
            clearMulti()
            change(removable.fold(project) { p, item -> p.remove(item.id) })
            if (removable.size < items.size) toast("لایه‌های قفل‌شده حذف نشدند")
            return
        }
        val index = currentIndex() ?: return
        change(project.copy(clips = project.clips.filterIndexed { i, _ -> i != index }))
    }

    private fun undo() {
        val previous = history.removeLastOrNull() ?: return toast("چیزی برای برگشت نیست")
        future.addLast(project)
        project = previous
        select(null)
        refresh()
    }

    private fun redo() {
        val next = future.removeLastOrNull() ?: return toast("چیزی برای جلو رفتن نیست")
        history.addLast(project)
        project = next
        select(null)
        refresh()
    }

    // ---------- Importing ----------

    private fun duration(retriever: MediaMetadataRetriever) =
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()

    /** Width and height as the video is shown. */
    private fun videoSize(retriever: MediaMetadataRetriever): Pair<Int, Int> {
        fun read(key: Int) = retriever.extractMetadata(key)!!.toInt()
        val width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        val turn = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        return if (turn == "90" || turn == "270") height to width else width to height
    }

    /** Copies the file in the background, reads it, then adds it on the main thread. */
    private fun <T> importFile(uri: Uri, read: (Uri, MediaMetadataRetriever) -> T, add: (T) -> Unit) {
        loading.visibility = View.VISIBLE
        thread {
            val retriever = MediaMetadataRetriever()
            val result = runCatching { read(Media.import(this, uri)!!, retriever) }
            runCatching { retriever.release() }
            runOnUiThread {
                loading.visibility = View.GONE
                result.fold(add) { toast("وارد نشد. نوع فایل و حافظه‌ی گوشی را بررسی کن") }
            }
        }
    }

    private fun addVideo(uri: Uri) = importFile(uri, { local, retriever ->
        retriever.setDataSource(this, local)
        val (width, height) = videoSize(retriever)
        Clip(local, duration(retriever), width, height)
    }) { clip ->
        // Show the new clip straight away
        positionMs = project.videoMs
        select(null)
        change(project.copy(clips = project.clips + clip))
    }

    /** A picture on the main line lasts 3 seconds; it can be cut and stretched like a video. */
    private fun addMainPhoto(uri: Uri) = importFile(uri, { local, _ ->
        val picture = Media.picture(this, local, 2160)
        Clip(local, 600_000, picture.width, picture.height, 0, 3000, photo = true)
    }) { clip ->
        positionMs = project.videoMs
        select(null)
        change(project.copy(clips = project.clips + clip))
    }

    private fun addSound(uri: Uri) = importFile(uri, { local, retriever ->
        retriever.setDataSource(this, local)
        local to duration(retriever)
    }) { (local, length) ->
        val at = if (positionMs >= project.videoMs) 0 else positionMs
        val sound = Sound(newId(), local, length, at, at + length)
        change(project.add(sound))
        select(sound.id)
    }

    private fun addOverlay(uri: Uri, isVideo: Boolean) {
        importFile(uri, { local, retriever ->
            val (at, end) = newSpan()
            if (isVideo) {
                retriever.setDataSource(this, local)
                val (width, height) = videoSize(retriever)
                val length = duration(retriever)
                val sound = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                Overlay(newId(), local, true, sound, width, height, length, at, at + length)
            } else {
                val picture = Media.picture(this, local, 2160)
                Overlay(newId(), local, false, false, picture.width, picture.height, Long.MAX_VALUE, at, end)
            }
        }) { overlay ->
            val placed = withFollow(overlay)
            change(project.add(placed))
            select(overlay.id)
            if (placed.follow.isNotEmpty()) seek(placed.atMs)
        }
    }

    // ---------- Choosing a subject, removing the background ----------

    private var adjustTarget: Long? = null

    private fun currentAdjust(): Adjust {
        val overlay = adjustTarget?.let { project.find(it) } as? Overlay
        return (if (overlay != null) overlay.adjust else currentIndex()?.let { project.clips[it].adjust }) ?: Adjust()
    }

    private fun editAdjust(edit: (Adjust) -> Adjust) {
        val overlay = adjustTarget?.let { project.find(it) } as? Overlay
        if (overlay != null) {
            project = project.copy(overlays = project.overlays.map {
                if (it.id == overlay.id) it.copy(adjust = edit(it.adjust ?: Adjust()).takeIf { a -> !a.isNeutral }) else it
            })
        } else {
            val index = currentIndex() ?: return
            replaceClip(index, project.clips[index].copy(adjust = edit(project.clips[index].adjust ?: Adjust()).takeIf { a -> !a.isNeutral }))
        }
        updatePreview()
    }

    /** Light and colour of the chosen picture or added video, or else of the main video piece under the white line. */
    private fun adjustPanel(first: Boolean = true) {
        if (first) {
            val picked = selected?.let { project.find(it) }
            if (picked != null && picked !is Overlay) return toast("یک ویدیو یا عکس را انتخاب کن")
            if (lockedItem(picked)) return
            adjustTarget = (picked as? Overlay)?.id
            if (adjustTarget == null && currentIndex() == null) return toast("اول یک ویدیو اضافه کن")
            remember()
        }
        val now = currentAdjust()
        openPanel(dp(430), 0.62f)
        // Head: the name with a line of colour under it, and the two buttons
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "تنظیم رنگ"
                textSize = 18f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(View(this@MainActivity).apply {
                background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, 0xFFB43C9E.toInt(), RED)).apply { cornerRadius = dp(2).toFloat() }
            }, LinearLayout.LayoutParams(dp(64), dp(3)).apply { topMargin = dp(3) })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(button("از اول") {
            editAdjust { Adjust() }
            adjustPanel(false)
        })
        head.addView(button("تأیید ✓", primary = true) {
            closePanel()
            refresh()
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(6) })
        panel.addView(head)
        panel.addView(label("حالت آماده"))
        val tiles = LinearLayout(this)
        Adjust.presets.forEach { (name, preset) ->
            tiles.addView(PresetTile(this, name, preset, preset == now).apply {
                setOnClickListener {
                    editAdjust { preset }
                    adjustPanel(false)
                }
            })
        }
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tiles)
        })
        fun section(title: String, rows: List<Triple<String, Float, Pair<IntArray, (Adjust, Float) -> Adjust>>>) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(0xFF1A1229.toInt(), 18).apply { setStroke(dp(1), 0x338E5CFF) }
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
            card.addView(TextView(this).apply {
                text = title
                textSize = 12f
                setTextColor(0xFFC9A6FF.toInt())
            })
            for ((name, value, spec) in rows) {
                val (colors, change) = spec
                card.addView(gradientSlider(this, name, (value * 100).roundToInt(), colors,
                    { v -> editAdjust { change(it, v / 100f) } },
                    {
                        editAdjust { change(it, 0f) }
                        adjustPanel(false)
                    }))
            }
            panel.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
        }
        fun row(name: String, value: Float, vararg colors: Long, change: (Adjust, Float) -> Adjust) =
            Triple(name, value, colors.map { it.toInt() }.toIntArray() to change)
        section("نور", listOf(
            row("نور", now.brightness, 0xFF0B0B10, 0xFFFFFFFF) { a, v -> a.copy(brightness = v) },
            row("نوردهی", now.exposure, 0xFF1B1B2E, 0xFFFFF2B0) { a, v -> a.copy(exposure = v) },
            row("کنتراست", now.contrast, 0xFF8A8A8A, 0xFF111111, 0xFFFFFFFF) { a, v -> a.copy(contrast = v) },
            row("محو شدن سیاهی", now.fade, 0xFF000000, 0xFF8A8AA0) { a, v -> a.copy(fade = v) }
        ))
        section("رنگ", listOf(
            row("شدت رنگ", now.saturation, 0xFF8A8A8A, 0xFFFF3B5C, 0xFFFFB02E) { a, v -> a.copy(saturation = v) },
            row("دما (سرد تا گرم)", now.warmth, 0xFF3DA5FF, 0xFFFFFFFF, 0xFFFF9A3D) { a, v -> a.copy(warmth = v) },
            row("تینت (سبز تا بنفش)", now.tint, 0xFF5CFF8A, 0xFFFFFFFF, 0xFFC04DFF) { a, v -> a.copy(tint = v) },
            row("چرخش رنگ", now.hue, 0xFFFF3B5C, 0xFFFFE04A, 0xFF5CFF8A, 0xFF3DDCFF, 0xFF8E5CFF, 0xFFFF3B5C) { a, v -> a.copy(hue = v) }
        ))
    }

    private var chromaTarget: Long? = null
    private var chromaBack: Pair<Uri?, Bitmap?>? = null

    private fun currentChroma(): Chroma? {
        val overlay = chromaTarget?.let { project.find(it) } as? Overlay
        return if (overlay != null) overlay.chroma else currentIndex()?.let { project.clips[it].chroma }
    }

    private fun editChroma(edit: (Chroma?) -> Chroma?) {
        val overlay = chromaTarget?.let { project.find(it) } as? Overlay
        if (overlay != null) {
            project = project.copy(overlays = project.overlays.map { if (it.id == overlay.id) it.copy(chroma = edit(it.chroma)) else it })
        } else {
            val index = currentIndex() ?: return
            replaceClip(index, project.clips[index].copy(chroma = edit(project.clips[index].chroma)))
        }
        updatePreview()
    }

    /** Background removal for the chosen photo / added video, or else for the main video piece under the white line. */
    private fun chromaPanel(first: Boolean = true) {
        if (first) {
            val picked = selected?.let { project.find(it) }
            if (picked != null && picked !is Overlay) return toast("یک ویدیو یا عکس را انتخاب کن")
            if (lockedItem(picked)) return
            chromaTarget = (picked as? Overlay)?.id
            if (chromaTarget == null && currentIndex() == null) return toast("اول یک ویدیو اضافه کن")
            remember()
            if (currentChroma() == null) editChroma { Chroma() }
        }
        val chroma = currentChroma() ?: return
        openPanel(dp(340), 0.5f)
        panel.addView(label("رنگی که حذف می‌شود"))
        val palette = listOf(0xFF00B140, 0xFF00FF00, 0xFF0047BB, 0xFF00A0FF, 0xFFFFFFFF, 0xFF000000, 0xFFFF0000, 0xFFFF00FF, 0xFFFFE000)
        strip(palette.map { c ->
            swatch(c.toInt()) {
                editChroma { (it ?: Chroma()).copy(color = c.toInt()) }
                chromaPanel(false)
            }
        })
        val hsv = FloatArray(3)
        Color.colorToHSV(chroma.color, hsv)
        slider("طیف رنگ", 0, 359, hsv[0].roundToInt(), onRelease = { chromaPanel(false) }) { v ->
            editChroma { (it ?: Chroma()).copy(color = Color.HSVToColor(floatArrayOf(v.toFloat(), 0.9f, 0.8f))) }
        }
        slider("محدوده رنگ", 0, 100, (chroma.tolerance * 100).roundToInt()) { v ->
            editChroma { (it ?: Chroma()).copy(tolerance = v / 100f) }
        }
        slider("نرمی لبه", 0, 100, (chroma.softness * 100).roundToInt()) { v ->
            editChroma { (it ?: Chroma()).copy(softness = v / 100f) }
        }
        panel.addView(label("جایگزین"))
        val row = mutableListOf<View>(
            button(if (chroma.background == null) "انتخاب عکس" else "عوض کردن عکس") {
                chromaBackPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        )
        if (chroma.background != null) row += button("بدون عکس") {
            editChroma { it?.copy(background = null) }
            chromaPanel(false)
        }
        row += button("خاموش کردن") {
            editChroma { null }
            closePanel()
            refresh()
        }
        strip(row)
        panel.addView(button("تأیید ✓", primary = true) {
            closePanel()
            refresh()
        })
    }

    /** The preview of a keyed main video: the half size picture is keyed here and drawn over the video. */
    private fun keyedPreview(picture: Bitmap, chroma: Chroma): Bitmap {
        val cached = chromaBack
        val back = if (cached != null && cached.first == chroma.background) cached.second
        else ChromaKey.load(this, chroma.background, 720).also { chromaBack = chroma.background to it }
        return ChromaKey.apply(picture, chroma, back ?: Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) })
    }


    // ---------- Tracked effects (masks) ----------
    private var maskSel: Long? = null
    private var maskTab = 0
    private lateinit var maskFxView: ImageView
    private lateinit var maskEdit: MaskEditView
    private var maskEditing = false
    private var maskEditAt = 0L
    private var maskPic: Bitmap? = null
    private var maskOut: Bitmap? = null
    private var maskKey = ""
    private var maskLast = 0L

    private fun maskList(): List<TrackedMask> = project.masks

    /** Edits made in quick succession count as one step of undo. */
    private fun setMasks(list: List<TrackedMask>) {
        val now = System.currentTimeMillis()
        if (now - maskEditAt > 1500) remember()
        maskEditAt = now
        project = project.copy(masks = list)
        saveSoon()
    }

    private fun editMask(id: Long, edit: (TrackedMask) -> TrackedMask) {
        setMasks(maskList().map { if (it.id == id) edit(it) else it })
        updatePreview()
    }

    private fun maskSource(): Long? = currentIndex()?.let { sourceTime(it) }

    private fun addMask(kind: Int, cx: Float = 0.5f, cy: Float = 0.5f, rw: Float = 0.25f, rh: Float = 0.25f, pts: List<Float> = emptyList()) {
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        if (clip.photo) return
        val n = maskList().size + 1
        val m = TrackedMask(
            System.nanoTime(), "ماسک $n", clip.uri.toString(), kind, cx, cy, rw, rh, points = pts,
            fx = MaskFx(tintAmount = 0.6f, glowAmount = 0.5f), fromMs = clip.startMs, toMs = clip.endMs
        )
        maskSel = m.id
        setMasks(maskList() + m)
        updatePreview()
        maskPanel()
    }

    private fun maskPanel() {
        if (currentIndex() == null) return
        val uri = project.clips[currentIndex()!!].uri.toString()
        val list = maskList().filter { it.uri == uri }
        val sel = list.firstOrNull { it.id == maskSel } ?: list.firstOrNull()
        maskSel = sel?.id
        openPanel(dp(420), 0.6f)
        maskEditing = true
        strip(listOf(
            button("بیضی") { addMask(0) },
            button("مستطیل") { addMask(1) },
            button("قلم آزاد") { MaskUi.draw(this, false) { cx, cy, w, h, p -> addMask(2, cx, cy, w, h, p) } },
            button("قلم نقطه‌ای") { MaskUi.draw(this, true) { cx, cy, w, h, p -> addMask(2, cx, cy, w, h, p) } }
        ))
        if (list.isNotEmpty()) strip(list.map { m ->
            button((if (m.hidden) "◌ " else "● ") + m.name, m.id == sel?.id) { maskSel = m.id; maskPanel() }
        })
        if (sel == null) return
        strip(listOf(
            iconButton(if (sel.hidden) R.drawable.ic_eye_off else R.drawable.ic_eye, if (sel.hidden) "نمایش" else "پنهان", sel.hidden) {
                editMask(sel.id) { it.copy(hidden = !it.hidden) }; maskPanel()
            },
            iconButton(if (sel.locked) R.drawable.ic_lock else R.drawable.ic_unlock, if (sel.locked) "باز کردن قفل" else "قفل", sel.locked) {
                editMask(sel.id) { it.copy(locked = !it.locked) }; maskPanel()
            },
            button("نام") { renameMask(sel) },
            button("حذف") { setMasks(maskList().filter { it.id != sel.id }); maskSel = null; updatePreview(); maskPanel() }
        ))
        if (sel.locked) return
        strip(listOf("شکل", "افکت", "ردیابی").mapIndexed { i, t -> mainTab(t, i == maskTab) { maskTab = i; maskPanel() } })
        val fx = sel.fx
        fun fxEdit(f: (MaskFx) -> MaskFx) = editMask(sel.id) { it.copy(fx = f(it.fx)) }
        fun pct(v: Float) = (v * 100).toInt()
        when (maskTab) {
            0 -> {
                slider("عرض", 3, 100, pct(sel.rw)) { v -> editMask(sel.id) { it.copy(rw = v / 100f) } }
                slider("ارتفاع", 3, 100, pct(sel.rh)) { v -> editMask(sel.id) { it.copy(rh = v / 100f) } }
                slider("چرخش", -180, 180, sel.angle.toInt()) { v -> editMask(sel.id) { it.copy(angle = v.toFloat()) } }
                slider("نرمی لبه", 0, 100, pct(sel.feather)) { v -> editMask(sel.id) { it.copy(feather = v / 100f) } }
                slider("گسترش", -50, 100, pct(sel.expand)) { v -> editMask(sel.id) { it.copy(expand = v / 100f) } }
                strip(listOf(iconButton(R.drawable.ic_invert, "معکوس", sel.invert) {
                    editMask(sel.id) { it.copy(invert = !it.invert) }; maskPanel()
                }))
                slider("جای افقی", 0, 100, pct(sel.cx)) { v -> editMask(sel.id) { it.copy(cx = v / 100f) } }
                slider("جای عمودی", 0, 100, pct(sel.cy)) { v -> editMask(sel.id) { it.copy(cy = v / 100f) } }
            }
            1 -> {
                slider("شدت", 0, 100, pct(between(sel.keys, maskSource() ?: 0)?.alpha ?: 1f)) { v ->
                    val t = maskSource() ?: 0
                    editMask(sel.id) { m ->
                        val k = between(m.keys, t) ?: Keyframe(t)
                        m.copy(keys = (m.keys.filter { it.timeMs != t } + k.copy(timeMs = t, alpha = v / 100f)).sortedBy { it.timeMs })
                    }
                }
                slider("رنگ‌ طیف", -100, 100, pct(fx.hue)) { v -> fxEdit { it.copy(hue = v / 100f) } }
                slider("اشباع", -100, 100, pct(fx.saturation)) { v -> fxEdit { it.copy(saturation = v / 100f) } }
                slider("روشنایی", -100, 100, pct(fx.brightness)) { v -> fxEdit { it.copy(brightness = v / 100f) } }
                slider("کنتراست", -100, 100, pct(fx.contrast)) { v -> fxEdit { it.copy(contrast = v / 100f) } }
                panel.addView(label("رنگ"))
                strip(listOf(0xFFFF1744, 0xFFFF9100, 0xFFFFEA00, 0xFF00E676, 0xFF00B0FF, 0xFF8E5CFF, 0xFFFF4DD2, 0xFFFFFFFF).map { c ->
                    swatch(c.toInt()) { fxEdit { it.copy(tint = c.toInt(), glow = c.toInt()) } }
                })
                slider("مقدار رنگ", 0, 100, pct(fx.tintAmount)) { v -> fxEdit { it.copy(tintAmount = v / 100f) } }
                slider("درخشش", 0, 100, pct(fx.glowAmount)) { v -> fxEdit { it.copy(glowAmount = v / 100f) } }
                slider("اندازه درخشش", 0, 100, pct(fx.glowSize)) { v -> fxEdit { it.copy(glowSize = v / 100f) } }
                slider("بلور", 0, 100, pct(fx.blur)) { v -> fxEdit { it.copy(blur = v / 100f) } }
                slider("جدا شدن RGB", 0, 100, pct(fx.rgbSplit)) { v -> fxEdit { it.copy(rgbSplit = v / 100f) } }
                slider("گلیچ", 0, 100, pct(fx.glitch)) { v -> fxEdit { it.copy(glitch = v / 100f) } }
                strip(listOf(iconButton(R.drawable.ic_bolt, "انرژی", fx.energy) {
                    fxEdit { it.copy(energy = !it.energy) }; maskPanel()
                }))
            }
            else -> {
                panel.addView(label("${sel.keys.size} نقطه کلیدی"))
                panel.addView(label("کیفیت ردیابی"))
                strip(listOf(R.drawable.ic_q_fast to "سریع", R.drawable.ic_q_normal to "معمولی", R.drawable.ic_q_fine to "دقیق").mapIndexed { i, (icon, t) ->
                    iconButton(icon, t, sel.quality == i) { editMask(sel.id) { it.copy(quality = i) }; maskPanel() }
                })
                val again = if (sel.keys.isEmpty()) "" else "محاسبه مجدد "
                strip(listOf(
                    iconButton(R.drawable.ic_forward, again + "ردیابی به جلو") { trackMask(sel, 1) },
                    iconButton(R.drawable.ic_backward, again + "ردیابی به عقب") { trackMask(sel, -1) },
                    iconButton(R.drawable.ic_both, again + "ردیابی هر دو طرف") { trackMask(sel, 0) }
                ))
                strip(listOf(
                    button("◆ ثبت جا و اندازه") {
                        val t = maskSource() ?: return@button
                        editMask(sel.id) { m ->
                            val k = between(m.keys, t) ?: Keyframe(t)
                            m.copy(keys = (m.keys.filter { it.timeMs != t } + k.copy(timeMs = t)).sortedBy { it.timeMs })
                        }
                        maskPanel()
                    },
                    button("حذف کلید اینجا") {
                        val t = maskSource() ?: return@button
                        editMask(sel.id) { m -> m.copy(keys = m.keys.filter { Math.abs(it.timeMs - t) > 60 }) }
                        maskPanel()
                    },
                    button("پاک کردن ردیابی") { editMask(sel.id) { it.copy(keys = emptyList()) }; maskPanel() }
                ))
                slider("اندازه در این لحظه", 20, 300, pct(between(sel.keys, maskSource() ?: 0)?.zoom ?: 1f)) { v ->
                    val t = maskSource() ?: 0
                    editMask(sel.id) { m ->
                        val k = between(m.keys, t) ?: Keyframe(t)
                        m.copy(keys = (m.keys.filter { it.timeMs != t } + k.copy(timeMs = t, zoom = v / 100f)).sortedBy { it.timeMs })
                    }
                }
                slider("چرخش در این لحظه", -180, 180, (between(sel.keys, maskSource() ?: 0)?.angle ?: 0f).toInt()) { v ->
                    val t = maskSource() ?: 0
                    editMask(sel.id) { m ->
                        val k = between(m.keys, t) ?: Keyframe(t)
                        m.copy(keys = (m.keys.filter { it.timeMs != t } + k.copy(timeMs = t, angle = v.toFloat())).sortedBy { it.timeMs })
                    }
                }
            }
        }
        panel.addView(button("تأیید ✓", primary = true) { closePanel(); updatePreview() })
    }

    private fun renameMask(m: TrackedMask) {
        val input = EditText(this).apply { setText(m.name); setTextColor(Color.WHITE) }
        AlertDialog.Builder(this)
            .setView(input)
            .setPositiveButton("تأیید") { _, _ ->
                editMask(m.id) { it.copy(name = input.text.toString().ifBlank { it.name }) }
                maskPanel()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /** direction 1 forward, -1 back, 0 both. The mask centre as it is at this moment is followed. */
    private fun trackMask(m: TrackedMask, direction: Int) {
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        val src = sourceTime(index)
        val p = MaskMath.pose(m, src)
        val radius = (max(m.rw, m.rh) / 2f).coerceIn(0.03f, 0.3f)
        val u0 = p.cx
        val v0 = p.cy
        trackAsync(clip, src, u0, v0, radius, direction == 0, m.quality) { points ->
            val keep = points.filter { pt ->
                when (direction) { 1 -> pt.timeMs >= src; -1 -> pt.timeMs <= src; else -> true }
            }
            if (keep.size < 2) return@trackAsync
            val lo = keep.minOf { it.timeMs }
            val hi = keep.maxOf { it.timeMs }
            editMask(m.id) { mk ->
                val made = keep.map { pt ->
                    val old = between(mk.keys, pt.timeMs)
                    Keyframe(pt.timeMs, old?.zoom ?: 1f, pt.u - mk.cx, pt.v - mk.cy, old?.angle ?: 0f, Ease.LINEAR, old?.alpha ?: 1f)
                }
                mk.copy(keys = (mk.keys.filter { it.timeMs < lo || it.timeMs > hi } + made).sortedBy { it.timeMs })
            }
            // the user sees where the following ended, instead of the app going on silently
            AlertDialog.Builder(this)
                .setMessage("ردیابی تا ${(hi - clip.startMs) / 1000.0} ثانیه ادامه پیدا کرد. اگر از آنجا درست نبود، با «◆ ثبت جا و اندازه» اصلاحش کن.")
                .setPositiveButton("باشه", null)
                .show()
            maskPanel()
        }
    }

    private fun maskPreview(clip: Clip) {
        val size = texture.layoutParams
        resize(maskFxView, size.width, size.height)
        maskFxView.rotation = texture.rotation
        resize(maskEdit, size.width, size.height)
        maskEdit.rotation = texture.rotation
        val idx = project.indexAt(positionMs)
        val id = clip.uri.toString()
        val src = sourceTime(idx)
        val sel = project.masks.firstOrNull { it.id == maskSel && it.uri == id }
        if (maskEditing && sel != null && !clip.photo) {
            maskEdit.show(sel.kind, MaskMath.pose(sel, src))
            maskEdit.visibility = View.VISIBLE
        } else maskEdit.visibility = View.GONE
        // Only a few masks are drawn in the preview, so that weak phones stay usable; the export has all of them
        val active = if (clip.photo) emptyList() else project.masks.filter { MaskMath.active(it, id, src) }.take(3)
        if (active.isEmpty() || !texture.isAvailable || size.width < 8) {
            maskFxView.visibility = View.GONE
            maskKey = ""
            return
        }
        val key = "$positionMs|${active.hashCode()}|${size.width}x${size.height}"
        if (key == maskKey && maskFxView.visibility == View.VISIBLE) return
        val now = System.currentTimeMillis()
        if (player.isPlaying && now - maskLast < 110 && maskFxView.visibility == View.VISIBLE) return
        val pw = 176
        val ph = (pw * size.height / size.width.toFloat()).toInt().coerceAtLeast(16)
        if (maskPic?.let { it.width != pw || it.height != ph } != false) {
            maskPic = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
            maskOut = Bitmap.createBitmap(pw, ph, Bitmap.Config.ARGB_8888)
        }
        val pic = texture.getBitmap(maskPic!!) ?: return
        MaskCpu.render(pic, active, src, positionMs - project.startOf(idx), maskOut!!)
        maskFxView.setImageBitmap(maskOut)
        maskFxView.invalidate()
        maskFxView.visibility = View.VISIBLE
        maskKey = key
        maskLast = now
    }

    private fun maskMoved(dx: Float, dy: Float) {
        val sel = maskList().firstOrNull { it.id == maskSel } ?: return
        if (sel.locked) return
        val t = maskSource() ?: return
        editMask(sel.id) { m ->
            if (m.keys.isEmpty()) m.copy(cx = (m.cx + dx).coerceIn(0f, 1f), cy = (m.cy + dy).coerceIn(0f, 1f))
            else {
                val k = between(m.keys, t) ?: Keyframe(t)
                m.copy(keys = (m.keys.filter { it.timeMs != t } + k.copy(timeMs = t, x = k.x + dx, y = k.y + dy)).sortedBy { it.timeMs })
            }
        }
    }

    private fun maskScaled(f: Float) {
        val sel = maskList().firstOrNull { it.id == maskSel } ?: return
        if (sel.locked) return
        val t = maskSource() ?: return
        editMask(sel.id) { m ->
            if (m.keys.isEmpty()) m.copy(rw = (m.rw * f).coerceIn(0.02f, 1f), rh = (m.rh * f).coerceIn(0.02f, 1f))
            else {
                val k = between(m.keys, t) ?: Keyframe(t)
                m.copy(keys = (m.keys.filter { it.timeMs != t } + k.copy(timeMs = t, zoom = (k.zoom * f).coerceIn(0.1f, 5f))).sortedBy { it.timeMs })
            }
        }
    }


    // ---------- Virtual camera ----------
    private var cameraEditing = false
    private var cameraEditAt = 0L
    private val cameraBars = ArrayList<SeekBar>()
    private val cameraNumbers = ArrayList<TextView>()
    private val cameraCurves = ArrayList<CurveIcon>()

    /** Moves the whole scene the way the camera keys say; while a layer is picked the picture stays still so that dragging stays exact. */
    private fun applyCamera() {
        val layerPicked = selected != null && selected != VIDEO
        val k = if (project.camera.isEmpty() || (layerPicked && !cameraEditing)) null else between(project.camera, positionMs)
        scene.scaleX = k?.zoom ?: 1f
        scene.scaleY = k?.zoom ?: 1f
        scene.rotation = -(k?.angle ?: 0f)
        scene.translationX = -(k?.x ?: 0f) * (k?.zoom ?: 1f) * screen.width
        scene.translationY = -(k?.y ?: 0f) * (k?.zoom ?: 1f) * screen.height
    }

    private fun setCamera(list: List<Keyframe>) {
        val now = System.currentTimeMillis()
        if (now - cameraEditAt > 1500) remember()
        cameraEditAt = now
        project = project.copy(camera = list.sortedBy { it.timeMs })
        saveSoon()
        updatePreview()
    }

    /** Changes the camera key at the moment of the white line; a key is made there if none exists. */
    private fun cameraKey(edit: (Keyframe) -> Keyframe) {
        val t = positionMs
        val old = project.camera.firstOrNull { abs(it.timeMs - t) <= 40 }
        val curve = old?.ease ?: project.camera.lastOrNull { it.timeMs <= t }?.ease ?: CameraMoves.soft
        val now = (between(project.camera, t) ?: Keyframe(t)).copy(timeMs = t, alpha = 1f, ease = curve)
        setCamera(project.camera.filter { abs(it.timeMs - t) > 40 } + edit(now).copy(timeMs = t))
    }

    /** The key whose curve leads through this moment. */
    private fun cameraSegmentKey(): Keyframe? =
        project.camera.lastOrNull { it.timeMs <= positionMs + 40 } ?: project.camera.firstOrNull()

    private fun cameraEase(ease: Ease) {
        val key = cameraSegmentKey() ?: return cameraKey { it.copy(ease = ease) }
        setCamera(project.camera.map { if (it.timeMs == key.timeMs) it.copy(ease = ease) else it })
    }

    private fun cameraJump(forward: Boolean) {
        val key = if (forward) project.camera.firstOrNull { it.timeMs > positionMs + 40 }
        else project.camera.lastOrNull { it.timeMs < positionMs - 40 }
        if (key != null) {
            pause()
            seek(key.timeMs)
        }
    }

    /** A ready-made camera move over the next seconds; it is played at once so it can be seen. */
    private fun cameraMove(name: String) {
        pause()
        val t0 = positionMs.coerceAtMost(maxOf(0L, project.lengthMs - 600))
        val t1 = (t0 + 3000).coerceAtMost(maxOf(project.lengthMs, t0 + 600))
        val keys = CameraMoves.keys(name, t0, t1)
        val from = keys.first().timeMs
        val to = keys.last().timeMs
        setCamera(project.camera.filter { it.timeMs < from || it.timeMs > to } + keys)
        playRange(from, to)
    }

    /** The picture at the white line, small, for the moving samples in the camera panel. */
    private fun cameraPicture(): Bitmap? = runCatching {
        val clip = project.clips[project.indexAt(positionMs)]
        val raw = if (clip.photo) (photoView.drawable as? BitmapDrawable)?.bitmap?.let {
            Bitmap.createScaledBitmap(it, 180, maxOf(2, 180 * it.height / it.width), true)
        } else if (texture.isAvailable && texture.width > 0) texture.getBitmap(180, maxOf(2, 180 * texture.height / texture.width))
        else null
        if (raw == null || clip.rotation == 0) raw
        else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, android.graphics.Matrix().apply { postRotate(clip.rotation.toFloat()) }, true)
    }.getOrNull()

    private fun cameraPanel() {
        if (project.clips.isEmpty()) return
        if (selected != null) select(null)
        openPanel(dp(344), 0.44f)
        cameraEditing = true
        timeline.cameraMode = true
        cameraBars.clear()
        cameraNumbers.clear()
        cameraCurves.clear()

        fun tool(icon: Int, name: String, action: () -> Unit) = ImageView(this).apply {
            setImageResource(icon)
            contentDescription = name
            tooltipText = name
            setPadding(dp(7), dp(7), dp(7), dp(7))
            background = rounded(SURFACE, 18).apply { setStroke(dp(1), 0x44C9A6FF) }
            setOnClickListener { action() }
        }
        val head = LinearLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        fun add(view: View, gap: Int = 8) = head.addView(view, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(gap) })
        add(tool(R.drawable.ic_key_prev, "کلید قبلی") { cameraJump(false) })
        add(tool(R.drawable.ic_key_add, "ثبت کلید اینجا") { pause(); cameraKey { it } })
        add(tool(R.drawable.ic_key_remove, "حذف کلید اینجا") { setCamera(project.camera.filter { abs(it.timeMs - positionMs) > 60 }) })
        add(tool(R.drawable.ic_key_next, "کلید بعدی") { cameraJump(true) })
        head.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        add(tool(R.drawable.ic_clear, "پاک کردن دوربین") { pause(); setCamera(emptyList()) })
        add(tool(R.drawable.ic_check, "تأیید") { closePanel(); updatePreview() }.apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, RED)).apply { cornerRadius = dp(18).toFloat() }
        }, 0)
        panel.addView(head)

        // The ready-made moves, each playing on the picture itself
        val shot = cameraPicture()
        val tiles = LinearLayout(this)
        CameraMoves.list.forEach { move ->
            val tile = CameraTile(this, shot, move.name, getDrawable(move.icon)!!.mutate().apply { setTint(Color.WHITE) })
            tile.setOnClickListener { cameraMove(move.name) }
            tiles.addView(tile, LinearLayout.LayoutParams(dp(72), dp(72)).apply { marginEnd = dp(8) })
        }
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tiles)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(4) })

        fun row(icon: Int, name: String, min: Int, max: Int, unit: String, change: (Int) -> Unit) {
            val line = LinearLayout(this).apply {
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                gravity = Gravity.CENTER_VERTICAL
            }
            line.addView(ImageView(this).apply {
                setImageResource(icon)
                contentDescription = name
                tooltipText = name
                setPadding(dp(4), dp(4), dp(4), dp(4))
            }, LinearLayout.LayoutParams(dp(30), dp(30)))
            val number = TextView(this).apply {
                setTextColor(Color.WHITE)
                textSize = 11f
                gravity = Gravity.CENTER
                textDirection = View.TEXT_DIRECTION_LTR
                background = rounded(0xFF3A2A5C.toInt(), 10)
                setPadding(0, dp(2), 0, dp(2))
            }
            val bar = SeekBar(this).apply {
                this.max = max - min
                layoutDirection = View.LAYOUT_DIRECTION_LTR
                progressTintList = ColorStateList.valueOf(ACCENT)
                thumbTintList = ColorStateList.valueOf(ACCENT)
                contentDescription = name
            }
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    number.text = "${progress + min}$unit"
                    change(progress + min)
                }
                override fun onStartTrackingTouch(s: SeekBar) = pause()
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
            line.addView(bar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            line.addView(number, LinearLayout.LayoutParams(dp(48), WRAP_CONTENT))
            panel.addView(line, LinearLayout.LayoutParams(MATCH_PARENT, dp(36)))
            cameraBars.add(bar)
            cameraNumbers.add(number)
        }
        row(R.drawable.ic_zoom_in, "زوم", 30, 400, "%") { v -> cameraKey { it.copy(zoom = v / 100f) } }
        row(R.drawable.ic_move_x, "جابه‌جایی افقی", -100, 100, "%") { v -> cameraKey { it.copy(x = v / 100f) } }
        row(R.drawable.ic_move_y, "جابه‌جایی عمودی", -100, 100, "%") { v -> cameraKey { it.copy(y = v / 100f) } }
        row(R.drawable.ic_roll, "چرخش", -45, 45, "°") { v -> cameraKey { it.copy(angle = v.toFloat()) } }

        // How fast the camera goes from one key to the next
        val curves = LinearLayout(this)
        Ease.PRESETS.forEach { (name, ease) ->
            val curve = CurveIcon(this, ease, name)
            curve.setOnClickListener { cameraEase(ease) }
            cameraCurves.add(curve)
            curves.addView(curve, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(6) })
        }
        panel.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(curves)
        }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6) })
        refreshCamera()
    }

    /** The sliders and curves follow the white line. */
    private fun refreshCamera() {
        if (!cameraEditing || cameraBars.size < 4) return
        val k = between(project.camera, positionMs) ?: Keyframe(positionMs)
        val values = intArrayOf((k.zoom * 100).roundToInt(), (k.x * 100).roundToInt(), (k.y * 100).roundToInt(), k.angle.roundToInt())
        val lowest = intArrayOf(30, -100, -100, -45)
        for (i in 0 until 4) {
            if (cameraBars[i].isPressed) continue
            cameraBars[i].progress = values[i] - lowest[i]
            val text = if (i == 3) "${values[i]}°" else "${values[i]}%"
            if (cameraNumbers[i].text.toString() != text) cameraNumbers[i].text = text
        }
        val ease = cameraSegmentKey()?.ease ?: CameraMoves.soft
        cameraCurves.forEach { it.chosen = it.ease == ease }
    }

    private fun cutoutTool() {
        val index = currentIndex() ?: return
        if (project.clips[index].cutout == null) return enterPick(2)
        AlertDialog.Builder(this)
            .setItems(arrayOf("دوباره دور سوژه خط بکش", "برگرداندن پس‌زمینه")) { _, choice ->
                if (choice == 0) enterPick(2)
                else {
                    change(project.copy(clips = project.clips.toMutableList().also {
                        it[index] = it[index].copy(cutout = null)
                    }))
                }
            }
            .show()
    }

    /** mode 1: tap a subject. mode 2: draw a line round the subject that stays. */
    private fun enterPick(mode: Int) {
        if (currentIndex() == null) return
        if (positionMs >= project.videoMs) return toast("خط سفید باید روی ویدیو باشد")
        pause()
        closePanel()
        select(null)
        pickMode = mode
        pick.mode = if (mode == 1) PickView.Mode.SUBJECT else PickView.Mode.SHAPE
        pick.frame = RectF(screen.left.toFloat(), screen.top.toFloat(), screen.right.toFloat(), screen.bottom.toFloat())
        pick.visibility = View.VISIBLE
        pickBar.visibility = View.VISIBLE
        if (mode == 1) IconLabels.show(pickAction, R.drawable.ic_follow, "تعقیب سوژه", Color.WHITE)
        else IconLabels.show(pickAction, R.drawable.ic_check, "حذف پس‌زمینه", Color.WHITE)
        pickSwatches.visibility = if (mode == 2) View.VISIBLE else View.GONE
        pick.clear()
        updatePreview()
    }

    private fun exitPick() {
        pickMode = 0
        pick.visibility = View.GONE
        pickBar.visibility = View.GONE
        updatePreview()
    }

    private fun onPickChanged() {
        val ready = if (pickMode == 1) pick.subject != null else pick.outline.size >= 8
        pickAction.visibility = if (ready) View.VISIBLE else View.GONE
    }

    private fun confirmPick() {
        val index = currentIndex() ?: return
        val clip = project.clips[index]
        val src = sourceTime(index)
        if (clip.endMs - src < 300 && pickMode == 1) return toast("تا آخر این تکه جا نمانده")
        val key = clip.transformAt(src)
        val (w, h) = project.canvasSize()
        if (pickMode == 1) {
            val (cx, cy) = pick.subject ?: return
            val (u, v) = Mapping.fromCanvas(clip, key, w, h, cx, cy)
            trackAsync(clip, src, u, v, 0.07f, both = false) { points ->
                val keys = points.map { p ->
                    val spot = Mapping.toCanvas(clip, clip.transformAt(p.timeMs), w, h, p.u, p.v)
                    Keyframe(project.startOf(index) + clip.localFromSrc(p.timeMs - clip.startMs), x = spot.first, y = spot.second)
                }.sortedBy { it.timeMs }
                pendingFollow = Following(keys, keys.first().timeMs, maxOf(keys.last().timeMs + 100, keys.first().timeMs + 400))
                exitPick()
                AlertDialog.Builder(this)
                    .setTitle("چه چیزی سوژه را دنبال کند؟")
                    .setItems(arrayOf("متن", "عکس", "ویدیو")) { _, choice ->
                        when (choice) {
                            0 -> textDialog(null)
                            1 -> photoLayerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            else -> videoLayerPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                        }
                    }
                    .setOnCancelListener { pendingFollow = null }
                    .show()
            }
        } else {
            val outline = pick.outline.toList()
            val colour0 = cutoutColor
            val lassoUv = outline.map { Mapping.fromCanvas(clip, key, w, h, it.first, it.second) }
            segmentAsync(clip, src, lassoUv) { range, id ->
                if (range != null) {
                    exitPick()
                    Segmenter.remove(this, clip.cutout?.maskId)
                    change(project.copy(clips = project.clips.toMutableList().also {
                        it[index] = clip.copy(
                            cutout = Cutout(outline.flatMap { p -> listOf(p.first, p.second) }, colour0, emptyList(), id, range.first, range.second)
                        )
                    }))
                    toast("پس‌زمینه حذف شد")
                } else {
                    toast("آدمی داخل خط پیدا نشد؛ همان خط دنبال می‌شود")
                    followLine(clip, index, src, key, w, h, outline)
                }
            }
        }
    }

    /** Without a person to find, the drawn line itself is moved along with the picture. */
    private fun followLine(clip: Clip, index: Int, src: Long, key: Keyframe, w: Int, h: Int, outline: List<Pair<Float, Float>>) {
        run {
            val mx = outline.map { it.first }.average().toFloat()
            val my = outline.map { it.second }.average().toFloat()
            val colour = cutoutColor
            val (u, v) = Mapping.fromCanvas(clip, key, w, h, mx, my)
            val wide = (outline.maxOf { it.first } - outline.minOf { it.first }).coerceAtLeast(0.1f)
            trackAsync(clip, src, u, v, (wide * 0.3f).coerceIn(0.05f, 0.12f), both = true) { points ->
                val origin = Mapping.toCanvas(clip, key, w, h, u, v)
                val track = points.map { p ->
                    val spot = Mapping.toCanvas(clip, clip.transformAt(p.timeMs), w, h, p.u, p.v)
                    Keyframe(p.timeMs, x = spot.first - origin.first, y = spot.second - origin.second)
                }
                val shape = Cutout(outline.flatMap { listOf(it.first, it.second) }, colour, track)
                exitPick()
                Segmenter.remove(this, clip.cutout?.maskId)
                change(project.copy(clips = project.clips.toMutableList().also { it[index] = clip.copy(cutout = shape) }))
                toast("پس‌زمینه حذف شد")
            }
        }
    }

    /** Cuts the person out of every few frames in the background. */
    private fun segmentAsync(
        clip: Clip, src: Long, lasso: List<Pair<Float, Float>>, done: (Pair<Long, Long>?, String) -> Unit
    ) {
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(16), dp(24), dp(8)) }
        box.addView(bar, MATCH_PARENT, WRAP_CONTENT)
        var cancelled = false
        val dialog = AlertDialog.Builder(this)
            .setTitle("در حال جدا کردن سوژه…")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("انصراف") { _, _ -> cancelled = true }
            .show()
        val id = "m" + System.currentTimeMillis()
        thread {
            val range = runCatching {
                Segmenter.build(this, clip, src, lasso, id, { p -> runOnUiThread { bar.progress = (p * 100).toInt() } }, { cancelled })
            }.getOrNull()
            runOnUiThread {
                dialog.dismiss()
                if (!cancelled) done(range, id)
            }
        }
    }

    /** Follows the spot through the video in the background and reports how far it got. */
    private fun trackAsync(
        clip: Clip, src: Long, u: Float, v: Float, radius: Float, both: Boolean, quality: Int = 1, done: (List<TrackPoint>) -> Unit
    ) {
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val box = FrameLayout(this).apply { setPadding(dp(24), dp(16), dp(24), dp(8)) }
        box.addView(bar, MATCH_PARENT, WRAP_CONTENT)
        var cancelled = false
        val dialog = AlertDialog.Builder(this)
            .setTitle("در حال دنبال کردن سوژه…")
            .setView(box)
            .setCancelable(false)
            .setNegativeButton("انصراف") { _, _ -> cancelled = true }
            .show()
        thread {
            val points = runCatching {
                val scale = if (both) 50 else 100
                val ahead = Tracker.track(
                    this, clip, src, minOf(clip.endMs, src + 15000), u, v, radius,
                    { p -> runOnUiThread { bar.progress = (p * scale).toInt() } }, { cancelled }, quality
                )
                val behind = if (both && !cancelled) Tracker.track(
                    this, clip, src, maxOf(clip.startMs, src - 15000), u, v, radius,
                    { p -> runOnUiThread { bar.progress = 50 + (p * 50).toInt() } }, { cancelled }, quality
                ) else emptyList()
                (behind + ahead).distinctBy { it.timeMs }.sortedBy { it.timeMs }
            }.getOrDefault(emptyList())
            runOnUiThread {
                dialog.dismiss()
                if (cancelled) return@runOnUiThread
                if (points.size < 2) toast("سوژه پیدا نشد") else done(points)
            }
        }
    }

    /** Paints over everything outside the shape, and moves the shape with the subject. */
    private fun updateMask(clip: Clip, index: Int, width: Int, height: Int) {
        val cut = clip.cutout
        if (cut == null || positionMs >= project.videoMs) {
            maskFrame.setShape(null, 0)
            maskImage.visibility = View.GONE
            return
        }
        if (cut.maskId != null) {
            // The person was cut out picture by picture
            maskFrame.setShape(null, 0)
            val source = sourceTime(index)
            val key = clip.transformAt(source)
            val id = "${cut.maskId}|${source / Segmenter.STEP}|${key.zoom}|${key.x}|${key.y}|${key.angle}|$width"
            if (id != maskShown) {
                maskShown = id
                // Drawn away from the main thread; the last picture stays until the new one is ready
                frameLoader.execute {
                    val picture = MaskRender.inverse(this, clip, key, source, width, height)
                    handler.post { if (maskShown == id && picture != null) maskImage.setImageBitmap(picture) }
                }
            }
            maskImage.visibility = View.VISIBLE
            return
        }
        maskImage.visibility = View.GONE
        val (dx, dy) = cut.offsetAt(sourceTime(index))
        val path = Path()
        cut.points.chunked(2).forEachIndexed { i, p ->
            val x = (p[0] + dx) * width
            val y = (p[1] + dy) * height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        maskFrame.setShape(path, cut.color)
    }

    private fun loadWaveforms() {
        val sources = project.sounds.map { it.uri } + project.clips.filter { !it.photo }.map { it.uri } +
            project.overlays.filter { it.isVideo && it.hasSound }.map { it.uri }
        for (uri in sources.distinct()) {
            if (uri in waveforms || !wavesLoading.add(uri)) continue
            thread {
                val peaks = runCatching { Media.waveform(this, uri) }.getOrDefault(FloatArray(1))
                runOnUiThread {
                    waveforms[uri] = peaks
                    wavesLoading.remove(uri)
                    timeline.waveforms = waveforms.toMap()
                }
            }
        }
    }

    // ---------- Preview ----------

    /** Reloads the players after the project changes. */
    private val saver = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val saveRun = Runnable {
        val snapshot = project
        val id = Store.currentId(this)
        val ticket = Store.ticket()
        saver.execute { runCatching { Store.save(this, snapshot, id, ticket) } }
    }

    /** Deletes imported copies nothing points to any more; nothing is deleted when a project cannot be read. */
    private fun cleanUpMedia() {
        val readAt = System.currentTimeMillis()
        val keep = Store.loadAllOrNull(this) ?: return
        thread { runCatching { Media.cleanUp(this, keep, readAt) } }
    }

    /** Saving the project writes every text and effect, so it waits for a quiet moment and runs away from the screen thread. */
    private fun saveSoon() {
        handler.removeCallbacks(saveRun)
        handler.postDelayed(saveRun, 600)
    }

    private fun refresh() {
        pause()
        timeline.project = project
        saveSoon()
        loadWaveforms()
        segments = buildSegments()
        // Texts, effects and volumes do not change the video itself, so the player is left alone
        val wanted = segments.map { Triple(it.uri, it.from, it.to) }
        if (wanted != loadedPieces || player.playbackState == Player.STATE_IDLE) {
            loadedPieces = wanted
            player.setMediaItems(segments.map { if (it.clip.photo) photoItem(it.uri, it.to - it.from) else clipped(it.uri, it.from, it.to) })
            player.prepare()
        }

        manageAudio()
        seek(positionMs)
    }

    private fun seek(time: Long) {
        positionMs = time.coerceIn(0, project.lengthMs)
        if (project.clips.isNotEmpty()) seekVideo()
        updatePreview()
    }

    private fun buildSegments(): List<Segment> {
        val result = mutableListOf<Segment>()
        var at = 0L
        for (clip in project.clips) {
            val last = result.lastOrNull()
            if (last != null && !last.clip.photo && !clip.photo && last.clip.velocity == 0 && clip.velocity == 0 && last.uri == clip.uri &&
                last.to == clip.startMs && last.speed == clip.speed
            ) {
                result[result.lastIndex] = Segment(last.uri, last.from, clip.endMs, last.speed, last.atMs, last.clip)
            } else {
                result += Segment(clip.uri, clip.startMs, clip.endMs, clip.speed, at, clip)
            }
            at += clip.lengthMs
        }
        return result
    }

    private fun seekVideo() {
        val index = segments.indexOfLast { it.atMs <= positionMs }.coerceAtLeast(0)
        val segment = segments.getOrNull(index) ?: return
        val local = if (segment.clip.velocity != 0) segment.clip.srcFromLocal(positionMs - segment.atMs)
        else ((positionMs - segment.atMs) * segment.speed).toLong()
        player.seekTo(index, local.coerceIn(0, maxOf(0, segment.to - segment.from - 1)))
    }

    private fun togglePlay() {
        if (playing) return pause()
        if (project.clips.isEmpty()) return toast("اول یک ویدیو اضافه کن")
        if (!cameraEditing) {
            closePanel()
            select(null)
        }
        handler.removeCallbacks(exactSeek)
        if (player.playbackState == Player.STATE_IDLE) refresh()
        player.setSeekParameters(SeekParameters.EXACT)
        if (positionMs >= project.lengthMs - 100) seek(0)
        manageAudio()
        playing = true
        lastTick = SystemClock.elapsedRealtime()
        if (positionMs < project.videoMs) player.play()
        updatePreview()
    }

    private var iconPlaying: Boolean? = null

    private fun showPlayIcon() {
        if (iconPlaying != playing) {
            iconPlaying = playing
            playButton.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        }
        playButton.alpha = if (project.clips.isEmpty() || pickMode != 0) 0.35f else 1f
    }

    private fun pause() {
        stopAt = null
        playing = false
        player.pause()
        audioPlayers.values.forEach { it.pause() }
        showPlayIcon()
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        val passed = now - lastTick
        lastTick = now
        val index = player.currentMediaItemIndex
        val segment = segments.getOrNull(index)
        if (segment != null) {
            val wanted = if (segment.clip.velocity != 0) segment.clip.speedAt(positionMs - segment.atMs) else segment.speed
            val steady = segment.clip.velocity == 0
            if (abs(player.playbackParameters.speed - wanted) > (if (steady) 0.01f else 0.06f) &&
                (steady || now - lastSpeedSet > 120)
            ) {
                lastSpeedSet = now
                player.playbackParameters = PlaybackParameters(wanted, wanted)
            }
            project.clips.getOrNull(project.indexAt(positionMs))?.let {
                val wantedVolume = it.volumeAt(sourceTime(project.indexAt(positionMs)))
                if (abs(player.volume - wantedVolume) > 0.005f) player.volume = wantedVolume
            }
        }
        if (!playing) {
            // Keep glow and glitch in step with the frame that is on screen, only while it is still arriving
            if (project.effects.isNotEmpty() && now < settleUntil) updateEffects()
            return
        }

        if (positionMs < project.videoMs && player.playbackState != Player.STATE_ENDED && segment != null) {
            val inside = if (segment.clip.velocity != 0) segment.clip.localFromSrc(player.currentPosition)
            else (player.currentPosition / segment.speed).toLong()
            positionMs = (segment.atMs + inside).coerceIn(0, project.videoMs)
        } else {
            // Past the end of the video the clock keeps going for songs and layers
            positionMs = maxOf(positionMs, project.videoMs) + passed
            player.pause()
        }
        if (positionMs >= project.lengthMs) {
            positionMs = project.lengthMs
            pause()
        }
        if (stopAt?.let { positionMs >= it } == true) pause()
        updatePreview()
        syncAudio()
    }

    private fun syncAudio() {
        if (!playing) return
        val clock = SystemClock.elapsedRealtime()
        if (clock - lastManage > 1000) {
            lastManage = clock
            manageAudio()
        }
        if (player.playbackState == Player.STATE_BUFFERING) {
            if (bufferingSince == 0L) bufferingSince = clock
        } else bufferingSince = 0L
        val items: List<Pair<Timed, Float>> = project.sounds.map { it to it.gainAt(positionMs) } +
            project.overlays.map { it to it.volumeAt(positionMs) }
        for ((item, volume) in items) {
            val audio = audioPlayers[item.id] ?: continue
            if (abs(audio.volume - volume) > 0.005f) audio.volume = volume
            if (item.meta.hidden || !item.visibleAt(positionMs)) {
                audio.pause()
                continue
            }
            if (item is Overlay && abs(audio.playbackParameters.speed - item.speed) > 0.01f) {
                audio.playbackParameters = PlaybackParameters(item.speed, item.speed)
            }
            // A short wait for picture data is ridden out: pausing and restarting the sound is what is heard as a cut.
            // Only a long wait pauses it, and it then restarts from the right place.
            if (player.playbackState == Player.STATE_BUFFERING && bufferingSince != 0L && clock - bufferingSince > 800) {
                if (audio.isPlaying) audio.pause()
                continue
            }
            val expected = item.localTime(positionMs)
            val drift = abs(audio.currentPosition - expected)
            val last = lastAudioSeek[item.id] ?: 0L
            if (!audio.playWhenReady) {
                audio.seekTo(expected)
                audio.play()
                lastAudioSeek[item.id] = clock
            } else if (drift > 450 && clock - last > 2500) {
                // Small differences are left alone: seeking an audio file makes a break that is heard
                audio.seekTo(expected)
                lastAudioSeek[item.id] = clock
            }
        }
    }

    /** Lays out the preview the same way the exported video will look. */
    /** True when the playhead is on a keyframe of the chosen bar, or of the video piece when none is chosen. */
    private fun onKeyNow(): Boolean {
        val item = selected?.let { project.find(it) }
        if (item != null) {
            val local = item.localTime(positionMs)
            return item.visibleAt(positionMs) && item.keys.any { abs(it.timeMs - local) <= 150 }
        }
        if (project.clips.isEmpty() || positionMs >= project.videoMs) return false
        val index = project.indexAt(positionMs)
        val time = sourceTime(index)
        return project.clips[index].keyframes.any { abs(it.timeMs - time) <= 150 }
    }

    private fun updatePreview() {
        if (::keyButton.isInitialized) {
            val on = onKeyNow()
            if (on != keyButtonOn) {
                keyButtonOn = on
                keyButton.setColorFilter(if (on) RED else Color.WHITE)
                keyButton.background = rounded(if (on) 0xFF3A1A2E.toInt() else SURFACE, 18)
                    .apply { setStroke(dp(1), if (on) RED else 0x44C9A6FF) }
            }
        }
        if (!playing) settleUntil = SystemClock.elapsedRealtime() + 900
        if (cameraEditing) refreshCamera()
        if (timeline.project !== project) timeline.project = project
        if (timeline.positionMs != positionMs) timeline.positionMs = positionMs
        val time = "${clock(positionMs)}  /  ${clock(project.lengthMs)}"
        if (timeLabel.text.toString() != time) timeLabel.text = time
        showPlayIcon()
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
        val fitW = width.toFloat() / (if (turned) clip.height else clip.width)
        val fitH = height.toFloat() / (if (turned) clip.width else clip.height)
        val fit = if (project.fill) maxOf(fitW, fitH) else minOf(fitW, fitH)
        resize(texture, (clip.width * fit).toInt(), (clip.height * fit).toInt())
        // Black once the video has ended
        mover.visibility = if (positionMs > project.videoMs) View.INVISIBLE else View.VISIBLE
        texture.rotation = clip.rotation.toFloat()
        val key = clip.transformAt(sourceTime(index))
        mover.scaleX = key.zoom * key.stretchX
        mover.scaleY = key.zoom * key.stretchY
        (mover as SkewFrame).skewDeg = key.skew
        mover.rotation = key.angle
        mover.translationX = key.x * width
        mover.translationY = key.y * height
        updateSwipe(index, outWidth, outHeight, width, height)
        updateEffects()
        applyTransitionLook()
        updateMask(clip, index, width, height)

        updateLayers(outWidth, width, height, scale)
    }

    /** Shake, spin and glitch cuts move the whole picture, as in the export. */
    private fun applyTransitionLook() {
        var rotation = 0f
        var scale = 1f
        var moveX = 0f
        var moveY = 0f
        var alpha = 1f
        val index = project.indexAt(positionMs)
        val clip = project.clips[index]
        val p = if (false) {
            Transitions.progress(clip, positionMs - project.startOf(index))
        } else null
        if (p != null) {
            val bump = sin(p * 3.14159f)
            when (clip.transition) {
                6 -> {
                    scale = 1 + 0.2f * bump
                    moveX = sin(p * 47) * 0.05f * bump * screen.width
                    moveY = kotlin.math.cos(p * 61) * 0.05f * bump * screen.height
                }
                7 -> {
                    rotation = Math.toDegrees((if (p < 0.5f) p * p * 12.566f else -(1 - p) * (1 - p) * 12.566f).toDouble()).toFloat()
                    scale = 1 + 1.2f * bump
                }
                else -> {
                    val step = (p * 9).toInt()
                    moveX = ((step * 37 % 11) - 5) / 5f * 0.15f * bump * screen.width
                    alpha = 1 - 0.25f * bump * (step % 2)
                }
            }
        }
        videoGroup.rotation = rotation
        videoGroup.scaleX = scale
        videoGroup.scaleY = scale
        videoGroup.translationX = moveX
        videoGroup.translationY = moveY
        videoGroup.alpha = alpha * clip.transformAt(sourceTime(index)).alpha
    }

    private fun updateEffects() {
        if (project.clips.isEmpty() || screen.width == 0) return
        val state = project.fxAt(positionMs)
        val key = listOf(state.gray, state.cinema, state.sepia, state.cold, state.warm, state.drama, state.hot)
        if (key != gradeKey) {
            gradeKey = key
            grayFilter = if (key.all { it <= 0f }) null
            else ColorMatrixColorFilter(state.colorMatrix())
            texture.setLayerPaint(grayFilter?.let { Paint().apply { colorFilter = it } })
        }
        vignette.strength = state.vignetteTotal
        vignette.cinema = state.cinema
        vignette.flash = state.flashAt(positionMs)
        vignette.grain = state.grain
        vignette.grainSeed = state.grainSeed(positionMs)
        vignette.lines = maxOf(state.vhs, state.tape)
        vignette.speedLines = state.speedLines
        vignette.leak = state.leak
        vignette.leakPos = state.leakAt(positionMs)
        vignette.setParticles(project.effects.filter { isParticle(it.kind) && !it.meta.hidden && it.visibleAt(positionMs) }, positionMs)

        val clip = project.clips[project.indexAt(positionMs)]
        val move = clip.transformAt(sourceTime(project.indexAt(positionMs)))
        val (dx, dy, zoom) = state.shakeAt(positionMs)
        val swipe = swipeOffset()
        val look = cutLook()
        mover.scaleX = move.zoom * move.stretchX * zoom * (look?.newScaleX ?: 1f)
        mover.scaleY = move.zoom * move.stretchY * zoom * (look?.newScaleY ?: 1f)
        (mover as SkewFrame).skewDeg = move.skew
        mover.rotation = move.angle + (look?.newRotation ?: 0f)
        mover.translationX = (move.x + dx + swipe.first + (look?.newDx ?: 0f)) * screen.width
        mover.translationY = (move.y + dy + swipe.second + (look?.newDy ?: 0f)) * screen.height

        val size = texture.layoutParams
        resize(fxLayer, size.width, size.height)
        fxLayer.rotation = texture.rotation
        if (clip.adjust != adjustShown) {
            adjustShown = clip.adjust
            val adjustment = clip.adjust
            if (adjustment == null) mover.setLayerType(View.LAYER_TYPE_NONE, null)
            else mover.setLayerType(View.LAYER_TYPE_HARDWARE, android.graphics.Paint().apply { colorFilter = adjustment.filter() })
        }
        if (clip.photo) {
            if (photoShown?.first != clip.uri) photoShown = clip.uri to runCatching { Media.picture(this, clip.uri, 2160) }.getOrNull()
            photoView.setImageBitmap(photoShown?.second)
            resize(photoView, size.width, size.height)
            photoView.rotation = texture.rotation
            photoView.visibility = View.VISIBLE
        } else if (photoView.visibility != View.GONE) photoView.visibility = View.GONE
        var picture: Bitmap? = null
        val chroma = clip.chroma.takeIf { !clip.photo }
        if ((state.needsPicture || chroma != null) && texture.isAvailable && size.width > 8) {
            val w = maxOf(2, size.width / 2)
            val h = maxOf(2, size.height / 2)
            val reuse = fxPicture?.takeIf { it.width == w && it.height == h }
                ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { fxPicture = it }
            picture = texture.getBitmap(reuse)
            if (chroma != null && picture != null) picture = keyedPreview(picture, chroma)
        }
        fxLayer.show(picture, state, positionMs, grayFilter, chroma != null)
        maskPreview(clip)
        applyCamera()
    }

    /** The look of the cut that is running now, if it is one of the newer kinds. */
    private fun cutLook(): Transitions.Look? {
        val index = project.indexAt(positionMs)
        val clip = project.clips[index]
        if (index == 0 || clip.transition == 0 || positionMs > project.videoMs) return null
        val p = Transitions.progress(clip, positionMs - project.startOf(index)) ?: return null
        return Transitions.look(clip, p)
    }

    /** Where the incoming picture is during a swipe, as fractions of the frame. */
    private fun swipeOffset(): Pair<Float, Float> {
        val index = project.indexAt(positionMs)
        val clip = project.clips[index]
        if (index == 0 || clip.transition == 0) return 0f to 0f
        val p = Transitions.progress(clip, positionMs - project.startOf(index)) ?: return 0f to 0f
        val (dx, dy) = Transitions.direction(clip.transition)
        return dx * (p - 1) to dy * (p - 1)
    }

    private fun prepareSwipes(outWidth: Int, outHeight: Int) {
        for (i in 1 until project.clips.size) {
            if (project.clips[i].transition == 0) continue
            val previous = project.clips[i - 1]
            val gray = project.fxAt(project.startOf(i) - 1).gray
            val key = listOf<Any>(previous, outWidth, outHeight, gray, project.fill)
            if (key in swipePictures) continue
            swipePictures[key] = null
            frameLoader.execute {
                val picture = Transitions.lastFrame(this, previous, outWidth / 2, outHeight / 2, gray, project.fill)
                handler.post { swipePictures[key] = picture }
            }
        }
    }

    private fun updateSwipe(index: Int, outWidth: Int, outHeight: Int, width: Int, height: Int) {
        prepareSwipes(outWidth, outHeight)
        val clip = project.clips[index]
        val previous = project.clips.getOrNull(index - 1)
        val p = if (previous == null) null else Transitions.progress(clip, positionMs - project.startOf(index))
        val look = if (previous != null && p != null && clip.transition != 0) Transitions.look(clip, p) else null
        if (look == null || look.cover <= 0f) cover.visibility = View.GONE
        else {
            cover.setBackgroundColor(if (look.coverWhite) Color.WHITE else Color.BLACK)
            cover.alpha = look.cover
            cover.visibility = View.VISIBLE
        }
        if (previous == null || p == null || (look != null && look.oldAlpha <= 0.003f)
        ) {
            swipeView.visibility = View.GONE
            return
        }
        val gray = project.fxAt(project.startOf(index) - 1).gray
        val picture = swipePictures[listOf<Any>(previous, outWidth, outHeight, gray, project.fill)]
        if ((swipeView.drawable as? BitmapDrawable)?.bitmap !== picture) swipeView.setImageBitmap(picture)
        val (dx, dy) = Transitions.direction(clip.transition)
        swipeView.visibility = View.VISIBLE
        swipeView.translationX = (dx * p + (look?.oldDx ?: 0f)) * width
        swipeView.translationY = (dy * p + (look?.oldDy ?: 0f)) * height
        swipeView.scaleX = look?.oldScaleX ?: 1f
        swipeView.scaleY = look?.oldScaleY ?: 1f
        swipeView.rotation = look?.oldRotation ?: 0f
        swipeView.alpha = look?.oldAlpha ?: 1f
    }

    private fun updateLayers(outWidth: Int, width: Int, height: Int, scale: Float) {
        val items: List<Timed> = project.overlays + project.texts
        val ids = items.map { it.id }
        layerViews.keys.filter { it !in ids }.forEach {
            layers.removeView(layerViews.remove(it)!!.view)
        }
        items.forEachIndexed { order, item ->
            val holder = layerViews.getOrPut(item.id) {
                val view = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_XY }
                layers.addView(view, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.LEFT))
                LayerView(view)
            }
            val view = holder.view
            view.translationZ = order.toFloat()
            view.visibility = if ((item.visibleAt(positionMs) && !item.meta.hidden) || item.id == editingId) View.VISIBLE else View.GONE
            // A picture far from the white line gives its memory back until it is needed again
            if (view.visibility != View.VISIBLE && item is Overlay && holder.drawn != null && holder.wanted == null &&
                (item.endMs < positionMs - 3000 || item.atMs > positionMs + 3000)
            ) {
                view.setImageDrawable(null)
                holder.drawn = null
            }
            if (view.visibility != View.VISIBLE) {
                // A text that is not on screen is not drawn at all, and gives its picture back when far away
                if (item is TextLayer && holder.drawn != null && (item.endMs < positionMs - 3000 || item.atMs > positionMs + 3000)) {
                    view.setImageDrawable(null)
                    holder.drawn = null
                }
                return@forEachIndexed
            }
            val border = if (item.id == editingId || item.id == selected) editBorder else null
            if (view.foreground !== border) view.foreground = border
            // While its text is edited, show it at rest without the animation
            val pose = if (item.id == editingId && !playing) Animations.rest(item, positionMs)
            else Animations.pose(item, positionMs)
            val w: Int
            val h: Int
            if (item is TextLayer) {
                // Only the look redraws the picture, not position, time or animation
                val shown = if (item.id == editingId && !playing) item.content else TextMotion.shown(item, positionMs)
                val drawn = item.copy(
                    content = shown, x = 0f, y = 0f, atMs = 0, endMs = 0, fromMs = 0, animIn = 0, animOut = 0,
                    keys = emptyList(), motion = 0, motionPower = 0f, motionSpeed = 0f,
                    follow = emptyList(), followDx = 0f, followDy = 0f,
                    inMs = 0, inPower = 0f, outMs = 0, outPower = 0f
                ).let { if (TextStyles.isLive(item)) it.copy(atMs = (positionMs - item.atMs) / 80) else it } to outWidth
                if (drawn != holder.drawn) {
                    holder.drawn = drawn
                    view.setImageBitmap(TextRender.bitmap(this, item.copy(content = shown), outWidth, (positionMs - item.atMs).coerceAtLeast(0)))
                }
                val bitmap: Bitmap = (view.drawable as BitmapDrawable).bitmap
                w = (bitmap.width * scale).toInt()
                h = (bitmap.height * scale).toInt()
            } else {
                val overlay = item as Overlay
                w = (overlay.scale * width).toInt()
                h = w * overlay.height / overlay.width
                if (view.visibility == View.VISIBLE) loadPicture(overlay, holder)
            }
            resize(view, w, h)
            view.scaleX = pose.zoom * pose.stretch
            view.scaleY = pose.zoom
            view.rotation = pose.rotation
            view.alpha = pose.alpha
            view.translationX = pose.x * width - w / 2f
            view.translationY = pose.y * height - h / 2f
        }
    }

    /** Overlay videos are previewed as a series of still frames. */
    private fun loadPicture(overlay: Overlay, holder: LayerView) {
        val step = (if (overlay.isVideo) overlay.localTime(positionMs).coerceAtLeast(0) / 200 else 0L) to (overlay.chroma to overlay.adjust)
        if (holder.drawn == step || holder.wanted != null) return
        holder.wanted = step
        frameLoader.execute {
            val picture = runCatching {
                if (overlay.isVideo) {
                    val retriever = retrievers.getOrPut(overlay.id) {
                        MediaMetadataRetriever().apply { setDataSource(this@MainActivity, overlay.uri) }
                    }
                    Media.frame(retriever, step.first * 200, 360, 360)
                } else Media.picture(this, overlay.uri, 720)
            }.getOrNull()?.let { raw ->
                val keyed = overlay.chroma?.let { ChromaKey.apply(raw, it, ChromaKey.load(this, it.background, 720)) } ?: raw
                overlay.adjust?.apply(keyed) ?: keyed
            }
            handler.post {
                holder.wanted = null
                holder.drawn = step
                if (picture != null) holder.view.setImageBitmap(picture)
            }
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

    private fun clock(ms: Long) = String.format(java.util.Locale.US, "%02d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10)

    // ---------- Export ----------

    private fun export() {
        pause()
        closePanel()
        select(null)
        if (project.clips.isEmpty()) return toast("اول یک ویدیو اضافه کن")
        qualityDialog { shortSide, quality, fps -> runExport(shortSide, quality, fps) }
    }

    /** Asks for the size and the quality of the finished video. */
    private fun qualityDialog(then: (Int, Int, Int) -> Unit) {
        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        val sizes = listOf(360, 480, 720, 1080)
        var sizeIndex = prefs.getInt("export_size", 2).coerceIn(0, 3)
        var quality = prefs.getInt("export_quality", 1).coerceIn(0, 2)
        val rates = listOf(0, 24, 30, 60)
        var rateIndex = prefs.getInt("export_rate", 0).coerceIn(0, 3)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        val info = TextView(this).apply {
            setTextColor(ACCENT)
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        fun refreshInfo() {
            val (w, h) = project.canvasSize(sizes[sizeIndex])
            val megabytes = exportBitrate(w, h, quality, rates[rateIndex]) / 8.0 * project.lengthMs / 1000 / 1_000_000
            info.text = "${w}×${h}  ·  حدود ${megabytes.roundToInt().coerceAtLeast(1)} مگابایت"
        }
        fun choices(title: String, names: List<String>, current: () -> Int, choose: (Int) -> Unit) {
            box.addView(TextView(this).apply {
                text = title
                setTextColor(Color.WHITE)
                setPadding(0, dp(10), 0, dp(6))
            })
            val row = LinearLayout(this)
            val chips = names.mapIndexed { i, name ->
                TextView(this).apply {
                    text = name
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                }.also { chip ->
                    row.addView(chip, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(3), 0, dp(3), 0) })
                }
            }
            fun paint() = chips.forEachIndexed { i, chip ->
                chip.background = if (i == current()) GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(VIOLET, RED)
                ).apply { cornerRadius = dp(16).toFloat() } else rounded(SURFACE, 16)
            }
            chips.forEachIndexed { i, chip ->
                chip.setOnClickListener { choose(i); paint(); refreshInfo() }
            }
            paint()
            box.addView(row)
        }
        choices("وضوح", listOf("360p", "480p", "720p", "1080p"), { sizeIndex }) { sizeIndex = it }
        choices("کیفیت", listOf("کم", "متوسط", "بالا"), { quality }) { quality = it }
        choices("فریم‌ریت", listOf("اصلی", "24", "30", "60"), { rateIndex }) { rateIndex = it }
        box.addView(info)
        refreshInfo()
        AlertDialog.Builder(this)
            .setTitle("کیفیت خروجی")
            .setView(box)
            .setPositiveButton("ساخت خروجی") { _, _ ->
                prefs.edit().putInt("export_size", sizeIndex).putInt("export_quality", quality)
                    .putInt("export_rate", rateIndex).apply()
                then(sizes[sizeIndex], quality, rates[rateIndex])
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun exportBitrate(width: Int, height: Int, quality: Int, fps: Int = 0): Int =
        (width.toLong() * height * (if (fps > 0) fps else 30) * listOf(0.05, 0.09, 0.15)[quality]).toInt()
            .coerceIn(500_000, 30_000_000)

    private fun runExport(shortSide: Int, quality: Int, fps: Int) {
        val output = File(cacheDir, "export_${System.currentTimeMillis()}.mp4")
        // Free the phone's decoders for the export
        player.stop()
        audioPlayers.values.forEach { it.stop() }
        setBusy(true)

        val job = Exporter(this, project.withoutHidden(), shortSide, fps)
        val (outWidth, outHeight) = job.frameSize
        exporter = job
        val running = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(this)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setBitrate(exportBitrate(outWidth, outHeight, quality, fps)).build()
                    )
                    .build()
            )
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    transformer = null
                    job.release()
                    saveToGallery(output)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    output.delete()
                    finishExport()
                    val reason = generateSequence<Throwable>(exportException) { it.cause }
                        .mapNotNull { it.message }.distinct().joinToString("\n")
                    exportFailed("${exportException.errorCodeName}\n\n$reason")
                }
            })
            .build()
        transformer = running
        runCatching { running.start(job.composition(), output.absolutePath) }.onFailure {
            output.delete()
            finishExport()
            exportFailed(it.message ?: it.javaClass.simpleName)
            return
        }
        trackProgress()
    }

    private fun finishExport() {
        transformer = null
        exporter?.release()
        exporter = null
        setBusy(false)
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
            val result = runCatching {
                check(file.length() > 0) { "ویدیوی خالی ساخته شد" }
                target = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)!!
                contentResolver.openOutputStream(target!!)!!.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                contentResolver.update(target!!, values, null, null)
            }
            if (result.isFailure) target?.let { runCatching { contentResolver.delete(it, null, null) } }
            file.delete()
            runOnUiThread {
                finishExport()
                val saved = target
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (result.isSuccess && saved != null) exportSaved(saved)
                else exportFailed(result.exceptionOrNull()?.message ?: "ذخیره ناموفق بود")
            }
        }
    }

    private fun exportFailed(reason: String) {
        if (isFinishing || isDestroyed) return
        AlertDialog.Builder(this)
            .setTitle("خروجی ساخته نشد")
            .setMessage("$reason\n\nوضوح یا کیفیت را کمتر کن و دوباره امتحان کن.")
            .setPositiveButton("باشه", null)
            .show()
    }

    /** The video is in the gallery: a tick, with buttons to watch it, send it on, or go back. */
    private fun exportSaved(video: Uri) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(24), dp(24), dp(16))
        }
        val tick = ImageView(this).apply {
            setImageResource(R.drawable.ic_check)
            setColorFilter(Color.WHITE)
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(VIOLET, RED)).apply { shape = GradientDrawable.OVAL }
            contentDescription = "ذخیره شد: Movies/VideoEditor"
            scaleX = 0.3f
            scaleY = 0.3f
        }
        box.addView(tick, LinearLayout.LayoutParams(dp(84), dp(84)))
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        box.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(20) })
        val dialog = AlertDialog.Builder(this).setView(box).create()
        fun action(icon: Int, name: String, run: () -> Unit) {
            val button = ImageView(this).apply {
                setImageResource(icon)
                setColorFilter(ACCENT)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = rounded(SURFACE, 24)
                contentDescription = name
                tooltipText = name
                setOnClickListener { run() }
            }
            row.addView(button, LinearLayout.LayoutParams(dp(48), dp(48)).apply { setMargins(dp(8), 0, dp(8), 0) })
        }
        action(R.drawable.ic_play, "پخش") {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }
        }
        action(R.drawable.ic_share_out, "اشتراک‌گذاری") {
            val send = Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, video)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri("", video)
            runCatching { startActivity(Intent.createChooser(send, null)) }
        }
        action(R.drawable.ic_close, "بستن") { dialog.dismiss() }
        dialog.show()
        dialog.window?.setBackgroundDrawable(rounded(0xFF140D1F.toInt(), 24))
        tick.animate().scaleX(1f).scaleY(1f).setDuration(280)
            .setInterpolator(android.view.animation.OvershootInterpolator()).start()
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

    /** Nothing is written over the screen any more. */
    @Suppress("UNUSED_PARAMETER")
    private fun toast(message: String) {}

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
        Choreographer.getInstance().removeFrameCallback(ticker)
        transformer?.cancel()
        exporter?.release()
        timeline.release()
        frameLoader.shutdownNow()
        player.release()
        audioPlayers.values.forEach { it.release() }
        super.onDestroy()
    }

    private companion object {
        val VIOLET = 0xFF8E5CFF.toInt()
        val RED = 0xFFFF3B5C.toInt()
        val TEXT_MAIN = listOf("استایل", "فونت", "انیمیشن", "تنظیمات", "تمپلیت")
        val ACCENT = 0xFFC9A6FF.toInt()
        val INK = 0xFF07050B.toInt()
        val SURFACE = 0xFF1C1428.toInt()
        val COLORS = listOf(
            0xFFFFFFFF, 0xFF000000, 0xFFB388FF, 0xFF7C4DFF, 0xFFFF3B5C, 0xFFE53935, 0xFFFFEB3B,
            0xFFFF9800, 0xFF9FD8FF, 0xFF1E88E5, 0xFFEC407A, 0xFF8E24AA, 0xFF43A047
        ).map { it.toInt() }
    }
}
