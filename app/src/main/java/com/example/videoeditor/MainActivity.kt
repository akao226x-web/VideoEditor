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
import android.util.TypedValue
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.*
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
    private lateinit var caption: TextView
    private lateinit var timeLabel: TextView
    private lateinit var playButton: Button
    private lateinit var timeline: TimelineView
    private lateinit var toolbar: View
    private lateinit var panel: LinearLayout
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
        buildUi()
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

    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { action() }
    }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(Color.rgb(14, 14, 16))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        root.addView(column, MATCH_PARENT, MATCH_PARENT)

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(button("خروجی ⬆") { export() })
        timeLabel = TextView(this).apply {
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        top.addView(timeLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        playButton = button("▶") { togglePlay() }
        top.addView(playButton)
        column.addView(top)

        stage = FrameLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR }
        screen = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        mover = FrameLayout(this)
        texture = TextureView(this)
        caption = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            gravity = Gravity.CENTER
        }
        mover.addView(texture, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        screen.addView(mover, MATCH_PARENT, MATCH_PARENT)
        screen.addView(caption, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER_HORIZONTAL))
        stage.addView(screen, FrameLayout.LayoutParams(0, 0, Gravity.CENTER))
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) stage.post { updatePreview() }
        }
        column.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        timeline = TimelineView(this) { time ->
            pause()
            closePanel()
            seek(time)
        }
        timeline.layoutDirection = View.LAYOUT_DIRECTION_LTR
        column.addView(timeline, MATCH_PARENT, dp(96))

        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
            visibility = View.GONE
        }
        column.addView(panel)

        toolbar = buildToolbar()
        column.addView(toolbar)

        busy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), 0, dp(32), 0)
            setBackgroundColor(0xEE000000.toInt())
            isClickable = true
            visibility = View.GONE
        }
        busy.addView(TextView(this).apply {
            text = "در حال ساخت ویدیو… برنامه را نبند"
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        busy.addView(progressBar, MATCH_PARENT, WRAP_CONTENT)
        busy.addView(button("لغو") {
            transformer?.cancel()
            transformer = null
            setBusy(false)
        })
        root.addView(busy, MATCH_PARENT, MATCH_PARENT)
        setContentView(root)
    }

    private fun buildToolbar(): View {
        val row = LinearLayout(this).apply { setPadding(dp(4), dp(6), dp(4), dp(10)) }
        fun tool(icon: String, label: String, action: () -> Unit) {
            val square = TextView(this).apply {
                text = "$icon\n$label"
                setTextColor(Color.WHITE)
                textSize = 13f
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(Color.rgb(36, 36, 42))
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    pause()
                    closePanel()
                    action()
                }
            }
            row.addView(square, LinearLayout.LayoutParams(dp(74), dp(74)).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        tool("➕", "ویدیو") {
            videoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }
        tool("✂️", "برش") { split() }
        tool("🗑️", "حذف") { deleteClip() }
        tool("🎵", "آهنگ") { chooseMusic() }
        tool("🔊", "صدا") { volumePanel() }
        tool("◆", "کی‌فریم") { keyframePanel() }
        tool("⏩", "سرعت") { speedPanel() }
        tool("🔄", "چرخش") { editClip { it.copy(rotation = (it.rotation + 90) % 360) } }
        tool("🎨", "سیاه‌وسفید") { editClip { it.copy(gray = !it.gray) } }
        tool("🔤", "متن") { textDialog() }
        tool("↩️", "برگشت") { undo() }
        return HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
    }

    // ---------- Panels ----------

    private fun openPanel() {
        panel.removeAllViews()
        panel.visibility = View.VISIBLE
        toolbar.visibility = View.GONE
    }

    private fun closePanel() {
        panel.visibility = View.GONE
        toolbar.visibility = View.VISIBLE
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
            }
        }
        panel.addView(button("تأیید ✓") { closePanel() })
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
        panel.addView(button("تأیید ✓") { closePanel() })
    }

    private fun keyframePanel() {
        val index = currentIndex() ?: return
        val time = sourceTime(index)
        remember()
        openPanel()
        var key = project.clips[index].transformAt(time).copy(timeMs = time)

        fun others() = project.clips[index].keyframes.filter { abs(it.timeMs - time) > 100 }
        fun save(new: Keyframe) {
            key = new
            val keys = (others() + new).sortedBy { it.timeMs }
            replaceClip(index, project.clips[index].copy(keyframes = keys))
            timeline.project = project
            updatePreview()
        }
        save(key)

        slider("بزرگ‌نمایی (٪)", 20, 300, (key.zoom * 100).roundToInt()) { save(key.copy(zoom = it / 100f)) }
        slider("جابه‌جایی افقی", -100, 100, (key.x * 100).roundToInt()) { save(key.copy(x = it / 100f)) }
        slider("جابه‌جایی عمودی", -100, 100, (key.y * 100).roundToInt()) { save(key.copy(y = it / 100f)) }
        slider("زاویه", -180, 180, key.angle.roundToInt()) { save(key.copy(angle = it.toFloat())) }

        val row = LinearLayout(this)
        row.addView(button("تأیید ✓") { closePanel() })
        row.addView(button("حذف این کی‌فریم") {
            replaceClip(index, project.clips[index].copy(keyframes = others()))
            closePanel()
            refresh()
        })
        panel.addView(row)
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
        thread {
            val retriever = MediaMetadataRetriever()
            val clip = runCatching {
                retriever.setDataSource(this, uri)
                fun read(key: Int) = retriever.extractMetadata(key)!!.toInt()
                var width = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                var height = read(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val turn = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                if (turn == "90" || turn == "270") width = height.also { height = width }
                val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                Clip(uri, duration, width, height)
            }.getOrNull()
            runCatching { retriever.release() }
            runOnUiThread {
                if (clip == null) toast("این ویدیو خوانده نشد")
                else change(project.copy(clips = project.clips + clip))
            }
        }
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
        val retriever = MediaMetadataRetriever()
        val duration = runCatching {
            retriever.setDataSource(this, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
        }.getOrDefault(0L)
        runCatching { retriever.release() }
        if (duration <= 0) return toast("این آهنگ خوانده نشد")
        change(project.copy(music = uri, musicDurationMs = duration))
    }

    private fun textDialog() {
        val input = EditText(this).apply { setText(project.text) }
        AlertDialog.Builder(this)
            .setTitle("متن روی ویدیو")
            .setView(input)
            .setPositiveButton("تأیید") { _, _ -> change(project.copy(text = input.text.toString().trim())) }
            .setNegativeButton("انصراف", null)
            .show()
    }

    // ---------- Preview ----------

    /** Reloads both players after the project changes. */
    private fun refresh() {
        pause()
        timeline.project = project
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
        playButton.text = "⏸"
    }

    private fun pause() {
        player.pause()
        musicPlayer.pause()
        playButton.text = "▶"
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
        timeLabel.text = "${clock(positionMs)} / ${clock(project.lengthMs)}"
        screen.visibility = if (project.clips.isEmpty()) View.INVISIBLE else View.VISIBLE
        if (project.clips.isEmpty() || stage.width == 0) return

        val (outWidth, outHeight) = project.canvasSize()
        val scale = minOf(stage.width.toFloat() / outWidth, stage.height.toFloat() / outHeight)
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

        caption.visibility = if (project.text.isEmpty()) View.GONE else View.VISIBLE
        caption.text = project.text
        caption.setTextSize(TypedValue.COMPLEX_UNIT_PX, 48 * scale)
        caption.translationY = height * 0.875f - caption.height / 2f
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
        exporter.start(Exporter.composition(project), output.absolutePath)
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

    override fun onStop() {
        super.onStop()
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
}
