package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.ExpandedCreateForm
import io.github.ray.greatpowers.ExpandedLobby
import io.github.ray.greatpowers.FriendsApi
import io.github.ray.greatpowers.FriendsFiles
import io.github.ray.greatpowers.FriendsServer
import io.github.ray.greatpowers.FriendsSession
import io.github.ray.greatpowers.RoomCreateOptions
import io.github.ray.greatpowers.TinkChatCipher
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.pickerVariants
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue

@OptIn(ExperimentalTestApi::class)
class ExpandedLobbyUiTest {
    private val onlineIds = listOf(
        "classical", "classical-fva", "classical-gvi", "coldwar", "ancientmediterranean", "civilwar",
        "wwii", "southamerica4", "northseawars", "treatyofverdun", "hundred", "atlanticcolonies",
    )

    @Test
    fun playGuestCanCopyOnlyInstallationCodeAndApprovedHostGetsTheFullForm() {
        val fixtureDir = System.getProperty("waltz.hosted.fixture")
        assumeTrue("Supply the local Play TLS fixture", fixtureDir != null && Files.isRegularFile(Path.of(fixtureDir).resolve("play-enabled")))
        val scratch = Files.createTempDirectory("waltz-play-host-ui-")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core"))))
        val priorLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            val owners = Files.createFile(scratch.resolve("owners"), PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
            HostedLobbyFixture(Path.of(checkNotNull(fixtureDir)), scratch, play = true, ownersFile = owners).use { server ->
                val files = DesktopFriendsFiles(File("unused-on-posix"), windows = false)
                val vault = object : ChatVault {
                    override fun read(scope: ChatVaultScope): ByteArray? = error("Lobby must not read chat secrets")
                    override fun write(scope: ChatVaultScope, opaqueState: ByteArray) = error("Lobby must not create chat keys")
                }
                val session = FriendsSession(
                    GameRepository(engine), MemoryAppSettings(start = false), scope, scratch.resolve("player").toFile(),
                    FriendsServer.hosted(server.url), files, files, chat = ChatDependencies(TinkChatCipher, vault), inviteOnlyEndpoint = true,
                )
                var copied: String? = null
                session.refresh()
                runSkikoComposeUiTest(Size(1180f, 760f), Density(1f)) {
                    setContent {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            ExpandedLobby(session, copyInstallationCode = {
                                copied = it
                                true
                            })
                        }
                    }
                    waitUntilAtLeastOneExists(hasTestTag("expanded:host-help"), 10_000)
                    val beforeHelp = server.requests.get()
                    onNodeWithTag("expanded:invite").assertDoesNotExist()
                    onNodeWithTag("expanded:code").assertExists()
                    onNodeWithTag("expanded:host-help").performClick()
                    onNodeWithText("closed test organizer", substring = true).assertExists()
                    onNodeWithTag("expanded:installation-code").assertDoesNotExist()
                    onNodeWithTag("expanded:show-installation-code").performClick()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:installation-code"), 10_000)
                    assertNull(copied)
                    onNodeWithTag("expanded:copy-installation-code").performClick()
                    val fingerprint = onNodeWithTag("expanded:installation-code").fetchSemanticsNode().config[SemanticsProperties.Text].single().text
                    assertTrue(fingerprint.matches(Regex("[0-9a-f]{64}")))
                    assertEquals(fingerprint, copied)
                    assertEquals(beforeHelp, server.requests.get(), "showing and copying the fingerprint are local")
                    onNodeWithTag("expanded:host-help").performClick()
                    onNodeWithTag("expanded:host-help").performClick()
                    onNodeWithTag("expanded:installation-code").assertDoesNotExist()

                    Files.writeString(owners, "$fingerprint\n")
                    server.restart()
                    session.refresh()
                    waitUntilAtLeastOneExists(hasTestTag("expanded:invite"), 10_000)
                    onNodeWithTag("expanded:host-help").assertDoesNotExist()
                    onNodeWithTag("expanded:invite").performClick()
                    onNodeWithTag("expanded:map").performClick()
                    onNodeWithTag("expanded:variant:classical").performScrollTo().performClick()
                    onNodeWithTag("expanded:nation:England").performScrollTo().performClick()
                    onNodeWithTag("expanded:duration:60").performScrollTo().performClick()
                    onNodeWithTag("expanded:create").assertIsEnabled()
                }
            }
        } finally {
            Locale.setDefault(priorLocale)
            scope.cancel()
            runBlocking { engine.close() }
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun offlineMapsAreRejectedBeforeTouchingLocalStateOrNetwork() {
        val files = object : FriendsFiles {
            override fun read(file: File): String? = error("create touched local state")
            override fun write(file: File, value: String) = error("create wrote local state")
            override fun delete(file: File) = error("create deleted local state")
        }
        val api = FriendsApi(File("."), FriendsServer.parse("", ""), files, files)
        for ((variant, nation) in listOf("veyrnel" to "Seymora", "sengoku8" to "Asakura", "middleearth" to "Gondor")) {
            val error = assertFailsWith<IllegalArgumentException> { api.create(RoomCreateOptions(variant, nation, 5)) }
            assertEquals("Unsupported online map", error.message)
        }
    }

    @Test
    fun chooseMapPowerAndTimeWithRoomToScrollOnBothWidths() {
        val executable = Path.of(checkNotNull(System.getProperty("waltz.core")))
        val engine = SidecarEngine(executable)
        try {
            val variants = runBlocking { GameRepository(engine).variants() }
            val offline = pickerVariants(variants, allMaps = true)
            assertEquals(onlineIds + listOf("veyrnel", "sengoku8"), offline.map { it.id })
            val map = offline.single { it.id == "atlanticcolonies" }
            listOf(Size(1180f, 760f), Size(360f, 420f)).forEach { size ->
                var created: RoomCreateOptions? = null
                runSkikoComposeUiTest(size, Density(1f)) {
                    setContent {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            ExpandedCreateForm(variants, busy = false, { created = it }, {})
                        }
                    }
                    onNodeWithTag("expanded:map").performClick()
                    val prefix = "expanded:variant:"
                    val tags = onAllNodes(androidx.compose.ui.test.SemanticsMatcher("online map") { node ->
                        node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true
                    }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }
                    assertEquals(onlineIds, tags)
                    onNodeWithTag("expanded:variant:${map.id}").performScrollTo().performClick()
                    onNodeWithTag("expanded:nation:${map.nations[1]}").performScrollTo().performClick()
                    onNodeWithTag("expanded:duration:60").performScrollTo().performClick()
                    onNodeWithTag("expanded:create").performScrollTo().performClick()
                    assertEquals(RoomCreateOptions(map.id, map.nations[1], 60), created)
                }
            }
        } finally {
            runBlocking { engine.close() }
        }
    }
}
