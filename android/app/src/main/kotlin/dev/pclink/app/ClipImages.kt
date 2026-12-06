package dev.pclink.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri

/** Pictures for the PC's clipboard (0.10.1, PROTOCOL.md: Folders and clipboard images). */
object ClipImages {
    /** What the PC accepts (PROTOCOL.md): its own limits, so a picture is never refused there. */
    const val MAX_BYTES = 20 * 1024 * 1024
    const val MAX_SIDE = 7680
    /** A converted picture keeps at most this side, enough for a clipboard. */
    const val CONVERTED_SIDE = 4096

    /** The extension to send [mime] as when the PC can open it as it is, else null (convert to JPEG). Pure, unit-tested. */
    fun keepAs(mime: String?, bytes: Int, width: Int, height: Int): String? {
        if (bytes > MAX_BYTES || width !in 1..MAX_SIDE || height !in 1..MAX_SIDE) return null
        return when (mime?.lowercase()) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/bmp", "image/x-ms-bmp" -> "bmp"
            "image/gif" -> "gif"
            else -> null
        }
    }

    /** The power of two to shrink a [width] × [height] picture by so its longer side fits [max]. Pure, unit-tested. */
    fun sampleSize(width: Int, height: Int, max: Int = CONVERTED_SIDE): Int {
        var s = 1
        while (maxOf(width, height) / s > max) s *= 2
        return s
    }

    /** The bytes to send and their extension, or null when [source] is not a picture or cannot be read. */
    fun prepare(context: Context, source: Uri): Pair<ByteArray, String>? = runCatching {
        val resolver = context.contentResolver
        val raw = resolver.openInputStream(source)?.use { input ->
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                buf.write(chunk, 0, n)
                if (buf.size() > 64 * 1024 * 1024) return null
            }
            buf.toByteArray()
        } ?: return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        keepAs(resolver.getType(source), raw.size, bounds.outWidth, bounds.outHeight)?.let { return raw to it }
        val bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.size,
            BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }) ?: return null
        val out = java.io.ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        bitmap.recycle()
        out.toByteArray() to "jpg"
    }.getOrNull()
}
