package dev.ntfyphone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Keeps the line open: restarts the listener after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        if (!Prefs.onboarded(context)) return
        if (!Prefs.wantListening(context)) return
        // Without a foreground service Android blocks a background start; the app
        // restarts the listener next time it is opened.
        if (!Prefs.backgroundListening(context)) return
        try {
            CallService.start(context.applicationContext)
        } catch (_: Exception) {
        }
    }
}
