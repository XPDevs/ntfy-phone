package dev.ntfyphone

import android.app.Activity
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Major problems only. Everything else stays silent.
 *
 * Errors always post an alert notification (that is the one notification the app
 * is allowed to make on its own), and the same message is shown as a Material
 * dialog when an activity is on screen.
 */
object Errors {

    fun notify(context: android.content.Context, title: String, message: String) {
        Notifs.ensureChannels(context)
        Notifs.showAlert(context, title, message)
    }

    fun dialog(
        activity: Activity,
        title: String,
        message: String,
        positive: String = "OK",
        onPositive: (() -> Unit)? = null,
        negative: String? = null,
        onNegative: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) return
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positive) { _, _ -> onPositive?.invoke() }
            .setCancelable(false)
        if (negative != null) builder.setNegativeButton(negative) { _, _ -> onNegative?.invoke() }
        builder.show()
    }

    /** Foreground dialog plus a notification, so a background problem is not lost. */
    fun report(activity: Activity, title: String, message: String) {
        if (NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
            notify(activity, title, message)
        }
        dialog(activity, title, message)
    }
}
