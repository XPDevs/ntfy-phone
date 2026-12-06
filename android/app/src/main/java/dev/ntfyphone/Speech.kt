package dev.ntfyphone

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale

/**
 * Everything that makes the local text-to-speech engine sound less like a robot:
 * an explicit offline voice, the saved rate and pitch, and light text clean-up
 * (no URLs, no markdown, no emoji, spoken abbreviations, comma pauses).
 *
 * Nothing here uses the network. A voice that needs a data connection is never
 * picked automatically.
 */
object Speech {

    /** Applies the user's voice, rate and pitch. Rate and pitch go last on purpose. */
    fun apply(engine: TextToSpeech, c: Context) {
        val voices = runCatching { engine.voices }.getOrNull().orEmpty()
        val wanted = Prefs.voice(c)
        val explicit = wanted?.let { name -> voices.firstOrNull { it.name == name } }

        if (explicit != null) {
            runCatching { engine.voice = explicit }
        } else {
            val locale = Locale.getDefault()
            val result = engine.setLanguage(locale)
            if (result == TextToSpeech.LANG_MISSING_DATA ||
                result == TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                engine.setLanguage(Locale.US)
            }
            // Automatic: the best voice that lives entirely on this phone.
            if (wanted == null) {
                bestLocalVoice(voices, locale)?.let { runCatching { engine.voice = it } }
            }
        }
        engine.setSpeechRate(Prefs.speechRate(c))
        engine.setPitch(Prefs.pitch(c))
    }

    /** Highest-quality voice for the language that needs no download or network. */
    fun bestLocalVoice(voices: Collection<Voice>, locale: Locale): Voice? =
        voices.filter {
            !it.isNetworkConnectionRequired && it.locale.language == locale.language
        }.maxWithOrNull(compareBy<Voice> { it.quality }.thenBy { it.name })

    /** Local voices first, best quality first, so the picker reads sensibly. */
    fun chooseVoices(voices: Collection<Voice>, locale: Locale): List<Voice> =
        voices.filter { it.locale.language == locale.language }
            .sortedWith(
                compareByDescending<Voice> { if (it.isNetworkConnectionRequired) 0 else 1 }
                    .thenByDescending { it.quality }
                    .thenBy { it.name }
            )

    fun voiceLabel(voice: Voice): String {
        val bits = voice.name.split("-").takeLast(2).joinToString(" ")
            .replace("#", " · ")
            .replace("_", " ")
        val quality = when (voice.quality) {
            Voice.QUALITY_VERY_HIGH -> "very high"
            Voice.QUALITY_HIGH -> "high"
            Voice.QUALITY_NORMAL -> "normal"
            Voice.QUALITY_LOW -> "low"
            else -> "basic"
        }
        val where = if (voice.isNetworkConnectionRequired) "needs internet" else "on this phone"
        return "$bits — $quality, $where"
    }

    private val ABBREVIATIONS = listOf(
        Regex("(?i)\\be\\.g\\.") to "for example",
        Regex("(?i)\\bi\\.e\\.") to "that is",
        Regex("(?i)\\betc\\.") to "et cetera",
        Regex("(?i)\\bvs\\.") to "versus",
        Regex("(?i)\\bapprox\\.") to "approximately",
        Regex("(?i)\\bw/") to "with ",
        Regex("(?i)\\bw/o\\b") to "without"
    )

    /**
     * Rewrites a message into something a person would actually say out loud.
     * Keeps the words, drops the things TTS reads badly.
     */
    fun prepare(text: String, natural: Boolean = true): String {
        if (!natural) return clean(text)
        var s = text
        s = s.replace(Regex("https?://\\S+"), " a link ")
        s = s.replace(Regex("\\[([^\\]]+)]\\([^)]*\\)")) { it.groupValues[1] }
        s = s.replace(Regex("[*_`#>|~]+"), " ")
        s = s.replace(Regex("[\\uD83C-\\uD83E][\\uDC00-\\uDFFF]"), "")
        s = s.replace(Regex("[\\u2600-\\u27BF\\uFE0F\\u200D]"), "")
        s = s.replace("—", ", ").replace("–", ", ").replace("...", ", ")
        s = s.replace(Regex("\\s+-\\s+"), ", ")
        ABBREVIATIONS.forEach { (pattern, replacement) -> s = s.replace(pattern, replacement) }
        s = s.replace("&", " and ")
        s = s.replace(Regex("\\s*\\n+\\s*"), ", ")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s
    }

    /** Plain clean-up, used when natural speech is switched off. */
    fun clean(text: String): String =
        text.replace(Regex("https?://\\S+"), "link")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun preview(text: String, max: Int = 120): String {
        val oneLine = text.replace(Regex("\\s+"), " ").trim()
        return if (oneLine.length <= max) oneLine else oneLine.take(max).trimEnd() + "…"
    }
}
