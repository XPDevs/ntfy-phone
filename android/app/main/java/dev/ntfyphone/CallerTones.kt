package dev.ntfyphone

import android.content.Context
import java.util.Locale

/**
 * Per-caller ringtone and speaking pace. A caller is matched by the name the
 * agent puts on the call, case-insensitively, so "Build bot" always sounds the
 * same. Stored on this phone only, in its own preferences file.
 */
object CallerTones {
    private const val FILE = "ntfy_phone_callers"
    private const val TONE = "tone:"
    private const val RATE = "rate:"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun key(caller: String): String = caller.trim().lowercase(Locale.getDefault())

    /** A ringtone picked for this caller, or null to use the global one. */
    fun ringtone(c: Context, caller: String): String? {
        if (caller.isBlank()) return null
        return sp(c).getString(TONE + key(caller), null)?.takeIf { it.isNotBlank() }
    }

    fun setRingtone(c: Context, caller: String, uri: String?) {
        if (caller.isBlank()) return
        sp(c).edit().apply {
            if (uri.isNullOrBlank()) remove(TONE + key(caller)) else putString(TONE + key(caller), uri)
            apply()
        }
    }

    /** Speaking pace for this caller, or null to use the one in Settings. */
    fun rate(c: Context, caller: String): Float? {
        if (caller.isBlank()) return null
        if (!sp(c).contains(RATE + key(caller))) return null
        return sp(c).getFloat(RATE + key(caller), 1f).coerceIn(0.5f, 2.0f)
    }

    fun setRate(c: Context, caller: String, rate: Float?) {
        if (caller.isBlank()) return
        sp(c).edit().apply {
            if (rate == null) remove(RATE + key(caller))
            else putFloat(RATE + key(caller), rate.coerceIn(0.5f, 2.0f))
            apply()
        }
    }

    /** Callers that already have a tone or a pace, so Settings can list them. */
    fun configured(c: Context): List<String> {
        val keys = sp(c).all.keys
        return keys.mapNotNull { k ->
            when {
                k.startsWith(TONE) -> k.removePrefix(TONE)
                k.startsWith(RATE) -> k.removePrefix(RATE)
                else -> null
            }
        }.distinct().sorted()
    }

    fun clearAll(c: Context) {
        sp(c).edit().clear().apply()
    }
}
