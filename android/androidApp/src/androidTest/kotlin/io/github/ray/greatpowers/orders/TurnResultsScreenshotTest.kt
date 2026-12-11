package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.hudSafe
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapResultsKey
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.RESULTS_NEXT_TAG
import io.github.ray.greatpowers.shared.ui.RESULTS_PANEL_TAG
import io.github.ray.greatpowers.shared.ui.ResultsFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Owner item 6 (VAL-RES-001…011, VAL-OWN-001) on the real landscape Game screen with the real Go
 * core: the turn results after a Ready (the orders drawn on the map, the strip with «Дальше»
 * inside the safe area at every font scale), the filters and the conflicts under «Спорные»,
 * Back, the game end (results before the banner),
 * a player retreat, and the owner's cross flow on Ancient Mediterranean (Carthage to the first
 * Winter with a build). Run per locale (`-e locale en|ru`) and per system font scale (`-e font
 * 1.0|1.3|2.0`, set with `settings put system font_scale` first; the argument only names the
 * files). Screenshots `results-<locale>-<font>-*.png` and `.txt` logs go to the test output dir.
 */
@RunWith(AndroidJUnit4::class)
class TurnResultsScreenshotTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val args = InstrumentationRegistry.getArguments()
    private val locale: String = args.getString("locale") ?: "en"
    private val font: String = args.getString("font") ?: "1.0"
    private val ru get() = locale == "ru"

    /**
     * The navigator and the game holder live in the Application, so a test that ends on a results
     * panel (one Back only dismisses it) would otherwise open the next test on the Game screen.
     */
    @Before
    fun startAtHome() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as io.github.ray.greatpowers.GreatPowersApplication
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            do { } while (app.navigator.back())
            app.navigator.setMode(AppMode.Home)
        }
    }

    private fun has(tag: String) = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun tags(prefix: String): List<String> =
        rule.onAllNodes(SemanticsMatcher("tag $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true })
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }

    private fun text(tag: String): String =
        (rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.Text)
            ?: rule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().firstOrNull()?.config?.getOrNull(SemanticsProperties.Text))
            ?.joinToString(" ") { it.text }.orEmpty()

    /** The orders the map draws as results: their tokens and the result shown. */
    private fun drawn(): List<List<String>> =
        rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config.getOrNull(MapResultsKey).orEmpty()

    private fun click(tag: String) {
        // Strip chips scroll in their row; the card's ‹ › and «Дальше» sit in none.
        runCatching { rule.onNodeWithTag(tag).performScrollTo() }
        rule.onNodeWithTag(tag).performClick()
        rule.waitForIdle()
    }

    /** Ready, End turn anyway when asked, Skip when the animation plays; waits for the next tree. */
    private fun readyToPanel(d: OrderTestDriver) {
        d.ready()
        rule.waitUntil(180_000) {
            if (d.game.playback.value != null && has("btn:skip-anim")) runCatching { rule.onNodeWithTag("btn:skip-anim").performClick() }
            !d.game.orders.value.busy && d.game.playback.value == null
        }
        rule.waitForIdle()
    }

    /** The strip and «Дальше»: in the window, in the safe area, not cut, 48 dp high; the semantics of a reader. */
    private fun checkPanel(name: String, safe: (String, Rect) -> Boolean, log: StringBuilder) {
        rule.waitUntil(10_000) { has(RESULTS_PANEL_TAG) }
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val next = rule.onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode()
        val b = next.boundsInWindow
        val panel = rule.onNodeWithTag(RESULTS_PANEL_TAG).fetchSemanticsNode().boundsInWindow
        log.append("$name: strip=$panel next=$b size=${next.size} '${text(RESULTS_NEXT_TAG)}'\n")
        assertTrue("$name: Next $b outside the safe area", safe(RESULTS_NEXT_TAG, b))
        // The strip's glass may run to the screen edges like the order line; every control and text
        // on it (and on the card above it) must keep to the safe area, checked one by one.
        checkStripContent(name, safe, log)
        assertEquals("$name: Next is cut", next.size.height.toFloat(), b.height, 1f)
        assertTrue("$name: Next under 48 dp ($b)", b.height >= 48f * density - 1f)
        assertEquals(if (ru) "Дальше" else "Next", text(RESULTS_NEXT_TAG))
        assertEquals(Role.Button, next.config.getOrNull(SemanticsProperties.Role))
        val title = rule.onNodeWithTag("results-shown", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue("$name: the phase is no heading", SemanticsProperties.Heading in title.config)
        // What a reader hears: the title, the phase, then every drawn order with its result.
        log.append("  heard: '${text("results-shown")}'\n  drawn: ${drawn()}\n")
        assertTrue(text("results-shown"), text("results-shown").startsWith(if (ru) "Итоги хода. " else "Turn results. "))
        assertTrue("$name: nothing drawn", drawn().isNotEmpty())
        assertFalse("$name: Ready under the results", has("btn:ready"))
        assertFalse("$name: orders handle under the results", has("orders-handle"))
    }

    /**
     * Every control and text of the results strip and its card inside the safe area: the title,
     * ◀ ▶, the phase chips, the filters and power dots, «?», «Дальше», the card and its ‹ ›. Called
     * after each filter change too, since the card and the chips change.
     */
    private fun checkStripContent(name: String, safe: (String, Rect) -> Boolean, log: StringBuilder) {
        val fixed = listOf("results-shown", "btn:results-legend", RESULTS_NEXT_TAG)
        val cards = listOf("results-conflict", "results-legend", "results-nothing", "results-filtered", "btn:conflict-prev", "btn:conflict-next")
        val chips = listOf("btn:results-back") + tags("results-part:") + listOf("btn:results-forward") + tags("results-filter:")
        // The card's lines (the "uncertain" note, then the orders) scroll at large text, like the chips in their row.
        val lines = tags("conflict-uncertain") + tags("conflict-order:")
        val all = fixed + chips + cards.filter { has(it) } + tags("conflict-")
        for (t in all) {
            // A chip or line scrolled out of view has clipped, empty bounds: bring it into view
            // first. The bounds check below stays strict, so a line that cannot be shown still fails.
            if (t in chips || t in lines) {
                runCatching { rule.onNodeWithTag(t).performScrollTo() }
                rule.waitForIdle()
            }
            val b = rule.onAllNodes(hasTestTag(t), useUnmergedTree = true).fetchSemanticsNodes().first().boundsInWindow
            assertTrue("$name: $t has no visible bounds ($b)", b.width > 0f && b.height > 0f)
            assertTrue("$name: $t $b outside the safe area", safe(t, b))
        }
        // Back to the row's start, so the screenshots show what a player first sees.
        (listOfNotNull(chips.firstOrNull(), lines.firstOrNull())).forEach { runCatching { rule.onNodeWithTag(it).performScrollTo() }; rule.waitForIdle() }
        assertTrue("$name: no filters on the strip", tags("results-filter:").size >= 3)
        log.append("  safe: ${all.size} items, ${lines.size} card lines\n")
    }

    private fun shot(name: String) = TestOutput.capture("results-$locale-$font-$name")

    @Test
    fun panelOnTheRealMap(): Unit = withAppLocale(locale) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as io.github.ray.greatpowers.GreatPowersApplication
        val animationBefore = app.settings.animation.value
        app.settings.setAnimation(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val log = StringBuilder("locale $locale font $font fontScale ${d.app.resources.configuration.fontScale}\n")
                var safe: ((String, Rect) -> Boolean)? = null
                try {
                    // VAL-RES-001/004: a Fall turn with three resolved phases, animation off.
                    d.open("f-multi")
                    scenario.onActivity { a -> safe = hudSafe(a) }
                    readyToPanel(d)
                    checkPanel("f-multi", safe!!, log)
                    assertEquals(3, tags("results-part:").size)
                    shot("01-fall-mine")
                    // Every order of the Movement; Next stays where it is.
                    val nextBefore = rule.onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode().boundsInWindow
                    click("results-filter:all")
                    assertEquals(d.game.lastAdvance!!.phases[0].orders.size, drawn().size)
                    assertEquals(nextBefore, rule.onNodeWithTag(RESULTS_NEXT_TAG).fetchSemanticsNode().boundsInWindow)
                    checkStripContent("f-multi all", safe!!, log)
                    shot("02-fall-all")
                    // VAL-RES-006: «Спорные» shows one conflict at a time and the camera frames it.
                    click("results-filter:contested")
                    val v = d.game.resultsView.value!!
                    assertEquals(ResultsFilter.Contested, v.filter)
                    assertEquals(v.focus, d.game.resultsFocus.value)
                    log.append("conflicts ${v.conflicts.map { it.province }}: '${text("conflict-title")}' focus ${d.game.resultsFocus.value}\n")
                    checkStripContent("f-multi contested", safe!!, log)
                    shot("03-contested")
                    click("btn:conflict-next")
                    assertEquals(d.game.resultsView.value!!.focus, d.game.resultsFocus.value)
                    checkStripContent("f-multi contested next", safe!!, log)
                    shot("03b-contested-next")
                    click("results-part:2")
                    click("results-filter:all")
                    checkStripContent("f-multi adjustment", safe!!, log)
                    shot("03c-adjustment")
                    click("btn:results-legend")
                    checkStripContent("f-multi legend", safe!!, log)
                    shot("03d-legend")
                    // VAL-RES-005: system Back closes the panel and stays in the game.
                    InstrumentationRegistry.getInstrumentation().runOnMainSync { d.app.navigator.back() }
                    rule.waitForIdle()
                    assertFalse(has(RESULTS_PANEL_TAG))
                    assertNull(d.game.resultsFocus.value)
                    assertTrue(has("btn:ready"))
                    assertTrue(d.game.state.value is GameUiState.Ready)
                    shot("04-after-back")

                    // VAL-RES-011: the player's retreat, then its results.
                    d.open("f-retreat")
                    d.clickDislodged("hol"); d.click("order-type:Retreat"); d.click("target:bel")
                    readyToPanel(d)
                    checkPanel("f-retreat", safe!!, log)
                    // One resolved phase: no phase chips (they show only for a turn of several).
                    assertEquals(d.game.lastAdvance!!.phases.size > 1, tags("results-part:").isNotEmpty())
                    shot("05-retreat")
                    d.nextIfResults()

                    // VAL-RES-009: the game ends: the panel first, the game-over card after Next.
                    d.open("f-solo")
                    d.enter("ukr", "Move", "rum")
                    readyToPanel(d)
                    checkPanel("f-solo", safe!!, log)
                    assertTrue((d.game.state.value as GameUiState.Ready).game.finished)
                    assertFalse("game-over card under the results", has("game-over"))
                    shot("06-solo-results")
                    rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                    rule.waitUntil(10_000) { has("game-over") }
                    shot("07-solo-banner")
                    log.append("PASS\n")
                } finally {
                    TestOutput.write("results-$locale-$font.txt", log.toString())
                    Log.i(TAG, log.toString())
                    d.close()
                }
            }
        } finally {
            app.settings.setAnimation(animationBefore)
        }
    }

    /**
     * The turn history (queue 2) on a game played from the start (F-START: a scenario save starts
     * mid-game, so the core cannot rebuild its history and marks it diverged): two turns, then
     * after «Дальше» the menu's Turn history opens the last turn again, rebuilt by the core as
     * Advance reported it; ◀ steps back through its parts into the Spring turn («Сейчас ▸»),
     * every control in the safe area; «Сейчас ▸» closes it and the game takes orders again.
     */
    @Test
    fun historyOnTheRealMap(): Unit = withAppLocale(locale) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as io.github.ray.greatpowers.GreatPowersApplication
        val animationBefore = app.settings.animation.value
        app.settings.setAnimation(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val log = StringBuilder("history locale $locale font $font\n")
                try {
                    d.open("f-start")
                    var safe: ((String, Rect) -> Boolean)? = null
                    scenario.onActivity { a -> safe = hudSafe(a) }
                    d.enter("lon", "Move", "nth")
                    d.enter("edi", "Move", "nrg")
                    d.enter("lvp", "Move", "yor")
                    readyToPanel(d)
                    rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                    rule.waitUntil(10_000) { !has(RESULTS_PANEL_TAG) && has("btn:ready") }
                    // The plan of SavesRealOrdersTest: Norway taken in the Fall, a build in the Winter.
                    d.enter("nrg", "Move", "nwy")
                    d.enter("nth", "Support", "nrg", "nwy")
                    d.enter("yor", "Hold")
                    readyToPanel(d)
                    val advance = d.game.resultsView.value!!
                    rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                    rule.waitUntil(10_000) { !has(RESULTS_PANEL_TAG) && has("btn:ready") }
                    rule.onNodeWithTag("btn:menu").performClick()
                    rule.waitUntil(10_000) { has("menu:history") }
                    assertEquals(if (ru) "История ходов" else "Turn history", text("menu:history").trim())
                    shot("10-menu-history")
                    rule.onNodeWithTag("menu:history").performClick()
                    rule.waitUntil(30_000) { d.game.resultsView.value?.turn != null && has(RESULTS_PANEL_TAG) }
                    rule.waitForIdle()
                    val v = d.game.resultsView.value!!
                    log.append("history: turn ${v.turn}/${v.turns} parts ${v.model.parts.map { it.phase }} diverged ${v.diverged}\n")
                    assertFalse("the replayed turn diverged", v.diverged)
                    // As Advance reported it, bot think time aside (a replay runs no bots).
                    assertEquals(advance.reports.map { it.copy(botThinkMs = emptyMap()) }, v.reports.map { it.copy(botThinkMs = emptyMap()) })
                    checkPanel("history", safe!!, log)
                    assertTrue(has("btn:results-back") && has("btn:results-forward"))
                    shot("11-history-last")
                    // ▶ to the turn's last part (the Fall's Retreat, with its centre changes), then ◀ back past its start.
                    fun step(tag: String) {
                        val from = d.game.resultsView.value!!.let { it.turn to it.part }
                        click(tag)
                        rule.waitUntil(10_000) { d.game.resultsView.value?.let { it.turn to it.part } != from }
                        rule.waitForIdle()
                    }
                    step("btn:results-forward")
                    assertEquals(v.model.parts.lastIndex, d.game.resultsView.value!!.part)
                    checkStripContent("history forward", safe!!, log)
                    shot("12-history-forward")
                    while (d.game.resultsView.value?.turn != 0) step("btn:results-back")
                    rule.waitForIdle()
                    val spring = d.game.resultsView.value!!
                    log.append("spring: ${spring.model.parts.map { it.phase }} diverged ${spring.diverged}\n")
                    assertFalse(spring.diverged)
                    assertEquals(if (ru) "Сейчас ▸" else "Now ▸", text(RESULTS_NEXT_TAG))
                    checkStripContent("history spring", safe!!, log)
                    shot("13-history-spring")
                    rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                    rule.waitUntil(10_000) { !has(RESULTS_PANEL_TAG) && has("btn:ready") }
                    log.append("PASS\n")
                } finally {
                    TestOutput.write("history-$locale-$font.txt", log.toString())
                    Log.i(TAG, log.toString())
                    d.close()
                }
            }
        } finally {
            app.settings.setAnimation(animationBefore)
        }
    }

    /**
     * VAL-RES-011 in one game (debug scenario F-OWN-DISLODGE, animation off): the Movement
     * dislodges the player's army in Holland; the results draw it dislodged; «Дальше»; the player
     * orders the retreat to Belgium; Ready; the Retreat results draw it. Both are checked against the
     * core's reports and saved as `results-<locale>-<font>-08-own-dislodged.png` and `-09-own-retreat.png`.
     */
    @Test
    fun ownDislodgementThenRetreat(): Unit = withAppLocale(locale) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as io.github.ray.greatpowers.GreatPowersApplication
        val animationBefore = app.settings.animation.value
        app.settings.setAnimation(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val log = StringBuilder("VAL-RES-011 locale $locale font $font\n")
                try {
                    d.open("f-own-dislodge")
                    var safe: ((String, Rect) -> Boolean)? = null
                    scenario.onActivity { a -> safe = hudSafe(a) }
                    readyToPanel(d)
                    checkPanel("f-own-dislodge", safe!!, log)
                    val movement = d.game.lastAdvance!!.phases
                    assertEquals(listOf("Movement"), movement.map { it.phase.type })
                    assertEquals(listOf("hol"), movement[0].dislodged.filter { it.nation == "England" }.map { it.province })
                    assertTrue(movement[0].orders.filter { it.nation == "England" }.all { it.order + it.result in drawn() })
                    assertTrue("${drawn()}", listOf("hol", "Hold", "dislodged") in drawn())
                    assertEquals(setOf("hol"), d.game.resultsView.value!!.dislodged)
                    assertTrue(text("results-shown"), (if (ru) "Голландия: стоять — выбит" else "Holland: Hold — dislodged") in text("results-shown"))
                    shot("08-own-dislodged")
                    rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                    rule.waitForIdle()
                    rule.waitUntil(10_000) { d.game.orders.value.entry != null && !has(RESULTS_PANEL_TAG) }
                    val retreatPhase = d.ready.game
                    log.append("after Next: ${retreatPhase.phase} dislodged ${retreatPhase.dislodged.map { "${it.nation} ${it.province}" }}\n")
                    assertEquals("Retreat", retreatPhase.phase.type)
                    d.clickDislodged("hol"); d.click("order-type:Retreat"); d.click("target:bel")
                    readyToPanel(d)
                    checkPanel("f-own-retreat", safe!!, log)
                    val retreat = d.game.lastAdvance!!.phases
                    log.append("retreat report phases ${retreat.map { it.phase }} retreats ${retreat.flatMap { it.retreats }}\n")
                    assertEquals("Retreat", retreat[0].phase.type)
                    assertTrue(retreat[0].retreats.any { it.from == "hol" && it.to == "bel" })
                    assertTrue("${drawn()}", listOf("hol", "Move", "bel", "success") in drawn())
                    assertTrue(
                        text("results-shown"),
                        (if (ru) "Голландия: отступить → Бельгия — выполнен" else "Holland: Retreat to Belgium — succeeded") in text("results-shown"),
                    )
                    assertTrue(has("unit-dislodged:hol"))
                    shot("09-own-retreat")
                    log.append("PASS\n")
                } finally {
                    TestOutput.write("own-retreat-$locale-$font.txt", log.toString())
                    Log.i(TAG, log.toString())
                    d.close()
                }
            }
        } finally {
            app.settings.setAnimation(animationBefore)
        }
    }

    /**
     * VAL-OWN-001: New game → Ancient Mediterranean from the list → Carthage → play to the first
     * Winter with a build → a build (silhouette) → pinch → cancel → the build on another centre →
     * Ready → the results draw the build → «Дальше» → the next Spring takes orders. Animation on.
     */
    @Test
    fun ownerCrossFlow(): Unit = withAppLocale(locale) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as io.github.ray.greatpowers.GreatPowersApplication
        val animationBefore = app.settings.animation.value
        app.settings.setAnimation(true)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                val log = StringBuilder("VAL-OWN-001 locale $locale font $font\n")
                fun cross(name: String) = TestOutput.capture("own001-$locale-$name")
                try {
                    rule.waitUntil(20_000) { has("btn:new-game") }
                    d.click("btn:new-game")
                    d.pickMap("ancientmediterranean")
                    cross("01-powers")
                    d.click("power:Carthage")
                    d.click("level:easy")
                    d.click("btn:start")
                    rule.waitUntil(30_000) { (d.game.state.value as? GameUiState.Ready) != null && d.game.orders.value.entry != null }
                    MapTestDriver(rule).waitReady(fitWhole = true)
                    d.game.pickGuardMs = 0
                    cross("02-spring")
                    // The core test's plan (build_count_test.go): two centres by the first Winter.
                    val plans = listOf(
                        listOf(listOf("cir", "Move", "num"), listOf("tha", "Move", "pun"), listOf("car", "Move", "mau")),
                        listOf(listOf("pun", "Move", "sic"), listOf("mau", "Move", "sag")),
                    )
                    var turn = 0
                    var shotPanel = false
                    while (true) {
                        val s = d.ready.game
                        log.append("${s.phase.season} ${s.phase.year} ${s.phase.type}: units ${s.units.filter { it.nation == "Carthage" }.map { it.province }}\n")
                        if (s.phase.type == "Adjustment" && d.coreTree().maxOrders > 0 && d.coreTree().mustDisband == 0) break
                        assertTrue("no Winter with a build by year 4", s.phase.year <= 4)
                        if (s.phase.type == "Movement" && turn < plans.size) {
                            for (o in plans[turn]) {
                                if (s.units.none { it.nation == "Carthage" && it.province == o[0] }) continue
                                runCatching { d.enter(o[0], o[1], o[2]) }.onFailure { log.append("  skip ${o}: ${it.message}\n") }
                            }
                            turn++
                        }
                        readyToPanel(d)
                        if (!shotPanel && has(RESULTS_PANEL_TAG)) {
                            cross("03-first-panel"); shotPanel = true
                        }
                        d.nextIfResults()
                    }
                    val s = d.ready.game
                    val tree = d.coreTree()
                    val free = listOf("car", "tha", "cir").filter { p -> s.supplyCenters[p] == "Carthage" && s.units.none { it.province == p } }
                    log.append("Winter ${s.phase.year}: maxOrders ${tree.maxOrders}, free home centres $free\n")
                    assertTrue("no free home centre", free.isNotEmpty())
                    cross("04-winter")
                    fun build(p: String) {
                        d.tapMap("province:$p")
                        d.click("order-type:Build")
                        d.click(if (has("choice:Army")) "choice:Army" else "choice:Fleet")
                    }
                    build(free.first())
                    assertTrue(free.first() in d.game.orders.value.orders.keys)
                    cross("05-build")
                    val m = MapTestDriver(rule)
                    val before = m.viewState()
                    m.pinchBy(1.4f)
                    val after = m.viewState()
                    log.append("pinch: $before -> $after\n")
                    assertTrue("pinch did not zoom", after.zoom > before.zoom)
                    cross("06-pinched")
                    d.tapMap("province:${free.first()}")
                    d.click("order-cancel:${free.first()}")
                    assertTrue(d.game.orders.value.orders.isEmpty())
                    cross("07-cancelled")
                    val other = free.getOrElse(1) { free.first() }
                    build(other)
                    cross("08-other-centre")
                    readyToPanel(d)
                    rule.waitUntil(10_000) { has(RESULTS_PANEL_TAG) }
                    val parts = d.game.resultsView.value!!.model.parts
                    val adjustment = parts.indexOfFirst { it.phase.type == "Adjustment" }
                    if (parts.size > 1) click("results-part:$adjustment")
                    val built = drawn().filter { it.getOrNull(1) == "Build" }
                    log.append("drawn builds: $built\n")
                    assertTrue("no build drawn at $other: $built", built.any { it[0] == other })
                    cross("09-results-builds")
                    rule.onNodeWithTag(RESULTS_NEXT_TAG).performClick()
                    rule.waitForIdle()
                    rule.waitUntil(30_000) { d.game.orders.value.entry != null }
                    val spring = d.ready.game
                    assertEquals("Spring", spring.phase.season)
                    assertEquals("Movement", spring.phase.type)
                    assertTrue(has("btn:ready"))
                    assertNotNull(d.game.orders.value.entry)
                    cross("10-next-spring")
                    log.append("PASS\n")
                } finally {
                    TestOutput.write("own001-$locale.txt", log.toString())
                    Log.i(TAG, log.toString())
                    d.close()
                }
            }
        } finally {
            app.settings.setAnimation(animationBefore)
        }
    }

    private companion object {
        const val TAG = "TurnResultsShot"
    }
}
