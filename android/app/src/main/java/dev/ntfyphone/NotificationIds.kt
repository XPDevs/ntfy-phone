package dev.ntfyphone

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Notification IDs are an identity, not decoration: the same value must be used by
 * notify(), cancel() and every PendingIntent tied to one event. Plain String.hashCode
 * is unsuitable because colliding strings are trivial to construct ("Aa" and "BB"),
 * and a 10-bit mask collides at ordinary message volume.
 *
 * Each family gets a disjoint range. Standard notifications use a SHA-256-derived
 * 30-bit value inside their own block, so two different event IDs would have to
 * collide in 28 bits to replace each other. Calls, alerts and the two summaries keep
 * their original small IDs, which are far below every hashed range.
 */
object NotificationIds {
    const val CALL = 4471
    const val ALERT = 4490

    const val MISSED_BASE = 100_000_000
    const val VOICEMAIL_BASE = 400_000_000
    const val STANDARD_BASE = 700_000_000

    private const val HASH_MASK = 0x0FFF_FFFF // 28 bits

    fun missed(session: String): Int = MISSED_BASE + hashed(session)

    fun voicemail(session: String): Int = VOICEMAIL_BASE + hashed(session)

    fun standard(eventId: String): Int = STANDARD_BASE + hashed(eventId)

    private fun hashed(value: String): Int {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        val n = ((digest[0].toInt() and 0xFF) shl 24) or
            ((digest[1].toInt() and 0xFF) shl 16) or
            ((digest[2].toInt() and 0xFF) shl 8) or
            (digest[3].toInt() and 0xFF)
        return n and HASH_MASK
    }
}
