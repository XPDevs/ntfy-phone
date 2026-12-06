package dev.ntfyphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIdsTest {
    @Test
    fun `standard IDs are stable`() {
        assertEquals(NotificationIds.standard("event-1"), NotificationIds.standard("event-1"))
    }

    @Test
    fun `java string hash collisions do not collide`() {
        // "Aa" and "BB" have the same Java hashCode; SHA-256 must separate them.
        assertEquals("Aa".hashCode(), "BB".hashCode())
        assertNotEquals(NotificationIds.standard("Aa"), NotificationIds.standard("BB"))
    }

    @Test
    fun `hashed families stay inside disjoint ranges`() {
        val missed = NotificationIds.missed("session")
        val voicemail = NotificationIds.voicemail("session")
        val standard = NotificationIds.standard("session")
        assertTrue(missed in NotificationIds.MISSED_BASE until NotificationIds.VOICEMAIL_BASE)
        assertTrue(voicemail in NotificationIds.VOICEMAIL_BASE until NotificationIds.STANDARD_BASE)
        assertTrue(standard >= NotificationIds.STANDARD_BASE)
        assertTrue(standard < Int.MAX_VALUE)
        assertTrue(NotificationIds.CALL < NotificationIds.MISSED_BASE)
        assertTrue(NotificationIds.ALERT < NotificationIds.MISSED_BASE)
    }

    @Test
    fun `empty and long IDs still get a usable ID`() {
        assertTrue(NotificationIds.standard("") >= NotificationIds.STANDARD_BASE)
        assertTrue(NotificationIds.standard("x".repeat(4096)) < Int.MAX_VALUE)
    }

    @Test
    fun `snooze actions use the collision-resistant allocator`() {
        assertEquals(Notifs.snoozeRequestCode("session"), NotificationIds.snoozeAction("session"))
        assertNotEquals(Notifs.snoozeRequestCode("Aa"), Notifs.snoozeRequestCode("BB"))
    }

    @Test
    fun `snooze alarms use the collision-resistant allocator`() {
        assertEquals(Snooze.alarmRequestCode("id"), NotificationIds.snoozeAlarm("id"))
        assertNotEquals(Snooze.alarmRequestCode("Aa"), Snooze.alarmRequestCode("BB"))
    }

    @Test
    fun `repeat alarms use the collision-resistant allocator`() {
        assertEquals(Repeats.alarmRequestCode("id"), NotificationIds.repeatAlarm("id"))
        assertNotEquals(Repeats.alarmRequestCode("Aa"), Repeats.alarmRequestCode("BB"))
    }
}
