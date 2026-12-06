package dev.pclink.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Saves a screenshot from the PC into the phone's gallery (Pictures/PC Link), as the original JPEG. */
object ScreenshotSaver {
    const val ALBUM = "PC Link"

    /** "PCLink_MIT_20261205_184501.jpg": the PC name keeps only letters, digits, "-" and "_". Pure, so it is unit-tested. */
    fun fileName(pcName: String?, now: LocalDateTime): String {
        val pc = pcName.orEmpty().replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').take(32).ifEmpty { "PC" }
        return "PCLink_${pc}_${now.format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))}.jpg"
    }

    /** Android 9 and older need the storage permission to write to Pictures; 10+ use MediaStore without it. */
    val needsStoragePermission: Boolean get() = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

    fun save(context: Context, jpeg: ByteArray, name: String): Boolean = saveToGallery(context, jpeg, name, "image/jpeg") != null

    /** Saves a picture in Pictures/PC Link (0.10.1: also clipboard PNGs); its gallery address, or null when it failed. */
    fun saveToGallery(context: Context, bytes: ByteArray, name: String, mime: String): android.net.Uri? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ALBUM")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("no output stream")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM).apply { mkdirs() }
            val file = File(dir, name)
            file.writeBytes(bytes)
            android.media.MediaScannerConnection.scanFile(context, arrayOf(file.absolutePath), arrayOf(mime), null)
            android.net.Uri.fromFile(file)
        }
    }.getOrNull()
}
