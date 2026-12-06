package dev.ntfyphone

/**
 * The `voice` field of a notification asks for a particular reader. It is a
 * preference, not a command: an unknown or empty value keeps whatever the user chose
 * in Settings, and the app never downloads a voice because a message asked for one.
 *
 * Accepted values:
 *   neural | bundled | piper | kristin   the bundled on-device Piper voice
 *   system | device | android           Android's text-to-speech engine
 *   default | anything else             the saved setting
 */
object VoiceChoice {
    private val SYSTEM = setOf("system", "device", "android")
    private val NEURAL = setOf("neural", "bundled", "piper", "kristin")

    fun useNeural(default: Boolean, requested: String): Boolean =
        when (requested.trim().lowercase()) {
            in SYSTEM -> false
            in NEURAL -> true
            else -> default
        }
}
