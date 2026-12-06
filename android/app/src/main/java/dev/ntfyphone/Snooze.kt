package dev.ntfyphone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One message waiting to ring again. */
data class SnoozedCall(
    val id: String,
    val caller: String,
    val about: String,
    val avatar: String,
    val text: String,
    val session: String,
    val dueAt: Long,
    val source: String = "",
    val voice: String = ""
)

/**
 * "Ring me again in ten minutes": the message is parked here and an alarm is
 * set. A call screen or a missed/voicemail notification can snooze itself, and
 * the alarm brings the same message back exactly once.
 */
object Snooze {
    const val DELAY_MS = 10 * 60_000L
    const val ACTION_DUE = "dev.ntfyphone.action.SNOOZE_DUE"
    const val ACTION_SNOOZE_MAIL = "dev.ntfyphone.action.SNOOZE_MAIL"
    const val EXTRA_ID = "snooze_id"
    private const val FILE = "snoozes.json"
    private const val MAX_ENTRIES = 20
    private val lock = Any()

    /**
     * Parks the message and sets the alarm. Re-snoozing the same session only
     * moves it forward; it never rings twice.
     */
    fun schedule(
        c: Context,
        caller: String,
        about: String,
        avatar: String,
        text: String,
        session: String,
        delayMs: Long = DELAY_MS,
        source: String = "",
        voice: String = ""
    ): Long {
        val body = text.trim()
        if (body.isBlank()) return 0L
        val id = session.ifBlank { "sn-" + System.currentTimeMillis() }
        val due = System.currentTimeMillis() + delayMs.coerceAtLeast(60_000L)
        synchronized(lock) {
            val entries = load(c).filterNot { it.id == id }.toMutableList()
            entries.add(
                0,
                SnoozedCall(
                    id = id,
                    caller = caller.trim().ifBlank { "Unknown caller" },
                    about = about.trim(),
                    avatar = avatar.trim(),
                    text = body.take(4000),
                    session = session,
                    dueAt = due,
                    source = source.trim(),
                    voice = voice.trim()
                )
            )
            while (entries.size > MAX_ENTRIES) entries.removeAt(entries.lastIndex)
            save(c, entries)
        }
        setAlarm(c, id, due)
        return due
    }

    /** Snoozes a message already sitting in the voicemail inbox. */
    fun scheduleFromMail(c: Context, voicemailId: String): Long {
        val mail = Voicemail.all(c).firstOrNull { it.id == voicemailId } ?: return 0L
        return schedule(c, mail.caller, mail.about, mail.avatar, mail.text, mail.id)
    }

    /** Removes the entry (it is about to ring) and cancels its alarm. */
    fun take(c: Context, id: String): SnoozedCall? = synchronized(lock) {
        val entries = load(c)
        val found = entries.firstOrNull { it.id == id } ?: return@synchronized null
        save(c, entries.filterNot { it.id == id })
        cancelAlarm(c, id)
        found
    }

    fun pending(c: Context): List<SnoozedCall> = synchronized(lock) {
        load(c).sortedBy { it.dueAt }
    }

    fun cancel(c: Context, id: String) = synchronized(lock) {
        val entries = load(c)
        if (entries.none { it.id == id }) return@synchronized
        save(c, entries.filterNot { it.id == id })
        cancelAlarm(c, id)
    }

    fun clearAll(c: Context) = synchronized(lock) {
        load(c).forEach { cancelAlarm(c, it.id) }
        File(c.filesDir, FILE).delete()
        Unit
    }

    /** True when this session is already parked, so the UI can say so. */
    fun isSnoozed(c: Context, session: String): Boolean =
        session.isNotBlank() && pending(c).any { it.id == session }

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

    internal fun alarmRequestCode(id: String): Int = NotificationIds.snoozeAlarm(id)

    private fun alarmIntent(c: Context, id: String): PendingIntent {
        val intent = Intent(c, SnoozeReceiver::class.java).apply {
            action = ACTION_DUE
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

    private fun load(c: Context): MutableList<SnoozedCall> {
        val out = mutableListOf<SnoozedCall>()
        val f = file(c)
        if (!f.exists()) return out
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return out
        val arr = root.optJSONArray("snoozes") ?: return out
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out.add(
                SnoozedCall(
                    id = id,
                    caller = o.optString("caller"),
                    about = o.optString("about"),
                    avatar = o.optString("avatar"),
                    text = o.optString("text"),
                    session = o.optString("session"),
                    dueAt = o.optLong("dueAt"),
                    source = o.optString("source"),
                    voice = o.optString("voice")
                )
            )
        }
        return out
    }

    private fun save(c: Context, list: List<SnoozedCall>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("caller", s.caller)
                    put("about", s.about)
                    put("avatar", s.avatar)
                    put("text", s.text)
                    put("session", s.session)
                    put("dueAt", s.dueAt)
                    put("source", s.source)
                    put("voice", s.voice)
                }
            )
        }
        val root = JSONObject().put("snoozes", arr)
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
