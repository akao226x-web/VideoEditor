package com.example.videoeditor

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.UUID

/** One spoken line: times are in milliseconds from the start of the piece that was sent. */
data class SpokenLine(val startMs: Long, val endMs: Long, val text: String)

/** The six looks of a subtitle. Each has its own colours, place and animation. */
object SubtitleStyles {
    val names = listOf("کلاسیک", "زرد قوی", "نئون", "تایپ‌رایتر", "پاپ صورتی", "طلایی")

    /** Fonts are numbered as in TextRender: 0 vazirmatn, 1 lalezar, 9 blaka, 11 elmessiri, 6 rakkas, 14 cairo. */
    fun apply(style: Int, layer: TextLayer): TextLayer = when (style) {
        // White on a dark box at the bottom, fades in and out
        0 -> layer.copy(
            font = 0, size = 50f, color = 0xFFFFFFFF.toInt(), background = 0xAA000000.toInt(),
            stroke = 0, glow = false, shadow = 0, x = 0.5f, y = 0.86f,
            animIn = 1, animOut = 1, inMs = 250, outMs = 250, motion = 0, bgRadius = 0.3f
        )
        // Big yellow letters with a black border, jumps in
        1 -> layer.copy(
            font = 1, size = 60f, color = 0xFFFFD60A.toInt(), background = 0,
            stroke = 0xFF000000.toInt(), strokeWidth = 0.18f, glow = false,
            shadow = 0xFF000000.toInt(), shadowBlur = 0.25f, shadowX = 0.04f, shadowY = 0.08f,
            x = 0.5f, y = 0.68f, animIn = 7, animOut = 1, inMs = 350, outMs = 200, inPower = 0.4f, motion = 0
        )
        // Cyan neon glow that breathes slowly
        2 -> layer.copy(
            font = 14, size = 54f, color = 0xFF00F0FF.toInt(), background = 0,
            stroke = 0xFF0A2540.toInt(), strokeWidth = 0.08f, glow = true, shadow = 0,
            x = 0.5f, y = 0.78f, animIn = 1, animOut = 1, inMs = 400, outMs = 300,
            motion = 2, motionPower = 0.15f, motionSpeed = 0.2f
        )
        // Green text on a dark green box at the top, typed letter by letter
        3 -> layer.copy(
            font = 0, size = 46f, color = 0xFF7CFFB2.toInt(), background = 0xCC0B3D2E.toInt(),
            stroke = 0, glow = false, shadow = 0, x = 0.5f, y = 0.12f,
            animIn = 0, animOut = 1, inMs = 200, outMs = 250, motion = 1, motionSpeed = 0.55f, bgRadius = 0.15f
        )
        // Pink poster letters in the middle, grow in and float like a wave
        4 -> layer.copy(
            font = 6, size = 64f, color = 0xFFFF2E93.toInt(), background = 0,
            stroke = 0xFFFFFFFF.toInt(), strokeWidth = 0.2f, glow = false,
            shadow = 0x88000000.toInt(), shadowBlur = 0.3f, shadowX = 0.03f, shadowY = 0.07f,
            x = 0.5f, y = 0.45f, animIn = 6, animOut = 6, inMs = 350, outMs = 250, inPower = 0.5f,
            motion = 3, motionPower = 0.4f, motionSpeed = 0.35f
        )
        // Soft gold at the very bottom, rises in from below
        else -> layer.copy(
            font = 11, size = 52f, color = 0xFFFFE9A8.toInt(), background = 0,
            stroke = 0, glow = false, shadow = 0xCC000000.toInt(), shadowBlur = 0.5f, shadowX = 0.02f, shadowY = 0.06f,
            x = 0.5f, y = 0.92f, animIn = 2, animOut = 3, inMs = 400, outMs = 300, inPower = 0.25f, motion = 0
        )
    }
}

/** Pulls the sound out of a video, sends it to the OpenAI speech service and translates the lines to Persian. */
object Subtitles {
    private const val BASE = "https://api.openai.com/v1"
    // The service accepts files up to 25 MB
    private const val MAX_BYTES = 24L * 1024 * 1024

    class Failure(message: String) : Exception(message)

    /** Copies the sound of [startMs, endMs) of the video into an .m4a file without changing it. */
    fun extractAudio(context: Context, uri: Uri, startMs: Long, endMs: Long, out: File) {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var track = -1
            for (i in 0 until extractor.trackCount) {
                if (extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    track = i
                    break
                }
            }
            if (track < 0) throw Failure("این ویدیو صدا ندارد")
            val format = extractor.getTrackFormat(track)
            if (format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC) {
                throw Failure("فرمت صدای این ویدیو پشتیبانی نمی‌شود (فقط AAC)")
            }
            extractor.selectTrack(track)
            extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val muxer = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val muxTrack = muxer.addTrack(format)
            muxer.start()
            val buffer = ByteBuffer.allocate(1 shl 20)
            val info = MediaCodec.BufferInfo()
            var base = -1L
            while (true) {
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val time = extractor.sampleTime
                if (time > endMs * 1000) break
                if (time >= startMs * 1000) {
                    if (base < 0) base = time
                    info.set(0, size, time - base, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                    muxer.writeSampleData(muxTrack, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
            muxer.release()
        } finally {
            extractor.release()
        }
        if (out.length() > MAX_BYTES) throw Failure("صدای این قسمت بیشتر از ۲۵ مگابایت است؛ ویدیو را کوتاه‌تر کن")
        if (out.length() == 0L) throw Failure("صدایی پیدا نشد")
    }

    private fun connect(path: String, key: String): HttpURLConnection =
        (URL("$BASE$path").openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $key")
        }

    private fun read(connection: HttpURLConnection): String {
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val detail = try {
                JSONObject(text).getJSONObject("error").getString("message")
            } catch (e: Exception) {
                text.take(200)
            }
            throw Failure(
                when (code) {
                    401 -> "کلید API درست نیست"
                    429 -> "سقف استفاده یا اعتبار حساب تمام شده است"
                    else -> "خطای سرویس ($code): $detail"
                }
            )
        }
        return text
    }

    /** Writes the lines that were spoken; the language is found by the service itself. */
    fun transcribe(file: File, key: String): List<SpokenLine> {
        val boundary = "----" + UUID.randomUUID()
        val connection = connect("/audio/transcriptions", key)
        connection.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        connection.outputStream.use { out ->
            fun field(name: String, value: String) {
                out.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
            }
            field("model", "whisper-1")
            field("response_format", "verbose_json")
            out.write(
                ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"audio.m4a\"\r\n" +
                    "Content-Type: audio/mp4\r\n\r\n").toByteArray()
            )
            file.inputStream().use { it.copyTo(out) }
            out.write("\r\n--$boundary--\r\n".toByteArray())
        }
        val segments = JSONObject(read(connection)).optJSONArray("segments") ?: return emptyList()
        val lines = ArrayList<SpokenLine>()
        for (i in 0 until segments.length()) {
            val s = segments.getJSONObject(i)
            val text = s.optString("text").trim()
            if (text.isEmpty()) continue
            lines += SpokenLine((s.getDouble("start") * 1000).toLong(), (s.getDouble("end") * 1000).toLong(), text)
        }
        return lines
    }

    /** English, Japanese and Persian lines all come out as Persian; lines that are Persian already stay as they are. */
    fun toPersian(lines: List<SpokenLine>, key: String): List<SpokenLine> {
        val result = ArrayList<SpokenLine>()
        for (batch in lines.chunked(40)) {
            val input = JSONArray().also { array -> batch.forEach { array.put(it.text) } }
            val body = JSONObject()
                .put("model", "gpt-4o-mini")
                .put("temperature", 0.2)
                .put("response_format", JSONObject().put("type", "json_object"))
                .put(
                    "messages", JSONArray()
                        .put(
                            JSONObject().put("role", "system").put(
                                "content",
                                "You translate subtitle lines into natural, short, spoken Persian (Farsi). " +
                                    "The lines may be English, Japanese or Persian. Keep Persian lines as they are, " +
                                    "only fixing obvious typos. Translate every other line. " +
                                    "Return JSON: {\"t\": [...]} with exactly the same number of items, in the same order."
                            )
                        )
                        .put(JSONObject().put("role", "user").put("content", input.toString()))
                )
            val connection = connect("/chat/completions", key)
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val reply = JSONObject(read(connection)).getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
            val translated = JSONObject(reply).getJSONArray("t")
            if (translated.length() != batch.size) throw Failure("ترجمه کامل نشد؛ دوباره امتحان کن")
            batch.forEachIndexed { i, line -> result += line.copy(text = translated.getString(i).trim()) }
        }
        return result
    }

    /** Long lines are cut at spaces so a subtitle never fills the screen; the time is shared by length. */
    fun split(line: SpokenLine, maxChars: Int = 42): List<SpokenLine> {
        if (line.text.length <= maxChars) return listOf(line)
        val words = line.text.split(" ")
        val parts = ArrayList<String>()
        var current = ""
        for (word in words) {
            if (current.isNotEmpty() && current.length + word.length + 1 > maxChars) {
                parts += current
                current = word
            } else current = if (current.isEmpty()) word else "$current $word"
        }
        if (current.isNotEmpty()) parts += current
        val total = parts.sumOf { it.length }.coerceAtLeast(1)
        var at = line.startMs
        return parts.map { part ->
            val end = at + (line.endMs - line.startMs) * part.length / total
            SpokenLine(at, end, part).also { at = end }
        }
    }
}
