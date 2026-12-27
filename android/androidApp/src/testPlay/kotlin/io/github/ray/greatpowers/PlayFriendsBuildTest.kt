package io.github.ray.greatpowers

import io.github.ray.greatpowers.bridge.GoCoreEngine
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PlayFriendsBuildTest {
    @Test
    fun releaseIdentityAndFixedEndpointMatchTheVariant() {
        assertTrue(BuildConfig.FRIENDS_FIXED_SERVER)
        assertFalse(BuildConfig.DEBUG)
        assertEquals(3, BuildConfig.VERSION_CODE)
        if (BuildConfig.BUILD_TYPE == "playQa") {
            assertEquals("com.waltzofempires.q23playqa", BuildConfig.APPLICATION_ID)
            assertEquals("0.3.0-qa", BuildConfig.VERSION_NAME)
            assertEquals("", BuildConfig.FRIENDS_HOSTED_URL)
            assertEquals(
                "https://localhost:18957/waltz",
                FriendsServer.qaLocalhost(BuildConfig.FRIENDS_QA_PORT).baseUrl,
            )
        } else {
            assertEquals("playFriends", BuildConfig.BUILD_TYPE)
            assertEquals("com.waltzofempires", BuildConfig.APPLICATION_ID)
            assertEquals("0.3.0", BuildConfig.VERSION_NAME)
            assertEquals(0, BuildConfig.FRIENDS_QA_PORT)
            assertEquals(
                "https://great-powers.xmpp.site/waltz-play",
                FriendsServer.playHosted(BuildConfig.FRIENDS_HOSTED_URL).baseUrl,
            )
        }
    }

    @Test
    fun fixedEndpointDoesNotReadOrWriteLegacyServerSettings() = runBlocking {
        val fileAccesses = mutableListOf<String>()
        val settingsFiles = object : FriendsFiles {
            override fun read(file: File): String? {
                fileAccesses += file.name
                return "usb".takeIf { file.name == "friends-server-choice" }
            }
            override fun write(file: File, value: String) {
                fileAccesses += file.name
            }
            override fun delete(file: File) {
                fileAccesses += file.name
            }
        }
        val repository = GameRepository(GoCoreEngine())
        val settings = MemoryAppSettings()
        val endpoint = FriendsServer.qaLocalhost(18957)
        for (hosted in listOf(endpoint, null)) {
            val session = FriendsSession(
                repository, settings, this, File("."), hosted, settingsFiles, inviteOnlyEndpoint = true,
            )
            assertEquals(hosted, session.server)
            assertNull(session.savedPrivateServer)
            assertFalse(session.canInvite)
            assertEquals(ServerConfigResult.FAILED, session.configureServer("", ""))
            assertEquals(ServerConfigResult.FAILED, session.useSavedPrivate())
            assertEquals(hosted, session.server)
        }
        assertTrue(fileAccesses.isEmpty())
    }
}
