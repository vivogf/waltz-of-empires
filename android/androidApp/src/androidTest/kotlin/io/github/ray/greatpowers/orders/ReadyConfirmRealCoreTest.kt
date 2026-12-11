package io.github.ray.greatpowers.orders

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.overlaySafeComposeRect
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.ui.READY_BADGE_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_BUTTON_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TAG
import io.github.ray.greatpowers.shared.ui.READY_CONFIRM_TEXT_TAG
import io.github.ray.greatpowers.shared.ui.READY_SHOW_TAG
import io.github.ray.greatpowers.shared.ui.TextSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The Ready confirmation card with the real Go core (architecture §13, VAL-UI-036…041): the card
 * per incomplete phase type, none for complete orders, End turn anyway with the core defaults,
 * Show, back and the outside tap, and the card's accessibility and fit in en and ru. Ready starts
 * are counted on the holder (busy going on: one per Submit + Advance). Logs go to
 * `ready-confirm-*.txt`, screenshots to `ready-confirm-*.png` in the test output dir.
 */
@RunWith(AndroidJUnit4::class)
class ReadyConfirmRealCoreTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    /** One incomplete case: the fixture, the orders entered and the card text expected per locale. */
    private class Case(val id: String, val scenario: String, val en: String, val ru: String, val enter: OrderTestDriver.() -> Unit)

    private val incomplete = listOf(
        Case("a", "f-start", "2 units have no orders — they will hold", "2 отряда без приказа — останутся на месте") { enter("lon", "Move", "nth") },
        Case("c", "f-retreat", "1 unit has no retreat — it will be disbanded", "1 отряд без отступления — будет распущен") {},
        Case("d", "f-disband", "1 disband missing — the game will choose", "1 роспуск не выбран — его выберет игра") { tapMap("unit:gal"); click("order-type:Disband") },
        Case("e", "f-build", "1 build unused — it will be lost", "1 постройка не использована — она пропадёт") { tapMap("province:mos"); click("order-type:Build"); click("choice:Army") },
    )

    /** Counts Ready starts: every false → true of the orders' busy flag is one Submit + Advance. */
    private class Starts(game: io.github.ray.greatpowers.shared.ui.GameStateHolder) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val count = AtomicInteger(0)

        init {
            scope.launch { game.orders.map { it.busy }.distinctUntilChanged().collect { if (it) count.incrementAndGet() } }
        }

        fun stop() = scope.cancel()
    }

    private fun withGame(evidence: String, block: OrderTestDriver.(StringBuilder, ActivityScenario<MainActivity>) -> Unit) {
        val log = StringBuilder()
        val animation = app.settings.animation.value
        app.settings.setAnimation(false)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                try {
                    d.block(log, scenario)
                } finally {
                    TestOutput.write("$evidence.txt", log.toString())
                    Log.i(TAG, log.toString())
                    d.close()
                }
            }
        } finally {
            app.settings.setAnimation(animation)
        }
    }

    private fun has(tag: String) = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun node(tag: String, merged: Boolean = false): SemanticsNode = rule.onNodeWithTag(tag, useUnmergedTree = !merged).fetchSemanticsNode()

    private fun cardText(): String = node(READY_CONFIRM_TEXT_TAG).config[SemanticsProperties.Text].joinToString(" ")

    private val OrderTestDriver.state: StateDto get() = ready.game

    private fun StateDto.phaseName() = "${phase.season} ${phase.year} ${phase.type}"

    private fun StateDto.unitsOf(nation: String) = units.filter { it.nation == nation }.map { it.type.take(1) + " " + it.province }.sorted()

    private fun safe(scenario: ActivityScenario<MainActivity>): Rect {
        var r = Rect.Zero
        scenario.onActivity { r = overlaySafeComposeRect(it) }
        return r
    }

    private fun badge(): String = node(READY_BADGE_TAG).config.getOrNull(SemanticsProperties.Text)?.joinToString(" ").orEmpty()

    /** Ready with the case's orders: the card shows centred in the safe rectangle; nothing starts. */
    private fun OrderTestDriver.readyAsks(c: Case, want: String, starts: Starts, log: StringBuilder, scenario: ActivityScenario<MainActivity>) {
        val phase = text("phase-label")
        val badge = badge()
        val rows = game.orders.value.orders
        click("btn:ready")
        rule.waitUntil(2_000) { has(READY_CONFIRM_TAG) }
        rule.waitForIdle()
        val shown = cardText()
        val card = node(READY_CONFIRM_TAG).boundsInWindow
        val root = rule.onRoot().fetchSemanticsNode().boundsInWindow
        val safe = safe(scenario)
        log.append("case ${c.id} ${c.scenario}: card '$shown' bounds $card screen $root safe $safe; phase '$phase' badge '$badge'\n")
        assertEquals(want, shown)
        assertTrue("card $card not centred in $root", abs(card.center.x - root.center.x) <= root.width * 0.05f && abs(card.center.y - root.center.y) <= root.height * 0.05f)
        assertTrue("card $card outside safe $safe", card.left >= safe.left - 0.5f && card.top >= safe.top - 0.5f && card.right <= safe.right + 0.5f && card.bottom <= safe.bottom + 0.5f)
        assertTrue(has(READY_SHOW_TAG) && has(READY_CONFIRM_BUTTON_TAG))
        Thread.sleep(300)
        assertEquals(phase, text("phase-label"))
        assertEquals(badge, badge())
        assertEquals(rows, game.orders.value.orders)
        assertEquals("Ready started while the card shows", 0, starts.count.get())
    }

    /**
     * VAL-UI-036 incomplete cases and VAL-UI-039: End turn anyway, then within 200 ms a tap on
     * its former place and on Ready; exactly one Ready start and the core defaults apply.
     */
    @Test
    fun val036_039_cardPerPhaseAndEndTurnAnyway() = withGame("ready-confirm-036-039") { log, scenario ->
        for (c in incomplete) {
            open(c.scenario)
            val before = state
            c.enter(this)
            val starts = Starts(game)
            try {
                readyAsks(c, c.en, starts, log, scenario)
                TestOutput.screenshot("ready-confirm-036-${c.id}-en")
                if (c.scenario == "f-disband") {
                    // VAL-UI-039 runs F-DISBAND with no order: back, delete the disband, Ready again.
                    scenario.onActivity { game.back(); game.deleteOrder("gal") }
                    rule.waitForIdle()
                    click("btn:ready")
                    rule.waitUntil(2_000) { has(READY_CONFIRM_TAG) }
                    log.append("case d without orders: '${cardText()}'\n")
                    assertEquals("2 disbands missing — the game will choose", cardText())
                }
                val confirm = node(READY_CONFIRM_BUTTON_TAG).boundsInRoot.center
                val readyAt = node("btn:ready").boundsInRoot.center
                rule.mainClock.autoAdvance = false
                // With the clock stopped, the app sees only the clock's time between the taps; the
                // wall time also counts the test framework's own work and is logged for reference.
                val t0 = android.os.SystemClock.uptimeMillis()
                val c0 = rule.mainClock.currentTime
                var extraMs = 0L
                try {
                    rule.onNodeWithTag(READY_CONFIRM_BUTTON_TAG).performClick()
                    rule.mainClock.advanceTimeByFrame()
                    rule.onRoot().performTouchInput { click(confirm) }
                    rule.onRoot().performTouchInput { click(readyAt) }
                    extraMs = rule.mainClock.currentTime - c0
                } finally {
                    rule.mainClock.autoAdvance = true
                }
                val wallMs = android.os.SystemClock.uptimeMillis() - t0
                rule.waitUntil(120_000) { !game.orders.value.busy && game.readyConfirm.value == null && state.phase != before.phase }
                rule.waitForIdle()
                nextIfResults()
                Thread.sleep(500)
                val after = state
                val report = game.lastAdvance!!.phases.first()
                log.append("case ${c.id}: confirm + 2 taps in $extraMs ms of app time ($wallMs ms wall); Ready starts ${starts.count.get()}; ${before.phaseName()} -> ${after.phaseName()}; " +
                    "submitted ${game.lastSubmit?.results?.map { it.order }}; human orders ${report.orders.filter { it.nation == before.human }.map { it.order to it.result }}; disbanded ${report.disbanded}\n")
                assertTrue("extra taps took $extraMs ms", extraMs <= 200)
                assertEquals("Ready starts", 1, starts.count.get())
                assertFalse(has(READY_CONFIRM_TAG))
                when (c.scenario) {
                    "f-start" -> {
                        val holds = report.orders.filter { it.nation == "England" && it.order.getOrNull(1) == "Hold" }.map { it.order.first() }.toSet()
                        assertTrue("edi and lvp hold: $holds", holds.containsAll(setOf("edi", "lvp")))
                        val english = after.units.filter { it.nation == "England" }.map { it.province.substringBefore('/') }
                        assertTrue("edi and lvp stay: $english", english.containsAll(listOf("edi", "lvp")))
                    }
                    "f-retreat" -> assertTrue("hol disbanded: ${game.lastAdvance!!.phases.map { it.disbanded }}", game.lastAdvance!!.phases.any { p -> p.disbanded.any { it.nation == "England" && it.province.startsWith("hol") } })
                    "f-disband" -> assertEquals(2, after.unitsOf("Austria").size)
                    "f-build" -> assertEquals(5, after.unitsOf("Russia").size)
                }
                // The next tap on Ready belongs to the next phase only: still one start.
                assertEquals(1, starts.count.get())
            } finally {
                starts.stop()
            }
            close()
        }
    }

    /** VAL-UI-036 complete cases: no card at any time (polled every 50 ms) and the turn starts at once. */
    @Test
    fun val036_completeOrdersShowNoCard() = withGame("ready-confirm-036-complete") { log, _ ->
        val cases = listOf<Pair<String, OrderTestDriver.() -> Unit>>(
            "f-start" to { enter("lon", "Move", "nth"); enter("edi", "Hold"); enter("lvp", "Hold") },
            "f-retreat" to { tapMap("unit-dislodged:hol"); click("order-type:Retreat"); click("target:bel") },
            "f-disband" to { tapMap("unit:gal"); click("order-type:Disband"); tapMap("unit:alb"); click("order-type:Disband") },
            "f-build" to { tapMap("province:mos"); click("order-type:Build"); click("choice:Army"); tapMap("province:sev"); click("order-type:Build"); click("choice:Fleet") },
        )
        for ((scenario, enter) in cases) {
            open(scenario)
            enter()
            val before = state.phase
            var seen = false
            var polls = 0
            click("btn:ready")
            val t0 = android.os.SystemClock.uptimeMillis()
            while (state.phase == before || game.orders.value.busy) {
                if (has(READY_CONFIRM_TAG) || game.readyConfirm.value != null) seen = true
                polls++
                check(android.os.SystemClock.uptimeMillis() - t0 < 120_000) { "$scenario did not advance" }
                Thread.sleep(50)
            }
            log.append("$scenario complete: polls $polls, card seen $seen, ${before} -> ${state.phase}\n")
            assertFalse("$scenario: a card with complete orders", seen)
            rule.waitForIdle()
            nextIfResults()
            close()
        }
    }

    /** VAL-UI-038: Show opens the sheet with the missing orders first; nothing is submitted. */
    @Test
    fun val038_showPutsTheMissingOrdersFirst() = withGame("ready-confirm-038") { log, scenario ->
        val first = mapOf("f-start" to setOf("order-missing:edi", "order-missing:lvp"), "f-retreat" to setOf("order-missing:hol"),
            "f-disband" to setOf("order-missing:disbands"), "f-build" to setOf("order-missing:builds"))
        for (c in incomplete) {
            open(c.scenario)
            c.enter(this)
            val starts = Starts(game)
            try {
                readyAsks(c, c.en, starts, log, scenario)
                val badge = badge()
                val t0 = android.os.SystemClock.uptimeMillis()
                rule.onNodeWithTag(READY_SHOW_TAG).performClick()
                rule.waitUntil(2_000) { !has(READY_CONFIRM_TAG) && has("sheet:orders") }
                val goneMs = android.os.SystemClock.uptimeMillis() - t0
                rule.waitForIdle()
                val parts = rule.onAllNodes(androidx.compose.ui.test.SemanticsMatcher("sheet row") { n ->
                    val t = n.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
                    t.startsWith("order-row:") || t.startsWith("order-missing:") || t == "order-prompt" || t == "phase-hint" || t == "orders-empty"
                }, useUnmergedTree = true).fetchSemanticsNodes().sortedBy { it.positionInRoot.y }
                val order = parts.map { it.config[SemanticsProperties.TestTag] to it.positionInRoot.y.toInt() }
                log.append("case ${c.id} Show: card gone + sheet in $goneMs ms; rows by top $order; badge '$badge' -> '${badge()}'\n")
                TestOutput.screenshot("ready-confirm-038-${c.id}")
                val want = first.getValue(c.scenario)
                assertEquals(want, order.take(want.size).map { it.first }.toSet())
                assertEquals(0, starts.count.get())
                assertEquals(badge, badge())
                if (c.scenario == "f-start") {
                    assertEquals(listOf("lon", "Move", "nth"), game.orders.value.orders["lon"])
                    // (e) the rest entered from the map: Ready starts at once.
                    enter("edi", "Hold")
                    enter("lvp", "Move", "yor")
                    click("btn:ready")
                    assertFalse(has(READY_CONFIRM_TAG))
                    rule.waitUntil(60_000) { !game.orders.value.busy && state.phase.season == "Fall" }
                    rule.waitForIdle()
                    nextIfResults()
                    log.append("f-start completed after Show: ${state.phaseName()}, starts ${starts.count.get()}\n")
                    assertEquals(1, starts.count.get())
                }
            } finally {
                starts.stop()
            }
            close()
        }
    }

    /** VAL-UI-040: back and a tap on unit:edi outside the card cancel it; nothing selects or starts. */
    @Test
    fun val040_backAndOutsideTapCancel() = withGame("ready-confirm-040") { log, scenario ->
        val c = incomplete.first()
        open(c.scenario)
        c.enter(this)
        val map = MapTestDriver(rule)
        // Put Edinburgh left of the centred card, so the outside tap lands on the unit.
        map.zoomTo(2f)
        repeat(3) {
            val edi = node("unit:edi").boundsInRoot.center
            val want = rule.onRoot().fetchSemanticsNode().boundsInRoot.width * 0.12f
            if (abs(edi.x - want) > 40f) map.drag(Offset(want - edi.x, 0f))
        }
        rule.waitForIdle()
        val starts = Starts(game)
        try {
            // (a) back
            readyAsks(c, c.en, starts, log, scenario)
            TestOutput.screenshot("ready-confirm-040-before-back")
            scenario.onActivity { app.navigator.back() }
            rule.waitUntil(2_000) { !has(READY_CONFIRM_TAG) }
            rule.waitForIdle()
            TestOutput.screenshot("ready-confirm-040-after-back")
            log.append("back: card ${has(READY_CONFIRM_TAG)} sheet ${has("sheet:orders")} home-card ${has("home-card")} mode ${app.navigator.shown} badge '${badge()}' rows ${game.orders.value.orders.keys}\n")
            assertFalse(has("sheet:orders"))
            assertFalse(has("home-card"))
            assertEquals("1/3", badge())
            assertEquals(setOf("lon"), game.orders.value.orders.keys)
            // (b) outside tap on unit:edi, (c) the card opens again first
            readyAsks(c, c.en, starts, log, scenario)
            val card = node(READY_CONFIRM_TAG).boundsInRoot
            val edi = node("unit:edi").boundsInRoot.center
            assertFalse("unit:edi $edi is under the card $card", card.contains(edi))
            val view = map.viewState()
            TestOutput.screenshot("ready-confirm-040-before-outside")
            rule.onRoot().performTouchInput { click(edi) }
            rule.waitUntil(2_000) { !has(READY_CONFIRM_TAG) }
            rule.waitForIdle()
            Thread.sleep(400)
            val after = map.viewState()
            TestOutput.screenshot("ready-confirm-040-after-outside")
            log.append("outside tap at $edi: selected ${game.orders.value.selected} draft ${game.orders.value.draft} chips ${tags("order-type:")} transform $view -> $after\n")
            assertNull(game.orders.value.selected)
            assertNull(game.orders.value.draft)
            assertEquals(emptySet<String>(), tags("order-type:"))
            assertTrue("camera moved: $view -> $after", abs(view.zoom - after.zoom) < 0.001f && abs(view.offsetX - after.offsetX) <= 2f && abs(view.offsetY - after.offsetY) <= 2f)
            assertEquals("1/3", badge())
            // (c) once more after the outside tap
            readyAsks(c, c.en, starts, log, scenario)
            scenario.onActivity { app.navigator.back() }
            rule.waitUntil(2_000) { !has(READY_CONFIRM_TAG) }
            log.append("Ready starts over (a)-(c): ${starts.count.get()}\n")
            assertEquals(0, starts.count.get())
            assertEquals("Spring 1901 Movement", state.phaseName())
        } finally {
            starts.stop()
        }
    }

    // ---- VAL-UI-041 ----

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(AColor.red(c)) + 0.7152 * ch(AColor.green(c)) + 0.0722 * ch(AColor.blue(c))
    }

    private fun ratio(a: Int, b: Int): Double = (max(lum(a), lum(b)) + 0.05) / (min(lum(a), lum(b)) + 0.05)

    private fun buckets(bm: Bitmap, r: Rect): List<Pair<Int, Int>> {
        val l = r.left.toInt().coerceIn(0, bm.width - 1)
        val t = r.top.toInt().coerceIn(0, bm.height - 1)
        val w = (r.right.toInt().coerceIn(0, bm.width) - l).coerceAtLeast(1)
        val h = (r.bottom.toInt().coerceIn(0, bm.height) - t).coerceAtLeast(1)
        val px = IntArray(w * h).also { bm.getPixels(it, 0, w, l, t, w, h) }
        val b = HashMap<Int, MutableList<Int>>()
        for (p in px) b.getOrPut(((AColor.red(p) shr 4) shl 8) or ((AColor.green(p) shr 4) shl 4) or (AColor.blue(p) shr 4)) { mutableListOf() } += p
        return b.values.map { v -> AColor.rgb(v.sumOf { AColor.red(it) } / v.size, v.sumOf { AColor.green(it) } / v.size, v.sumOf { AColor.blue(it) } / v.size) to v.size }
    }

    private fun mode(bm: Bitmap, r: Rect): Int = buckets(bm, r).maxBy { it.second }.first

    /** Text: the most frequent colour is the background, the highest-contrast colour with enough pixels the glyphs. */
    private fun textRatio(bm: Bitmap, r: Rect): Double {
        val b = buckets(bm, r)
        val bg = b.maxBy { it.second }.first
        val total = b.sumOf { it.second }
        val fg = b.filter { it.second >= maxOf(4, total / 300) }.maxOf { ratio(it.first, bg) }
        return fg
    }

    /** A button edge: its fill or outline (6 px band) against the card glass just outside it. */
    private fun edgeRatio(bm: Bitmap, r: Rect): Double {
        val outside = mode(bm, Rect(r.left - 10f, r.top + r.height * 0.3f, r.left - 3f, r.bottom - r.height * 0.3f))
        val band = buckets(bm, Rect(r.left, r.top + r.height * 0.3f, r.left + 6f, r.bottom - r.height * 0.3f)).filter { it.second >= 8 }.map { it.first }
        val inner = mode(bm, Rect(r.left + 8f, r.top + r.height * 0.3f, r.left + 16f, r.bottom - r.height * 0.3f))
        return (band + inner).maxOf { ratio(it, outside) }
    }

    private fun layoutOf(n: SemanticsNode): TextLayoutResult? {
        val action = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val out = mutableListOf<TextLayoutResult>()
        return if (action(out)) out.firstOrNull() else null
    }

    private fun textNodes(n: SemanticsNode): List<SemanticsNode> = (if (layoutOf(n) != null) listOf(n) else emptyList()) + n.children.flatMap(::textNodes)

    /** Audits the open card; returns failures. */
    private fun auditCard(where: String, locale: String, scenario: ActivityScenario<MainActivity>, log: StringBuilder, contrast: Boolean): List<String> {
        val fails = mutableListOf<String>()
        rule.waitForIdle()
        val density = rule.density.density
        val card = node(READY_CONFIRM_TAG)
        val safe = safe(scenario)
        val pane = card.config.getOrNull(SemanticsProperties.PaneTitle)
        val live = node(READY_CONFIRM_TEXT_TAG).config.getOrNull(SemanticsProperties.LiveRegion)
        val show = node(READY_SHOW_TAG, merged = true)
        val end = node(READY_CONFIRM_BUTTON_TAG, merged = true)
        fun label(n: SemanticsNode) = (n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ")
        val labels = listOf(cardText(), label(show), label(end))
        val wantLabels = if (locale == "ru") listOf("Показать", "Всё равно завершить ход") else listOf("Show", "End turn anyway")
        log.append("$where: pane '$pane' live $live labels $labels\n")
        if (pane.isNullOrBlank()) fails += "$where: no pane title"
        if (live == null) fails += "$where: the text is not a live region"
        if (labels.drop(1) != wantLabels) fails += "$where: button labels ${labels.drop(1)}"
        val latin = Regex("[A-Za-z]")
        val cyr = Regex("[А-Яа-яЁё]")
        if (locale == "ru" && (labels + listOf(pane.orEmpty())).any { latin.containsMatchIn(it) }) fails += "$where: English in the ru card $labels"
        if (locale == "en" && (labels + listOf(pane.orEmpty())).any { cyr.containsMatchIn(it) }) fails += "$where: Russian in the en card $labels"
        // Traversal: text → Show → End turn anyway.
        val order = mutableListOf<String>()
        fun walk(n: SemanticsNode) {
            n.config.getOrNull(SemanticsProperties.TestTag)?.let { if (it in setOf(READY_CONFIRM_TEXT_TAG, READY_SHOW_TAG, READY_CONFIRM_BUTTON_TAG)) order += it }
            n.children.forEach(::walk)
        }
        walk(rule.onRoot().fetchSemanticsNode())
        log.append("$where: traversal $order\n")
        if (order != listOf(READY_CONFIRM_TEXT_TAG, READY_SHOW_TAG, READY_CONFIRM_BUTTON_TAG)) fails += "$where: traversal $order"
        val cb = card.boundsInWindow
        if (cb.left < safe.left - 0.5f || cb.top < safe.top - 0.5f || cb.right > safe.right + 0.5f || cb.bottom > safe.bottom + 0.5f) fails += "$where: card $cb outside safe $safe"
        val sb = show.boundsInWindow
        val eb = end.boundsInWindow
        for ((t, b) in listOf(READY_SHOW_TAG to sb, READY_CONFIRM_BUTTON_TAG to eb)) {
            log.append("$where: $t ${b.width.toInt()}x${b.height.toInt()} px (${"%.1f".format(b.width / density)}x${"%.1f".format(b.height / density)} dp) at $b\n")
            if (b.width < 48f * density - 0.5f || b.height < 48f * density - 0.5f) fails += "$where: $t is ${b.width}x${b.height} px"
            if (b.left < cb.left - 0.5f || b.right > cb.right + 0.5f || b.top < cb.top - 0.5f || b.bottom > cb.bottom + 0.5f) fails += "$where: $t $b outside the card $cb"
        }
        if (sb.overlaps(eb) && sb.intersect(eb).let { it.width > 0.5f && it.height > 0.5f }) fails += "$where: the buttons overlap ($sb, $eb)"
        for (t in textNodes(card)) {
            val l = layoutOf(t)!!
            val ellipsis = (0 until l.lineCount).any { l.isLineEllipsized(it) }
            // The layout from GetTextLayoutResult is made for the parent's full width, so its
            // hasVisualOverflow compares that width with the node's own; the drawn lines are what count.
            val widest = (0 until l.lineCount).maxOf { l.getLineRight(it) }
            if (l.didOverflowHeight || widest > l.size.width + 0.5f || ellipsis || l.layoutInput.text.text.contains('…')) fails += "$where: text '${l.layoutInput.text.text}' cut (height overflow ${l.didOverflowHeight}, widest line $widest px in ${l.size.width} px, ellipsis $ellipsis)"
        }
        if (contrast) {
            val bm = TestOutput.capture("ready-confirm-041-$where-contrast")
            val textR = textRatio(bm, node(READY_CONFIRM_TEXT_TAG).boundsInWindow)
            val showText = textNodes(node(READY_SHOW_TAG)).firstOrNull()?.boundsInWindow ?: sb
            val endText = textNodes(node(READY_CONFIRM_BUTTON_TAG)).firstOrNull()?.boundsInWindow ?: eb
            val r = listOf("card text" to textR, "Show label" to textRatio(bm, showText), "End label" to textRatio(bm, endText))
            val e = listOf("Show edge" to edgeRatio(bm, sb), "End edge" to edgeRatio(bm, eb))
            log.append("$where: contrast ${(r + e).joinToString { "${it.first} ${"%.2f".format(it.second)}:1" }}\n")
            r.filter { it.second < 4.5 }.forEach { fails += "$where: ${it.first} contrast ${it.second}" }
            e.filter { it.second < 3.0 }.forEach { fails += "$where: ${it.first} contrast ${it.second}" }
        }
        return fails
    }

    private fun walkCases(locale: String, size: TextSize, tag: String, contrast: Boolean): List<String> = withAppLocale(locale) {
        val before = app.settings.textSize.value
        app.settings.setTextSize(size)
        val fails = mutableListOf<String>()
        try {
            withGame("ready-confirm-041-$tag") { log, scenario ->
                log.append("locale $locale text size $size font scale ${InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration.fontScale}\n")
                for (c in incomplete) {
                    open(c.scenario)
                    c.enter(this)
                    click("btn:ready")
                    rule.waitUntil(2_000) { has(READY_CONFIRM_TAG) }
                    rule.waitForIdle()
                    val want = if (locale == "ru") c.ru else c.en
                    if (cardText() != want) fails += "$tag ${c.id}: card '${cardText()}', want '$want'"
                    fails += auditCard("$tag-${c.id}", locale, scenario, log, contrast)
                    TestOutput.screenshot("ready-confirm-041-$tag-${c.id}")
                    scenario.onActivity { app.navigator.back() }
                    rule.waitUntil(2_000) { !has(READY_CONFIRM_TAG) }
                    close()
                }
                log.append("failures (${fails.size}):\n${fails.joinToString("\n")}\n")
            }
        } finally {
            app.settings.setTextSize(before)
        }
        fails
    }

    /** VAL-UI-037(b) and VAL-UI-041 (a), (b), (d): en and ru at the default text size, labels, order, contrast. */
    @Test
    fun val041_defaultTextSizeEnAndRu() {
        val fails = walkCases("en", TextSize.Normal, "en-normal", contrast = true) + walkCases("ru", TextSize.Normal, "ru-normal", contrast = true)
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    /** VAL-UI-041 (b), (c): ru at the largest in-app text size. */
    @Test
    fun val041_russianLargestText() {
        val fails = walkCases("ru", TextSize.Largest, "ru-largest", contrast = false)
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    /** VAL-UI-041 (c): ru at system font scale 1.3 with the default in-app size; the scale is restored. */
    @Test
    fun val041_russianSystemFontScale13() {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        fun shell(cmd: String) = ui.executeShellCommand(cmd).let { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { r -> r.readText() } }
        val previous = shell("settings get system font_scale").trim().let { if (it.isEmpty() || it == "null") "1.0" else it }
        try {
            shell("settings put system font_scale 1.3")
            Thread.sleep(1_500)
            val fails = walkCases("ru", TextSize.Normal, "ru-font-1.3", contrast = false)
            assertTrue(fails.joinToString("\n"), fails.isEmpty())
        } finally {
            shell("settings put system font_scale $previous")
        }
    }

    private companion object {
        const val TAG = "ReadyConfirmRealCoreTest"
    }
}
