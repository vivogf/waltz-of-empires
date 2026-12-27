package io.github.ray.greatpowers.shared

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.unit.toSize
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapLabelTexts
import io.github.ray.greatpowers.shared.map.powerNameKey
import io.github.ray.greatpowers.shared.map.rememberMapLabels
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.MapPowerColours
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.Overlay
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import io.github.ray.greatpowers.shared.ui.derivedFromVdiplomacy
import io.github.ray.greatpowers.shared.ui.pickerVariants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import io.github.ray.greatpowers.shared.map.MapModel
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Time limit for loading one map in [MapPickerTest.everyVariantLoadsItsOwnMapWithItsPowers]. */
private const val MAP_LOAD_LIMIT_S = 60L

/** Map picker (VAL-VAR-033..035), Rules (VAL-VAR-036) and Authors & Licenses (VAL-VAR-037/038). */
@OptIn(ExperimentalTestApi::class)
class MapPickerTest {
    private val variants = fixtureVariants()
    private val picker = pickerVariants(variants)

    /** Power counts from the Expected numbers table of the validation contract. */
    private val expectedPowers = mapOf(
        "classical" to 7, "classical-fva" to 2, "classical-gvi" to 2, "coldwar" to 2, "ancientmediterranean" to 5,
        "civilwar" to 2, "wwii" to 5, "southamerica4" to 4, "northseawars" to 4, "treatyofverdun" to 3,
        "hundred" to 3, "atlanticcolonies" to 4, "veyrnel" to 6, "sengoku8" to 8,
    )

    private fun ComposeUiTest.text(tag: String): String {
        val c = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().config
        return (c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty())
    }

    private fun ComposeUiTest.allText(tag: String): String {
        val node = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        fun collect(n: androidx.compose.ui.semantics.SemanticsNode): List<String> =
            n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap(::collect)
        return collect(node).joinToString("\n")
    }

    private fun ComposeUiTest.tags(prefix: String): List<String> =
        onAllNodes(hasTestTagStartingWith(prefix)).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix(prefix) }

    private fun hasTestTagStartingWith(prefix: String) =
        androidx.compose.ui.test.SemanticsMatcher("tag starts with $prefix") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }

    private fun SemanticsNodeInteraction.tapShown() {
        runCatching { performScrollTo() }
        performClick()
    }

    @Test
    fun pickerListsMapsInTheCoreOrderWithoutPure() = runAt {
        setContent { NewGameScreen(VariantsLoad.Loaded(variants), null, onPick = {}, onStart = {}) }
        assertEquals(expectedPowers.keys.toList(), tags("variant:"))
        assertEquals(expectedPowers.size, picker.size)
        onNodeWithTag("variant:pure").assertDoesNotExist()
        picker.forEach { v ->
            assertEquals(v.name, text("variant-name:${v.id}"))
            assertEquals("${expectedPowers.getValue(v.id)} powers", text("variant-powers:${v.id}"))
        }
    }

    @Test
    fun veyrnelHasItsSixPowersNamesAndMapCounts() {
        val v = variants.single { it.id == "veyrnel" }
        assertEquals("Veyrnel", v.name)
        assertEquals("Вейрнель", v.nameRu)
        assertEquals(listOf("Avelmar", "Nelvaris", "Orsent", "Seymora", "Tavrenia", "Tulmara"), v.nations)
        assertEquals(16, v.soloSCs)
        assertEquals(3048, v.lastYear)
        val model = runBlocking { MapAssets.load(v.id) }
        assertEquals(68, model.json.provinces.size)
        assertEquals(30, model.json.anchors.sc.size)
    }

    /** VAL-UI-025: under each map card a strip of dots in the map colours of its powers (shot-newgame-step1.png). */
    @Test
    fun everyMapCardHasADotPerPowerInTheMapColours() {
        picker.forEach { v ->
            val model = runBlocking { MapAssets.load(v.id) }
            val colours = runBlocking { MapPowerColours.get(v.id) }
            v.nations.forEach { nation -> assertEquals(model.powerColors[nation], colours[nation], "${v.id} $nation") }
        }
        runAt {
            setContent { NewGameScreen(VariantsLoad.Loaded(variants), null, onPick = {}, onStart = {}) }
            waitForIdle()
            picker.forEach { v ->
                val strip = onNodeWithTag("variant-dots:${v.id}", useUnmergedTree = true).fetchSemanticsNode()
                assertTrue(strip.size.width > 0 && strip.size.height > 0, v.id)
                // Own boxes, not boundsInRoot: those are clipped to the scroll window.
                fun box(n: androidx.compose.ui.semantics.SemanticsNode) = androidx.compose.ui.geometry.Rect(n.positionInRoot, n.size.toSize())
                val card = box(onNodeWithTag("variant:${v.id}").fetchSemanticsNode())
                val name = box(onNodeWithTag("variant-name:${v.id}", useUnmergedTree = true).fetchSemanticsNode())
                val dots = box(strip)
                assertTrue(dots.top >= name.bottom && dots.bottom <= card.bottom + 0.5f, "${v.id}: dots $dots not under the name in $card")
            }
        }
    }

    @Test
    fun pickerUsesTheRussianNamesInRussian() = runAt(locale = "ru") {
        setContent { NewGameScreen(VariantsLoad.Loaded(variants), null, onPick = {}, onStart = {}) }
        picker.forEach { v ->
            assertTrue(v.nameRu.isNotEmpty(), v.id)
            assertEquals(v.nameRu, text("variant-name:${v.id}"))
        }
        assertEquals("Держав: 5", text("variant-powers:wwii"))
    }

    @Test
    fun everyMapOffersItsOwnPowersAndStartsAGameOnThatMap() = runAt {
        var picked by mutableStateOf<String?>(null)
        var started: NewGameConfig? = null
        setContent { NewGameScreen(VariantsLoad.Loaded(variants), picked, onPick = { picked = it }, seed = 7, onStart = { started = it }, onBack = {}, onRules = {}) }
        picker.forEach { v ->
            onNodeWithTag("variant:${v.id}").tapShown()
            waitForIdle()
            assertEquals(v.nations.toSet(), tags("power:").toSet(), v.id)
            assertEquals(v.nations.size, tags("power:").size, v.id)
            assertEquals(expectedPowers.getValue(v.id), v.nations.size, v.id)
            onNodeWithTag("btn:rules").assertExists()
            onNodeWithTag("level:normal").assertDoesNotExist()
            val human = v.nations.last()
            onNodeWithTag("power:$human").tapShown()
            onNodeWithTag("level:normal").assertDoesNotExist()
            assertEquals(null, started, v.id)
            onNodeWithTag("btn:power-continue").tapShown()
            // Step 3: normal is preselected; a level tap alone does not start the game.
            onNodeWithTag("level:normal").assertIsSelected()
            onNodeWithTag("level:hard").tapShown()
            assertEquals(null, started, v.id)
            onNodeWithTag("level:normal").tapShown()
            onNodeWithTag("btn:start").tapShown()
            assertEquals(NewGameConfig(v.id, 7, human, "normal"), started, v.id)
            started = null
            // Back: step 3 → step 2 → step 1.
            onNodeWithTag("btn:back").tapShown()
            waitForIdle()
            onNodeWithTag("power:$human").assertExists()
            onNodeWithTag("btn:back").tapShown()
            waitForIdle()
            onNodeWithTag("variant:classical").assertExists()
        }
    }

    @Test
    fun everyNationHasANameInEnglishAndRussian() {
        val keys = Res.allStringResources.keys
        variants.flatMap { it.nations }.distinct().forEach { nation -> assertTrue(powerNameKey(nation) in keys, nation) }
        assertEquals("power_soviet_russia", powerNameKey("Soviet Russia"))
        assertEquals("power_east_francia", powerNameKey("East Francia"))
    }

    @Test
    fun powerChipsShowNamesOfMultiWordNations() = runAt(locale = "ru") {
        setContent { NewGameScreen(VariantsLoad.Loaded(variants), "wwii", onPick = {}, onStart = {}) }
        assertTrue(allText("power:Soviet Russia").contains("Советская Россия"))
    }

    private class App(val home: HomeStateHolder, val navigator: AppNavigator, val scope: CoroutineScope)

    private fun ComposeUiTest.app(start: AppMode = AppMode.Home): App {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = GameRepository(FakeCoreEngine())
        val home = HomeStateHolder(repo, scope)
        val navigator = AppNavigator(start)
        val game = GameStateHolder(repo, scope)
        setContent { GreatPowersApp(home, navigator, game = game) }
        return App(home, navigator, scope)
    }

    @Test
    fun rulesOfEveryMapAreReachableFromThePowerStep() = runAt {
        val a = app()
        onNodeWithTag("btn:new-game").performClick()
        waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
        picker.forEach { v ->
            onNodeWithTag("variant:${v.id}").tapShown()
            onNodeWithTag("btn:rules").tapShown()
            waitUntilAtLeastOneExists(hasTestTag("rules-text"), 5_000)
            assertEquals(Overlay.Rules, a.navigator.shown)
            val rules = text("rules-text")
            assertEquals(v.rules, rules, v.id)
            assertTrue(text("rules-title").contains(v.name), v.id)
            // Back returns to the power step of the same map.
            onNodeWithTag("btn:back").performClick()
            waitUntilAtLeastOneExists(hasTestTag("choose-power"), 5_000)
            assertEquals(Overlay.NewGame, a.navigator.shown)
            assertEquals(v.id, a.navigator.newGame.value.variant)
            onNodeWithTag("btn:back").tapShown()
            waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 5_000)
        }
        val byId = variants.associateBy { it.id }
        assertTrue(byId.getValue("civilwar").rules.contains("starts without units: in the Spring 1860 build phase"))
        assertTrue(byId.getValue("treatyofverdun").rules.contains("built in any supply centre you own"))
        assertTrue(byId.getValue("hundred").rules.contains("built in any supply centre you own"))
        a.scope.cancel()
    }

    @Test
    fun rulesAreShownInRussian() = runAt(locale = "ru") {
        val a = app()
        a.navigator.push(Overlay.NewGame)
        waitUntilAtLeastOneExists(hasTestTag("variant:civilwar"), 10_000)
        a.navigator.openRules("civilwar")
        waitUntilAtLeastOneExists(hasTestTag("rules-text"), 5_000)
        val civilwar = variants.first { it.id == "civilwar" }
        assertEquals(civilwar.rulesRu, text("rules-text"))
        a.scope.cancel()
    }

    @Test
    fun authorsScreenNamesEveryMapItsAuthorsAndTheLicences() = runAt {
        val a = app()
        waitUntilAtLeastOneExists(hasTestTag("btn:authors"), 10_000)
        onNodeWithTag("btn:authors").performClick()
        waitUntilAtLeastOneExists(hasTestTag("authors-map:pure"), 10_000)
        assertEquals(Overlay.Authors, a.navigator.shown)
        val licences = text("authors-licences")
        listOf("godip", "GPL-3.0", "github.com/zond/godip", "vDiplomacy", "AGPL-3.0", "github.com/Sleepcap/vDiplomacy")
            .forEach { assertTrue(licences.contains(it), it) }
        assertEquals(variants.map { it.id }, tags("authors-map:"))
        variants.forEach { v ->
            val block = allText("authors-map:${v.id}")
            assertTrue(block.contains(v.name), v.id)
            assertTrue(block.contains(v.createdBy), v.id)
            assertTrue(block.contains(v.adaptedBy), v.id)
        }
        val converted = setOf("civilwar", "wwii", "southamerica4", "treatyofverdun", "atlanticcolonies")
        assertEquals(converted, variants.filter { it.derivedFromVdiplomacy() }.map { it.id }.toSet())
        assertEquals(converted, tags("authors-vdip:").toSet())
        assertEquals(variants.map { it.id }.toSet() - converted, tags("authors-godip:").toSet())
        onNodeWithTag("btn:back").performClick()
        waitForIdle()
        assertEquals(AppMode.Home, a.navigator.shown)
        a.scope.cancel()
    }

    @Test
    fun rulesFromTheGameReturnToTheGame() {
        val n = AppNavigator(AppMode.Game)
        n.openRules("wwii")
        assertEquals(Overlay.Rules, n.shown)
        assertEquals("wwii", n.rulesVariant.value)
        assertTrue(n.back())
        assertEquals(AppMode.Game, n.shown)
        assertTrue(n.back())
        assertEquals(AppMode.Home, n.shown)
        assertFalse(n.back())
    }

    @Test
    fun newGameBackGoesFromThePowersToTheMapsThenHome() {
        val n = AppNavigator()
        n.push(Overlay.NewGame)
        n.pickVariant("hundred")
        assertTrue(n.back())
        assertEquals(Overlay.NewGame, n.shown)
        assertEquals(null, n.newGame.value.variant)
        assertTrue(n.back())
        assertEquals(AppMode.Home, n.shown)
        // Opening New game again starts on the map list.
        n.pickVariant("wwii")
        n.push(Overlay.NewGame)
        assertEquals(null, n.newGame.value.variant)
    }

    @Test
    fun everyVariantLoadsItsOwnMapWithItsPowers() {
        // Loads run on a worker thread with a time limit: under host load one of them once hung
        // the whole suite for 10 minutes. The failure names the map that did not load.
        val pool = Executors.newSingleThreadExecutor { r -> Thread(r, "map-load").apply { isDaemon = true } }
        try {
            variants.forEach { v ->
                val model = try {
                    pool.submit<MapModel> { runBlocking { MapAssets.load(v.id) } }.get(MAP_LOAD_LIMIT_S, TimeUnit.SECONDS)
                } catch (e: TimeoutException) {
                    fail("${v.id}: map not loaded in $MAP_LOAD_LIMIT_S s")
                }
                assertEquals(MapAssets.mapIdFor(v.id), model.mapId, v.id)
                assertTrue(model.json.powers.keys.containsAll(v.nations), "${v.id}: ${model.json.powers.keys} vs ${v.nations}")
                assertTrue(model.json.tiles.keys.containsAll(setOf("A", "B")), v.id)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun englishNamesMatchTheOriginalBoard() = runAt(locale = "en") {
        val wwii = runBlocking { MapAssets.load("wwii") }
        var labels: MapLabelTexts? = null
        setContent { labels = rememberMapLabels(wwii) }
        waitForIdle()
        assertEquals(wwii.json.provinces.associate { it.id to it.name }, labels!!.provinces)
    }

    @Test
    fun russianNamesBelongToTheSelectedBoardEvenWhenProvinceIdsOverlap() = runAt(locale = "ru") {
        val wwii = runBlocking { MapAssets.load("wwii") }
        var labels: MapLabelTexts? = null
        setContent { labels = rememberMapLabels(wwii) }
        waitForIdle()
        val names = labels!!.provinces
        assertEquals(wwii.json.provinces.map { it.id }.toSet(), names.keys)
        assertEquals("Барселона", names["bar"])
        assertEquals("Бремен", names["bre"])
        assertEquals("Триполи", names["tri"])
        assertTrue(names.values.all { name -> name.any { it in 'А'..'я' } })
    }
}
