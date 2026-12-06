package dev.ntfyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * A standard notification was swiped away. Dismissing is an explicit decision not to
 * act on the message, so its pending repeat alarm must not ring it again later.
 */
class DismissReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        if (id.isBlank()) return
        Repeats.cancel(context, id)
    }

    companion object {
        const val EXTRA_ID = "dismiss_event_id"
    }
}
