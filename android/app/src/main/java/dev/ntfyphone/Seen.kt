package dev.ntfyphone

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Remembers which ntfy message ids have already been handled. ntfy replays its
 * cache when a connection drops, and a replayed ring must not ring twice.
 */
object Seen {
    private const val FILE = "seen_ids.json"
    private const val MAX = 500
    private val lock = Any()
    private var cached: LinkedHashSet<String>? = null

    fun contains(c: Context, id: String): Boolean {
        if (id.isBlank()) return false
        return synchronized(lock) { load(c).contains(id) }
    }

    /** A reset should forget message ids too, like a fresh install. */
    fun clear(c: Context) {
        synchronized(lock) {
            cached = null
            runCatching { file(c).delete() }
        }
    }

    fun add(c: Context, id: String) {
        if (id.isBlank()) return
        synchronized(lock) {
            val set = load(c)
            if (!set.add(id)) return@synchronized
            while (set.size > MAX) {
                val iterator = set.iterator()
                if (!iterator.hasNext()) break
                iterator.next()
                iterator.remove()
            }
            runCatching { file(c).writeText(JSONArray(set).toString()) }
        }
    }

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun load(c: Context): LinkedHashSet<String> {
        cached?.let { return it }
        val set = LinkedHashSet<String>()
        runCatching {
            val f = file(c)
            if (f.exists()) {
                val arr = JSONArray(f.readText())
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i)
                    if (id.isNotBlank()) set.add(id)
                }
            }
        }
        cached = set
        return set
    }
}
