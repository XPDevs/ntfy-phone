package dev.ntfyphone

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Tiny ntfy client: no SDK, no dependencies.
 *
 * Listening is a short poll every ~1.5 s with since=<last message id>, so the
 * topics cache is replayed exactly once and a dropped connection resumes where
 * it stopped. Publishing is a JSON POST to the server root.
 */
object Ntfy {
    private const val TAG = "Ntfy"
    private const val POLL_INTERVAL_MS = 1500L

    data class Msg(
        val id: String,
        val title: String,
        val text: String,
        val tags: List<String>,
        /** ntfy priority: 1 min, 2 low, 3 default, 4 high, 5 urgent. */
        val priority: Int = 3,
        /** The server's message time in epoch milliseconds, or 0 when not given. */
        val timeMs: Long = 0L
    )

    class Subscription {
        @Volatile
        var stopped: Boolean = false
            private set

        @Volatile
        private var conn: HttpURLConnection? = null

        fun stop() {
            stopped = true
            try {
                conn?.disconnect()
            } catch (_: Exception) {
            }
        }

        internal fun attach(c: HttpURLConnection) {
            conn = c
            if (stopped) try {
                c.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Polls {server}/{topic}/json?poll=1&since=… until [sub] is stopped.
     * [onCursor] is called with every new message id so the caller can persist it.
     */
    fun poll(
        server: String,
        topic: String,
        since: String,
        sub: Subscription,
        onState: (String) -> Unit,
        onCursor: (String) -> Unit,
        onMessage: (Msg) -> Unit
    ) {
        Thread {
            var cursor = since
            var backoff = 1000L
            var connected = false
            while (!sub.stopped) {
                try {
                    val url = URL(
                        "${server.trimEnd('/')}/$topic/json?poll=1&since=" +
                            URLEncoder.encode(cursor, "UTF-8")
                    )
                    val c = url.openConnection() as HttpURLConnection
                    c.connectTimeout = 12000
                    c.readTimeout = 20000
                    c.instanceFollowRedirects = true
                    c.setRequestProperty("Accept", "application/x-ndjson")
                    c.doInput = true
                    sub.attach(c)
                    if (!connected) {
                        connected = true
                        onState("connected")
                    }
                    BufferedReader(InputStreamReader(c.inputStream, Charsets.UTF_8)).use { reader ->
                        while (!sub.stopped) {
                            val line = reader.readLine() ?: break
                            if (line.isBlank()) continue
                            // A single ntfy JSON line is the message plus a small
                            // envelope. Anything far larger is refused before parsing.
                            if (line.length > Protocol.MAX_BODY_CHARS + 4096) {
                                Log.w(TAG, "skipping an oversized message")
                                continue
                            }
                            val obj = runCatching { JSONObject(line) }.getOrNull() ?: continue
                            if (obj.optString("event") != "message") continue
                            val id = obj.optString("id")
                            if (id.isNotBlank() && id != cursor) {
                                cursor = id
                                onCursor(id)
                            }
                            val tags = obj.optJSONArray("tags")?.let { arr ->
                                (0 until arr.length()).map { arr.optString(it) }
                            } ?: emptyList()
                            onMessage(
                                Msg(
                                    id = id,
                                    title = obj.optString("title"),
                                    text = obj.optString("message"),
                                    tags = tags,
                                    priority = obj.optInt("priority", 3).coerceIn(1, 5),
                                    timeMs = obj.optLong("time", 0L)
                                        .takeIf { it > 0L }
                                        ?.times(1000L)
                                        ?: 0L
                                )
                            )
                        }
                    }
                    c.disconnect()
                    backoff = 1000L
                } catch (e: Exception) {
                    if (sub.stopped) break
                    Log.w(TAG, "poll failed: ${e.message}")
                    connected = false
                    onState("reconnecting")
                    try {
                        Thread.sleep(backoff)
                    } catch (_: InterruptedException) {
                        break
                    }
                    backoff = (backoff * 2).coerceAtMost(15000L)
                    continue
                }
                try {
                    Thread.sleep(POLL_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
            onState("stopped")
        }.apply {
            isDaemon = true
            name = "ntfy-poll"
        }.start()
    }

    /**
     * Posts one message. Returns the HTTP status, or -1 when the request itself
     * failed, so the caller can tell a rate limit (429) from a real problem.
     */
    fun publish(server: String, topic: String, text: String, title: String, tags: List<String>): Int {
        return try {
            val c = URL("${server.trimEnd('/')}/").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().apply {
                put("topic", topic)
                put("message", text)
                if (title.isNotBlank()) put("title", title)
                put("tags", JSONArray(tags))
                put("priority", 3)
            }.toString()
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            if (code !in 200..299) Log.w(TAG, "publish http $code")
            c.disconnect()
            code
        } catch (e: Exception) {
            Log.w(TAG, "publish failed", e)
            -1
        }
    }
}
