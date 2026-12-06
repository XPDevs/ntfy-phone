package dev.ntfyphone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Loads the caller photo the agent puts in a `call` envelope.
 *
 * http/https only, 3 MB cap, decoded down to roughly 512 px and kept in a tiny
 * on-device cache keyed by URL, so a repeated caller does not re-download and a
 * bad or slow URL simply falls back to the local monogram/photo.
 */
object CallerImage {
    private const val MAX_BYTES = 3 * 1024 * 1024
    private const val MAX_FILES = 12
    private const val DIR = "caller_images"
    private val main = Handler(Looper.getMainLooper())

    fun load(context: Context, url: String?, onReady: (Bitmap?) -> Unit) {
        val clean = url?.trim().orEmpty()
        if (!isHttp(clean)) {
            onReady(null)
            return
        }
        val app = context.applicationContext
        Thread {
            val bitmap = runCatching { fetch(app, clean) }.getOrNull()
            main.post { onReady(bitmap) }
        }.apply {
            isDaemon = true
            name = "caller-image"
        }.start()
    }

    private fun isHttp(url: String): Boolean =
        url.startsWith("https://") || url.startsWith("http://")

    private fun fetch(context: Context, url: String): Bitmap? {
        val dir = File(context.filesDir, DIR)
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, key(url) + ".img")
        if (file.exists() && file.length() > 0) {
            decode(file.readBytes())?.let { return it }
            runCatching { file.delete() }
        }

        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 8000
        connection.readTimeout = 8000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "NtfyPhone")
        connection.doInput = true
        try {
            if (connection.responseCode !in 200..299) return null
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
            val bitmap = decode(bytes) ?: return null
            runCatching {
                file.writeBytes(bytes)
                trim(dir)
            }
            return bitmap
        } finally {
            runCatching { connection.disconnect() }
        }
    }

    /** Downscale while decoding so a 4K photo never lands in memory whole. */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 512 ||
            bounds.outHeight / (sample * 2) >= 512
        ) {
            sample *= 2
        }
        return BitmapFactory.decodeByteArray(
            bytes,
            0,
            bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }
        )
    }

    private fun trim(dir: File) {
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        if (files.size <= MAX_FILES) return
        files.take(files.size - MAX_FILES).forEach { runCatching { it.delete() } }
    }

    private fun key(url: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(url.toByteArray())
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
