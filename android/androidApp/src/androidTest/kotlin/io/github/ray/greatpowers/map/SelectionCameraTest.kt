package io.github.ray.greatpowers.map

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.orders.F_START
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.SelectionFraming
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.orders.Step
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.ORDERS_HANDLE_TAG
import io.github.ray.greatpowers.shared.ui.ORDER_ARC_TAG
import io.github.ray.greatpowers.shared.ui.SELECTION_CAMERA_MS
import io.github.ray.greatpowers.shared.ui.SelectionCameraLog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * The selection camera on the real app with the real core (VAL-UI-030 to VAL-UI-034,
 * architecture §13 "Selection camera"). Each test writes a report (`selection-camera-*.txt`) with
 * the transforms, the framing sets and the limit that set the zoom, and screenshots, to the
 * additional test output dir. Transforms are the settled ones the map publishes, read after the
 * camera has stopped (the Compose test clock waits for it); frame-level checks use the camera's
 * frame trace ([SelectionCameraLog.trace]) or a manual test clock.
 */
@RunWith(AndroidJUnit4::class)
class SelectionCameraTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: GreatPowersApplication
        get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication

    private val density get() = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

    /**
     * Framed targets whose 48 dp anchor square the order arc's chips cover, with the area of the
     * province left clear of the chips and the HUD. Reported only: the camera keeps the arc's room
     * beside the unit, but the arc's own layout decides where its chips go.
     */
    private val chipCovered = mutableListOf<String>()

    private val models = HashMap<String, MapModel>()
    private fun model(variant: String = "classical") = models.getOrPut(variant) { runBlocking { MapAssets.load(variant) } }

    private class Report(val log: StringBuilder = StringBuilder(), val failures: MutableList<String> = mutableListOf()) {
        fun check(ok: Boolean, msg: String) { if (!ok) failures += msg }
    }

    private fun run(evidence: String, block: OrderTestDriver.(ActivityScenario<MainActivity>, Report) -> Unit) {
        val r = Report(StringBuilder("density $density, camera ${SELECTION_CAMERA_MS} ms\n"))
        try {
            launchMain().use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                try {
                    d.block(scenario, r)
                } finally {
                    SelectionCameraLog.trace = null
                    scenario.onActivity { do { } while (app.navigator.back()) }
                }
            }
        } finally {
            TestOutput.write(
                "$evidence.txt",
                r.log.toString() + "\ncovered by the arc chips before a type is chosen (${chipCovered.size}):\n" + chipCovered.joinToString("\n") +
                    "\n\nfailures (${r.failures.size}):\n" + r.failures.joinToString("\n"),
            )
            Log.i(TAG, r.log.toString())
        }
        assertTrue(r.failures.joinToString("\n"), r.failures.isEmpty())
    }

    private val map get() = MapTestDriver(rule)

    /** Starts [config] (or loads scenario [save]) at the farthest zoom ([fit]) or at the default view. */
    private fun OrderTestDriver.start(scenario: ActivityScenario<MainActivity>, config: NewGameConfig? = F_START, save: String? = null, fit: Boolean = true) {
        scenario.onActivity { _ ->
            game.pickGuardMs = 0
            if (save != null) app.loadGame(io.github.ray.greatpowers.orders.scenarioSave(save)) else app.startGame(config!!)
        }
        rule.waitUntil(30_000) {
            val ready = game.state.value as? GameUiState.Ready
            ready != null && game.orders.value.entry != null && (save != null || ready.game.human == config!!.human)
        }
        map.waitReady(fitWhole = fit)
    }

    private fun safeRect(scenario: ActivityScenario<MainActivity>): Rect {
        var safe = Rect.Zero
        scenario.onActivity { a -> safe = io.github.ray.greatpowers.overlaySafeComposeRect(a) }
        return safe
    }

    private fun boundsOf(tag: String): Rect? =
        rule.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

    private fun chips(): List<Rect> =
        rule.onAllNodes(SemanticsMatcher("arc chip") { n -> n.config.getOrNull(SemanticsProperties.TestTag)?.let { t -> ARC_PREFIXES.any { t.startsWith(it) } } == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.boundsInRoot }

    private fun targets(): List<String> =
        rule.onAllNodes(SemanticsMatcher("target") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("target:") == true }, useUnmergedTree = true)
            .fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag].removePrefix("target:").substringBefore('/') }.distinct()

    private fun MapViewState.str() = "%.3fx (%.1f, %.1f)".format(zoom, offsetX, offsetY)

    private fun same(a: MapViewState, b: MapViewState, px: Float = 2f) =
        abs(a.zoom - b.zoom) <= 0.01f * b.zoom && abs(a.offsetX - b.offsetX) <= px && abs(a.offsetY - b.offsetY) <= px

    private fun Rect.str() = "(%.0f,%.0f)-(%.0f,%.0f)".format(left, top, right, bottom)

    /**
     * VAL-UI-030 for the framing set [ids] of [src] (source first) after a selection from
     * [before], against the rule of [SelectionFraming]: (1) the zoom stays within fit-screen (1.0×,
     * the camera's floor also on the game map's table) and the larger of the auto cap and the zoom before, and never drops below [userZoom] (the player's
     * own zoom); (2) when the camera moved, the unit is at the centre of its home (the free area
     * less the arc's room), except at a pan bound or when shifting keeps more of the set in view;
     * (3) at the wanted zoom with no pan bound in the way, the
     * province and a 48 dp square around each target anchor lie in the free area, clear of the
     * HUD; (4) the arc is open. Each province's visible area is logged. Returns the view.
     */
    private fun checkFraming(
        scenario: ActivityScenario<MainActivity>,
        r: Report,
        case: String,
        src: String,
        ids: List<String>,
        before: MapViewState,
        variant: String = "classical",
        userZoom: Float = MapTestDriver.FAR_ZOOM,
        anchor: Offset? = null,
    ): MapViewState {
        val m = model(variant)
        val v = map.viewState()
        val origin = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot.topLeft
        val s = v.fitScale * v.zoom
        val safe = safeRect(scenario)
        val dp = density
        val (w, h) = map.viewportSize()
        val boxes = ids.associateWith { m.provincePaths.getValue(it).getBounds() }
        fun view(b: Rect) = Rect(origin.x + v.offsetX + b.left * s, origin.y + v.offsetY + b.top * s, origin.x + v.offsetX + b.right * s, origin.y + v.offsetY + b.bottom * s)
        val plan = SelectionCameraLog.last
        val free = plan?.free?.translate(origin)
        val home = plan?.home?.translate(origin)
        val moved = !same(before, v, 1f)
        r.log.append("$case: set $ids from ${before.str()} -> ${v.str()} (%s); plan zSide %.2f zFit %.2f zWant %.2f limit %s; free %s safe %s\n"
            .format(if (moved) "moved" else "still", plan?.zSide ?: Float.NaN, plan?.zFit ?: Float.NaN, plan?.zWant ?: Float.NaN, plan?.limit ?: "?", free?.str(), safe.str()))
        r.check(SelectionCameraLog.lastSource == src, "$case: the camera framed ${SelectionCameraLog.lastSource}, not $src")
        if (plan == null || free == null || home == null) {
            r.check(false, "$case: no plan")
            return v
        }
        r.check(free.left >= safe.left - 1f && free.top >= safe.top - 1f && free.right <= safe.right + 1f && free.bottom <= safe.bottom + 1f, "$case: free ${free.str()} outside safe ${safe.str()}")
        // (1)
        r.check(v.zoom in MapViewport.MIN_ZOOM - 0.001f..max(before.zoom, SelectionFraming.AUTO_MAX_ZOOM) * 1.01f, "$case: zoom %.3f outside fit-screen..max(before %.3f, auto cap)".format(v.zoom, before.zoom))
        r.check(v.zoom >= userZoom * 0.99f, "$case: zoom %.3f below the player's %.3f".format(v.zoom, userZoom))
        // (2)
        val a = anchor ?: m.unitAnchor(src)
        val u = a?.let { v.mapToView(it.x, it.y) + origin }
        val cw = m.width * s
        val ch = m.height * s
        val boundX = cw < w || v.offsetX >= -1f || v.offsetX <= w - cw + 1f
        val boundY = ch < h || v.offsetY >= -1f || v.offsetY <= h - ch + 1f
        val half = 24f * dp
        val points = ids.drop(1).associateWith { id ->
            (m.unitAnchor(id) ?: boxes.getValue(id).center).let { v.mapToView(it.x, it.y) + origin }
        }
        val source = view(boxes.getValue(src))
        r.log.append("  unit at %s, home %s (centre %s), pan bound x %s y %s\n".format(u, home.str(), home.center, boundX, boundY))
        if (moved && u != null) {
            // Compare how far the source and target squares extend beyond each edge with and
            // without the shift. Edinburgh is below centre so the Norwegian Sea stays tappable.
            fun improves(lo: Float, hi: Float, freeLo: Float, freeHi: Float, toCentre: Float): Boolean {
                fun cut(delta: Float) = max(0f, freeLo - lo - delta) + max(0f, hi + delta - freeHi)
                return free.contains(u) && cut(0f) < cut(toCentre)
            }
            val left = min(source.left, points.values.minOfOrNull { it.x - half } ?: source.left)
            val right = max(source.right, points.values.maxOfOrNull { it.x + half } ?: source.right)
            val top = min(source.top, points.values.minOfOrNull { it.y - half } ?: source.top)
            val bottom = max(source.bottom, points.values.maxOfOrNull { it.y + half } ?: source.bottom)
            val dx = home.center.x - u.x
            val dy = home.center.y - u.y
            r.check(boundX || abs(dx) <= 8f * dp || improves(left, right, free.left, free.right, dx),
                "$case: unit x %.0f, home centre %.0f without improving framing".format(u.x, home.center.x))
            r.check(boundY || abs(dy) <= 8f * dp || improves(top, bottom, free.top, free.bottom, dy),
                "$case: unit y %.0f, home centre %.0f without improving framing".format(u.y, home.center.y))
        }
        // (3)
        val hud = HUD.mapNotNull { t -> boundsOf(t)?.let { t to it } }
        val atWant = abs(v.zoom - plan.zWant) <= 0.01f * plan.zWant
        for ((id, p) in points) {
            val sq = Rect(p.x - half, p.y - half, p.x + half, p.y + half)
            val inFree = sq.left >= free.left - 2f && sq.top >= free.top - 2f && sq.right <= free.right + 2f && sq.bottom <= free.bottom + 2f
            val underHud = hud.filter { it.second.overlaps(sq) }.map { it.first }
            val underChips = chips().any { it.overlaps(sq) }
            r.log.append("  $id anchor (%.0f,%.0f) %s%s%s\n".format(p.x, p.y, if (inFree) "in the free area" else "outside the free area", if (underHud.isEmpty()) "" else ", under $underHud", if (underChips) ", under arc chips" else ""))
            if (atWant && !boundX && !boundY) {
                r.check(inFree, "$case: $id anchor square outside the free area")
                r.check(underHud.isEmpty(), "$case: $id anchor square under $underHud")
            }
            if (underChips) {
                // Reported only: the camera keeps no room for the arc (the HUD rework replaces it).
                val (clear, full) = clearArea(m, v, origin, id, boxes.getValue(id), hud.map { it.second } + chips())
                chipCovered += "$case: $id anchor square under the arc chips, %.0f of %.0f dp² clear".format(clear, full)
            }
        }
        if (atWant && !boundX && !boundY) {
            r.check(source.left >= free.left - 2f && source.top >= free.top - 2f && source.right <= free.right + 2f && source.bottom <= free.bottom + 2f, "$case: $src ${source.str()} outside the free area ${free.str()}")
        }
        // (4)
        // The fan shows its type buttons while a type is chosen; a pick of a unit or a province
        // has no fan buttons (its targets are the dots on the map).
        val choosing = app.game.orders.value.step is Step.ChooseType
        val arcs = rule.onAllNodesWithTag(ORDER_ARC_TAG, useUnmergedTree = true).fetchSemanticsNodes().size
        r.check(if (choosing) arcs == 1 else arcs <= 1, "$case: order-arc open $arcs times, choosing a type $choosing")
        return v
    }

    /** The area (dp²) of province [id] on screen and clear of [covers], and its whole area, sampled every 4 dp. */
    private fun clearArea(m: MapModel, v: MapViewState, origin: Offset, id: String, box: Rect, covers: List<Rect>): Pair<Float, Float> {
        val s = v.fitScale * v.zoom
        val vb = Rect(origin.x + v.offsetX + box.left * s, origin.y + v.offsetY + box.top * s, origin.x + v.offsetX + box.right * s, origin.y + v.offsetY + box.bottom * s)
        val root = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
        val step = 4f * density
        var all = 0
        var clear = 0
        var y = vb.top + step / 2
        while (y < vb.bottom) {
            var x = vb.left + step / 2
            while (x < vb.right) {
                val p = Offset(x, y)
                if (m.provinceAt(v.viewToMap(p - origin)) == id) {
                    all++
                    if (root.contains(p) && covers.none { it.contains(p) }) clear++
                }
                x += step
            }
            y += step
        }
        return clear * 16f to all * 16f
    }

    private fun OrderTestDriver.select(tag: String) {
        tapMap(tag)
        rule.waitForIdle()
    }

    private val lonSet = listOf("lon", "eng", "nth", "wal", "yor")

    /**
     * VAL-UI-030 (a)–(f) and VAL-UI-031 (e) against [checkFraming]. Targets whose anchor square
     * the arc chips cover are reported, not failed.
     */
    @Test
    fun selectionFramesTheUnitAndItsTargets() = run("selection-camera-framing") { scenario, r ->
        val cases = listOf(
            Triple("a England lon", F_START, "lon" to lonSet),
            Triple("b Italy ven", NewGameConfig(variant = "classical", seed = 1, human = "Italy", botLevel = "random"), "ven" to listOf("ven", "pie", "tyr", "tri", "apu", "rom", "tus")),
            Triple("c France par", NewGameConfig(variant = "classical", seed = 1, human = "France", botLevel = "random"), "par" to listOf("par", "bur", "pic", "bre", "gas")),
        )
        for (fit in listOf(true, false)) for ((label, config, set) in cases) {
            val case = if (fit) label else "f $label from the default view"
            start(scenario, config, fit = fit)
            val before = map.viewState()
            select("unit:${set.first}")
            // Before a type is chosen every Move target keeps a place to tap (architecture §13).
            // No pinch yet: the player's zoom is the farthest (the default view's cover-width is the app's).
            val after = checkFraming(scenario, r, case, set.first, set.second, before)
            if (fit) r.check(after.zoom >= before.zoom * 0.99f, "$case: zoom out ${before.str()} -> ${after.str()}")
            TestOutput.screenshot("selection-camera-${case.substringBefore(' ')}-${set.first}${if (fit) "" else "-default"}")
            click("btn:cancel-order")
        }
        // (d) the dislodged hol in F-RETREAT.
        start(scenario, null, save = "f-retreat")
        var before = map.viewState()
        select("unit-dislodged:hol")
        checkFraming(scenario, r, "d F-RETREAT hol", "hol", listOf("hol", "bel", "kie"), before)
        TestOutput.screenshot("selection-camera-d-hol")
        click("btn:cancel-order")
        // (e) the home centre war in F-BUILD: the centre alone.
        start(scenario, null, save = "f-build")
        before = map.viewState()
        select("province:war")
        checkFraming(scenario, r, "e F-BUILD war", "war", listOf("war"), before, anchor = model().scAnchors()["war"])
        TestOutput.screenshot("selection-camera-e-war")
    }

    /**
     * VAL-UI-031 (a)–(e): never below the player's zoom, no move after an order, a cancel or a
     * close, no move when in view.
     */
    @Test
    fun theCameraZoomsInOnlyAndStaysAfterTheOrder() = run("selection-camera-zoom-in-only") { scenario, r ->
        val lon = model().unitAnchor("lon")!!
        // (before, after, the player's zoom)
        val zooms = mutableListOf<Triple<MapViewState, MapViewState, Float>>()
        // (a) 4.0x around London, pinched by the player.
        start(scenario)
        map.zoomTo(4f)
        var user = map.viewState().zoom
        map.centerOn(lon)
        map.waitReady()
        var before = map.viewState()
        select("unit:lon")
        var after = map.viewState()
        zooms += Triple(before, after, user)
        r.log.append("a 4x: ${before.str()} -> ${after.str()} (plan ${SelectionCameraLog.last})\n")
        r.check(abs(after.zoom - 4f) <= 0.04f, "a: zoom ${after.zoom} after a selection at 4x")
        // Selecting again with the framed view: no move.
        click("btn:cancel-order")
        before = map.viewState()
        select("unit:lon")
        after = map.viewState()
        zooms += Triple(before, after, user)
        r.log.append("a again: ${before.str()} -> ${after.str()}\n")
        r.check(same(before, after), "a: the camera moved again at 4x: ${before.str()} -> ${after.str()}")
        click("btn:cancel-order")

        // (b) at the framing zoom of lon from fit, panned so that a framed province is off screen.
        map.fitWhole()
        user = MapTestDriver.FAR_ZOOM
        select("unit:lon")
        val framed = map.viewState()
        click("btn:cancel-order")
        val (w, h) = map.viewportSize()
        // At this zoom the map is about as wide as the view: only a vertical pan is possible.
        map.drag(Offset(0f, -h * 0.28f))
        before = map.viewState()
        val s = before.fitScale * before.zoom
        val off = lonSet.filter { id ->
            val b = model().provincePaths.getValue(id).getBounds()
            before.offsetX + b.right * s > w || before.offsetY + b.bottom * s > h || before.offsetX + b.left * s < 0 || before.offsetY + b.top * s < 0
        }
        val lonAt = before.mapToView(lon.x, lon.y)
        r.log.append("b: framed at ${framed.str()}, panned to ${before.str()}, lon at (%.0f,%.0f), cut provinces $off\n".format(lonAt.x, lonAt.y))
        r.check(off.isNotEmpty() && lonAt.x in 0f..w && lonAt.y in 0f..h, "b: the pan did not cut the set with lon on screen")
        select("unit:lon")
        after = map.viewState()
        zooms += Triple(before, after, user)
        r.check(abs(after.zoom - before.zoom) <= 0.01f * before.zoom, "b: zoom ${before.str()} -> ${after.str()}")
        checkFraming(scenario, r, "b pan only", "lon", lonSet, before)

        // (c) no move after an order, a cancel (tap on empty map) or a close (system back).
        fun still(label: String, act: () -> Unit) {
            val v0 = map.viewState()
            act()
            Thread.sleep(1_000)
            rule.waitForIdle()
            val v1 = map.viewState()
            r.log.append("c $label: ${v0.str()} -> ${v1.str()}\n")
            r.check(same(v0, v1), "c $label: the camera moved ${v0.str()} -> ${v1.str()}")
        }
        still("order lon Move nth") { click("order-type:Move"); click("target:nth") }
        r.check(game.orders.value.orders["lon"] == listOf("lon", "Move", "nth"), "c: no lon Move nth: ${game.orders.value.orders}")
        select("unit:lon")
        still("cancel on empty map") {
            // A sea with no unit and no target closes the arc.
            val v = map.viewState()
            val p = model().unitAnchor("nat")!!
            val at = v.mapToView(p.x, p.y)
            if (map.reachesMap(at)) rule.onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
            else rule.onNodeWithTag("province:nat").performSemanticsAction(SemanticsActions.OnClick)
            rule.waitForIdle()
        }
        r.check(rule.onAllNodesWithTag(ORDER_ARC_TAG, useUnmergedTree = true).fetchSemanticsNodes().isEmpty(), "c: the arc stays open after the empty-map tap")
        select("unit:lon")
        still("close with back") { click("btn:cancel-order") }

        // (d) edi: in view at a sufficient zoom, or moved by the VAL-UI-030 rule.
        before = map.viewState()
        select("unit:edi")
        after = map.viewState()
        zooms += Triple(before, after, user)
        val plan = SelectionCameraLog.last
        val branch = if (plan?.target == null) "in view at zWant %.2f: no move".format(plan?.zWant) else "moved by the VAL-UI-030 rule (zWant %.2f, %s)".format(plan.zWant, plan.limit)
        r.log.append("d edi: ${before.str()} -> ${after.str()}: $branch\n")
        if (plan?.target == null) r.check(same(before, after), "d: edi in view but the camera moved")
        else checkFraming(scenario, r, "d edi", "edi", listOf("edi", "cly", "nth", "nrg", "yor"), before)
        // A move goes through the Move button; the camera keeps the view it framed for the types.
        click("order-type:Move")
        Thread.sleep(1_000)
        rule.waitForIdle()
        val moving = map.viewState()
        r.log.append("d Move button: ${after.str()} -> ${moving.str()}\n")
        r.check(same(after, moving), "d: the Move button moved the camera ${after.str()} -> ${moving.str()}")
        val nrg = model().unitAnchor("nrg")!!
        val target = map.viewState().mapToView(nrg.x, nrg.y)
        r.check(map.reachesMap(target), "d: the HUD covers Edinburgh's Norwegian Sea target")
        rule.onNodeWithTag(MAP_TAG).performTouchInput { click(target) }
        rule.waitForIdle()
        r.check(game.orders.value.orders["edi"] == listOf("edi", "Move", "nrg"),
            "d: tapping Norwegian Sea did not enter Edinburgh Move: ${game.orders.value.orders}")

        // (e)
        for ((b, a, z) in zooms) r.check(a.zoom >= z * 0.99f, "e: zoom ${a.str()} below the player's %.2f (from ${b.str()})".format(z))
    }

    /**
     * The game map lies on a table (frame A2). For a unit at each edge of the map (England edi,
     * Russia stp, Italy nap, Turkey smy), selected from the farthest zoom (0.9×, table around the
     * map) and from the default view: the camera settles at fit-screen (1.0×) or closer, and no
     * frame of its move shows more table past any map edge than the start view did. The report
     * logs the plan, the settled zoom and the widest table strip of the start view, of every
     * frame of the move and of the end view.
     */
    @Test
    fun onTheTableTheCameraShowsNoTableOfItsOwn() = run("selection-camera-table") { scenario, r ->
        val cases = listOf("England" to "edi", "Russia" to "stp", "Italy" to "nap", "Turkey" to "smy")
        for (fit in listOf(true, false)) for ((power, unit) in cases) {
            val case = "$power $unit " + if (fit) "from 0.9x" else "from the default view"
            start(scenario, NewGameConfig(variant = "classical", seed = 1, human = power, botLevel = "random"), fit = fit)
            val (w, h) = map.viewportSize()
            val before = map.viewState()
            val trace = java.util.Collections.synchronizedList(mutableListOf<Pair<Long, MapViewState>>())
            SelectionCameraLog.trace = trace
            select("unit:$unit")
            SelectionCameraLog.trace = null
            val after = map.viewState()
            val plan = SelectionCameraLog.last
            val startSides = tableSides(before, w, h)
            // The most any frame of the move or the end view shows past a side beyond the start view's strip there.
            fun extra(v: MapViewState) = tableSides(v, w, h).zip(startSides).maxOf { (a, b) -> a - b }
            val start = startSides.max()
            val worst = synchronized(trace) { trace.maxOfOrNull { tableSides(it.second, w, h).max() } } ?: 0f
            val end = tableSides(after, w, h).max()
            val more = maxOf(synchronized(trace) { trace.maxOfOrNull { extra(it.second) } } ?: 0f, extra(after))
            r.log.append("$case: ${before.str()} -> ${after.str()}, ${trace.size} frames; plan zFit %.3f zWant %.3f limit %s slack %s; table strip start %.1f px, widest frame %.1f px, end %.1f px\n"
                .format(plan?.zFit ?: Float.NaN, plan?.zWant ?: Float.NaN, plan?.limit ?: "?", plan?.slack, start, worst, end))
            r.check(after.zoom >= MapViewport.MIN_ZOOM - 0.001f, "$case: the camera settled at %.3fx, below fit-screen".format(after.zoom))
            r.check(more <= 1f, "$case: the camera showed %.1f px more table on a side than the start view (widest %.1f px, end %.1f px, start %.1f px)".format(java.util.Locale.US, more, worst, end, start))
            TestOutput.screenshot("selection-camera-table-$unit-" + if (fit) "far" else "default")
            click("btn:cancel-order")
        }
    }

    /** The strips of table (view pixels) that [v] shows past the left, top, right and bottom edges of the classical map in a [w] × [h] view. */
    private fun tableSides(v: MapViewState, w: Float, h: Float): List<Float> {
        val m = model()
        val s = v.fitScale * v.zoom
        return listOf(max(0f, v.offsetX), max(0f, v.offsetY), max(0f, w - (v.offsetX + m.width * s)), max(0f, h - (v.offsetY + m.height * s)))
    }

    /** VAL-UI-032: support and convoy picks frame the new target set. */
    @Test
    fun supportAndConvoyPicksFrameTheNewTargets() = run("selection-camera-picks") { scenario, r ->
        fun pick(case: String, src: String, picked: List<String> = emptyList(), act: () -> Unit) {
            val before = map.viewState()
            act()
            rule.waitForIdle()
            val set = (listOf(src) + picked + targets()).distinct()
            // The player never pinched: the camera may undo its own zoom, never below fit-screen.
            val after = checkFraming(scenario, r, case, src, set, before)
            // Choosing a type or picking does not move the map while the new set is already in view.
            val free = SelectionCameraLog.last?.free
            val m = model()
            val bs = before.fitScale * before.zoom
            val sb = m.provincePaths.getValue(src).getBounds().let { Rect(before.offsetX + it.left * bs, before.offsetY + it.top * bs, before.offsetX + it.right * bs, before.offsetY + it.bottom * bs) }
            val half = 24f * density
            val inView = free != null && sb.left >= free.left - 1f && sb.top >= free.top - 1f && sb.right <= free.right + 1f && sb.bottom <= free.bottom + 1f &&
                set.drop(1).all { id ->
                    val p = (m.unitAnchor(id) ?: m.provincePaths.getValue(id).getBounds().center).let { before.mapToView(it.x, it.y) }
                    p.x - half >= free.left - 1f && p.x + half <= free.right + 1f && p.y - half >= free.top - 1f && p.y + half <= free.bottom + 1f
                }
            r.log.append("  $case: the new set was %s before\n".format(if (inView) "in view" else "not in view"))
            if (inView) r.check(same(before, after), "$case: the map moved ${before.str()} -> ${after.str()} with the new set in view")
            TestOutput.screenshot("selection-camera-${case.replace(' ', '-')}")
        }
        start(scenario)
        select("unit:edi")
        pick("a edi Support", "edi") { click("order-type:Support") }
        pick("a edi Support lon", "edi", listOf("lon")) { click("target:lon") }
        click("btn:cancel-order")
        start(scenario, null, save = "f-convoy")
        select("unit:nth")
        pick("b nth Convoy", "nth") { click("order-type:Convoy") }
        pick("b nth Convoy yor", "nth", listOf("yor")) { click("target:yor") }
        click("target:nwy")
        r.check(game.orders.value.orders["nth"] == listOf("nth", "Convoy", "yor", "nwy"), "b: convoy order ${game.orders.value.orders["nth"]}")
    }

    /** VAL-UI-033 (a), (e): about 300 ms, eased (cubic-bezier 0.4, 0, 0.2, 1), inside the pan bounds, the chips glued to the unit. */
    @Test
    fun theMoveTakesAbout300MsEasedOut() = run("selection-camera-timing") { scenario, r ->
        start(scenario)
        val trace = mutableListOf<Pair<Long, MapViewState>>()
        SelectionCameraLog.trace = trace
        val from = map.viewState()
        // Per frame of the move: the largest change of a chip's offset to the unit (dp).
        val drift = mutableListOf<Float>()
        rule.mainClock.autoAdvance = false
        try {
            map.tapNode("unit:lon")
            var prev: Map<Int, Offset>? = null
            var frames = 0
            repeat(40) {
                rule.mainClock.advanceTimeByFrame()
                val unit = boundsOf("unit:lon")?.center ?: return@repeat
                // The opening is placed ahead at the camera's target view, off the main thread;
                // until that is done only the ring shows and the chips are not laid out.
                if ((boundsOf("order-arc")?.width ?: 0f) <= 0f) return@repeat
                val now = chips().withIndex().associate { (i, c) -> i to (c.center - unit) }
                val moving = trace.size > frames
                frames = trace.size
                prev?.let { p -> if (moving) drift += now.maxOfOrNull { (i, o) -> p[i]?.let { (o - it).getDistance() / density } ?: 0f } ?: 0f }
                prev = now
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForIdle()
        val to = map.viewState()
        val moves = trace.filter { it.first >= 0 }
        r.log.append("lon from ${from.str()} to ${to.str()}; ${moves.size} frames:\n")
        moves.forEach { (t, v) -> r.log.append("  %5.1f ms %s\n".format(t / 1e6, v.str())) }
        r.check(moves.size >= 10, "only ${moves.size} camera frames")
        val first = moves.firstOrNull { !same(it.second, from, 0.5f) }?.first ?: 0L
        val final = moves.firstOrNull { same(it.second, to, 0.5f) }?.first ?: Long.MAX_VALUE
        val took = (final - first) / 1e6
        r.log.append("final value %.1f ms after the first changed frame\n".format(took))
        r.check(took in 250.0..350.0, "the move took %.1f ms".format(took))
        // Ease-out: at half the duration, the log-zoom progress is at least 55%.
        val half = moves.minByOrNull { abs(it.first - SELECTION_CAMERA_MS * 500_000L) }!!.second
        val progress = (ln(half.zoom) - ln(from.zoom)) / (ln(to.zoom) - ln(from.zoom))
        r.log.append("log-zoom progress at half time %.2f\n".format(progress))
        r.check(progress >= 0.55f, "log-zoom progress at half time %.2f".format(progress))
        // On the table, a frame may show past each map edge at most what the player may pan to
        // there (one table margin, or the centring strip of an axis the map does not cover) and at
        // most the strip one end of the move shows on that side.
        val (w, h) = map.viewportSize()
        val m = model()
        val ends = tableSides(from, w, h).zip(tableSides(to, w, h)).map { (a, b) -> max(a, b) }
        for ((t, v) in moves) {
            val s = v.fitScale * v.zoom
            val margin = MapViewport.TABLE_MARGIN_SHARE * min(m.width, m.height) * s
            val gapX = max(0f, (w - m.width * s) / 2f)
            val gapY = max(0f, (h - m.height * s) / 2f)
            val reach = listOf(max(margin, gapX), max(margin, gapY), max(margin, gapX), max(margin, gapY))
            val sides = tableSides(v, w, h)
            val bad = sides.indices.filter { sides[it] > min(reach[it], ends[it]) + 8f }
            r.check(bad.isEmpty(), "frame %.1f ms breaks the pan bounds: %s, table strips %s, allowed %s".format(t / 1e6, v.str(), sides.map { "%.1f".format(it) }, sides.indices.map { "%.1f".format(min(reach[it], ends[it])) }))
        }
        r.log.append("chip drift against the unit per frame (dp): ${drift.joinToString { "%.1f".format(it) }}\n")
        // On the last frame the move settles and the arc is placed again, as when a finger lifts;
        // until then it follows the unit.
        r.check(drift.size >= 10 && drift.dropLast(1).all { it <= 8f }, "chips left the unit during the move: $drift")
    }

    /** VAL-UI-033 (c): animation off in Settings jumps in one frame. */
    @Test
    fun theMoveJumpsWithoutAnimation() = run("selection-camera-jump") { scenario, r ->
        fun jumps(label: String) {
            start(scenario)
            val trace = mutableListOf<Pair<Long, MapViewState>>()
            SelectionCameraLog.trace = trace
            val t0 = System.nanoTime()
            map.tapNode("unit:lon")
            val ms = (System.nanoTime() - t0) / 1e6
            r.log.append("$label: ${trace.size} camera frames ${trace.map { it.first }}, final ${map.viewState().str()}, tap to idle %.0f ms\n".format(ms))
            r.check(trace.size == 1 && trace.single().first == -1L, "$label: not one jump: ${trace.map { it.first }}")
            r.check(map.viewState().zoom > 1.5f, "$label: no zoom in")
            click("btn:cancel-order")
            SelectionCameraLog.trace = null
        }
        // (b), animator scale 0, is SelectionCameraScaleTest: the Compose test clock of this class
        // does not apply the animator scale.
        val animation = app.settings.animation.value
        try {
            app.settings.setAnimation(false)
            jumps("c animation off in Settings")
        } finally {
            app.settings.setAnimation(animation)
        }
    }

    /** VAL-UI-033 (d): a drag that starts 100 ms after the selection stops the camera for good. */
    @Test
    fun aDragStopsTheMove() = run("selection-camera-drag") { scenario, r ->
        start(scenario)
        val trace = mutableListOf<Pair<Long, MapViewState>>()
        SelectionCameraLog.trace = trace
        val (w, h) = map.viewportSize()
        val finger = Offset(w * 0.78f, h * 0.45f)
        fun lonAt() = boundsOf("unit:lon")!!.center
        rule.mainClock.autoAdvance = false
        val held = mutableListOf<Offset>()
        var framesAtDown = 0
        try {
            map.tapNode("unit:lon")
            repeat(6) { rule.mainClock.advanceTimeByFrame() }
            r.check(!map.coveredByHud(finger), "the finger lands on an overlay")
            rule.onNodeWithTag(MAP_TAG).performTouchInput { down(finger) }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag(MAP_TAG).performTouchInput { moveBy(Offset(-40f * density, 0f)) }
            rule.mainClock.advanceTimeByFrame()
            framesAtDown = trace.size
            repeat(19) {
                rule.mainClock.advanceTimeByFrame()
                held += lonAt()
            }
            rule.onNodeWithTag(MAP_TAG).performTouchInput { up() }
            repeat(30) { rule.mainClock.advanceTimeByFrame() }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.waitForIdle()
        val after = lonAt()
        val spread = held.maxOf { (it - held.first()).getDistance() }
        r.log.append("camera frames before the drag $framesAtDown, after ${trace.size}; lon while held moved %.1f px, after the release %.1f px\n"
            .format(spread, (after - held.last()).getDistance()))
        r.check(framesAtDown in 1..12, "the camera had $framesAtDown frames when the finger moved")
        r.check(trace.size <= framesAtDown + 1, "the camera kept moving after the drag: ${trace.size - framesAtDown} more frames")
        r.check(spread <= 2f, "the view moved %.1f px while the finger held still".format(spread))
        r.check((after - held.last()).getDistance() <= 2f, "the camera resumed after the release")
    }

    /**
     * A tap during the move is a tap, not a drag (architecture §13 "Selection camera"): it
     * reaches what lay under the finger at touch-down. 80 ms into the move after lon's
     * selection (Move chosen at once), a tap held 80 ms on the dot of a Move target enters the
     * order; 80 ms into the move, a tap on edi selects edi.
     */
    @Test
    fun aTapDuringTheMoveRegisters() = run("selection-camera-tap-during-move") { scenario, r ->
        val m = model()
        fun tapMidMove(case: String, prepare: () -> Unit, candidates: List<String>, expect: (String) -> Boolean) {
            start(scenario)
            val trace = mutableListOf<Pair<Long, MapViewState>>()
            SelectionCameraLog.trace = trace
            val origin = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot.topLeft
            var tapped: String? = null
            var framesAtDown = 0
            rule.mainClock.autoAdvance = false
            try {
                map.tapNode("unit:lon")
                rule.mainClock.advanceTimeByFrame()
                prepare()
                var guard = 0
                while (trace.size < 5 && guard++ < 60) rule.mainClock.advanceTimeByFrame()
                val view = trace.last().second
                r.check(trace.size in 5..8 && trace.last().first in 0L..(SELECTION_CAMERA_MS * 700_000L), "$case: not mid-move: ${trace.map { it.first / 1_000_000 }}")
                val pick = candidates.firstNotNullOfOrNull { id ->
                    val a = m.unitAnchor(id) ?: return@firstNotNullOfOrNull null
                    val p = view.mapToView(a.x, a.y)
                    (id to p).takeIf { map.reachesMap(p) }
                }
                if (pick == null) {
                    r.check(false, "$case: none of $candidates reachable at ${view.str()}")
                    return
                }
                tapped = pick.first
                framesAtDown = trace.size
                rule.onNodeWithTag(MAP_TAG).performTouchInput { down(pick.second) }
                repeat(5) { rule.mainClock.advanceTimeByFrame() }
                rule.onNodeWithTag(MAP_TAG).performTouchInput { up() }
                repeat(30) { rule.mainClock.advanceTimeByFrame() }
                r.log.append("$case: tap on ${pick.first} at (%.0f,%.0f)+%s at %.1f ms of the move, view %s; camera frames at down %d, after %d\n"
                    .format(pick.second.x, pick.second.y, origin, trace[framesAtDown - 1].first / 1e6, view.str(), framesAtDown, trace.size))
            } finally {
                rule.mainClock.autoAdvance = true
                SelectionCameraLog.trace = null
            }
            rule.waitForIdle()
            val t = tapped ?: return
            r.log.append("  orders ${game.orders.value.orders}, selected ${game.orders.value.selected}\n")
            r.check(expect(t), "$case: the tap on $t did not register: orders ${game.orders.value.orders}, selected ${game.orders.value.selected}")
        }
        tapMidMove("a target dot", { scenario.onActivity { game.chooseType("Move") } }, listOf("wal", "yor", "eng", "nth")) { t ->
            game.orders.value.orders["lon"] == listOf("lon", "Move", t)
        }
        tapMidMove("b own unit", {}, listOf("edi", "lvp")) { t -> game.orders.value.selected == t }
    }

    /** VAL-UI-034 (a): the semantics click of `province:lon` (the node-click path) ends at the
     * map tap's transform; in F-BUILD the touch on `war` and its semantics click
     * end at the same transform.
     */
    @Test
    fun everySelectionPathFramesTheSame() = run("selection-camera-paths") { scenario, r ->
        fun after(act: () -> Unit): MapViewState {
            map.fitWhole()
            act()
            rule.waitForIdle()
            return map.viewState().also { click("btn:cancel-order") }
        }
        start(scenario)
        val tap = after { map.tapNode("unit:lon") }
        val province = after { rule.onNodeWithTag("province:lon").performSemanticsAction(SemanticsActions.OnClick) }
        r.log.append("lon: tap ${tap.str()}, province:lon click (the node-click path of VAL-ORD-031) ${province.str()}\n")
        r.check(tap.zoom > 1.5f, "the tap did not move the camera")
        r.check(same(tap, province), "province:lon click ${province.str()} vs tap ${tap.str()}")
        start(scenario, null, save = "f-build")
        val warTap = after { map.tapNode("province:war") }
        val warClick = after { clickProvince("war") }
        r.log.append("war: tap ${warTap.str()}, click ${warClick.str()}\n")
        r.check(same(warTap, warClick), "war click ${warClick.str()} vs tap ${warTap.str()}")
    }

    private companion object {
        const val TAG = "SelectionCameraTest"
        val HUD = listOf("phase-pill", "btn:menu", ORDERS_HANDLE_TAG, "btn:ready")
        val ARC_PREFIXES = listOf("order-type:", "choice:", "toggle:via-convoy")
    }
}
