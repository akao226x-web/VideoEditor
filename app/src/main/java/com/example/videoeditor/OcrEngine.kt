package com.example.videoeditor

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The languages the text recogniser can read, and where their data lives on the phone. */
object OcrLanguages {
    class Lang(val code: String, val name: String, val megabytes: Float, val bundled: Boolean)

    val all = listOf(
        Lang("eng", "انگلیسی", 4.1f, true),
        Lang("fas", "فارسی", 0.4f, true),
        Lang("ara", "عربی", 1.4f, false),
        Lang("jpn", "ژاپنی", 2.5f, false)
    )

    private fun root(context: Context) = File(context.filesDir, "ocr")
    fun tessdata(context: Context) = File(root(context), "tessdata")
    fun dataPath(context: Context): String = root(context).absolutePath

    private fun file(context: Context, code: String) = File(tessdata(context), "$code.traineddata")

    fun isInstalled(context: Context, code: String): Boolean = file(context, code).let { it.exists() && it.length() > 100_000 }

    fun installed(context: Context): List<String> = all.map { it.code }.filter { isInstalled(context, it) }

    /** Copies the languages that come inside the app, once. No internet is needed for them. */
    fun prepare(context: Context) {
        tessdata(context).mkdirs()
        for (lang in all) {
            if (!lang.bundled || isInstalled(context, lang.code)) continue
            runCatching {
                context.assets.open("tessdata/${lang.code}.traineddata").use { input ->
                    val target = file(context, lang.code)
                    val temporary = File(target.path + ".part")
                    temporary.outputStream().use { input.copyTo(it) }
                    temporary.renameTo(target)
                }
            }
        }
    }

    /** Installs a language from a file the person picked. */
    fun importFile(context: Context, code: String, uri: Uri): Boolean = runCatching {
        tessdata(context).mkdirs()
        val target = file(context, code)
        val temporary = File(target.path + ".part")
        context.contentResolver.openInputStream(uri)?.use { input -> temporary.outputStream().use { input.copyTo(it) } } ?: return false
        if (temporary.length() < 100_000) { temporary.delete(); return false }
        temporary.renameTo(target)
    }.getOrDefault(false)

    /** Downloads a language (the only thing in the app that needs the internet), reporting the share done. */
    fun download(context: Context, code: String, progress: (Int) -> Unit, cancelled: () -> Boolean): Boolean {
        tessdata(context).mkdirs()
        val target = file(context, code)
        val temporary = File(target.path + ".part")
        var connection: HttpURLConnection? = null
        return try {
            connection = URL("https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/main/$code.traineddata").openConnection() as HttpURLConnection
            connection.connectTimeout = 15000
            connection.readTimeout = 20000
            if (connection.responseCode != 200) return false
            val total = connection.contentLength.toLong()
            var done = 0L
            connection.inputStream.use { input ->
                temporary.outputStream().use { output ->
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        if (cancelled()) { temporary.delete(); return false }
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (total > 0) progress((done * 100 / total).toInt())
                    }
                }
            }
            if (temporary.length() < 100_000) { temporary.delete(); return false }
            temporary.renameTo(target)
        } catch (e: Exception) {
            temporary.delete()
            false
        } finally {
            connection?.disconnect()
        }
    }

    fun remove(context: Context, code: String) {
        file(context, code).delete()
    }
}

/** Reads the writing in a picture, offline, with the languages that are installed. */
object OcrEngine {
    private var api: TessBaseAPI? = null
    private var apiLanguages = ""
    private var onProgress: ((Int) -> Unit)? = null

    // Guards only stop() and recycle(). cancel() runs on the UI thread while recognition holds the object lock,
    // so it must not touch a native handle that release() may be freeing at the same moment.
    private val stopLock = Any()

    /** The engine that is reading right now; set only while the object lock is held by the reading. */
    @Volatile private var running: TessBaseAPI? = null

    /** How big a picture may be for recognition: smaller on phones with little memory, so they do not stall. */
    fun maxSide(context: Context): Int {
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return when {
            manager.isLowRamDevice || manager.memoryClass <= 96 -> 960
            manager.memoryClass <= 160 -> 1280
            else -> 1600
        }
    }

    /** Stops the reading that is going on; the call that is waiting for it ends early. */
    // Counts the cancels. A reading that started before a cancel must not be used, even if it ended normally.
    @Volatile private var cancels = 0

    /** The cancel count now; compare it after a reading to know whether that reading was cancelled. */
    fun cancelCount(): Int = cancels

    fun cancel() {
        cancels++
        synchronized(stopLock) { running?.stop() }
    }

    /** Frees the native memory on a worker thread, because release waits for a running recognition. */
    fun releaseInBackground() {
        Thread({ release() }, "ocr-release").apply { isDaemon = true }.start()
    }

    /** Frees the native memory; called only from a worker thread. */
    @Synchronized
    fun release() {
        disposeApi()
        onProgress = null
    }

    private fun disposeApi() {
        synchronized(stopLock) {
            api?.recycle()
            api = null
        }
        apiLanguages = ""
    }

    @Synchronized
    private fun engine(context: Context, languages: List<String>): TessBaseAPI? {
        val key = languages.sorted().joinToString("+")
        if (api != null && apiLanguages == key) return api
        disposeApi()
        val created = TessBaseAPI { values -> onProgress?.invoke(values.percent) }
        val ok = created.init(OcrLanguages.dataPath(context), key, TessBaseAPI.OEM_LSTM_ONLY)
        if (!ok) {
            created.recycle()
            return null
        }
        // Scattered text (signs, labels, a word on a photo) reads best in this mode
        created.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
        api = created
        apiLanguages = key
        return created
    }

    /**
     * Finds every word with its place. The picture is shrunk first when it is large, and the boxes are
     * scaled back to the picture that was given.
     */
    @Synchronized
    fun recognize(context: Context, source: Bitmap, progress: (Int) -> Unit): OcrResult? {
        OcrLanguages.prepare(context)
        val languages = OcrLanguages.installed(context)
        if (languages.isEmpty()) return null
        onProgress = progress
        val engine = engine(context, languages) ?: return null
        engine.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
        synchronized(stopLock) { running = engine }
        val limit = maxSide(context)
        val scale = min(1f, limit.toFloat() / max(source.width, source.height))
        val small = if (scale < 1f) Bitmap.createScaledBitmap(source, (source.width * scale).roundToInt().coerceAtLeast(1), (source.height * scale).roundToInt().coerceAtLeast(1), true) else source
        try {
            engine.setImage(small)
            engine.getUTF8Text()
            val iterator = engine.getResultIterator() ?: return OcrResult(source.width, source.height, emptyList())
            val words = ArrayList<OcrWord>()
            var line = -1
            var paragraph = -1
            iterator.begin()
            do {
                if (iterator.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_PARA)) paragraph++
                if (iterator.isAtBeginningOf(TessBaseAPI.PageIteratorLevel.RIL_TEXTLINE)) line++
                val text = iterator.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)?.trim().orEmpty()
                val confidence = iterator.confidence(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                val rect: Rect = iterator.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                if (text.any { it.isLetterOrDigit() } && confidence >= 40f && !rect.isEmpty()) {
                    val box = Box(
                        (rect.left / scale).roundToInt(), (rect.top / scale).roundToInt(),
                        (rect.right / scale).roundToInt(), (rect.bottom / scale).roundToInt()
                    ).clip(source.width, source.height)
                    // A face, a tree or a wall can get a word guessed out of it; writing has two clean colours
                    if (!box.isEmpty() && looksLikeWriting(source, box)) words.add(OcrWord(text, box, confidence, max(line, 0), max(paragraph, 0)))
                }
            } while (iterator.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
            iterator.delete()
            return OcrResult(source.width, source.height, words)
        } finally {
            synchronized(stopLock) { running = null }
            onProgress = null
            if (small !== source) small.recycle()
            engine.clear()
        }
    }

    /**
     * True when the box holds writing: most of its pixels are close to one of two clean brightnesses, the
     * way ink on paper is. A photo is full of in-between tones and fails this.
     */
    fun looksLikeWriting(source: Bitmap, box: Box): Boolean {
        val b = box.clip(source.width, source.height)
        if (b.w < 4 || b.h < 6) return false
        val data = IntArray(b.w * b.h)
        source.getPixels(data, 0, b.w, b.l, b.t, b.w, b.h)
        val luma = IntArray(data.size) { i ->
            val c = data[i]
            (0.299 * ((c shr 16) and 255) + 0.587 * ((c shr 8) and 255) + 0.114 * (c and 255)).toInt()
        }
        val sorted = luma.sorted()
        val dark = sorted[sorted.size / 10]
        val light = sorted[sorted.size * 9 / 10]
        if (light - dark < 50) return false
        val mid = (dark + light) / 2
        var clean = 0
        var inkish = 0
        for (v in luma) {
            if (kotlin.math.abs(v - dark) <= 24 || kotlin.math.abs(v - light) <= 24) clean++
            if (v < mid) inkish++
        }
        val share = inkish.toFloat() / luma.size
        return clean >= luma.size * 0.6f && share in 0.03f..0.75f
    }

    /** Reads one marked region (a word the full reading missed). */
    @Synchronized
    fun recognizeRegion(context: Context, source: Bitmap, box: Box): String {
        val languages = OcrLanguages.installed(context)
        if (languages.isEmpty()) return ""
        onProgress = null
        val engine = engine(context, languages) ?: return ""
        val b = box.clip(source.width, source.height)
        if (b.isEmpty()) return ""
        synchronized(stopLock) { running = engine }
        return try {
            engine.setPageSegMode(if (b.w > b.h * 2) TessBaseAPI.PageSegMode.PSM_SINGLE_LINE else TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
            val crop = Bitmap.createBitmap(source, b.l, b.t, b.w, b.h)
            engine.setImage(crop)
            val text = engine.getUTF8Text()?.trim().orEmpty()
            crop.recycle()
            text
        } catch (e: Exception) {
            ""
        } finally {
            synchronized(stopLock) { running = null }
            engine.clear()
        }
    }
}
