package dev.ntfyphone

import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Notification and alarm request codes are identities, not decoration: the same
 * value must be used by notify(), cancel() and every PendingIntent tied to one event.
 * Plain String.hashCode is unsuitable because colliding strings are trivial to
 * construct ("Aa" and "BB"), and a 10-bit mask collides at ordinary message volume.
 *
 * Each notification family gets a disjoint range. Standard notifications use a
 * SHA-256-derived 28-bit value inside their own block, so two different event IDs
 * would have to collide in 28 bits to replace each other. Calls, alerts and the two
 * summaries keep their original small IDs, which are far below every hashed range.
 * Snooze actions and the two alarm families use separate SHA-256 request-code scopes.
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

    /** A stable request code for one action/alarm, scoped by what it belongs to. */
    fun requestCode(scope: String, id: String): Int =
        digest("$scope:$id") and Int.MAX_VALUE

    fun snoozeAction(session: String): Int = requestCode("snooze-action", session)

    fun snoozeAlarm(id: String): Int = requestCode("snooze-alarm", id)

    fun repeatAlarm(id: String): Int = requestCode("repeat-alarm", id)

    private fun hashed(value: String): Int = digest(value) and HASH_MASK

    private fun digest(value: String): Int {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(StandardCharsets.UTF_8))
        return ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)
    }
}
