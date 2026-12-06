package dev.ntfyphone

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.telecom.DisconnectCause
import android.util.Log
import java.util.ArrayDeque

/**
 * An answered call with no screen.
 *
 * While the call screen is open it owns the reader and the audio. If the screen
 * goes away (the app is closed, the task is removed) the call is not over: the same
 * reader ([CallAudio]) and audio session keep going here, in the listening
 * foreground service, so the agent keeps being read out and the call can still be
 * ended from the Now Bar.
 */
object CallBackground {

    private const val TAG = "CallBackground"
    private const val IDLE_TIMEOUT_MS = 10 * 60_000L
    private const val IDLE_TICK_MS = 30_000L

    private val main = Handler(Looper.getMainLooper())

    /** True while a call is running here instead of on the call screen. */
    @Volatile
    var active: Boolean = false
        private set

    @Volatile
    var session: String = ""
        private set

    @Volatile
    var caller: String = ""
        private set

    /** When the answered call began, so the timer survives the screen going away. */
    @Volatile
    var startedAt: Long = 0L
        private set

    private var app: Context? = null
    private var audio: CallAudio? = null
    private var lastActivity = 0L
    private var speakSeq = 0
    /** Lines waiting for the reader, each with the message id it came from. */
    private val pending = ArrayDeque<Pair<String, String>>()

    private val idleCheck = object : Runnable {
        override fun run() {
            if (!active) return
            if (System.currentTimeMillis() - lastActivity >= IDLE_TIMEOUT_MS) {
                Log.i(TAG, "call idle for 10 minutes, ending $session")
                end("timed-out")
                return
            }
            main.postDelayed(this, IDLE_TICK_MS)
        }
    }

    /** Takes over an answered call whose screen is being closed. */
    fun start(
        c: Context,
        session: String,
        caller: String,
        since: Long = 0L,
        voice: String = ""
    ) {
        val ctx = c.applicationContext
        if (active && this.session == session) return
        if (active) stop()

        app = ctx
        this.session = session
        this.caller = caller.ifBlank { "Ntfy call" }
        startedAt = since.takeIf { it > 0L } ?: System.currentTimeMillis()
        lastActivity = startedAt
        active = true
        audio = CallAudio(
            ctx,
            session,
            this.caller,
            Prefs.callRoute(ctx),
            object : CallAudio.Listener {
                override fun onVoiceReady() = flush()

                override fun onLineDone(id: String) = Unit
            },
            voiceOverride = voice
        ).also { it.open() }

        main.removeCallbacks(idleCheck)
        main.postDelayed(idleCheck, IDLE_TICK_MS)
        Log.i(TAG, "call continues without a screen session=$session")
    }

    /** The call screen is back: it becomes the reader again. */
    fun takeOverForUi(): Boolean {
        if (!active) return false
        Log.i(TAG, "call screen took the call back session=$session")
        stop()
        return true
    }

    /** One agent line to read out. */
    fun speak(c: Context, text: String, msgId: String) {
        if (!active) return
        val body = text.trim()
        if (body.isEmpty()) return
        lastActivity = System.currentTimeMillis()
        val player = audio
        if (player != null && player.ready()) {
            player.speak(body, "b${++speakSeq}", historyId = msgId)
        } else {
            pending.addLast(body to msgId)
        }
    }

    /**
     * Ends the call here, with the same bookkeeping the call screen does.
     * [quiet] is used while the service itself is being torn down: the call is closed
     * but no new service start is requested.
     */
    fun end(outcome: String, quiet: Boolean = false) {
        if (!active) return
        val ctx = app
        val ended = session
        active = false
        main.removeCallbacksAndMessages(null)
        audio?.release()
        audio = null
        pending.clear()
        if (ctx != null) {
            if (outcome == "ended-by-user" || outcome == "timed-out") {
                CallService.sendEnvelope(ctx, Protocol.hangupJson(ended), ended)
            }
            History.endCall(ctx, ended, outcome)
            NtfyConnectionService.ended(causeFor(outcome))
            Notifs.cancelCall(ctx)
            if (!quiet) CallService.sessionOver(ctx, ended, outcome)
        }
        session = ""
        caller = ""
        startedAt = 0L
        lastActivity = 0L
        Log.i(TAG, "background call $ended ended: $outcome")
    }

    private fun causeFor(outcome: String): Int = when (outcome) {
        "ended-by-agent" -> DisconnectCause.REMOTE
        "timed-out" -> DisconnectCause.CANCELED
        else -> DisconnectCause.LOCAL
    }

    private fun flush() {
        val player = audio ?: return
        if (!player.ready()) return
        while (pending.isNotEmpty()) {
            val (text, msgId) = pending.removeFirst()
            player.speak(text, "b${++speakSeq}", historyId = msgId)
        }
    }

    /** Hands the call back to its screen without ending it. */
    private fun stop() {
        active = false
        main.removeCallbacksAndMessages(null)
        audio?.release()
        audio = null
        pending.clear()
    }
}
