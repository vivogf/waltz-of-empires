package io.github.ray.greatpowers.desktop

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.window.DialogProperties
import io.github.ray.greatpowers.ALL
import io.github.ray.greatpowers.ApiFailure
import io.github.ray.greatpowers.ChatCipherContext
import io.github.ray.greatpowers.ChatController
import io.github.ray.greatpowers.ChatDependencies
import io.github.ray.greatpowers.ChatEnvelope
import io.github.ray.greatpowers.ChatOutgoing
import io.github.ray.greatpowers.ChatPage
import io.github.ray.greatpowers.ChatPhase
import io.github.ray.greatpowers.ChatProtections
import io.github.ray.greatpowers.ChatReadReceipts
import io.github.ray.greatpowers.ChatTarget
import io.github.ray.greatpowers.ChatTransport
import io.github.ray.greatpowers.ChatVault
import io.github.ray.greatpowers.ChatVaultScope
import io.github.ray.greatpowers.FriendsChatPeer
import io.github.ray.greatpowers.FriendsFiles
import io.github.ray.greatpowers.InvitationDialog
import io.github.ray.greatpowers.ROOM_MAX_BYTES
import io.github.ray.greatpowers.RoomMessenger
import io.github.ray.greatpowers.RoomPass
import io.github.ray.greatpowers.TRUST_HMAC
import io.github.ray.greatpowers.TRUST_TOFU
import io.github.ray.greatpowers.TinkChatCipher
import io.github.ray.greatpowers.lobbyText
import io.github.ray.greatpowers.mayQuoteForReport
import java.io.File
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

class RoomMessengerTest {
    @OptIn(ExperimentalTestApi::class)
    @Test
    fun openingAndScrollingInvitationDialogOnlyReadsDisplayedMessages() {
        val fixture = RoomFixture()
        val reader = fixture.a
        val channel = "B"
        val messageCount = 24
        val history = runBlocking {
            fixture.start(this)
            try {
                fixture.await("the sender can send to the reader") { fixture.b.ready("A") }
                repeat(messageCount) { index ->
                    assertTrue(fixture.b.send("A", "History message $index"))
                }
                fixture.await("the reader has the complete history") { reader.history(channel).size == messageCount }
                reader.history(channel)
            } finally {
                fixture.stop()
            }
        }
        val oldest = history.first()
        val middle = history[history.size / 2]
        val newest = history.last()
        assertEquals(messageCount, reader.unread(channel))

        runSkikoComposeUiTest(Size(640f, 420f), Density(1f)) {
            setContent {
                InvitationDialog(reader, "A", closed = false, properties = DialogProperties(), close = {})
            }
            onNodeWithText(newest.text).assertIsDisplayed()
            onNodeWithText(oldest.text).assertIsNotDisplayed()
            waitUntil(timeoutMillis = 5_000) { reader.unread(channel) < messageCount }
            val unreadAtOpen = runOnIdle { reader.unread(channel) }
            assertTrue(unreadAtOpen > 0, "Opening at the bottom must leave older, hidden messages unread")
            val readAtOpen = fixture.readMarks("A", channel)
            assertTrue(newest.packetId in readAtOpen, "The displayed newest message must be marked read")
            assertFalse(oldest.packetId in readAtOpen, "The hidden oldest message must stay unread")
            assertEquals(messageCount - readAtOpen.size, unreadAtOpen)

            onNodeWithText(oldest.text).performScrollTo().assertIsDisplayed()
            onNodeWithText(middle.text).assertIsNotDisplayed()
            waitUntil(timeoutMillis = 5_000) { reader.unread(channel) < unreadAtOpen }
            val unreadAtTop = runOnIdle { reader.unread(channel) }
            val readAtTop = fixture.readMarks("A", channel)
            assertTrue(oldest.packetId in readAtTop, "The oldest message must be marked read after scrolling to it")
            assertFalse(middle.packetId in readAtTop, "Unseen middle messages must stay unread")
            assertEquals(messageCount - readAtTop.size, unreadAtTop)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun closedInvitationDialogShowsPartialGroupSend() {
        val fixture = RoomFixture()
        val sender = fixture.a
        sender.channel = ALL
        val text = "one server confirmation"
        runBlocking {
            fixture.start(this)
            try {
                fixture.await("both group recipients ready") { sender.ready(ALL) }
                fixture.relay("AB").rejectedPost = "chat_full"
                assertFalse(sender.send(ALL, text))
                fixture.await("one confirmed note") { sender.history(ALL).size == 1 }
            } finally {
                fixture.stop()
            }
        }
        runSkikoComposeUiTest(Size(420f, 740f), Density(1f)) {
            setContent {
                InvitationDialog(sender, "A", closed = true, properties = DialogProperties(), close = {})
            }
            onNodeWithText(text).assertIsDisplayed()
            onNodeWithText(lobbyText("Sent to 1 player", "Отправлено 1 игроку")).assertIsDisplayed()
            onNodeWithText(lobbyText("Chat is full for one player.", "У одного игрока чат заполнен."), substring = true)
                .assertIsDisplayed()
        }
    }

    @Test
    fun reportDoesNotQuoteInvitationCodes() {
        assertTrue(mayQuoteForReport("this is the selected report text"))
        assertFalse(mayQuoteForReport("abcdwxyz"))
        assertFalse(mayQuoteForReport("abcd wxyz"))
        assertFalse(mayQuoteForReport("try ABCD WXYZ"))
        assertFalse(mayQuoteForReport("приглашение: abcdwxyz"))
        assertFalse(mayQuoteForReport("code: abcdwxyz"))
        assertFalse(mayQuoteForReport("см. abcdwxyz.${"A".repeat(21)}B"))
        assertFalse(mayQuoteForReport("see ${"1".repeat(12)}"))
        assertFalse(mayQuoteForReport("see ${"c".repeat(64)}"))
        assertTrue(mayQuoteForReport("We chose this time yesterday"))
        assertTrue(mayQuoteForReport("selected this time"))
        assertFalse(mayQuoteForReport("abcd 2345"))
        assertFalse(mayQuoteForReport("abcd\u00a02345"))
        assertFalse(mayQuoteForReport("код abcd 2345"))
        assertFalse(mayQuoteForReport("код abcd\u20112345"))
        assertFalse(mayQuoteForReport("см. abcdwxyz.${"A".repeat(22)}"))
        assertFalse(mayQuoteForReport("please enter ABCD-2345"))
        assertFalse(mayQuoteForReport("invite abcdwxyz"))
        assertFalse(mayQuoteForReport("Код приглашения: abcdwxyz"))
        assertFalse(mayQuoteForReport("Invite code: abcdwxyz"))
        assertFalse(mayQuoteForReport("Код: ABCD wxyz"))
        assertFalse(mayQuoteForReport("try ab-cdwxyz"))
        assertFalse(mayQuoteForReport("try ab\u200Bcdwxyz"))
        assertFalse(mayQuoteForReport("try ABCDWXYZ"))
        assertFalse(mayQuoteForReport("invite ab-cd w\u200Dxyz.aB3-cD4_eF5gH6iJ7kL8mQ"))
        assertFalse(mayQuoteForReport("invite ab-cdwxyz.aB3-cD4_eF5gH6iJ7kL8m\u200BQ"))
        val ordinaryText = "this time ".repeat(ROOM_MAX_BYTES / 10)
        val invitation = "invite abcdwxyz"
        assertTrue(mayQuoteForReport(ordinaryText))
        assertFalse(mayQuoteForReport(ordinaryText + "x"))
        assertFalse(mayQuoteForReport(ordinaryText.dropLast(invitation.length) + invitation))
        assertFalse(mayQuoteForReport("я".repeat(476)))
    }

    @Test
    fun moderationRejectionDisablesEveryRecipientInTheRoom() = runBlocking {
        val fixture = RoomFixture(protectA = true)
        val a = fixture.a
        try {
            fixture.start(this)
            assertTrue(a.acceptRules())
            fixture.await("ready with both peers") { a.ready(ALL) }
            fixture.relay("AB").onNextPost = { throw ApiFailure(403, "chat_blocked") }
            assertFalse(a.send("B", "rejected by moderator"))
            assertFalse(a.ready("C"))
            assertFalse(a.send("C", "should never be queued"))
            assertFalse(a.send(ALL, "should never be broadcast"))
            assertTrue(fixture.relay("AC").messages.isEmpty())
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun playRulesExactReportsAndPersistentBlocksProtectAllThreePlayers() = runBlocking {
        val fixture = RoomFixture(protectA = true)
        val a = fixture.a
        val b = fixture.b
        val relayAB = fixture.relay("AB")
        try {
            fixture.start(this)
            fixture.await("other players can chat") { b.ready(ALL) && fixture.c.ready(ALL) }
            assertTrue(a.rulesRequired)
            assertFalse(a.send(ALL, "no consent"))
            assertTrue(relayAB.messages.isEmpty())
            assertTrue(a.acceptRules())
            fixture.await("rules accepted") { a.ready(ALL) }

            assertTrue(b.send(ALL, "one selected line"))
            assertTrue(b.send("A", "unrelated private text"))
            fixture.await("group and private incoming") { a.unread(ALL) == 1 && a.unread("B") == 1 }
            assertTrue(a.report("B", a.history(ALL).single()))
            assertTrue(a.report("B"))
            assertEquals(listOf("one selected line", null), fixture.reports.map { it.third })
            assertEquals(0L, fixture.reports.last().second)
            assertTrue(fixture.reports.first().second > 0)

            val pastedInvite = "invite abcdwxyz"
            assertTrue(b.send("A", pastedInvite))
            fixture.await("invitation received") { a.history("B").any { it.text == pastedInvite } }
            assertFalse(a.report("B", a.history("B").single { it.text == pastedInvite }))
            assertEquals(2, fixture.reports.size)

            relayAB.rejectPosts = true
            assertFalse(a.send("B", "do not retry after blocking"))
            assertTrue(a.setBlocked("B", true))
            assertTrue(a.history(ALL).isEmpty())
            assertTrue(a.history("B").isEmpty())
            assertEquals(0, a.unread(ALL) + a.unread("B"))
            assertFalse(a.send("B", "blocked"))
            assertFalse(a.retrying("B"))

            fixture.stop()
            fixture.restartA()
            relayAB.rejectPosts = false
            fixture.start(this)
            val restarted = fixture.a
            assertTrue(restarted.isBlocked("B"))
            fixture.await("remaining group recipient ready") { restarted.ready(ALL) }
            assertTrue(restarted.send(ALL, "only C receives this group note"))
            fixture.await("C receives filtered group note") { fixture.c.history(ALL).any { it.text == "only C receives this group note" } }
            assertTrue(relayAB.messages.none { it.seat == 0 })
            assertEquals(0, restarted.unread(ALL) + restarted.unread("B"))
            assertTrue(restarted.setBlocked("B", false))
            fixture.await("B returns to private chat") { restarted.ready("B") }
            assertTrue(relayAB.messages.none { it.seat == 0 }, "unblocking retried an old packet")
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun groupReachesAllOncePrivateStaysBetweenTwoAndUnreadClears() = runBlocking {
        val fixture = RoomFixture()
        val a = fixture.a
        val b = fixture.b
        val c = fixture.c
        try {
            fixture.start(this)
            fixture.await("all ready") { listOf(a, b, c).all { it.ready(ALL) } }

            assertTrue(a.send(ALL, "hello group"))
            fixture.await("group delivered") {
                a.history(ALL).map { it.text } == listOf("hello group") &&
                    b.history(ALL).map { it.text } == listOf("hello group") &&
                    c.history(ALL).map { it.text } == listOf("hello group")
            }
            assertEquals(1, fixture.relay("AB").messages.size)
            assertEquals(1, fixture.relay("AC").messages.size)
            assertEquals(0, fixture.relay("BC").messages.size)

            assertTrue(a.send("B", "only for b"))
            fixture.await("private delivered") { b.history("A").map { it.text } == listOf("only for b") }
            assertEquals(listOf("hello group"), a.history(ALL).map { it.text })
            assertTrue(c.history("A").none { it.text == "only for b" })
            assertTrue(c.history("B").none { it.text == "only for b" })
            assertTrue(c.history(ALL).none { it.text == "only for b" })
            assertTrue(b.history("C").none { it.text == "only for b" })
            assertEquals(2, fixture.relay("AB").messages.size)
            assertEquals(1, fixture.relay("AC").messages.size)
            assertEquals(0, fixture.relay("BC").messages.size)
            assertFalse(fixture.relayBodiesContain("hello group"))
            assertFalse(fixture.relayBodiesContain("only for b"))
            assertFalse(fixture.vaultsContain("hello group"))
            assertFalse(fixture.vaultsContain("only for b"))

            assertEquals(1, b.unread("A"))
            assertEquals(1, b.unread(ALL))
            assertEquals(1, c.unread(ALL))
            assertEquals(0, a.unread(ALL))
            assertEquals(0, c.unread("A"))
            b.markRead("A")
            c.markRead(ALL)
            assertEquals(0, b.unread("A"))
            assertEquals(0, c.unread(ALL))
            assertEquals(1, b.unread(ALL), "markRead cleared another channel")
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun restartKeepsReadGroupAndPrivateNotesWhileNewAndDelayedNotesStayUnread() = runBlocking {
        val fixture = RoomFixture()
        val b = fixture.b
        val delayedRelay = fixture.relay("BC")
        try {
            fixture.start(this)
            fixture.await("all players ready") {
                listOf(fixture.a, b, fixture.c).all { it.ready(ALL) }
            }

            delayedRelay.hiddenFeedSeat = 0
            assertTrue(fixture.c.send(ALL, "earlier group note delivered late"))
            assertTrue(fixture.a.send(ALL, "group note already read"))
            assertTrue(fixture.a.send("B", "private note already read"))
            fixture.await("B receives just the notes from A") {
                b.history(ALL).map { it.text } == listOf("group note already read") &&
                    b.history("A").map { it.text } == listOf("private note already read")
            }
            val displayedPrivate = b.history("A")
            assertTrue(fixture.a.send("B", "private note after the displayed snapshot"))
            fixture.await("new private note arrives before the snapshot is marked") {
                b.history("A").size == 2
            }
            b.markRead(ALL)
            b.markRead("A", displayedPrivate)
            assertEquals(0, b.unread(ALL))
            assertEquals(1, b.unread("A"))

            fixture.stop()
            delayedRelay.hiddenFeedSeat = null
            fixture.restartB()
            val restarted = fixture.b
            fixture.startOne(this, restarted)
            fixture.await("B restores both histories") {
                restarted.history(ALL).map { it.text }.toSet() ==
                    setOf("earlier group note delivered late", "group note already read") &&
                    restarted.history("A").map { it.text }.toSet() ==
                    setOf("private note already read", "private note after the displayed snapshot")
            }
            assertEquals(1, restarted.unread(ALL))
            assertEquals(1, restarted.unread("A"))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun damagedReadReceiptKeepsChatHistoryAndSendingAvailable() = runBlocking {
        val fixture = RoomFixture()
        try {
            fixture.start(this)
            fixture.await("the private pair is ready") { fixture.a.ready("B") && fixture.b.ready("A") }
            assertTrue(fixture.a.send("B", "message before restart"))
            fixture.await("B receives the private note") { fixture.b.unread("A") == 1 }
            fixture.b.markRead("A")
            assertEquals(0, fixture.b.unread("A"))

            fixture.stop()
            fixture.corruptBReadReceipt()
            fixture.restartB()
            val restarted = fixture.b
            fixture.startOne(this, restarted)
            fixture.await("B recovers the chat history") {
                restarted.ready("A") && restarted.history("A").size == 1
            }
            assertEquals("message before restart", restarted.history("A").single().text)
            assertEquals(1, restarted.unread("A"))
            restarted.markRead("A")
            assertEquals(1, restarted.unread("A"))
            assertTrue(restarted.send("A", "message after restart"))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun reopenedMessengerClearsUnreadWhenClosingMessengerFinishesReadWrite() = runBlocking {
        val fixture = RoomFixture()
        val closing = fixture.b
        try {
            fixture.start(this)
            fixture.await("the private pair is ready") { fixture.a.ready("B") && closing.ready("A") }
            assertTrue(fixture.a.send("B", "message visible before closing"))
            fixture.await("B receives the private note") { closing.unread("A") == 1 }
            val displayed = closing.history("A")

            fixture.restartB()
            val reopened = fixture.b
            fixture.startOne(this, reopened)
            fixture.await("reopened chat receives the private note") { reopened.unread("A") == 1 }

            closing.markRead("A", displayed)
            assertEquals(0, closing.unread("A"))
            val updated = withTimeoutOrNull(3_000) {
                while (reopened.unread("A") != 0) delay(50)
                true
            }
            assertTrue(updated == true, "the reopened chat kept a stale unread badge")
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun matchingPacketIdsStaySeparateByPairAndIdentity() = runBlocking {
        val receipts = ChatReadReceipts(MemoryVault())
        val relay = PairRelay()
        val context = ChatCipherContext("https://waltz.test/waltz", "pair-ab", 0)
        val target = ChatTarget(context, relay.transport(0, "a".repeat(64)))
        val otherPair = target.copy(context = context.copy(roomId = "pair-ac"))
        val otherIdentity = target.copy(transport = relay.transport(0, "b".repeat(64)))
        val samePacket = "00000000-0000-4000-8000-000000000001"
        val anotherPacket = "00000000-0000-4000-8000-000000000002"

        receipts.mark(target, listOf(samePacket, anotherPacket)).getOrThrow()
        assertTrue(receipts.observe(otherPair).first().getOrThrow().isEmpty())
        assertTrue(receipts.observe(otherIdentity).first().getOrThrow().isEmpty())

        receipts.mark(otherPair, listOf(samePacket)).getOrThrow()
        receipts.mark(target, listOf(samePacket)).getOrThrow()
        assertEquals(setOf(samePacket, anotherPacket), receipts.observe(target).first().getOrThrow())
        assertEquals(setOf(samePacket), receipts.observe(otherPair).first().getOrThrow())
        assertTrue(receipts.observe(otherIdentity).first().getOrThrow().isEmpty())
    }

    @Test
    fun partialGroupSendRetryAfterLostReplyDeliversOnceAndStaysOutOfPrivate() = runBlocking {
        val fixture = RoomFixture()
        val a = fixture.a
        val b = fixture.b
        val c = fixture.c
        val text = "retry group exactly once"
        try {
            fixture.start(this)
            fixture.await("all ready") { listOf(a, b, c).all { it.ready(ALL) } }

            // A's group targets are B then C. Lose the AC reply after that
            // relay has stored A's packet, so only the second send fails.
            fixture.relay("AC").loseNextReplyAfterStoring()
            assertFalse(a.send(ALL, text), "lost second reply should fail the partial send")
            assertEquals(1, fixture.relay("AB").messages.size)
            assertEquals(1, fixture.relay("AC").messages.size, "second packet was not stored")

            assertTrue(a.send(ALL, text), "identical group retry should succeed")
            fixture.await("retried group delivered once") {
                listOf(a.history(ALL), b.history(ALL), c.history(ALL)).all {
                    it.map { line -> line.text } == listOf(text)
                }
            }

            assertEquals(1, fixture.relay("AB").messages.size, "first recipient got a new packet on retry")
            assertEquals(1, fixture.relay("AC").messages.size)
            assertEquals(0, fixture.relay("BC").messages.size)

            val privateHistories = listOf(
                a.history("B"), a.history("C"),
                b.history("A"), b.history("C"),
                c.history("A"), c.history("B"),
            )
            assertTrue(privateHistories.all { history -> history.none { it.text == text } },
                "group text leaked to a private history")
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun fullPairReleasesGroupEditorAndReportsTheOtherDelivery() = runBlocking {
        for (fullPair in listOf("AB", "AC")) {
            val fixture = RoomFixture()
            val sender = fixture.a
            val full = fixture.relay(fullPair)
            val other = if (fullPair == "AB") fixture.c else fixture.b
            val text = "group note with one full pair"
            try {
                fixture.start(this)
                fixture.await("all pairs ready") { listOf(sender, fixture.b, fixture.c).all { it.ready(ALL) } }
                full.rejectedPost = "chat_full"
                sender.drafts[ALL] = text

                assertFalse(sender.send(ALL, text))
                assertFalse(sender.retrying(ALL), "a permanent refusal must release the editor: $fullPair")
                assertNull(sender.drafts[ALL], "a delivered copy must not leave a draft that resends it")
                fixture.await("the other player receives the group note") {
                    other.history(ALL).map { it.text } == listOf(text)
                }
                assertEquals(0, full.messages.size)
                assertEquals(1, full.postAttempts.get(), "a full pair must not retry")
                assertEquals(
                    lobbyText("Sent to 1 of 2 players. Chat is full for one player.",
                        "Отправлено не всем (1 из 2). У одного игрока чат заполнен."),
                    sender.problem(ALL),
                )
            } finally {
                fixture.stop()
            }
        }
    }

    @Test
    fun allPairsRejectingLeavesTheGroupDraftEditable() = runBlocking {
        val fixture = RoomFixture()
        val sender = fixture.a
        val text = "keep this unsent note"
        try {
            fixture.start(this)
            fixture.await("all pairs ready") { listOf(sender, fixture.b, fixture.c).all { it.ready(ALL) } }
            val pairs = listOf(fixture.relay("AB"), fixture.relay("AC"))
            pairs.forEach { it.rejectedPost = "chat_full" }
            sender.drafts[ALL] = text

            assertFalse(sender.send(ALL, text))
            assertFalse(sender.retrying(ALL))
            assertEquals(text, sender.drafts[ALL])
            assertTrue(pairs.all { it.messages.isEmpty() && it.postAttempts.get() == 1 })
            assertEquals(
                lobbyText("The message was not sent. The recipients' chats are full.",
                    "Сообщение не отправлено. У получателей заполнены чаты."),
                sender.problem(ALL),
            )
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun fullPairDoesNotRetryWhileLostReplyForOtherPlayerIsRecovered() = runBlocking {
        val fixture = RoomFixture()
        val sender = fixture.a
        val full = fixture.relay("AB")
        val lostReply = fixture.relay("AC")
        val text = "one rejection and one lost reply"
        try {
            fixture.start(this)
            fixture.await("all pairs ready") { listOf(sender, fixture.b, fixture.c).all { it.ready(ALL) } }
            full.rejectedPost = "chat_full"
            lostReply.loseNextReplyAfterStoring()
            sender.drafts[ALL] = text

            assertFalse(sender.send(ALL, text))
            fixture.await("the posted copy is confirmed") { !sender.retrying(ALL) && sender.drafts[ALL] == null }
            fixture.await("the other player receives one note") {
                fixture.c.history(ALL).map { it.text } == listOf(text)
            }
            assertEquals(1, full.postAttempts.get())
            assertEquals(1, lostReply.messages.size)
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun storageFailureDoesNotTrapGroupDraft() = runBlocking {
        for (failedPair in listOf("AB", "AC")) {
            val fixture = RoomFixture()
            val sender = fixture.a
            val otherPair = if (failedPair == "AB") "AC" else "AB"
            val other = if (failedPair == "AB") fixture.c else fixture.b
            val text = "group note with one local write failure"
            try {
                fixture.start(this)
                fixture.await("all pairs ready") { listOf(sender, fixture.b, fixture.c).all { it.ready(ALL) } }
                fixture.failNextSenderWrite(failedPair)
                sender.drafts[ALL] = text

                assertFalse(sender.send(ALL, text))
                assertFalse(sender.retrying(ALL), "a storage failure must release the editor: $failedPair")
                assertNull(sender.drafts[ALL])
                assertFalse(sender.ready(ALL))
                assertFalse(sender.send(ALL, "do not silently omit a recipient from a new group note"))
                assertEquals(uncertainDelivery(), sender.problem(ALL, closed = true))
                fixture.await("the other player receives the group note") {
                    other.history(ALL).map { it.text } == listOf(text)
                }
                assertEquals(0, fixture.relay(failedPair).postAttempts.get())
                assertEquals(1, fixture.relay(otherPair).postAttempts.get())
                assertFalse(fixture.relayBodiesContain(text))
                assertFalse(fixture.vaultsContain(text))
            } finally {
                fixture.stop()
            }
        }
    }

    @Test
    fun storageFailureKeepsDraftWhenNoCopyIsConfirmed() = runBlocking {
        val fixture = RoomFixture()
        val sender = fixture.a
        val text = "keep this draft when delivery is uncertain"
        try {
            fixture.start(this)
            fixture.await("all pairs ready") { listOf(sender, fixture.b, fixture.c).all { it.ready(ALL) } }
            fixture.failNextSenderWrite("AB")
            fixture.failNextSenderWrite("AC")
            sender.drafts[ALL] = text

            assertFalse(sender.send(ALL, text))
            assertFalse(sender.retrying(ALL))
            assertEquals(text, sender.drafts[ALL])
            assertTrue(sender.groupCopyCounts().isEmpty())
            assertEquals(uncertainDelivery(), sender.problem(ALL, closed = true))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun storageFailureAfterPostRecoversConfirmationWithoutDuplicate() = runBlocking {
        for (failedPair in listOf("AB", "AC")) {
            val fixture = RoomFixture()
            val sender = fixture.a
            val relay = fixture.relay(failedPair)
            val otherRelay = fixture.relay(if (failedPair == "AB") "AC" else "AB")
            val text = "group note accepted before local write fails"
            try {
                fixture.start(this)
                fixture.await("all pairs ready") { listOf(sender, fixture.b, fixture.c).all { it.ready(ALL) } }
                relay.onNextPost = { fixture.failNextSenderWrite(failedPair) }
                sender.drafts[ALL] = text

                assertFalse(sender.send(ALL, text))
                assertFalse(sender.retrying(ALL))
                assertNull(sender.drafts[ALL])
                assertEquals(uncertainDelivery(), sender.problem(ALL))
                fixture.await("both players receive their copy and one is confirmed") {
                    fixture.b.history(ALL).map { it.text } == listOf(text) &&
                        fixture.c.history(ALL).map { it.text } == listOf(text) &&
                        sender.groupCopyCounts().values.singleOrNull() == 1
                }

                fixture.stop()
                otherRelay.hiddenFeedSeat = 0
                fixture.restartA()
                val reopened = fixture.a
                fixture.startOne(this, reopened)
                fixture.await("only the first loaded pair confirms the group note") {
                    reopened.groupCopyCounts().values.singleOrNull() == 1
                }
                assertEquals(listOf(text), reopened.history(ALL).map { it.text })
                otherRelay.hiddenFeedSeat = null
                fixture.await("both loaded pairs confirm the same group note") {
                    reopened.groupCopyCounts().values.singleOrNull() == 2
                }
                assertEquals(listOf(text), reopened.history(ALL).map { it.text })
                assertTrue(reopened.history("B").isEmpty() && reopened.history("C").isEmpty())
                assertEquals(1, relay.postAttempts.get())
                assertEquals(1, otherRelay.postAttempts.get())
                assertFalse(fixture.relayBodiesContain(text))
                assertFalse(fixture.vaultsContain(text))
            } finally {
                fixture.stop()
            }
        }
    }

    @Test
    fun fullPairConfirmationSurvivesReopeningWithTheGameClosed() = runBlocking {
        val fixture = RoomFixture()
        val text = "group note with a confirmed copy"
        try {
            fixture.start(this)
            fixture.await("all pairs ready") { listOf(fixture.a, fixture.b, fixture.c).all { it.ready(ALL) } }
            fixture.relay("AB").rejectedPost = "chat_full"
            assertFalse(fixture.a.send(ALL, text))
            assertEquals(
                lobbyText("Sent to 1 of 2 players. Chat is full for one player.",
                    "Отправлено не всем (1 из 2). У одного игрока чат заполнен."),
                fixture.a.problem(ALL, closed = true),
            )

            fixture.stop()
            fixture.restartA()
            val reopened = fixture.a
            fixture.startOne(this, reopened)
            fixture.await("one confirmed copy after reopening") {
                reopened.groupCopyCounts().values.singleOrNull() == 1
            }
            assertEquals(listOf(text), reopened.history(ALL).map { it.text })
            assertNull(reopened.problem(ALL, closed = true))
            assertEquals(1, fixture.relay("AB").postAttempts.get())
            assertEquals(1, fixture.relay("AC").postAttempts.get())
        } finally {
            fixture.stop()
        }
    }

    private fun uncertainDelivery() =
        lobbyText("Delivery uncertain. Rejoin to check.", "Статус доставки неизвестен. Войдите в партию снова.")

    @Test
    fun closingTheChatMidSendStillDeliversToEveryone() = runBlocking {
        val fixture = RoomFixture()
        val a = fixture.a
        val b = fixture.b
        val c = fixture.c
        val text = "sent, then the chat was closed"
        try {
            fixture.start(this)
            fixture.await("all ready") { listOf(a, b, c).all { it.ready(ALL) } }

            // The dialog scope is cancelled while the first copy is on the wire.
            a.drafts[ALL] = text
            val sending = launch(start = CoroutineStart.LAZY) { a.send(ALL, text) }
            fixture.relay("AB").onNextPost = { sending.cancel() }
            sending.start()
            sending.join()

            fixture.await("both players receive") {
                b.history(ALL).map { it.text } == listOf(text) && c.history(ALL).map { it.text } == listOf(text)
            }
            fixture.await("editor released") { !a.retrying(ALL) && a.drafts[ALL] == null }
            assertEquals(1, fixture.relay("AB").messages.size)
            assertEquals(1, fixture.relay("AC").messages.size)
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun restartAfterFailedSendDeliversToEveryoneOnce() = runBlocking {
        val fixture = RoomFixture()
        val text = "written before the process died"
        try {
            fixture.start(this)
            fixture.await("all ready") { listOf(fixture.a, fixture.b, fixture.c).all { it.ready(ALL) } }

            fixture.relay("AB").dropNextBeforeStoring()
            assertFalse(fixture.a.send(ALL, text))
            fixture.stop()
            assertTrue(fixture.relay("AB").messages.isEmpty())

            fixture.restartA()
            fixture.start(this)
            fixture.await("both players receive after restart") {
                fixture.b.history(ALL).map { it.text } == listOf(text) &&
                    fixture.c.history(ALL).map { it.text } == listOf(text)
            }
            assertEquals(1, fixture.relay("AB").messages.size)
            assertEquals(1, fixture.relay("AC").messages.size)
            assertFalse(fixture.vaultsContain(text))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun wrongInvitationLocksOnlyThatPair() = runBlocking {
        val fixture = RoomFixture(wrong = "C")
        val a = fixture.a
        val b = fixture.b
        val c = fixture.c
        val locked = setOf<String?>(
            "Verification failed. Chat locked.",
            "Не удалось проверить приглашение. Чат закрыт.",
        )
        try {
            fixture.start(this)
            fixture.await("correct pair ready") { a.ready("B") && b.ready("A") }
            fixture.await("wrong invitation locked") { a.problem(ALL) in locked && c.problem(ALL) in locked }

            assertFalse(a.ready(ALL))
            assertFalse(a.ready("C"))
            assertFalse(a.send(ALL, "blocked group"))
            assertFalse(a.send("C", "blocked private"))
            assertFalse(c.send(ALL, "blocked from c"))
            assertTrue(a.problem(ALL) in locked, "A problem was ${a.problem(ALL)}")
            assertTrue(fixture.relay("AC").messages.isEmpty())
            assertTrue(fixture.relay("BC").messages.isEmpty())

            assertTrue(a.send("B", "a-b still works"))
            fixture.await("correct pair still delivers") {
                b.history("A").map { it.text } == listOf("a-b still works")
            }
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun wrongInvitationLocksBothInEitherOpeningOrder() = runBlocking {
        val locked = setOf<String?>(
            "Verification failed. Chat locked.",
            "Не удалось проверить приглашение. Чат закрыт.",
        )

        suspend fun scenario(scope: CoroutineScope, correctFirst: Boolean) {
            val fixture = RoomFixture(wrong = "C")
            val a = fixture.a
            val b = fixture.b
            val c = fixture.c
            val first = if (correctFirst) a else c
            val second = if (correctFirst) c else a
            try {
                // The first opener publishes its key alone; only then does the second open.
                fixture.startOne(scope, first)
                fixture.await("first opener published") {
                    fixture.published("AC", if (correctFirst) 0 else 1)
                }
                fixture.startOne(scope, second)
                fixture.await("second opener locked") { second.problem(ALL) in locked }
                fixture.await("first opener locked too") { first.problem(ALL) in locked }

                assertFalse(a.send("C", "blocked private"))
                assertFalse(c.send("A", "blocked private"))
                assertFalse(a.send(ALL, "blocked group"))
                assertFalse(c.send(ALL, "blocked group"))
                assertTrue(fixture.relay("AC").messages.isEmpty())

                fixture.startOne(scope, b)
                fixture.await("correct pair ready") { a.ready("B") && b.ready("A") }
                assertTrue(a.send("B", "a-b still works"))
                fixture.await("correct pair still delivers") {
                    b.history("A").map { it.text } == listOf("a-b still works")
                }
            } finally {
                fixture.stop()
            }
        }

        scenario(this, correctFirst = true)
        scenario(this, correctFirst = false)
    }

    @Test
    fun byteLimitRejectsOverLimitAndAcceptsAtLimit() = runBlocking {
        val fixture = RoomFixture()
        val a = fixture.a
        val b = fixture.b
        val c = fixture.c
        // "é" is two UTF-8 bytes, so this straddles ROOM_MAX_BYTES exactly.
        val atLimit = "é".repeat(ROOM_MAX_BYTES / 2)
        val overLimit = "é".repeat(ROOM_MAX_BYTES / 2 + 1)
        try {
            fixture.start(this)
            fixture.await("all ready") { listOf(a, b, c).all { it.ready(ALL) } }

            assertFalse(a.send(ALL, overLimit))
            assertFalse(a.send("B", overLimit))
            assertTrue(fixture.allRelays.all { it.messages.isEmpty() })
            assertTrue(a.history(ALL).isEmpty() && b.history("A").isEmpty())

            assertTrue(a.send(ALL, atLimit))
            fixture.await("at-limit group delivered") {
                b.history(ALL).map { it.text } == listOf(atLimit) &&
                    c.history(ALL).map { it.text } == listOf(atLimit)
            }
            assertFalse(a.send("B", overLimit))
            assertTrue(b.history("A").isEmpty())
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun tofuTwoAndThreePeersChatVerifyAndPersistAcrossRestart() = runBlocking {
        val fixture = RoomFixture(tofu = true)
        val a = fixture.a
        val b = fixture.b
        val c = fixture.c
        try {
            fixture.start(this)
            fixture.await("tofu all ready") { listOf(a, b, c).all { it.ready(ALL) } }

            // Immediate 2-peer private and 3-peer group chat without RoomPass
            assertTrue(a.send("B", "tofu pair hi"))
            fixture.await("tofu pair delivered") { b.history("A").map { it.text } == listOf("tofu pair hi") }
            assertTrue(a.send(ALL, "tofu trio hi"))
            fixture.await("tofu group delivered") {
                b.history(ALL).map { it.text } == listOf("tofu trio hi") &&
                    c.history(ALL).map { it.text } == listOf("tofu trio hi")
            }

            // Safety codes are 12 digits and match across both sides of a pair
            val abCode = checkNotNull(a.safetyCode("B"))
            val baCode = checkNotNull(b.safetyCode("A"))
            assertTrue(abCode.matches(Regex("[0-9]{12}")))
            assertEquals(abCode, baCode)
            assertTrue(a.isTofu("B"))
            assertFalse(a.isTofu("UNKNOWN"))
            assertFalse(a.safetyVerified("B"))
            assertTrue(a.confirmSafety("B"))
            assertTrue(a.safetyVerified("B"))
            assertTrue(a.isTofu("B"))
            assertFalse(a.safetyVerified("C"))

            // Restart A and verify safety_verified persisted
            fixture.stop()
            fixture.restartA()
            fixture.start(this)
            fixture.await("restarted A ready") { fixture.a.ready("B") }
            assertTrue(fixture.a.safetyVerified("B"))
            assertFalse(fixture.a.safetyVerified("C"))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun tofuChangedPeerKeyBlocksWithProtocol() = runBlocking {
        val fixture = RoomFixture(tofu = true)
        val locked = setOf<String?>(
            "Verification failed. Chat locked.",
            "Не удалось проверить приглашение. Чат закрыт.",
        )
        try {
            fixture.start(this)
            fixture.await("tofu ready") { fixture.a.ready("B") && fixture.b.ready("A") }
            fixture.stop()

            // Attacker replaces B's key on the AB relay after TOFU pin
            val originalKey = fixture.relay("AB").keys[1]
            val tampered = java.util.Base64.getEncoder().encodeToString(
                io.github.ray.greatpowers.TinkChatCipher.publicKey(
                    io.github.ray.greatpowers.TinkChatCipher.createIdentity(),
                ),
            )
            fixture.relay("AB").keys[1] = tampered
            assertTrue(tampered != originalKey)

            fixture.restartA()
            fixture.start(this)
            fixture.await("changed peer key blocked") { fixture.a.problem("B") in locked }
            assertFalse(fixture.a.send("B", "must not send"))
            assertFalse(fixture.a.confirmSafety("B"))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun missingPassOnPreviouslyHmacPinnedRoomFailsClosed() = runBlocking {
        val fixture = RoomFixture(tofu = false)
        val locked = setOf<String?>(
            "Verification failed. Chat locked.",
            "Не удалось проверить приглашение. Чат закрыт.",
        )
        try {
            fixture.start(this)
            fixture.await("hmac ready") { fixture.a.ready("B") && fixture.b.ready("A") }
            fixture.stop()

            // Simulate RoomPass disappearing while StoredChat has trustMode="hmac"
            fixture.restartAWithoutPass()
            fixture.start(this)
            fixture.await("downgrade blocked") { fixture.a.problem("B") in locked }
            assertFalse(fixture.a.ready("B"))
            assertFalse(fixture.a.send("B", "must not downgrade"))
        } finally {
            fixture.stop()
        }
    }

    @Test
    fun legacyPendingUnverifiedChatStaysInVerifyEvenWithTofuEnabled() = runBlocking {
        val relay = PairRelay()
        val vaultA = MemoryVault()
        val vaultB = MemoryVault()
        val server = "https://waltz.test/waltz"
        val room = "legacy-pair"
        val fpA = "a".repeat(64)
        val fpB = "b".repeat(64)
        val targetA = ChatTarget(ChatCipherContext(server, room, 0), relay.transport(0, fpA))
        val targetB = ChatTarget(ChatCipherContext(server, room, 1), relay.transport(1, fpB))
        val depsA = ChatDependencies(TinkChatCipher, vaultA)
        val depsB = ChatDependencies(TinkChatCipher, vaultB)

        // First persist a legacy unverified chat (peerKey != null, verified = false, trustMode = null).
        val legacyA = ChatController(targetA, depsA, trustOnFirstUse = false)
        val legacyB = ChatController(targetB, depsB, trustOnFirstUse = false)
        legacyA.refresh()
        legacyB.refresh()
        legacyA.refresh()
        assertEquals(ChatPhase.Verify, legacyA.ui.value.phase)
        assertNull(legacyA.ui.value.trustMode)

        // Reopening with trustOnFirstUse = true must NOT auto-verify the legacy pending chat.
        val tofuA = ChatController(targetA, depsA, trustOnFirstUse = true)
        tofuA.refresh()
        assertEquals(ChatPhase.Verify, tofuA.ui.value.phase)
        assertNull(tofuA.ui.value.trustMode)
        assertFalse(tofuA.send("must require safety code"))

        val mail = RoomMessenger(listOf(FriendsChatPeer("B", targetA)), depsA, pass = null, me = "A")
        val job = launch { mail.poll() }
        try {
            withTimeout(10_000L) {
                while (mail.safetyCode("B") == null) delay(50)
            }
            assertFalse(mail.isTofu("B"))
            assertFalse(mail.ready("B"))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test
    fun hmacInvitationUpgradesTofuTrustModeToHmac() = runBlocking {
        val relay = PairRelay()
        val vaultA = MemoryVault()
        val server = "https://waltz.test/waltz"
        val room = "upgrade-pair"
        val fpA = "a".repeat(64)
        val fpB = "b".repeat(64)
        val contextA = ChatCipherContext(server, room, 0)
        val contextB = ChatCipherContext(server, room, 1)
        val transportA = relay.transport(0, fpA)
        val pass = checkNotNull(RoomPass.load(vaultA, transportA, server, "g-upgrade", create = true))

        val idA = TinkChatCipher.createIdentity()
        val idB = TinkChatCipher.createIdentity()
        val encoder = java.util.Base64.getEncoder()
        val signedA = encoder.encodeToString(pass.publish(contextA, TinkChatCipher.publicKey(idA)))
        val signedB = encoder.encodeToString(pass.publish(contextB, TinkChatCipher.publicKey(idB)))
        relay.keys[0] = signedA
        relay.keys[1] = signedB

        val scopeA = ChatVaultScope(server, room, fpA)
        val priorState = """{"identity":"${encoder.encodeToString(idA)}","peerKey":"$signedB","verified":true,"blocked":false,"trustMode":"$TRUST_TOFU"}"""
        vaultA.write(scopeA, priorState.encodeToByteArray())

        val upgraded = ChatController(
            ChatTarget(contextA, transportA),
            ChatDependencies(TinkChatCipher, vaultA),
            invitation = pass,
            trustOnFirstUse = false,
        )
        upgraded.refresh()
        assertEquals(ChatPhase.Ready, upgraded.ui.value.phase)
        assertEquals(TRUST_HMAC, upgraded.ui.value.trustMode)
        val savedJson = checkNotNull(vaultA.read(scopeA)).decodeToString()
        assertTrue(savedJson.contains("\"trustMode\":\"$TRUST_HMAC\""), "Expected persisted trustMode=hmac, got $savedJson")
    }

    private class RoomFixture(wrong: String? = null, tofu: Boolean = false, protectA: Boolean = false) {
        private val nations = listOf("A", "B", "C")
        private val vaults = nations.associateWith { MemoryVault() }
        private val targets = nations.associateWith { mutableListOf<FriendsChatPeer>() }
        private val cipher = io.github.ray.greatpowers.TinkChatCipher
        private val relays = mutableMapOf<String, PairRelay>()
        private val messengers: MutableMap<String, RoomMessenger>
        private val rebuild: (nation: String, forceNoPass: Boolean) -> RoomMessenger
        private var jobs: List<Job> = emptyList()
        private var accepted = false
        val reports = mutableListOf<Triple<String, Long, String?>>()
        private val blockFiles = object : FriendsFiles {
            private val data = java.util.concurrent.ConcurrentHashMap<File, String>()
            override fun read(file: File): String? = data[file]
            override fun write(file: File, value: String) { data[file] = value }
            override fun delete(file: File) { data.remove(file) }
        }

        val a get() = messengers.getValue("A")
        val b get() = messengers.getValue("B")
        val c get() = messengers.getValue("C")
        val allRelays get() = relays.values.toList()

        init {
            require(wrong == null || wrong in nations)
            // Each player loads its RoomPass from its own vault; production gives
            // every invitee the same shared key, the wrong player a different one.
            val passes: Map<String, RoomPass?> = if (tofu) {
                nations.associateWith { null }
            } else {
                val correct = assertNotNullPass(
                    RoomPass.load(vaults.getValue("A"), inviteTransport("A"), SERVER, ROOM, create = true),
                )
                val wrongPass = wrong?.let {
                    assertNotNullPass(
                        RoomPass.load(vaults.getValue(it), inviteTransport(it), SERVER, ROOM, create = true),
                    )
                }
                nations.associateWith { name ->
                    if (name == wrong) wrongPass!! else {
                        val transport = inviteTransport(name)
                        val vault = vaults.getValue(name)
                        RoomPass.save(vault, transport, SERVER, ROOM, correct.invitation("ABCDEFGH").substringAfter('.'))
                        checkNotNull(RoomPass.load(vault, transport, SERVER, ROOM, create = false))
                    }
                }
            }

            // One independent pair server per pair, each player taking its seat in it.
            for ((x, y) in listOf("A" to "B", "A" to "C", "B" to "C")) {
                val relay = PairRelay()
                relays[x + y] = relay
                val room = "pair-${x.lowercase()}${y.lowercase()}"
                targets.getValue(x) += FriendsChatPeer(
                    y,
                    ChatTarget(ChatCipherContext(SERVER, room, 0), relay.transport(0, fingerprint(x))),
                )
                targets.getValue(y) += FriendsChatPeer(
                    x,
                    ChatTarget(ChatCipherContext(SERVER, room, 1), relay.transport(1, fingerprint(y))),
                )
            }
            fun messenger(nation: String, forceNoPass: Boolean = false) = RoomMessenger(
                targets.getValue(nation),
                ChatDependencies(cipher, vaults.getValue(nation)),
                if (forceNoPass) null else passes[nation],
                nation,
                protections = if (protectA && nation == "A") runBlocking {
                    ChatProtections.load(
                        File("test-blocks"), blockFiles,
                        rulesAccepted = { accepted },
                        acceptRules = { accepted = true },
                        report = { pair, seq, text -> reports += Triple(pair, seq, text) },
                    )
                } else null,
            )
            messengers = nations.associateWith { messenger(it) }.toMutableMap()
            rebuild = ::messenger
        }

        /** Same identity and storage, empty memory: what a killed process leaves behind. */
        fun restartA() {
            messengers["A"] = rebuild("A", false)
        }

        fun restartB() {
            messengers["B"] = rebuild("B", false)
        }

        fun corruptBReadReceipt() {
            val scope = ChatVaultScope(SERVER, "pair-ab", fingerprint("B"), readReceiptSeat = 1)
            val vault = vaults.getValue("B")
            checkNotNull(vault.read(scope)).fill(0)
            vault.write(scope, "{".encodeToByteArray())
        }

        fun restartAWithoutPass() {
            messengers["A"] = rebuild("A", true)
        }

        fun failNextSenderWrite(pair: String) {
            val scope = ChatVaultScope(SERVER, "pair-${pair.lowercase()}", fingerprint("A"))
            vaults.getValue("A").failNextWrite(scope)
        }

        suspend fun readMarks(nation: String, peer: String): Set<String> {
            val target = targets.getValue(nation).single { it.nation == peer }.target
            return ChatReadReceipts(vaults.getValue(nation)).observe(target).first().getOrThrow()
        }

        fun relay(pair: String) = relays.getValue(pair)

        fun published(pair: String, seat: Int): Boolean = relays.getValue(pair).keys[seat].isNotEmpty()

        fun relayBodiesContain(text: String) = relays.values.any { relay ->
            relay.messages.any { it.body.contains(text) }
        }

        fun vaultsContain(text: String) = vaults.values.any { vault ->
            vault.values.any { it.decodeToString().contains(text) }
        }

        fun start(scope: CoroutineScope) {
            jobs = listOf(a, b, c).map { messenger -> scope.launch { messenger.poll() } }
        }

        fun startOne(scope: CoroutineScope, messenger: RoomMessenger) {
            jobs = jobs + scope.launch { messenger.poll() }
        }

        suspend fun stop() {
            jobs.forEach { it.cancel() }
            jobs.forEach { it.cancelAndJoin() }
            jobs = emptyList()
        }

        suspend fun await(description: String, condition: () -> Boolean) {
            try {
                withTimeout(TIMEOUT_MS) {
                    while (!condition()) delay(50)
                }
            } catch (e: TimeoutCancellationException) {
                throw AssertionError("Timed out waiting for $description", e)
            }
        }

        private fun fingerprint(nation: String) = ('a' + nations.indexOf(nation)).toString().repeat(64)

        private fun inviteTransport(nation: String) = object : ChatTransport {
            override fun fingerprint(): String = fingerprint(nation)
            override fun getChat(roomId: String, after: Long): ChatPage =
                ChatPage(roomId, 0, listOf("", ""), emptyList(), false)
            override fun publishKey(roomId: String, key: String) = Unit
            override fun postChat(roomId: String, packet: ChatOutgoing): Long =
                throw IOException("invitation transport is not a pair server")
        }

        private fun assertNotNullPass(pass: RoomPass?) = checkNotNull(pass) { "no invitation pass created" }

        private companion object {
            const val SERVER = "https://waltz.test/waltz"
            const val ROOM = "g1"
            const val TIMEOUT_MS = 20_000L
        }
    }

    private class MemoryVault : ChatVault {
        private val data = java.util.concurrent.ConcurrentHashMap<ChatVaultScope, ByteArray>()
        private val failedWrites = java.util.concurrent.ConcurrentHashMap.newKeySet<ChatVaultScope>()
        val values get() = data.values

        fun failNextWrite(scope: ChatVaultScope) {
            failedWrites += scope
        }

        override fun read(scope: ChatVaultScope): ByteArray? = data[scope]?.copyOf()

        override fun write(scope: ChatVaultScope, opaqueState: ByteArray) {
            if (failedWrites.remove(scope)) throw IOException("injected chat storage failure")
            data[scope] = opaqueState.copyOf()
        }
    }

    /** One pair's server, adapted from ChatControllerTest's MemoryRelay. */
    private class PairRelay {
        val keys = java.util.concurrent.CopyOnWriteArrayList(listOf("", ""))
        val messages = java.util.concurrent.CopyOnWriteArrayList<ChatEnvelope>()
        private val loseNextReply = java.util.concurrent.atomic.AtomicBoolean(false)
        private val dropNext = java.util.concurrent.atomic.AtomicBoolean(false)
        @Volatile var rejectPosts = false
        @Volatile var rejectedPost: String? = null
        val postAttempts = java.util.concurrent.atomic.AtomicInteger()
        @Volatile var hiddenFeedSeat: Int? = null
        @Volatile var onNextPost: (() -> Unit)? = null

        fun dropNextBeforeStoring() {
            dropNext.set(true)
        }

        fun loseNextReplyAfterStoring() {
            loseNextReply.set(true)
        }

        fun transport(seat: Int, fingerprint: String) = object : ChatTransport {
            override fun fingerprint(): String = fingerprint

            override fun getChat(roomId: String, after: Long): ChatPage =
                ChatPage(
                    roomId, seat, keys.toList(),
                    if (seat == hiddenFeedSeat) emptyList() else messages.filter { it.seq > after },
                    false,
                )

            override fun publishKey(roomId: String, key: String) {
                keys[seat] = key
            }

            override fun postChat(roomId: String, packet: ChatOutgoing): Long {
                postAttempts.incrementAndGet()
                onNextPost?.also { onNextPost = null }?.invoke()
                rejectedPost?.let { throw ApiFailure(409, it) }
                if (rejectPosts || dropNext.getAndSet(false)) throw IOException("connection lost before delivery")
                val existing = messages.firstOrNull { it.seat == seat && it.id == packet.id }
                if (existing != null) {
                    check(existing.body == packet.body)
                    return existing.seq
                }
                val sequence = messages.size.toLong() + 1
                messages += ChatEnvelope(sequence, seat, packet.id, packet.body)
                if (loseNextReply.getAndSet(false)) {
                    throw IOException("reply lost after storing packet")
                }
                return sequence
            }
        }
    }

}
