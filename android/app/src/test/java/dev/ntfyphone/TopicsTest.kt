package dev.ntfyphone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom

class TopicsTest {

    @Test
    fun `topic is twenty decimal digits`() {
        val topic = Topics.newTopic()
        assertEquals(20, topic.length)
        assertTrue(topic.all { it in '0'..'9' })
    }

    @Test
    fun `a thousand topics are unique`() {
        val random = SecureRandom()
        val topics = (0 until 1000).map { Topics.newTopic(random) }.toSet()
        assertEquals(1000, topics.size)
    }

    @Test
    fun `entropy source is cryptographically secure`() {
        // Topics.newTopic must keep its SecureRandom default: a regression to a
        // predictable generator is the exact bug this guards against.
        val default = Topics::class.java.getDeclaredMethod("newTopic", SecureRandom::class.java)
        assertEquals(SecureRandom::class.java, default.parameterTypes[0])
        assertFalse(Topics.newTopic().isEmpty())
    }

    @Test
    fun `topic charset validation`() {
        assertTrue(Topics.looksValid("12345678901234567890"))
        assertTrue(Topics.looksValid("my-topic_2"))
        assertFalse(Topics.looksValid(""))
        assertFalse(Topics.looksValid("has space"))
        assertFalse(Topics.looksValid("a".repeat(65)))
        assertFalse(Topics.looksValid("emoji😀"))
    }
}
