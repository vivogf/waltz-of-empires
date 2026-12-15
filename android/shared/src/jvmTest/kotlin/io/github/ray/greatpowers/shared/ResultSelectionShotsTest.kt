package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.map.BusyF1904
import io.github.ray.greatpowers.shared.map.F1901
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTilesPendingKey
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import javax.imageio.ImageIO
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Shots of picking an order in the turn results on the Game screen, phone, English and Russian,
 * font 100% and 130%, with the real tiles: no pick; Tyrolia's attack on Venice with Trieste's
 * support picked (busy Fall 1904); the North Sea's convoy picked (Fall 1901); the same attack
 * under «До хода», the pick kept. For review; the PNGs go to `build/results-tap/`.
 */
@OptIn(ExperimentalTestApi::class)
class ResultSelectionShotsTest {
    private val out = File("build/results-tap").apply { mkdirs() }

    private fun ComposeUiTest.open(scope: CoroutineScope, replay: String): GameStateHolder {
        val base = FakeCoreEngine()
        val engine = object : CoreEngine by base {
            override suspend fun replay(gameId: String, turn: Int): String = replay
        }
        val game = GameStateHolder(GameRepository(engine), scope, settings = MemoryAppSettings(false)).apply { pickGuardMs = 0 }
        game.newGame()
        setContent { MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } } }
        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
        waitUntil(timeoutMillis = 10_000) { game.orders.value.entry != null }
        game.openHistory()
        waitUntil(timeoutMillis = 10_000) { game.resultsView.value != null }
        return game
    }

    /** Waits for the camera to stand still and every tile to land. */
    private fun ComposeUiTest.settle() {
        var last: MapViewState? = null
        waitUntil(timeoutMillis = 15_000) {
            waitForIdle()
            val c = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config
            val now = c.getOrNull(MapViewStateKey)
            (now != null && now == last && c[MapTilesPendingKey] == 0).also { last = now }
        }
        Thread.sleep(200)
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        settle()
        val file = File(out, "$name.png")
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
        assertTrue(file.length() > 0)
    }

    @Test
    fun renderPicks() {
        for (locale in listOf("en", "ru")) for (font in listOf(1f, 1.3f)) {
            val tag = "$locale-${(font * 100).toInt()}"
            runAt(TestScreen.PHONE, locale, font) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val game = open(scope, BusyF1904.replayJson)
                shot("$tag-1-no-pick")
                val v = game.resultsView.value!!
                game.tapResult(v.marks.indexOfFirst { it.order == listOf("tyr", "Move", "ven") })
                shot("$tag-2-attack-with-support")
                game.toggleResultsBefore()
                shot("$tag-4-before-turn-pick-kept")
                scope.cancel()
            }
            runAt(TestScreen.PHONE, locale, font) {
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val game = open(scope, F1901.replayJson)
                val v = game.resultsView.value!!
                game.tapResult(v.marks.indexOfFirst { it.order.getOrNull(1) == "Convoy" })
                shot("$tag-3-convoy")
                scope.cancel()
            }
        }
    }

    /**
     * The final review's scenes, Russian at 100 %: «До хода», then «Спорные» (F1); Tyrolia's
     * attack on Venice picked, at the camera's zoom, its name pills beside the pieces (F2).
     */
    @Test
    fun renderReviewFixes() = runAt(TestScreen.PHONE, "ru", 1f) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val game = open(scope, BusyF1904.replayJson)
        val v = game.resultsView.value!!
        game.tapResult(v.marks.indexOfFirst { it.order == listOf("tyr", "Move", "ven") })
        shot("fix-f2-pick-tyr-ven")
        game.toggleResultsBefore()
        game.chooseResultsFilter(ResultsFilter.Contested)
        shot("fix-f1-before-then-contested")
        scope.cancel()
    }

    /**
     * The tap re-check's scenes (N-A, N-B), at one scale: the overview, Albania's move on Greece
     * picked and order entry after «Дальше» on the phone in English at 100 %; Apulia's move on
     * Venice picked on the small phone in Russian at 130 %.
     */
    @Test
    fun renderRecheckFixes() {
        runAt(TestScreen.PHONE, "en", 1f) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val game = open(scope, BusyF1904.replayJson)
            shot("recheck-phone-en100-overview")
            val v = game.resultsView.value!!
            game.tapResult(v.marks.indexOfFirst { it.order == listOf("alb", "Move", "gre") })
            shot("recheck-phone-en100-pick-alb-gre")
            game.dismissResults()
            shot("recheck-phone-en100-entry-after-next")
            scope.cancel()
        }
        runAt(TestScreen.SMALL, "ru", 1.3f) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val game = open(scope, BusyF1904.replayJson)
            val v = game.resultsView.value!!
            game.tapResult(v.marks.indexOfFirst { it.order == listOf("apu", "Move", "ven") })
            shot("recheck-small-ru130-pick-apu-ven")
            scope.cancel()
        }
    }
}
