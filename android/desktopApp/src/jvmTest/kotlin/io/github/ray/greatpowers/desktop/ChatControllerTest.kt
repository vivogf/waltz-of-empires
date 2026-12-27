package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.ApiFailure
import io.github.ray.greatpowers.ChatEntry
import io.github.ray.greatpowers.ChatCipher
import io.github.ray.greatpowers.ChatCipherContext
import io.github.ray.greatpowers.ChatCipherSession
import io.github.ray.greatpowers.ChatController
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatEnvelope
import io.github.ray.greatpowers.ChatIssue
import io.github.ray.greatpowers.ChatOutgoing
import io.github.ray.greatpowers.ChatPage
import io.github.ray.greatpowers.ChatPhase
import io.github.ray.greatpowers.ChatTarget
import io.github.ray.greatpowers.ChatTransport
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.shared.ui.LocalTestInsets
import java.io.IOException
import java.util.Locale
import java.util.UUID
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ChatControllerTest {
    @Test
    fun moderatorRestrictionSurvivesConnectionLossAndRecovery() = runBlocking {
        val fixture = Fixture()
        val chat = fixture.confirmedFirst()
        fixture.relay.postProblem = ApiFailure(403, "chat_blocked")
        assertFalse(chat.send("blocked"))
        assertEquals(ChatIssue.Moderated, chat.ui.value.sendingRestriction)
        assertFalse(chat.ui.value.pending)

        fixture.relay.failRead = true
        assertFalse(chat.refresh())
        assertFalse(chat.ui.value.canSend)
        fixture.relay.failRead = false
        assertTrue(chat.refresh())
        assertEquals(ChatIssue.Moderated, chat.ui.value.sendingRestriction)
        assertFalse(chat.send("still blocked"))
        assertEquals(1, fixture.relay.posts.size)
    }

    @Test
    fun verificationGatesSendAndKeepsDeliberateRetryExactAcrossRestart() = runBlocking {
        val fixture = Fixture()
        var first = fixture.connect(0)
        var second = fixture.connect(1)
        first.refresh()
        second.refresh()
        first.refresh()
        assertEquals(ChatPhase.Verify, first.ui.value.phase)
        assertEquals(first.ui.value.code, second.ui.value.code)
        assertFalse(first.send("private message"))
        assertFalse(first.confirm("000000000000"))
        assertEquals(ChatIssue.WrongCode, first.ui.value.issue)
        assertTrue(fixture.relay.posts.isEmpty())
        assertTrue(first.confirm(assertNotNull(first.ui.value.code)))

        fixture.relay.dropBeforeDelivery = true
        assertFalse(first.send("private message"))
        assertTrue(first.ui.value.pending)
        val attempt = fixture.relay.posts.single()
        assertFalse(attempt.body.contains("private message"))
        assertFalse(fixture.vault.values.any { it.decodeToString().contains("private message") })

        first = fixture.connect(0)
        first.refresh()
        assertEquals(ChatPhase.Ready, first.ui.value.phase)
        assertTrue(first.ui.value.canRetry)
        assertEquals(listOf(attempt), fixture.relay.posts, "reopen did not retry automatically")
        assertTrue(first.retry())
        assertEquals(listOf(attempt, attempt), fixture.relay.posts)
        assertEquals("private message", first.ui.value.messages.single().text)

        second.refresh()
        assertTrue(second.ui.value.messages.isEmpty(), "the peer has not verified the code")
        assertTrue(second.confirm(assertNotNull(second.ui.value.code)))
        second.refresh()
        assertEquals("private message", second.ui.value.messages.single().text)
        second = fixture.connect(1)
        second.refresh()
        assertEquals("private message", second.ui.value.messages.single().text)
    }

    @Test
    fun aChangedPeerKeyLocksEvenBeforeTheUserConfirmsTheCode() = runBlocking {
        val fixture = Fixture()
        val first = fixture.connect(0)
        first.refresh()
        fixture.connect(1).refresh()
        first.refresh()
        assertEquals(ChatPhase.Verify, first.ui.value.phase)
        fixture.relay.keys[1] = Base64.Default.encode(byteArrayOf(44))
        val reopened = fixture.connect(0)
        reopened.refresh()
        assertEquals(ChatPhase.Blocked, reopened.ui.value.phase)
        assertFalse(reopened.send("must stay here"))
        assertTrue(fixture.relay.posts.isEmpty())
        fixture.relay.keys[1] = Base64.Default.encode(byteArrayOf(2))
        val reopenedAgain = fixture.connect(0)
        reopenedAgain.refresh()
        assertEquals(ChatPhase.Blocked, reopenedAgain.ui.value.phase)
    }

    @Test
    fun roomSeatOrPacketMismatchNeverShowsText() = runBlocking {
        val wrongRoom = Fixture()
        wrongRoom.relay.reportRoom = "g2"
        val a = wrongRoom.connect(0)
        a.refresh()
        assertEquals(ChatPhase.Blocked, a.ui.value.phase)
        val wrongSeat = Fixture()
        wrongSeat.relay.reportSeat = 1
        val b = wrongSeat.connect(0)
        b.refresh()
        assertEquals(ChatPhase.Blocked, b.ui.value.phase)
        val badPacket = Fixture()
        val c = badPacket.confirmedFirst()
        badPacket.relay.messages += ChatEnvelope(1, 1, UUID.randomUUID().toString(), "YWJj")
        c.refresh()
        assertEquals(ChatPhase.Blocked, c.ui.value.phase)
        assertTrue(c.ui.value.messages.isEmpty())
    }

    @Test
    fun localStorageFailureSendsNothingAndUtf8LimitCountsBytes() = runBlocking {
        val fixture = Fixture()
        val first = fixture.confirmedFirst()
        assertFalse(first.send("é".repeat(513)))
        assertTrue(fixture.relay.posts.isEmpty())
        fixture.vault.writable = false
        assertFalse(first.send("é".repeat(512)))
        assertEquals(ChatIssue.Storage, first.ui.value.issue)
        assertTrue(fixture.relay.posts.isEmpty())
    }

    @Test
    fun neitherPlayerCanConfirmTheOtherPlayersDifferentCode() = runBlocking {
        val fixture = Fixture()
        fixture.cipher.codes = listOf("111111111111", "222222222222")
        val first = fixture.connect(0)
        val second = fixture.connect(1)
        first.refresh()
        second.refresh()
        first.refresh()
        val firstCode = assertNotNull(first.ui.value.code)
        val secondCode = assertNotNull(second.ui.value.code)
        assertFalse(first.confirm(secondCode))
        assertFalse(second.confirm(firstCode))
        assertEquals(ChatPhase.Verify, first.ui.value.phase)
        assertEquals(ChatPhase.Verify, second.ui.value.phase)
        assertFalse(first.send("not trusted"))
        assertFalse(second.send("not trusted"))
        assertTrue(fixture.relay.posts.isEmpty())
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun closingAndBackgroundHideChatUntilAnExplicitReopen() {
        val fixture = Fixture()
        val message = "Only visible inside the test chat"
        runBlocking { assertTrue(fixture.confirmedFirst().send(message)) }
        val foreground = mutableStateOf(true)
        var clipboardWrites = 0
        val clipboard = object : Clipboard {
            override suspend fun getClipEntry(): ClipEntry? = null
            override suspend fun setClipEntry(clipEntry: ClipEntry?) {
                clipboardWrites++
            }
        }
        runSkikoComposeUiTest(Size(900f, 600f), Density(1f)) {
            setContent {
                CompositionLocalProvider(LocalClipboard provides clipboard) {
                    ChatEntry(fixture.target(0), fixture.dependencies(), foreground = foreground.value)
                }
            }
            onNodeWithTag("friends:chat").performClick()
            waitUntilAtLeastOneExists(hasText(message), 10_000)
            onNodeWithContentDescription("Back").performClick()
            onNodeWithText(message).assertDoesNotExist()
            onNodeWithTag("friends:chat").performClick()
            waitUntilAtLeastOneExists(hasText(message), 10_000)
            runOnIdle { foreground.value = false }
            onNodeWithText(message).assertDoesNotExist()
            runOnIdle { foreground.value = true }
            onNodeWithText(message).assertDoesNotExist()
            onNodeWithTag("friends:chat").performClick()
            waitUntilAtLeastOneExists(hasText(message), 10_000)
        }
        assertEquals(0, clipboardWrites)
    }

    @Test
    fun shortRussianWindowsChatShowsBothMessagesAndActionLabels() =
        checkShortChat(Size(1180f, 440f), "ru")

    @Test
    fun shortEnglishWindowsChatShowsBothMessagesAndActionLabels() =
        checkShortChat(Size(1180f, 440f), "en")

    @Test
    fun russianAndroidLandscapeChatShowsBothMessagesAndActionLabels() =
        checkShortChat(Size(1612f, 720f), "ru")

    @Test
    fun englishAndroidLandscapeChatKeepsItsControlsAboveTheReducedViewport() =
        checkShortChat(Size(1612f, 720f), "en", keyboardInset = 280)

    @Test
    fun russianAndroidLandscapeChatKeepsItsControlsAboveTheReducedViewport() =
        checkShortChat(Size(1612f, 720f), "ru", keyboardInset = 280)

    @OptIn(ExperimentalTestApi::class)
    private fun checkShortChat(size: Size, language: String, keyboardInset: Int = 0) {
        val prior = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag(language))
        try {
            val russian = language == "ru"
            val messages = if (russian) listOf("Первый ход.", "Второй ход.") else listOf("First turn.", "Second turn.")
            val fixture = Fixture()
            runBlocking {
                val sender = fixture.confirmedFirst()
                for (message in messages) assertTrue(sender.send(message))
            }
            val confirm = if (russian) "Подтвердить код" else "Confirm code"
            val friend = if (russian) "Собеседник" else "Friend"
            val send = if (russian) "Отправить" else "Send"
            runSkikoComposeUiTest(size, Density(2f, fontScale = 1.3f)) {
                val bottom = mutableStateOf(0)
                setContent {
                    CompositionLocalProvider(LocalTestInsets provides WindowInsets(bottom = bottom.value)) {
                        ChatEntry(fixture.target(1), fixture.dependencies())
                    }
                }
                onNodeWithTag("friends:chat").performClick()
                waitUntilAtLeastOneExists(hasText(confirm), 10_000)
                onNodeWithText(confirm, useUnmergedTree = true).assertCompleteText()
                onNodeWithTag("chat:verify-code").assertIsDisplayed().performTextInput("123456789012")
                runOnIdle { bottom.value = keyboardInset }
                onNodeWithText(confirm, useUnmergedTree = true).assertCompleteText()
                onNodeWithTag("chat:confirm").performClick()
                for (message in messages) {
                    waitUntilAtLeastOneExists(hasText(message), 10_000)
                    onNodeWithText(message, useUnmergedTree = true).assertCompleteText()
                }
                val labels = onAllNodesWithText(friend, useUnmergedTree = true)
                labels[0].assertCompleteText()
                labels[1].assertCompleteText()
                onNodeWithText(send, useUnmergedTree = true).assertCompleteText()
                onNodeWithTag("chat:draft").assertIsDisplayed().performTextInput("OK")
                onNodeWithTag("chat:send").performClick()
                val delivered = hasText("OK") and hasAnyAncestor(hasTestTag("chat:messages"))
                waitUntilAtLeastOneExists(delivered, 10_000)
                onNode(delivered, useUnmergedTree = true).assertCompleteText()
            }
        } finally {
            Locale.setDefault(prior)
        }
    }

    @Test
    fun s21KeepsTheFieldsAndActionsAt121Dp() = checkS21Chat(topInset = 0)

    @Test
    fun s21KeepsTheFieldsAndActionsAt95Dp() = checkS21Chat(topInset = 75)

    @OptIn(ExperimentalTestApi::class)
    private fun checkS21Chat(topInset: Int) {
        val prior = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ru"))
        try {
            val fixture = Fixture()
            val last = "Последний ход."
            runBlocking { assertTrue(fixture.confirmedFirst().send(last)) }
            val keyboard = mutableStateOf(false)
            runSkikoComposeUiTest(Size(2400f, 1080f), Density(2.8125f, fontScale = 1.3f)) {
                setContent {
                    val insets = WindowInsets(left = 75, top = if (keyboard.value) topInset else 0,
                        bottom = if (keyboard.value) 739 else 0)
                    CompositionLocalProvider(LocalTestInsets provides insets) {
                        ChatEntry(fixture.target(1), fixture.dependencies())
                    }
                }
                onNodeWithTag("friends:chat").performClick()
                waitUntilAtLeastOneExists(hasTestTag("chat:verify-code"), 10_000)
                val code = onNodeWithTag("chat:verify-code")
                code.performClick().performTextInput("123456")
                runOnIdle { keyboard.value = true }
                code.assertUsableTarget()
                code.assertIsFocused()
                onNodeWithText("1234 5678 9012", useUnmergedTree = true).assertCompleteText()
                onNodeWithTag("chat:confirm").assertUsableTarget()
                onNodeWithText("Подтвердить код", useUnmergedTree = true).assertCompleteText()
                code.performTextInput("789012")
                code.assertTextContains("123456789012")
                onNodeWithTag("chat:confirm").performClick()
                waitUntilAtLeastOneExists(hasText(last), 10_000)
                onNodeWithText(last, useUnmergedTree = true).assertCompleteText()

                runOnIdle { keyboard.value = false }
                val draft = onNodeWithTag("chat:draft")
                draft.performClick().performTextInput("Да")
                runOnIdle { keyboard.value = true }
                draft.assertUsableTarget()
                draft.assertIsFocused()
                onNodeWithText(last, useUnmergedTree = true).assertCompleteText()
                onNodeWithTag("chat:send").assertUsableTarget()
                onNodeWithText("Отправить", useUnmergedTree = true).assertCompleteText()
                draft.performTextInput("!")
                draft.assertTextContains("Да!")
                onNodeWithTag("chat:send").performClick()
                val delivered = hasText("Да!") and hasAnyAncestor(hasTestTag("chat:messages"))
                waitUntilAtLeastOneExists(delivered, 10_000)
                onNode(delivered, useUnmergedTree = true).assertCompleteText()
            }
        } finally {
            Locale.setDefault(prior)
        }
    }

    private fun SemanticsNodeInteraction.assertUsableTarget() {
        assertIsDisplayed()
        val bounds = fetchSemanticsNode().boundsInRoot
        assertTrue(bounds.height >= 134f && bounds.width >= 134f, "Expected a 48 dp target, got $bounds.")
    }

    private fun SemanticsNodeInteraction.assertCompleteText() {
        assertIsDisplayed()
        val layouts = mutableListOf<TextLayoutResult>()
        performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val bounds = fetchSemanticsNode().boundsInRoot
        val text = layout.layoutInput.text.text
        val last = layout.lineCount - 1
        val right = (0..last).maxOf(layout::getLineRight)
        val left = (0..last).minOf(layout::getLineLeft)
        val description = "'$text' bounds=$bounds layout=${layout.size} lineBottom=${layout.getLineBottom(last)} right=$right left=$left."
        assertTrue((0..last).none(layout::isLineEllipsized), "Text is ellipsized. $description")
        assertTrue(layout.getLineEnd(last, visibleEnd = true) >= text.trimEnd().length, "Trailing text is missing. $description")
        assertTrue(bounds.height + 1f >= layout.getLineBottom(last), "Text is clipped vertically. $description")
        assertTrue(bounds.width + 1f >= right - left, "Text is clipped horizontally. $description")
    }

    private class Fixture {
        val relay = MemoryRelay()
        val vault = MemoryVault()
        val cipher = MemoryCipher()

        private val targets = List(2) { seat ->
            ChatTarget(ChatCipherContext("https://waltz.test/waltz", "g1", seat), relay.transport(seat))
        }

        fun target(seat: Int) = targets[seat]

        fun dependencies() = ChatDependencies(cipher, vault)

        fun connect(seat: Int) = ChatController(target(seat), dependencies())

        suspend fun confirmedFirst(): ChatController {
            val first = connect(0)
            first.refresh()
            connect(1).refresh()
            first.refresh()
            assertTrue(first.confirm(assertNotNull(first.ui.value.code)))
            return first
        }
    }

    private class MemoryVault : ChatVault {
        private val data = mutableMapOf<ChatVaultScope, ByteArray>()
        val values get() = data.values
        var writable = true

        override fun read(scope: ChatVaultScope): ByteArray? = data[scope]?.copyOf()

        override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
            if (!writable) throw IOException("test write failure")
            data[scope] = opaqueState.copyOf()
        }
    }

    private class MemoryRelay {
        val keys = mutableListOf("", "")
        val messages = mutableListOf<ChatEnvelope>()
        val posts = mutableListOf<ChatOutgoing>()
        var dropBeforeDelivery = false
        var postProblem: ApiFailure? = null
        var failRead = false
        var reportRoom: String? = null
        var reportSeat: Int? = null

        fun transport(seat: Int) = object : ChatTransport {
            override fun fingerprint(): String = (if (seat == 0) "a" else "b").repeat(64)

            override fun getChat(roomId: String, after: Long): ChatPage {
                if (failRead) throw IOException("test failed read")
                return ChatPage(reportRoom ?: roomId, reportSeat ?: seat, keys.toList(), messages.filter { it.seq > after }, false)
            }

            override fun publishKey(roomId: String, key: String) {
                keys[seat] = key
            }

            override fun postChat(roomId: String, packet: ChatOutgoing): Long {
                posts += packet
                postProblem?.let { throw it }
                if (dropBeforeDelivery) {
                    dropBeforeDelivery = false
                    throw IOException("test lost request")
                }
                val existing = messages.firstOrNull { it.seat == seat && it.id == packet.id }
                if (existing != null) {
                    check(existing.body == packet.body)
                    return existing.seq
                }
                val sequence = messages.size.toLong() + 1
                messages += ChatEnvelope(sequence, seat, packet.id, packet.body)
                return sequence
            }
        }
    }

    /** A test-only lookup table, not encryption. It never enters a game build. */
    private class MemoryCipher : ChatCipher {
        private var identities = 0
        var codes = listOf("123456789012", "123456789012")
        private val output = mutableMapOf<String, ByteArray>()

        override fun createIdentity(): ByteArray = byteArrayOf((++identities).toByte())

        override fun publicKey(identity: ByteArray): ByteArray = identity.copyOf()

        override fun session(context: ChatCipherContext, identity: ByteArray, keys: List<ByteArray>): ChatCipherSession {
            assertTrue(keys[context.ownSeat].contentEquals(identity))
            return object : ChatCipherSession {
                override val verificationCode = codes[context.ownSeat]

                override fun seal(id: String, plaintext: ByteArray): ByteArray {
                    output[id] = plaintext.copyOf()
                    return id.encodeToByteArray()
                }

                override fun open(senderSeat: Int, id: String, packet: ByteArray): ByteArray {
                    check(packet.decodeToString() == id)
                    return checkNotNull(output[id]).copyOf()
                }
            }
        }
    }
}
