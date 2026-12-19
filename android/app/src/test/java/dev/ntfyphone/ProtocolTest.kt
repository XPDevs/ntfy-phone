package dev.ntfyphone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolTest {

    @Test
    fun `parses the original call envelope`() {
        val env = Protocol.parse(
            """{"v":1,"type":"call","session":"abc","text":"hello",
               "name":"Buffy","about":"Build done","avatar":"https://x.example/a.png",
               "priority":4}"""
        )!!
        assertEquals(Protocol.TYPE_CALL, env.type)
        assertEquals("abc", env.session)
        assertEquals("hello", env.text)
        assertEquals("Buffy", env.name)
        assertEquals("Build done", env.about)
        assertEquals(4, env.priority)
    }

    @Test
    fun `parses the universal envelope`() {
        val env = Protocol.parse(
            """{"v":2,"type":"alert","title":"Deploy finished","message":"Version 42 is live",
               "source":"ci","voice":"system","tags":["deploy","prod"],
               "timestamp":1765000000000,"id":"evt-1","priority":"high"}"""
        )!!
        assertEquals(Protocol.TYPE_ALERT, env.type)
        assertEquals("Deploy finished", env.title)
        assertEquals("Version 42 is live", env.text)
        assertEquals("ci", env.source)
        assertEquals("system", env.voice)
        assertEquals(listOf("deploy", "prod"), env.tags)
        assertEquals(1765000000000L, env.timestamp)
        assertEquals("evt-1", env.eventId)
        assertEquals(4, env.priority)
    }

    @Test
    fun `message wins over text and both names survive`() {
        val env = Protocol.parse(
            """{"type":"call","title":"Build agent","name":"Buffy","message":"new","text":"old"}"""
        )!!
        assertEquals("new", env.text)
        assertEquals("Build agent", env.title)
        assertEquals("Buffy", env.name)
        assertEquals("Build agent", env.displayTitle())
    }

    @Test
    fun `plain text is not an envelope`() {
        assertNull(Protocol.parse("Build finished. Two tests failing."))
    }

    @Test
    fun `json without a type is not an envelope`() {
        assertNull(Protocol.parse("""{"message":"hi"}"""))
    }

    @Test
    fun `malformed json is ignored, not crashed on`() {
        assertNull(Protocol.parse("{not json"))
        assertNull(Protocol.parse("{\"type\":"))
        assertNull(Protocol.parse(""))
        assertNull(Protocol.parse(" ".repeat(10)))
    }

    @Test
    fun `unknown type is surfaced so the service can ignore it`() {
        val env = Protocol.parse("""{"type":"something-new","text":"x"}""")
        assertEquals("something-new", env?.type)
        assertFalse(Protocol.KNOWN_TYPES.contains(env?.type))
    }

    @Test
    fun `priority names and numbers`() {
        assertEquals(1, Protocol.parse("""{"type":"alert","priority":"min"}""")!!.priority)
        assertEquals(2, Protocol.parse("""{"type":"alert","priority":"low"}""")!!.priority)
        assertEquals(3, Protocol.parse("""{"type":"alert","priority":"normal"}""")!!.priority)
        assertEquals(5, Protocol.parse("""{"type":"alert","priority":"urgent"}""")!!.priority)
        assertEquals(5, Protocol.parse("""{"type":"alert","priority":5}""")!!.priority)
        assertNull(Protocol.parse("""{"type":"alert","priority":9}""")!!.priority)
        assertNull(Protocol.parse("""{"type":"alert","priority":"nonsense"}""")!!.priority)
    }

    @Test
    fun `missing optional fields are safe defaults`() {
        val env = Protocol.parse("""{"type":"silent"}""")!!
        assertEquals("", env.text)
        assertEquals("", env.name)
        assertEquals("", env.title)
        assertEquals("", env.source)
        assertEquals("", env.avatar)
        assertEquals(emptyList<String>(), env.tags)
        assertNull(env.priority)
        assertNull(env.session)
    }

    @Test
    fun `text is capped`() {
        val env = Protocol.parse(
            JSONObject().apply {
                put("type", "alert")
                put("message", "x".repeat(20_000))
            }.toString()
        )!!
        assertEquals(Protocol.MAX_TEXT_CHARS, env.text.length)
    }

    @Test
    fun `an oversized body is refused before parsing`() {
        val huge = JSONObject().apply {
            put("type", "alert")
            put("message", "x".repeat(Protocol.MAX_BODY_CHARS + 10))
        }.toString()
        assertNull(Protocol.parse(huge))
    }

    @Test
    fun `tags are capped and cleaned`() {
        val env = Protocol.parse(
            """{"type":"alert","tags":["#one","two","three","four","five","six","seven","eight","nine"]}"""
        )!!
        assertEquals(8, env.tags.size)
        assertEquals("one", env.tags.first())
        val longTag = Protocol.parse(
            JSONObject().apply {
                put("type", "alert")
                put("tags", listOf("y".repeat(100)))
            }.toString()
        )!!
        assertEquals(Protocol.MAX_TAG_CHARS, longTag.tags.first().length)
    }

    @Test
    fun `timestamp accepts seconds, millis and ISO`() {
        assertEquals(1765000000000L, Protocol.parse("""{"type":"alert","timestamp":1765000000}""")!!.timestamp)
        assertEquals(1765000000000L, Protocol.parse("""{"type":"alert","timestamp":1765000000000}""")!!.timestamp)
        assertEquals(
            1765000000000L,
            Protocol.parse("""{"type":"alert","timestamp":"2025-12-06T05:46:40Z"}""")!!.timestamp
        )
        assertNull(Protocol.parse("""{"type":"alert","timestamp":"yesterday"}""")!!.timestamp)
        assertNull(Protocol.parse("""{"type":"alert","timestamp":1}""")!!.timestamp)
    }

    @Test
    fun `session and event id are capped`() {
        val env = Protocol.parse(
            JSONObject().apply {
                put("type", "call")
                put("session", "s".repeat(500))
                put("id", "i".repeat(500))
            }.toString()
        )!!
        assertEquals(Protocol.MAX_SESSION_CHARS, env.session!!.length)
        assertEquals(Protocol.MAX_SESSION_CHARS, env.eventId.length)
    }

    @Test
    fun `ack envelope is well formed`() {
        val obj = JSONObject(Protocol.ackJson("evt-9", "s-1", 1765000000000L))
        assertEquals("ack", obj.getString("type"))
        assertEquals("evt-9", obj.getString("id"))
        assertEquals("s-1", obj.getString("session"))
        assertEquals(1765000000000L, obj.getLong("timestamp"))
        assertEquals("acknowledged", obj.getString("text"))
    }

    @Test
    fun `dial, talk and missed envelopes are well formed`() {
        val dial = JSONObject(Protocol.dialJson("call-1", "My phone"))
        assertEquals("dial", dial.getString("type"))
        assertEquals("call-1", dial.getString("session"))
        assertEquals("My phone", dial.getString("name"))
        assertTrue(dial.getString("text").contains("My phone"))

        val talk = JSONObject(Protocol.talkJson("call-1", "what is the weather", "u-1"))
        assertEquals("talk", talk.getString("type"))
        assertEquals("call-1", talk.getString("session"))
        assertEquals("what is the weather", talk.getString("text"))
        assertEquals("u-1", talk.getString("id"))

        val missed = JSONObject(Protocol.missedJson("call-1", "My AI"))
        assertEquals("missed", missed.getString("type"))
        assertEquals("Missed call from My AI", missed.getString("text"))
    }

    @Test
    fun `new call types are known and answer text is parsed as the greeting`() {
        listOf("dial", "answer", "talk", "missed").forEach {
            assertTrue(Protocol.KNOWN_TYPES.contains(it))
        }
        val env = Protocol.parse(
            """{"v":2,"type":"answer","session":"call-1","name":"Buffy","text":"Hello there"}"""
        )!!
        assertEquals(Protocol.TYPE_ANSWER, env.type)
        assertEquals("call-1", env.session)
        assertEquals("Buffy", env.name)
        assertEquals("Hello there", env.text)
    }

    @Test
    fun `the phone ignores its own replies and acks`() {
        assertTrue(Protocol.isOwnMessage(listOf("reply"), "dev"))
        assertTrue(Protocol.isOwnMessage(listOf("ack"), "dev"))
        assertTrue(Protocol.isOwnMessage(listOf("from:dev"), "dev"))
        assertFalse(Protocol.isOwnMessage(listOf("from:other"), "dev"))
        assertFalse(Protocol.isOwnMessage(emptyList(), "dev"))
    }

    @Test
    fun `display title falls back sensibly`() {
        val env = Protocol.parse("""{"type":"alert","source":"ci"}""")!!
        assertEquals("ci", env.displayTitle("fallback"))
        // A notification header gets the title, else the caller name, else the caller's
        // fallback. The source is shown separately, never used as the header.
        assertEquals("fallback", env.notificationTitle("fallback"))
        assertEquals("", env.notificationTitle())
    }
}
