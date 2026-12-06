package dev.ntfyphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyTest {

    private fun rings(
        type: String,
        priority: Int = 3,
        min: Int = 0,
        quiet: Boolean = false,
        calls: Boolean = true,
        alerts: Boolean = true,
        urgent: Boolean = true
    ) = RingPolicy.rings(type, priority, min, quiet, calls, alerts, urgent)

    @Test
    fun `calls ring by default but can be switched off`() {
        assertTrue(rings(Protocol.TYPE_CALL))
        assertFalse(rings(Protocol.TYPE_CALL, calls = false))
    }

    @Test
    fun `silent and unknown types never ring`() {
        assertFalse(rings(Protocol.TYPE_SILENT, priority = 5))
        assertFalse(rings(Protocol.TYPE_VOICEMAIL, priority = 5))
        assertFalse(rings("mystery", priority = 5))
    }

    @Test
    fun `alert and urgent honour their own switches`() {
        assertTrue(rings(Protocol.TYPE_ALERT))
        assertFalse(rings(Protocol.TYPE_ALERT, alerts = false))
        assertTrue(rings(Protocol.TYPE_URGENT))
        assertFalse(rings(Protocol.TYPE_URGENT, urgent = false))
    }

    @Test
    fun `priority filter drops everything below the chosen level`() {
        assertFalse(rings(Protocol.TYPE_CALL, priority = 2, min = 3))
        assertTrue(rings(Protocol.TYPE_CALL, priority = 3, min = 3))
        assertTrue(rings(Protocol.TYPE_ALERT, priority = 4, min = 3))
    }

    @Test
    fun `quiet hours keeps everything except urgent priority silent`() {
        assertFalse(rings(Protocol.TYPE_CALL, priority = 4, quiet = true))
        assertTrue(rings(Protocol.TYPE_CALL, priority = 5, quiet = true))
        assertFalse(rings(Protocol.TYPE_ALERT, priority = 3, quiet = true))
        assertTrue(rings(Protocol.TYPE_URGENT, priority = 5, quiet = true))
    }

    @Test
    fun `notification type labels are stable`() {
        assertEquals("Alert", NotificationLog.typeLabel(Protocol.TYPE_ALERT))
        assertEquals("Urgent", NotificationLog.typeLabel(Protocol.TYPE_URGENT))
        assertEquals("Silent", NotificationLog.typeLabel(Protocol.TYPE_SILENT))
    }

    @Test
    fun `acknowledged is a known call outcome`() {
        assertEquals("acknowledged", History.outcomeLabel("acknowledged"))
    }

    @Test
    fun `per message voice preference`() {
        assertFalse(VoiceChoice.useNeural(default = true, requested = "system"))
        assertFalse(VoiceChoice.useNeural(default = true, requested = "DEVICE"))
        assertTrue(VoiceChoice.useNeural(default = false, requested = "neural"))
        assertTrue(VoiceChoice.useNeural(default = false, requested = "bundled"))
        assertTrue(VoiceChoice.useNeural(default = true, requested = ""))
        assertFalse(VoiceChoice.useNeural(default = false, requested = ""))
        assertFalse(VoiceChoice.useNeural(default = false, requested = "not-a-voice"))
        assertTrue(VoiceChoice.useNeural(default = true, requested = "not-a-voice"))
    }

    @Test
    fun `repeat ceiling is small and fixed`() {
        assertEquals(3, Repeats.MAX_REPEATS)
    }
}
