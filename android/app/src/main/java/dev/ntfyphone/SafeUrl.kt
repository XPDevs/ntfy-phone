package dev.ntfyphone

import java.net.InetAddress
import java.net.URL
import java.util.Locale

/**
 * Guardrails for URLs that arrive from an untrusted topic.
 *
 * The caller photo is a URL chosen by whoever can publish to the topic, and the phone
 * downloads it from inside the user's network. Without checks that is a server-side
 * request forgery hole: `http://192.168.1.1/...` or `http://127.0.0.1:8080/...` would
 * let a stranger probe the LAN or the phone itself.
 *
 * Rules enforced here:
 *   - https only (a plain http avatar is refused, never silently downgraded),
 *   - no embedded credentials,
 *   - no localhost, .local, .internal or .home.arpa names,
 *   - every resolved address must be public unicast: loopback, private, link-local,
 *     carrier-grade NAT, multicast, documentation and reserved ranges are refused,
 *   - IPv4-mapped IPv6 addresses are unwrapped and checked as IPv4.
 *
 * A redirect is revalidated by [CallerImage] with the same rules on every hop, so an
 * allowed host cannot bounce the download into the LAN.
 */
object SafeUrl {

    data class Approved(val url: URL, val addresses: List<InetAddress>)

    private val BLOCKED_NAMES = listOf(
        "localhost",
        "localhost.localdomain",
        "metadata.google.internal"
    )
    private val BLOCKED_SUFFIXES = listOf(
        ".localhost",
        ".local",
        ".localdomain",
        ".internal",
        ".home.arpa",
        ".in-addr.arpa",
        ".ip6.arpa"
    )

    /** The parsed, resolved URL, or null when it must not be fetched. */
    fun validate(raw: String): Approved? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > Protocol.MAX_AVATAR_CHARS) return null
        if (text.any { it == '\u0000' || it == '\n' || it == '\r' }) return null
        val url = runCatching { URL(text) }.getOrNull() ?: return null
        if (!url.protocol.equals("https", ignoreCase = true)) return null
        if (url.userInfo != null) return null
        val host = url.host?.trim()?.trim('[', ']')?.lowercase(Locale.US).orEmpty()
        if (host.isEmpty()) return null
        if (isBlockedHostName(host)) return null
        val addresses = runCatching { InetAddress.getAllByName(host) }.getOrNull() ?: return null
        if (addresses.isEmpty()) return null
        if (addresses.any { isBlockedAddress(it) }) return null
        return Approved(url, addresses.toList())
    }

    fun isBlockedHostName(host: String): Boolean {
        val name = host.trim().trim('[', ']').lowercase(Locale.US).trimEnd('.')
        if (name.isEmpty()) return true
        if (BLOCKED_NAMES.contains(name)) return true
        return BLOCKED_SUFFIXES.any { name.endsWith(it) }
    }

    /** True for any address a public avatar must never point at. */
    fun isBlockedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        if (bytes.size == 16) {
            if (isIpv4Mapped(bytes)) {
                return isBlockedV4(bytes.copyOfRange(12, 16))
            }
            // Unique local addresses (fc00::/7), documentation (2001:db8::/32) and the
            // deprecated IPv4-compatible block (::/96) are never public services.
            if ((bytes[0].toInt() and 0xFE) == 0xFC) return true
            // Byte is signed: mask before comparing with 0x80..0xFF constants.
            if ((bytes[0].toInt() and 0xFF) == 0x20 &&
                (bytes[1].toInt() and 0xFF) == 0x01 &&
                (bytes[2].toInt() and 0xFF) == 0x0D &&
                (bytes[3].toInt() and 0xFF) == 0xB8
            ) {
                return true
            }
            if (bytes.take(12).all { it.toInt() == 0 }) return true
            return false
        }
        if (bytes.size != 4) return true
        return isBlockedV4(bytes)
    }

    private fun isIpv4Mapped(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return false
        if (bytes.take(10).any { it.toInt() != 0 }) return false
        return bytes[10].toInt() == 0xFF && bytes[11].toInt() == 0xFF
    }

    private fun isBlockedV4(bytes: ByteArray): Boolean {
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        val d = bytes[3].toInt() and 0xFF
        return when {
            a == 0 -> true                                  // 0.0.0.0/8
            a == 10 -> true                                 // 10.0.0.0/8
            a == 100 && b in 64..127 -> true                // 100.64.0.0/10 CGNAT
            a == 127 -> true                                // loopback
            a == 169 && b == 254 -> true                    // link-local
            a == 172 && b in 16..31 -> true                 // 172.16.0.0/12
            a == 192 && b == 0 && c == 0 -> true            // 192.0.0.0/24
            a == 192 && b == 0 && c == 2 -> true            // documentation
            a == 192 && b == 168 -> true                    // private
            a == 198 && b in 18..19 -> true                 // benchmarking
            a == 198 && b == 51 && c == 100 -> true         // documentation
            a == 203 && b == 0 && c == 113 -> true          // documentation
            a >= 224 -> true                                // multicast + reserved
            a == 255 && b == 255 && c == 255 && d == 255 -> true
            else -> false
        }
    }
}

/** Detects the image formats Android can decode, from the first bytes of the body. */
object ImageSniffer {
    fun isImage(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte() &&
            bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte()
        val jpeg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() &&
            bytes[2] == 0xFF.toByte()
        val gif = bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == '8'.code.toByte()
        val webp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        return png || jpeg || gif || webp
    }
}
