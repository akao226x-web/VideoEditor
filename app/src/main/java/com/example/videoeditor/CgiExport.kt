package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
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
        val caps = codec.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val rate = minOf(bitrate(w, h, fps, r.fine), caps.videoCapabilities?.bitrateRange?.upper ?: Int.MAX_VALUE)
        format.setInteger(MediaFormat.KEY_BIT_RATE, rate)
        // Without asking, many phones use the simplest profile, which smears moving pictures
        val high = MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
        val most = caps.profileLevels.filter { it.profile == high }.maxOfOrNull { it.level }
        val level = AvcLevel.needed(w, h, fps, rate)?.takeIf { most != null && it <= most }
        val muxer = MediaMuxer(silent.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val info = MediaCodec.BufferInfo()
        val shot = CgiShot(context.resources.displayMetrics.density)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // A fine render is drawn larger and shrunk: triangle edges come out smooth and do not crawl when they move
        val over = if (r.fine) 1.5f else 1f
        val large = if (over > 1f) runCatching {
            Bitmap.createBitmap((w * over).toInt(), (h * over).toInt(), Bitmap.Config.ARGB_8888)
        }.getOrNull() else null
        val bigShot = large?.let { CgiShot(context.resources.displayMetrics.density * over) }
        val shrink = Canvas(bitmap)
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        val whole = Rect(0, 0, w, h)
        var track = -1
        var started = false
        var codecStarted = false

        val state = CgiDrain()

        fun drain(endOfStream: Boolean) {
            while (true) {
                // After the last buffer nothing more comes out, so a second drain must not wait for it
                if (state.done()) return
                val index = codec.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (!endOfStream) return
                    if (!state.silent()) error("encoder stopped answering")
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
                    val ended = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    state.got(ended)
                    codec.releaseOutputBuffer(index, false)
                    if (ended) return
                }
            }
        }

        var broken: Throwable? = null
        try {
            try {
                if (level != null) {
                    format.setInteger(MediaFormat.KEY_PROFILE, high)
                    format.setInteger(MediaFormat.KEY_LEVEL, level)
                }
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
            } catch (e: Exception) {
                // An encoder that refuses the better profile is set up the plain way
                codec.reset()
                format.removeKey(MediaFormat.KEY_PROFILE)
                format.removeKey(MediaFormat.KEY_LEVEL)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
            }
            codecStarted = true
            for (i in 0 until frames) {
                if (cancelled) break
                // Saved video always uses the full mesh, whatever the preview quality is
                val at = i * scene.fps / fps.toFloat()
                if (large != null && bigShot != null) {
                    bigShot.render(scene, at, large, false)
                    shrink.drawBitmap(large, null, whole, smooth)
                } else shot.render(scene, at, bitmap, false)
                val last = i == frames - 1
                var input: Int
                var waited = 0
                while (true) {
                    input = codec.dequeueInputBuffer(10_000)
                    if (input >= 0) break
                    if (++waited > 600) error("encoder does not take pictures")
                    drain(false)
                }
                val image = codec.getInputImage(input) ?: error("encoder does not accept pictures")
                if (pixels.size != w * h) pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                CgiYuv.convert(
                    pixels, w, h,
                    CgiYuv.Plane(image.planes[0].buffer, image.planes[0].rowStride, image.planes[0].pixelStride),
                    CgiYuv.Plane(image.planes[1].buffer, image.planes[1].rowStride, image.planes[1].pixelStride),
                    CgiYuv.Plane(image.planes[2].buffer, image.planes[2].rowStride, image.planes[2].pixelStride)
                )
                val size = w * h * 3 / 2
                codec.queueInputBuffer(
                    input, 0, size, i * 1_000_000L / fps,
                    if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0
                )
                drain(last)
                val percent = (i + 1) * 100 / frames
                main.post { onProgress(percent) }
            }
            if (!cancelled && frames > 0) drain(true)  // no-op when the last frame already ended the stream
        } finally {
            if (codecStarted) runCatching { codec.stop() }
            runCatching { codec.release() }
            if (started) runCatching { muxer.stop() }.onFailure { broken = it }
            runCatching { muxer.release() }
            bitmap.recycle()
            large?.recycle()
        }
        // A file that could not be closed properly does not play: that is reported, not saved
        if (!cancelled) {
            broken?.let { throw it }
            if (!started) error("ویدیویی ساخته نشد")
        }
    }

    private fun bitrate(w: Int, h: Int, fps: Int, fine: Boolean): Int {
        // Moving pictures with fine detail need far more than still ones
        val perPixel = if (fine) 0.3 else 0.14
        return (w * h * fps * perPixel).toInt().coerceIn(2_000_000, 40_000_000)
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
            t.start(Composition.Builder(listOf(video, soundBuilder.build())).setTransmuxVideo(true).build(), mixed.absolutePath)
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
