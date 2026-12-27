package io.github.ray.greatpowers.shared

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SaveIndexEntry
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.FakeSaveStore
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.RELEASE_MAPS
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import io.github.ray.greatpowers.shared.ui.pickerVariants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A save on a map the release build does not offer for a new game. */
private val WWII_SAVE = """
{"version":1,"variant":"wwii","seed":1,"human":"Germany","botLevels":{},
 "phase":{"year":1940,"season":"Spring","type":"Movement"},"units":{},"supplyCenters":{},
 "dislodgeds":{},"dislodgers":{},"bounces":{},"control":{},"pendingOrders":{},
 "history":[],"winner":"","finished":false,"draw":false}
""".trimIndent()

/** Release builds offer only the classic map for a new game; debug builds offer every map; old saves stay playable. */
@OptIn(ExperimentalTestApi::class)
class ReleaseMapsTest {
    private val variants = fixtureVariants()
    private val classic = listOf("classical", "classical-fva", "classical-gvi")

    private fun ComposeUiTest.variantTags(): List<String> =
        onAllNodes(androidx.compose.ui.test.SemanticsMatcher("variant row") { n ->
            n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("variant:") == true
        }).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("variant:") }

    @Test
    fun releaseOffersExactlyTheThreeClassicMaps() = runAt {
        assertEquals(classic, RELEASE_MAPS)
        assertEquals(classic, pickerVariants(variants, allMaps = false).map { it.id })
        setContent { NewGameScreen(VariantsLoad.Loaded(variants), null, onPick = {}, onStart = {}, allMaps = false) }
        assertEquals(classic, variantTags())
    }

    @Test
    fun debugOffersEveryPickerMap() = runAt {
        val all = variants.filter { it.inPicker }.map { it.id }
        assertEquals(14, all.size)
        assertEquals(all, pickerVariants(variants, allMaps = true).map { it.id })
        setContent { NewGameScreen(VariantsLoad.Loaded(variants), null, onPick = {}, onStart = {}, allMaps = true) }
        assertEquals(all, variantTags())
    }

    @Test
    fun internalMapIsAbsentFromEveryPicker() {
        assertFalse("middleearth" in RELEASE_MAPS)
        assertFalse(pickerVariants(variants, allMaps = false).any { it.id == "middleearth" })
        assertFalse(pickerVariants(variants, allMaps = true).any { it.id == "middleearth" })
    }

    @Test
    fun aSaveOnAHiddenMapStillListsAndLoadsInTheReleaseApp() = runAt {
        val fake = FakeCoreEngine()
        val loaded = mutableListOf<String>()
        // The fake core plays only its classical fixture; the test checks the wwii save reaches the core.
        val engine = object : CoreEngine by fake {
            override suspend fun load(saveJson: String): String {
                loaded += saveJson
                return fake.load(Fixtures.read("save_classical_england_f1901a.json"))
            }
        }
        val store = FakeSaveStore()
        store.files["w"] = WWII_SAVE
        store.addIndexEntry(SaveIndexEntry(saveId = "w", updatedAt = "2026-12-01T10:00:00Z", variant = "wwii", human = "Germany"))
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(engine)
        val home = HomeStateHolder(repo, scope, store)
        val game = GameStateHolder(repo, scope, store = store)
        val navigator = AppNavigator()
        setContent { GreatPowersApp(home, navigator, game = game, allMaps = false) }

        // The new-game sheet hides wwii.
        navigator.push(Overlay.NewGame)
        waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
        assertEquals(classic, variantTags())
        navigator.back()

        // The saved games list shows the hidden map by name.
        navigator.push(Overlay.SavedGames)
        waitUntilAtLeastOneExists(hasTestTag("save-row:w"), 10_000)
        val map = onNodeWithTag("save-map:w", useUnmergedTree = true).fetchSemanticsNode()
            .config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        assertEquals("World War II", map)
        navigator.back()

        // Continue names the hidden map and opens its save.
        waitUntilAtLeastOneExists(hasTestTag("btn:continue") and hasText("World War II", substring = true), 10_000)
        onNodeWithTag("btn:continue").performClick()
        waitUntil(timeoutMillis = 10_000) { game.state.value is GameUiState.Ready }
        assertEquals(listOf(WWII_SAVE), loaded.map { it.trim() })
        assertTrue(store.deleted.isEmpty())
        scope.cancel()
    }
}
