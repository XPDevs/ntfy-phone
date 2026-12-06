package dev.ntfyphone

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class CryptoTest {

    private val passphrase = "correct horse battery staple"
    private val plain = """{"v":1,"type":"call","text":"hello there","name":"Buffy"}"""

    @Test
    fun `seal then open round trips`() {
        val sealed = Crypto.seal(plain, passphrase)!!
        assertTrue(Crypto.isSealed(sealed))
        assertEquals(plain, Crypto.open(sealed, passphrase))
    }

    @Test
    fun `a wrong key fails safely`() {
        val sealed = Crypto.seal(plain, passphrase)!!
        assertNull(Crypto.open(sealed, "a different key"))
    }

    @Test
    fun `no key means no sealing and no opening`() {
        assertNull(Crypto.seal(plain, ""))
        val sealed = Crypto.seal(plain, passphrase)!!
        assertNull(Crypto.open(sealed, ""))
    }

    @Test
    fun `tampered ciphertext is rejected`() {
        val obj = JSONObject(Crypto.seal(plain, passphrase)!!)
        val data = Base64.getDecoder().decode(obj.getString("data"))
        data[0] = (data[0].toInt() xor 0x01).toByte()
        obj.put("data", Base64.getEncoder().encodeToString(data))
        assertNull(Crypto.open(obj.toString(), passphrase))
    }

    @Test
    fun `every message gets a fresh salt`() {
        val a = JSONObject(Crypto.seal(plain, passphrase)!!)
        val b = JSONObject(Crypto.seal(plain, passphrase)!!)
        assertNotEquals(a.getString("salt"), b.getString("salt"))
        assertNotEquals(a.getString("iv"), b.getString("iv"))
    }

    @Test
    fun `messages sealed by the old fixed-salt version still open`() {
        // Build a wrapper exactly as version 1 senders did: fixed salt, 120000 rounds.
        val salt = Crypto.LEGACY_SALT.toByteArray(Charsets.UTF_8)
        val iv = ByteArray(12) { it.toByte() }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val key = factory.generateSecret(
            PBEKeySpec(passphrase.toCharArray(), salt, Crypto.ITERATIONS, 256)
        ).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(128, iv)
        )
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val wrapper = JSONObject().apply {
            put("v", 1)
            put("enc", "aes-256-gcm")
            put("kdf", "pbkdf2-sha256")
            put("iter", Crypto.ITERATIONS)
            put("salt", Base64.getEncoder().encodeToString(salt))
            put("iv", Base64.getEncoder().encodeToString(iv))
            put("data", Base64.getEncoder().encodeToString(data))
        }
        assertEquals(plain, Crypto.open(wrapper.toString(), passphrase))
    }

    @Test
    fun `a sealed body without a salt uses the legacy salt`() {
        // Round trip through the no-salt path: seal with the legacy salt by hand and
        // strip the salt field, then confirm open() still derives the same key.
        val salt = Crypto.LEGACY_SALT.toByteArray(Charsets.UTF_8)
        val iv = ByteArray(12) { (it * 2).toByte() }
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val key = factory.generateSecret(
            PBEKeySpec(passphrase.toCharArray(), salt, Crypto.ITERATIONS, 256)
        ).encoded
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        val data = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val wrapper = JSONObject().apply {
            put("enc", "aes-256-gcm")
            put("iter", Crypto.ITERATIONS)
            put("iv", Base64.getEncoder().encodeToString(iv))
            put("data", Base64.getEncoder().encodeToString(data))
        }
        assertEquals(plain, Crypto.open(wrapper.toString(), passphrase))
    }

    @Test
    fun `sealed envelopes are opened by Protocol`() {
        val body = Crypto.seal(
            """{"type":"call","text":"secret words","name":"Agent"}""",
            passphrase
        )!!
        val env = Protocol.parse(body, passphrase)!!
        assertEquals("secret words", env.text)
        assertEquals("Agent", env.name)
    }

    @Test
    fun `a sealed envelope with the wrong key becomes a locked call`() {
        val body = Crypto.seal("""{"type":"call","text":"secret"}""", passphrase)!!
        val env = Protocol.parse(body, "wrong key")!!
        assertEquals(Protocol.TYPE_LOCKED, env.type)
    }

    @Test
    fun `generated keys are long, grouped and unique`() {
        val a = Crypto.newKey()
        val b = Crypto.newKey()
        assertEquals(24 + 3, a.length)
        assertNotEquals(a, b)
        assertFalse(a.contains(" "))
    }

    @Test
    fun `a non-sealed body is not sealed`() {
        assertFalse(Crypto.isSealed("plain text"))
        assertFalse(Crypto.isSealed("""{"type":"call","text":"x"}"""))
        assertFalse(Crypto.isSealed("""{"enc":"aes-256-gcm"}"""))
    }
}
