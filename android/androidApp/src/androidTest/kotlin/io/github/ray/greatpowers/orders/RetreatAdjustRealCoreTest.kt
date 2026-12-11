package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapTargetsKey
import io.github.ray.greatpowers.shared.model.OrderNode
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.game_over_draw
import io.github.ray.greatpowers.shared.resources.game_over_eliminated
import io.github.ray.greatpowers.shared.resources.game_over_title
import io.github.ray.greatpowers.shared.resources.game_over_winner
import io.github.ray.greatpowers.shared.resources.power_austria
import io.github.ray.greatpowers.shared.resources.power_england
import io.github.ray.greatpowers.shared.ui.GameResultKey
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.NewGameStep
import io.github.ray.greatpowers.shared.ui.Overlay
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Retreat and Adjustment order entry and the game-over banner with the real Go core on the
 * landscape Game screen (validation contract VAL-ORD-010…018 and 034), started from the
 * crafted saves F-RETREAT, F-BUILD, F-DISBAND, F-SOLO, F-CAP and F-ELIM (androidTest assets).
 * Each test writes `val-ord-<nnn>.txt` (expected vs. actual) and the screenshots the contract
 * asks for to the additional test output dir; the same lines go to logcat (tag below).
 */
@RunWith(AndroidJUnit4::class)
class RetreatAdjustRealCoreTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private fun withScenario(name: String, evidence: String, block: OrderTestDriver.(StringBuilder) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val d = OrderTestDriver(rule, scenario)
            val log = StringBuilder("scenario $name\n")
            try {
                d.open(name)
                d.block(log)
            } finally {
                TestOutput.write("$evidence.txt", log.toString())
                Log.i(TAG, log.toString())
                d.close()
            }
        }
    }

    private fun OrderNode.at(vararg path: String): OrderNode = path.fold(this) { n, k -> n[k] ?: error("tree has no ${path.toList()}") }

    private val OrderTestDriver.state: StateDto get() = ready.game

    private fun StateDto.unitsOf(nation: String): List<String> = units.filter { it.nation == nation }.map { it.type.take(1) + " " + it.province }.sorted()

    /** The order text of a row (its first text; the delete control follows). */
    private fun OrderTestDriver.row(src: String): String = text("order-row:$src").substringBefore(" ✕")

    @Test
    fun val010_onlyDislodgedUnitsCanBeOrdered() = withScenario("f-retreat", "val-ord-010") { log ->
        log.append("phase-label '${text("phase-label")}' dislodged nodes ${tags("unit-dislodged:")}\n")
        for (unit in listOf("nth", "lon")) {
            tapMap("unit:$unit")
            val chips = tags("order-type:")
            log.append("unit:$unit order-type=$chips\n")
            assertEquals(unit, emptySet<String>(), chips)
        }
        // The German attacker that took hol is not the unit to order.
        tapMap("unit:hol")
        log.append("unit:hol (attacker) order-type=${tags("order-type:")} prompt '${text("order-prompt")}'\n")
        assertEquals(emptySet<String>(), tags("order-type:"))
        tapMap("unit-dislodged:hol")
        val want = coreTree().tree.at("hol").children.keys.map { if (it == "Move") "Retreat" else it }.toSet()
        val got = tags("order-type:")
        log.append("unit-dislodged:hol expected=${want.sorted()} actual=${got.sorted()}\n")
        assertEquals(setOf("Retreat", "Disband"), want)
        assertEquals(want, got)
        TestOutput.screenshot("val-ord-010-hol-types")
    }

    @Test
    fun val011_retreatTargetsAreTheTreeTargets() = withScenario("f-retreat", "val-ord-011") { log ->
        tapMap("unit-dislodged:hol")
        click("order-type:Retreat")
        val want = coreTree().tree.at("hol", "Move").children.keys
        val got = tags("target:")
        val map = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTargetsKey]
        log.append("hol Retreat expected=${want.sorted()} list=${got.sorted()} map=${map.sorted()}\n")
        assertEquals(setOf("bel", "kie"), want)
        assertEquals(want, got)
        assertEquals(want, map)
        assertFalse("ruh" in got || "hel" in got)
        TestOutput.screenshot("val-ord-011-retreat-targets")
        click("target:bel")
        log.append("order-row:hol '${row("hol")}'\n")
        assertEquals("Holland: Retreat to Belgium", row("hol"))
        readyAndWait()
        log.append("submitted ${game.lastSubmit?.results?.map { it.order }} English units ${state.unitsOf("England")} dislodged ${state.dislodged}\n")
        assertTrue("A bel" in state.unitsOf("England"))
    }

    @Test
    fun val012_disbandInARetreatPhase() = withScenario("f-retreat", "val-ord-012") { log ->
        tapMap("unit-dislodged:hol")
        click("order-type:Disband")
        log.append("order-row:hol '${row("hol")}'\n")
        assertEquals("Holland: Disband", row("hol"))
        readyAndWait()
        val english = state.units.filter { it.nation == "England" }.map { it.province.substringBefore('/') }
        log.append("English units $english dislodged ${state.dislodged}\n")
        assertTrue(english.none { it in setOf("hol", "bel", "kie") })
        assertTrue(state.dislodged.isEmpty())
    }

    @Test
    fun val013_buildAnArmyOnAnEmptyHomeCentre() = withScenario("f-build", "val-ord-013") { log ->
        val tree = coreTree().tree
        for (inland in listOf("war", "mos")) {
            tapMap("province:$inland")
            click("order-type:Build")
            val choices = tags("choice:")
            log.append("$inland Build expected=${tree.at(inland, "Build").children.keys.sorted()} actual=${choices.sorted()}\n")
            assertEquals(setOf("Army"), choices)
            if (inland == "war") click("btn:cancel-order")
        }
        TestOutput.screenshot("val-ord-013-unit-type")
        click("choice:Army")
        log.append("order-row:mos '${row("mos")}'\n")
        assertEquals("Moscow: Build Army", row("mos"))
    }

    @Test
    fun val014_buildAFleetWithACoastChoiceAtStPetersburg() = withScenario("f-build", "val-ord-014") { log ->
        tapMap("province:stp")
        click("order-type:Build")
        click("choice:Fleet")
        val tree = coreTree().tree
        val want = tree.children.keys.filter { it.startsWith("stp/") && tree.at(it, "Build").children.containsKey("Fleet") }.toSet()
        // The coasts are chips of the arc at stp.
        val got = tags("choice:")
        log.append("stp Build Fleet coasts expected=${want.sorted()} actual=${got.sorted()}\n")
        assertEquals(setOf("stp/nc", "stp/sc"), want)
        assertEquals(want, got)
        TestOutput.screenshot("val-ord-014-coast-choice")
        click("choice:stp/sc")
        log.append("order-row:stp '${row("stp")}'\n")
        assertEquals("St. Petersburg (south coast): Build Fleet", row("stp"))
        readyAndWait()
        log.append("submitted ${game.lastSubmit?.results?.map { it.order }} Russian units ${state.unitsOf("Russia")}\n")
        assertTrue("F stp/sc" in state.unitsOf("Russia"))
    }

    @Test
    fun val015_buildsStopAtMaxOrders() = withScenario("f-build", "val-ord-015") { log ->
        log.append("maxOrders ${coreTree().maxOrders}\n")
        assertEquals(2, coreTree().maxOrders)
        tapMap("province:mos"); click("order-type:Build"); click("choice:Army")
        tapMap("province:sev"); click("order-type:Build"); click("choice:Fleet")
        for (p in listOf("war", "stp")) {
            tapMap("province:$p")
            log.append("after 2 builds, province:$p order-type=${tags("order-type:")} rows=${tags("order-row:")}\n")
            assertEquals(emptySet<String>(), tags("order-type:"))
            assertEquals(setOf("mos", "sev"), tags("order-row:"))
        }
        click("order-delete:mos")
        tapMap("province:war")
        log.append("after deleting mos, province:war order-type=${tags("order-type:")}\n")
        assertEquals(setOf("Build"), tags("order-type:"))
    }

    @Test
    fun val016_remainingBuildsCanBeWaived() = withScenario("f-build", "val-ord-016") { log ->
        tapMap("province:mos"); click("order-type:Build"); click("choice:Army")
        readyAndWait()
        val russia = state.unitsOf("Russia")
        log.append("1 build: Russian units $russia phase-label '${text("phase-label")}'\n")
        assertEquals(5, russia.size)
        assertTrue("A mos" in russia)
        assertTrue(russia.none { it.substringAfter(' ').substringBefore('/') in setOf("stp", "war", "sev") })
        assertEquals("Spring 1902 Movement", text("phase-label"))
        // Second run: no build at all.
        open("f-build")
        readyAndWait()
        log.append("0 builds: Russian units ${state.unitsOf("Russia")} phase-label '${text("phase-label")}'\n")
        assertEquals(4, state.unitsOf("Russia").size)
    }

    @Test
    fun val017_disbandsAreCappedAtMustDisband() = withScenario("f-disband", "val-ord-017") { log ->
        log.append("mustDisband ${coreTree().mustDisband}\n")
        assertEquals(2, coreTree().mustDisband)
        tapMap("unit:gal"); click("order-type:Disband")
        tapMap("unit:alb"); click("order-type:Disband")
        log.append("rows ${tags("order-row:")}\n")
        assertEquals(setOf("gal", "alb"), tags("order-row:"))
        tapMap("unit:vie")
        log.append("unit:vie order-type=${tags("order-type:")}\n")
        assertEquals(emptySet<String>(), tags("order-type:"))
        readyAndWait()
        log.append("Austrian units ${state.unitsOf("Austria")}\n")
        assertEquals(listOf("A bud", "A vie"), state.unitsOf("Austria"))
    }

    @Test
    fun val018_tooFewDisbandsAreCompletedByTheCore() = withScenario("f-disband", "val-ord-018") { log ->
        readyAndWait()
        log.append("error '${game.orders.value.error}' Austrian units ${state.unitsOf("Austria")} SCs ${state.scCounts["Austria"]}\n")
        assertEquals(null, game.orders.value.error)
        assertEquals(emptySet<String>(), tags("order-panel-error"))
        assertEquals(2, state.unitsOf("Austria").size)
        assertEquals(state.scCounts["Austria"], state.unitsOf("Austria").size)
    }

    @OptIn(ExperimentalTestApi::class)
    /** [resultText] gives the expected result line (from the app's string resources) for the final state. */
    private fun gameOver(scenario: String, result: String, resultText: (StateDto) -> String, enter: OrderTestDriver.() -> Unit = {}) =
        withScenario(scenario, "val-ord-034-${scenario.removePrefix("f-")}") { log ->
            enter()
            ready()
            // The turn results panel opens on game end too, before the game-over card.
            rule.waitUntil(60_000) { game.results.value != null }
            nextIfResults()
            rule.waitUntilAtLeastOneExists(hasTestTag("game-over"), 60_000)
            rule.waitForIdle()
            val banner = rule.onNodeWithTag("game-over").fetchSemanticsNode()
            val shown = text("game-over")
            val title = res(Res.string.game_over_title)
            val line = resultText(state)
            log.append("game-over result=${banner.config[GameResultKey]} text='$shown' expected title='$title' line='$line' ready=${tags("btn:ready")} phase-label='${text("phase-label")}'\n")
            assertEquals(result, banner.config[GameResultKey])
            assertTrue(shown, shown.contains(title))
            assertTrue(shown, shown.contains(line))
            assertEquals(title, text("phase-label"))
            assertEquals(emptySet<String>(), tags("btn:ready"))
            // The card lists every power that has supply centres and offers New game and Home.
            val withCentres = state.scCounts.filterValues { it > 0 }.keys
            log.append("sc legend=${tags("game-over-sc:")} expected=$withCentres home=${tags("btn:home")}\n")
            assertEquals(withCentres, tags("game-over-sc:"))
            assertEquals(setOf(""), tags("btn:home"))
            TestOutput.screenshot("val-ord-034-${scenario.removePrefix("f-")}")
            click("btn:new-game")
            rule.waitUntilAtLeastOneExists(hasTestTag("variant:classical"), 10_000)
            log.append("after New game: screen=${app.navigator.shown} step=${app.navigator.newGame.value.step}\n")
            assertEquals(Overlay.NewGame, app.navigator.shown)
            assertEquals(NewGameStep.Map, app.navigator.newGame.value.step)
            // Home from the card: close the sheet, then Home shows the Home card.
            assertTrue(app.navigator.back())
            click("btn:home")
            rule.waitUntilAtLeastOneExists(hasTestTag("home-card"), 10_000)
            assertEquals(AppMode.Home, app.navigator.shown)
        }

    @Test
    fun val034_soloWinner() = gameOver("f-solo", "winner:England", { s -> res(Res.string.game_over_winner, res(Res.string.power_england), s.scCounts.getValue("England")) }) {
        tapMap("unit:ukr")
        click("order-type:Move")
        click("target:rum")
        assertTrue(row("ukr"), row("ukr").contains("Rumania"))
    }

    @Test
    fun val034_yearCapDraw() = gameOver("f-cap", "draw", { res(Res.string.game_over_draw) })

    @Test
    fun val034_humanEliminated() = gameOver("f-elim", "eliminated:Austria", { res(Res.string.game_over_eliminated, res(Res.string.power_austria)) })

    /** A string of the app's resources in the current locale. */
    private fun res(id: StringResource, vararg args: Any): String = runBlocking { getString(id, *args) }

    private companion object {
        const val TAG = "RetreatAdjustRealCoreTest"
    }
}
