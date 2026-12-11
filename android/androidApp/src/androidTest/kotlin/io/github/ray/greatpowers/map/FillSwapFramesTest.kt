package io.github.ray.greatpowers.map

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.os.SystemClock
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** The supply centre that changes owner in f-convoy-sc. */
private const val CHANGED = "nwy"

/** The owner that gains [CHANGED]. */
private const val NEW_OWNER = "England"

/** Half-size of the colour patch sampled around a point, in screen pixels. */
private const val PATCH = 4

/** A sample point this far (map units) inside its province keeps its patch on the fill, when the province is big enough. */
private const val MARGIN = 16f

/** A sample point must be this far (screen pixels) from every centre and unit mark. */
private const val CLEAR = 12f

/** Sample points per fill: up to SPOTS, and a fill needs at least MIN_SPOTS on screen to be watched. */
private const val SPOTS = 5
private const val MIN_SPOTS = 3

/** Two sample points of one fill are at least this far apart (screen pixels). */
private const val SPOT_GAP = 30f

/** Used only when a small province has fewer than MIN_SPOTS points that far apart. */
private const val SMALL_SPOT_GAP = 12f

/** A sample point has drifted when its colour moved this far (colour distance) from its start colour. */
private const val DRIFT = 30f

/** Norway's colour is old or new when it is within this share of the gap between its two end colours. */
private const val LOOK_SHARE = 0.25f

/** Norway's colour must change by at least this much, or the test proves nothing. */
private const val MIN_CHANGE = 40f

private data class Rgb(val r: Float, val g: Float, val b: Float) {
    fun distance(o: Rgb): Float = sqrt((r - o.r) * (r - o.r) + (g - o.g) * (g - o.g) + (b - o.b) * (b - o.b))
}

/** The mean colour of a patch, and how far its pixels spread from that mean (an edge or a line shows as spread). */
private class Patch(val mean: Rgb, val spread: Float)

/** Norway's colour before and after the change. */
private class Norway(val start: Rgb, val end: Rgb) {
    /** Old, new or mixed, by the majority of its points: a point is old or new when it is near one end colour. */
    fun look(points: List<Rgb>): Look {
        val gap = start.distance(end)
        val votes = points.map { c ->
            when {
                c.distance(start) <= LOOK_SHARE * gap -> Look.OLD
                c.distance(end) <= LOOK_SHARE * gap -> Look.NEW
                else -> Look.MIXED
            }
        }
        return when {
            votes.count { it == Look.NEW } * 2 > votes.size -> Look.NEW
            votes.count { it == Look.OLD } * 2 > votes.size -> Look.OLD
            else -> Look.MIXED
        }
    }
}

/** Norway's look in one frame. */
private enum class Look { OLD, MIXED, NEW }

/** One screen capture: the colour of each sample point of each fill, and the game state at that moment. */
private class Frame(
    val tMs: Long,
    val newOwner: Boolean,
    val playing: Boolean,
    val busy: Boolean,
    /** The Skip button is on screen: the tokens of the turn animation may cover a fill. */
    val turnOnScreen: Boolean,
    val phase: String,
    val rgb: Map<String, List<Rgb>>,
)

/**
 * Fills across a control change on the device (VAL-FILL-001, 002 and 004). In f-convoy-sc Norway
 * (nwy, a supply centre) goes from unowned to England. The other supply centres keep their owners,
 * so their fills must not change. A fill is lost in a frame when its sample points drift from their
 * start colour: that is the blink the owner saw. A label or a phase glyph covers only a few sample points,
 * so the gate in [change] needs a whole fill (every point, with no turn on screen) or a fifth of all the points
 * to be lost. The tokens of a turn can cover a small fill while Skip is on screen.
 * Frames are real screen captures (UiAutomation) taken inside rule.waitUntil: the v2 test rule draws
 * the UI only while the test waits. A non-supply-centre fill is covered by FillSwapRenderTest, because
 * the game state has no fill for one.
 * Evidence: fill-swap-<case>.txt (one row per frame), and PNGs in the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class FillSwapFramesTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun animationOff_everyOwnedFillStaysThroughTheControlChange() = change("anim-off", animation = false, zoomed = false)

    @Test
    fun animationOn_everyOwnedFillStaysThroughTheControlChange() = change("anim-on", animation = true, zoomed = false)

    @Test
    fun animationOff_fillsStayCompleteAt3xAfterAZoomRoundTrip() = change("zoom-3x", animation = false, zoomed = true)

    private fun change(name: String, animation: Boolean, zoomed: Boolean) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val driver = OrderTestDriver(rule, scenario)
            val m = MapTestDriver(rule)
            val frames = mutableListOf<Frame>()
            val failures = mutableListOf<String>()
            val samples = mutableMapOf<String, String>()
            var watchedNames: List<String> = emptyList()
            var base: Map<String, List<Rgb>> = emptyMap()
            var norway: Norway? = null
            var newOwnerAt = -1L
            var changedAt = -1L
            try {
                scenario.onActivity {
                    driver.app.settings.setAnimation(animation)
                    driver.game.manualAnimTime = null
                }
                driver.open("f-convoy-sc")
                val before = driver.ready.game
                val model = runBlocking { MapAssets.load(before.variant) }
                val anchors = model.scAnchors()
                check(CHANGED !in before.control) { "$CHANGED is owned before the change" }

                if (zoomed) {
                    m.zoomTo(4f)
                    m.zoomTo(3f)
                    // The view centred on Norway, so its fill and the fills around it are on screen at 3x.
                    m.centerOn(anchors.getValue(CHANGED))
                    m.waitReady()
                }
                rule.waitForIdle()

                val node = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode()
                val view = node.config[MapViewStateKey]
                val origin = node.boundsInRoot.topLeft
                val units = before.units.mapNotNull { model.unitAnchor(it.province) }
                // Centres and units carry marks (rings, build and disband signs) that can draw over a fill.
                val marks = (anchors.values + units).map { view.mapToView(it.x, it.y) }
                val shot = screenCapture()
                savePng(shot, "$name-setup")

                // The sample points of each fill: the flattest patches, clear of marks, and spread out.
                val found = mutableMapOf<String, List<Offset>>()
                for (prov in listOf(CHANGED) + before.control.keys) {
                    val points = fillPoints(model, prov)
                    val wide = fillSpots(points, view, origin, marks, shot, SPOT_GAP)
                    val at = if (wide.size >= MIN_SPOTS) wide else fillSpots(points, view, origin, marks, shot, SMALL_SPOT_GAP)
                    if (at.size < MIN_SPOTS) {
                        samples[prov] = "not watched: ${at.size} sample points on screen"
                        continue
                    }
                    found[prov] = at
                    samples[prov] = at.joinToString(" ") { s ->
                        "(" + s.x.roundToInt() + "," + s.y.roundToInt() + ") clear " +
                            "%.0f".format(Locale.US, marks.minOf { (it - (s - origin)).getDistance() }) + " px"
                    }
                }
                check(CHANGED in found) { "$CHANGED has fewer than $MIN_SPOTS sample points on screen" }
                watchedNames = before.control.keys.filter { it in found }
                check(watchedNames.isNotEmpty()) { "no owned supply centre has $MIN_SPOTS sample points on screen" }
                check(watchedNames.any { before.control[it] == NEW_OWNER }) { "no England supply centre to compare with" }

                var firstNewSaved = false
                val t0 = SystemClock.uptimeMillis()
                fun grab(save: String? = null): Frame {
                    val at = SystemClock.uptimeMillis()
                    val state = readyState(driver)
                    val skip = rule.onAllNodesWithTag("btn:skip-anim").fetchSemanticsNodes().isNotEmpty()
                    val bmp = screenCapture()
                    val rgb = found.mapValues { (_, list) -> list.map { bmp.patch(it).mean } }
                    val newOwner = state.control[CHANGED] == NEW_OWNER
                    if (save != null) savePng(bmp, save)
                    savePng(bmp, "$name-f${frames.size}")
                    if (newOwner && !firstNewSaved) {
                        firstNewSaved = true
                        savePng(bmp, "$name-first-new-owner")
                    }
                    bmp.recycle()
                    return Frame(
                        tMs = at - t0,
                        newOwner = newOwner,
                        playing = driver.game.playback.value != null,
                        busy = driver.game.orders.value.busy,
                        turnOnScreen = skip,
                        phase = "${state.phase.season} ${state.phase.year} ${state.phase.type}",
                        rgb = rgb,
                    )
                }

                // Each start colour is the median of three frames before the change.
                repeat(3) { frames += grab(save = if (it == 0) "$name-before" else null) }
                val start = frames.toList()
                base = found.mapValues { (fill, list) ->
                    list.indices.map { i -> medianRgb(start.map { it.rgb.getValue(fill)[i] }) }
                }

                driver.ready()
                val pressAt = SystemClock.uptimeMillis()
                var started = false
                var settledAt = -1L
                val deadline = SystemClock.uptimeMillis() + 90_000
                // Each capture runs inside waitUntil: the v2 rule lets the main thread draw only while the test waits.
                rule.waitUntil(100_000) {
                    // The turn results panel opens on the resolved board and would cover the fills
                    // under test: close it before the capture, so the measured frames stay map frames.
                    driver.nextIfResults()
                    val f = grab()
                    frames += f
                    if (f.busy || f.playing || f.newOwner) started = true
                    val now = SystemClock.uptimeMillis()
                    if (!started && now - pressAt > 8_000) return@waitUntil true
                    if (f.newOwner && newOwnerAt < 0) newOwnerAt = f.tMs
                    if (newOwnerAt >= 0 && changedAt < 0 &&
                        medianRgb(f.rgb.getValue(CHANGED)).distance(medianRgb(base.getValue(CHANGED))) >= MIN_CHANGE
                    ) changedAt = f.tMs
                    if (f.newOwner && !f.playing) {
                        if (settledAt < 0) settledAt = f.tMs
                        if (f.tMs - settledAt >= 3_000) return@waitUntil true
                    } else {
                        settledAt = -1
                    }
                    now >= deadline
                }
                check(started) { "Ready did not start the advance within 8 s" }
                frames += grab(save = "$name-after")
                check(settledAt >= 0) { "the control change did not finish in 90 s" }

                // Norway: start colour from the baseline, end colour from the median of its points in the last frame.
                val nwy = Norway(
                    start = medianRgb(base.getValue(CHANGED)),
                    end = medianRgb(frames.last().rgb.getValue(CHANGED)),
                )
                norway = nwy
                if (nwy.start.distance(nwy.end) < MIN_CHANGE) failures += "$CHANGED's colour did not change by $MIN_CHANGE"

                // VAL-FILL-001: in no frame does a whole fill lose its colour, or a fifth of all the points.
                for ((i, frame) in frames.withIndex()) {
                    var lost = 0
                    var all = 0
                    for (fill in watchedNames) {
                        val points = frame.rgb.getValue(fill)
                        val d = drifted(points, base.getValue(fill))
                        lost += d
                        all += points.size
                        if (d == points.size && !frame.turnOnScreen) failures += "frame $i (${frame.tMs} ms, new owner ${frame.newOwner}): $fill lost all $d points"
                    }
                    if (lost * 5 > all) failures += "frame $i (${frame.tMs} ms, new owner ${frame.newOwner}): $lost of $all sample points lost their colour"
                }
                // VAL-FILL-002: Norway goes from old to new, and at most two frames in a row are mixed.
                val looks = frames.map { nwy.look(it.rgb.getValue(CHANGED)) }
                var run = 0
                var longest = 0
                for (look in looks) {
                    run = if (look == Look.MIXED) run + 1 else 0
                    longest = maxOf(longest, run)
                }
                if (longest > 2) failures += "$longest frames in a row with a mixed $CHANGED fill"
                if (looks.last() != Look.NEW) failures += "$CHANGED is not new at the end"
                // The change does not blink back: once the new owner colour shows, no later frame shows the old one.
                val firstNew = looks.indexOf(Look.NEW)
                val oldAgain = if (firstNew < 0) -1 else (firstNew until looks.size).firstOrNull { looks[it] == Look.OLD } ?: -1
                if (oldAgain >= 0) failures += "$CHANGED is old again at frame $oldAgain, after new at frame $firstNew"
                check(frames.any { it.newOwner }) { "the new owner never showed" }
                assertTrue(failures.joinToString("\n"), failures.isEmpty())
            } finally {
                val report = StringBuilder()
                report.appendLine("$name animation=$animation zoomed=$zoomed frames=${frames.size}")
                report.appendLine("watched fills (owner): " + watchedNames.joinToString(", ") + "; changed $CHANGED")
                report.appendLine("cell k/n: sample points that drifted more than $DRIFT from their start colour, of the points")
                report.appendLine("$CHANGED: old, mixed or new, by the majority of its points")
                report.appendLine("frame t_ms new_owner playing busy turn_on_screen phase $CHANGED " + watchedNames.joinToString(" ") { "$it(k/n)" })
                frames.forEachIndexed { i, f ->
                    val look = norway?.look(f.rgb.getValue(CHANGED))?.name ?: "-"
                    val cells = watchedNames.joinToString(" ") { fill ->
                        val points = f.rgb.getValue(fill)
                        base[fill]?.let { "${drifted(points, it)}/${points.size}" } ?: "-"
                    }
                    val pts = watchedNames.map { f.rgb.getValue(it) }
                    val lost = watchedNames.indices.sumOf { k -> base[watchedNames[k]]?.let { drifted(pts[k], it) } ?: 0 }
                    val nwyRgb = f.rgb.getValue(CHANGED).joinToString(" ") { "%.0f/%.0f/%.0f".format(Locale.US, it.r, it.g, it.b) }
                    report.appendLine("$i ${f.tMs} ${f.newOwner} ${f.playing} ${f.busy} ${f.turnOnScreen} ${f.phase} $look $cells all=$lost/${pts.sumOf { it.size }} nwy=$nwyRgb")
                }
                samples.forEach { (p, s) -> report.appendLine("sample $p $s") }
                report.appendLine("nwy: first new owner at $newOwnerAt ms, colour changed at $changedAt ms (-1: never)")
                norway?.let { report.appendLine("$CHANGED start ${it.start} end ${it.end}") }
                report.appendLine("failures (${failures.size}):")
                failures.forEach { report.appendLine(it) }
                TestOutput.write("fill-swap-$name.txt", report.toString())
                scenario.onActivity {
                    driver.game.manualAnimTime = null
                    driver.app.settings.setAnimation(true)
                }
                scenario.backToHome()
            }
        }
    }
}

/** A full screen capture (screen pixels). The UI must have drawn: call rule.waitForIdle() first. */
private fun screenCapture(): Bitmap =
    InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: error("takeScreenshot returned null")

private fun readyState(driver: OrderTestDriver): StateDto =
    (driver.game.state.value as? GameUiState.Ready)?.game ?: error("no ready game")

private fun meanRgb(list: List<Rgb>): Rgb = Rgb(
    list.map { it.r }.average().toFloat(),
    list.map { it.g }.average().toFloat(),
    list.map { it.b }.average().toFloat(),
)

private fun medianRgb(list: List<Rgb>): Rgb {
    fun median(values: List<Float>): Float = values.sorted()[values.size / 2]
    return Rgb(median(list.map { it.r }), median(list.map { it.g }), median(list.map { it.b }))
}

/** How many sample points of a fill moved more than DRIFT from their start colour. */
private fun drifted(points: List<Rgb>, start: List<Rgb>): Int =
    points.indices.count { i -> points[i].distance(start[i]) > DRIFT }

/** The colour of a patch of screen pixels around [p]. */
private fun Bitmap.patch(p: Offset): Patch {
    val samples = mutableListOf<Rgb>()
    for (dy in -PATCH..PATCH step 2) for (dx in -PATCH..PATCH step 2) {
        val x = (p.x + dx).roundToInt().coerceIn(0, width - 1)
        val y = (p.y + dy).roundToInt().coerceIn(0, height - 1)
        val c = getPixel(x, y)
        samples += Rgb(AColor.red(c).toFloat(), AColor.green(c).toFloat(), AColor.blue(c).toFloat())
    }
    val mean = meanRgb(samples)
    return Patch(mean, samples.maxOf { it.distance(mean) })
}

/** The top and bottom bars (HUD, the phase's order or build panel) cover these strips of the screen. */
private const val BAR_TOP = 60f
private const val BAR_BOTTOM = 200f

private fun onScreen(s: Offset, shot: Bitmap): Boolean =
    s.x >= PATCH && s.x <= shot.width - PATCH && s.y >= BAR_TOP && s.y <= shot.height - BAR_BOTTOM

/** Map points inside [province]'s fill: [MARGIN] from its edge when the province is big enough, else at its edge. */
private fun fillPoints(model: MapModel, province: String): List<Offset> {
    val bounds = model.ownerFillPath(province)?.getBounds() ?: error("$province has no fill path")
    val step = maxOf(4f, minOf(bounds.width, bounds.height) / 24f)
    for (margin in listOf(MARGIN, 0f)) {
        val points = mutableListOf<Offset>()
        var y = bounds.top
        while (y <= bounds.bottom) {
            var x = bounds.left
            while (x <= bounds.right) {
                val p = Offset(x, y)
                if (inside(model, province, p, margin)) points += p
                x += step
            }
            y += step
        }
        if (points.isNotEmpty()) return points
    }
    error("no point of $province inside its fill")
}

private fun inside(model: MapModel, province: String, p: Offset, margin: Float): Boolean =
    model.provinceAt(p) == province &&
        listOf(Offset(margin, 0f), Offset(-margin, 0f), Offset(0f, margin), Offset(0f, -margin))
            .all { model.provinceAt(p + it) == province }

/**
 * Up to [SPOTS] screen points of one fill in [shot]: the flattest patches (least spread) that are clear
 * of every mark and at least [gap] apart from each other.
 */
private fun fillSpots(
    points: List<Offset>,
    view: MapViewState,
    origin: Offset,
    marks: List<Offset>,
    shot: Bitmap,
    gap: Float,
): List<Offset> {
    val scored = mutableListOf<Pair<Float, Offset>>()
    for (p in points) {
        val v = view.mapToView(p.x, p.y)
        if (marks.minOf { (it - v).getDistance() } < CLEAR) continue
        val s = origin + v
        if (!onScreen(s, shot)) continue
        scored += Pair(shot.patch(s).spread, s)
    }
    val picked = mutableListOf<Offset>()
    for ((_, s) in scored.sortedBy { it.first }) {
        if (picked.size == SPOTS) break
        if (picked.all { (it - s).getDistance() >= gap }) picked += s
    }
    return picked
}

/** Norway's look is judged in [Norway.look]; this writes one PNG into the additional test output dir. */
private fun savePng(bmp: Bitmap, name: String) {
    TestOutput.dir.resolve("$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
}
