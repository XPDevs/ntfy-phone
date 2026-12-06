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

        if (entry.type == Protocol.TYPE_CALL) {
            // A call is repeated by ringing it again, once the line is free.
            if (CallService.openSession != null || IncomingCallActivity.isShowing) return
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
