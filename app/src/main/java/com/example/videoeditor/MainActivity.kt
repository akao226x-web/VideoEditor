package com.example.videoeditor

import android.content.ContentValues
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.SpannableString
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.*
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.RgbFilter
import androidx.media3.effect.ScaleAndRotateTransformation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.effect.TextOverlay
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.ui.PlayerView
import com.google.android.material.slider.RangeSlider
import java.io.File
import kotlin.concurrent.thread

@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private lateinit var player: ExoPlayer
    private lateinit var slider: RangeSlider
    private lateinit var trimLabel: TextView
    private lateinit var exportButton: Button
    private lateinit var pickButton: Button
    private lateinit var progressBar: ProgressBar

    private var videoUri: Uri? = null
    private var durationMs = 0L
    private var rotation = 0
    private val speeds = floatArrayOf(1f, 1.5f, 2f, 0.5f)
    private var speedIndex = 0
    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())

    private val picker =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) loadVideo(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        slider = findViewById(R.id.trimSlider)
        trimLabel = findViewById(R.id.trimLabel)
        exportButton = findViewById(R.id.exportButton)
        pickButton = findViewById(R.id.pickButton)
        progressBar = findViewById(R.id.progress)

        player = ExoPlayer.Builder(this).build()
        findViewById<PlayerView>(R.id.playerView).player = player
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && durationMs == 0L && player.duration != C.TIME_UNSET) {
                    setupSlider(player.duration)
                }
            }
        })

        slider.isEnabled = false
        slider.addOnChangeListener { s, value, fromUser ->
            updateTrimLabel()
            if (fromUser) player.seekTo((value * 1000).toLong())
        }

        pickButton.setOnClickListener {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
        }

        val rotateButton = findViewById<Button>(R.id.rotateButton)
        rotateButton.setOnClickListener {
            rotation = (rotation + 90) % 360
            rotateButton.text = "چرخش: $rotation درجه"
        }

        val speedButton = findViewById<Button>(R.id.speedButton)
        speedButton.setOnClickListener {
            speedIndex = (speedIndex + 1) % speeds.size
            speedButton.text = "سرعت: ${speeds[speedIndex]}x"
            player.setPlaybackSpeed(speeds[speedIndex])
        }

        findViewById<CheckBox>(R.id.muteCheck).setOnCheckedChangeListener { _, checked ->
            player.volume = if (checked) 0f else 1f
        }

        exportButton.setOnClickListener { export() }
    }

    private fun loadVideo(uri: Uri) {
        videoUri = uri
        durationMs = 0
        slider.isEnabled = false
        exportButton.isEnabled = false
        player.setMediaItem(MediaItem.fromUri(uri))
        player.prepare()
    }

    private fun setupSlider(duration: Long) {
        durationMs = duration
        val seconds = maxOf(duration / 1000f, 0.1f)
        slider.valueFrom = 0f
        slider.valueTo = seconds
        slider.values = listOf(0f, seconds)
        slider.isEnabled = true
        exportButton.isEnabled = true
        updateTrimLabel()
    }

    private fun updateTrimLabel() {
        val (start, end) = slider.values
        trimLabel.text = "برش: از %.1f تا %.1f ثانیه".format(start, end)
    }

    private fun export() {
        val uri = videoUri ?: return
        val (start, end) = slider.values
        if (end - start < 0.5f) {
            toast("بازه‌ی برش خیلی کوتاهه")
            return
        }

        val item = MediaItem.Builder()
            .setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs((start * 1000).toLong())
                    .setEndPositionMs(minOf((end * 1000).toLong(), durationMs))
                    .build()
            )
            .build()

        val videoEffects = mutableListOf<Effect>()
        if (rotation != 0) {
            // Media3 rotates counter-clockwise
            videoEffects += ScaleAndRotateTransformation.Builder()
                .setRotationDegrees((360 - rotation).toFloat())
                .build()
        }
        if (findViewById<CheckBox>(R.id.grayCheck).isChecked) {
            videoEffects += RgbFilter.createGrayscaleFilter()
        }
        val text = findViewById<EditText>(R.id.textInput).text.toString().trim()
        if (text.isNotEmpty()) {
            // Fixed output height keeps the text size consistent
            videoEffects += Presentation.createForHeight(720)
            videoEffects += OverlayEffect(listOf(makeText(text)))
        }

        val speed = speeds[speedIndex]
        val builder = EditedMediaItem.Builder(item)
            .setRemoveAudio(findViewById<CheckBox>(R.id.muteCheck).isChecked)
            .setEffects(Effects(emptyList(), videoEffects))
        if (speed != 1f) {
            builder.setSpeed(object : SpeedProvider {
                override fun getSpeed(timeUs: Long) = speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
            })
        }

        val output = File(cacheDir, "export_${System.currentTimeMillis()}.mp4")
        player.pause()
        setBusy(true)

        transformer = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, result: ExportResult) {
                    saveToGallery(output)
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    result: ExportResult,
                    exception: ExportException
                ) {
                    output.delete()
                    setBusy(false)
                    toast("خطا: ${exception.errorCodeName}")
                }
            })
            .build()
        transformer?.start(builder.build(), output.absolutePath)
        trackProgress()
    }

    private fun makeText(text: String): TextOverlay {
        val span = SpannableString(text)
        val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        span.setSpan(AbsoluteSizeSpan(48), 0, text.length, flags)
        span.setSpan(ForegroundColorSpan(Color.WHITE), 0, text.length, flags)
        span.setSpan(BackgroundColorSpan(0x99000000.toInt()), 0, text.length, flags)
        val settings = StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, -0.75f)
            .build()
        return TextOverlay.createStaticTextOverlay(span, settings)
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
        transformer = null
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

    private fun setBusy(busy: Boolean) {
        exportButton.isEnabled = !busy
        pickButton.isEnabled = !busy
        progressBar.progress = 0
        progressBar.visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onStop() {
        super.onStop()
        player.pause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        transformer?.cancel()
        player.release()
        super.onDestroy()
    }
}
