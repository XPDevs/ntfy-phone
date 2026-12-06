package dev.ntfyphone

import android.content.Context

/**
 * Acknowledgement of a notification.
 *
 * Acknowledging records the fact locally, stops any repeat that was running and
 * publishes an `ack` envelope on the same ntfy topic. The sender can wait for that
 * envelope by polling the topic after it publishes; the transport that carried the
 * notification carries the answer, so no callback endpoint, account or credential is
 * needed. The ack is sealed with the call key when one is set, like every other
 * message the phone publishes.
 */
object Ack {
    fun acknowledge(c: Context, eventId: String, session: String = "") {
        if (eventId.isBlank()) return
        // A double tap on the notification action must not publish two acks.
        if (NotificationLog.get(c, eventId)?.acknowledged == true) return
        if (session.isNotBlank() && History.isAcknowledged(c, session)) return
        Repeats.cancel(c, eventId)
        NotificationLog.markAcknowledged(c, eventId)
        if (session.isNotBlank()) History.acknowledge(c, session)
        CallService.sendEnvelope(c, Protocol.ackJson(eventId, session), session)
    }
}
