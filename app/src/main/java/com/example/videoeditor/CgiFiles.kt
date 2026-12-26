package com.example.videoeditor

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Saves pictures, videos and project packages to the shared folders, and reads project packages back. */
internal object CgiFiles {

    fun savePicture(context: Context, bitmap: Bitmap) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Creative_CGI_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Creative")
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: error("فضای ذخیره در دسترس نیست")
        val ok = runCatching {
            resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: false
        }.getOrDefault(false)
        if (!ok) {
            resolver.delete(uri, null, null)
            error("نوشتن فایل انجام نشد")
        }
    }

    /** Copies a finished video into Movies/Creative and removes the temporary file. */
    fun saveVideo(context: Context, file: File) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "Creative_CGI_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Creative")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: error("فضای ذخیره در دسترس نیست")
        try {
            resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        } finally {
            file.delete()
        }
    }

    /** The project and its sound in one zip file, in Download/Creative. Returns the file name. */
    fun saveProjectZip(context: Context, json: String, audio: File?): String {
        val name = "Creative_CGI_${System.currentTimeMillis()}.zip"
        val temp = File(context.cacheDir, name)
        try {
            ZipOutputStream(FileOutputStream(temp)).use { z ->
                z.putNextEntry(ZipEntry("project.json"))
                z.write(json.toByteArray(Charsets.UTF_8))
                z.closeEntry()
                if (audio != null) {
                    z.putNextEntry(ZipEntry("audio/${audio.name}"))
                    audio.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Creative")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("فضای ذخیره در دسترس نیست")
            try {
                resolver.openOutputStream(uri)!!.use { out -> temp.inputStream().use { it.copyTo(out) } }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } finally {
            temp.delete()
        }
        return name
    }

    /**
     * Reads a project that was exported as a zip, or a plain project file. The sound inside a zip is copied
     * into [audioDir] under a new name. Throws when the file is not a project.
     */
    fun readProject(context: Context, uri: Uri, audioDir: File): Pair<CgiScene, String> {
        val temp = File(context.cacheDir, "cgi_import")
        try {
            context.contentResolver.openInputStream(uri)!!.use { i -> temp.outputStream().use { i.copyTo(it) } }
            val isZip = temp.inputStream().use { it.read() == 0x50 && it.read() == 0x4B }
            if (!isZip) return CgiFormat.parseProject(temp.readText())
            ZipFile(temp).use { z ->
                val entry = z.getEntry("project.json") ?: error("پروندهٔ پروژه در فایل نیست")
                val json = z.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val (scene, title) = CgiFormat.parseProject(json)
                val audio = scene.audio
                if (audio != null) {
                    val found = z.entries().asSequence().firstOrNull { it.name.startsWith("audio/") && !it.isDirectory }
                    if (found != null) {
                        val newName = "a${System.currentTimeMillis()}"
                        audioDir.mkdirs()
                        z.getInputStream(found).use { i -> File(audioDir, newName).outputStream().use { i.copyTo(it) } }
                        scene.audio = audio.copy(file = newName)
                    } else {
                        scene.audio = null
                    }
                }
                return scene to title
            }
        } finally {
            temp.delete()
        }
    }
}
