package io.github.ray.greatpowers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FriendsServerTest {
    private val key = "0123456789abcdef".repeat(4)
    private val otherKey = "fedcba9876543210".repeat(4)

    @Test
    fun loopbackDefaults() {
        for (address in listOf("", "http://127.0.0.1:18765")) {
            val server = FriendsServer.parse(address, "")
            assertEquals("http://127.0.0.1:18765", server.baseUrl)
            assertTrue(server.isLoopback)
            assertEquals("", server.storageSuffix)
        }
    }

    @Test
    fun remoteCanonicalization() {
        assertEquals(
            "https://example.com",
            FriendsServer.parse("https://Example.COM/", key).baseUrl,
        )
        assertEquals(
            "https://example.com",
            FriendsServer.parse("https://example.com:443/", key).baseUrl,
        )
        assertEquals(
            "https://play.example.com:8443",
            FriendsServer.parse("https://PLAY.example.com:8443", key).baseUrl,
        )
        assertFalse(FriendsServer.parse("https://example.com", key).isLoopback)
    }

    @Test
    fun rejectsInvalidAddressesAndKeys() {
        val addresses =
            listOf(
                "http://example.com",
                "http://127.0.0.1:18765/",
                "http://127.0.0.1:18765 ",
                "https://127.0.0.1",
                "https://127.0.0.1:8443",
                "https://[::1]",
                "https://user@example.com",
                "https://user:pass@example.com",
                "https://example.com/path",
                "https://example.com//",
                "https://example.com?x=1",
                "https://example.com#fragment",
                "https://example.com:0",
                "https://example.com:65536",
                "https://example.com:abc",
                "https://example.com:",
                "https://example.com:0443",
                "https://example.com:-1",
                "https://exam ple.com",
                " https://example.com",
                "https://example.com ",
                "https://-example.com",
                "https://example-.com",
                "https://example..com",
                "https://.example.com",
                "https://example.com.",
                "https://exam_ple.com",
                "https://münchen.de",
                "https://example.com\\@evil.com",
                "https://exa%6dple.com",
                "https://localhost",
                "https://example.123",
                "https://" + "a".repeat(64) + ".com",
                "HTTPS://example.com",
                "//example.com",
                "example.com",
                "https://",
                "https://example.com:443:8443",
            )
        for (address in addresses) {
            assertInvalid(address, key)
        }
        assertInvalid("https://example.com", "")
        assertInvalid("https://example.com", key.dropLast(1))
        assertInvalid("https://example.com", key + "0")
        assertInvalid("https://example.com", key.uppercase())
        assertInvalid("https://example.com", "g".repeat(64))
        assertInvalid("", key)
        assertInvalid("http://127.0.0.1:18765", key)
    }

    @Test
    fun hostedHasAnExplicitPrefixAndSeparateIdentity() {
        val hosted = FriendsServer.hosted("https://Example.COM:443/waltz/")
        assertEquals("https://example.com/waltz", hosted.baseUrl)
        assertTrue(hosted.isHosted)
        assertEquals("", hosted.accessKey)
        val custom = FriendsServer.parse("https://example.com", key)
        val sameHost = FriendsServer.hosted("https://example.com")
        assertFalse(custom.isHosted)
        assertNotEquals(custom.storageSuffix, sameHost.storageSuffix)
        assertNotEquals(hosted.storageSuffix, sameHost.storageSuffix)
    }

    @Test
    fun hostedRejectsPathsAndCredentials() {
        for (url in listOf(
            "http://example.com/waltz",
            "https://user@example.com/waltz",
            "https://example.com/other",
            "https://example.com//waltz",
            "https://example.com/waltz//",
            "https://example.com/waltz?key=example",
            "https://example.com/waltz#invite",
                "https://localhost:18957/waltz",
        )) {
            try {
                FriendsServer.hosted(url)
                fail("expected hosted address rejection")
            } catch (e: IllegalArgumentException) {
                assertEquals("invalid server configuration", e.message)
            }
        }
    }

    @Test
    fun qaLocalhostUsesOnlyTlsAndASeparateIdentity() {
        val server = FriendsServer.qaLocalhost(18957)
        assertEquals("https://localhost:18957/waltz", server.baseUrl)
        assertTrue(server.isHosted)
        assertFalse(server.isLoopback)
        assertNotEquals("", server.storageSuffix)
    }

    private fun assertInvalid(address: String, accessKey: String) {
        try {
            FriendsServer.parse(address, accessKey)
            fail("expected rejection for address")
        } catch (e: IllegalArgumentException) {
            assertEquals("invalid server configuration", e.message)
            if (accessKey.isNotEmpty()) assertFalse(e.message!!.contains(accessKey))
        }
    }

    @Test
    fun secretIsNotExposedInToString() {
        val server = FriendsServer.parse("https://example.com:8443", key)
        assertFalse(server.toString().contains(key))
        assertFalse(server.toString().contains(otherKey))
    }

    @Test
    fun storageIsScopedByCanonicalOrigin() {
        val a = FriendsServer.parse("https://Example.COM:443/", key)
        val sameOrigin = FriendsServer.parse("https://example.com", otherKey)
        val b = FriendsServer.parse("https://other.example.com", key)
        val c = FriendsServer.parse("https://example.com:8443", key)
        val loopback = FriendsServer.parse("", "")
        assertEquals(a.storageSuffix, sameOrigin.storageSuffix)
        assertNotEquals(a.storageSuffix, b.storageSuffix)
        assertNotEquals(a.storageSuffix, c.storageSuffix)
        assertNotEquals(a.storageSuffix, loopback.storageSuffix)
        for (server in listOf(a, sameOrigin, b, c)) {
            assertTrue(server.storageSuffix.matches(Regex("-[a-f0-9]{64}")))
            assertFalse(server.storageSuffix.contains(key))
        }
    }
}
