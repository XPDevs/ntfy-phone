package dev.ntfyphone

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.telecom.CallAudioState
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/**
 * Registers Ntfy Phone as a self-managed calling app, so Android and the default
 * dialer treat a ring as a real incoming call: call-style notification, ringer
 * focus, DND call treatment, lock-screen call UI, the Now Bar call card and an
 * in-call service.
 *
 * The app still owns the audio and the screen. Telecom is only told when a call
 * arrives, is answered and ends.
 *
 * Every connection Telecom creates here is tracked and destroyed exactly once. A
 * live connection with no call behind it is what makes Android report
 * [TelecomManager.isInCall] afterwards: the system then keeps the in-call dots
 * blinking and refuses ringtone changes with "cannot be changed during a call".
 */
class NtfyConnectionService : ConnectionService() {

    companion object {
        private const val TAG = "Telecom"
        private const val ACCOUNT_ID = "ntfy-phone-ai"
        private const val EXTRA_CALLER = "ntfy_caller"
        private const val EXTRA_SESSION = "ntfy_session"

        private val lock = Any()
        private val main = Handler(Looper.getMainLooper())

        /**
         * Every connection Telecom has handed over and that has not been destroyed.
         * A set, not one slot: Telecom can create a second connection before an old
         * one is gone, and the old one must not be forgotten while it is still live.
         */
        private val live = LinkedHashSet<NtfyConnection>()

        /**
         * An end that arrived before Telecom handed a connection over. It stays set
         * until a new call starts, so a connection that appears late is finished too
         * instead of ringing forever with nothing behind it.
         */
        private var endRequestedAt = 0L
        private var endRequestedCause = 0

        private fun handle(c: Context) = PhoneAccountHandle(
            ComponentName(c, NtfyConnectionService::class.java),
            ACCOUNT_ID
        )

        /** Registers the phone account once; returns null when Telecom is unavailable. */
        fun ensureAccount(c: Context): PhoneAccountHandle? {
            val tm = c.getSystemService(TelecomManager::class.java) ?: return null
            val handle = handle(c)
            return try {
                // Registering again just updates the same account and avoids a
                // privileged account lookup on some Android builds.
                val account = PhoneAccount.builder(handle, "Ntfy Phone")
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .setShortDescription("AI voice calls")
                    .setSupportedUriSchemes(listOf(PhoneAccount.SCHEME_TEL))
                    .build()
                tm.registerPhoneAccount(account)
                handle
            } catch (e: Exception) {
                Log.w(TAG, "could not register the phone account", e)
                null
            }
        }

        /** Starts a ringing call in Telecom. False when this device cannot host it. */
        fun ring(c: Context, session: String, caller: String): Boolean {
            // A previous call must never keep running behind this one.
            end(DisconnectCause.CANCELED)
            synchronized(lock) { endRequestedAt = 0L }

            val tm = c.getSystemService(TelecomManager::class.java) ?: return false
            val handle = ensureAccount(c) ?: return false
            return try {
                val extras = Bundle().apply {
                    putString(TelecomManager.EXTRA_CALL_SUBJECT, caller)
                    putBundle(
                        TelecomManager.EXTRA_INCOMING_CALL_EXTRAS,
                        Bundle().apply {
                            putString(EXTRA_CALLER, caller)
                            putString(EXTRA_SESSION, session)
                        }
                    )
                }
                tm.addNewIncomingCall(handle, extras)
                Log.i(TAG, "ringing $session as a self-managed call")
                true
            } catch (e: Exception) {
                Log.w(TAG, "Telecom refused the call", e)
                false
            }
        }

        fun answered() {
            try {
                latest()?.markAnswered()
            } catch (_: Exception) {
            }
        }

        /**
         * A self-managed call keeps the earpiece unless the app asks Telecom for a
         * route. This is the part that actually makes the speaker button work.
         */
        fun route(route: String) {
            val c = latest() ?: return
            val telecomRoute = when (route) {
                AudioRoute.SPEAKER -> CallAudioState.ROUTE_SPEAKER
                AudioRoute.BLUETOOTH -> CallAudioState.ROUTE_BLUETOOTH
                AudioRoute.WIRED -> CallAudioState.ROUTE_WIRED_HEADSET
                else -> CallAudioState.ROUTE_EARPIECE
            }
            try {
                c.setAudioRoute(telecomRoute)
            } catch (_: Exception) {
            }
        }

        private fun latest(): NtfyConnection? = synchronized(lock) { live.lastOrNull() }

        /**
         * Ends every call this app has in Telecom. When there is nothing to finish the
         * request is remembered, so a connection Telecom is still creating is ended on
         * arrival instead of staying live with no call behind it.
         */
        private fun end(cause: Int) {
            val all = synchronized(lock) {
                val copy = live.toList()
                live.clear()
                if (copy.isEmpty()) {
                    endRequestedAt = System.currentTimeMillis()
                    endRequestedCause = cause
                } else {
                    endRequestedAt = 0L
                }
                copy
            }
            all.forEach { it.finish(cause) }
            Log.i(TAG, "ended ${all.size} live connection(s), cause=$cause")
        }

        /** The cause of an end that was requested before a connection existed. */
        private fun takePendingEnd(): Int? = synchronized(lock) {
            if (endRequestedAt <= 0L) return@synchronized null
            endRequestedAt = 0L
            endRequestedCause
        }

        /** False when nothing in the app is waiting for a call right now. */
        private fun isWanted(): Boolean =
            !CallService.openSession.isNullOrBlank() || IncomingCallActivity.isShowing

        private fun forget(c: NtfyConnection) {
            synchronized(lock) { live.remove(c) }
        }

        fun ended(cause: Int = DisconnectCause.LOCAL) = end(cause)

        /** Ends every call this app has in Telecom: the line was stopped. */
        fun stop() = end(DisconnectCause.LOCAL)

        /** Drops a call that never reached the screen. */
        fun cancel() = end(DisconnectCause.CANCELED)
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val extras = request?.extras
            ?.getBundle(TelecomManager.EXTRA_INCOMING_CALL_EXTRAS)
        val caller = extras?.getString(EXTRA_CALLER)
            .orEmpty()
            .ifBlank { "Unknown caller" }
        val session = extras?.getString(EXTRA_SESSION).orEmpty()
        val c = NtfyConnection(applicationContext, caller)
        synchronized(lock) { live.add(c) }

        // The call was ended before Telecom created the connection, or nothing in the
        // app is waiting for it any more. Finish it on the next main-loop turn, when
        // Telecom has attached it, so the disconnect and destroy are delivered.
        val cause = takePendingEnd() ?: if (!isWanted()) DisconnectCause.CANCELED else null
        if (cause != null) {
            Log.i(TAG, "connection for session=$session has no call behind it, ending it")
            main.post { c.finish(cause) }
        }
        return c
    }

    override fun onCreateIncomingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) {
        // No connection exists to clean up. A pending end stays remembered until the
        // next ring clears it, so anything that still turns up is finished as well.
        Log.w(TAG, "Telecom reported the incoming connection failed")
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection = Connection.createFailedConnection(
        DisconnectCause(DisconnectCause.ERROR, "Ntfy Phone only receives calls")
    )

    override fun onCreateOutgoingConnectionFailed(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ) = Unit

    /** One live call. Callbacks arrive for both our screen and the system call UI. */
    private class NtfyConnection(
        private val app: Context,
        caller: String
    ) : Connection() {

        init {
            connectionProperties = PROPERTY_SELF_MANAGED
            setAudioModeIsVoip(true)
            setCallerDisplayName(caller, TelecomManager.PRESENTATION_ALLOWED)
            setInitializing()
            setInitialized()
        }

        fun markAnswered() {
            setActive()
        }

        /** Disconnects and destroys independently: one failure must not skip the other. */
        fun finish(cause: Int) {
            try {
                setDisconnected(DisconnectCause(cause))
            } catch (_: Exception) {
            }
            try {
                destroy()
            } catch (_: Exception) {
            }
            forget(this)
        }

        override fun onAnswer() {
            markAnswered()
            IncomingCallActivity.systemAnswer()
        }

        override fun onReject() {
            finish(DisconnectCause.REJECTED)
            IncomingCallActivity.systemDecline()
        }

        override fun onDisconnect() {
            finish(DisconnectCause.LOCAL)
            // With no call screen to close it (the call was handed to the background
            // reader, or the app was closed) somebody still has to end the call, or
            // the service keeps reading, keeps call audio alive and keeps the card.
            if (!IncomingCallActivity.systemHangup()) {
                Log.i(TAG, "system call UI ended the call with no screen, closing it")
                CallService.endedFromTelecom(app)
            }
        }

        override fun onAbort() {
            finish(DisconnectCause.CANCELED)
        }
    }
}
