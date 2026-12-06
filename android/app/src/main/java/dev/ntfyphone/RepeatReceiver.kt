package dev.ntfyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * One repeat is due. If the notification was acknowledged in the meantime the entry
 * is simply gone; otherwise it is delivered again, up to the clamped maximum.
 */
class RepeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(Repeats.EXTRA_ID).orEmpty()
        if (id.isBlank()) return
        val entry = Repeats.takeDue(context, id) ?: return

        // The preference may have been turned off or lowered after this alarm was
        // set. The setting screen cancels alarms too, but this closes the race.
        val allowed = Prefs.repeatCount(context)
        if (allowed <= 0 || entry.count > allowed) return

        if (entry.type == Protocol.TYPE_CALL) {
            // Ringing is routed through the service, which holds the repeat when a
            // line is already busy instead of losing it here.
            CallService.ringRepeat(context, entry)
            return
        }

        val record = NotificationLog.get(context, entry.eventId) ?: return
        if (record.acknowledged) return
        val updated = record.copy(repeats = entry.count)
        NotificationLog.update(context, updated)
        Notifs.showNotification(context, updated)
        if (entry.count < entry.max) {
            Repeats.schedule(context, entry.copy(count = entry.count + 1))
        }
    }
}
