package dev.ntfyphone

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.Locale

/**
 * The message envelope spoken between a sender and this phone.
 *
 * Version 1 (the original call protocol) and version 2 (the universal notification
 * API) are both accepted. The universal fields are additive: `message` is the new
 * name for `text`, `title` for a display title, and `source`, `voice`, `tags`,
 * `timestamp` and `id` are new. A sender that emits both `message` and `text` is
 * readable by old and new phones alike.
 *
 * A plain text body (no JSON, or JSON without a "type") is still treated as a normal
 * incoming call, so old senders keep working.
 *
 * Types:
 *   call       ring as an incoming call and speak `text` once answered
 *   alert      a standard Android notification
 *   urgent     a high-priority notification
 *   silent     store only, never ring
 *   voicemail  legacy: store in the voicemail inbox without ringing
 *   speak      add a line to the call with `session`
 *   hangup     end the call with `session`
 *   ack        published by this phone when a notification is acknowledged
 *   dial       published by this phone when the user calls the agent
 *   answer     published by the agent to accept a `dial`; its text is an optional greeting
 *   talk       published by this phone: a transcribed user line in an open call
 *   missed     published by this phone when a call was not answered (either side)
 *
 * Everything is validated and capped before it reaches the UI, the speaker or disk:
 * an untrusted topic must not be able to push a huge payload through the app.
 */
object Protocol {
    const val TYPE_CALL = "call"
    const val TYPE_ALERT = "alert"
    const val TYPE_SILENT = "silent"
    const val TYPE_URGENT = "urgent"
    const val TYPE_VOICEMAIL = "voicemail"
    const val TYPE_SPEAK = "speak"
    const val TYPE_HANGUP = "hangup"
    const val TYPE_ACK = "ack"
    /** A sealed envelope this phone cannot open: no key, or a different one. */
    const val TYPE_LOCKED = "locked"
    const val TYPE_REPLY = "reply"
    const val TYPE_DECLINED = "declined"
    const val TYPE_BUSY = "busy"
    const val TYPE_DIAL = "dial"
    const val TYPE_ANSWER = "answer"
    const val TYPE_TALK = "talk"
    const val TYPE_MISSED = "missed"

    /** ntfy's own default message cap is 4 KB; this is a generous outer bound. */
    const val MAX_BODY_CHARS = 64 * 1024
    const val MAX_TEXT_CHARS = 8000
    const val MAX_TITLE_CHARS = 120
    const val MAX_NAME_CHARS = 60
    const val MAX_ABOUT_CHARS = 140
    const val MAX_SOURCE_CHARS = 60
    const val MAX_SESSION_CHARS = 128
    const val MAX_VOICE_CHARS = 40
    const val MAX_AVATAR_CHARS = 2048
    const val MAX_TAGS = 8
    const val MAX_TAG_CHARS = 32
    const val MAX_TYPE_CHARS = 40

    private const val MIN_TIMESTAMP = 946_684_800_000L // 2000-01-01
    private const val TIMESTAMP_SLACK_MS = 24 * 60 * 60 * 1000L

    /** Every envelope type the app knows how to present or publish. */
    val KNOWN_TYPES = setOf(
        TYPE_CALL,
        TYPE_ALERT,
        TYPE_SILENT,
        TYPE_URGENT,
        TYPE_VOICEMAIL,
        TYPE_SPEAK,
        TYPE_HANGUP,
        TYPE_ACK,
        TYPE_DIAL,
        TYPE_ANSWER,
        TYPE_TALK,
        TYPE_MISSED
    )

    data class Envelope(
        val type: String,
        val session: String?,
        val text: String,
        val name: String = "",
        val title: String = "",
        val about: String = "",
        val avatar: String = "",
        val priority: Int? = null,
        val source: String = "",
        val voice: String = "",
        val tags: List<String> = emptyList(),
        val timestamp: Long? = null,
        val eventId: String = ""
    ) {
        /** What to show as the caller or sender, with a caller-provided fallback. */
        fun displayTitle(fallback: String = ""): String =
            title.ifBlank { name }.ifBlank { source }.ifBlank { fallback }

        /** The title without the caller-name fallback: for a notification header. */
        fun notificationTitle(fallback: String = ""): String =
            title.ifBlank { name }.ifBlank { fallback }
    }

    /**
     * Returns null when the body is not an envelope (plain text messages).
     * [passphrase] is the shared call key: when it is set, a sealed body is opened
     * before parsing, and a sealed body that cannot be opened becomes [TYPE_LOCKED].
     */
    fun parse(body: String, passphrase: String = ""): Envelope? {
        if (body.isBlank() || body.length > MAX_BODY_CHARS) return null
        if (Crypto.isSealed(body)) {
            val plain = Crypto.open(body, passphrase) ?: return Envelope(TYPE_LOCKED, null, "")
            if (plain.length > MAX_BODY_CHARS) return null
            return parse(plain, "")
        }
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        if (!obj.has("type")) return null
        val type = clean(obj.optString("type"), MAX_TYPE_CHARS).lowercase(Locale.US)
        if (type.isEmpty()) return null
        return Envelope(
            type = type,
            session = clean(obj.optString("session"), MAX_SESSION_CHARS).ifBlank { null },
            text = text(obj),
            name = clean(obj.optString("name"), MAX_NAME_CHARS),
            title = clean(obj.optString("title"), MAX_TITLE_CHARS),
            about = clean(
                obj.optString("about").ifBlank { obj.optString("summary") },
                MAX_ABOUT_CHARS
            ),
            avatar = clean(
                obj.optString("avatar").ifBlank { obj.optString("image") },
                MAX_AVATAR_CHARS
            ),
            priority = parsePriority(obj.opt("priority")),
            source = clean(obj.optString("source"), MAX_SOURCE_CHARS),
            voice = clean(obj.optString("voice"), MAX_VOICE_CHARS).lowercase(Locale.US),
            tags = parseTags(obj.opt("tags")),
            timestamp = parseTimestamp(obj.opt("timestamp")),
            eventId = clean(obj.optString("id"), MAX_SESSION_CHARS)
        )
    }

    /** `message` is the universal field; `text` is the original one. */
    private fun text(obj: JSONObject): String {
        val universal = obj.optString("message")
        if (universal.isNotBlank()) return clean(universal, MAX_TEXT_CHARS)
        return clean(obj.optString("text"), MAX_TEXT_CHARS)
    }

    private fun clean(value: String, max: Int): String =
        value.trim().replace("\u0000", "").take(max)

    private fun parsePriority(raw: Any?): Int? {
        val value = when (raw) {
            is Number -> raw.toInt()
            is String -> when (raw.trim().lowercase(Locale.US)) {
                "min" -> 1
                "low" -> 2
                "default", "normal" -> 3
                "high" -> 4
                "urgent", "max" -> 5
                else -> raw.trim().toIntOrNull()
            }
            else -> null
        }
        return value?.takeIf { it in 1..5 }
    }

    private fun parseTags(raw: Any?): List<String> {
        val parts = when (raw) {
            is JSONArray -> (0 until raw.length()).map { raw.optString(it) }
            is String -> raw.split(',', ' ', '\n')
            else -> return emptyList()
        }
        return parts
            .map { it.trim().trimStart('#') }
            .filter { it.isNotEmpty() }
            .map { it.take(MAX_TAG_CHARS) }
            .distinct()
            .take(MAX_TAGS)
    }

    /**
     * Epoch milliseconds, epoch seconds or an ISO-8601 instant. Anything outside a
     * sane window is ignored rather than shown as a date in 1970 or 54000.
     */
    private fun parseTimestamp(raw: Any?): Long? {
        val value = when (raw) {
            is Number -> raw.toLong()
            is String -> raw.trim().let { text ->
                text.toLongOrNull()
                    ?: runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            }
            else -> null
        } ?: return null
        val millis = if (value in 1..9_999_999_999L) value * 1000 else value
        val now = System.currentTimeMillis()
        return millis.takeIf { it in MIN_TIMESTAMP..(now + TIMESTAMP_SLACK_MS) }
    }

    fun replyJson(session: String, text: String): String = JSONObject().apply {
        put("v", 1)
        put("type", TYPE_REPLY)
        put("session", session)
        put("text", text)
    }.toString()

    fun declinedJson(session: String): String = JSONObject().apply {
        put("v", 1)
        put("type", TYPE_DECLINED)
        put("session", session)
        // The calling agent ignores envelopes with an empty body, so say what happened.
        put("text", "Declined the call")
    }.toString()

    fun hangupJson(session: String): String = JSONObject().apply {
        put("v", 1)
        put("type", TYPE_HANGUP)
        put("session", session)
        put("text", "Call ended")
    }.toString()

    fun busyJson(session: String): String = JSONObject().apply {
        put("v", 1)
        put("type", TYPE_BUSY)
        put("session", session)
    }.toString()

    /**
     * Published when the user calls the agent from the phone. The agent answers
     * with `answer` (optionally with a greeting in `text`) or does not answer at
     * all, in which case the phone publishes `missed` when the dial times out.
     */
    fun dialJson(session: String, fromName: String): String = JSONObject().apply {
        put("v", 2)
        put("type", TYPE_DIAL)
        put("session", session)
        put("id", session)
        if (fromName.isNotBlank()) {
            put("name", fromName)
            put("title", fromName)
        }
        val line = if (fromName.isBlank()) "Incoming call" else "$fromName is calling"
        put("text", line)
        put("message", line)
        put("timestamp", System.currentTimeMillis())
    }.toString()

    /** One transcribed user line, sent to the agent over ntfy like any message. */
    fun talkJson(session: String, text: String, eventId: String = ""): String =
        JSONObject().apply {
            put("v", 2)
            put("type", TYPE_TALK)
            put("session", session)
            if (eventId.isNotBlank()) put("id", eventId)
            put("text", text)
            put("message", text)
            put("timestamp", System.currentTimeMillis())
        }.toString()

    /** Tells the agent the call was not answered, whichever side placed it. */
    fun missedJson(session: String, fromName: String): String = JSONObject().apply {
        put("v", 2)
        put("type", TYPE_MISSED)
        put("session", session)
        put("id", session)
        val line = if (fromName.isBlank()) "Missed call" else "Missed call from $fromName"
        put("text", line)
        put("message", line)
        put("timestamp", System.currentTimeMillis())
    }.toString()

    /**
     * Published when the user acknowledges a notification. It travels on the same
     * ntfy topic as the notification itself, so the sender can wait for it by
     * polling that topic after publishing. No callback URL, no extra endpoint and no
     * credential is needed: the transport already carries the answer.
     */
    fun ackJson(eventId: String, session: String, at: Long = System.currentTimeMillis()): String =
        JSONObject().apply {
            put("v", 2)
            put("type", TYPE_ACK)
            if (eventId.isNotBlank()) put("id", eventId)
            if (session.isNotBlank()) put("session", session)
            put("timestamp", at)
            put("text", "acknowledged")
        }.toString()

    /** Tags attached to everything this phone publishes, so it never answers itself. */
    fun ownTags(session: String, deviceId: String): List<String> =
        listOf(TYPE_REPLY, "session:$session", "from:$deviceId")

    /** True when a message came from this phone or another answering agent. */
    fun isOwnMessage(tags: List<String>, deviceId: String): Boolean =
        tags.any {
            it.equals(TYPE_REPLY, ignoreCase = true) ||
                it.equals(TYPE_ACK, ignoreCase = true) ||
                it.equals("from:$deviceId", ignoreCase = true)
        }
}
