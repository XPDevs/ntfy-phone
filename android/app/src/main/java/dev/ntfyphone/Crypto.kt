package dev.ntfyphone

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Optional end-to-end encryption for call payloads.
 *
 * ntfy is a public relay: a topic is the only thing standing between a message and
 * anyone who knows or guesses it. When both ends share a call key, the whole envelope
 * travels sealed with AES-256-GCM, so the relay only ever sees ciphertext. The caller
 * name, the reason, the spoken text and the session id are all inside the seal.
 *
 * The key is a passphrase typed by the user; it is stretched with PBKDF2-HMAC-SHA256
 * using the salt and iteration count carried in the wrapper, so the Python sender and
 * the phone derive the same key.
 *
 * Every sealed message carries a fresh 16-byte random salt. The old fixed salt
 * `ntfy-phone-v1` is still accepted when opening a message that has none, so
 * messages sealed by older versions keep opening. New messages never use it.
 *
 * Wire format (one JSON object, no plaintext fields outside it):
 *
 *   {"v":1,"enc":"aes-256-gcm","kdf":"pbkdf2-sha256","iter":120000,
 *    "salt":"<base64 16 random bytes>","iv":"<base64 12 bytes>",
 *    "data":"<base64 ciphertext+tag>"}
 *
 * A phone with no key ignores a sealed message instead of ringing with garbage, and
 * an unsealed message still rings as before. A wrong key fails the GCM tag check, so
 * a message is never silently mis-decrypted.
 */
object Crypto {
    const val ENC = "aes-256-gcm"
    const val KDF = "pbkdf2-sha256"
    const val ITERATIONS = 120_000

    /** The salt used by version 1 senders, accepted but never generated any more. */
    const val LEGACY_SALT = "ntfy-phone-v1"

    private const val KEY_BITS = 256
    private const val IV_BYTES = 12
    private const val SALT_BYTES = 16
    private const val TAG_BITS = 128
    // Reject a weakened KDF from an untrusted sender rather than honouring it.
    private const val MIN_ITERATIONS = 100_000
    // A hostile sender must not be able to freeze the UI with a huge PBKDF2 count.
    // Five times the current 120 000 still leaves room for a future increase.
    private const val MAX_ITERATIONS = 600_000
    private const val MAX_SEALED_CHARS = 256 * 1024
    private const val MIN_SALT_BYTES = 8
    private const val MAX_SALT_BYTES = 64

    private val random = SecureRandom()

    /** True when this body is a sealed envelope rather than a readable one. */
    fun isSealed(body: String): Boolean =
        body.length <= MAX_SEALED_CHARS && runCatching {
            val obj = JSONObject(body.trim())
            obj.has("enc") && obj.optString("data").isNotEmpty()
        }.getOrDefault(false)

    /** The sealed envelope, or null when there is no key or the platform refuses. */
    fun seal(plain: String, passphrase: String): String? {
        if (passphrase.isBlank()) return null
        return try {
            val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
            val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                derive(passphrase, salt, ITERATIONS),
                GCMParameterSpec(TAG_BITS, iv)
            )
            val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            JSONObject().apply {
                put("v", 1)
                put("enc", ENC)
                put("kdf", KDF)
                put("iter", ITERATIONS)
                put("salt", b64(salt))
                put("iv", b64(iv))
                put("data", b64(sealed))
            }.toString()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * The plaintext envelope, or null when there is no key, the key is wrong, or the
     * message was tampered with. GCM authentication is what makes null meaningful: a
     * wrong key cannot silently produce garbage text.
     */
    fun open(body: String, passphrase: String): String? {
        if (passphrase.isBlank()) return null
        if (body.length > MAX_SEALED_CHARS) return null
        return try {
            val obj = JSONObject(body.trim())
            val iterations = obj.optInt("iter", ITERATIONS)
                .coerceIn(MIN_ITERATIONS, MAX_ITERATIONS)
            // A sender may omit the salt (older builds did); the legacy salt then applies.
            val salt = unb64(obj.optString("salt"))
                .takeIf { it.size in MIN_SALT_BYTES..MAX_SALT_BYTES }
                ?: LEGACY_SALT.toByteArray(Charsets.UTF_8)
            val iv = unb64(obj.optString("iv"))
            val data = unb64(obj.optString("data"))
            if (iv.size != IV_BYTES || data.isEmpty()) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                derive(passphrase, salt, iterations),
                GCMParameterSpec(TAG_BITS, iv)
            )
            String(cipher.doFinal(data), Charsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    /** A fresh key the user can copy to the sender: grouped, easy to read out. */
    fun newKey(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val raw = buildString { repeat(24) { append(alphabet[random.nextInt(alphabet.length)]) } }
        return raw.chunked(6).joinToString("-")
    }

    private fun derive(passphrase: String, salt: ByteArray, iterations: Int): SecretKey {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun unb64(value: String): ByteArray =
        if (value.isBlank()) ByteArray(0)
        else runCatching { Base64.getDecoder().decode(value) }.getOrDefault(ByteArray(0))
}
