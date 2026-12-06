package dev.ntfyphone

import java.security.SecureRandom

/**
 * The line number (ntfy topic) is a bearer secret: whoever knows it can publish to
 * the phone. It is therefore generated with [SecureRandom], never with
 * kotlin.random.Random or anything else that is predictable from a seed.
 *
 * Twenty decimal digits give about 66 bits of entropy, which is far beyond guessing
 * for an online service, and keep the familiar grouped "line number" the UI shows.
 */
object Topics {
    const val LENGTH = 20

    fun newTopic(random: SecureRandom = SecureRandom()): String = buildString(LENGTH) {
        repeat(LENGTH) { append('0' + random.nextInt(10)) }
    }

    /** ntfy allows letters, digits, dashes and underscores, up to 64 characters. */
    fun looksValid(value: String): Boolean =
        value.isNotEmpty() && value.length <= 64 && value.all {
            it.isLetterOrDigit() || it == '-' || it == '_'
        }
}
