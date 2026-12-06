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
 * Loads the caller photo a sender puts in a notification.
 *
 * The URL comes from an untrusted topic, so the download is deliberately paranoid:
 * https only, every resolved address checked against [SafeUrl] (no LAN, loopback,
 * link-local or metadata services), redirects followed by hand and revalidated at
 * each hop, a content-type check, a size cap and an image-signature check before a
 * single byte is decoded. Images are decoded down to roughly 512 px and kept in a
 * tiny on-device cache keyed by URL, so a repeated caller does not re-download and a
 * bad or slow URL simply falls back to the local monogram or photo.
 *
 * DNS is resolved once per request and then used by the connection. A hostile DNS
 * server could still answer differently for the connection itself; that residual
 * rebinding window is documented in PRIVACY.md and bounded by the address rules.
 */
object CallerImage {
    private const val MAX_BYTES = 3 * 1024 * 1024
    private const val MAX_FILES = 12
    private const val MAX_REDIRECTS = 3
    private const val MAX_DIMENSION = 4096
    private const val DIR = "caller_images"
    private val main = Handler(Looper.getMainLooper())

    fun load(context: Context, url: String?, onReady: (Bitmap?) -> Unit) {
        val clean = url?.trim().orEmpty()
        if (clean.isEmpty()) {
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

    private fun fetch(context: Context, raw: String): Bitmap? {
        val dir = File(context.filesDir, DIR)
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, key(raw) + ".img")
        if (file.exists() && file.length() > 0) {
            decode(file.readBytes())?.let { return it }
            runCatching { file.delete() }
        }

        var current: URL = SafeUrl.validate(raw)?.url ?: return null
        var hops = 0
        while (true) {
            // Revalidate every hop: a redirect must not become an escape hatch.
            val approved = SafeUrl.validate(current.toString()) ?: return null
            val connection = approved.url.openConnection() as HttpURLConnection
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "NtfyPhone/${BuildInfo.VERSION}")
            connection.setRequestProperty("Accept", "image/png,image/jpeg,image/webp,image/gif")
            connection.doInput = true
            try {
                val code = connection.responseCode
                if (code in 300..399) {
                    if (hops++ >= MAX_REDIRECTS) return null
                    val location = connection.getHeaderField("Location") ?: return null
                    current = runCatching { URL(approved.url, location) }.getOrNull() ?: return null
                    continue
                }
                if (code !in 200..299) return null
                val type = connection.contentType?.substringBefore(';')?.trim()?.lowercase()
                if (type == null || !type.startsWith("image/")) return null
                if (connection.contentLengthLong > MAX_BYTES) return null
                val bytes = readCapped(connection) ?: return null
                if (!ImageSniffer.isImage(bytes)) return null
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
    }

    /** Reads at most [MAX_BYTES]; null as soon as the server sends more. */
    private fun readCapped(connection: HttpURLConnection): ByteArray? {
        return connection.inputStream.use { input ->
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
    }

    /** Downscale while decoding so a 4K photo never lands in memory whole. */
    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        // Refuse decompression bombs rather than allocating gigabytes for a photo.
        if (bounds.outWidth > MAX_DIMENSION || bounds.outHeight > MAX_DIMENSION) return null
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

    /** Deletes every cached photo. Called by Reset everything, as the policy promises. */
    fun clear(context: Context) {
        val dir = File(context.filesDir, DIR)
        dir.listFiles()?.forEach { runCatching { it.delete() } }
        runCatching { dir.delete() }
    }

    private fun trim(dir: File) {
        val files = dir.listFiles()?.sortedBy { it.lastModified() } ?: return
        if (files.size <= MAX_FILES) return
        files.take(files.size - MAX_FILES).forEach { runCatching { it.delete() } }
    }

    private fun key(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        return digest.joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}

/** One place for the version string the app reports to servers it talks to. */
object BuildInfo {
    const val VERSION = "2.4.0"
}
