package dev.ntfyphone

import android.content.Context
import java.util.Calendar
import java.util.Locale

/**
 * A window of the day when the line stays silent: calls that are not urgent are
 * kept as voicemail instead of ringing. Handles a window that crosses midnight,
 * the normal case (22:00 → 07:00).
 */
object QuietHours {

    /** Urgent calls always ring, even in the quiet window. */
    const val URGENT_PRIORITY = 5

    fun enabled(c: Context): Boolean = Prefs.quietHours(c)

    fun from(c: Context): Int = Prefs.quietFrom(c)

    fun to(c: Context): Int = Prefs.quietTo(c)

    fun isQuiet(c: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!enabled(c)) return false
        val start = from(c)
        val end = to(c)
        // Same time on both ends would silence the whole day: treat it as off.
        if (start == end) return false
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val minutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (start < end) {
            minutes >= start && minutes < end
        } else {
            minutes >= start || minutes < end
        }
    }

    fun format(minutesOfDay: Int): String {
        val m = minutesOfDay.coerceIn(0, 24 * 60 - 1)
        return String.format(Locale.US, "%02d:%02d", m / 60, m % 60)
    }

    fun label(c: Context): String = "${format(from(c))} – ${format(to(c))}"
}
