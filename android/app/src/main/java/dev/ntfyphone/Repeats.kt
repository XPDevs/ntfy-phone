package dev.ntfyphone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A notification that should be repeated until it is acknowledged.
 *
 * [count] is how many repetitions have already been delivered. It starts at 1 when
 * the first repeat is scheduled, so the total number of rings is bounded by
 * [max] and can never grow without limit.
 */
data class RepeatEntry(
    val eventId: String,
    val type: String,
    val session: String,
    val title: String,
    val message: String,
    val about: String,
    val avatar: String,
    val source: String,
    val count: Int,
    val max: Int,
    val dueAt: Long,
    val voice: String = ""
)

/**
 * Repeat-until-acknowledged, with a hard ceiling.
 *
 * The user chooses 0 to 3 repetitions and how long to wait before each one
 * (the acknowledgement timeout). Zero disables repeating entirely. Repeats are
 * alarms, so they survive the app being closed, and every one of them is cancelled
 * the moment the notification is acknowledged, answered or declined.
 *
 * Nothing here can ring forever: [max] is clamped to [MAX_REPEATS] on every read and
 * on every write.
 */
object Repeats {
    const val MAX_REPEATS = 3
    const val ACTION = "dev.ntfyphone.action.REPEAT"
    const val EXTRA_ID = "repeat_id"

    private const val FILE = "repeats.json"
    private const val MAX_ENTRIES = 20
    private val lock = Any()

    fun schedule(c: Context, entry: RepeatEntry): Long = synchronized(lock) {
        if (entry.max !in 1..MAX_REPEATS) return@synchronized 0L
        val due = System.currentTimeMillis() + timeoutMs(c).coerceAtLeast(15_000L)
        val saved = entry.copy(
            count = entry.count.coerceIn(1, entry.max),
            max = entry.max.coerceIn(1, MAX_REPEATS),
            dueAt = due
        )
        val entries = load(c).filterNot { it.eventId == saved.eventId }.toMutableList()
        entries.add(0, saved)
        while (entries.size > MAX_ENTRIES) entries.removeAt(entries.lastIndex)
        save(c, entries)
        setAlarm(c, saved.eventId, due)
        due
    }

    fun cancel(c: Context, eventId: String) = synchronized(lock) {
        if (eventId.isBlank()) return@synchronized
        val entries = load(c)
        if (entries.none { it.eventId == eventId }) return@synchronized
        save(c, entries.filterNot { it.eventId == eventId })
        cancelAlarm(c, eventId)
    }

    /** Removes and returns the entry when its alarm fires. */
    fun takeDue(c: Context, eventId: String): RepeatEntry? = synchronized(lock) {
        val entries = load(c)
        val found = entries.firstOrNull { it.eventId == eventId } ?: return@synchronized null
        save(c, entries.filterNot { it.eventId == eventId })
        cancelAlarm(c, eventId)
        found
    }

    fun pending(c: Context, eventId: String): RepeatEntry? = synchronized(lock) {
        load(c).firstOrNull { it.eventId == eventId }
    }

    fun all(c: Context): List<RepeatEntry> = synchronized(lock) { load(c) }

    /**
     * Applies a changed user limit immediately. Turning repeats off removes every
     * pending alarm; lowering the count drops entries that can no longer fire inside
     * the new limit. Without this, a preference change would only affect new messages.
     */
    fun limitTo(c: Context, max: Int) = synchronized(lock) {
        val entries = load(c)
        if (max <= 0) {
            entries.forEach { cancelAlarm(c, it.eventId) }
            File(c.filesDir, FILE).delete()
            return@synchronized
        }
        val kept = entries.mapNotNull { entry ->
            if (entry.max <= max) entry
            else if (entry.count > max) {
                cancelAlarm(c, entry.eventId)
                null
            } else {
                entry.copy(max = max)
            }
        }
        save(c, kept)
    }

    fun clearAll(c: Context) = synchronized(lock) {
        load(c).forEach { cancelAlarm(c, it.eventId) }
        File(c.filesDir, FILE).delete()
        Unit
    }

    private fun timeoutMs(c: Context): Long = Prefs.ackTimeoutSec(c) * 1000L

    // ------------------------------------------------------------------ alarm

    private fun setAlarm(c: Context, id: String, dueAt: Long) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val pi = alarmIntent(c, id)
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, pi)
            }
        } catch (_: SecurityException) {
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueAt, pi) }
        }
    }

    private fun cancelAlarm(c: Context, id: String) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(alarmIntent(c, id)) }
    }

    internal fun alarmRequestCode(id: String): Int = NotificationIds.repeatAlarm(id)

    private fun alarmIntent(c: Context, id: String): PendingIntent {
        val intent = Intent(c, RepeatReceiver::class.java).apply {
            action = ACTION
            putExtra(EXTRA_ID, id)
        }
        return PendingIntent.getBroadcast(
            c,
            alarmRequestCode(id),
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    // ---------------------------------------------------------------- storage

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun load(c: Context): MutableList<RepeatEntry> {
        val out = mutableListOf<RepeatEntry>()
        val f = file(c)
        if (!f.exists()) return out
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return out
        val arr = root.optJSONArray("repeats") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("eventId")
            if (id.isBlank()) continue
            out.add(
                RepeatEntry(
                    eventId = id,
                    type = o.optString("type", Protocol.TYPE_ALERT),
                    session = o.optString("session"),
                    title = o.optString("title"),
                    message = o.optString("message"),
                    about = o.optString("about"),
                    avatar = o.optString("avatar"),
                    source = o.optString("source"),
                    count = o.optInt("count", 1).coerceIn(1, MAX_REPEATS),
                    max = o.optInt("max", 1).coerceIn(1, MAX_REPEATS),
                    dueAt = o.optLong("dueAt"),
                    voice = o.optString("voice")
                )
            )
        }
        return out
    }

    private fun save(c: Context, list: List<RepeatEntry>) {
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(
                JSONObject().apply {
                    put("eventId", e.eventId)
                    put("type", e.type)
                    put("session", e.session)
                    put("title", e.title)
                    put("message", e.message)
                    put("about", e.about)
                    put("avatar", e.avatar)
                    put("source", e.source)
                    put("count", e.count)
                    put("max", e.max)
                    put("dueAt", e.dueAt)
                    put("voice", e.voice)
                }
            )
        }
        val root = JSONObject().put("repeats", arr)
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
