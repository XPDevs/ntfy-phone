package dev.ntfyphone

import org.json.JSONObject
import java.util.Locale

/**
 * The message envelope spoken between an agent and this phone.
 *
 * A plain text body (no JSON, or JSON without a "type") is still treated as a
 * normal incoming call, so old senders keep working.
 *
 * A `call` can carry the agent's own identity for that call:
 *   name     the caller name shown on screen
 *   about    one short sentence saying what the call is about (alias: summary)
 *   avatar   an http(s) image URL used as the caller photo (alias: image)
 *   priority 1..5, the agent's chosen ntfy priority (alias: string names)
 *
 * `speak` and `hangup` only need type, session and text.
 *
 * A `voicemail` drops a message into the inbox without ringing. A call that is
 * declined or rings out is stored the same way.
 */
object Protocol {
    const val TYPE_CALL = "call"
    const val TYPE_SPEAK = "speak"
    const val TYPE_VOICEMAIL = "voicemail"
    const val TYPE_HANGUP = "hangup"
    /** A sealed envelope this phone cannot open: no key, or a different one. */
    const val TYPE_LOCKED = "locked"
    const val TYPE_REPLY = "reply"
    const val TYPE_DECLINED = "declined"
    const val TYPE_BUSY = "busy"

    data class Envelope(
        val type: String,
        val session: String?,
        val text: String,
        val name: String = "",
        val about: String = "",
        val avatar: String = "",
        val priority: Int? = null
    )

    /**
     * Returns null when the body is not an envelope (plain text messages).
     * [passphrase] is the shared call key: when it is set, a sealed body is opened
     * before parsing, and a sealed body that cannot be opened becomes [TYPE_LOCKED].
     */
    fun parse(body: String, passphrase: String = ""): Envelope? {
        if (Crypto.isSealed(body)) {
            val plain = Crypto.open(body, passphrase)
                ?: return Envelope(TYPE_LOCKED, null, "")
            return parse(plain, "")
        }
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        if (!obj.has("type")) return null
        val type = obj.optString("type").trim().lowercase(Locale.US)
        if (type.isEmpty()) return null
        return Envelope(
            type = type,
            session = obj.optString("session").trim().takeIf { it.isNotEmpty() },
            text = obj.optString("text"),
            name = obj.optString("name").trim().take(60),
            about = obj.optString("about").ifBlank { obj.optString("summary") }
                .trim().take(140),
            avatar = obj.optString("avatar").ifBlank { obj.optString("image") }.trim(),
            priority = parsePriority(obj)
        )
    }

    private fun parsePriority(obj: JSONObject): Int? {
        val raw = obj.opt("priority") ?: return null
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

    /** Tags attached to everything this phone publishes, so it never answers itself. */
    fun ownTags(session: String, deviceId: String): List<String> =
        listOf(TYPE_REPLY, "session:$session", "from:$deviceId")

    /** True when a message came from this phone or another answering agent. */
    fun isOwnMessage(tags: List<String>, deviceId: String): Boolean =
        tags.any { it == TYPE_REPLY || it.equals("from:$deviceId", ignoreCase = true) }
}
