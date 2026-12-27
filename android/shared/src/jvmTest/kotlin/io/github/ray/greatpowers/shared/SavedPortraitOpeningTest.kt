package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.FakeSaveStore
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.LocalTestInsets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SavedPortraitOpeningTest {
    @Test
    fun avelmarFromSavedGamesOpensClearOfTheMeasuredHud() = runSkikoComposeUiTest(Size(360f, 800f), Density(1f)) {
        val scores = requireNotNull(javaClass.getResource("/scores/scores_veyrnel.json")).readText()
        val opening = CoreJson.decodeFromJsonElement(
            StateDto.serializer(), CoreJson.parseToJsonElement(scores).jsonObject.getValue("states").jsonArray.first(),
        )
        val fake = FakeCoreEngine()
        val save = """{"version":1,"variant":"veyrnel","seed":1,"human":"Avelmar","phase":{"year":3018,"season":"Spring","type":"Movement"},"units":{}}"""
        val engine = object : CoreEngine by fake {
            override suspend fun load(saveJson: String): String {
                assertEquals(save, saveJson)
                val handle = CoreJson.decodeFromString(GameHandleDto.serializer(), fake.load(Fixtures.read("save_classical_england_f1901a.json")))
                val state = opening.copy(gameId = handle.gameId, human = "Avelmar")
                return CoreJson.encodeToString(GameHandleDto.serializer(), handle.copy(state = state))
            }
        }
        val store = FakeSaveStore().apply {
            files["avelmar"] = save
            addIndexEntry(SaveIndexEntry(saveId = "avelmar", updatedAt = "2026-12-25T10:00:00Z", variant = "veyrnel", human = "Avelmar"))
        }
        val repository = GameRepository(engine)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val home = HomeStateHolder(repository, scope, store)
            val game = GameStateHolder(repository, scope, store = store)
            val navigator = AppNavigator()
            setContent {
                CompositionLocalProvider(LocalTestInsets provides WindowInsets(top = 22)) {
                    GreatPowersApp(home, navigator, game = game, allMaps = true)
                }
            }
            onNodeWithTag("btn:saved-games").performClick()
            waitUntilAtLeastOneExists(hasTestTag("save-row:avelmar"), 10_000)
            onNodeWithTag("save-row:avelmar").performClick()
            waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 10_000)
            waitForIdle()

            val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode()
            val view = map.config[MapViewStateKey]
            val phaseBottom = onNodeWithTag("phase-pill", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
            val head = onNodeWithTag("top-bar-glass", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom
            val foot = onNodeWithTag("rail", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            val reach = PieceSizes.TOKEN_DP * maxOf(PieceSizes.REACH_MARK, PieceSizes.REACH_BADGE) * PieceSizes.screenScale(view.zoom)
            val model = ShippedMap.modelOf("veyrnel")
            val own = opening.units.filter { it.nation == "Avelmar" }
            assertEquals(setOf("car", "for", "gra"), own.map { it.province }.toSet())
            assertEquals(96f, phaseBottom, 2f, "The compact S21 phase display")
            for (unit in own) {
                val anchor = requireNotNull(model.unitAnchor(unit.province))
                val y = view.mapToView(anchor.x, anchor.y).y + map.boundsInRoot.top
                assertTrue(y - reach >= head && y + reach <= foot, "${unit.province} at $y with reach $reach vs HUD $head..$foot")
            }
        } finally {
            scope.cancel()
        }
    }
}
