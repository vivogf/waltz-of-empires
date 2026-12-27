package io.github.ray.greatpowers.desktop

import androidx.compose.ui.geometry.Rect
import io.github.ray.greatpowers.ALL
import io.github.ray.greatpowers.ChatEditorTarget
import io.github.ray.greatpowers.RoomLine
import io.github.ray.greatpowers.visibleChatLines
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InvitationDialogTest {
    @Test
    fun queuedKeyboardEventsCannotUseANewChannelOrAnEarlierVisitToTheSameChannel() {
        val privateEditor = ChatEditorTarget("France", 0)
        assertTrue(privateEditor.matches("France", 0))
        assertFalse(privateEditor.matches(ALL, 1))
        assertFalse(privateEditor.matches("France", 2))
        assertTrue(ChatEditorTarget(ALL, 1).matches(ALL, 1))
    }

    @Test
    fun onlyLaidOutMessagesIntersectingTheVisibleHistoryAreRead() {
        val old = line("old")
        val partlyVisible = line("partlyVisible")
        val recent = line("recent")
        val own = line("own", mine = true)
        val next = line("next")
        val notLaidOut = line("notLaidOut")
        val history = listOf(old, partlyVisible, recent, own, next, notLaidOut)
        val bounds = mapOf(
            old.id to Rect(0f, 0f, 100f, 12f),
            partlyVisible.id to Rect(0f, 20f, 100f, 46f),
            recent.id to Rect(0f, 54f, 100f, 75f),
            own.id to Rect(0f, 80f, 100f, 95f),
            next.id to Rect(0f, 100f, 100f, 120f),
        )
        val viewport = Rect(0f, 40f, 100f, 100f)
        assertEquals(listOf(partlyVisible, recent), visibleChatLines(history, bounds, viewport, canRead = true))
        assertEquals(listOf(old, partlyVisible), visibleChatLines(
            history, bounds, Rect(0f, 0f, 100f, 40f), canRead = true,
        ))
        assertTrue(visibleChatLines(history, bounds, Rect(0f, 60f, 100f, 60f), canRead = true).isEmpty())
        assertTrue(visibleChatLines(history, bounds, viewport, canRead = false).isEmpty())
    }

    private fun line(id: String, mine: Boolean = false) =
        RoomLine(id, mine, "France", "Synthetic message", sequence = 0, packetId = id)
}
