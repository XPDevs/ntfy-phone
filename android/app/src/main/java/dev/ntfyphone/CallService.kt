package dev.ntfyphone

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Keeps polling https://ntfy.sh/<topic>/json and routes each message by the
 * envelope protocol: `call` rings, `speak` goes into the open call, `hangup`
 * ends it. Plain text is still an incoming call.
 */
class CallService : Service() {

    companion object {
        private const val TAG = "CallService"

        @Volatile
        var isRunning: Boolean = false
            private set

        /** Session of the call on screen, or null when the line is idle. */
        @Volatile
        var openSession: String? = null
            private set

        /** A call that rings this long without being answered is a missed call. */
        private const val RING_OUT_MS = 60_000L

        const val ACTION_START = "dev.ntfyphone.action.START"
        const val ACTION_STOP = "dev.ntfyphone.action.STOP"
        const val ACTION_DECLINE = "dev.ntfyphone.action.DECLINE"
        const val ACTION_SNOOZE_RING = "dev.ntfyphone.action.SNOOZE_RING"
        /** A repeat alarm is due for a call: ring it again. */
        const val ACTION_REPEAT_RING = "dev.ntfyphone.action.REPEAT_RING"
        /** Hang up from the ongoing call card / the Now Bar. */
        const val ACTION_HANGUP = "dev.ntfyphone.action.HANGUP"
        /** The call screen was answered: hold the call as a foreground phone call. */
        const val ACTION_CALL_ONGOING = "dev.ntfyphone.action.CALL_ONGOING"
        /** The answered call screen is closing: keep the call going in the service. */
        const val ACTION_CALL_HANDOFF = "dev.ntfyphone.action.CALL_HANDOFF"
        /** The call is over: drop the foreground phone-call state and the card. */
        const val ACTION_CALL_ENDED = "dev.ntfyphone.action.CALL_ENDED"
        const val EXTRA_CALLER = "extra_caller"
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_SESSION = "extra_session"
        const val EXTRA_ABOUT = "extra_about"
        const val EXTRA_AVATAR = "extra_avatar"
        /** Who sent it: a script, a server, an agent. Shown under the caller name. */
        const val EXTRA_SOURCE = "extra_source"
        const val EXTRA_VOICE = "extra_voice"
        /** Caller-provided event id, echoed back in the acknowledgement. */
        const val EXTRA_EVENT_ID = "extra_event_id"
        const val EXTRA_REPEAT_COUNT = "extra_repeat_count"
        private const val EXTRA_OUTCOME = "extra_outcome"
        private const val EXTRA_SINCE = "extra_since"

        /** When the answered call began, so every surface shows the same timer. */
        @Volatile
        private var answeredAt = 0L

        /** A second call is held instead of refused, up to this many. */
        private const val MAX_WAITING = 3

        /** The running service, so a closing call screen can bring the next one in. */
        @Volatile
        private var instance: CallService? = null

        /**
         * Background listening keeps the line open when the app is closed. Android only
         * allows that with a foreground service, which requires the small silent entry.
         * With it off, the service runs normally, without any notification.
         */
        fun start(c: Context) {
            Prefs.setWantListening(c, true)
            val i = Intent(c, CallService::class.java).setAction(ACTION_START)
            try {
                if (Prefs.backgroundListening(c)) {
                    ContextCompat.startForegroundService(c, i)
                } else {
                    c.startService(i)
                }
            } catch (_: Exception) {
                Errors.notify(
                    c,
                    "Listener did not start",
                    "Android stopped the listener. Open Ntfy Phone and start it again."
                )
            }
        }

        fun stop(c: Context) {
            Prefs.setWantListening(c, false)
            c.stopService(Intent(c, CallService::class.java))
        }

        /** The call screen was answered: the call becomes a foreground phone call. */
        fun callAnswered(c: Context, caller: String, session: String) {
            val i = Intent(c, CallService::class.java).apply {
                action = ACTION_CALL_ONGOING
                putExtra(EXTRA_CALLER, caller)
                putExtra(EXTRA_SESSION, session)
            }
            try {
                ContextCompat.startForegroundService(c, i)
            } catch (_: Exception) {
            }
        }

        /** The call screen is going away but the call is not over: keep reading it out. */
        fun handOff(c: Context, session: String, caller: String, voice: String = "") {
            val i = Intent(c, CallService::class.java).apply {
                action = ACTION_CALL_HANDOFF
                putExtra(EXTRA_SESSION, session)
                putExtra(EXTRA_CALLER, caller)
                putExtra(EXTRA_VOICE, voice)
                putExtra(EXTRA_SINCE, answeredAt)
            }
            try {
                ContextCompat.startForegroundService(c, i)
            } catch (_: Exception) {
            }
        }

        /** The call is over: remove the Now Bar card and leave foreground phone-call mode. */
        fun callEnded(c: Context, session: String = "", outcome: String = "") {
            val i = Intent(c, CallService::class.java).apply {
                action = ACTION_CALL_ENDED
                putExtra(EXTRA_SESSION, session)
                putExtra(EXTRA_OUTCOME, outcome)
            }
            runCatching { c.startService(i) }
        }

        /** True when the call screen took a call back from the background reader. */
        fun reclaimBackgroundCall(): Boolean = CallBackground.takeOverForUi()

        /** When the answered call began, so the call timer survives the screen closing. */
        fun callStartedAt(): Long = answeredAt.takeIf { it > 0L } ?: CallBackground.startedAt

        /**
         * Called whenever the app comes to the foreground with no call open. A call
         * whose process died can leave a self-managed Telecom call and communication
         * audio mode behind, which One UI shows as blinking in-call dots at the
         * camera cutout. Neither survives a visit to the app.
         */
        fun clearStaleCallState(c: Context) {
            if (openSession != null || IncomingCallActivity.isShowing || CallBackground.active) return
            NtfyConnectionService.stop()
            resetAudio(c)
        }

        /**
         * Puts call audio back to normal on a phone that is not in a call.
         *
         * Communication mode, a selected communication device and speakerphone on are
         * the states Android treats as "in a call": they blink the cutout dots and
         * make the system refuse ringtone changes with "cannot be changed during a
         * call". They are cleared here whatever the previous mode was. A real
         * cellular call (MODE_IN_CALL) is left untouched.
         */
        fun resetAudio(c: Context) {
            val am = c.getSystemService(android.media.AudioManager::class.java) ?: return
            if (am.mode == android.media.AudioManager.MODE_IN_CALL) return
            runCatching { AudioRoute.clear(am) }
            runCatching {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            runCatching {
                if (am.mode == android.media.AudioManager.MODE_IN_COMMUNICATION) {
                    am.mode = android.media.AudioManager.MODE_NORMAL
                }
            }
        }

        /**
         * The system's own call UI ended the call and no call screen was there to do
         * the bookkeeping (the call was running in [CallBackground], or the app had
         * been closed). Without this the service keeps the call, its audio and the
         * ongoing card alive after Android has already hung up.
         */
        fun endedFromTelecom(c: Context) {
            if (CallBackground.active) {
                CallBackground.end("ended-by-user")
                return
            }
            val session = openSession
            if (session == null) {
                NtfyConnectionService.stop()
                resetAudio(c)
                return
            }
            sendEnvelope(c, Protocol.hangupJson(session), session)
            History.startCall(c, session)
            History.endCall(c, session, "ended-by-user")
            RingController.stop(c)
            Notifs.cancelCall(c)
            openSession = null
            NtfyConnectionService.stop()
            resetAudio(c)
            callClosed(session)
        }

        /** A call kept alive by [CallBackground] has finished. */
        fun sessionOver(c: Context, session: String, outcome: String) {
            if (openSession == session) openSession = null
            val i = Intent(c, CallService::class.java).setAction(ACTION_CALL_ENDED)
            runCatching { c.startService(i) }
            callClosed(session)
            Log.i(TAG, "call $session finished in the background: $outcome")
        }

        /**
         * Publishes one envelope in a worker thread. Every envelope is a call-closing
         * note (hangup, declined, busy), so a rate limit is not a connection problem:
         * ntfy answers 429 after a burst, which is retried quietly and then dropped.
         * Only a real failure raises the "could not reach ntfy" alert.
         */
        fun sendEnvelope(c: Context, body: String, session: String) {
            val server = Prefs.server(c)
            val topic = Prefs.topic(c)
            val passphrase = Prefs.encKey(c)
            // With a key set, this phone seals its own notes too, so the relay never
            // sees a session id or the name on the line.
            val sealed = if (passphrase.isNotEmpty()) Crypto.seal(body, passphrase) else null
            val payload = sealed ?: body
            val title = if (sealed != null) "Ntfy Phone" else Prefs.name(c)
            val tags = Protocol.ownTags(session, Prefs.deviceId(c))
            Thread {
                var code = Ntfy.publish(server, topic, payload, title, tags)
                var retries = 0
                // ntfy allows one request every ~5 s after the burst is used up.
                while (code == 429 && retries < 2) {
                    retries++
                    Log.i(TAG, "closing note rate limited, retrying in 6s")
                    try {
                        Thread.sleep(6_000L)
                    } catch (_: InterruptedException) {
                        break
                    }
                    code = Ntfy.publish(server, topic, payload, title, tags)
                }
                when {
                    code in 200..299 -> Unit
                    code == 429 -> Log.i(
                        TAG,
                        "still rate limited, closing note dropped (no alert: not a connection problem)"
                    )
                    else -> Errors.notify(
                        c,
                        "Could not reach ntfy",
                        "A message about this call could not be sent to $server. Check the connection."
                    )
                }
            }.apply { isDaemon = true }.start()
        }

        /** Marks a locally started call (the test button) as the open session. */
        fun claimSession(session: String) {
            if (openSession.isNullOrBlank()) openSession = session
        }

        /** Called when a call screen closes: the next held call rings after a beat. */
        fun callClosed(session: String?) {
            if (session != null && openSession == session) openSession = null
            val service = instance ?: return
            service.advanceTries = 0
            service.main.postDelayed({ service.advance() }, 700L)
        }

        /**
         * A repeat alarm is due: ring the same call again. It travels through a
         * foreground start where possible, because the alarm may have fired while
         * the app was closed.
         */
        fun ringRepeat(c: Context, entry: RepeatEntry) {
            val i = Intent(c, CallService::class.java).apply {
                action = ACTION_REPEAT_RING
                putExtra(EXTRA_CALLER, entry.title)
                putExtra(EXTRA_TEXT, entry.message)
                putExtra(EXTRA_SESSION, entry.session)
                putExtra(EXTRA_ABOUT, entry.about)
                putExtra(EXTRA_AVATAR, entry.avatar)
                putExtra(EXTRA_SOURCE, entry.source)
                putExtra(EXTRA_VOICE, entry.voice)
                putExtra(EXTRA_EVENT_ID, entry.eventId)
                putExtra(EXTRA_REPEAT_COUNT, entry.count)
            }
            try {
                if (instance != null || Prefs.backgroundListening(c)) {
                    ContextCompat.startForegroundService(c, i)
                } else {
                    repeatAsNotification(c, entry)
                }
            } catch (e: Exception) {
                // Android can refuse a background service start. The repeat must not
                // disappear because of it: post the same message with Acknowledge and
                // Dismiss actions instead of the call screen.
                Log.i(TAG, "repeat for ${entry.eventId} fell back to a notification: ${e.message}")
                repeatAsNotification(c, entry)
            }
        }

        /** Last-resort repeat delivery when Android will not start the call service. */
        private fun repeatAsNotification(c: Context, entry: RepeatEntry) {
            val id = entry.eventId.ifBlank { "repeat-" + entry.session }
            val record = NotificationRecord(
                id = id,
                type = Protocol.TYPE_URGENT,
                title = entry.title.ifBlank { "Call repeat" },
                message = entry.message.ifBlank { "(no message)" },
                source = entry.source,
                tags = emptyList(),
                receivedAt = System.currentTimeMillis(),
                repeats = entry.count
            )
            NotificationLog.save(c, record)
            NotificationLog.markRepeat(c, id, entry.count)
            Notifs.showNotification(c, record)
            val limit = minOf(entry.max, Prefs.repeatCount(c))
            if (entry.count < limit) {
                Repeats.schedule(c, entry.copy(count = entry.count + 1, max = limit))
            }
        }

        /** A snoozed message is due: ring the same message again. */
        fun ringSnoozed(c: Context, entry: SnoozedCall) {
            val service = instance
            if (service != null) {
                val i = Intent(c, CallService::class.java).apply {
                    action = ACTION_SNOOZE_RING
                    putExtra(EXTRA_CALLER, entry.caller)
                    putExtra(EXTRA_TEXT, entry.text)
                    putExtra(EXTRA_SESSION, entry.session)
                    putExtra(EXTRA_ABOUT, entry.about)
                    putExtra(EXTRA_AVATAR, entry.avatar)
                    putExtra(EXTRA_SOURCE, entry.source)
                    putExtra(EXTRA_VOICE, entry.voice)
                }
                runCatching { c.startService(i) }
                return
            }
            // The line is closed: still ring, so a snoozed message is never lost.
            openSession = entry.session
            RingController.start(c, entry.caller)
            NtfyConnectionService.ring(c, entry.session, entry.caller)
            Notifs.showCall(
                c, entry.caller, entry.text, entry.about, entry.avatar, entry.source,
                entry.session, "sn-" + entry.id, entry.voice, "sn-" + entry.id
            )
            IncomingCallActivity.launch(
                c,
                entry.caller,
                entry.text,
                entry.session,
                "sn-" + entry.id,
                entry.about,
                entry.avatar,
                entry.source,
                entry.voice
            )
        }

        /**
         * `speak` can arrive in the same poll batch as the `call`, before the call
         * screen exists. Those are held here and handed to the screen when it opens.
         */
        private val heldSpeaks = ArrayDeque<Pair<String, String>>()

        fun holdSpeak(text: String, msgId: String) {
            synchronized(heldSpeaks) { heldSpeaks.addLast(text to msgId) }
        }

        fun takeHeldSpeaks(): List<Pair<String, String>> = synchronized(heldSpeaks) {
            val out = heldSpeaks.toList()
            heldSpeaks.clear()
            out
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var sub: Ntfy.Subscription? = null
    private var ringOutWatchdog: Runnable? = null

    /** The call currently held as a foreground phone call (Now Bar card). */
    private var callCaller = ""
    private var callSession = ""
    private var callSince = 0L

    /** Calls that arrived while the line was busy, in the order they arrived. */
    private val waiting = ArrayDeque<HeldCall>()

    private class HeldCall(
        val caller: String,
        val text: String,
        val about: String,
        val avatar: String,
        val session: String,
        val msgId: String,
        val source: String = "",
        val voice: String = "",
        val eventId: String = "",
        val repeatCount: Int = 0
    )

    /** Everything needed to leave a voicemail if a call is not answered. */
    private class PendingCall(
        val session: String,
        val caller: String,
        val text: String,
        val about: String,
        val avatar: String,
        val source: String,
        val voice: String,
        val eventId: String,
        val repeatCount: Int
    )

    private var pendingCall: PendingCall? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        Notifs.ensureChannels(this)
        // A call whose process was killed can leave the phone in communication audio
        // mode, which the system shows as an in-call indicator. Clear it on start.
        resetAudio()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                // Stopping the line must also end any call it holds, or Android keeps
                // showing an in-call indicator for a call that no longer exists.
                if (CallBackground.active) CallBackground.end("ended-by-user")
                // Stopping the line also stops every pending repeat: a phone that is
                // not listening must not ring on its own later.
                Repeats.clearAll(this)
                NtfyConnectionService.stop()
                resetAudio()
                stopListening()
                dropForeground()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_CALL_ONGOING -> {
                promoteCall(
                    intent.getStringExtra(EXTRA_CALLER).orEmpty(),
                    intent.getStringExtra(EXTRA_SESSION).orEmpty()
                )
                return START_STICKY
            }

            ACTION_CALL_HANDOFF -> {
                val session = intent.getStringExtra(EXTRA_SESSION).orEmpty()
                val caller = intent.getStringExtra(EXTRA_CALLER).orEmpty()
                if (session.isNotBlank()) {
                    if (!isRunning && Prefs.wantListening(this)) startListening()
                    promoteCall(caller, session)
                    CallBackground.start(
                        this,
                        session,
                        caller,
                        intent.getLongExtra(EXTRA_SINCE, 0L),
                        intent.getStringExtra(EXTRA_VOICE).orEmpty()
                    )
                }
                return START_STICKY
            }

            ACTION_CALL_ENDED -> {
                val ended = intent.getStringExtra(EXTRA_SESSION).orEmpty()
                // The call screen has its own 45 s ring timeout, well before the 60 s
                // service watchdog. A call that rings out must schedule its repeat
                // here, or the user's repeat setting would never fire for it.
                if (intent.getStringExtra(EXTRA_OUTCOME) == "missed") {
                    pendingCall
                        ?.takeIf { it.session == ended }
                        ?.let { maybeRepeat(it) }
                }
                dropCall(ended)
                return START_STICKY
            }

            ACTION_HANGUP -> {
                hangUpOngoing()
                return START_STICKY
            }

            ACTION_DECLINE -> {
                RingController.stop(this)
                Notifs.cancelCall(this)
                // The call screen publishes `declined` itself; without it (no overlay
                // permission, screen off) the decline is made here so the session closes.
                if (!IncomingCallActivity.deliverDecline(this)) {
                    val session = openSession
                    if (session != null) {
                        publishEnvelope(Protocol.declinedJson(session), session)
                        History.startCall(this, session)
                        History.endCall(this, session, "declined")
                        // Declined from the notification: keep the message as voicemail.
                        saveVoicemail(session, notify = false)
                        NtfyConnectionService.ended(android.telecom.DisconnectCause.REJECTED)
                        openSession = null
                    }
                }
                return START_STICKY
            }

            ACTION_REPEAT_RING -> {
                startListening()
                val payload = HeldCall(
                    caller = intent.getStringExtra(EXTRA_CALLER).orEmpty()
                        .ifBlank { "Unknown caller" },
                    text = intent.getStringExtra(EXTRA_TEXT).orEmpty(),
                    about = intent.getStringExtra(EXTRA_ABOUT).orEmpty(),
                    avatar = intent.getStringExtra(EXTRA_AVATAR).orEmpty(),
                    session = intent.getStringExtra(EXTRA_SESSION).orEmpty()
                        .ifBlank { "repeat-" + System.currentTimeMillis() },
                    msgId = intent.getStringExtra(EXTRA_EVENT_ID).orEmpty()
                        .ifBlank { "repeat" },
                    source = intent.getStringExtra(EXTRA_SOURCE).orEmpty(),
                    voice = intent.getStringExtra(EXTRA_VOICE).orEmpty(),
                    eventId = intent.getStringExtra(EXTRA_EVENT_ID).orEmpty(),
                    repeatCount = intent.getIntExtra(EXTRA_REPEAT_COUNT, 0)
                )
                if (openSession != null || IncomingCallActivity.isShowing) {
                    holdCall(payload)
                    return START_STICKY
                }
                startCall(
                    title = payload.caller,
                    text = payload.text,
                    session = payload.session,
                    msgId = payload.msgId,
                    about = payload.about,
                    avatar = payload.avatar,
                    source = payload.source,
                    voice = payload.voice,
                    eventId = payload.eventId,
                    repeatCount = payload.repeatCount
                )
                return START_STICKY
            }

            ACTION_SNOOZE_RING -> {
                startListening()
                val dueSession = intent.getStringExtra(EXTRA_SESSION).orEmpty()
                if (openSession != null || IncomingCallActivity.isShowing) {
                    // A call is already on the line: the snoozed one waits its turn.
                    holdCall(
                        HeldCall(
                            caller = intent.getStringExtra(EXTRA_CALLER).orEmpty()
                                .ifBlank { "Snoozed call" },
                            text = intent.getStringExtra(EXTRA_TEXT).orEmpty(),
                            about = intent.getStringExtra(EXTRA_ABOUT).orEmpty(),
                            avatar = intent.getStringExtra(EXTRA_AVATAR).orEmpty(),
                            session = dueSession.ifBlank { "sn-" + System.currentTimeMillis() },
                            msgId = "sn-" + dueSession,
                            source = intent.getStringExtra(EXTRA_SOURCE).orEmpty(),
                            voice = intent.getStringExtra(EXTRA_VOICE).orEmpty()
                        )
                    )
                    return START_STICKY
                }
                startCall(
                    title = intent.getStringExtra(EXTRA_CALLER).orEmpty().ifBlank { "Snoozed call" },
                    text = intent.getStringExtra(EXTRA_TEXT).orEmpty(),
                    session = intent.getStringExtra(EXTRA_SESSION).orEmpty()
                        .ifBlank { "sn-" + System.currentTimeMillis() },
                    msgId = "sn-" + System.currentTimeMillis(),
                    about = intent.getStringExtra(EXTRA_ABOUT).orEmpty(),
                    avatar = intent.getStringExtra(EXTRA_AVATAR).orEmpty(),
                    source = intent.getStringExtra(EXTRA_SOURCE).orEmpty(),
                    voice = intent.getStringExtra(EXTRA_VOICE).orEmpty()
                )
                return START_STICKY
            }

            else -> startListening()
        }
        refreshWidgets()
        return START_STICKY
    }

    private fun startListening() {
        val topic = Prefs.topic(this)
        isRunning = true
        if (Prefs.backgroundListening(this)) {
            promoteToForeground(Notifs.backgroundService(this))
        } else {
            dropForeground()
        }
        stopListening()
        val s = Ntfy.Subscription()
        sub = s
        me()
        Ntfy.poll(
            server = Prefs.server(this),
            topic = topic,
            since = Prefs.lastPollId(this) ?: "10m",
            sub = s,
            onState = { state -> main.post { onState(state) } },
            onCursor = { id -> Prefs.setLastPollId(this, id) },
            onMessage = { msg -> main.post { handle(msg) } }
        )
    }

    private fun me() {
        // Touch the device id once so the own-message filter is stable.
        Prefs.deviceId(this)
    }

    /**
     * remoteMessaging is the right type for a message stream and (unlike dataSync)
     * is allowed to be started from BOOT_COMPLETED on Android 15+. Older releases do
     * not need a type; dataSync is never claimed because the app does not sync data.
     */
    private fun promoteToForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    Notifs.ID_BACKGROUND,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                )
            } else {
                startForeground(Notifs.ID_BACKGROUND, notification)
            }
        } catch (e: Exception) {
            // The only honest type for a message stream is remoteMessaging. If the
            // platform refuses it the listener still runs, just without a foreground
            // guarantee; claiming dataSync would be inaccurate and is not done.
            Log.w(TAG, "remote messaging foreground type refused", e)
        }
    }

    private fun onState(state: String) {
        if (!isRunning) return
        // No status notification: the app screen shows the state, the shade stays quiet.
        IncomingCallActivity.deliverConnection(this, state)
    }

    private fun handle(msg: Ntfy.Msg) {
        val body = msg.text
        if (body.isBlank()) return
        // ntfy replays its cache after a reconnect: every id is handled once.
        if (Seen.contains(this, msg.id)) return
        Seen.add(this, msg.id)
        if (Protocol.isOwnMessage(msg.tags, Prefs.deviceId(this))) return

        val envelope = Protocol.parse(body, Prefs.encKey(this))
        if (envelope == null) {
            // Plain text from the calling agent: inside a call it is just another
            // spoken line; with no call open it rings like an old sender. The
            // envelope path caps text at MAX_TEXT_CHARS; plain text needs the same
            // cap before it reaches speech, history or voicemail.
            val plain = body.take(Protocol.MAX_TEXT_CHARS)
            val session = openSession
            if (session != null) {
                if (!IncomingCallActivity.deliverSpeak(this, plain, msg.id)) {
                    // The screen is closed: the service reads the line out instead.
                    if (CallBackground.active) {
                        CallBackground.speak(this, plain, msg.id)
                    } else {
                        holdSpeak(plain, msg.id)
                    }
                }
                return
            }
            if (!priorityAllows(msg)) {
                Log.i(TAG, "skipping message below the chosen priority")
                return
            }
            if (quietKeepsIt(msg, null)) return
            startCall(
                title = msg.title,
                text = plain,
                session = "msg-" + msg.id,
                msgId = msg.id,
                eventId = msg.id
            )
            return
        }

        when (envelope.type) {
            Protocol.TYPE_CALL -> {
                val session = envelope.session
                if (session != null && session == openSession) {
                    Log.i(TAG, "duplicate call for open session $session")
                    return
                }
                val caller = envelope.displayTitle(msg.title).ifBlank { "Unknown caller" }
                val eventId = envelope.eventId.ifBlank {
                    session ?: ("msg-" + msg.id)
                }
                if (openSession != null || IncomingCallActivity.isShowing) {
                    // A real line has call waiting: hold it and ring it next.
                    Log.i(TAG, "line busy, holding call ${session ?: "(no session)"}")
                    if (session != null) replyBusy(session)
                    holdCall(
                        HeldCall(
                            caller = caller,
                            text = envelope.text.trim(),
                            about = envelope.about,
                            avatar = envelope.avatar,
                            session = session ?: ("msg-" + msg.id),
                            msgId = msg.id,
                            source = envelope.source,
                            voice = envelope.voice,
                            eventId = eventId
                        )
                    )
                    return
                }
                if (!priorityAllows(msg, envelope)) {
                    Log.i(TAG, "skipping call below the chosen priority")
                    return
                }
                if (!Prefs.ringCalls(this)) {
                    Log.i(TAG, "calls are set not to ring, keeping the message")
                    keepAsVoicemail(envelope, msg, caller)
                    return
                }
                if (quietKeepsIt(msg, envelope)) return
                startCall(
                    title = caller,
                    text = envelope.text,
                    session = session ?: ("msg-" + msg.id),
                    msgId = msg.id,
                    about = envelope.about,
                    avatar = envelope.avatar,
                    source = envelope.source,
                    voice = envelope.voice,
                    eventId = eventId
                )
            }

            Protocol.TYPE_ALERT,
            Protocol.TYPE_URGENT,
            Protocol.TYPE_SILENT -> handleStandard(envelope, msg)

            Protocol.TYPE_SPEAK -> {
                val session = envelope.session
                if (session != null && session != openSession) {
                    Log.i(TAG, "ignoring speak for unknown session $session")
                    return
                }
                if (openSession == null) {
                    Log.i(TAG, "speak with no open call")
                    return
                }
                if (!IncomingCallActivity.deliverSpeak(this, envelope.text, msg.id)) {
                    if (CallBackground.active) {
                        Log.i(TAG, "call screen closed, reading the line out in the service")
                        CallBackground.speak(this, envelope.text, msg.id)
                    } else {
                        Log.i(TAG, "call screen not ready, holding speak for $session")
                        holdSpeak(envelope.text, msg.id)
                    }
                }
            }

            Protocol.TYPE_VOICEMAIL -> {
                if (!priorityAllows(msg, envelope)) {
                    Log.i(TAG, "skipping voicemail below the chosen priority")
                    return
                }
                if (QuietHours.isQuiet(this) &&
                    (envelope.priority ?: 0) < QuietHours.URGENT_PRIORITY
                ) {
                    Log.i(TAG, "quiet hours: voicemail saved without an alert")
                    Voicemail.save(
                        this,
                        envelope.session ?: ("vm-" + msg.id),
                        envelope.displayTitle(msg.title),
                        envelope.about,
                        envelope.avatar,
                        envelope.text
                    )
                    return
                }
                val caller = envelope.displayTitle(msg.title)
                val session = envelope.session ?: ("vm-" + msg.id)
                val saved = Voicemail.save(
                    this,
                    session,
                    caller,
                    envelope.about,
                    envelope.avatar,
                    envelope.text
                )
                if (saved) {
                    Notifs.showVoicemail(this, caller, System.currentTimeMillis(), session)
                } else {
                    Log.i(TAG, "ignoring empty or duplicate voicemail")
                }
            }

            Protocol.TYPE_ANSWER -> {
                // The agent accepted the user's outgoing call. Its text is an optional
                // greeting, read out once the call opens.
                val session = envelope.session
                if (session == null || session != openSession) {
                    Log.i(TAG, "ignoring answer for unknown session $session")
                    return
                }
                val name = envelope.name.ifBlank { envelope.title }
                if (!IncomingCallActivity.deliverAnswer(
                        this, session, envelope.text, msg.id, name, envelope.avatar
                    )
                ) {
                    Log.i(TAG, "answer arrived with no call screen, session=$session")
                }
            }

            Protocol.TYPE_DECLINED, Protocol.TYPE_BUSY -> {
                // The agent turned down (or is busy for) the user's outgoing call.
                val session = envelope.session
                if (session == null || session != openSession) {
                    Log.i(TAG, "ignoring ${envelope.type} for unknown session $session")
                    return
                }
                val outcome = if (envelope.type == Protocol.TYPE_BUSY) "busy" else "declined"
                if (!IncomingCallActivity.deliverOutcome(this, session, outcome)) {
                    Log.i(TAG, "${envelope.type} arrived with no call screen, session=$session")
                }
            }

            Protocol.TYPE_HANGUP -> {
                val session = envelope.session
                if (session != null && session != openSession) {
                    Log.i(TAG, "ignoring hangup for unknown session $session")
                    return
                }
                if (!IncomingCallActivity.deliverHangup(this)) {
                    if (CallBackground.active) {
                        Log.i(TAG, "agent hung up a call running in the background")
                        CallBackground.end("ended-by-agent")
                    } else {
                        Log.i(TAG, "hangup with no call screen, clearing session")
                        NtfyConnectionService.ended(android.telecom.DisconnectCause.REMOTE)
                        openSession = null
                        dropCall()
                    }
                }
            }

            Protocol.TYPE_LOCKED -> {
                // A sealed call this phone cannot open. Say so once instead of ringing
                // with ciphertext or dropping the message without a trace.
                if (openSession != null || IncomingCallActivity.isShowing) return
                if (!priorityAllows(msg)) return
                if (QuietHours.isQuiet(this) && msg.priority < QuietHours.URGENT_PRIORITY) {
                    Log.i(TAG, "quiet hours: encrypted call saved without an alert")
                    return
                }
                startCall(
                    title = "Encrypted call",
                    text = "An encrypted call arrived, but this phone does not have the " +
                        "key that opens it. Open Settings, Privacy, paste the call key, " +
                        "then ask the agent to try again.",
                    session = "enc-" + msg.id,
                    msgId = msg.id,
                    about = "Encrypted call that needs a key",
                    eventId = msg.id
                )
            }

            else -> Log.i(TAG, "ignoring unknown envelope type ${envelope.type}")
        }
    }

    /**
     * Alert, urgent and silent notifications.
     *
     * They are always kept in the local notification history; whether they also ring
     * depends on the per-type switch, the priority filter and quiet hours. A repeat is
     * scheduled only when the user asked for one, and it is capped in [Repeats].
     */
    private fun handleStandard(envelope: Protocol.Envelope, msg: Ntfy.Msg) {
        val type = envelope.type
        val eventId = envelope.eventId.ifBlank { "nt-" + msg.id }
        val title = envelope.notificationTitle(msg.title).ifBlank { "Notification" }
        val receivedAt = envelope.timestamp
            ?: msg.timeMs.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val record = NotificationRecord(
            id = eventId,
            type = type,
            title = title,
            message = envelope.text,
            source = envelope.source,
            tags = envelope.tags,
            receivedAt = receivedAt
        )
        if (!NotificationLog.save(this, record)) {
            Log.i(TAG, "duplicate notification ${record.id}")
            return
        }
        val priority = envelope.priority ?: msg.priority
        val rings = RingPolicy.rings(
            type = type,
            priority = priority,
            minPriority = Prefs.minPriority(this),
            quiet = QuietHours.isQuiet(this),
            ringCalls = Prefs.ringCalls(this),
            ringAlerts = Prefs.ringAlerts(this),
            ringUrgent = Prefs.ringUrgent(this)
        )
        if (!rings) {
            Log.i(TAG, "stored ${record.id} without ringing")
            return
        }
        Notifs.showNotification(this, record)
        val max = Prefs.repeatCount(this)
        if (max > 0) {
            Repeats.schedule(
                this,
                RepeatEntry(
                    eventId = record.id,
                    type = type,
                    session = "",
                    title = record.title,
                    message = record.message,
                    about = "",
                    avatar = "",
                    source = record.source,
                    count = 1,
                    max = max,
                    dueAt = 0L
                )
            )
        }
    }

    /** A call that must not ring is kept in the voicemail inbox, never dropped. */
    private fun keepAsVoicemail(envelope: Protocol.Envelope, msg: Ntfy.Msg, caller: String) {
        val session = envelope.session ?: ("msg-" + msg.id)
        Voicemail.save(
            this,
            session,
            caller,
            envelope.about,
            envelope.avatar,
            envelope.text
        )
    }

    /**
     * Schedules the next ring for a call that was not answered, if the user asked for
     * repeats and the ceiling has not been reached. Returns true when one was set.
     */
    private fun maybeRepeat(call: PendingCall): Boolean {
        val max = Prefs.repeatCount(this)
        val next = call.repeatCount + 1
        if (max <= 0 || next > max || call.eventId.isBlank()) return false
        val due = Repeats.schedule(
            this,
            RepeatEntry(
                eventId = call.eventId,
                type = Protocol.TYPE_CALL,
                session = call.session,
                title = call.caller,
                message = call.text,
                about = call.about,
                avatar = call.avatar,
                source = call.source,
                count = next,
                max = max,
                dueAt = 0L,
                voice = call.voice
            )
        )
        Log.i(TAG, "call repeats in ${due - System.currentTimeMillis()} ms ($next/$max)")
        return due > 0L
    }

    private fun startCall(
        title: String,
        text: String,
        session: String,
        msgId: String,
        about: String = "",
        avatar: String = "",
        source: String = "",
        voice: String = "",
        eventId: String = "",
        repeatCount: Int = 0
    ) {
        openSession = session
        val caller = title.trim().ifBlank { "Unknown caller" }
        pendingCall = PendingCall(
            session = session,
            caller = caller,
            text = text.trim(),
            about = about,
            avatar = avatar,
            source = source,
            voice = voice,
            eventId = eventId.ifBlank { session },
            repeatCount = repeatCount
        )
        RingController.start(this, caller)
        // Tell Android this is a real call (Telecom + call-style notification).
        NtfyConnectionService.ring(this, session, caller)
        Notifs.showCall(
            this, caller, text, about, avatar, source, session,
            eventId.ifBlank { session }, voice, msgId
        )
        IncomingCallActivity.launch(
            this,
            caller,
            text.trim(),
            session,
            msgId,
            about,
            avatar,
            source,
            voice,
            eventId.ifBlank { session }
        )
        watchForRingOut(session, caller)
    }

    /**
     * Fallback for a call that never reaches the call screen (no full screen intent,
     * screen off): after a minute it is logged and notified as missed.
     */
    private fun watchForRingOut(session: String, caller: String) {
        ringOutWatchdog?.let { main.removeCallbacks(it) }
        val watchdog = Runnable {
            if (openSession == session && !IncomingCallActivity.isAnswered) {
                Log.i(TAG, "call rang out unanswered, marking missed $session")
                // Tell the agent its call was not answered, like the call screen does.
                publishEnvelope(Protocol.missedJson(session, caller), session)
                NtfyConnectionService.ended(android.telecom.DisconnectCause.MISSED)
                History.startCall(this, session, caller)
                History.endCall(this, session, "missed")
                // Whether this call will ring again, with the repeat policy applied.
                val repeat = pendingCall
                    ?.takeIf { it.session == session }
                    ?.let { maybeRepeat(it) } == true
                val saved = saveVoicemail(session, notify = !repeat)
                if (!repeat && !saved && !hasVoicemail(session)) {
                    Notifs.showMissed(this, caller, System.currentTimeMillis(), session)
                }
                Notifs.cancelCall(this)
                RingController.stop(this)
                openSession = null
            }
        }
        ringOutWatchdog = watchdog
        main.postDelayed(watchdog, RING_OUT_MS)
    }

    private fun replyBusy(session: String) {
        publishEnvelope(Protocol.busyJson(session), session)
    }

    /** Parks a call that arrived mid-call; only [MAX_WAITING] are kept. */
    private fun holdCall(call: HeldCall) {
        if (call.text.isBlank()) return
        var dropped: HeldCall? = null
        synchronized(waiting) {
            if (waiting.any { it.session == call.session }) return
            waiting.addLast(call)
            while (waiting.size > MAX_WAITING) dropped = waiting.removeFirst()
        }
        dropped?.let {
            // Too many waiting: the oldest becomes voicemail instead of vanishing.
            val saved = Voicemail.save(this, it.session, it.caller, it.about, it.avatar, it.text)
            if (saved) Notifs.showVoicemail(this, it.caller, System.currentTimeMillis(), it.session)
        }
        IncomingCallActivity.deliverWaiting(this, waiting.size)
    }

    /** How many times advance() has waited for the closing call screen. */
    private var advanceTries = 0

    /**
     * Rings the next held call once the line is free again. The previous screen
     * takes a moment to go away, so this waits for it instead of giving up.
     */
    private fun advance() {
        val hasWaiting = synchronized(waiting) { waiting.isNotEmpty() }
        if (!hasWaiting) return
        if (openSession != null || IncomingCallActivity.isShowing) {
            if (advanceTries++ < 30) main.postDelayed({ advance() }, 500L)
            return
        }
        advanceTries = 0
        val next = synchronized(waiting) { waiting.removeFirstOrNull() } ?: return
        Log.i(TAG, "line free, ringing held call ${next.session}")
        startCall(
            title = next.caller,
            text = next.text,
            session = next.session,
            msgId = next.msgId,
            about = next.about,
            avatar = next.avatar,
            source = next.source,
            voice = next.voice,
            eventId = next.eventId,
            repeatCount = next.repeatCount
        )
    }

    /**
     * Inside the quiet window only urgent calls ring. Everything else is kept as
     * voicemail, so the phone stays silent without losing the message.
     */
    private fun quietKeepsIt(msg: Ntfy.Msg, envelope: Protocol.Envelope?): Boolean {
        if (!QuietHours.isQuiet(this)) return false
        val priority = envelope?.priority ?: msg.priority
        if (priority >= QuietHours.URGENT_PRIORITY) return false
        val caller = envelope?.displayTitle(msg.title) ?: msg.title.ifBlank { "Unknown caller" }
        val session = envelope?.session ?: ("msg-" + msg.id)
        val text = envelope?.text ?: msg.text
        val saved = Voicemail.save(
            this,
            session,
            caller,
            envelope?.about.orEmpty(),
            envelope?.avatar.orEmpty(),
            text
        )
        // No alert either: the point of the quiet window is a phone that stays quiet.
        // The unread count in Voicemail shows what arrived when the phone is picked up.
        Log.i(
            TAG,
            "quiet hours: kept the call from $caller as voicemail" + if (saved) "" else " (empty)"
        )
        return true
    }

    private fun refreshWidgets() {
        runCatching {
            LineWidgetProvider.refresh(this)
            MuteTile.refresh(this)
        }
    }

    /**
     * Keeps the unanswered message in the voicemail inbox. The call screen does
     * the same when it is alive; the session id makes the write idempotent.
     */
    private fun saveVoicemail(session: String, notify: Boolean): Boolean {
        val call = pendingCall?.takeIf { it.session == session } ?: return false
        val saved = Voicemail.save(
            this,
            call.session,
            call.caller,
            call.about,
            call.avatar,
            call.text
        )
        if (saved && notify) {
            Notifs.showVoicemail(this, call.caller, System.currentTimeMillis(), call.session)
        }
        return saved
    }

    private fun hasVoicemail(session: String): Boolean =
        Voicemail.all(this).any { it.id == session }

    /** The agent's priority in the call wins over the ntfy header when both exist. */
    private fun priorityAllows(msg: Ntfy.Msg, envelope: Protocol.Envelope? = null): Boolean {
        val min = Prefs.minPriority(this)
        val value = envelope?.priority ?: msg.priority
        return min == 0 || value >= min
    }

    private fun publishEnvelope(body: String, session: String) = sendEnvelope(this, body, session)

    /**
     * Holds an answered call as a foreground phone call. Android then keeps the
     * process alive, the Now Bar card stays up, and the call is no longer tied to
     * the call screen. Falls back to the message-stream type if the platform refuses
     * the phone-call type (for example when Telecom could not host the call).
     */
    private fun promoteCall(caller: String, session: String) {
        callCaller = caller.ifBlank { "Ntfy call" }
        callSession = session
        if (callSince == 0L) callSince = System.currentTimeMillis()
        if (answeredAt == 0L) answeredAt = callSince
        val n = Notifs.ongoingCall(this, callCaller, callSession, callSince)
        val asPhoneCall = try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    Notifs.ID_CALL,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL
                )
            } else {
                startForeground(Notifs.ID_CALL, n)
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "phone-call foreground refused, keeping the stream type", e)
            false
        }
        if (asPhoneCall) return
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    Notifs.ID_CALL,
                    n,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING
                )
            } else {
                startForeground(Notifs.ID_CALL, n)
            }
        } catch (_: Exception) {
        }
    }

    /**
     * The call is over: the shade goes back to the normal listener entry.
     *
     * [endedSession] is the call that just finished. The old guard skipped the Telecom
     * and audio cleanup whenever a screen was still attached, which is exactly the
     * moment a teardown runs, so a live self-managed call could survive a hang-up.
     */
    private fun dropCall(endedSession: String = "") {
        callSession = ""
        callCaller = ""
        callSince = 0L
        answeredAt = 0L
        Notifs.cancelCall(this)
        // Only skip when another call has already claimed the line; otherwise the call
        // that just ended is the only one left, whatever screens are still attached.
        val stillOurs = openSession == null || openSession == endedSession
        if (stillOurs && !CallBackground.active) {
            NtfyConnectionService.stop()
            resetAudio(this)
            // Telecom can create a connection a moment after the end request. Check
            // once more when that has had time to happen.
            main.postDelayed({
                if (openSession == null && !IncomingCallActivity.isShowing &&
                    !CallBackground.active
                ) {
                    NtfyConnectionService.stop()
                    resetAudio(this)
                }
            }, 2_000L)
        }
        when {
            isRunning && Prefs.backgroundListening(this) ->
                promoteToForeground(Notifs.backgroundService(this))
            isRunning -> dropForeground()
            else -> {
                // The service existed only for this call (the line is off).
                dropForeground()
                stopSelf()
            }
        }
    }

    /** Hang up from the ongoing call card or the Now Bar. */
    private fun hangUpOngoing() {
        if (IncomingCallActivity.isShowing) {
            IncomingCallActivity.systemHangup()
            return
        }
        if (CallBackground.active) {
            CallBackground.end("ended-by-user")
            return
        }
        val session = openSession
        if (session != null) {
            publishEnvelope(Protocol.hangupJson(session), session)
            History.startCall(this, session, callCaller)
            History.endCall(this, session, "ended-by-user")
        }
        NtfyConnectionService.ended(android.telecom.DisconnectCause.LOCAL)
        RingController.stop(this)
        Notifs.cancelCall(this)
        openSession = null
        dropCall()
        if (session != null) callClosed(session)
    }

    /**
     * Puts communication audio back to normal. A call whose process was killed can
     * leave the phone stuck in call mode, which the system shows as an ongoing call.
     */
    private fun resetAudio() {
        if (IncomingCallActivity.isShowing || CallBackground.active) return
        resetAudio(this)
    }

    private fun dropForeground() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
    }

    private fun stopListening() {
        sub?.stop()
        sub = null
    }

    override fun onDestroy() {
        isRunning = false
        instance = null
        synchronized(waiting) { waiting.clear() }
        refreshWidgets()
        ringOutWatchdog?.let { main.removeCallbacks(it) }
        ringOutWatchdog = null
        stopListening()
        RingController.stop(this)
        Notifs.cancelCall(this)
        // Nothing is left to keep alive: end the Telecom call and reset call audio,
        // so no in-call indicator or Now Bar card can outlive the service. This runs
        // even with a screen open: a destroyed service must not leave a live call.
        if (CallBackground.active) CallBackground.end("ended-by-user", quiet = true)
        NtfyConnectionService.stop()
        resetAudio(this)
        openSession = null
        dropForeground()
        super.onDestroy()
    }
}
