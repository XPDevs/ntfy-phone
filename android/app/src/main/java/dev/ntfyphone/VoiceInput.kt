package dev.ntfyphone

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.util.Locale

/**
 * Turns one stretch of user speech into text for a two-way call.
 *
 * The platform recogniser does the endpointing: it reports the finished sentence
 * when the speaker stops, which is the signal to send the text to the agent. The
 * on-device recogniser is preferred where Android offers one (API 31+, checked
 * from API 33); otherwise the system speech service is used.
 *
 * Every callback arrives on the main thread. After [cancel] or [release] no
 * callback is delivered, so an answer that arrives after the agent started
 * talking cannot be mistaken for a new user line.
 */
class VoiceInput(
    context: Context,
    private val listener: Listener
) {
    interface Listener {
        /** The microphone is open and the recogniser is waiting for speech. */
        fun onReady()

        /** Speech has started (a partial result arrived); the speaker is talking. */
        fun onSpeechDetected()

        /** The speaker stopped and a final transcript is available. */
        fun onHeard(text: String)

        /** The recogniser ended without words: nothing was said. */
        fun onSilence()

        /** The recogniser failed. [fatal] is true when retrying cannot help. */
        fun onError(fatal: Boolean)
    }

    companion object {
        private const val TAG = "VoiceInput"

        /** True when some speech recognition service is installed and enabled. */
        fun isAvailable(c: Context): Boolean =
            runCatching { SpeechRecognizer.isRecognitionAvailable(c) }.getOrDefault(false)
    }

    private val app = context.applicationContext
    private var recognizer: SpeechRecognizer? = null
    private var listening = false
    private var released = false
    private var onDevice = false
    /** True once the on-device recogniser could not handle the language. */
    private var forceDefault = false

    private val callback = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            if (listening) listener.onReady()
        }

        override fun onBeginningOfSpeech() {
            if (listening) listener.onSpeechDetected()
        }

        override fun onRmsChanged(rmsdB: Float) = Unit

        override fun onBufferReceived(buffer: ByteArray?) = Unit

        override fun onEndOfSpeech() = Unit

        override fun onPartialResults(partialResults: Bundle?) {
            if (!listening) return
            if (firstResult(partialResults).isNotBlank()) listener.onSpeechDetected()
        }

        override fun onResults(results: Bundle?) {
            if (!listening) return
            listening = false
            val text = firstResult(results).trim()
            if (text.isEmpty()) listener.onSilence() else listener.onHeard(text)
        }

        override fun onError(error: Int) {
            if (!listening) return
            listening = false
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> listener.onSilence()
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> listener.onError(true)
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    // The on-device model has no pack for this language. Swap to the
                    // phone's default recogniser once, so talking still works.
                    Log.i(TAG, "on-device recogniser error $error, trying the default one")
                    fallbackToDefault()
                    listener.onError(false)
                }
                else -> {
                    Log.i(TAG, "speech recogniser error $error")
                    listener.onError(false)
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    /** Opens the microphone for one utterance. Safe to call when already listening. */
    fun start() {
        if (released || listening) return
        val r = recognizer ?: create() ?: run {
            listener.onError(true)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, app.packageName)
            if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }
        listening = true
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            listening = false
            Log.w(TAG, "could not start listening", e)
            listener.onError(false)
        }
    }

    /** Closes the microphone now and drops any pending result. */
    fun cancel() {
        if (!listening) return
        listening = false
        runCatching { recognizer?.cancel() }
    }

    fun release() {
        released = true
        listening = false
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    /** Drops the on-device recogniser so the next [start] creates the default one. */
    private fun fallbackToDefault(): Boolean {
        if (!onDevice) return false
        onDevice = false
        forceDefault = true
        listening = false
        runCatching { recognizer?.destroy() }
        recognizer = null
        return true
    }

    private fun create(): SpeechRecognizer? {
        if (!isAvailable(app)) return null
        var device: SpeechRecognizer? = null
        if (!forceDefault && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // On Android 13+ ask whether an on-device recogniser exists before
            // creating one; on 12 try it and fall back. The on-device path keeps
            // the audio on this phone.
            val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(app) }
                    .getOrDefault(false)
            if (allowed) {
                device = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(app) }
                    .getOrNull()
            }
        }
        val r = device
            ?: runCatching { SpeechRecognizer.createSpeechRecognizer(app) }.getOrNull()
            ?: return null
        onDevice = device != null
        r.setRecognitionListener(callback)
        recognizer = r
        return r
    }

    private fun firstResult(bundle: Bundle?): String =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            ?.firstOrNull()
            .orEmpty()
}
