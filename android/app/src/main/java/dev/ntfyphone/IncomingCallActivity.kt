package dev.ntfyphone

import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.content.res.ColorStateList
import android.telecom.DisconnectCause
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.color.MaterialColors
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.imageview.ShapeableImageView
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID

/**
 * Full screen, listen-only AI call for one session.
 *
 * Accepting speaks the agent's `call` text out loud. Agent `speak` messages are
 * appended to the same TTS queue, so a call is a one-way voice broadcast: the AI
 * talks, you listen. There is no microphone, no reply and no mute. One audio-focus
 * session is held for the whole call, which ends on agent `hangup`, End, Decline,
 * or 10 minutes of silence.
 */
class IncomingCallActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_SESSION = "extra_session"
        const val EXTRA_MSG_ID = "extra_msg_id"
        const val EXTRA_ABOUT = "extra_about"
        const val EXTRA_AVATAR = "extra_avatar"
        const val EXTRA_SOURCE = "extra_source"
        const val EXTRA_VOICE = "extra_voice"
        const val EXTRA_EVENT_ID = "extra_event_id"
        /** Opened from the ongoing call card / Now Bar: the call is already answered. */
        const val EXTRA_RESUME = "extra_resume"
        private const val IDLE_TIMEOUT_MS = 10 * 60_000L
        private const val IDLE_TICK_MS = 30_000L

        /**
         * PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, hidden from the public SDK.
         * Best effort: the black shade below does the same job where it is refused.
         */
        private const val PROXIMITY_SCREEN_OFF = 0x20
        private const val WAKE_LOCK_TAG = "ntfy-phone:proximity"

        @Volatile
        var isShowing: Boolean = false
            private set

        /** True once the ringing call has been answered, so a ring-out is not "missed". */
        @Volatile
        var isAnswered: Boolean = false
            private set

        @Volatile
        private var active: IncomingCallActivity? = null

        fun launch(
            c: Context,
            title: String,
            text: String,
            session: String,
            msgId: String,
            about: String = "",
            avatar: String = "",
            source: String = "",
            voice: String = "",
            eventId: String = ""
        ) {
            isAnswered = false
            val i = Intent(c, IncomingCallActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_TEXT, text)
                putExtra(EXTRA_SESSION, session)
                putExtra(EXTRA_MSG_ID, msgId)
                putExtra(EXTRA_ABOUT, about)
                putExtra(EXTRA_AVATAR, avatar)
                putExtra(EXTRA_SOURCE, source)
                putExtra(EXTRA_VOICE, voice)
                putExtra(EXTRA_EVENT_ID, eventId)
            }
            try {
                c.startActivity(i)
            } catch (_: Exception) {
            }
        }

        /** Agent `speak`: never rings, only feeds the call that is already open. */
        fun deliverSpeak(c: Context, text: String, msgId: String): Boolean {
            val act = active ?: return false
            act.main.post { act.onAgentSpeech(text, msgId) }
            return true
        }

        /** Declined from the ringing notification instead of the call screen. */
        fun deliverDecline(c: Context): Boolean {
            val act = active ?: return false
            act.main.post { act.decline() }
            return true
        }

        /** Agent `hangup`: close the call locally, no reply is published. */
        fun deliverHangup(c: Context): Boolean {
            val act = active ?: return false
            act.main.post { act.onAgentHangup() }
            return true
        }

        fun deliverConnection(c: Context, state: String) {
            val act = active ?: return
            act.main.post { act.onConnection(state) }
        }

        /** A second call arrived and is being held for this line. */
        fun deliverWaiting(c: Context, count: Int) {
            val act = active ?: return
            act.main.post { act.onCallWaiting(count) }
        }

        /** Answered from the system call UI instead of our own screen. */
        fun systemAnswer() {
            val act = active ?: return
            act.main.post { if (!act.isFinishing) act.accept() }
        }

        fun systemDecline() {
            val act = active ?: return
            act.main.post { if (!act.isFinishing) act.decline() }
        }

        /** True when a call screen took the hang-up; false when nothing was listening. */
        fun systemHangup(): Boolean {
            val act = active ?: return false
            act.main.post { if (!act.isFinishing) act.hangUp() }
            return true
        }
    }

    private enum class State { RINGING, SPEAKING, IDLE, ENDED }

    private lateinit var avatar: TextView
    private lateinit var avatarImage: ShapeableImageView
    private lateinit var callerName: TextView
    private lateinit var callerSub: TextView
    private lateinit var callerSource: TextView
    private lateinit var messagePreview: TextView
    private lateinit var statusText: TextView
    private lateinit var callTimer: TextView
    private lateinit var answerRow: View
    private lateinit var inCallRow: View
    private lateinit var proximityShade: View
    private lateinit var statusSpinner: ProgressBar
    private lateinit var speakerLabel: TextView
    private lateinit var btnSpeaker: FloatingActionButton

    private val main = Handler(Looper.getMainLooper())
    private var state = State.RINGING

    private var session: String = ""
    private var caller: String = "Unknown caller"
    private var initialText: String = ""
    private var initialMsgId: String = ""
    private var agentAbout: String = ""
    private var agentAvatar: String = ""
    private var agentSource: String = ""
    private var agentVoice: String = ""
    private var eventId: String = ""
    private var lastAgentText: String = ""
    private var answered = false
    private var connection = "connected"
    private var callStartedAt = 0L
    private var lastActivity = 0L

    /** Where this call plays: earpiece, speaker, Bluetooth or wired. Persisted. */
    private var route = AudioRoute.EARPIECE

    /** The reader and audio session for this call, shared with a screenless call. */
    private var audio: CallAudio? = null
    private var audioDialog: AlertDialog? = null
    private var speakSeq = 0
    private val speaking = LinkedHashSet<String>()
    private val pendingSpeech = ArrayDeque<Triple<String, String, Boolean>>()
    private val queuedBeforeAccept = ArrayDeque<Pair<String, String>>()

    // Ear detection: the display goes dark while the phone is held up to your ear.
    private var sensorManager: SensorManager? = null
    private var proximityLock: PowerManager.WakeLock? = null
    private var savedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var phoneAtEar = false

    private val timerTick = object : Runnable {
        override fun run() {
            if (state == State.ENDED) return
            callTimer.text = elapsedLabel()
            main.postDelayed(this, 1000L)
        }
    }

    private val ringTimeout = Runnable {
        if (state == State.RINGING) {
            statusText.text = "Missed call"
            teardown("missed", closeScreen = true)
        }
    }

    private val idleCheck = object : Runnable {
        override fun run() {
            if (state == State.ENDED) return
            if (System.currentTimeMillis() - lastActivity >= IDLE_TIMEOUT_MS) {
                publishEnvelope(Protocol.hangupJson(session), session)
                teardown("timed-out", closeScreen = true)
                return
            }
            main.postDelayed(this, IDLE_TICK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        enableEdgeToEdge()
        setContentView(R.layout.activity_incoming_call)

        avatar = findViewById(R.id.avatar)
        avatarImage = findViewById(R.id.avatarImage)
        callerName = findViewById(R.id.callerName)
        callerSub = findViewById(R.id.callerSub)
        callerSource = findViewById(R.id.callerSource)
        messagePreview = findViewById(R.id.messagePreview)
        statusText = findViewById(R.id.statusText)
        callTimer = findViewById(R.id.callTimer)
        answerRow = findViewById(R.id.answerRow)
        inCallRow = findViewById(R.id.inCallRow)
        statusSpinner = findViewById(R.id.statusSpinner)
        speakerLabel = findViewById(R.id.speakerLabel)
        btnSpeaker = findViewById(R.id.btnSpeaker)
        proximityShade = findViewById(R.id.proximityShade)

        Insets.apply(findViewById(R.id.root), cutout = true)

        caller = intent.getStringExtra(EXTRA_TITLE).orEmpty().trim().ifBlank { "Unknown caller" }
        initialText = intent.getStringExtra(EXTRA_TEXT).orEmpty().trim()
        initialMsgId = intent.getStringExtra(EXTRA_MSG_ID).orEmpty()
        agentAbout = intent.getStringExtra(EXTRA_ABOUT).orEmpty().trim()
        agentAvatar = intent.getStringExtra(EXTRA_AVATAR).orEmpty().trim()
        agentSource = intent.getStringExtra(EXTRA_SOURCE).orEmpty().trim()
        agentVoice = intent.getStringExtra(EXTRA_VOICE).orEmpty().trim()
        session = intent.getStringExtra(EXTRA_SESSION).orEmpty().trim()
            .ifBlank { "local-" + UUID.randomUUID() }
        eventId = intent.getStringExtra(EXTRA_EVENT_ID).orEmpty().trim().ifBlank { session }

        // The Now Bar card, or the ongoing call notification, was tapped for a call
        // that is already answered and running in the service.
        val resume = intent.getBooleanExtra(EXTRA_RESUME, false) &&
            CallService.reclaimBackgroundCall()
        if (resume) intent.removeExtra(EXTRA_RESUME)

        isShowing = true
        active = this
        // Never cancel the ongoing call card when reopening that same call.
        if (!resume) Notifs.cancelCall(this)
        CallService.claimSession(session)
        History.startCall(this, session, caller)
        android.util.Log.i("NtfyPhone", "onCreate call session=$session caller=$caller resume=$resume")

        callStartedAt = System.currentTimeMillis()
        if (resume) {
            // Keep the call timer running from where the answered call began.
            callStartedAt = CallService.callStartedAt().takeIf { it > 0L } ?: callStartedAt
        }
        lastActivity = System.currentTimeMillis()

        // Messages that arrived with the call message itself wait for you to accept.
        CallService.takeHeldSpeaks().forEach { (text, msgId) -> queuedBeforeAccept.addLast(text to msgId) }

        callerName.text = caller
        avatar.text = caller.trim().take(1).uppercase(Locale.getDefault())
        applyCallerPhoto()
        // One short sentence says why this call is happening. The message body itself
        // is never displayed: it is only spoken after you accept.
        callerSub.text = agentAbout.ifBlank { Prefs.callAbout(this) }
            .ifBlank { "Listen-only AI call" }
        // Who sent it. A call from a build agent should say so before it is answered.
        callerSource.text = if (agentSource.isBlank()) "" else "via $agentSource"
        callerSource.visibility = if (agentSource.isBlank()) View.GONE else View.VISIBLE
        messagePreview.text = initialText
        messagePreview.visibility = View.GONE
        setStatus("Incoming call")

        findViewById<View>(R.id.btnAccept).setOnClickListener { accept() }
        findViewById<View>(R.id.btnDecline).setOnClickListener { decline() }
        findViewById<View>(R.id.btnHangup).setOnClickListener { hangUp() }
        findViewById<View>(R.id.btnSnooze).setOnClickListener { snoozeCall() }
        findViewById<View>(R.id.btnAck).setOnClickListener { acknowledgeRinging() }

        route = Prefs.callRoute(this)
        // First call with a headset connected: use it, like the system dialer would.
        if (!Prefs.callRouteChosen(this)) {
            route = when {
                AudioRoute.hasBluetooth(this) -> AudioRoute.BLUETOOTH
                AudioRoute.isAvailable(this, AudioRoute.WIRED) -> AudioRoute.WIRED
                else -> route
            }
        }
        // Earphones unplugged since the last call: fall back to phone audio.
        if (!AudioRoute.isAvailable(this, route)) {
            route = if (AudioRoute.isAvailable(this, AudioRoute.EARPIECE)) {
                AudioRoute.EARPIECE
            } else {
                AudioRoute.SPEAKER
            }
        }
        btnSpeaker.setOnClickListener { chooseAudio() }
        updateControls()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (state == State.RINGING) decline() else hangUp()
            }
        })

        if (resume) {
            resumedInCall()
        } else {
            if (!RingController.isRinging) RingController.start(this, caller)
            main.postDelayed(ringTimeout, 45_000L)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        startProximity()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Brought back from the ongoing call notification: nothing to restart.
    }

    override fun onDestroy() {
        if (active === this) active = null
        isShowing = false
        stopProximity()
        if (state != State.ENDED) {
            if (answered) {
                // The screen is going away but the call is not over: it moves into
                // the foreground service and keeps going, like a real call app.
                handOffToService()
            } else {
                teardown("missed", closeScreen = false)
            }
        }
        super.onDestroy()
    }

    /**
     * Closing the app no longer ends an answered call. Voice, audio route, the
     * Telecom call and the Now Bar card all continue in CallService, which runs as a
     * foreground phone call, so new agent lines are still read out loud.
     */
    private fun handOffToService() {
        android.util.Log.i("NtfyPhone", "handOff session=$session state=$state")
        main.removeCallbacksAndMessages(null)
        pendingSpeech.clear()
        queuedBeforeAccept.clear()
        speaking.clear()
        applyScreenOffForEar()
        // The service opens the same reader for the call, one screen later.
        audio?.release()
        audio = null
        CallService.handOff(this, session, caller, agentVoice)
    }

    // ------------------------------------------------------- proximity sensor

    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val distance = event.values.firstOrNull() ?: return
            val max = event.sensor.maximumRange.coerceAtLeast(0.1f)
            onProximity(distance < max)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    private fun startProximity() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
        sensorManager = sm
        try {
            sm.registerListener(proximityListener, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        } catch (_: Exception) {
        }
    }

    private fun stopProximity() {
        try {
            sensorManager?.unregisterListener(proximityListener)
        } catch (_: Exception) {
        }
        sensorManager = null
        phoneAtEar = false
        applyScreenOffForEar()
    }

    private fun onProximity(near: Boolean) {
        if (near == phoneAtEar) return
        phoneAtEar = near
        applyScreenOffForEar()
    }

    /** Only a live, answered call blanks the screen; ringing and ended do not. */
    private fun applyScreenOffForEar() {
        val inCall = answered && (state == State.SPEAKING || state == State.IDLE)
        val dark = phoneAtEar && inCall
        if (::proximityShade.isInitialized) {
            proximityShade.visibility = if (dark) View.VISIBLE else View.GONE
        }
        setWindowBrightnessOff(dark)
        if (dark) acquireProximityLock() else releaseProximityLock()
    }

    private fun setWindowBrightnessOff(off: Boolean) {
        try {
            val attrs = window.attributes
            if (off) {
                if (attrs.screenBrightness >= 0f) savedBrightness = attrs.screenBrightness
                attrs.screenBrightness = 0f
            } else {
                attrs.screenBrightness = savedBrightness
            }
            window.attributes = attrs
        } catch (_: Exception) {
        }
    }

    private fun acquireProximityLock() {
        if (proximityLock != null) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        try {
            @Suppress("DEPRECATION")
            val lock = pm.newWakeLock(PROXIMITY_SCREEN_OFF, WAKE_LOCK_TAG)
            lock.setReferenceCounted(false)
            lock.acquire()
            proximityLock = lock
        } catch (_: Throwable) {
            // Not permitted on this build: the black shade already covers the screen.
        }
    }

    private fun releaseProximityLock() {
        val lock = proximityLock ?: return
        proximityLock = null
        try {
            if (lock.isHeld) lock.release()
        } catch (_: Throwable) {
        }
    }

    // ------------------------------------------------------------- call flow

    private fun showOverLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
    }

    private fun accept() {
        android.util.Log.i("NtfyPhone", "accept() state=$state session=$session")
        if (state != State.RINGING) return

        main.removeCallbacks(ringTimeout)
        RingController.stop(this)
        Notifs.cancelCall(this)
        answered = true
        isAnswered = true
        state = State.SPEAKING
        // The system call UI (and Telecom) now shows an answered call.
        NtfyConnectionService.answered()
        // From here Android holds this as a foreground phone call: the Now Bar card
        // stays up and the call survives the app being closed.
        CallService.callAnswered(this, caller, session)

        // Answering is an acknowledgement: tell the sender, stop any repeat.
        Ack.acknowledge(this, eventId, session)
        findViewById<View>(R.id.btnAck).visibility = View.GONE
        messagePreview.visibility = if (initialText.isBlank()) View.GONE else View.VISIBLE

        openAudio()

        answerRow.visibility = View.GONE
        inCallRow.visibility = View.VISIBLE
        callStartedAt = System.currentTimeMillis()
        lastActivity = callStartedAt
        startTimer()
        updateControls()
        setStatus("Connecting…")

        if (initialText.isNotEmpty()) speakAgentLine(initialText, initialMsgId)
        while (queuedBeforeAccept.isNotEmpty()) {
            val (text, msgId) = queuedBeforeAccept.removeFirst()
            speakAgentLine(text, msgId)
        }
        if (initialText.isEmpty() && pendingSpeech.isEmpty() && speaking.isEmpty()) {
            state = State.IDLE
            setStatus("Connected — waiting for your AI")
        }

        // Accepted with the phone already at your ear: blank it right away.
        applyScreenOffForEar()
        main.postDelayed(idleCheck, IDLE_TICK_MS)
    }

    /**
     * Came back from the Now Bar card for a call that never stopped: show the
     * in-call screen and take the reader back from the service.
     */
    private fun resumedInCall() {
        answered = true
        isAnswered = true
        state = State.IDLE
        answerRow.visibility = View.GONE
        inCallRow.visibility = View.VISIBLE
        callerSub.text = agentAbout.ifBlank { Prefs.callAbout(this) }
            .ifBlank { "Listen-only AI call" }
        findViewById<View>(R.id.btnAck).visibility = View.GONE
        messagePreview.visibility = if (initialText.isBlank()) View.GONE else View.VISIBLE
        setStatus("In call — waiting for your AI")
        openAudio()
        startTimer()
        updateControls()
        // Keep the ongoing card and the foreground phone-call state up.
        CallService.callAnswered(this, caller, session)
        main.postDelayed(idleCheck, IDLE_TICK_MS)
    }

    private fun decline() {
        android.util.Log.i("NtfyPhone", "decline() session=$session")
        if (state == State.ENDED) return
        // A decline is a decision: never ring this notification again.
        Repeats.cancel(this, eventId)
        publishEnvelope(Protocol.declinedJson(session), session)
        teardown("declined", closeScreen = true)
    }

    /** "I have seen this": stops the repeats, tells the sender, keeps the message. */
    private fun acknowledgeRinging() {
        if (state != State.RINGING) return
        val body = voicemailBody()
        if (body.isNotBlank()) {
            Voicemail.save(this, session, caller, agentAbout, agentAvatar, body)
        }
        Ack.acknowledge(this, eventId, session)
        teardown("acknowledged", closeScreen = true)
    }

    private fun hangUp() {
        android.util.Log.i("NtfyPhone", "hangUp() session=$session state=$state")
        if (state == State.ENDED) return
        publishEnvelope(Protocol.hangupJson(session), session)
        teardown("ended-by-user", closeScreen = true)
    }

    private fun onAgentHangup() {
        if (state == State.ENDED) return
        teardown("ended-by-agent", closeScreen = true)
    }

    /** Stops audio, closes the screen and writes the outcome for this session. */
    private fun teardown(outcome: String, closeScreen: Boolean) {
        android.util.Log.i("NtfyPhone", "teardown($outcome) close=$closeScreen state=$state")
        if (state != State.ENDED) {
            state = State.ENDED
            main.removeCallbacksAndMessages(null)
            RingController.stop(this)
            Notifs.cancelCall(this)
            audioDialog?.dismiss()
            audioDialog = null
            applyScreenOffForEar()
            // One release for the reader and the whole audio session.
            audio?.release()
            audio = null
            NtfyConnectionService.ended(telecomCause(outcome))
            // The call is over: leave foreground phone-call mode and drop the card.
            // The session lets the service tell this ended call apart from a new one.
            CallService.callEnded(this, session, outcome)
            History.endCall(this, session, outcome)
            // Declined or rang out: the message becomes a voicemail in the dial menu.
            val mail = voicemailBody()
            val savedMail = (outcome == "missed" || outcome == "declined" ||
                outcome == "acknowledged") &&
                Voicemail.save(this, session, caller, agentAbout, agentAvatar, mail)
            if (outcome == "missed") {
                if (savedMail) {
                    Notifs.showVoicemail(this, caller, System.currentTimeMillis(), session)
                } else {
                    Notifs.showMissed(this, caller, callStartedAt, session)
                }
            }
            isAnswered = false
            CallService.callClosed(session)
        }
        pendingSpeech.clear()
        queuedBeforeAccept.clear()
        speaking.clear()
        if (closeScreen) finishAndRemoveTask()
    }

    // ----------------------------------------------------- call audio & voice

    /**
     * Opens this call's reader and audio session. A call with a screen and a call
     * without one run exactly the same [CallAudio] code.
     */
    private fun openAudio() {
        audio?.release()
        audio = CallAudio(
            this,
            session,
            caller,
            route,
            object : CallAudio.Listener {
                override fun onVoiceReady() {
                    if (state == State.ENDED) return
                    flushPendingSpeech()
                }

                override fun onLineDone(id: String) = onUtteranceDone(id)

                override fun onRouteChanged(route: String) {
                    this@IncomingCallActivity.route = route
                    updateControls()
                }

                override fun onNoVoice() = onNoVoiceAvailable()
            },
            voiceOverride = agentVoice
        ).also { it.open() }
    }

    /** No engine could be created: the call cannot be read out on this phone. */
    private fun onNoVoiceAvailable() {
        if (state == State.ENDED) return
        state = State.IDLE
        setStatus("No text-to-speech engine found on this device", alert = true)
        Errors.dialog(
            this,
            "No voice available",
            "Android has no text-to-speech engine installed, so the message cannot be read out. " +
                "Install one from Settings → Accessibility → Text-to-speech, then call again.",
            positive = "End call",
            onPositive = { hangUp() }
        )
    }

    /**
     * With Bluetooth or earphones connected the button opens a menu of every
     * route; with only phone audio it flips between earpiece and loudspeaker.
     */
    private fun chooseAudio() {
        val choices = AudioRoute.choices(this)
        if (choices.size <= 2) {
            route = if (route == AudioRoute.SPEAKER) AudioRoute.EARPIECE else AudioRoute.SPEAKER
            Prefs.setCallRoute(this, route)
            audio?.setRoute(route)
            updateControls()
            return
        }
        // A modal list, so the choice is the only thing on screen while it matters.
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        choices.forEach { choice ->
            val row = layoutInflater.inflate(R.layout.row_audio_route, list, false)
            row.findViewById<ImageView>(R.id.routeIcon).setImageResource(iconFor(choice.route))
            row.findViewById<TextView>(R.id.routeLabel).text = choice.label
            row.findViewById<ImageView>(R.id.routeCheck).visibility =
                if (choice.route == route) View.VISIBLE else View.INVISIBLE
            row.setOnClickListener {
                route = choice.route
                Prefs.setCallRoute(this, route)
                audio?.setRoute(route)
                updateControls()
                audioDialog?.dismiss()
            }
            list.addView(row)
        }
        audioDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Call audio")
            .setMessage("Where this call plays")
            .setView(list)
            .setNegativeButton("Cancel", null)
            .create()
        audioDialog?.show()
    }

    private fun iconFor(route: String): Int = when (route) {
        AudioRoute.SPEAKER -> R.drawable.ic_volume_up
        AudioRoute.BLUETOOTH, AudioRoute.WIRED -> R.drawable.ic_headset
        else -> R.drawable.ic_call
    }

    /** Loudspeaker shows its state directly: lit when on, neutral when off. */
    private fun updateControls() {
        val speakerOn = route == AudioRoute.SPEAKER
        speakerLabel.text = when (route) {
            AudioRoute.SPEAKER -> "Loudspeaker on"
            AudioRoute.BLUETOOTH -> "Bluetooth"
            AudioRoute.WIRED -> "Headphones"
            else -> "Loudspeaker off"
        }
        btnSpeaker.contentDescription = "Call audio: ${AudioRoute.label(this, route)}"
        btnSpeaker.setImageResource(
            when (route) {
                AudioRoute.SPEAKER -> R.drawable.ic_volume_up
                AudioRoute.EARPIECE -> R.drawable.ic_volume_down
                else -> R.drawable.ic_headset
            }
        )
        val background = if (speakerOn) {
            com.google.android.material.R.attr.colorPrimaryContainer
        } else {
            com.google.android.material.R.attr.colorSurfaceContainerHigh
        }
        val foreground = if (speakerOn) {
            com.google.android.material.R.attr.colorOnPrimaryContainer
        } else {
            com.google.android.material.R.attr.colorOnSurface
        }
        btnSpeaker.backgroundTintList =
            ColorStateList.valueOf(MaterialColors.getColor(btnSpeaker, background))
        btnSpeaker.imageTintList =
            ColorStateList.valueOf(MaterialColors.getColor(btnSpeaker, foreground))
    }

    /** Status text turns amber and grows a spinner while the call is reconnecting. */
    private fun setStatus(text: String, alert: Boolean = false) {
        statusText.text = text
        val color = if (alert) {
            ContextCompat.getColor(this, R.color.warning)
        } else {
            MaterialColors.getColor(statusText, com.google.android.material.R.attr.colorPrimary)
        }
        statusText.setTextColor(color)
        statusSpinner.visibility = if (alert) View.VISIBLE else View.GONE
    }

    private fun telecomCause(outcome: String): Int = when (outcome) {
        "missed" -> DisconnectCause.MISSED
        "declined" -> DisconnectCause.REJECTED
        "ended-by-agent" -> DisconnectCause.REMOTE
        "timed-out" -> DisconnectCause.CANCELED
        else -> DisconnectCause.LOCAL
    }

    private fun startTimer() {
        callTimer.text = elapsedLabel()
        main.removeCallbacks(timerTick)
        main.postDelayed(timerTick, 1000L)
    }

    private fun elapsedLabel(): String {
        val seconds = ((System.currentTimeMillis() - callStartedAt) / 1000L).coerceAtLeast(0)
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    }

    // ------------------------------------------- messages arriving mid-call

    private fun onAgentSpeech(text: String, msgId: String) {
        if (state == State.ENDED) return
        val body = text.trim()
        if (body.isEmpty()) return
        lastActivity = System.currentTimeMillis()
        if (state == State.RINGING) {
            queuedBeforeAccept.addLast(body to msgId)
            setStatus("New message — answer to hear it", alert = true)
            return
        }
        speakAgentLine(body, msgId)
    }

    private fun onConnection(conn: String) {
        connection = conn
        if (state == State.ENDED) return
        when (conn) {
            "reconnecting" -> setStatus("Reconnecting — the call stays up", alert = true)
            "connected" -> setStatus(
                when (state) {
                    State.SPEAKING -> "Playing message…"
                    State.IDLE -> "Message finished"
                    else -> "Incoming call"
                }
            )
        }
    }

    // -------------------------------------------------------------- snooze

    /**
     * Parks this message and rings again in ten minutes. Works while ringing and
     * mid-call: nothing is lost if the phone is not the right place to listen now.
     */
    private fun snoozeCall() {
        if (state == State.ENDED) return
        val body = voicemailBody()
        if (body.isBlank()) {
            setStatus("Nothing to repeat yet", alert = true)
            return
        }
        Voicemail.save(this, session, caller, agentAbout, agentAvatar, body)
        Snooze.schedule(
            this, caller, agentAbout, agentAvatar, body, session,
            source = agentSource, voice = agentVoice
        )
        android.widget.Toast
            .makeText(this, "Rings again in 10 minutes", android.widget.Toast.LENGTH_SHORT)
            .show()
        teardown("snoozed", closeScreen = true)
    }

    /** Another call arrived: it waits here and rings when this one ends. */
    private fun onCallWaiting(count: Int) {
        if (state == State.ENDED) return
        val label = if (count == 1) "Another call is waiting" else "$count calls are waiting"
        setStatus(label, alert = true)
        main.postDelayed({
            if (state == State.SPEAKING) setStatus("Playing message…")
            else if (state == State.IDLE) setStatus("Message finished · replay or end the call")
        }, 4000L)
    }

    // -------------------------------------------------------------------- tts

    /** True when the call's reader can speak right now. */
    private fun voiceReady(): Boolean = audio?.ready() == true

    private fun flushPendingSpeech() {
        if (!voiceReady()) return
        while (pendingSpeech.isNotEmpty()) {
            val (text, msgId, record) = pendingSpeech.removeFirst()
            enqueueUtterance(text, msgId, record)
        }
    }

    /** Speaks one agent line, recording it in the transcript as spoken. */
    private fun speakAgentLine(text: String, msgId: String) {
        if (state == State.ENDED) return
        val body = text.trim()
        if (body.isEmpty()) return
        lastAgentText = body
        lastActivity = System.currentTimeMillis()
        if (!voiceReady()) {
            pendingSpeech.addLast(Triple(body, msgId, true))
            statusText.text = "Preparing voice…"
            return
        }
        enqueueUtterance(body, msgId, record = true)
    }

    /**
     * Hands one line to the call's reader. The reader queues it (QUEUE_ADD) so two
     * quick messages are read in order, and answers back on the main thread.
     */
    private fun enqueueUtterance(text: String, msgId: String, record: Boolean) {
        if (state == State.ENDED) return
        val player = audio ?: return
        if (!player.ready()) return
        if (speaking.isEmpty()) {
            state = State.SPEAKING
            setStatus("Playing message…")
        }
        val utteranceId = "u${++speakSeq}"
        speaking.add(utteranceId)
        lastActivity = System.currentTimeMillis()
        player.speak(text, utteranceId, record, historyId = msgId)
    }

    private fun onUtteranceDone(id: String?) {
        if (id == null) return
        if (!speaking.remove(id)) return
        if (speaking.isEmpty()) onSpeechComplete()
    }

    private fun onSpeechComplete() {
        if (state == State.ENDED || state == State.RINGING) return
        state = State.IDLE
        setStatus("Message finished")
    }

    /** Everything the agent would have said, kept as voicemail for a missed call. */
    private fun voicemailBody(): String {
        val parts = LinkedHashSet<String>()
        if (initialText.isNotBlank()) parts.add(initialText)
        queuedBeforeAccept.forEach { (text, _) ->
            if (text.isNotBlank()) parts.add(text)
        }
        if (lastAgentText.isNotBlank()) parts.add(lastAgentText)
        return parts.joinToString("\n\n")
    }

    // ---------------------------------------------------------------- helpers

    /** One publisher for the whole app, so rate limits are handled in one place. */
    private fun publishEnvelope(body: String, forSession: String) =
        CallService.sendEnvelope(this, body, forSession)

    /**
     * The agent's own photo for this call, then the local default, then the monogram.
     * A remote URL that is slow, broken or not an image simply falls back.
     */
    private fun applyCallerPhoto() {
        showLocalPhoto()
        if (agentAvatar.isBlank()) return
        CallerImage.load(this, agentAvatar) { bitmap ->
            if (isFinishing || isDestroyed || bitmap == null) return@load
            avatarImage.setImageBitmap(bitmap)
            avatarImage.visibility = View.VISIBLE
            avatar.visibility = View.GONE
        }
    }

    private fun showLocalPhoto() {
        val uri = Prefs.avatarUri(this)?.let { runCatching { Uri.parse(it) }.getOrNull() }
        // Local fallback only: the agent's URL, when present, replaces it above.
        if (uri == null) {
            avatarImage.setImageDrawable(null)
            avatarImage.visibility = View.GONE
            avatar.visibility = View.VISIBLE
            return
        }
        try {
            avatarImage.setImageURI(uri)
        } catch (_: Exception) {
            avatarImage.setImageDrawable(null)
        }
        val hasPhoto = avatarImage.drawable != null
        avatarImage.visibility = if (hasPhoto) View.VISIBLE else View.GONE
        avatar.visibility = if (hasPhoto) View.GONE else View.VISIBLE
    }
}
