package dev.ntfyphone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One non-call notification kept on this phone. */
data class NotificationRecord(
    val id: String,
    val type: String,
    val title: String,
    val message: String,
    val source: String,
    val tags: List<String>,
    val receivedAt: Long,
    val acknowledged: Boolean = false,
    val acknowledgedAt: Long = 0L,
    val repeats: Int = 0
)

/**
 * Local history of alert, urgent and silent notifications.
 *
 * This is the notification equivalent of [History]: it exists so a message that did
 * not ring as a call is still readable, searchable by eye and deletable. It is a
 * small JSON file in the app's private storage and is never uploaded.
 */
object NotificationLog {
    private const val FILE = "notifications.json"
    private const val MAX_ENTRIES = 200
    private const val MAX_MESSAGE = Protocol.MAX_TEXT_CHARS
    private val lock = Any()

    /** Returns false for a duplicate id, so a replay never notifies twice. */
    fun save(c: Context, record: NotificationRecord): Boolean = synchronized(lock) {
        val store = load(c)
        if (store.any { it.id == record.id }) return@synchronized false
        store.add(
            0,
            record.copy(
                title = record.title.take(Protocol.MAX_TITLE_CHARS),
                message = record.message.take(MAX_MESSAGE),
                source = record.source.take(Protocol.MAX_SOURCE_CHARS)
            )
        )
        while (store.size > MAX_ENTRIES) store.removeAt(store.lastIndex)
        saveStore(c, store)
        true
    }

    fun update(c: Context, record: NotificationRecord) = synchronized(lock) {
        val store = load(c)
        val index = store.indexOfFirst { it.id == record.id }
        if (index < 0) return@synchronized
        store[index] = record
        saveStore(c, store)
    }

    fun all(c: Context): List<NotificationRecord> = synchronized(lock) { load(c) }

    fun get(c: Context, id: String): NotificationRecord? = synchronized(lock) {
        load(c).firstOrNull { it.id == id }
    }

    fun count(c: Context): Int = synchronized(lock) { load(c).size }

    fun unacknowledged(c: Context): Int = synchronized(lock) { load(c).count { !it.acknowledged } }

    fun markAcknowledged(c: Context, id: String): Boolean = synchronized(lock) {
        val store = load(c)
        val index = store.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized false
        if (store[index].acknowledged) return@synchronized true
        store[index] = store[index].copy(
            acknowledged = true,
            acknowledgedAt = System.currentTimeMillis()
        )
        saveStore(c, store)
        true
    }

    fun markRepeat(c: Context, id: String, count: Int) = synchronized(lock) {
        val store = load(c)
        val index = store.indexOfFirst { it.id == id }
        if (index < 0) return@synchronized
        store[index] = store[index].copy(repeats = count)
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

    fun typeLabel(type: String): String = when (type) {
        Protocol.TYPE_URGENT -> "Urgent"
        Protocol.TYPE_SILENT -> "Silent"
        else -> "Alert"
    }

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun load(c: Context): MutableList<NotificationRecord> {
        val out = mutableListOf<NotificationRecord>()
        val f = file(c)
        if (!f.exists()) return out
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return out
        val arr = root.optJSONArray("notifications") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            val tags = o.optJSONArray("tags")?.let { array ->
                (0 until array.length()).map { array.optString(it) }
            }.orEmpty()
            out.add(
                NotificationRecord(
                    id = id,
                    type = o.optString("type", Protocol.TYPE_ALERT),
                    title = o.optString("title"),
                    message = o.optString("message"),
                    source = o.optString("source"),
                    tags = tags,
                    receivedAt = o.optLong("receivedAt"),
                    acknowledged = o.optBoolean("acknowledged"),
                    acknowledgedAt = o.optLong("acknowledgedAt"),
                    repeats = o.optInt("repeats")
                )
            )
        }
        return out
    }

    private fun saveStore(c: Context, list: List<NotificationRecord>) {
        val arr = JSONArray()
        list.forEach { n ->
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("type", n.type)
                    put("title", n.title)
                    put("message", n.message)
                    put("source", n.source)
                    put("tags", JSONArray(n.tags))
                    put("receivedAt", n.receivedAt)
                    put("acknowledged", n.acknowledged)
                    put("acknowledgedAt", n.acknowledgedAt)
                    put("repeats", n.repeats)
                }
            )
        }
        val root = JSONObject().put("notifications", arr)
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
