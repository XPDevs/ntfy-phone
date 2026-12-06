package dev.ntfyphone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person

/**
 * Notifications are deliberately few:
 *  - the incoming call (and a missed call),
 *  - one silent, static entry only when background listening is switched on,
 *  - alerts for real problems.
 *
 * The "listening" status and every spoken line are kept out of the shade, so
 * nothing updates on screen while a message is being read.
 */
object Notifs {
    const val CHANNEL_BACKGROUND = "background"
    const val CHANNEL_CALL = "incoming_calls"
    const val CHANNEL_MISSED = "missed_calls"
    const val CHANNEL_VOICEMAIL = "voicemail"
    const val CHANNEL_ALERTS = "alerts"
    const val CHANNEL_NOTIFICATIONS = "notifications"
    const val CHANNEL_URGENT = "urgent_notifications"
    const val ID_BACKGROUND = 1001
    const val ID_CALL = 4471
    const val ID_MISSED = 4480
    const val ID_VOICEMAIL = 4486
    const val ID_ALERT = 4490
    private const val ID_NOTIFICATION_BASE = 5000

    fun ensureChannels(c: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = c.getSystemService(NotificationManager::class.java) ?: return
        // Channels from older builds: the status and live-call entries are gone.
        nm.deleteNotificationChannel("listener")
        nm.deleteNotificationChannel("in_call")

        // IMPORTANCE_MIN: collapsed into the silent section, no sound, no badge.
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_BACKGROUND,
                "Background listening",
                NotificationManager.IMPORTANCE_MIN
            ).apply {
                description = "Required by Android while Ntfy Phone waits for calls in the background"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_MISSED,
                "Missed calls",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Calls that rang out without being answered"
                setShowBadge(true)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_VOICEMAIL,
                "Voicemail",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Messages left by calls that were declined or rang out"
                setShowBadge(true)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_CALL, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Full screen incoming call"
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(true)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Problems", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Something needs attention: no speech engine, connection lost, could not send"
                setShowBadge(true)
            }
        )
        // Standard notifications from the universal API. They may make a sound, which
        // is the point of an alert; a user who wants quiet can turn the channel down.
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_NOTIFICATIONS,
                "Notifications",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Alerts sent to this phone by scripts, servers and agents"
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_URGENT,
                "Urgent notifications",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority notifications that need attention now"
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        )
    }

    /** Required foreground-service entry when background listening is on. Never changes. */
    fun backgroundService(c: Context): Notification {
        val open = PendingIntent.getActivity(
            c, 10,
            Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(c, CHANNEL_BACKGROUND)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle("Ntfy Phone")
            .setContentText("Background listening is on")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun call(
        c: Context,
        title: String,
        text: String,
        about: String = "",
        avatar: String = "",
        source: String = "",
        session: String = "",
        eventId: String = "",
        voice: String = "",
        msgId: String = ""
    ): Notification {
        val content = Intent(c, IncomingCallActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
            putExtra(IncomingCallActivity.EXTRA_TITLE, title)
            putExtra(IncomingCallActivity.EXTRA_TEXT, text)
            putExtra(IncomingCallActivity.EXTRA_ABOUT, about)
            putExtra(IncomingCallActivity.EXTRA_AVATAR, avatar)
            // The screen must answer the call it was opened for, not invent a local
            // session: without these an ack would name the wrong event and the
            // Telecom connection would be orphaned.
            putExtra(IncomingCallActivity.EXTRA_SESSION, session)
            putExtra(IncomingCallActivity.EXTRA_EVENT_ID, eventId)
            putExtra(IncomingCallActivity.EXTRA_SOURCE, source)
            putExtra(IncomingCallActivity.EXTRA_VOICE, voice)
            putExtra(IncomingCallActivity.EXTRA_MSG_ID, msgId)
        }
        val full = PendingIntent.getActivity(
            c, 20, content,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val decline = PendingIntent.getService(
            c, 21,
            Intent(c, CallService::class.java).setAction(CallService.ACTION_DECLINE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // A real call notification: Android shows the call UI and gives it call
        // treatment (DND, ringer focus) instead of a normal alert.
        val person = Person.Builder()
            .setName(title.ifBlank { "Incoming ntfy call" })
            .setImportant(true)
            .build()
        val builder = NotificationCompat.Builder(c, CHANNEL_CALL)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setStyle(NotificationCompat.CallStyle.forIncomingCall(person, decline, full))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setUsesChronometer(true)
            .setSound(null)
            .setFullScreenIntent(full, true)
        if (source.isNotBlank()) builder.setSubText("via ${source.take(60)}")
        return builder.build()
    }

    /**
     * The answered call, as one ongoing call-style notification. Android 16.1+ can
     * promote this to a live update, and Samsung One UI shows promoted live updates
     * in the Now Bar, so an answered call keeps a card (and a hang-up button) there
     * even after the app has been closed.
     */
    fun ongoingCall(c: Context, caller: String, session: String, sinceMs: Long): Notification {
        val name = caller.ifBlank { "Ntfy call" }
        val open = PendingIntent.getActivity(
            c, 22,
            Intent(c, IncomingCallActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
                putExtra(IncomingCallActivity.EXTRA_RESUME, true)
                putExtra(IncomingCallActivity.EXTRA_TITLE, name)
                putExtra(IncomingCallActivity.EXTRA_SESSION, session)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val hangUp = PendingIntent.getService(
            c, 23,
            Intent(c, CallService::class.java).setAction(CallService.ACTION_HANGUP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val person = Person.Builder()
            .setName(name)
            .setImportant(true)
            .build()
        // androidx core 1.15 has no setRequestPromotedOngoing yet; the extra is the
        // same flag NotificationCompat 1.17 sets, and older releases ignore it.
        val promoted = Bundle().apply { putBoolean("android.requestPromotedOngoing", true) }
        return NotificationCompat.Builder(c, CHANNEL_CALL)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(person, hangUp))
            .addPerson(person)
            .setContentTitle(name)
            .setContentText("In call · reading the agent out loud")
            .setContentIntent(open)
            .setOngoing(true)
            .setAutoCancel(false)
            .setShowWhen(true)
            .setWhen(if (sinceMs > 0L) sinceMs else System.currentTimeMillis())
            .setUsesChronometer(true)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addExtras(promoted)
            .build()
    }

    /** "Ring me again in ten minutes" for a message that is already saved. */
    private fun snoozeAction(c: Context, session: String): PendingIntent? {
        if (session.isBlank()) return null
        return PendingIntent.getBroadcast(
            c, 50 + (session.hashCode() and 0x3FF),
            Intent(c, SnoozeReceiver::class.java)
                .setAction(Snooze.ACTION_SNOOZE_MAIL)
                .putExtra(Snooze.EXTRA_ID, session),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    /** One notification per missed call, newest on top of the stack. */
    fun missed(c: Context, caller: String, whenMs: Long, session: String = ""): Notification {
        val open = PendingIntent.getActivity(
            c, 30,
            Intent(c, HistoryActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(c, CHANNEL_MISSED)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle("Missed call · ${caller.ifBlank { "Unknown caller" }}")
            .setContentText("You didn't answer this ntfy call. Tap to see the call history.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(if (whenMs > 0L) whenMs else System.currentTimeMillis())
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MISSED_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .apply { snoozeAction(c, session)?.let { addAction(R.drawable.ic_snooze, "Snooze 10 min", it) } }
            .build()
    }

    /** A message left by a call that was not answered. */
    fun voicemail(c: Context, caller: String, whenMs: Long, session: String = ""): Notification {
        val open = PendingIntent.getActivity(
            c, 31,
            Intent(c, VoicemailActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(c, CHANNEL_VOICEMAIL)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle("Voicemail · ${caller.ifBlank { "Unknown caller" }}")
            .setContentText("A message was left. Tap to listen.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(if (whenMs > 0L) whenMs else System.currentTimeMillis())
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .apply { snoozeAction(c, session)?.let { addAction(R.drawable.ic_snooze, "Snooze 10 min", it) } }
            .build()
    }

    /** A real problem: posted once, taps straight back into the app. */
    fun alert(c: Context, title: String, message: String): Notification {
        val open = PendingIntent.getActivity(
            c, 40,
            Intent(c, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(c, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    fun showCall(
        c: Context,
        title: String,
        text: String,
        about: String = "",
        avatar: String = "",
        source: String = "",
        session: String = "",
        eventId: String = "",
        voice: String = "",
        msgId: String = ""
    ) {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        try {
            NotificationManagerCompat.from(c)
                .notify(
                    ID_CALL,
                    call(c, title, text, about, avatar, source, session, eventId, voice, msgId)
                )
        } catch (_: SecurityException) {
        }
    }

    fun showVoicemail(c: Context, caller: String, whenMs: Long, session: String = "") {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        val id = ID_VOICEMAIL + ((session.hashCode() and 0x3FF))
        try {
            NotificationManagerCompat.from(c).notify(id, voicemail(c, caller, whenMs, session))
        } catch (_: SecurityException) {
        }
    }

    fun showMissed(c: Context, caller: String, whenMs: Long, session: String = "") {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        val id = ID_MISSED + ((session.hashCode() and 0x3FF))
        try {
            NotificationManagerCompat.from(c).notify(id, missed(c, caller, whenMs, session))
        } catch (_: SecurityException) {
        }
    }

    fun showAlert(c: Context, title: String, message: String) {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        try {
            NotificationManagerCompat.from(c).notify(ID_ALERT, alert(c, title, message))
        } catch (_: SecurityException) {
        }
    }

    fun cancelCall(c: Context) {
        try {
            NotificationManagerCompat.from(c).cancel(ID_CALL)
        } catch (_: Exception) {
        }
    }

    /**
     * A standard, non-call notification from the universal API. It carries an
     * Acknowledge action so the sender can be told the message was seen, and it is
     * private on the lock screen unless the channel was changed by the user.
     */
    fun notification(c: Context, record: NotificationRecord): Notification {
        val open = PendingIntent.getActivity(
            c, 60 + notificationId(record.id),
            Intent(c, NotificationsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // A standard notification has an event id but no call session. Sending the
        // record id as a session would make the ack look like a call reply and could
        // touch an unrelated call-history row that happens to share the id.
        val ack = PendingIntent.getBroadcast(
            c, 70 + notificationId(record.id),
            Intent(c, AckReceiver::class.java)
                .putExtra(AckReceiver.EXTRA_ID, record.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // Swiping a notification away is a decision not to act on it. Without this,
        // the repeat alarm would ring the dismissed message again.
        val dismiss = PendingIntent.getBroadcast(
            c, 80 + notificationId(record.id),
            Intent(c, DismissReceiver::class.java)
                .putExtra(DismissReceiver.EXTRA_ID, record.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val title = record.title.ifBlank { "Notification" }
        val text = record.message.ifBlank { "(no message)" }
        val urgent = record.type == Protocol.TYPE_URGENT
        val builder = NotificationCompat.Builder(
            c,
            if (urgent) CHANNEL_URGENT else CHANNEL_NOTIFICATIONS
        )
            .setSmallIcon(R.drawable.ic_stat_phone)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setWhen(if (record.receivedAt > 0L) record.receivedAt else System.currentTimeMillis())
            .setShowWhen(true)
            .setPriority(
                if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT
            )
            .setCategory(
                if (urgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_MESSAGE
            )
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setDeleteIntent(dismiss)
            .addAction(R.drawable.ic_check, "Acknowledge", ack)
        if (record.source.isNotBlank()) builder.setSubText("via ${record.source}")
        if (record.tags.isNotEmpty()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(text))
        }
        return builder.build()
    }

    fun showNotification(c: Context, record: NotificationRecord) {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        try {
            NotificationManagerCompat.from(c)
                .notify(notificationId(record.id), notification(c, record))
        } catch (_: SecurityException) {
        }
    }

    fun cancelNotification(c: Context, id: String) {
        try {
            NotificationManagerCompat.from(c).cancel(notificationId(id))
        } catch (_: Exception) {
        }
    }

    private fun notificationId(id: String): Int =
        ID_NOTIFICATION_BASE + (id.hashCode() and 0x3FF)
}
