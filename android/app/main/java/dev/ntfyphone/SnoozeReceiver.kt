package dev.ntfyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Two jobs: park a voicemail for a later ring (from a notification action), and
 * hand a due snooze back to the line so the same message rings again.
 */
class SnoozeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val id = intent.getStringExtra(Snooze.EXTRA_ID).orEmpty()
        if (id.isBlank()) return
        when (intent.action) {
            Snooze.ACTION_SNOOZE_MAIL -> {
                val due = Snooze.scheduleFromMail(context, id)
                if (due > 0L) {
                    android.widget.Toast
                        .makeText(context, "Rings again in 10 minutes", android.widget.Toast.LENGTH_SHORT)
                        .show()
                }
            }

            Snooze.ACTION_DUE -> {
                val entry = Snooze.take(context, id) ?: return
                CallService.ringSnoozed(context, entry)
            }
        }
    }
}
