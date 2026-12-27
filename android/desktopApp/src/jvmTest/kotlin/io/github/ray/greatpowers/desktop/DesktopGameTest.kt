package io.github.ray.greatpowers.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.map.LocalMapWheelZoom
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

@OptIn(ExperimentalTestApi::class)
class DesktopGameTest {
    @Test
    fun realGameAdvancesAndReopensAfterEngineRestart() = runBlocking {
        val scratch = Files.createTempDirectory("waltz-desktop-save-")
        val saves = DesktopSaves(scratch)
        val first = realCore()
        val second = realCore()
        try {
            val repository = GameRepository(first)
            assertTrue(repository.variants().any { it.id == "classical" })
            val game = repository.newGame(NewGameConfig(variant = "classical", seed = 1, human = "England", botLevel = "easy"))
            assertFailsWith<CoreException> { repository.state("missing") }
            assertTrue(repository.legalOrders(game.gameId, "England").toString().contains("lon"))
            val id = saves.newSaveId()
            saves.write(id, repository.save(game.gameId))
            repository.submit(game.gameId, "England", listOf(listOf("lon", "Move", "eng")))
            val advanced = repository.advance(game.gameId)
            saves.write(id, repository.save(game.gameId))
            assertEquals(id, saves.list().single().entry.saveId)
            assertEquals(advanced.state.phase, saves.list().single().entry.phase)
            first.close()
            val reopened = GameRepository(second).load(DesktopSaves(scratch).read(id))
            assertEquals(advanced.state.phase, reopened.state.phase)
            assertEquals(advanced.state.units, reopened.state.units)
            assertEquals(advanced.state.control, reopened.state.control)
        } finally {
            first.close()
            second.close()
            scratch.toFile().deleteRecursively()
        }
    }

    @Test
    fun desktopShowsLocalizedHomeAndPlayableMapWithMouseZoom() {
        val previousLocale = Locale.getDefault()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engine = realCore()
        val repository = GameRepository(engine)
        val scratch = Files.createTempDirectory("waltz-desktop-ui-")
        val store = DesktopSaves(scratch.resolve("saves"))
        val settings = DesktopSettings(scratch.resolve("settings.properties")).apply { setAnimation(false) }
        val home = HomeStateHolder(repository, scope, store, settings)
        val game = GameStateHolder(repository, scope, settings = settings, store = store)
        val nav = AppNavigator()
        val locale = mutableStateOf("en")
        val small = mutableStateOf(false)
        Locale.setDefault(Locale.ENGLISH)
        try {
            runSkikoComposeUiTest(Size(1180f, 760f), Density(1f)) {
                setContent {
                    key(locale.value) {
                        CompositionLocalProvider(LocalMapWheelZoom provides true) {
                            val modifier = if (small.value) Modifier.size(900.dp, 560.dp) else Modifier.fillMaxSize()
                            Box(modifier) {
                                GreatPowersApp(home, nav, game = game, settings = settings, fixedSeed = 1, mapOpensAtFit = true)
                            }
                        }
                    }
                }
                waitUntilAtLeastOneExists(hasText("New game"), 10_000)
                runOnIdle {
                    Locale.setDefault(Locale.forLanguageTag("ru"))
                    locale.value = "ru"
                }
                waitUntilAtLeastOneExists(hasText("Новая игра"), 10_000)
                onNodeWithTag("btn:new-game").performClick()
                waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
                onNodeWithTag("variant:classical").performClick()
                onNodeWithTag("power:England").performClick()
                onNodeWithTag("btn:power-continue").performClick()
                onNodeWithTag("btn:start").performClick()

                waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
                waitUntilAtLeastOneExists(hasTestTag("unit:lon"), 10_000)
                val map = onNodeWithTag(MAP_TAG)
                waitUntil(timeoutMillis = 10_000) { map.fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                val initial = map.fetchSemanticsNode().config[MapViewStateKey]
                map.performMouseInput {
                    moveTo(center)
                    scroll(-2f)
                }
                waitForIdle()
                val zoomed = map.fetchSemanticsNode().config[MapViewStateKey]
                assertTrue(zoomed.zoom > initial.zoom)
                map.performMouseInput { scroll(2f) }
                waitForIdle()
                assertEquals(initial.zoom, map.fetchSemanticsNode().config[MapViewStateKey].zoom, 0.002f)
                onNodeWithTag("unit:lon").performMouseInput { click() }
                waitForIdle()
                assertEquals("lon", game.selected.value)
                val opening = (game.state.value as GameUiState.Ready).game
                assertEquals("England", opening.human)
                onNodeWithTag("order-type:Hold").performClick()
                onNodeWithTag("btn:ready").performClick()
                onNodeWithTag("btn:ready-confirm").performClick()
                waitUntil(timeoutMillis = 10_000) {
                    val current = game.state.value as? GameUiState.Ready
                    current != null && current.game.phase != opening.phase && !game.orders.value.busy
                }
                val advanced = (game.state.value as GameUiState.Ready).game
                assertEquals(advanced.phase, runBlocking { store.list().single().entry.phase })
                runOnIdle { small.value = true }
                waitForIdle()
                assertEquals(900, map.fetchSemanticsNode().size.width)
                assertEquals(advanced.phase, (game.state.value as GameUiState.Ready).game.phase)
            }
        } finally {
            scope.cancel()
            runBlocking { engine.close() }
            Locale.setDefault(previousLocale)
            runBlocking { settings.finish() }
            scratch.toFile().deleteRecursively()
        }
    }

    private fun realCore(): SidecarEngine =
        SidecarEngine(Path.of(checkNotNull(System.getProperty("waltz.core")) { "Supply -PwaltzCore to test with the Go binary" }))
}
