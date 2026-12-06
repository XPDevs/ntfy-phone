package dev.ntfyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** The "Acknowledge" button on an alert or urgent notification. */
class AckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        if (id.isBlank()) return
        val session = intent.getStringExtra(EXTRA_SESSION).orEmpty()
        Ack.acknowledge(context, id, session)
        Notifs.cancelNotification(context, id)
    }

    companion object {
        const val EXTRA_ID = "ack_event_id"
        const val EXTRA_SESSION = "ack_session"
    }
}
