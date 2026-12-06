package dev.ntfyphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlin.math.roundToInt

/**
 * One call's reader and audio.
 *
 * The call screen and a call that keeps running after the screen closes both use
 * this, so there is one voice, one audio session and one set of rules for both:
 * the bundled neural voice (or the Android engine), communication audio mode, the
 * chosen route, one focus request and a pinned call volume.
 *
 * Nothing here touches a view. The owner either has a screen and updates it from
 * [Listener], or has none and just lets the lines play.
 */
class CallAudio(
    context: Context,
    private val session: String,
    private val caller: String,
    initialRoute: String,
    private val listener: Listener,
    /** A per-message voice request: "system" or "neural" override the saved choice. */
    private val voiceOverride: String = ""
) {

    interface Listener {
        /** The reader can speak now: flush anything that was waiting for it. */
        fun onVoiceReady()

        /** One line finished: spoken, failed or cut. */
        fun onLineDone(id: String)

        /** (position, duration) in seconds while the neural voice plays. */
        fun onProgress(position: Float, duration: Float) {}

        /** The chosen route disappeared and the call moved to another one. */
        fun onRouteChanged(route: String) {}

        /** No text-to-speech engine could be created on this phone. */
        fun onNoVoice() {}
    }

    private companion object {
        private const val TAG = "CallAudio"
        /** Fixed level for every utterance, independent of the engine's default. */
        private const val PLAYBACK_VOLUME = 1.0f
    }

    private val app = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val am = app.getSystemService(AudioManager::class.java)

    /** Where this call plays: earpiece, speaker, Bluetooth or wired. */
    var route: String = initialRoute
        private set

    var neuralReady = false
        private set

    var ttsReady = false
        private set

    private var neural: NeuralPlayer? = null
    private var tts: TextToSpeech? = null
    private var engineRetried = false

    private var focus: AudioFocusRequest? = null
    private var audioSaved = false
    private var savedMode = AudioManager.MODE_NORMAL
    private var savedSpeakerOn = false
    private var savedVolume = -1
    private var watching = false
    private var released = false

    /** Opens the audio session and starts the reader. Call once, after answering. */
    fun open() {
        startAudioSession()
        startVoice()
    }

    /** True when any reader can speak: the neural model or the system engine. */
    fun ready(): Boolean = neuralReady || ttsReady

    fun isPaused(): Boolean = neural?.isPaused() == true

    fun isGenerating(): Boolean = neural?.isGenerating() == true

    /** Only the neural voice can pause mid-line; the Android engine cannot. */
    fun pause() {
        neural?.pause()
    }

    fun resume() {
        neural?.resume()
    }

    fun seekBack(seconds: Float) {
        neural?.seekBack(seconds)
    }

    /** Moves the call to another route and puts it there straight away. */
    fun setRoute(route: String) {
        if (AudioRoute.exists(route)) this.route = route
        applyRoute()
    }

    /**
     * Speaks one agent line. The text is cleaned up the same way for every call
     * surface, and [id] comes back through [Listener.onLineDone] on the main thread.
     */
    fun speak(
        text: String,
        id: String,
        record: Boolean = true,
        historyId: String = id
    ) {
        if (released) return
        val line = Speech.prepare(text, Prefs.naturalSpeechEnabled(app))
        if (line.isBlank()) {
            listener.onLineDone(id)
            return
        }
        if (record) History.addAgentLine(app, session, text, historyId)
        applyRoute()
        val player = neural
        if (neuralReady && player != null) {
            // Neural: synthesise on-device, then play as call audio.
            player.play(line) { main.post { listener.onLineDone(id) } }
            return
        }
        val engine = tts
        if (engine == null || !ttsReady) {
            listener.onLineDone(id)
            return
        }
        val params = Bundle().apply {
            putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_VOICE_CALL)
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, PLAYBACK_VOLUME)
        }
        try {
            Speech.apply(engine, app)
            if (engine.speak(line, TextToSpeech.QUEUE_ADD, params, id) != TextToSpeech.SUCCESS) {
                listener.onLineDone(id)
            }
        } catch (_: Exception) {
            listener.onLineDone(id)
        }
    }

    /** Stops the reader and puts the phone's audio back exactly as it was. */
    fun release() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        runCatching { neural?.release() }
        neural = null
        neuralReady = false
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {
        }
        tts = null
        ttsReady = false
        val manager = am ?: return
        if (watching) {
            runCatching { manager.unregisterAudioDeviceCallback(deviceCallback) }
            watching = false
        }
        val request = focus
        focus = null
        request?.let { runCatching { manager.abandonAudioFocusRequest(it) } }
        AudioRoute.clear(manager)
        if (savedVolume >= 0) {
            runCatching { manager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, savedVolume, 0) }
        }
        savedVolume = -1
        if (!audioSaved) return
        audioSaved = false
        try {
            @Suppress("DEPRECATION")
            manager.isSpeakerphoneOn = savedSpeakerOn
            // Never put the phone back into a call mode: a saved mode captured during
            // an earlier stuck call would carry the in-call state (and the cutout dots)
            // into the next one. A real cellular call is the only mode left alone.
            if (manager.mode != AudioManager.MODE_IN_CALL) {
                manager.mode = if (savedMode == AudioManager.MODE_IN_CALL) {
                    savedMode
                } else {
                    AudioManager.MODE_NORMAL
                }
            }
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ audio

    private fun voiceAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /**
     * The call owns one audio session for its whole length: communication mode, the
     * chosen device, the call stream pinned at one level and one focus request.
     */
    private fun startAudioSession() {
        val manager = am ?: return
        if (!audioSaved) {
            savedMode = manager.mode
            @Suppress("DEPRECATION")
            savedSpeakerOn = manager.isSpeakerphoneOn
            audioSaved = true
        }
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (_: Exception) {
        }
        lockVolume(manager)
        applyRoute()
        if (focus == null) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(voiceAttributes())
                .setAcceptsDelayedFocusGain(false)
                .setOnAudioFocusChangeListener { change -> onFocusChange(change) }
                .build()
            focus = request
            try {
                manager.requestAudioFocus(request)
            } catch (_: Exception) {
            }
        }
        if (!watching) {
            runCatching { manager.registerAudioDeviceCallback(deviceCallback, main) }
            watching = true
        }
    }

    /**
     * API 31+ picks the communication device explicitly; isSpeakerphoneOn is ignored
     * by many Android 12+ builds. AudioRoute also handles Bluetooth SCO and wired
     * earphones, which the plain speaker flag cannot.
     */
    private fun applyRoute() {
        if (released) return
        val manager = am ?: return
        try {
            manager.mode = AudioManager.MODE_IN_COMMUNICATION
        } catch (_: Exception) {
        }
        // A self-managed Telecom call keeps the earpiece until the route is set.
        NtfyConnectionService.route(route)
        AudioRoute.apply(app, manager, route)
    }

    private fun lockVolume(manager: AudioManager) {
        try {
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            val current = manager.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            savedVolume = current
            manager.setStreamVolume(
                AudioManager.STREAM_VOICE_CALL,
                (max * 0.8f).roundToInt().coerceIn(1, max),
                0
            )
        } catch (_: Exception) {
            savedVolume = -1
        }
    }

    /**
     * Nothing else should duck a call. If focus is lost briefly (a system sound,
     * another app) it is taken back so the next line does not come out quieter.
     */
    private fun onFocusChange(change: Int) {
        if (released) return
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> applyRoute()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> main.postDelayed({
                if (released) return@postDelayed
                val request = focus ?: return@postDelayed
                try {
                    am?.requestAudioFocus(request)
                } catch (_: Exception) {
                }
                applyRoute()
            }, 500L)
        }
    }

    /** Earphones unplugged or Bluetooth gone: fall back without dropping the call. */
    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) = moved()

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) = moved()

        private fun moved() {
            if (released) return
            if (AudioRoute.isAvailable(app, route)) return
            route = if (AudioRoute.isAvailable(app, AudioRoute.EARPIECE)) {
                AudioRoute.EARPIECE
            } else {
                AudioRoute.SPEAKER
            }
            applyRoute()
            listener.onRouteChanged(route)
        }
    }

    // ------------------------------------------------------------------ voice

    /** Neural voice by default; the Android engine only when asked for or missing. */
    private fun startVoice() {
        if (VoiceChoice.useNeural(Prefs.neuralVoice(app), voiceOverride)) {
            // The caller can have their own pace, so a familiar voice sounds familiar.
            val player = NeuralPlayer(
                app,
                AudioAttributes.USAGE_VOICE_COMMUNICATION,
                CallerTones.rate(app, caller)
            )
            neural = player
            player.onProgress = { position, duration -> listener.onProgress(position, duration) }
            player.prepare { ok ->
                if (released) {
                    player.release()
                    return@prepare
                }
                Log.i(TAG, "neural ready=$ok session=$session")
                if (ok) {
                    neuralReady = true
                    applyRoute()
                    listener.onVoiceReady()
                } else {
                    // Model could not load: a real call still has to happen.
                    neural = null
                    neuralReady = false
                    player.release()
                    createSystemVoice()
                }
            }
            return
        }
        createSystemVoice()
    }

    private fun createSystemVoice() {
        if (tts != null || released) return
        val engineName = Prefs.engine(app)
        tts = if (engineName.isNullOrBlank()) {
            TextToSpeech(app) { status -> onInit(status) }
        } else {
            TextToSpeech(app, { status -> onInit(status) }, engineName)
        }
    }

    private fun onInit(status: Int) {
        if (released) return
        if (status != TextToSpeech.SUCCESS) {
            // A saved third-party engine can disappear: retry the system default once.
            if (!engineRetried && !Prefs.engine(app).isNullOrBlank()) {
                engineRetried = true
                runCatching { tts?.shutdown() }
                tts = TextToSpeech(app) { s -> onInit(s) }
                return
            }
            ttsReady = false
            Log.w(TAG, "no text-to-speech engine for session=$session")
            listener.onNoVoice()
            return
        }
        val engine = tts ?: return
        // Speak as call audio so it follows the earpiece / loudspeaker route.
        engine.setAudioAttributes(voiceAttributes())
        // The chosen offline voice, rate and pitch: same for every line.
        Speech.apply(engine, app)
        // A caller with their own pace overrides the global one.
        CallerTones.rate(app, caller)?.let { runCatching { engine.setSpeechRate(it) } }
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit

            override fun onDone(id: String?) {
                if (id != null) main.post { listener.onLineDone(id) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id != null) main.post { listener.onLineDone(id) }
            }

            override fun onError(id: String?, errorCode: Int) {
                if (id != null) main.post { listener.onLineDone(id) }
            }
        })
        ttsReady = true
        applyRoute()
        listener.onVoiceReady()
    }
}
