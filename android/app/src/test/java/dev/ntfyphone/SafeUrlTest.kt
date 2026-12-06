package dev.ntfyphone

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class SafeUrlTest {

    private fun blocked(ip: String): Boolean =
        SafeUrl.isBlockedAddress(InetAddress.getByName(ip))

    @Test
    fun `loopback private and link-local addresses are blocked`() {
        assertTrue(blocked("127.0.0.1"))
        assertTrue(blocked("127.1.2.3"))
        assertTrue(blocked("10.1.2.3"))
        assertTrue(blocked("172.16.0.1"))
        assertTrue(blocked("172.31.255.255"))
        assertTrue(blocked("192.168.1.1"))
        assertTrue(blocked("169.254.169.254"))
        assertTrue(blocked("0.0.0.0"))
        assertTrue(blocked("100.64.0.1"))
        assertTrue(blocked("198.18.0.1"))
        assertTrue(blocked("192.0.2.10"))
        assertTrue(blocked("224.0.0.1"))
        assertTrue(blocked("255.255.255.255"))
    }

    @Test
    fun `loopback and local IPv6 addresses are blocked`() {
        assertTrue(blocked("::1"))
        assertTrue(blocked("::"))
        assertTrue(blocked("fe80::1"))
        assertTrue(blocked("fc00::1"))
        assertTrue(blocked("fd12:3456::1"))
        assertTrue(blocked("2001:db8::1"))
        assertTrue(blocked("ff02::1"))
        assertTrue(blocked("::ffff:127.0.0.1"))
        assertTrue(blocked("::ffff:10.0.0.1"))
        // Transition ranges can carry private IPv4 or bypass the v4 checks entirely.
        assertTrue(blocked("64:ff9b::7f00:1"))
        assertTrue(blocked("64:ff9b:1::1"))
        assertTrue(blocked("2002:7f00:1::1"))
        assertTrue(blocked("2001::1"))
        assertTrue(blocked("2001:2::1"))
        assertTrue(blocked("2001:10::1"))
        assertTrue(blocked("3fff::1"))
        assertTrue(blocked("100::1"))
    }

    @Test
    fun `public addresses are allowed`() {
        assertFalse(blocked("8.8.8.8"))
        assertFalse(blocked("1.1.1.1"))
        assertFalse(blocked("93.184.216.34"))
        assertFalse(blocked("2606:4700:4700::1111"))
    }

    @Test
    fun `plain http is refused`() {
        assertNull(SafeUrl.validate("http://example.com/a.png"))
        assertNull(SafeUrl.validate("ftp://example.com/a.png"))
        assertNull(SafeUrl.validate("file:///etc/passwd"))
    }

    @Test
    fun `private destinations are refused`() {
        assertNull(SafeUrl.validate("https://127.0.0.1/a.png"))
        assertNull(SafeUrl.validate("https://[::1]/a.png"))
        assertNull(SafeUrl.validate("https://192.168.1.10/a.png"))
        assertNull(SafeUrl.validate("https://169.254.169.254/latest/meta-data"))
        assertNull(SafeUrl.validate("https://100.64.0.1/a.png"))
        assertNull(SafeUrl.validate("https://[fe80::1]/a.png"))
        assertNull(SafeUrl.validate("https://[::ffff:127.0.0.1]/a.png"))
    }

    @Test
    fun `local names are refused`() {
        assertNull(SafeUrl.validate("https://localhost/a.png"))
        assertNull(SafeUrl.validate("https://printer.local/a.png"))
        assertNull(SafeUrl.validate("https://router.internal/a.png"))
        assertNull(SafeUrl.validate("https://nas.home.arpa/a.png"))
    }

    @Test
    fun `embedded credentials are refused`() {
        assertNull(SafeUrl.validate("https://user:pass@8.8.8.8/a.png"))
    }

    @Test
    fun `a public https address is approved`() {
        val approved = SafeUrl.validate("https://8.8.8.8/a.png")
        assertNotNull(approved)
        assertTrue(approved!!.addresses.isNotEmpty())
    }

    @Test
    fun `host names are checked before resolution`() {
        assertTrue(SafeUrl.isBlockedHostName("localhost"))
        assertTrue(SafeUrl.isBlockedHostName("LOCALHOST."))
        assertTrue(SafeUrl.isBlockedHostName("printer.local"))
        assertFalse(SafeUrl.isBlockedHostName("example.com"))
        assertFalse(SafeUrl.isBlockedHostName("8.8.8.8"))
    }

    @Test
    fun `only real image signatures pass`() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
            0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D)
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0, 0x10, 0x4A, 0x46, 0x49, 0x46, 0, 1)
        val gif = "GIF89a000000".toByteArray()
        val webp = byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
            'F'.code.toByte(), 0x24, 0, 0, 0, 'W'.code.toByte(), 'E'.code.toByte(),
            'B'.code.toByte(), 'P'.code.toByte())
        val html = "<html><body>no</body>".toByteArray()
        assertTrue(ImageSniffer.isImage(png))
        assertTrue(ImageSniffer.isImage(jpeg))
        assertTrue(ImageSniffer.isImage(gif))
        assertTrue(ImageSniffer.isImage(webp))
        assertFalse(ImageSniffer.isImage(html))
        assertFalse(ImageSniffer.isImage(byteArrayOf(1, 2, 3)))
    }
}
