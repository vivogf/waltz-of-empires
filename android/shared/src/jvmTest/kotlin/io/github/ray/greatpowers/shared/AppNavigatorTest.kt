package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.NewGameDraft
import io.github.ray.greatpowers.shared.ui.NewGameStep
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.UiNav
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The mode and overlay stack of architecture §13 and the system back order (VAL-CROSS-010). */
class AppNavigatorTest {
    @Test
    fun backInAGamePopsOverlaysThenLeavesForHomeThenIsNotHandled() {
        val n = AppNavigator()
        n.setMode(AppMode.Game)
        n.push(Overlay.Menu)
        n.openRules("classical")
        assertEquals(UiNav(AppMode.Game, listOf(Overlay.Menu, Overlay.Rules)), n.nav.value)
        assertEquals(Overlay.Rules, n.shown)
        assertTrue(n.back())
        assertEquals(Overlay.Menu, n.shown)
        assertTrue(n.back())
        assertEquals(AppMode.Game, n.shown)
        assertTrue(n.back())
        assertEquals(UiNav(AppMode.Home), n.nav.value)
        assertFalse(n.back())
        assertEquals(AppMode.Home, n.shown)
    }

    @Test
    fun newGameSheetBackReturnsToTheMapListFirst() {
        val n = AppNavigator()
        n.push(Overlay.NewGame)
        n.pickVariant("classical")
        n.openRules("classical")
        assertTrue(n.back())
        assertEquals(Overlay.NewGame, n.top)
        assertEquals("classical", n.newGame.value.variant)
        assertTrue(n.back())
        assertEquals(Overlay.NewGame, n.top)
        assertNull(n.newGame.value.variant)
        assertTrue(n.back())
        assertNull(n.top)
        assertFalse(n.back())
    }

    @Test
    fun newGameBackGoesOneStepAtATime() {
        val n = AppNavigator()
        n.push(Overlay.NewGame)
        assertEquals(NewGameStep.Map, n.newGame.value.step)
        n.pickVariant("classical")
        assertEquals(NewGameStep.Power, n.newGame.value.step)
        n.setNewGame(n.newGame.value.copy(power = "England", level = "hard"))
        assertEquals(NewGameStep.Level, n.newGame.value.step)
        assertTrue(n.back())
        assertEquals(NewGameDraft(variant = "classical"), n.newGame.value)
        assertEquals(Overlay.NewGame, n.top)
        assertTrue(n.back())
        assertEquals(NewGameDraft(), n.newGame.value)
        assertEquals(Overlay.NewGame, n.top)
        assertTrue(n.back())
        assertNull(n.top)
    }

    @Test
    fun onlyTheNewGameSheetIgnoresOutsideTaps() {
        assertEquals(listOf(Overlay.NewGame), Overlay.entries.filter { !it.dismissable })
    }

    @Test
    fun pushMovesAnOpenOverlayToTheTopAndSetModeClosesAll() {
        val n = AppNavigator()
        n.push(Overlay.Settings)
        n.push(Overlay.Authors)
        n.push(Overlay.Settings)
        assertEquals(listOf(Overlay.Authors, Overlay.Settings), n.nav.value.overlays)
        n.close(Overlay.Authors)
        assertEquals(listOf(Overlay.Settings), n.nav.value.overlays)
        n.pickVariant("hundred")
        n.push(Overlay.NewGame)
        assertNull(n.newGame.value.variant, "the New game sheet starts on the map list")
        n.setMode(AppMode.Game)
        assertEquals(UiNav(AppMode.Game), n.nav.value)
        n.setMode(AppMode.Tutorial)
        assertTrue(n.back())
        assertEquals(AppMode.Home, n.mode)
    }

    @Test
    fun overlayTagsAreTheSheetTags() {
        assertEquals(
            listOf("sheet:newgame", "sheet:saves", "sheet:settings", "sheet:rules", "sheet:authors", "sheet:menu", "scores-card"),
            Overlay.entries.map { it.tag },
        )
    }
}
