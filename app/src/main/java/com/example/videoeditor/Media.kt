package com.example.videoeditor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs

/** Imported videos and songs are copied into the app, so they never disappear from a project. */
object Media {
    private fun folder(context: Context) = File(context.filesDir, "media").apply { mkdirs() }

    /** Saves a drawn picture (a shape, say) among the project's media. */
    fun saveBitmap(context: Context, bitmap: android.graphics.Bitmap): Uri? {
        val file = File(folder(context), "s${System.currentTimeMillis()}.png")
        val ok = runCatching { file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }.isSuccess
        return if (ok) Uri.fromFile(file) else null
    }

    fun import(context: Context, uri: Uri): Uri? {
        val file = File(folder(context), "m${System.currentTimeMillis()}")
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)!!.use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
        }.isSuccess
        if (!copied) file.delete()
        return if (copied) Uri.fromFile(file) else null
    }

    /**
     * Removes copies that no saved project uses any more. Only copies made before the projects were read are
     * looked at, so one that is being imported meanwhile is left alone.
     */
    fun cleanUp(context: Context, projects: List<Project>, readAt: Long) {
        val used = projects.flatMap { project ->
            project.clips.map { it.uri } + project.sounds.map { it.uri } + project.overlays.map { it.uri } +
                project.clips.mapNotNull { it.chroma?.background } + project.overlays.mapNotNull { it.chroma?.background }
        }.mapNotNull { it.path }.toSet()
        folder(context).listFiles()?.filter { it.path !in used && it.lastModified() < readAt }?.forEach { it.delete() }
    }

    /** A picture, upright and no larger than maxSide. */
    fun picture(context: Context, uri: Uri, maxSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val largest = maxOf(info.size.width, info.size.height)
            if (largest > maxSide) {
                decoder.setTargetSize(
                    maxOf(1, info.size.width * maxSide / largest), maxOf(1, info.size.height * maxSide / largest)
                )
            }
        }

    fun frame(retriever: MediaMetadataRetriever, ms: Long, width: Int, height: Int): Bitmap? =
        retriever.getScaledFrameAtTime(
            ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST, maxOf(2, width), maxOf(2, height)
        )?.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) }

    const val BUCKET_MS = 50L

    /** Loudness of the song every 50 ms, scaled so the loudest moment is 1. */
    fun waveform(context: Context, uri: Uri): FloatArray = envelope(context, uri, BUCKET_MS)

    /** Loudness every bucketMs, scaled so the loudest moment is 1. */
    fun envelope(context: Context, uri: Uri, bucketMs: Long): FloatArray {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/")
            }
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val durationUs = format.getLong(MediaFormat.KEY_DURATION)
            val peaks = FloatArray((durationUs / 1000 / bucketMs).toInt() + 1)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)

            val decoder = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var idle = 0
            while (idle < 500) {
                if (!inputDone) {
                    val index = decoder.dequeueInputBuffer(5000)
                    if (index >= 0) {
                        val size = extractor.readSampleData(decoder.getInputBuffer(index)!!, 0)
                        if (size < 0) {
                            decoder.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val index = decoder.dequeueOutputBuffer(info, 5000)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = decoder.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (index >= 0) {
                    idle = 0
                    val buffer = decoder.getOutputBuffer(index)!!
                    buffer.position(info.offset)
                    buffer.limit(info.offset + info.size)
                    val samples = buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
                    // Every 16th frame is plenty for drawing
                    var i = 0
                    while (i < samples.limit()) {
                        val ms = info.presentationTimeUs / 1000 + (i / channels) * 1000L / rate
                        val bucket = (ms / bucketMs).toInt()
                        if (bucket in peaks.indices) {
                            peaks[bucket] = maxOf(peaks[bucket], abs(samples.get(i).toInt()) / 32768f)
                        }
                        i += 16 * channels
                    }
                    decoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else {
                    idle++
                }
            }
            val loudest = peaks.maxOrNull() ?: 0f
            if (loudest > 0) for (i in peaks.indices) peaks[i] /= loudest
            return peaks
        } finally {
            runCatching { codec?.release() }
            extractor.release()
        }
    }
}
