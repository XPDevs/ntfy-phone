package dev.ntfyphone

import android.content.Context
import java.util.UUID

/** All local settings. Nothing here ever leaves the device. */
object Prefs {
    private const val FILE = "ntfy_phone"
    private const val KEY_TOPIC = "topic"
    private const val KEY_SERVER = "server"
    private const val KEY_NAME = "name"
    private const val KEY_RINGTONE = "ringtone"
    private const val KEY_VIBRATE = "vibrate"
    private const val KEY_RATE = "rate"
    private const val KEY_DEVICE = "device_id"
    private const val KEY_WANT_LISTENING = "want_listening"
    private const val KEY_OVERLAY_ASKED = "overlay_asked"
    private const val KEY_FULLSCREEN_ASKED = "fullscreen_asked"
    private const val KEY_SPEAKER = "speaker"
    private const val KEY_CALL_ROUTE = "call_route"
    private const val KEY_PITCH = "voice_pitch"
    private const val KEY_VOICE_NAME = "voice_name"
    private const val KEY_VOICE_LABEL = "voice_label"
    private const val KEY_ENGINE = "tts_engine"
    private const val KEY_NATURAL = "natural_speech"
    private const val KEY_NEURAL = "neural_voice"
    private const val KEY_LAST_POLL_ID = "last_poll_id"
    private const val KEY_ONBOARDED = "onboarded"
    private const val KEY_ABOUT = "call_about"
    private const val KEY_AVATAR = "avatar_uri"
    private const val KEY_MIN_PRIORITY = "min_priority"
    private const val KEY_BACKGROUND = "background_listening"
    private const val KEY_QUIET = "quiet_hours"
    private const val KEY_QUIET_FROM = "quiet_from"
    private const val KEY_QUIET_TO = "quiet_to"
    private const val KEY_ENC = "enc_key"
    private const val KEY_RING_CALLS = "ring_calls"
    private const val KEY_RING_ALERTS = "ring_alerts"
    private const val KEY_RING_URGENT = "ring_urgent"
    private const val KEY_REPEAT_COUNT = "repeat_count"
    private const val KEY_ACK_TIMEOUT = "ack_timeout"

    private fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    const val DEFAULT_ABOUT = "Your AI is calling with a quick update."

    /** A fresh bearer secret for the line, from SecureRandom (see [Topics]). */
    fun newTopic(): String = Topics.newTopic()

    fun topic(c: Context): String {
        val existing = sp(c).getString(KEY_TOPIC, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = newTopic()
        sp(c).edit().putString(KEY_TOPIC, fresh).apply()
        return fresh
    }

    fun setTopic(c: Context, value: String) {
        val v = value.trim().replace(" ", "")
        if (v.isEmpty()) return
        sp(c).edit().putString(KEY_TOPIC, v).apply()
    }

    fun server(c: Context): String =
        sp(c).getString(KEY_SERVER, null)?.takeIf { it.isNotBlank() } ?: "https://ntfy.sh"

    fun setServer(c: Context, value: String) {
        var s = value.trim().trimEnd('/')
        if (s.isEmpty()) s = "https://ntfy.sh"
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        sp(c).edit().putString(KEY_SERVER, s).apply()
    }

    fun name(c: Context): String =
        sp(c).getString(KEY_NAME, null)?.takeIf { it.isNotBlank() } ?: defaultName()

    fun setName(c: Context, value: String) {
        sp(c).edit().putString(KEY_NAME, value.trim()).apply()
    }

    private fun defaultName(): String = "My phone"

    fun ringtone(c: Context): String? = sp(c).getString(KEY_RINGTONE, null)

    fun setRingtone(c: Context, uri: String?) {
        sp(c).edit().putString(KEY_RINGTONE, uri).apply()
    }

    fun vibrate(c: Context): Boolean = sp(c).getBoolean(KEY_VIBRATE, true)

    fun setVibrate(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_VIBRATE, on).apply()
    }

    fun speechRate(c: Context): Float = sp(c).getFloat(KEY_RATE, 1.0f).coerceIn(0.5f, 2.0f)

    fun setSpeechRate(c: Context, value: Float) {
        sp(c).edit().putFloat(KEY_RATE, value.coerceIn(0.5f, 2.0f)).apply()
    }

    /** True when the user wants the line open: auto-starts on launch, boot and app update. */
    fun wantListening(c: Context): Boolean = sp(c).getBoolean(KEY_WANT_LISTENING, true)

    fun setWantListening(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_WANT_LISTENING, on).apply()
    }

    fun overlayAsked(c: Context): Boolean = sp(c).getBoolean(KEY_OVERLAY_ASKED, false)

    fun setOverlayAsked(c: Context, asked: Boolean) {
        sp(c).edit().putBoolean(KEY_OVERLAY_ASKED, asked).apply()
    }

    /** True once the Android 14+ full-screen-intent request has been explained. */
    fun fullScreenAsked(c: Context): Boolean = sp(c).getBoolean(KEY_FULLSCREEN_ASKED, false)

    fun setFullScreenAsked(c: Context, asked: Boolean) {
        sp(c).edit().putBoolean(KEY_FULLSCREEN_ASKED, asked).apply()
    }

    /** Last call route: true = loudspeaker, false = earpiece for holding to your ear. */
    fun speaker(c: Context): Boolean = sp(c).getBoolean(KEY_SPEAKER, false)

    fun setSpeaker(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_SPEAKER, on).apply()
    }

    /**
     * Where calls play: earpiece, speaker, Bluetooth or wired. Older installs
     * only stored the speaker flag, so that is the migration default.
     */
    fun callRoute(c: Context): String {
        val stored = sp(c).getString(KEY_CALL_ROUTE, null)
        if (stored != null && AudioRoute.exists(stored)) return stored
        return if (speaker(c)) AudioRoute.SPEAKER else AudioRoute.EARPIECE
    }

    /** False until the user has actually chosen a route in the call menu. */
    fun callRouteChosen(c: Context): Boolean =
        sp(c).getString(KEY_CALL_ROUTE, null)?.let { AudioRoute.exists(it) } == true

    fun setCallRoute(c: Context, route: String) {
        if (!AudioRoute.exists(route)) return
        sp(c).edit()
            .putString(KEY_CALL_ROUTE, route)
            .putBoolean(KEY_SPEAKER, route == AudioRoute.SPEAKER)
            .apply()
    }

    /** Slightly lower is warmer, slightly higher is brighter. */
    fun pitch(c: Context): Float = sp(c).getFloat(KEY_PITCH, 1.0f).coerceIn(0.8f, 1.25f)

    fun setPitch(c: Context, value: Float) {
        sp(c).edit().putFloat(KEY_PITCH, value.coerceIn(0.8f, 1.25f)).apply()
    }

    /** null = automatic: the best voice that lives entirely on this phone. */
    fun voice(c: Context): String? =
        sp(c).getString(KEY_VOICE_NAME, null)?.takeIf { it.isNotBlank() }

    fun voiceLabel(c: Context): String? =
        sp(c).getString(KEY_VOICE_LABEL, null)?.takeIf { it.isNotBlank() }

    fun setVoice(c: Context, name: String?, label: String?) {
        sp(c).edit()
            .putString(KEY_VOICE_NAME, name)
            .putString(KEY_VOICE_LABEL, label)
            .apply()
    }

    /** null = the system default text-to-speech engine. */
    fun engine(c: Context): String? =
        sp(c).getString(KEY_ENGINE, null)?.takeIf { it.isNotBlank() }

    fun setEngine(c: Context, engine: String?) {
        sp(c).edit().putString(KEY_ENGINE, engine).apply()
    }

    /**
     * On = the bundled neural voice reads every call. Off = the Android
     * text-to-speech engine. Default on: it is the point of the voice setting.
     */
    fun neuralVoice(c: Context): Boolean = sp(c).getBoolean(KEY_NEURAL, true)

    fun setNeuralVoice(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_NEURAL, on).apply()
    }

    /** Human-sounding clean-up of every line: no URLs, markdown, emoji or robot pauses. */
    fun naturalSpeechEnabled(c: Context): Boolean = sp(c).getBoolean(KEY_NATURAL, true)

    fun setNaturalSpeech(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_NATURAL, on).apply()
    }

    /** Last ntfy message id handled, so a reconnect resumes exactly where it stopped. */
    fun lastPollId(c: Context): String? =
        sp(c).getString(KEY_LAST_POLL_ID, null)?.takeIf { it.isNotBlank() }

    fun setLastPollId(c: Context, id: String) {
        if (id.isBlank()) return
        sp(c).edit().putString(KEY_LAST_POLL_ID, id).apply()
    }

    /** False until the first-run setup is completed. Reset clears it again. */
    fun onboarded(c: Context): Boolean = sp(c).getBoolean(KEY_ONBOARDED, false)

    fun setOnboarded(c: Context, done: Boolean) {
        sp(c).edit().putBoolean(KEY_ONBOARDED, done).apply()
    }

    /** One short sentence describing why the AI is calling, shown on the ring screen. */
    fun callAbout(c: Context): String =
        sp(c).getString(KEY_ABOUT, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_ABOUT

    fun setCallAbout(c: Context, value: String) {
        val v = value.trim()
        sp(c).edit().putString(KEY_ABOUT, if (v.isEmpty()) DEFAULT_ABOUT else v.take(90)).apply()
    }

    /** Caller photo chosen by the user. Persisted through a document URI permission. */
    fun avatarUri(c: Context): String? =
        sp(c).getString(KEY_AVATAR, null)?.takeIf { it.isNotBlank() }

    fun setAvatarUri(c: Context, uri: String?) {
        sp(c).edit().putString(KEY_AVATAR, uri).apply()
    }

    /** 0 = ring for every message, otherwise the ntfy priority a call must reach. */
    fun minPriority(c: Context): Int = sp(c).getInt(KEY_MIN_PRIORITY, 0).coerceIn(0, 5)

    fun setMinPriority(c: Context, value: Int) {
        sp(c).edit().putInt(KEY_MIN_PRIORITY, value.coerceIn(0, 5)).apply()
    }

    /** Whether an incoming call may ring at all. Off = it is kept as voicemail. */
    fun ringCalls(c: Context): Boolean = sp(c).getBoolean(KEY_RING_CALLS, true)

    fun setRingCalls(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_RING_CALLS, on).apply()
    }

    /** Whether an `alert` notification may ring. Off = it is stored silently. */
    fun ringAlerts(c: Context): Boolean = sp(c).getBoolean(KEY_RING_ALERTS, true)

    fun setRingAlerts(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_RING_ALERTS, on).apply()
    }

    /** Whether an `urgent` notification may ring. Off = it is stored silently. */
    fun ringUrgent(c: Context): Boolean = sp(c).getBoolean(KEY_RING_URGENT, true)

    fun setRingUrgent(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_RING_URGENT, on).apply()
    }

    /** 0 = never repeat. Anything else is clamped to 1..[Repeats.MAX_REPEATS]. */
    fun repeatCount(c: Context): Int =
        sp(c).getInt(KEY_REPEAT_COUNT, 0).coerceIn(0, Repeats.MAX_REPEATS)

    fun setRepeatCount(c: Context, value: Int) {
        sp(c).edit().putInt(KEY_REPEAT_COUNT, value.coerceIn(0, Repeats.MAX_REPEATS)).apply()
    }

    /** How long the user has to acknowledge before a repeat is due, in seconds. */
    fun ackTimeoutSec(c: Context): Int =
        sp(c).getInt(KEY_ACK_TIMEOUT, 60).coerceIn(15, 600)

    fun setAckTimeoutSec(c: Context, value: Int) {
        sp(c).edit().putInt(KEY_ACK_TIMEOUT, value.coerceIn(15, 600)).apply()
    }

    /**
     * On = a foreground service keeps listening while the app is closed. Android shows a
     * small required service notification for that. Off = no notification, but the line
     * only listens while the app is open.
     */
    fun backgroundListening(c: Context): Boolean = sp(c).getBoolean(KEY_BACKGROUND, false)

    fun setBackgroundListening(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_BACKGROUND, on).apply()
    }

    /** On = a night window where only urgent calls ring; the rest become voicemail. */
    fun quietHours(c: Context): Boolean = sp(c).getBoolean(KEY_QUIET, false)

    fun setQuietHours(c: Context, on: Boolean) {
        sp(c).edit().putBoolean(KEY_QUIET, on).apply()
    }

    /** Minutes from midnight, so 22:00 is 1320. */
    fun quietFrom(c: Context): Int = sp(c).getInt(KEY_QUIET_FROM, 22 * 60).coerceIn(0, 1439)

    fun setQuietFrom(c: Context, minutes: Int) {
        sp(c).edit().putInt(KEY_QUIET_FROM, minutes.coerceIn(0, 1439)).apply()
    }

    fun quietTo(c: Context): Int = sp(c).getInt(KEY_QUIET_TO, 7 * 60).coerceIn(0, 1439)

    fun setQuietTo(c: Context, minutes: Int) {
        sp(c).edit().putInt(KEY_QUIET_TO, minutes.coerceIn(0, 1439)).apply()
    }

    /**
     * The shared call key. Empty = no encryption: calls travel readable, as before.
     * It never leaves the phone except inside the calls it seals.
     */
    fun encKey(c: Context): String =
        sp(c).getString(KEY_ENC, null)?.trim()?.takeIf { it.isNotEmpty() } ?: ""

    fun setEncKey(c: Context, value: String) {
        sp(c).edit().putString(KEY_ENC, value.trim()).apply()
    }

    /** Wipes every local setting, like a fresh install. History is cleared separately. */
    fun resetAll(c: Context) {
        sp(c).edit().clear().commit()
    }

    /** True when the configured relay is plain HTTP: shown as a warning in the UI. */
    fun serverIsUnencrypted(c: Context): Boolean =
        server(c).startsWith("http://", ignoreCase = true)

    /** Stable per-install id, used so the phone ignores the replies it posted itself. */
    fun deviceId(c: Context): String {
        val existing = sp(c).getString(KEY_DEVICE, null)
        if (!existing.isNullOrBlank()) return existing
        val fresh = UUID.randomUUID().toString()
        sp(c).edit().putString(KEY_DEVICE, fresh).apply()
        return fresh
    }
}
