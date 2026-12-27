package io.github.ray.greatpowers

import java.security.MessageDigest

internal class FriendsServer private constructor(
    val baseUrl: String,
    val isLoopback: Boolean,
    internal val accessKey: String,
    val isHosted: Boolean = false,
    val isPractice: Boolean = false,
) {
    internal val storageSuffix =
        if (isLoopback) "" else MessageDigest.getInstance("SHA-256")
            .digest((if (isHosted) "hosted:" + baseUrl else baseUrl).encodeToByteArray())
            .joinToString("", prefix = "-") { "%02x".format(it) }

    companion object {
        private const val INVALID = "invalid server configuration"
        private const val LOOPBACK_URL = "http://127.0.0.1:18765"
        private const val PLAY_URL = "https://great-powers.xmpp.site/waltz-play"
        private const val PRACTICE_URL = "https://great-powers.xmpp.site/waltz-practice"
        private val KEY = Regex("[0-9a-f]{64}")
        private val LABEL = Regex("[a-z0-9](?:[a-z0-9-]*[a-z0-9])?")

        fun parse(address: String, accessKey: String): FriendsServer {
            if ((address.isEmpty() || address == LOOPBACK_URL) && accessKey.isEmpty()) {
                return FriendsServer(LOOPBACK_URL, true, "")
            }
            if (!KEY.matches(accessKey)) invalid()
            return FriendsServer(parseHttpsOrigin(address), false, accessKey)
        }

        fun hosted(address: String): FriendsServer {
            val endpoint = address.removeSuffix("/")
            if (endpoint.endsWith("/")) invalid()
            val origin = endpoint.removeSuffix("/waltz")
            if (origin.endsWith("/")) invalid()
            val prefix = if (endpoint == origin) "" else "/waltz"
            return FriendsServer(parseHttpsOrigin(origin) + prefix, false, "", isHosted = true)
        }

        fun qaLocalhost(port: Int): FriendsServer {
            require(port in 1..65535)
            return FriendsServer("https://localhost:$port/waltz", false, "", isHosted = true)
        }

        fun playHosted(address: String): FriendsServer {
            require(address == PLAY_URL) { INVALID }
            return FriendsServer(address, false, "", isHosted = true)
        }

        fun practiceFor(play: FriendsServer): FriendsServer? {
            if (!play.isHosted || play.baseUrl != PLAY_URL) return null
            return FriendsServer(PRACTICE_URL, false, "", isHosted = true, isPractice = true)
        }

        fun qaPracticeLocalhost(port: Int): FriendsServer {
            require(port in 1..65535)
            return FriendsServer("https://localhost:$port/waltz-practice", false, "", isHosted = true, isPractice = true)
        }

        private fun parseHttpsOrigin(address: String): String {
            if (address.any { it.code < 0x21 || it.code > 0x7e }) invalid()
            if (!address.startsWith("https://")) invalid()
            var rest = address.removePrefix("https://")
            if (rest.endsWith("/")) rest = rest.dropLast(1)
            if (rest.isEmpty() || rest.any { it == '/' || it == '?' || it == '#' || it == '@' || it == '\\' || it == '%' }) invalid()

            val colonParts = rest.split(':')
            if (colonParts.size > 2) invalid()
            val host = colonParts[0]
            val port: Int? =
                if (colonParts.size == 2) {
                    val portText = colonParts[1]
                    if (portText.isEmpty() || portText.any { !it.isDigit() }) invalid()
                    if (portText.length > 1 && portText[0] == '0') invalid()
                    val parsedPort = portText.toIntOrNull() ?: invalid()
                    if (parsedPort !in 1..65535) invalid()
                    parsedPort
                } else {
                    null
                }
            if (host.length !in 1..253) invalid()
            val lowerHost = host.lowercase()
            // ASCII was checked above, so lowercase() is locale-independent for A-Z here.
            if (lowerHost.any { !(it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-') }) invalid()
            val labels = lowerHost.split('.')
            if (labels.size < 2) invalid()
            if (labels.any { it.length !in 1..63 || !LABEL.matches(it) }) invalid()
            // Require a DNS name, including punycode, rather than a numeric address.
            if (labels.last().first() !in 'a'..'z') invalid()
            return if (port == null || port == 443) "https://$lowerHost" else "https://$lowerHost:$port"
        }

        private fun invalid(): Nothing = throw IllegalArgumentException(INVALID)
    }
}
