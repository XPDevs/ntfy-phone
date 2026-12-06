package dev.ntfyphone

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A call, keyed by the session id the agent sent. */
data class CallRecord(
    val session: String,
    val startedAt: Long,
    val endedAt: Long,
    val outcome: String,
    val turnCount: Int,
    val caller: String = "",
    val acknowledgedAt: Long = 0L
)

/** One line of a call: what the agent said, or what you said back. */
data class TranscriptLine(
    val session: String,
    val ts: Long,
    val speaker: String,
    val text: String,
    val msgId: String
)

/**
 * Local call log: a `calls` table and a `transcript` table joined on `session`.
 * Kept in one small JSON file in the app's private storage; never uploaded.
 */
object History {
    private const val FILE = "call_log.json"
    private const val SPEAKER_AGENT = "agent"
    private const val SPEAKER_USER = "user"
    private val lock = Any()

    private class Store(
        val calls: MutableList<CallRecord> = mutableListOf(),
        val lines: MutableList<TranscriptLine> = mutableListOf()
    )

    fun startCall(c: Context, session: String, caller: String = ""): CallRecord = synchronized(lock) {
        val store = load(c)
        store.calls.firstOrNull { it.session == session }?.let { existing ->
            if (caller.isNotBlank() && existing.caller != caller) {
                val updated = existing.copy(caller = caller)
                store.calls[store.calls.indexOf(existing)] = updated
                save(c, store)
                return@synchronized updated
            }
            return@synchronized existing
        }
        val record = CallRecord(session, System.currentTimeMillis(), 0L, "open", 0, caller)
        store.calls.add(0, record)
        save(c, store)
        record
    }

    /** True when this call was already acknowledged, so a duplicate tap is harmless. */
    fun isAcknowledged(c: Context, session: String): Boolean = synchronized(lock) {
        val call = load(c).calls.firstOrNull { it.session == session }
            ?: return@synchronized false
        call.acknowledgedAt > 0L
    }

    /** The user acknowledged this call's notification (answered or tapped Acknowledge). */
    fun acknowledge(c: Context, session: String) = synchronized(lock) {
        val store = load(c)
        val i = store.calls.indexOfFirst { it.session == session }
        if (i < 0) return@synchronized
        if (store.calls[i].acknowledgedAt > 0L) return@synchronized
        store.calls[i] = store.calls[i].copy(acknowledgedAt = System.currentTimeMillis())
        save(c, store)
    }

    fun endCall(c: Context, session: String, outcome: String) = synchronized(lock) {
        val store = load(c)
        val i = store.calls.indexOfFirst { it.session == session }
        if (i < 0) return@synchronized
        store.calls[i] = store.calls[i].copy(endedAt = System.currentTimeMillis(), outcome = outcome)
        save(c, store)
    }

    fun addAgentLine(c: Context, session: String, text: String, msgId: String) =
        addLine(c, session, SPEAKER_AGENT, text, msgId)

    fun addUserLine(c: Context, session: String, text: String, msgId: String) =
        addLine(c, session, SPEAKER_USER, text, msgId)

    private fun addLine(c: Context, session: String, speaker: String, text: String, msgId: String) =
        synchronized(lock) {
            val store = load(c)
            store.lines.add(
                TranscriptLine(session, System.currentTimeMillis(), speaker, text, msgId)
            )
            // Listen-only calls have no replies: each spoken line counts as a line.
            val i = store.calls.indexOfFirst { it.session == session }
            if (i >= 0) {
                store.calls[i] = store.calls[i].copy(turnCount = store.calls[i].turnCount + 1)
            }
            save(c, store)
        }

    /** Newest call first. */
    fun calls(c: Context): List<CallRecord> = synchronized(lock) {
        load(c).calls.sortedByDescending { it.startedAt }
    }

    fun transcript(c: Context, session: String): List<TranscriptLine> = synchronized(lock) {
        load(c).lines.filter { it.session == session }.sortedBy { it.ts }
    }

    fun lineCount(c: Context): Int = synchronized(lock) { load(c).lines.size }

    fun deleteLine(c: Context, session: String, ts: Long, speaker: String, msgId: String) =
        synchronized(lock) {
            val store = load(c)
            val i = store.lines.indexOfFirst {
                it.session == session && it.ts == ts && it.speaker == speaker && it.msgId == msgId
            }
            if (i < 0) return@synchronized
            store.lines.removeAt(i)
            val ci = store.calls.indexOfFirst { it.session == session }
            if (ci >= 0) {
                store.calls[ci] = store.calls[ci].copy(
                    turnCount = (store.calls[ci].turnCount - 1).coerceAtLeast(0)
                )
            }
            save(c, store)
        }

    fun deleteCall(c: Context, session: String) = synchronized(lock) {
        val store = load(c)
        store.calls.removeAll { it.session == session }
        store.lines.removeAll { it.session == session }
        save(c, store)
    }

    fun deleteAll(c: Context) = synchronized(lock) {
        File(c.filesDir, FILE).delete()
        File(c.filesDir, "call_history.json").delete()
        Unit
    }

    // ---------------------------------------------------------------- formatting

    fun formatTime(ts: Long): String =
        SimpleDateFormat("d MMM · HH:mm", Locale.getDefault()).format(Date(ts))

    fun duration(startedAt: Long, endedAt: Long): String {
        val end = if (endedAt > 0) endedAt else System.currentTimeMillis()
        val seconds = ((end - startedAt) / 1000L).coerceAtLeast(0)
        val m = seconds / 60
        val s = seconds % 60
        return if (m > 0) "${m}m ${s}s" else "${s}s"
    }

    fun outcomeLabel(outcome: String): String = when (outcome) {
        "answered" -> "answered"
        "declined" -> "declined"
        "missed" -> "missed"
        "ended-by-agent" -> "ended by agent"
        "ended-by-user" -> "ended by user"
        "snoozed" -> "snoozed · rings again"
        "acknowledged" -> "acknowledged"
        "timed-out" -> "timed out"
        "open" -> "in progress"
        else -> outcome
    }

    fun speakerLabel(speaker: String): String =
        if (speaker == SPEAKER_USER) "YOU" else "AGENT"

    fun plural(n: Int, word: String): String = if (n == 1) "1 $word" else "$n ${word}s"

    // ------------------------------------------------------------------ storage

    private fun file(c: Context) = File(c.filesDir, FILE)

    private fun load(c: Context): Store {
        val store = Store()
        val f = file(c)
        if (!f.exists()) return store
        val root = runCatching { JSONObject(f.readText()) }.getOrNull() ?: return store
        root.optJSONArray("calls")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val session = o.optString("session")
                if (session.isBlank()) continue
                store.calls.add(
                    CallRecord(
                        session = session,
                        startedAt = o.optLong("startedAt"),
                        endedAt = o.optLong("endedAt"),
                        outcome = o.optString("outcome", "open"),
                        turnCount = o.optInt("turnCount"),
                        caller = o.optString("caller"),
                        acknowledgedAt = o.optLong("acknowledgedAt")
                    )
                )
            }
        }
        root.optJSONArray("transcript")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val session = o.optString("session")
                if (session.isBlank()) continue
                store.lines.add(
                    TranscriptLine(
                        session = session,
                        ts = o.optLong("ts"),
                        speaker = o.optString("speaker", SPEAKER_AGENT),
                        text = o.optString("text"),
                        msgId = o.optString("msgId")
                    )
                )
            }
        }
        return store
    }

    private fun save(c: Context, store: Store) {
        val root = JSONObject()
        val calls = JSONArray()
        store.calls.forEach { r ->
            calls.put(
                JSONObject().apply {
                    put("session", r.session)
                    put("startedAt", r.startedAt)
                    put("endedAt", r.endedAt)
                    put("outcome", r.outcome)
                    put("turnCount", r.turnCount)
                    put("caller", r.caller)
                    put("acknowledgedAt", r.acknowledgedAt)
                }
            )
        }
        val lines = JSONArray()
        store.lines.forEach { l ->
            lines.put(
                JSONObject().apply {
                    put("session", l.session)
                    put("ts", l.ts)
                    put("speaker", l.speaker)
                    put("text", l.text)
                    put("msgId", l.msgId)
                }
            )
        }
        root.put("calls", calls)
        root.put("transcript", lines)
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
