package dev.ntfyphone

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.telecom.DisconnectCause
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.imageview.ShapeableImageView
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID

/**
 * The call screen for one call, in both directions.
 *
 * Incoming: an agent's `call` rings as red Decline and green Answer. Outgoing:
 * "Call my AI" publishes `dial` and plays a ringback until the agent sends
 * `answer`, declines, or thirty seconds pass with no answer (then `missed` is
 * published and the call shows as unanswered).
 *
 * Once answered, the call is two-way. The microphone listens, the recogniser
 * reports when the speaker stops, the text goes to the agent as `talk`, the
 * microphone closes while the agent thinks, the agent's `speak` reply is read out
 * loud, and listening starts again. Mute closes the microphone; the Speaker
 * button chooses Phone, Speaker or Bluetooth.
 *
 * A call that is not answered is published as `missed` to ntfy, whether the dial
 * timed out or the incoming call rang out. Declining publishes `declined`.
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
        /** "in" (default) for an agent's call, "out" for the user calling the agent. */
        const val EXTRA_DIRECTION = "extra_direction"
        const val DIRECTION_IN = "in"
        const val DIRECTION_OUT = "out"

        /** The agent has this long to answer an outgoing call before it is missed. */
        private const val DIAL_TIMEOUT_MS = 30_000L
        /** An incoming call rings this long, then counts as missed. */
        private const val RING_TIMEOUT_MS = 45_000L
        /** A reply that takes longer than this gets a "still waiting" note. */
        private const val THINKING_HINT_MS = 45_000L
        /** After this many recogniser errors in a row the call stays one-way. */
        private const val MAX_VOICE_FAILURES = 5
        private const val IDLE_TIMEOUT_MS = 10 * 60_000L
        private const val IDLE_TICK_MS = 30_000L
        private const val DEFAULT_AGENT_NAME = "My AI"

        /**
         * PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, hidden from the public SDK.
         * Best effort: the black shade below does the same job where it is refused.
         */
        private const val PROXIMITY_SCREEN_OFF = 0x20
        private const val WAKE_LOCK_TAG = "ntfy-phone:proximity"

        @Volatile
        var isShowing: Boolean = false
            private set

        /** True once the call has been answered, so a ring-out is not "missed". */
        @Volatile
        var isAnswered: Boolean = false
            private set

        @Volatile
        private var active: IncomingCallActivity? = null

        /** Rings as an incoming call from the agent. */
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
                putExtra(EXTRA_DIRECTION, DIRECTION_IN)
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

        /** The user calls the agent: opens the calling screen, which publishes `dial`. */
        fun launchOutgoing(c: Context) {
            isAnswered = false
            val i = Intent(c, IncomingCallActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
                putExtra(EXTRA_DIRECTION, DIRECTION_OUT)
                putExtra(EXTRA_TITLE, DEFAULT_AGENT_NAME)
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

        /** Agent `answer`: accepts the user's outgoing call; its text is a greeting. */
        fun deliverAnswer(
            c: Context,
            session: String,
            text: String,
            msgId: String,
            name: String = "",
            avatar: String = ""
        ): Boolean {
            val act = active ?: return false
            act.main.post { act.onAnswerReceived(session, text, msgId, name, avatar) }
            return true
        }

        /** Agent `declined` or `busy` for the user's outgoing call. */
        fun deliverOutcome(c: Context, session: String, outcome: String): Boolean {
            val act = active ?: return false
            act.main.post { act.onRemoteOutcome(session, outcome) }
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

    /**
     * RINGING and CALLING are before an answer; LISTENING, THINKING and SPEAKING
     * are the three turns of an answered two-way call.
     */
    private enum class State { RINGING, CALLING, LISTENING, THINKING, SPEAKING, ENDED }

    private lateinit var avatar: TextView
    private lateinit var avatarImage: ShapeableImageView
    private lateinit var avatarCard: View
    private lateinit var callerName: TextView
    private lateinit var callClock: TextView
    private lateinit var callState: TextView
    private lateinit var pulseRing1: View
    private lateinit var pulseRing2: View
    private lateinit var answerRow: View
    private lateinit var inCallRow: View
    private lateinit var btnAccept: FloatingActionButton
    private lateinit var btnDecline: FloatingActionButton
    private lateinit var btnHangup: FloatingActionButton
    private lateinit var btnSpeaker: FloatingActionButton
    private lateinit var btnMute: FloatingActionButton
    private lateinit var speakerLabel: TextView
    private lateinit var muteLabel: TextView
    private lateinit var hangupLabel: TextView
    private lateinit var proximityShade: View

    private val main = Handler(Looper.getMainLooper())
    private var state = State.ENDED
    private var directionOut = false
    private var closed = false

    private var session: String = ""
    private var caller: String = "My AI"
    private var initialText: String = ""
    private var initialMsgId: String = ""
    private var agentAbout: String = ""
    private var agentAvatar: String = ""
    private var agentSource: String = ""
    private var agentVoice: String = ""
    private var eventId: String = ""
    private var lastAgentText: String = ""
    private var answered = false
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

    // Two-way voice: microphone, permission and mute.
    private var voice: VoiceInput? = null
    private var micMuted = false
    private var micDenied = false
    private var permRequesting = false
    private var voiceFailures = 0
    private var voiceUnavailable = false

    // Avatar halo: one animator drives both rings, at a pace set by the call state.
    private var pulse: ValueAnimator? = null
    private var pulseDuration = 0L

    // Ear detection: the display goes dark while the phone is held up to your ear.
    private var sensorManager: SensorManager? = null
    private var proximityLock: PowerManager.WakeLock? = null
    private var savedBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    private var phoneAtEar = false

    private val micPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        permRequesting = false
        micDenied = !granted
        Log.i("NtfyPhone", "microphone permission granted=$granted")
        if (granted && answered && state == State.LISTENING && !micMuted) {
            beginListening()
        } else {
            updateStateLabel()
        }
    }

    private val timerTick = object : Runnable {
        override fun run() {
            if (state == State.ENDED) return
            if (answered) callClock.text = elapsedLabel()
            main.postDelayed(this, 1000L)
        }
    }

    private val ringTimeout = Runnable {
        if (state == State.RINGING && !closed) {
            Log.i("NtfyPhone", "incoming call rang out session=$session")
            publishEnvelope(Protocol.missedJson(session, caller), session)
            closed = true
            teardown("missed", closeScreen = true)
        }
    }

    private val dialTimeout = Runnable {
        if (state == State.CALLING && !closed) {
            Log.i("NtfyPhone", "outgoing call not answered session=$session")
            publishEnvelope(Protocol.missedJson(session, caller), session)
            closed = true
            Ringback.stop()
            callClock.text = "No answer"
            showState("Unanswered")
            updatePulse()
            main.postDelayed({ teardown("unanswered", closeScreen = true) }, 1300L)
        }
    }

    private val idleCheck = object : Runnable {
        override fun run() {
            if (state == State.ENDED) return
            if (System.currentTimeMillis() - lastActivity >= IDLE_TIMEOUT_MS) {
                Log.i("NtfyPhone", "call idle for 10 minutes session=$session")
                publishEnvelope(Protocol.hangupJson(session), session)
                teardown("timed-out", closeScreen = true)
                return
            }
            main.postDelayed(this, IDLE_TICK_MS)
        }
    }

    private val thinkingHint = Runnable {
        if (state == State.THINKING && answered && !closed) {
            showState("Still waiting for your AI…")
        }
    }

    private val restartListening = Runnable {
        if (answered && state == State.LISTENING && !micMuted && !closed && !permRequesting) {
            voice?.start()
        }
    }

    private val voiceListener = object : VoiceInput.Listener {
        override fun onReady() {
            voiceFailures = 0
            if (state == State.LISTENING && !micMuted) showState("Listening…")
        }

        override fun onSpeechDetected() {
            voiceFailures = 0
            if (state == State.LISTENING && !micMuted) showState("Hearing you…")
        }

        override fun onHeard(text: String) {
            if (state != State.LISTENING || micMuted || closed) return
            voiceFailures = 0
            onUserSpoke(text)
        }

        override fun onSilence() {
            if (state == State.LISTENING && !micMuted && !closed) restartSoon(300L)
        }

        override fun onError(fatal: Boolean) {
            if (state != State.LISTENING || micMuted || closed) return
            if (fatal) {
                micDenied = true
                updateStateLabel()
                return
            }
            voiceFailures++
            if (voiceFailures >= MAX_VOICE_FAILURES) {
                // The recogniser keeps failing: stop retrying and stay one-way.
                voiceUnavailable = true
                Log.i("NtfyPhone", "speech recognition unavailable after $voiceFailures tries")
                updateStateLabel()
            } else {
                restartSoon(500L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showOverLockScreen()
        enableEdgeToEdge()
        setContentView(R.layout.activity_incoming_call)

        avatar = findViewById(R.id.avatar)
        avatarImage = findViewById(R.id.avatarImage)
        avatarCard = findViewById(R.id.avatarCard)
        callerName = findViewById(R.id.callerName)
        callClock = findViewById(R.id.callClock)
        callState = findViewById(R.id.callState)
        pulseRing1 = findViewById(R.id.pulseRing1)
        pulseRing2 = findViewById(R.id.pulseRing2)
        answerRow = findViewById(R.id.answerRow)
        inCallRow = findViewById(R.id.inCallRow)
        btnAccept = findViewById(R.id.btnAccept)
        btnDecline = findViewById(R.id.btnDecline)
        btnHangup = findViewById(R.id.btnHangup)
        btnSpeaker = findViewById(R.id.btnSpeaker)
        btnMute = findViewById(R.id.btnMute)
        speakerLabel = findViewById(R.id.speakerLabel)
        muteLabel = findViewById(R.id.muteLabel)
        hangupLabel = findViewById(R.id.hangupLabel)
        proximityShade = findViewById(R.id.proximityShade)

        Insets.apply(findViewById(R.id.root), cutout = true)

        directionOut = intent.getStringExtra(EXTRA_DIRECTION) == DIRECTION_OUT
        caller = intent.getStringExtra(EXTRA_TITLE).orEmpty().trim()
            .ifBlank { if (directionOut) DEFAULT_AGENT_NAME else "Unknown caller" }
        initialText = intent.getStringExtra(EXTRA_TEXT).orEmpty().trim()
        initialMsgId = intent.getStringExtra(EXTRA_MSG_ID).orEmpty()
        agentAbout = intent.getStringExtra(EXTRA_ABOUT).orEmpty().trim()
        agentAvatar = intent.getStringExtra(EXTRA_AVATAR).orEmpty().trim()
        agentSource = intent.getStringExtra(EXTRA_SOURCE).orEmpty().trim()
        agentVoice = intent.getStringExtra(EXTRA_VOICE).orEmpty().trim()
        session = intent.getStringExtra(EXTRA_SESSION).orEmpty().trim()
            .ifBlank {
                if (directionOut) "call-" + UUID.randomUUID().toString().replace("-", "").take(12)
                else "local-" + UUID.randomUUID()
            }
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
        Log.i(
            "NtfyPhone",
            "onCreate call session=$session caller=$caller direction=" +
                (if (directionOut) "out" else "in") + " resume=$resume"
        )

        callStartedAt = System.currentTimeMillis()
        if (resume) {
            // Keep the call timer running from where the answered call began.
            callStartedAt = CallService.callStartedAt().takeIf { it > 0L } ?: callStartedAt
        }
        lastActivity = System.currentTimeMillis()

        // Messages that arrived with an incoming call wait for you to answer.
        if (!directionOut) {
            CallService.takeHeldSpeaks().forEach { (text, msgId) ->
                queuedBeforeAccept.addLast(text to msgId)
            }
        }

        callerName.text = caller
        avatar.text = caller.trim().take(1).uppercase(Locale.getDefault())
        applyCallerPhoto()

        btnAccept.setOnClickListener { bouncer(btnAccept); accept() }
        btnDecline.setOnClickListener { bouncer(btnDecline); decline() }
        btnHangup.setOnClickListener { bouncer(btnHangup); hangUp() }
        btnSpeaker.setOnClickListener { bouncer(btnSpeaker); chooseAudio() }
        btnMute.setOnClickListener { bouncer(btnMute); toggleMute() }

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
        updateSpeaker()
        updateMute()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (state == State.RINGING) decline() else hangUp()
            }
        })

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        startProximity()

        when {
            resume -> resumedInCall()
            directionOut -> startOutgoing()
            else -> startIncoming()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Brought back from the ongoing call notification: nothing to restart.
    }

    override fun onDestroy() {
        if (active === this) active = null
        isShowing = false
        stopProximity()
        stopPulse()
        if (state != State.ENDED) {
            if (answered) {
                // The screen is going away but the call is not over: it moves into
                // the foreground service and keeps going, like a real call app.
                handOffToService()
            } else {
                if (!closed) {
                    // Closed before an answer: decline while ringing, missed while dialling.
                    if (state == State.RINGING) {
                        publishEnvelope(Protocol.declinedJson(session), session)
                    } else {
                        publishEnvelope(Protocol.missedJson(session, caller), session)
                    }
                }
                teardown(if (state == State.RINGING) "declined" else "unanswered", closeScreen = false)
            }
        }
        super.onDestroy()
    }

    /**
     * Closing the app no longer ends an answered call. Voice, audio route, the
     * Telecom call and the Now Bar card all continue in CallService, which runs as a
     * foreground phone call, so new agent lines are still read out loud. The
     * microphone closes with the screen: talking needs the call screen open.
     */
    private fun handOffToService() {
        Log.i("NtfyPhone", "handOff session=$session state=$state")
        main.removeCallbacksAndMessages(null)
        pendingSpeech.clear()
        queuedBeforeAccept.clear()
        speaking.clear()
        main.removeCallbacks(restartListening)
        releaseVoice()
        stopPulse()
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
        val inCall = answered &&
            (state == State.LISTENING || state == State.THINKING || state == State.SPEAKING)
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

    /** Incoming call from the agent: ring until Answer, Decline or the ring-out. */
    private fun startIncoming() {
        state = State.RINGING
        answerRow.visibility = View.VISIBLE
        inCallRow.visibility = View.GONE
        answerRow.alpha = 0f
        answerRow.translationY = 0f
        btnAccept.scaleX = 1f
        btnAccept.scaleY = 1f
        btnDecline.scaleX = 1f
        btnDecline.scaleY = 1f
        callClock.text = "Incoming call"
        val about = agentAbout.ifBlank { Prefs.callAbout(this) }.ifBlank { "Calling you on ntfy" }
        showState(about)
        if (!RingController.isRinging) RingController.start(this, caller)
        main.postDelayed(ringTimeout, RING_TIMEOUT_MS)
        animateRowIn(answerRow)
        updatePulse()
    }

    /** The user calls the agent: ringback, `dial`, and a thirty second wait. */
    private fun startOutgoing() {
        state = State.CALLING
        answerRow.visibility = View.GONE
        inCallRow.visibility = View.VISIBLE
        hangupLabel.text = "End call"
        callClock.text = "Calling…"
        showState("Ringing your AI")
        Ringback.start(this)
        animateRowIn(inCallRow)
        main.postDelayed(dialTimeout, DIAL_TIMEOUT_MS)
        publishEnvelope(Protocol.dialJson(session, Prefs.name(this)), session)
        updatePulse()
        Log.i("NtfyPhone", "dial session=$session")
    }

    /** Agent `answer` arrived: the outgoing call is now live. */
    private fun onAnswerReceived(
        answerSession: String,
        greeting: String,
        msgId: String,
        name: String,
        avatarUrl: String
    ) {
        if (closed || state == State.ENDED) return
        if (answerSession.isNotBlank() && answerSession != session) return
        if (!directionOut) return
        if (state != State.CALLING) {
            // A second answer on a live call: its text is just another line.
            if (greeting.isNotBlank()) onAgentSpeech(greeting, msgId)
            return
        }
        main.removeCallbacks(dialTimeout)
        Ringback.stop()
        if (name.isNotBlank()) {
            caller = name.trim()
            callerName.text = caller
            avatar.text = caller.take(1).uppercase(Locale.getDefault())
            History.startCall(this, session, caller)
        }
        if (avatarUrl.isNotBlank()) {
            agentAvatar = avatarUrl.trim()
            applyCallerPhoto()
        }
        Log.i("NtfyPhone", "answered session=$session caller=$caller")
        NtfyConnectionService.answered()
        CallService.callAnswered(this, caller, session)
        markAnswered()
        startActiveConversation(greeting.trim(), msgId)
    }

    /** Incoming call answered: acknowledge, then start the two-way conversation. */
    private fun accept() {
        Log.i("NtfyPhone", "accept() state=$state session=$session")
        if (state != State.RINGING || closed) return

        main.removeCallbacks(ringTimeout)
        RingController.stop(this)
        Notifs.cancelCall(this)
        NtfyConnectionService.answered()
        CallService.callAnswered(this, caller, session)
        // Answering is an acknowledgement: tell the sender, stop any repeat.
        Ack.acknowledge(this, eventId, session)
        markAnswered()
        startActiveConversation(initialText, initialMsgId)
    }

    /** Common UI and service state once a call is live, in either direction. */
    private fun markAnswered() {
        answered = true
        isAnswered = true
        state = State.LISTENING
        answerRow.visibility = View.GONE
        inCallRow.visibility = View.VISIBLE
        hangupLabel.text = "End call"
        btnAccept.scaleX = 1f
        btnAccept.scaleY = 1f
        btnDecline.scaleX = 1f
        btnDecline.scaleY = 1f
        btnHangup.scaleX = 1f
        btnHangup.scaleY = 1f
        callStartedAt = System.currentTimeMillis()
        lastActivity = callStartedAt
        startTimer()
        openAudio()
        animateRowIn(inCallRow)
        updateMute()
        // A small pop of the avatar marks the moment the line opens.
        avatarCard.animate().cancel()
        avatarCard.animate().scaleX(1.07f).scaleY(1.07f).setDuration(130)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction {
                avatarCard.animate().scaleX(1f).scaleY(1f).setDuration(260)
                    .setInterpolator(OvershootInterpolator(1.6f)).start()
            }.start()
    }

    /**
     * Starts listening, speaking or thinking after an answer. The first agent
     * line (the call text or the `answer` greeting) is read out first; listening
     * begins as soon as the voice queue is empty.
     */
    private fun startActiveConversation(greeting: String, greetingMsgId: String) {
        if (greeting.isNotBlank()) speakAgentLine(greeting, greetingMsgId)
        while (queuedBeforeAccept.isNotEmpty()) {
            val (text, msgId) = queuedBeforeAccept.removeFirst()
            speakAgentLine(text, msgId)
        }
        updateStateLabel()
        if (pendingSpeech.isEmpty() && speaking.isEmpty()) {
            beginListening()
        }
        applyScreenOffForEar()
        main.postDelayed(idleCheck, IDLE_TICK_MS)
    }

    /**
     * Came back from the Now Bar card for a call that never stopped: show the
     * in-call screen, take the reader back and start listening again.
     */
    private fun resumedInCall() {
        answered = true
        isAnswered = true
        state = State.LISTENING
        answerRow.visibility = View.GONE
        inCallRow.visibility = View.VISIBLE
        hangupLabel.text = "End call"
        callerName.text = caller
        avatar.text = caller.take(1).uppercase(Locale.getDefault())
        applyCallerPhoto()
        startTimer()
        openAudio()
        updateMute()
        CallService.callAnswered(this, caller, session)
        updateStateLabel()
        beginListening()
        main.postDelayed(idleCheck, IDLE_TICK_MS)
    }

    private fun decline() {
        Log.i("NtfyPhone", "decline() state=$state session=$session")
        if (state == State.ENDED || closed) return
        if (state == State.CALLING) {
            hangUp()
            return
        }
        if (state != State.RINGING) return
        closed = true
        // A decline is a decision: never ring this notification again.
        Repeats.cancel(this, eventId)
        publishEnvelope(Protocol.declinedJson(session), session)
        teardown("declined", closeScreen = true)
    }

    private fun hangUp() {
        Log.i("NtfyPhone", "hangUp() session=$session state=$state")
        if (state == State.ENDED || closed) return
        closed = true
        publishEnvelope(Protocol.hangupJson(session), session)
        teardown("ended-by-user", closeScreen = true)
    }

    private fun onAgentHangup() {
        if (state == State.ENDED) return
        Log.i("NtfyPhone", "agent hangup session=$session")
        closed = true
        teardown("ended-by-agent", closeScreen = true)
    }

    /** Agent `declined` or `busy`: an outgoing call that will not be answered. */
    private fun onRemoteOutcome(outcomeSession: String, outcome: String) {
        if (closed || state == State.ENDED) return
        if (outcomeSession.isNotBlank() && outcomeSession != session) return
        if (state != State.CALLING) return
        Log.i("NtfyPhone", "remote outcome=$outcome session=$session")
        main.removeCallbacks(dialTimeout)
        Ringback.stop()
        closed = true
        when (outcome) {
            "busy" -> {
                callClock.text = "Busy"
                showState("Your AI is on another call")
            }
            "declined" -> {
                callClock.text = "Declined"
                showState("Call declined")
            }
            else -> {
                callClock.text = "Call ended"
                showState("")
            }
        }
        updatePulse()
        main.postDelayed({ teardown(outcome, closeScreen = true) }, 1000L)
    }

    /** Stops audio, closes the screen and writes the outcome for this session. */
    private fun teardown(outcome: String, closeScreen: Boolean) {
        Log.i("NtfyPhone", "teardown($outcome) close=$closeScreen state=$state")
        if (state != State.ENDED) {
            state = State.ENDED
            closed = true
            main.removeCallbacksAndMessages(null)
            RingController.stop(this)
            Ringback.stop()
            stopPulse()
            Notifs.cancelCall(this)
            audioDialog?.dismiss()
            audioDialog = null
            main.removeCallbacks(restartListening)
            releaseVoice()
            applyScreenOffForEar()
            // One release for the reader and the whole audio session.
            audio?.release()
            audio = null
            NtfyConnectionService.ended(telecomCause(outcome))
            // The call is over: leave foreground phone-call mode and drop the card.
            // The session lets the service tell this ended call apart from a new one.
            CallService.callEnded(this, session, outcome)
            History.endCall(this, session, outcome)
            // An unanswered incoming call keeps the agent's message as voicemail.
            if (!directionOut) {
                val mail = voicemailBody()
                val savedMail = (outcome == "missed" || outcome == "declined") &&
                    Voicemail.save(this, session, caller, agentAbout, agentAvatar, mail)
                if (outcome == "missed") {
                    if (savedMail) {
                        Notifs.showVoicemail(this, caller, System.currentTimeMillis(), session)
                    } else {
                        Notifs.showMissed(this, caller, callStartedAt, session)
                    }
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
                    if (state == State.LISTENING && speaking.isEmpty()) beginListening()
                }

                override fun onLineDone(id: String) = onUtteranceDone(id)

                override fun onRouteChanged(route: String) {
                    this@IncomingCallActivity.route = route
                    updateSpeaker()
                }

                override fun onNoVoice() = onNoVoiceAvailable()
            },
            voiceOverride = agentVoice
        ).also { it.open() }
    }

    /** No engine could be created: the call cannot be read out on this phone. */
    private fun onNoVoiceAvailable() {
        if (state == State.ENDED) return
        showState("No text-to-speech engine found on this device", alert = true)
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
     * Speaker: shows every route this phone has, so a call moves between the
     * phone earpiece, the loudspeaker and Bluetooth (and earphones if plugged in).
     */
    private fun chooseAudio() {
        audioDialog?.dismiss()
        val choices = AudioRoute.choices(this)
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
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
                updateSpeaker()
                bouncer(btnSpeaker)
                audioDialog?.dismiss()
                Log.i("NtfyPhone", "route=$route")
            }
            list.addView(row)
        }
        audioDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Call audio")
            .setView(list)
            .setNegativeButton("Cancel", null)
            .create()
        audioDialog?.show()
    }

    private fun iconFor(routeName: String): Int = when (routeName) {
        AudioRoute.SPEAKER -> R.drawable.ic_volume_up
        AudioRoute.BLUETOOTH -> R.drawable.ic_bluetooth
        AudioRoute.WIRED -> R.drawable.ic_headset
        else -> R.drawable.ic_call
    }

    /** The Speaker button names the current output and lights up on loudspeaker. */
    private fun updateSpeaker() {
        speakerLabel.text = when (route) {
            AudioRoute.SPEAKER -> "Speaker"
            AudioRoute.BLUETOOTH -> "Bluetooth"
            AudioRoute.WIRED -> "Earphones"
            else -> "Phone"
        }
        btnSpeaker.contentDescription = "Call audio: ${AudioRoute.label(this, route)}"
        btnSpeaker.setImageResource(
            when (route) {
                AudioRoute.SPEAKER -> R.drawable.ic_volume_up
                AudioRoute.BLUETOOTH -> R.drawable.ic_bluetooth
                AudioRoute.WIRED -> R.drawable.ic_headset
                else -> R.drawable.ic_volume_down
            }
        )
        val speakerOn = route == AudioRoute.SPEAKER
        btnSpeaker.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (speakerOn) R.color.accent else R.color.call_glass
            )
        )
        btnSpeaker.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (speakerOn) R.color.on_accent else R.color.on_call_button
            )
        )
    }

    /** Mute closes the microphone: the agent hears nothing while it is on. */
    private fun toggleMute() {
        if (state == State.ENDED || closed) return
        micMuted = !micMuted
        Log.i("NtfyPhone", "mute=$micMuted session=$session")
        updateMute()
        if (state == State.LISTENING) {
            if (micMuted) {
                main.removeCallbacks(restartListening)
                voice?.cancel()
                updateStateLabel()
            } else {
                micDenied = false
                voiceUnavailable = false
                voiceFailures = 0
                beginListening()
            }
        } else {
            updateStateLabel()
        }
    }

    private fun updateMute() {
        btnMute.setImageResource(if (micMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
        muteLabel.text = if (micMuted) "Muted" else "Mute"
        btnMute.contentDescription = if (micMuted) "Unmute microphone" else "Mute microphone"
        btnMute.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (micMuted) R.color.on_call_button else R.color.call_glass
            )
        )
        btnMute.imageTintList = ColorStateList.valueOf(
            ContextCompat.getColor(
                this,
                if (micMuted) R.color.bg else R.color.on_call_button
            )
        )
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Opens the microphone for one utterance. Listening only runs while the call
     * is in its LISTENING turn: never while the agent's reply is read out, and
     * never while the microphone is muted.
     */
    private fun beginListening() {
        if (state != State.LISTENING || !answered || closed) return
        if (micMuted || micDenied || voiceUnavailable) {
            updateStateLabel()
            return
        }
        if (!VoiceInput.isAvailable(this)) {
            updateStateLabel()
            return
        }
        if (!hasMicPermission()) {
            if (!permRequesting) {
                permRequesting = true
                updateStateLabel()
                try {
                    micPermission.launch(Manifest.permission.RECORD_AUDIO)
                } catch (_: Exception) {
                    permRequesting = false
                    micDenied = true
                    updateStateLabel()
                }
            } else {
                updateStateLabel()
            }
            return
        }
        updateStateLabel()
        if (voice == null) voice = VoiceInput(this, voiceListener)
        voice?.start()
    }

    private fun restartSoon(delay: Long) {
        main.removeCallbacks(restartListening)
        main.postDelayed(restartListening, delay)
    }

    private fun releaseVoice() {
        restartSoon(0L)
        main.removeCallbacks(restartListening)
        voice?.release()
        voice = null
    }

    /** The speaker stopped: send the transcript to the agent as `talk`, then wait. */
    private fun onUserSpoke(text: String) {
        val body = text.trim()
        if (body.isEmpty()) return
        main.removeCallbacks(restartListening)
        main.removeCallbacks(thinkingHint)
        voice?.cancel()
        lastActivity = System.currentTimeMillis()
        val lineId = "u-" + UUID.randomUUID().toString().take(8)
        History.addUserLine(this, session, body, lineId)
        publishEnvelope(Protocol.talkJson(session, body, lineId), session)
        state = State.THINKING
        updateStateLabel()
        Log.i("NtfyPhone", "talk sent session=$session chars=${body.length}")
        main.postDelayed(thinkingHint, THINKING_HINT_MS)
    }

    /** A refresh of the small state line and the avatar halo for the current state. */
    private fun updateStateLabel() {
        if (state == State.ENDED) {
            updatePulse()
            return
        }
        if (answered) {
            val label = when {
                micMuted -> "Muted"
                state == State.THINKING -> "Thinking…"
                state == State.SPEAKING -> "Speaking…"
                micDenied -> "Microphone is off — allow it in Settings to talk"
                !VoiceInput.isAvailable(this) -> "Voice replies are not available on this phone"
                voiceUnavailable -> "Speech recognition is not available right now"
                permRequesting -> "Allow the microphone to talk…"
                else -> "Listening…"
            }
            showState(label)
        }
        updatePulse()
    }

    private fun showState(text: String, alert: Boolean = false) {
        callState.text = text
        callState.setTextColor(
            ContextCompat.getColor(this, if (alert) R.color.warning else R.color.call_label)
        )
        callState.alpha = 1f
    }

    private fun telecomCause(outcome: String): Int = when (outcome) {
        "missed", "unanswered" -> DisconnectCause.MISSED
        "declined" -> DisconnectCause.REJECTED
        "busy" -> DisconnectCause.BUSY
        "ended-by-agent" -> DisconnectCause.REMOTE
        "timed-out" -> DisconnectCause.CANCELED
        else -> DisconnectCause.LOCAL
    }

    private fun startTimer() {
        callClock.text = elapsedLabel()
        main.removeCallbacks(timerTick)
        main.postDelayed(timerTick, 1000L)
    }

    private fun elapsedLabel(): String {
        val seconds = ((System.currentTimeMillis() - callStartedAt) / 1000L).coerceAtLeast(0)
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
    }

    // ------------------------------------------- messages arriving mid-call

    private fun onAgentSpeech(text: String, msgId: String) {
        if (state == State.ENDED || closed) return
        val body = text.trim()
        if (body.isEmpty()) return
        lastActivity = System.currentTimeMillis()
        if (state == State.RINGING) {
            queuedBeforeAccept.addLast(body to msgId)
            showState("New message — answer to hear it", alert = true)
            return
        }
        if (state == State.CALLING) {
            // An agent can answer with a spoken line and no `answer` envelope.
            onAnswerReceived(session, body, msgId, "", "")
            return
        }
        // The agent's reply is here: close the microphone before reading it out.
        main.removeCallbacks(thinkingHint)
        main.removeCallbacks(restartListening)
        voice?.cancel()
        speakAgentLine(body, msgId)
    }

    private fun onConnection(conn: String) {
        if (state == State.ENDED) return
        when (conn) {
            "reconnecting" -> showState("Reconnecting — the call stays up", alert = true)
            "connected" -> when (state) {
                State.RINGING, State.CALLING -> Unit
                else -> updateStateLabel()
            }
        }
    }

    /** Another call arrived: it waits here and rings when this one ends. */
    private fun onCallWaiting(count: Int) {
        if (state == State.ENDED) return
        val label = if (count == 1) "Another call is waiting" else "$count calls are waiting"
        showState(label, alert = true)
        main.postDelayed({
            if (state != State.ENDED && answered) updateStateLabel()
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
            if (answered) showState("Preparing voice…")
            return
        }
        enqueueUtterance(body, msgId, record = true)
    }

    /**
     * Hands one line to the call's reader. The reader queues it (QUEUE_ADD) so two
     * quick messages are read in order, and answers back on the main thread. The
     * microphone stays closed until the whole queue has been read.
     */
    private fun enqueueUtterance(text: String, msgId: String, record: Boolean) {
        if (state == State.ENDED) return
        val player = audio ?: return
        if (!player.ready()) return
        main.removeCallbacks(restartListening)
        voice?.cancel()
        if (speaking.isEmpty()) {
            state = State.SPEAKING
            updateStateLabel()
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

    /** The reply has been read out: listen again unless muted. */
    private fun onSpeechComplete() {
        if (state == State.ENDED || state == State.RINGING || state == State.CALLING) return
        main.removeCallbacks(thinkingHint)
        state = State.LISTENING
        lastActivity = System.currentTimeMillis()
        // A new turn is a fresh chance for the recogniser too.
        voiceUnavailable = false
        voiceFailures = 0
        updateStateLabel()
        beginListening()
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

    // ------------------------------------------------------------- animation

    /** Two halo rings behind the avatar; faster while ringing, calm while listening. */
    private fun updatePulse() {
        val duration = when (state) {
            State.RINGING -> 1500L
            State.CALLING -> 1200L
            State.SPEAKING -> 850L
            State.THINKING -> 1800L
            State.LISTENING -> 2600L
            State.ENDED -> 0L
        }
        if (duration == 0L) {
            stopPulse()
            return
        }
        if (pulse != null && pulseDuration == duration && pulse?.isRunning == true) return
        pulse?.cancel()
        pulseDuration = duration
        val strong = state == State.RINGING || state == State.CALLING
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                applyRing(pulseRing1, p, strong)
                applyRing(pulseRing2, (p + 0.5f) % 1f, strong)
            }
        }
        pulse = anim
        anim.start()
    }

    private fun applyRing(view: View, phase: Float, strong: Boolean) {
        val startScale = 0.96f
        val maxScale = if (strong) 1.55f else 1.38f
        val s = startScale + (maxScale - startScale) * phase
        view.scaleX = s
        view.scaleY = s
        view.alpha = (1f - phase) * if (strong) 0.55f else 0.34f
    }

    private fun stopPulse() {
        pulse?.cancel()
        pulse = null
        pulseDuration = 0L
        if (::pulseRing1.isInitialized) {
            pulseRing1.alpha = 0f
            pulseRing2.alpha = 0f
        }
    }

    /** Controls rise into place when a row appears. */
    private fun animateRowIn(row: View) {
        row.animate().cancel()
        row.alpha = 0f
        row.translationY = dp(26).toFloat()
        row.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(320L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    /** Every button answers a tap with a short squeeze and an overshoot back. */
    private fun bouncer(v: View) {
        v.animate().cancel()
        v.animate().scaleX(0.86f).scaleY(0.86f).setDuration(70L)
            .withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(240L)
                    .setInterpolator(OvershootInterpolator(2.2f)).start()
            }.start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
