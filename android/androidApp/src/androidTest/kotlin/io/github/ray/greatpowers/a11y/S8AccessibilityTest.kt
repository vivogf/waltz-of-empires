package io.github.ray.greatpowers.a11y

import android.app.UiAutomation
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.withAppLocale
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.ORDERS_SHEET_TAG
import io.github.ray.greatpowers.shared.ui.ScrollCueHeight
import io.github.ray.greatpowers.shared.ui.ScrollCueKey
import io.github.ray.greatpowers.shared.ui.TextSize
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * S8 accessibility on the real app (architecture §13): walks the one-screen states (Home card,
 * the 3 New game steps, Settings, Saved games, Authors, Game HUD, order arc, a two-pick prompt,
 * the orders sheet with rows and targets, the game menu, the turn animation, the coach mark and
 * the game-over card) and checks in each one:
 * - VAL-UI-020: every clickable overlay node and every named control has a spoken label in the
 *   UI language (no resource key), each sheet has a pane title or heading, and the HUD order is
 *   phase pill → menu → orders handle → Ready;
 * - VAL-UI-021: every clickable node except map content is at least 48 dp both ways;
 * - VAL-A11Y-003/004: with the largest in-app text size, and with system font scale 1.3, the key
 *   texts are taller than at the default, and every control stays inside the safe rectangle,
 *   overlaps no other control and shows its whole text;
 * - VAL-A11Y-005: WCAG contrast of text, icons and glass edges over the map after 9 pan steps
 *   (3x3 grid at 2x). The drags clamp at the map bounds, so a state gets only 1 to 4 distinct
 *   screenshots (md5 of the 9 PNGs), not 9 different backdrops.
 * The optional instrumentation argument `locale` (`en`, `ru`) sets the app locale. Tables go to
 * `s8-a11y-<locale>-*.txt` and screenshots to `s8-a11y-<locale>-*.png` in the test output dir.
 */
@RunWith(AndroidJUnit4::class)
class S8AccessibilityTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val locale: String? = InstrumentationRegistry.getArguments().getString("locale")
    private val name = locale ?: "default"
    private val minPx get() = 48f * rule.density.density - 0.5f

    private fun has(tag: String) = rule.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun waitTag(tag: String, ms: Long = 20_000) {
        rule.waitUntil(ms) { has(tag) }
        rule.waitForIdle()
    }

    private fun click(tag: String) {
        val n = rule.onNodeWithTag(tag)
        runCatching { n.performScrollTo() }
        n.performClick()
        rule.waitForIdle()
    }

    private val SemanticsNode.tag: String get() = config.getOrNull(SemanticsProperties.TestTag).orEmpty()

    /** What TalkBack reads for a merged node: its description, else its text. */
    private val SemanticsNode.label: String
        get() {
            val d = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
            val t = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
            return listOf(d, t).filter { it.isNotBlank() }.joinToString(" | ")
        }

    private fun SemanticsNode.clickable() = config.getOrNull(SemanticsActions.OnClick) != null

    /** All nodes in tree (traversal) order, merged as TalkBack sees them or unmerged. */
    private fun all(merged: Boolean = true): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        walk(rule.onRoot(useUnmergedTree = !merged).fetchSemanticsNode())
        return out
    }

    private fun ancestors(n: SemanticsNode): Sequence<SemanticsNode> = generateSequence(n.parent) { it.parent }

    /** Map content (exempt from the 48 dp rule): map nodes and the target dots drawn on the map. */
    private fun isMapContent(n: SemanticsNode): Boolean {
        val t = n.tag
        if (t == MAP_TAG || MAP_PREFIXES.any { t.startsWith(it) }) return true
        if (t.startsWith("target:")) return ancestors(n).none { it.tag == ORDERS_SHEET_TAG }
        return false
    }

    /** The top bar's and the order line's controls may pass beside the cutout ([io.github.ray.greatpowers.hudSafe]). */
    private var bandSafe: ((String, Rect) -> Boolean)? = null

    private fun safeRect(scenario: ActivityScenario<MainActivity>): Rect {
        var safe = Rect.Zero
        scenario.onActivity { a ->
            safe = io.github.ray.greatpowers.overlaySafeComposeRect(a)
            bandSafe = io.github.ray.greatpowers.hudSafe(a)
        }
        return safe
    }

    private fun layoutOf(n: SemanticsNode): TextLayoutResult? {
        val action = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val results = mutableListOf<TextLayoutResult>()
        return if (action(results)) results.firstOrNull() else null
    }

    /** The first text layout in [tag]'s subtree (unmerged), for its laid-out text height. */
    private fun textHeight(tag: String): Float? {
        if (!has(tag)) return null
        fun find(n: SemanticsNode): TextLayoutResult? = layoutOf(n) ?: n.children.firstNotNullOfOrNull(::find)
        return find(rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode())?.size?.height?.toFloat()
    }

    /** One state's findings. */
    private class Report(val log: StringBuilder, val failures: MutableList<String>) {
        fun fail(s: String) {
            failures += s
            log.append("FAIL $s\n")
        }
    }

    /**
     * Checks the state [state]: touch targets, labels of the [named] tags (prefixes end with ':'),
     * sheet pane titles, safe rectangle, overlaps and whole texts. [labels] turns the label checks
     * on (they run at the default text size).
     */
    private fun audit(state: String, safe: Rect, r: Report, named: List<String> = emptyList(), sheet: String? = null, labels: Boolean = true) {
        rule.waitForIdle()
        val merged = all(merged = true)
        val log = r.log
        log.append("\n## $state\n")
        // VAL-UI-021: clickable nodes and their sizes.
        val clickable = merged.filter { it.clickable() && !isMapContent(it) && it.boundsInWindow.width > 0f }
        for (n in clickable) {
            val ok = n.size.width >= minPx && n.size.height >= minPx
            log.append("click ${n.tag.ifEmpty { "(no tag)" }} ${n.size.width}x${n.size.height} label='${n.label}'${if (ok) "" else " SMALL"}\n")
            if (!ok) r.fail("$state: ${n.tag} ${n.size} under 48 dp ($minPx px)")
        }
        // VAL-UI-020: labels in the UI language, never a resource key or a tag.
        if (labels) {
            for (n in clickable) checkLabel(state, n, r)
            for (want in named) {
                val nodes = merged.filter { if (want.endsWith(":")) it.tag.startsWith(want) else it.tag == want }
                if (nodes.isEmpty()) r.fail("$state: no node $want")
                nodes.forEach { checkLabel(state, it, r) }
            }
            if (sheet != null) {
                val unmerged = all(merged = false)
                val inSheet = unmerged.filter { n -> n.tag == sheet || ancestors(n).any { it.tag == sheet } }
                val pane = inSheet.mapNotNull { it.config.getOrNull(SemanticsProperties.PaneTitle) }.firstOrNull()
                val heading = inSheet.firstOrNull { it.config.getOrNull(SemanticsProperties.Heading) != null }
                    ?.let { h -> h.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text } }
                log.append("sheet $sheet pane='${pane.orEmpty()}' heading='${heading.orEmpty()}'\n")
                if (pane.isNullOrBlank() && heading.isNullOrBlank()) r.fail("$state: $sheet has no pane title or heading")
            }
        }
        // VAL-A11Y-003/004: inside the safe rectangle, no overlap, whole texts.
        for (n in clickable) {
            val b = n.boundsInWindow
            val inSafe = !(b.left < safe.left - 1f || b.top < safe.top - 1f || b.right > safe.right + 1f || b.bottom > safe.bottom + 1f)
            if (!inSafe && bandSafe?.invoke(n.tag, b) != true) {
                r.fail("$state: ${n.tag} $b outside the safe rectangle $safe")
            }
        }
        for (i in clickable.indices) for (j in i + 1 until clickable.size) {
            val a = clickable[i]
            val b = clickable[j]
            if (ancestors(a).any { it.id == b.id } || ancestors(b).any { it.id == a.id }) continue
            val x = a.boundsInWindow.intersect(b.boundsInWindow)
            if (x.width > 1f && x.height > 1f) r.fail("$state: ${a.tag} ${a.boundsInWindow} overlaps ${b.tag} ${b.boundsInWindow}")
        }
        for (n in all(merged = false)) {
            if (isMapContent(n) || ancestors(n).any(::isMapContent)) continue
            val layout = layoutOf(n) ?: continue
            if (n.boundsInWindow.width <= 0f) continue
            val text = layout.layoutInput.text.text
            val end = layout.getLineEnd(layout.lineCount - 1, visibleEnd = true)
            // Centred lines are placed in the paragraph's max width, so compare line widths, not positions;
            // an unbounded width cannot cut a line (and its huge offsets lose float precision).
            val linesFit = !layout.layoutInput.constraints.hasBoundedWidth ||
                (0 until layout.lineCount).all { layout.getLineRight(it) - layout.getLineLeft(it) <= layout.size.width + 1f }
            if (layout.didOverflowHeight || end < text.length || !linesFit) {
                val lines = (0 until layout.lineCount).joinToString { "${layout.getLineLeft(it)}..${layout.getLineRight(it)}" }
                r.fail("$state: text '$text' cut (overflowHeight=${layout.didOverflowHeight} end=$end/${text.length} lines $lines in width ${layout.size.width}, constraints ${layout.layoutInput.constraints}, node ${n.size})")
            }
        }
    }

    private fun checkLabel(state: String, n: SemanticsNode, r: Report) {
        val label = n.label
        val bad = when {
            label.isBlank() -> "empty"
            Regex("""\b[a-z]+_[a-z_]+\b""").containsMatchIn(label) -> "resource key"
            label == n.tag -> "tag"
            locale == "ru" && Regex("[A-Za-z]{3,}").containsMatchIn(label) && !Regex("[А-Яа-яЁё]").containsMatchIn(label) &&
                !n.tag.startsWith("variant:") && !label.startsWith("https://") -> "not Russian"
            else -> null
        }
        r.log.append("label ${n.tag.ifEmpty { "(no tag)" }}: '$label'${bad?.let { " BAD $it" }.orEmpty()}\n")
        if (bad != null) r.fail("$state: label of ${n.tag} is $bad: '$label'")
    }

    /** VAL-UI-020 c: the HUD in the semantics tree order. */
    private fun traversal(r: Report) {
        val order = all(merged = true).map { it.tag }
        val hud = listOf("phase-pill", "btn:menu", "orders-handle", "btn:ready")
        val idx = hud.map { order.indexOf(it) }
        r.log.append("HUD traversal ${hud.zip(idx)}\n")
        if (idx.any { it < 0 } || idx.zipWithNext().any { (a, b) -> a >= b }) r.fail("HUD traversal order $idx for $hud")
    }

    private fun withApp(evidence: String, textSize: TextSize, block: (GreatPowersApplication, ActivityScenario<MainActivity>, Report) -> Unit) = withAppLocale(locale) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app0 = context.applicationContext as GreatPowersApplication
        val before = Triple(app0.settings.textSize.value, app0.settings.colorBlind.value, app0.settings.animation.value)
        app0.settings.setTextSize(textSize)
        val report = Report(StringBuilder("locale $name text size $textSize font scale ${context.resources.configuration.fontScale}\n"), mutableListOf())
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                lateinit var app: GreatPowersApplication
                scenario.onActivity { app = it.application as GreatPowersApplication }
                try {
                    waitTag("btn:tutorial")
                    block(app, scenario, report)
                } finally {
                    scenario.onActivity { do { } while (app.navigator.back()) }
                    scenario.onActivity { app.navigator.setMode(AppMode.Home) }
                }
            }
        } finally {
            app0.settings.setTextSize(before.first)
            app0.settings.setColorBlind(before.second)
            app0.settings.setAnimation(before.third)
            TestOutput.write("$evidence.txt", report.log.toString() + "\nfailures (${report.failures.size}):\n" + report.failures.joinToString("\n"))
            Log.i(TAG, report.log.toString())
        }
        report
    }

    /**
     * Walks all states and audits each; returns the text heights of the VAL-A11Y-003 elements.
     * [shots] names the screenshots (null: none).
     */
    private fun walk(app: GreatPowersApplication, scenario: ActivityScenario<MainActivity>, r: Report, labels: Boolean, shots: String?): Map<String, Float> {
        val safe = safeRect(scenario)
        r.log.append("safe $safe density ${rule.density.density} fontScale ${rule.density.fontScale}\n")
        val heights = linkedMapOf<String, Float>()
        fun height(tag: String) {
            heights[tag] = textHeight(tag) ?: -1f
        }
        fun shot(s: String) {
            if (shots != null) TestOutput.screenshot("$shots-$s")
        }

        // Game: F-START, England. An order (Liverpool holds) gives a row and the Ready count.
        val driver = OrderTestDriver(rule, scenario)
        driver.open("f-start")
        audit("game", safe, r, listOf("phase-label", "power-label", "btn:menu", "orders-handle", "btn:ready"), labels = labels)
        if (labels) traversal(r)
        // The orders button's title is hidden from accessibility (the button speaks "Orders n/m"),
        // so the Ready count stands in for the column's small text.
        height("phase-label"); height("btn:ready"); height("ready-badge")
        shot("game")
        driver.enter("lvp", "Hold")
        driver.tapMap("unit:lon")
        waitTag("order-type:Hold")
        audit("arc", safe, r, listOf("order-type:"), labels = labels)
        height("order-type:Hold")
        shot("arc")
        driver.click("order-type:Support")
        waitTag("prompt-pill")
        audit("two-pick prompt", safe, r, listOf("prompt-pill", "btn:cancel-order", "btn:ready"), labels = labels)
        height("prompt-pill")
        shot("prompt")
        driver.openSheet()
        waitTag(ORDERS_SHEET_TAG)
        audit("orders sheet with rows and targets", safe, r, listOf("orders-handle", "order-row:", "order-delete:", "target:"), ORDERS_SHEET_TAG, labels)
        // The row text itself has no semantics of its own (the row carries it), so the sheet title stands in.
        height("orders-title")
        shot("orders-sheet")
        driver.closeSheet()
        click("btn:menu")
        waitTag("sheet:menu")
        audit("menu", safe, r, emptyList(), "sheet:menu", labels)
        shot("menu")
        scenario.onActivity { app.navigator.back() }
        rule.waitForIdle()
        // Back to Home: Continue appears for the autosaved game.
        scenario.onActivity { do { } while (app.navigator.back()) }
        waitTag("btn:continue")
        audit("home", safe, r, listOf("btn:continue", "btn:new-game", "btn:saved-games", "btn:tutorial", "btn:settings", "btn:authors"), labels = labels)
        height("btn:new-game"); height("btn:continue")
        shot("home")
        click("btn:new-game")
        waitTag("variant:classical")
        audit("new game: map", safe, r, listOf("variant:", "btn:close-sheet"), "sheet:newgame", labels)
        shot("newgame-map")
        click("variant:classical")
        waitTag("power:England")
        audit("new game: power", safe, r, listOf("power:", "btn:back"), "sheet:newgame", labels)
        shot("newgame-power")
        click("power:England")
        waitTag("btn:start")
        audit("new game: level", safe, r, listOf("level:", "btn:back", "btn:start"), "sheet:newgame", labels)
        shot("newgame-level")
        scenario.onActivity { do { } while (app.navigator.back()) }
        for ((btn, sheet) in listOf("btn:settings" to "sheet:settings", "btn:saved-games" to "sheet:saves", "btn:authors" to "sheet:authors")) {
            click(btn)
            waitTag(sheet)
            audit(sheet, safe, r, listOf("btn:close-sheet"), sheet, labels)
            shot(sheet.removePrefix("sheet:"))
            scenario.onActivity { app.navigator.back() }
            rule.waitForIdle()
        }
        // Coach mark: the welcome card, then the Move lesson with its spotlight.
        click("btn:tutorial")
        waitTag("tutorial:step-1")
        rule.waitUntil(20_000) { app.tutorial.game.orders.value.entry != null }
        MapTestDriver(rule).waitReady()
        audit("coach mark (step 1)", safe, r, listOf("tutorial:progress", "tutorial:title", "tutorial:next", "tutorial:exit"), "coach-mark", labels)
        shot("coach-1")
        click("tutorial:next")
        waitTag("tutorial:step-2")
        audit("coach mark (step 2)", safe, r, listOf("tutorial:progress", "tutorial:title", "tutorial:hint", "tutorial:exit"), "coach-mark", labels)
        shot("coach-2")
        scenario.onActivity { do { } while (app.navigator.back()) }
        waitTag("btn:new-game")
        // Game over (f-solo), with the turn animation frozen once for btn:skip-anim.
        app.settings.setAnimation(true)
        driver.open("f-solo")
        driver.tapMap("unit:ukr"); driver.click("order-type:Move"); driver.click("target:rum")
        driver.ready()
        rule.mainClock.autoAdvance = false
        try {
            rule.waitUntil(30_000) { has("btn:skip-anim") }
            audit("turn animation", safe, r, listOf("btn:skip-anim"), labels = labels)
            shot("skip-anim")
        } catch (e: Throwable) {
            r.fail("turn animation: btn:skip-anim not seen (${e.message})")
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitUntil(60_000) { app.game.results.value != null }
        driver.nextIfResults()
        rule.waitUntil(60_000) { has("game-over") }
        rule.waitForIdle()
        audit("game over", safe, r, listOf("game-over", "btn:new-game", "btn:home"), labels = labels)
        shot("game-over")
        return heights
    }

    @Test
    fun labelsTargetsAndLargestText() {
        lateinit var normal: Map<String, Float>
        lateinit var largest: Map<String, Float>
        val r1 = withApp("s8-a11y-$name-normal", TextSize.Normal) { app, scenario, r ->
            normal = walk(app, scenario, r, labels = true, shots = "s8-a11y-$name-normal")
        }
        val r2 = withApp("s8-a11y-$name-largest", TextSize.Largest) { app, scenario, r ->
            largest = walk(app, scenario, r, labels = false, shots = "s8-a11y-$name-largest")
        }
        val failures = r1.failures + r2.failures + compare("largest", normal, largest)
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** VAL-A11Y-004: system font scale 1.3 at the default in-app size, against 1.0. */
    @Test
    fun systemFontScale13() {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        val previous = shell(ui, "settings get system font_scale").trim().ifEmpty { "1.0" }
        lateinit var base: Map<String, Float>
        lateinit var big: Map<String, Float>
        try {
            shell(ui, "settings put system font_scale 1.0")
            val r1 = withApp("s8-a11y-$name-font-1.0", TextSize.Normal) { app, scenario, r ->
                base = walk(app, scenario, r, labels = false, shots = null)
            }
            shell(ui, "settings put system font_scale 1.3")
            Thread.sleep(1_500)
            val r2 = withApp("s8-a11y-$name-font-1.3", TextSize.Normal) { app, scenario, r ->
                big = walk(app, scenario, r, labels = false, shots = "s8-a11y-$name-font-1.3")
            }
            val failures = r1.failures + r2.failures + compare("font scale 1.3", base, big)
            assertTrue(failures.joinToString("\n"), failures.isEmpty())
        } finally {
            shell(ui, "settings put system font_scale ${if (previous == "null") "1.0" else previous}")
        }
    }

    private fun shell(ui: UiAutomation, cmd: String): String =
        ui.executeShellCommand(cmd).let { pfd -> android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() } }

    private fun compare(what: String, base: Map<String, Float>, big: Map<String, Float>): List<String> {
        val lines = StringBuilder("element\tdefault px\t$what px\n")
        val failures = mutableListOf<String>()
        for ((tag, h) in base) {
            val g = big[tag] ?: -1f
            lines.append("$tag\t$h\t$g\n")
            if (h <= 0f || g <= h) failures += "$what: text of $tag is not taller ($h -> $g)"
        }
        TestOutput.write("s8-a11y-$name-heights-${what.replace(' ', '-')}.txt", lines.toString() + failures.joinToString("\n"))
        return failures
    }

    // ---- VAL-A11Y-005: contrast over the map ----

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(AColor.red(c)) + 0.7152 * ch(AColor.green(c)) + 0.0722 * ch(AColor.blue(c))
    }

    private fun ratio(a: Int, b: Int): Double {
        val la = lum(a)
        val lb = lum(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun pixels(bm: Bitmap, r: Rect): IntArray {
        val l = r.left.toInt().coerceIn(0, bm.width - 1)
        val t = r.top.toInt().coerceIn(0, bm.height - 1)
        val w = (r.right.toInt().coerceIn(0, bm.width) - l).coerceAtLeast(1)
        val h = (r.bottom.toInt().coerceIn(0, bm.height) - t).coerceAtLeast(1)
        val out = IntArray(w * h)
        bm.getPixels(out, 0, w, l, t, w, h)
        return out
    }

    /** The most frequent colour (4 bits per channel buckets, averaged). */
    private fun mode(px: IntArray): Int {
        val buckets = HashMap<Int, MutableList<Int>>()
        for (p in px) buckets.getOrPut(((AColor.red(p) shr 4) shl 8) or ((AColor.green(p) shr 4) shl 4) or (AColor.blue(p) shr 4)) { mutableListOf() } += p
        val top = buckets.values.maxBy { it.size }
        return AColor.rgb(top.sumOf { AColor.red(it) } / top.size, top.sumOf { AColor.green(it) } / top.size, top.sumOf { AColor.blue(it) } / top.size)
    }

    /** Colour buckets (4 bits per channel) with their averaged colour and pixel count. */
    private fun buckets(px: IntArray): List<Pair<Int, Int>> {
        val b = HashMap<Int, MutableList<Int>>()
        for (p in px) b.getOrPut(((AColor.red(p) shr 4) shl 8) or ((AColor.green(p) shr 4) shl 4) or (AColor.blue(p) shr 4)) { mutableListOf() } += p
        return b.values.map { l -> AColor.rgb(l.sumOf { AColor.red(it) } / l.size, l.sumOf { AColor.green(it) } / l.size, l.sumOf { AColor.blue(it) } / l.size) to l.size }
    }

    /**
     * Foreground vs background in [r]: the background is the most frequent colour, the foreground the
     * colour of highest contrast that covers enough pixels to be a glyph or stroke core, not an
     * anti-aliased fringe.
     */
    private fun fgRatio(bm: Bitmap, r: Rect): Triple<Double, Int, Int> {
        val px = pixels(bm, r)
        val bg = mode(px)
        val minCount = maxOf(4, px.size / 300)
        val fg = buckets(px).filter { it.second >= minCount }.maxByOrNull { ratio(it.first, bg) }?.first ?: bg
        return Triple(ratio(fg, bg), fg, bg)
    }

    /**
     * The button edge: the fill or the outline stroke (the colour of highest contrast in the outer
     * 6 px band) against the brightest map just outside, whichever separates the button better.
     */
    private fun edgeRatio(bm: Bitmap, r: Rect): Triple<Double, Int, Int> {
        val outside = listOf(
            Rect(r.left - 14f, r.top, r.left - 4f, r.bottom), Rect(r.right + 4f, r.top, r.right + 14f, r.bottom),
            Rect(r.left, r.top - 14f, r.right, r.top - 4f), Rect(r.left, r.bottom + 4f, r.right, r.bottom + 14f),
        ).filter { it.left >= 0f && it.top >= 0f && it.right <= bm.width && it.bottom <= bm.height }
        val inner = mode(pixels(bm, Rect(r.left + 8f, r.top + r.height * 0.3f, r.left + 16f, r.bottom - r.height * 0.3f)))
        val map = outside.map { mode(pixels(bm, it)) }.maxByOrNull { lum(it) } ?: return Triple(99.0, inner, inner)
        val band = listOf(
            Rect(r.left, r.top + r.height * 0.3f, r.left + 6f, r.bottom - r.height * 0.3f),
            Rect(r.right - 6f, r.top + r.height * 0.3f, r.right, r.bottom - r.height * 0.3f),
        ).flatMap { buckets(pixels(bm, it)).filter { b -> b.second >= 8 } }.map { it.first }
        val best = (band + inner).maxBy { ratio(it, map) }
        return Triple(ratio(best, map), best, map)
    }

    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)

    private data class Sample(val what: String, val kind: String, val ratio: Double, val fg: Int, val bg: Int, val where: String)

    /** Height of the scroll cue's fade in window pixels. */
    private val cueBand get() = ScrollCueHeight.value * rule.density.density

    /**
     * The nearest scrolling column around [n] (the one carrying [ScrollCueKey]) when its scroll cue
     * shows, that is more content lies below, and [b] reaches into its bottom fade band.
     */
    private fun cueOver(n: SemanticsNode, b: Rect): SemanticsNode? =
        ancestors(n).firstOrNull { it.config.getOrNull(ScrollCueKey) != null }
            ?.takeIf { it.config.getOrNull(ScrollCueKey) == true && b.bottom > it.boundsInWindow.bottom - cueBand }

    private fun node(id: Int): SemanticsNode? = all(merged = false).firstOrNull { it.id == id }

    /** Scrolls the column [id] by [dy] window pixels and returns how far it moved. */
    private fun scrollBy(id: Int, dy: Float): Float {
        fun at() = node(id)?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.value() ?: 0f
        val from = at()
        rule.onNode(SemanticsMatcher("node $id") { it.id == id }, useUnmergedTree = true).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, dy) }
        rule.waitForIdle()
        return at() - from
    }

    private var cueShots = 0

    /** A text or icon left out of a screenshot because it sat in the fade of an active scroll cue. */
    private class UnderCue(val id: Int, val column: Int, val what: String, val kind: String)

    /**
     * Scrolls [h]'s column until [h] stands just above the fade band, measures it there, and
     * scrolls back. A node that cannot be brought clear of an active cue scores 0.
     */
    private fun reveal(h: UnderCue, where: String): Sample {
        val n = node(h.id)
        val column = node(h.column)
        if (n == null || column == null) return Sample(h.what, h.kind, 0.0, 0, 0, "$where: gone before it could be scrolled clear of the scroll cue")
        // The node's own bottom, not its bounds clipped at the column edge (a node up to 10% cut is sampled).
        fun bottom(x: SemanticsNode) = x.positionInWindow.y + x.size.height
        val moved = scrollBy(h.column, bottom(n) - (column.boundsInWindow.bottom - cueBand) + 2f * rule.density.density)
        try {
            val bm = TestOutput.capture("s8-a11y-$name-contrast-cue-${cueShots++}")
            val m = node(h.id)
            val b = m?.boundsInWindow
            if (m == null || b == null || b.width < m.size.width * 0.9f || b.height < m.size.height * 0.9f || cueOver(m, Rect(b.left, b.top, b.right, bottom(m))) != null) {
                return Sample(h.what, h.kind, 0.0, 0, 0, "$where: still under the scroll cue or cut after scrolling ${"%.0f".format(moved)} px")
            }
            val (rt, fg, bg) = fgRatio(bm, b)
            return Sample(h.what, h.kind, rt, fg, bg, "$where, scrolled ${"%.0f".format(moved)} px clear of the scroll cue")
        } finally {
            scrollBy(h.column, -moved)
        }
    }

    /**
     * Scrolls [column] to its end: there its scroll cue must be gone and its last line is sampled
     * like the rest of the screen. Then scrolls back.
     */
    private fun atEnd(state: String, column: Int, where: String, within: String?): List<Sample> {
        val moved = scrollBy(column, 1e6f)
        try {
            val bm = TestOutput.capture("s8-a11y-$name-contrast-$state-end-${cueShots++}")
            val c = node(column) ?: return listOf(Sample("scroll column $column", "text", 0.0, 0, 0, "$where: gone at the end of the list"))
            val out = sample(state, "$where, end of the list", bm, within, endOf = column).toMutableList()
            if (c.config.getOrNull(ScrollCueKey) == true) out += Sample("${c.tag.ifEmpty { "column $column" }} scroll cue", "text", 0.0, 0, 0, "$where: the scroll cue still shows at the end of the list")
            // At its end the list shows the end of its last text: nothing is left below the edge.
            // (A text taller than the sheet, such as a licence, cannot be whole on screen at all.)
            fun texts(n: SemanticsNode): List<SemanticsNode> = (if (layoutOf(n) != null) listOf(n) else emptyList()) + n.children.flatMap(::texts)
            val last = texts(c).maxByOrNull { it.positionInWindow.y + it.size.height }
            if (last != null && last.positionInWindow.y + last.size.height > c.boundsInWindow.bottom + 1f) {
                out += Sample("${c.tag.ifEmpty { "column $column" }} last line", "text", 0.0, 0, 0, "$where: the last line is cut at the end of the list")
            }
            return out
        } finally {
            scrollBy(column, -moved)
        }
    }

    /**
     * Samples every overlay text, icon button and glass edge on screen now. A text or icon in the
     * fade band of an active scroll cue (more content below) is faded on purpose, like a row cut
     * by the edge: it is not measured there. Instead it is scrolled just clear of the band and
     * measured, and each column with an active cue is scrolled to its end, where the cue must be
     * gone and its last line is measured. [endOf]: the screen is that column scrolled to its end.
     */
    private fun sample(state: String, where: String, bm: Bitmap, within: String? = null, before: Map<Int, Rect> = emptyMap(), endOf: Int? = null): List<Sample> {
        val out = mutableListOf<Sample>()
        val hidden = mutableListOf<UnderCue>()
        val unmerged = all(merged = false)
        for (n in unmerged) {
            if (isMapContent(n) || ancestors(n).any(::isMapContent)) continue
            // Under a modal overlay the rest of the screen is dimmed on purpose: sample the overlay only.
            if (within != null && n.tag != within && ancestors(n).none { it.tag == within }) continue
            // An arc hidden with its unit off screen keeps unplaced chips in the tree.
            if (!n.layoutInfo.isPlaced) continue
            val b = n.boundsInWindow
            if (b.width < 4f || b.height < 4f) continue
            // Skip nodes scrolled or clipped partly out of sight, off the screenshot, or still moving.
            if (b.width < n.size.width * 0.9f || b.height < n.size.height * 0.9f) continue
            if (b.left < 0f || b.top < 0f || b.right > bm.width || b.bottom > bm.height) continue
            if (before[n.id]?.let { (it.topLeft - b.topLeft).getDistance() > 2f } == true) continue
            val owner = (sequenceOf(n) + ancestors(n)).map { it.tag }.firstOrNull { it.isNotEmpty() }.orEmpty()
            if (owner.isEmpty() || owner == "screen:game" || owner == "screen:tutorial") continue
            val layout = layoutOf(n)
            val faded = cueOver(n, b)
            if (layout != null) {
                val what = "$owner '${layout.layoutInput.text.text.take(24)}'"
                if (faded != null) {
                    hidden += UnderCue(n.id, faded.id, what, "text")
                } else {
                    val (rt, fg, bg) = fgRatio(bm, b)
                    out += Sample(what, "text", rt, fg, bg, where)
                }
            } else if (n.config.getOrNull(SemanticsActions.OnClick) != null && n.config.getOrNull(SemanticsProperties.Text) == null) {
                if (faded != null) {
                    hidden += UnderCue(n.id, faded.id, "$owner icon", "icon")
                } else {
                    val (rt, fg, bg) = fgRatio(bm, b)
                    out += Sample("$owner icon", "icon", rt, fg, bg, where)
                }
            }
            if (n.tag in BUTTON_EDGE_TAGS || n.tag.startsWith("order-type:")) {
                // A fan button is a 34 dp disc centred in the 48 dp tap area at the start of its row
                // (the fan is right of the unit): its edge is the disc's.
                val d = rule.density.density
                val edge = if (n.tag.startsWith("order-type:")) Rect(b.left + 7f * d, b.center.y - 17f * d, b.left + 41f * d, b.center.y + 17f * d) else b
                val (rt, fg, bg) = edgeRatio(bm, edge)
                out += Sample("${n.tag} button edge", "edge", rt, fg, bg, where)
            } else if (n.tag in PANEL_TAGS) {
                // Panels are not buttons: their edge is recorded, the limit applies to their content.
                val (rt, fg, bg) = edgeRatio(bm, b)
                out += Sample("${n.tag} panel edge", "info", rt, fg, bg, where)
            }
        }
        if (endOf == null) {
            for (h in hidden) out += reveal(h, where)
            val columns = unmerged.filter { it.config.getOrNull(ScrollCueKey) == true && it.layoutInfo.isPlaced }
                .filter { c -> within == null || c.tag == within || ancestors(c).any { it.tag == within } }
            for (c in columns) out += atEnd(state, c.id, where, within)
        } else {
            // At the end of its list no cue may hide a line: one that still does scores 0. A line
            // under another column's active cue is scrolled clear of it like on any screen.
            for (h in hidden) out += if (h.column == endOf) Sample(h.what, h.kind, 0.0, 0, 0, "$where: under a scroll cue at the end of the list") else reveal(h, where)
        }
        return out
    }

    @Test
    fun contrastOverTheMap() = run {
        val samples = mutableListOf<Pair<String, Sample>>()
        val r = withApp("s8-a11y-$name-contrast-log", TextSize.Normal) { app, scenario, _ ->
            val driver = OrderTestDriver(rule, scenario)
            val map = MapTestDriver(rule)
            fun overMap(state: String, within: String? = null, prepare: () -> Unit) {
                // The map at 2x, dragged over a 3x3 grid of steps. The drags clamp at the map bounds,
                // so several steps give the same frame: the 9 shots hold 1 to 4 distinct backdrops.
                map.zoomTo(2f)
                val (w, h) = map.viewportSize()
                var k = 0
                for (gy in listOf(-1, 0, 1)) for (gx in listOf(-1, 0, 1)) {
                    map.zoomTo(2f)
                    map.drag(Offset(-gx * w, -gy * h))
                    map.drag(Offset(-gx * w, -gy * h))
                    prepare()
                    rule.waitForIdle()
                    val before = all(merged = false).associate { it.id to it.boundsInWindow }
                    val shot = "s8-a11y-$name-contrast-$state-${k++}"
                    val bm = TestOutput.capture(shot)
                    sample(state, "pan($gx,$gy) zoom ${"%.2f".format(map.viewState().zoom)} $shot", bm, within, before).forEach { samples += state to it }
                }
            }
            driver.open("f-start")
            driver.enter("lvp", "Hold")
            overMap("hud") {}
            overMap("arc-prompt") {
                if (!has("prompt-pill")) {
                    driver.tapMap("unit:lon"); driver.click("order-type:Support")
                }
            }
            driver.openSheet()
            overMap("orders-sheet") { driver.openSheet() }
            driver.closeSheet()
            scenario.onActivity { do { } while (app.navigator.back()) }
            waitTag("btn:new-game")
            for ((open, state) in listOf("btn:new-game" to "newgame", "btn:settings" to "settings", "btn:saved-games" to "saves", "btn:authors" to "authors")) {
                if (state == "newgame") {
                    sample("home", "home backdrop", TestOutput.capture("s8-a11y-$name-contrast-home")).forEach { samples += "home" to it }
                }
                click(open)
                rule.waitForIdle()
                sample(state, "home backdrop", TestOutput.capture("s8-a11y-$name-contrast-$state")).forEach { samples += state to it }
                if (state == "newgame") {
                    click("variant:classical"); waitTag("power:England")
                    sample("newgame-power", "home backdrop", TestOutput.capture("s8-a11y-$name-contrast-newgame-power")).forEach { samples += "newgame-power" to it }
                    click("power:England"); waitTag("btn:start")
                    sample("newgame-level", "home backdrop", TestOutput.capture("s8-a11y-$name-contrast-newgame-level")).forEach { samples += "newgame-level" to it }
                }
                scenario.onActivity { do { } while (app.navigator.back()) }
                rule.waitForIdle()
            }
            click("btn:tutorial")
            waitTag("tutorial:step-1")
            rule.waitUntil(20_000) { app.tutorial.game.orders.value.entry != null }
            map.waitReady()
            click("tutorial:next")
            waitTag("tutorial:step-2")
            overMap("coach", within = "coach-mark") {}
            scenario.onActivity { do { } while (app.navigator.back()) }
            waitTag("btn:new-game")
            // btn:skip-anim exists only while a resolved turn plays: freeze the turn animation at
            // its start (the product clock, not the test clock) and move the map under the pill.
            app.settings.setAnimation(true)
            driver.open("f-start")
            driver.ready()
            rule.waitUntil(60_000) { has("btn:skip-anim") }
            app.game.manualAnimTime = 0
            try {
                overMap("turn-animation") { assertTrue("btn:skip-anim gone during the frozen animation", has("btn:skip-anim")) }
            } finally {
                app.game.manualAnimTime = null
            }
            // The real clock ran on while the map moved: the animation may have ended already.
            if (has("btn:skip-anim")) click("btn:skip-anim")
            rule.waitUntil(60_000) { !has("btn:skip-anim") && app.game.playback.value == null }
            rule.waitUntil(60_000) { !app.game.orders.value.busy }
            driver.nextIfResults()
            scenario.onActivity { do { } while (app.navigator.back()) }
            waitTag("btn:new-game")
            app.settings.setAnimation(false)
            driver.open("f-solo")
            driver.tapMap("unit:ukr"); driver.click("order-type:Move"); driver.click("target:rum")
            driver.ready()
            rule.waitUntil(60_000) { app.game.results.value != null }
            driver.nextIfResults()
            rule.waitUntil(60_000) { has("game-over") }
            overMap("game-over") {}
        }
        // Per element: the worst sample over all map positions, with its limit.
        val worst = samples.groupBy { (state, s) -> "$state\t${s.what}\t${s.kind}" }.mapValues { (_, v) -> v.minBy { it.second.ratio } }
        val table = StringBuilder("state\telement\tkind\tworst ratio\tlimit\tfg\tbg\tmap position\n")
        val failures = r.failures.toMutableList()
        for (kind in listOf("text", "edge")) {
            if (worst.keys.none { it.startsWith("turn-animation\tbtn:skip-anim") && it.endsWith("\t$kind") }) failures += "btn:skip-anim $kind not sampled during the turn animation"
        }
        for ((key, v) in worst.toSortedMap()) {
            val s = v.second
            val limit = when (s.kind) { "text" -> 4.5; "info" -> 0.0; else -> 3.0 }
            table.append("$key\t${"%.2f".format(s.ratio)}\t${if (limit > 0) limit else "-"}\t${hex(s.fg)}\t${hex(s.bg)}\t${s.where}\n")
            if (s.ratio < limit) failures += "$key ${"%.2f".format(s.ratio)} < $limit (${hex(s.fg)} on ${hex(s.bg)}, ${s.where})"
        }
        // One glass mode exists: no backdrop blur ships (AppTheme.kt, Glass), so the shipped glass
        // is the solid fallback of VAL-UI-022 and this table covers both modes.
        table.insert(0, "glass: solid translucent (Glass.Fill), shipped = forced solid fallback; blur not built\n")
        TestOutput.write("s8-a11y-$name-contrast.txt", table.toString() + "\nbelow the limit (${failures.size}):\n" + failures.joinToString("\n"))
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** VAL-A11Y-006: colour-blind patterns with the HUD, at the opening view and at 1.0x; and with the mode off. */
    @Test
    fun colourBlindPatternsWithTheHud() {
        withApp("s8-a11y-$name-patterns", TextSize.Normal) { app, scenario, r ->
            for (on in listOf(true, false)) {
                app.settings.setColorBlind(on)
                scenario.onActivity { app.startGame(io.github.ray.greatpowers.orders.F_START) }
                rule.waitUntil(20_000) { app.game.orders.value.entry != null }
                val map = MapTestDriver(rule)
                map.waitReady()
                TestOutput.screenshot("s8-a11y-$name-patterns-${if (on) "on" else "off"}-open-view")
                map.fitWhole()
                map.waitReady()
                r.log.append("colour-blind $on: zoom ${map.viewState().zoom}\n")
                TestOutput.screenshot("s8-a11y-$name-patterns-${if (on) "on" else "off"}-fit")
                scenario.onActivity { do { } while (app.navigator.back()) }
                waitTag("btn:new-game")
            }
        }
    }

    private companion object {
        const val TAG = "S8AccessibilityTest"
        val MAP_PREFIXES = listOf("province:", "unit:", "unit-dislodged:")
        // The menu button and the orders button sit inside frame panels (the top row, the unit
        // column): their edge is the panel's.
        val BUTTON_EDGE_TAGS = setOf("btn:ready", "btn:skip-anim")
        val PANEL_TAGS = setOf("top-bar", "btn:menu", "unit-column", "phase-pill", "prompt-pill", "coach-mark", "game-over", "sheet:orders")
    }
}
