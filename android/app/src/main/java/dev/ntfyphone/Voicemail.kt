package dev.ntfyphone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.UUID

/** One voicemail: what the AI would have said if you had answered. */
data class VoicemailRecord(
    val id: String,
    val caller: String,
    val about: String,
    val avatar: String,
    val text: String,
    val receivedAt: Long,
    val heard: Boolean
)

/**
 * Voicemail left by a call that was declined or rang out, and by an agent that
 * sends a `voicemail` envelope directly. Stored on this phone only.
 */
object Voicemail {
    private const val FILE = "voicemails.json"
    private const val MAX_ENTRIES = 200
    private const val MAX_CHARS = 4000
    private val lock = Any()

    /** Returns true only when this is a new message, so a miss notifies once. */
    fun save(
        c: Context,
        id: String,
        caller: String,
        about: String,
        avatar: String,
        text: String,
        receivedAt: Long = System.currentTimeMillis()
    ): Boolean = synchronized(lock) {
        val body = text.trim().take(MAX_CHARS)
        if (body.isBlank()) return@synchronized false
        val key = id.trim().ifBlank {
            "vm-" + System.currentTimeMillis().toString(36) + "-" +
                UUID.randomUUID().toString().take(4)
        }
        val store = load(c)
        if (store.any { it.id == key }) return@synchronized false
        store.add(
            0,
            VoicemailRecord(
                id = key,
                caller = caller.trim().take(60).ifBlank { "Unknown caller" },
                about = about.trim().take(140),
                avatar = avatar.trim(),
                text = body,
                receivedAt = receivedAt,
                heard = false
            )
        )
        while (store.size > MAX_ENTRIES) store.removeAt(store.lastIndex)
        saveStore(c, store)
        true
    }

    fun all(c: Context): List<VoicemailRecord> = synchronized(lock) {
        load(c).sortedByDescending { it.receivedAt }
    }

    fun count(c: Context): Int = synchronized(lock) { load(c).size }

    fun unread(c: Context): Int = synchronized(lock) { load(c).count { !it.heard } }

    fun markHeard(c: Context, id: String) = synchronized(lock) {
        val store = load(c)
        val i = store.indexOfFirst { it.id == id }
        if (i < 0 || store[i].heard) return@synchronized
        store[i] = store[i].copy(heard = true)
        saveStore(c, store)
    }

    fun delete(c: Context, id: String) = synchronized(lock) {
        val store = load(c)
        if (store.removeAll { it.id == id }) saveStore(c, store)
    }

    fun deleteAll(c: Context) = synchronized(lock) {
        File(c.filesDir, FILE).delete()
        Unit
    }

    /** How long the message takes to read, roughly, at a natural pace. */
    fun readTime(text: String): String {
        val words = text.trim().split(Regex("\\s+")).count { it.isNotBlank() }
        val seconds = ((words / 2.6f).toInt() + 3).coerceAtLeast(4)
        val m = seconds / 60
        val s = seconds % 60
        return if (m > 0) "${m}m ${s}s" else "${s}s"
    }

    fun timeLabel(ts: Long): String = History.formatTime(ts)

    fun numberLabel(index: Int): String = String.format(Locale.US, "%d", index + 1)

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun load(c: Context): MutableList<VoicemailRecord> {
        val out = mutableListOf<VoicemailRecord>()
        val f = file(c)
        if (!f.exists()) return out
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return out
        val arr = root.optJSONArray("voicemails") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out.add(
                VoicemailRecord(
                    id = id,
                    caller = o.optString("caller"),
                    about = o.optString("about"),
                    avatar = o.optString("avatar"),
                    text = o.optString("text"),
                    receivedAt = o.optLong("receivedAt"),
                    heard = o.optBoolean("heard")
                )
            )
        }
        return out
    }

    private fun saveStore(c: Context, list: List<VoicemailRecord>) {
        val arr = JSONArray()
        list.forEach { v ->
            arr.put(
                JSONObject().apply {
                    put("id", v.id)
                    put("caller", v.caller)
                    put("about", v.about)
                    put("avatar", v.avatar)
                    put("content", v.message)
                    put("receivedAt", v.receivedAt)
                    put("heard", v.heard)
                }
            )
        }
        val root = JSONObject().put("voicemails", arr)
        runCatching {
            val tmp = File(c.filesDir, "$FILE.tmp")
            tmp.writeText(root.toString())
            if (!tmp.renameTo(file(c))) {
                file(c).writeText(tmp.readText())
                tmp.delete()
            }
        }
    }
}
