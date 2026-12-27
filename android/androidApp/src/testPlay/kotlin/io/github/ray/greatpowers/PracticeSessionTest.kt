package io.github.ray.greatpowers

import io.github.ray.greatpowers.shared.model.OrderNode
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PracticeSessionTest {
    @Test
    fun officialAndQaPracticeUseSeparateFixedRoutes() {
        val play = FriendsServer.playHosted("https://great-powers.xmpp.site/waltz-play")
        val practice = checkNotNull(FriendsServer.practiceFor(play))
        assertFalse(play.isPractice)
        assertTrue(practice.isPractice)
        assertEquals("https://great-powers.xmpp.site/waltz-play", play.baseUrl)
        assertEquals("https://great-powers.xmpp.site/waltz-practice", practice.baseUrl)
        assertNotEquals(play.storageSuffix, practice.storageSuffix)
        assertNull(FriendsServer.practiceFor(FriendsServer.hosted("https://example.test/waltz")))

        val qa = FriendsServer.qaLocalhost(18957)
        val qaPractice = FriendsServer.qaPracticeLocalhost(18957)
        assertNull(FriendsServer.practiceFor(qa))
        assertTrue(qaPractice.isPractice)
        assertEquals("https://localhost:18957/waltz-practice", qaPractice.baseUrl)
        assertNotEquals(qa.storageSuffix, qaPractice.storageSuffix)
    }

    @Test
    fun practiceAcceptsTheFixedHostAndFranceOnly() {
        requirePracticeHost(room(people = listOf("England")))
        requirePracticeHost(room(people = listOf("England", "France"), running = true))

        assertThrows(IllegalStateException::class.java) {
            requirePracticeHost(room(people = listOf("England", "Germany")))
        }
        assertThrows(IllegalStateException::class.java) {
            requirePracticeHost(room(people = listOf("England", "France", "Germany")))
        }
        assertThrows(IllegalStateException::class.java) {
            requirePracticeHost(room(people = listOf("England", "France"), host = "France"))
        }
        assertThrows(IllegalStateException::class.java) {
            requirePracticeHost(room(people = listOf("England", "France"), minutes = 60))
        }
        assertThrows(IllegalStateException::class.java) {
            requirePracticeHost(room(people = listOf("England"), running = true))
        }
        assertThrows(IllegalStateException::class.java) {
            requirePracticeHost(room(people = listOf("England", "France"), running = true, inviteCode = "ABCDEFGH"))
        }
    }

    private fun room(
        people: List<String>,
        host: String = "England",
        minutes: Int = 5,
        running: Boolean = false,
        inviteCode: String = "",
    ): Snapshot {
        val id = "a".repeat(32)
        val phase = PhaseDto(1901, "Spring", "Movement")
        return Snapshot(
            id = id,
            status = if (running) "running" else "waiting",
            code = if (running) "" else "ABCDEFGH",
            expiresAt = 1L,
            step = 0,
            deadline = if (running) 1L else 0L,
            ready = false,
            opponentReady = false,
            state = StateDto(
                id, "classical", 1L, "England", phase, emptyList(), emptyList(), emptyMap(),
                emptyMap(), emptyMap(), emptyMap(), emptyMap(), "", false, false,
            ),
            legal = OrderTreeDto("England", phase, 0, 0, OrderNode(emptyMap())),
            last = null,
            phaseMinutes = minutes,
            people = people,
            inviteCode = inviteCode,
            table = TableState(
                host, "", "", missLimit(minutes), 0, people, emptyList(), emptyList(), emptyList(),
            ),
        )
    }
}
