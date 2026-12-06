package dev.ntfyphone

/**
 * Whether an incoming notification may actually ring.
 *
 * This is pure logic on purpose: the rules are the part most likely to be got wrong
 * (priority filters, quiet hours, per-type switches, silent messages) and they are
 * tested directly without an Android device.
 */
object RingPolicy {

    /**
     * @param type        call, alert, urgent or silent
     * @param priority    1..5
     * @param minPriority 0 = everything, otherwise the lowest priority that rings
     * @param quiet       true while the quiet-hours window is active
     * @param ringCalls   the user's switch for calls
     * @param ringAlerts  the user's switch for alerts
     * @param ringUrgent  the user's switch for urgent notifications
     */
    fun rings(
        type: String,
        priority: Int,
        minPriority: Int,
        quiet: Boolean,
        ringCalls: Boolean,
        ringAlerts: Boolean,
        ringUrgent: Boolean
    ): Boolean {
        val abovePriority = minPriority == 0 || priority >= minPriority
        if (!abovePriority) return false
        val perType = when (type) {
            Protocol.TYPE_CALL -> ringCalls
            Protocol.TYPE_ALERT -> ringAlerts
            Protocol.TYPE_URGENT -> ringUrgent
            // Silent never rings; unknown types are stored, not announced.
            else -> return false
        }
        if (!perType) return false
        // Quiet hours keeps everything but genuinely urgent messages silent.
        return !quiet || priority >= QuietHours.URGENT_PRIORITY
    }
}
