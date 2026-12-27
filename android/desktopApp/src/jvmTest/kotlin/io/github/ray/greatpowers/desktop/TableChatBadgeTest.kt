package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.TableChatControl
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class TableChatBadgeTest {
    @Test
    fun countBadgeStaysInsideChatButtonAndAnnouncesExactCount() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.ENGLISH)
        try {
            for (scale in listOf(1f, 2f)) {
                val unread = mutableIntStateOf(0)
                var taps = 0
                runSkikoComposeUiTest(Size(480f, 240f), Density(2f, fontScale = scale)) {
                    setContent {
                        Box(Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                            TableChatControl(unread.intValue) { taps++ }
                        }
                    }
                    val button = onNodeWithTag("friends:chat")
                    val badge = onNodeWithTag("friends:unread", useUnmergedTree = true)
                    button.assertContentDescriptionEquals("Chat")
                    badge.assertDoesNotExist()
                    val initialTarget = button.fetchSemanticsNode().boundsInRoot
                    for (count in listOf(1, 24, 100)) {
                        runOnIdle { unread.intValue = count }
                        val label = if (count == 1) "Chat, 1 unread message" else "Chat, $count unread messages"
                        button.assertContentDescriptionEquals(label)
                        val target = button.fetchSemanticsNode().boundsInRoot
                        val mark = badge.fetchSemanticsNode().boundsInRoot
                        assertTrue(target.width >= 96f && target.height >= 96f)
                        assertEquals(initialTarget, target, "chat should not move when unread count changes")
                        assertTrue(mark.left >= target.left && mark.right <= target.right)
                        assertTrue(mark.top >= target.top && mark.bottom <= target.bottom)
                        if (count == 1) assertEquals(mark.width, mark.height, 1f)
                        val pixels = badge.captureToImage().toPixelMap()
                        assertTrue((0 until pixels.height).any { y ->
                            (0 until pixels.width).any { x ->
                                val color = pixels[x, y]
                                color.red > 0.65f && color.green < 0.25f && color.blue < 0.25f
                            }
                        }, "unread badge should render in red")
                        if (scale == 2f && count == 100) {
                            val buttonPixels = button.captureToImage().toPixelMap()
                            val badgeBottom = (mark.bottom - target.top).toInt()
                            assertTrue((badgeBottom until buttonPixels.height).any { y ->
                                (0 until buttonPixels.width).any { x ->
                                    val color = buttonPixels[x, y]
                                    color.red > 0.75f && color.green > 0.55f && color.blue < 0.5f
                                }
                            }, "envelope should still be visible below the enlarged 99+ badge")
                        }
                        button.performTouchInput { click() }
                    }
                    runOnIdle {
                        assertEquals(3, taps)
                        unread.intValue = 0
                    }
                    badge.assertDoesNotExist()
                    button.assertContentDescriptionEquals("Chat")
                }
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
