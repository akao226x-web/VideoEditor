package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.DefaultGainProvider
import androidx.media3.common.audio.GainProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import kotlin.math.max

/**
 * Renders the animation frame by frame into an H.264 file, then adds the sound with Media3 when the project has one.
 * Runs on its own thread; progress and the end are reported on the main thread.
 */
@OptIn(UnstableApi::class)
internal class CgiVideoExport(
    private val context: Context,
    private val scene: CgiScene,
    private val audio: File?,
    private val onProgress: (Int) -> Unit,
    private val onDone: (String?) -> Unit
) {
    @Volatile
    private var cancelled = false
    private val main = Handler(Looper.getMainLooper())
    private var transformer: Transformer? = null
    private val silent = File(context.cacheDir, "cgi_silent.mp4")
    private val mixed = File(context.cacheDir, "cgi_mixed.mp4")
    private var pixels = IntArray(0)

    fun start() {
        Thread({ run() }, "cgi-render").start()
    }

    fun cancel() {
        cancelled = true
        main.post { transformer?.cancel() }
    }

    private fun finish(error: String?) {
        main.post { onDone(error) }
    }

    private fun run() {
        try {
            encode()
            if (cancelled) error("لغو شد")
            if (audio == null) saveInBackground(silent) else mixAudio(audio)
        } catch (e: Throwable) {
            silent.delete()
            mixed.delete()
            finish(if (cancelled) "لغو شد" else (e.message ?: e.javaClass.simpleName))
        }
    }

    private fun encode() {
        val r = scene.render
        val (w, h) = r.size()
        val fps = r.fps
        val frames = scene.durSec * fps
        if (frames <= 0) error("مدت ویدیو صفر است")
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate(w, h, fps, r.fine))
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(silent.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val info = MediaCodec.BufferInfo()
        val shot = CgiShot(context.resources.displayMetrics.density)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        var track = -1
        var started = false
        var codecStarted = false

        fun drain(endOfStream: Boolean) {
            var quiet = 0
            while (true) {
                val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!endOfStream) return
                    if (++quiet > 600) error("encoder stopped answering")
                } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    started = true
                } else if (index >= 0) {
                    val buffer = codec.getOutputBuffer(index)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        muxer.writeSampleData(track, buffer, info)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            codecStarted = true
            for (i in 0 until frames) {
                if (cancelled) break
                // Saved video always uses the full mesh, whatever the preview quality is
                shot.render(scene, i * scene.fps / fps.toFloat(), bitmap, false)
                val last = i == frames - 1
                var input: Int
                while (true) {
                    input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) break
                    drain(false)
                }
                val image = codec.getInputImage(input) ?: error("encoder does not accept pictures")
                if (pixels.size != w * h) pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                writeYuv(pixels, image, w, h)
                val size = w * h * 3 / 2
                codec.queueInputBuffer(
                    input, 0, size, i * 1_000_000L / fps,
                    if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                )
                drain(last)
                val percent = (i + 1) * 100 / frames
                main.post { onProgress(percent) }
            }
            if (!cancelled && frames > 0) drain(true)
        } finally {
            if (codecStarted) runCatching { codec.stop() }
            runCatching { codec.release() }
            if (started) runCatching { muxer.stop() }
            runCatching { muxer.release() }
            bitmap.recycle()
        }
    }

    /** Converts the picture to the encoder's YUV 4:2:0 layout, using the planes the encoder gives. */
    private fun writeYuv(argb: IntArray, image: Image, w: Int, h: Int) {
        val yp = image.planes[0]
        val up = image.planes[1]
        val vp = image.planes[2]
        val yBuf = yp.buffer
        val uBuf = up.buffer
        val vBuf = vp.buffer
        for (y in 0 until h) {
            val row = y * yp.rowStride
            for (x in 0 until w) {
                val c = argb[y * w + x]
                val r = (c shr 16) and 255
                val g = (c shr 8) and 255
                val b = c and 255
                val luma = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yBuf.put(row + x * yp.pixelStride, luma.coerceIn(0, 255).toByte())
            }
        }
        for (y in 0 until h / 2) for (x in 0 until w / 2) {
            var sr = 0
            var sg = 0
            var sb = 0
            for (dy in 0..1) for (dx in 0..1) {
                val c = argb[(y * 2 + dy) * w + x * 2 + dx]
                sr += (c shr 16) and 255
                sg += (c shr 8) and 255
                sb += c and 255
            }
            val r = sr / 4
            val g = sg / 4
            val b = sb / 4
            val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
            val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
            uBuf.put(y * up.rowStride + x * up.pixelStride, u.coerceIn(0, 255).toByte())
            vBuf.put(y * vp.rowStride + x * vp.pixelStride, v.coerceIn(0, 255).toByte())
        }
    }

    private fun bitrate(w: Int, h: Int, fps: Int, fine: Boolean): Int {
        val perPixel = if (fine) 0.12 else 0.07
        return (w * h * fps * perPixel).toInt().coerceIn(1_000_000, 16_000_000)
    }

    /** Media3 adds the sound to the silent picture. Runs on the main thread, as Transformer requires. */
    private fun mixAudio(file: File) {
        val length = scene.durSec * 1000L
        main.post {
            if (cancelled) {
                finish("لغو شد")
                return@post
            }
            val info = scene.audio
            val offsetMs = info?.offsetMs ?: 0L
            val volume = (info?.volume ?: 1f).coerceIn(0f, 1f)
            val video = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_VIDEO))
                .addItem(
                    EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(silent)))
                        .setRemoveAudio(true)
                        .build()
                )
                .build()
            val clip = MediaItem.Builder()
                .setUri(Uri.fromFile(file))
                .setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder()
                        .setEndPositionMs(max(1L, length - offsetMs))
                        .build()
                )
                .build()
            val soundBuilder = EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO))
            if (offsetMs > 0) soundBuilder.addGap(offsetMs * 1000)
            soundBuilder.addItem(
                EditedMediaItem.Builder(clip)
                    .setRemoveVideo(true)
                    .setEffects(Effects(listOf(GainProcessor(DefaultGainProvider.Builder(volume).build())), emptyList()))
                    .build()
            )
            val t = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        transformer = null
                        silent.delete()
                        saveInBackground(mixed)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        transformer = null
                        silent.delete()
                        mixed.delete()
                        finish(exportException.message ?: exportException.javaClass.simpleName)
                    }
                })
                .build()
            transformer = t
            t.start(Composition.Builder(listOf(video, soundBuilder.build())).build(), mixed.absolutePath)
        }
    }

    private fun saveInBackground(file: File) {
        Thread {
            try {
                CgiFiles.saveVideo(context, file)
                finish(null)
            } catch (e: Exception) {
                finish(e.message ?: e.javaClass.simpleName)
            } finally {
                mixed.delete()
            }
        }.start()
    }
}
