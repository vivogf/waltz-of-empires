package io.github.ray.greatpowers.anim

import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.MapTestDriver
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.orders.OrderTestDriver
import io.github.ray.greatpowers.shared.anim.AnimSample
import io.github.ray.greatpowers.shared.anim.TurnTimeline
import io.github.ray.greatpowers.shared.map.AnimSampleKey
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewStateKey
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.pow

/**
 * Turn animation on the landscape Game screen with the real core.
 * VAL-ANIM-002 to VAL-ANIM-016, VAL-ANIM-019 (a, b) and VAL-ANIM-022 (c).
 *
 * The activity clock is not the compose test clock. [manualAnimTime] freezes the overlay
 * and is cleared before the activity closes.
 */
@RunWith(AndroidJUnit4::class)
class AnimationFrameTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun val002_skipStaysOnTheRealClockUntilTheMotionEnds() = launch {
        open("f-move")
        val map = driver.bounds(MAP_TAG)
        val ready = driver.bounds("btn:ready")
        assertTrue("Ready $ready not at the bottom right of the map $map", ready.left > map.center.x && ready.top > map.center.y)
        // A semantics query waits until Compose is idle. The running clock keeps the map
        // non-idle, so that query would only return after Skip had gone. Click without
        // waiting, let the real clock run into the motion, then freeze that frame.
        val readyNode = rule.onNodeWithTag("btn:ready").fetchSemanticsNode()
        val onReady = readyNode.config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action
            ?: error("Ready has no click action")
        InstrumentationRegistry.getInstrumentation().runOnMainSync { onReady() }
        val started = android.os.SystemClock.uptimeMillis()
        var seen = -1
        while (android.os.SystemClock.uptimeMillis() - started < 15_000) {
            val play = driver.game.playback.value
            val elapsed = driver.game.animElapsed.value
            val duration = play?.let { TurnTimeline.durationOf(it.reports) } ?: 0
            if (play != null && elapsed >= 350 && elapsed + 200 < duration) {
                seen = elapsed
                break
            }
            Thread.sleep(10)
        }
        assertTrue("real clock did not stay in the motion (${clockStatus()})", seen >= 350)
        onApp { it.game.manualAnimTime = seen }
        assertTrue("motion ended before the freeze (${clockStatus()})", driver.game.playback.value != null)
        rule.waitUntil(10_000) { skipVisible() }
        val skip = driver.bounds("btn:skip-anim")
        val mapNow = driver.bounds(MAP_TAG)
        assertTrue(
            "skip is outside the map",
            skip.left >= mapNow.left - 1f && skip.right <= mapNow.right + 1f && skip.top >= mapNow.top - 1f,
        )
        Thread.sleep(400)
        assertTrue("skip disappeared before the motion ended", skipVisible())
        assertTrue("playback ended while the frame was frozen", driver.game.playback.value != null)
        onApp { it.game.manualAnimTime = null }
        val finishBy = android.os.SystemClock.uptimeMillis() + 20_000
        while (android.os.SystemClock.uptimeMillis() < finishBy) {
            if (driver.game.playback.value == null && !driver.game.orders.value.busy) break
            Thread.sleep(20)
        }
        assertTrue(
            "animation did not finish on the real clock (${clockStatus()})",
            driver.game.playback.value == null && !driver.game.orders.value.busy,
        )
        rule.waitForIdle()
        assertTrue("skip stayed after the motion", !skipVisible())
        driver.nextIfResults()
        val readyAfter = rule.onNodeWithTag("btn:ready").fetchSemanticsNode()
        assertTrue("ready stayed disabled", readyAfter.config.getOrNull(SemanticsProperties.Disabled) == null)
        assertEquals("Fall 1901 Movement", driver.text("phase-label"))
        rule.onNodeWithTag("unit:wal").assertExists()
        saveNode("screen:game", "anim-002-final")
    }

    @Test
    fun val003_to_014_everyOutcomeOnItsScenario() = launch {
        play("f-move", "003") { frames, tl, _ ->
            val lvp0 = frames.first().tok("lvp").at
            val wal = tl.sample(tl.durationMs - 1).tok("lvp").at
            assertTrue(
                "lvp never cleared both footprints",
                frames.any { between(it.tok("lvp").at, lvp0, wal, tokenRadius()) },
            )
            assertNear("lvp ends at wal", frames.last().tok("lvp").at, wal, 2f)
            for (id in holdSources(tl.reports)) {
                val home = frames.first().atBase(id) ?: error("no hold token $id")
                assertTrue("$id hold moved", frames.all { (it.atBase(id)!! - home).getDistance() < 2f })
            }
        }
        play("f-bounce", "005") { frames, _, _ ->
            val lvp0 = frames.first().tok("lvp").at
            val yor = frames.first().tok("yor").at
            val mid = frames.near(TurnTimeline.MOTION_MS / 2).tok("lvp").at
            assertNear("bounce is halfway to yor", mid, Offset((lvp0.x + yor.x) / 2f, (lvp0.y + yor.y) / 2f), 8f)
            assertTrue("no bump at yor", frames.near(TurnTimeline.MOTION_MS / 2).bumps.any { it.province == "yor" && it.alpha > 0.5f })
            assertNear("lvp returns", frames.last().tok("lvp").at, lvp0, 2f)
            assertTrue("marker still showing", frames.last().bumps.all { it.alpha == 0f })
        }
        play("f-bounce-standoff", "006") { frames, _, _ ->
            val lvp0 = frames.first().tok("lvp").at
            val lon0 = frames.first().tok("lon").at
            val mid = frames.near(TurnTimeline.MOTION_MS / 2)
            assertTrue("lvp did not move toward wal", (mid.tok("lvp").at - lvp0).getDistance() > 40f)
            assertTrue("lon did not move toward wal", (mid.tok("lon").at - lon0).getDistance() > 40f)
            assertTrue("no bump at wal", mid.bumps.any { it.province == "wal" && it.alpha > 0.5f })
            assertNear("lvp returns", frames.last().tok("lvp").at, lvp0, 2f)
            assertNear("lon returns", frames.last().tok("lon").at, lon0, 2f)
        }
        play("f-dislodge", "007") { frames, _, _ ->
            val den0 = frames.first().tok("den", "Germany").at
            val motion = frames.filter { it.segment == "motion" }
            val xs = motion.map { it.tok("den", "Germany").at.x }
            assertTrue("den did not shake (${xs.max() - xs.min()})", xs.max() - xs.min() > 30f)
            assertTrue("den shake left the row", motion.all { abs(it.tok("den", "Germany").at.y - den0.y) < 2f })
            val swe0 = frames.first().tok("swe").at
            assertTrue("swe did not approach den", motion.any { (it.tok("swe").at - swe0).getDistance() > 40f })
            val slide = frames.filter { it.segment == "dislodge" }
            assertTrue("no slide to the dislodged anchor", (slide.last().tok("den", "Germany").at - den0).getDistance() > 15f)
            val fade = frames.filter { it.segment == "fade" }
            assertTrue("fade needs two frames", fade.size >= 2)
            assertTrue("den did not fade", fade.last().tok("den", "Germany").alpha < fade.first().tok("den", "Germany").alpha)
            assertTrue(
                "den still opaque at the end",
                frames.last().tokens.none { it.origin == "den" && it.nation == "Germany" && it.alpha > 0.05f },
            )
            assertNear("swe ends at den", frames.last().tok("swe").at, den0, 2f)
        }
        play("f-convoy-sc", "009") { frames, tl, model ->
            val wal = frames.first().tok("wal").at
            val eng = frames.first().tok("eng").at
            val nth = frames.first().tok("nth").at
            val nwy = tl.sample(tl.durationMs - 1).tok("wal").at
            var engTime = Int.MAX_VALUE
            var nthTime = Int.MAX_VALUE
            var south = false
            for (s in frames) {
                val p = s.tok("wal").at
                if ((p - eng).getDistance() < 25f) engTime = minOf(engTime, s.timeMs)
                if ((p - nth).getDistance() < 25f) nthTime = minOf(nthTime, s.timeMs)
                if (southOf(wal, nwy, p)) south = true
            }
            assertTrue("army missed eng", engTime < Int.MAX_VALUE)
            assertTrue("army missed nth", nthTime < Int.MAX_VALUE)
            assertTrue("eng at $engTime not before nth at $nthTime", engTime < nthTime)
            assertTrue("no frame south of wal-nwy", south)
            assertNear("army ends at nwy", frames.last().tok("wal").at, nwy, 2f)
            val mid = frames.first { it.segment == "wipe" && it.wipes.any { w -> w.province == "nwy" && w.progress in 0.3f..0.7f } }
            val pre = frames.last { it.timeMs < mid.timeMs && it.segment != "wipe" }
            assertEquals("nwy wipe report", 1, mid.reportIndex)
            assertWipeEdge(model, pre.timeMs, mid.timeMs)
        }
        play("f-retreat", "011") { frames, _, model ->
            val eng0 = frames.first().tok("hol", "England").at
            val ger = frames.first().tok("hol", "Germany").at
            assertTrue("England is not on the dislodged anchor", (eng0 - ger).getDistance() > 10f)
            val bel = model.unitAnchor("bel") ?: error("no bel anchor")
            val mid = frames.near(frames.first { it.segment == "retreat" }.timeMs + TurnTimeline.RETREAT_MS / 2)
            val gap = (bel - eng0).getDistance()
            val d0 = (mid.tok("hol", "England").at - eng0).getDistance()
            val d1 = (bel - mid.tok("hol", "England").at).getDistance()
            assertTrue("not between hol and bel d0=$d0 d1=$d1 gap=$gap", d0 > gap * 0.3f && d1 > gap * 0.3f)
            assertNear("retreat ends at bel", frames.last().tok("hol", "England").at, bel, 2f)
        }
        play("f-build-a", "012") { frames, _, _ ->
            val first = frames.first().tokens.find { it.origin == "build:edi" }
            assertTrue("build is already visible", first == null || first.alpha < 0.05f)
            val partial = frames.mapNotNull { s -> s.tokens.find { it.origin == "build:edi" }?.alpha }.filter { it in 0.1f..0.9f }
            assertTrue("need two rising build frames, got $partial", partial.size >= 2 && partial.last() > partial.first())
            assertTrue("build not opaque", frames.last().tok("build:edi").alpha > 0.95f)
        }
        play("f-disband", "013") { frames, _, _ ->
            val fade = frames.filter { it.segment == "disband" }
            assertTrue("disband needs two frames", fade.size >= 2)
            for (id in listOf("gal", "alb")) {
                assertTrue("$id did not fade", fade.last().tok(id).alpha < fade.first().tok(id).alpha)
            }
            for (id in listOf("vie", "bud")) {
                assertTrue("$id faded", fade.all { abs(it.tok(id).alpha - 1f) < 0.05f })
                assertTrue("$id missing at the end", abs(frames.last().tok(id).alpha - 1f) < 0.05f)
            }
            assertTrue(
                "gal or alb still drawn",
                frames.last().tokens.none { (it.origin == "gal" || it.origin == "alb") && it.alpha > 0.05f },
            )
        }
        play("f-multi", "014") { frames, tl, _ ->
            var last = -1
            for (s in frames) {
                assertTrue("report went backwards at ${s.timeMs}", s.reportIndex >= last)
                last = s.reportIndex
            }
            val motionEnd = frames.last { it.reportIndex == 0 }.timeMs
            val wipeStart = frames.first { it.segment == "wipe" }.timeMs
            val wipeEnd = frames.last { it.segment == "wipe" }.timeMs
            val buildStart = frames.first { it.segment == "build" }.timeMs
            assertTrue("phases overlap", motionEnd < wipeStart && wipeEnd < buildStart)
            assertEquals(3, tl.reports.size)
            TestOutput.write(
                "anim-014-phases.txt",
                tl.reports.joinToString("\n") { "${it.phase.season} ${it.phase.year} ${it.phase.type}" } + "\n",
            )
        }
    }

    @Test
    fun val015_016_skipAndFullPlayMatchTheReloadedState() = launch {
        val names = listOf(
            "f-move", "f-bounce", "f-bounce-standoff", "f-dislodge", "f-convoy-sc",
            "f-multi", "f-build-a", "f-retreat", "f-disband",
        )
        val log = StringBuilder()
        for (name in names) {
            val full = finish(name, skipAt = null)
            val save = runBlocking { app().repository.save(ready().gameId) }
            reload(save)
            val ref = saveNode("screen:game", "anim-016-$name-ref")
            val skip = finish(name, skipAt = 200)
            val fullRatio = diffRatio(full, ref)
            val skipRatio = diffRatio(skip, ref)
            log.append("$name full=$fullRatio skip=$skipRatio both=${diffRatio(full, skip)}\n")
            assertTrue("$name full vs reload $fullRatio", fullRatio <= 0.001f)
            assertTrue("$name skip vs reload $skipRatio", skipRatio <= 0.001f)
            assertUnitsMatchState()
            if (name == "f-convoy-sc") {
                assertEquals("Fall 1901 Adjustment", driver.text("phase-label"))
                rule.onNodeWithTag("unit:nwy").assertExists()
                assertEquals("England", ready().game.control["nwy"])
            }
        }
        TestOutput.write("anim-016-diff.txt", log.toString())
    }

    @Test
    fun val019_animationOffShowsTheFinalBoard() = launch {
        onApp { it.settings.setAnimation(false); it.game.manualAnimTime = null }
        open("f-move")
        val before = driver.text("phase-label")
        driver.ready()
        rule.waitUntil(30_000) { driver.text("phase-label") != before }
        driver.nextIfResults()
        assertTrue("skip appeared with animation off", !skipVisible())
        waitIdleBoard()
        val first = saveNode("screen:game", "anim-019-first")
        assertEquals("Fall 1901 Movement", driver.text("phase-label"))
        rule.onNodeWithTag("unit:wal").assertExists()
        assertUnitsMatchState()
        val save = runBlocking { app().repository.save(ready().gameId) }
        reload(save)
        waitIdleBoard()
        val ref = saveNode("screen:game", "anim-019-ref")
        val firstRatio = diffRatio(first, ref)
        TestOutput.write("anim-019-diff.txt", "first=$firstRatio\n")
        if (firstRatio > 0.001f) saveDiff(first, ref, "anim-019-diff")
        assertTrue("first frame vs reload $firstRatio (see anim-019-first/ref/diff.png)", firstRatio <= 0.001f)
        Thread.sleep(300)
        assertTrue("skip appeared later", !skipVisible())
    }

    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var driver: OrderTestDriver

    private fun launch(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { opened ->
            scenario = opened
            driver = OrderTestDriver(rule, opened)
            try {
                onApp { it.game.manualAnimTime = null; it.settings.setAnimation(true) }
                block()
            } finally {
                onApp { it.game.manualAnimTime = null; it.settings.setAnimation(true) }
                opened.backToHome()
            }
        }
    }

    private fun open(name: String) = driver.open(name)

    private fun app(): GreatPowersApplication {
        lateinit var found: GreatPowersApplication
        scenario.onActivity { found = it.application as GreatPowersApplication }
        return found
    }

    private fun onApp(f: (GreatPowersApplication) -> Unit) {
        scenario.onActivity { f(it.application as GreatPowersApplication) }
    }

    private fun ready() = app().game.state.value as GameUiState.Ready

    private fun setTime(ms: Int) {
        onApp { it.game.manualAnimTime = ms }
        rule.waitForIdle()
    }

    private fun sample(): AnimSample? =
        rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[AnimSampleKey]

    private fun view(): MapViewState =
        rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapViewStateKey]

    private fun skipVisible() = runCatching { rule.onNodeWithTag("btn:skip-anim").fetchSemanticsNode() }.isSuccess

    /** Holder state for a failure message. Does not touch the semantics tree, so it does not wait for idle. */
    private fun clockStatus(): String {
        val phase = (driver.game.state.value as? GameUiState.Ready)?.game?.phase
        return "playback=${driver.game.playback.value != null} elapsed=${driver.game.animElapsed.value} " +
            "busy=${driver.game.orders.value.busy} phase=${phase?.season} ${phase?.year} ${phase?.type} " +
            "anim=${driver.app.settings.animation.value}"
    }

    private fun enterOrders(name: String) {
        when (name) {
            "f-retreat" -> {
                driver.clickDislodged("hol")
                driver.click("order-type:Retreat")
                driver.click("target:bel")
            }
            "f-disband" -> {
                driver.tapMap("unit:gal"); driver.click("order-type:Disband")
                driver.tapMap("unit:alb"); driver.click("order-type:Disband")
            }
        }
    }

    private fun begin(name: String): Begun {
        onApp {
            it.settings.setAnimation(true)
            it.game.manualAnimTime = null
        }
        // open() is the path the order tests use: it waits for the tree and the map.
        driver.open(name)
        enterOrders(name)
        // The selection camera zoomed in on the selected units; the compared frames are at zoom 1.
        MapTestDriver(rule).waitReady(fitWhole = true)
        rule.waitUntil(10_000) {
            runCatching { rule.onNodeWithTag("btn:ready").fetchSemanticsNode() }.isSuccess
        }
        // Freeze the product clock before Ready, so the overlay stays on the frame the test sets.
        setTime(0)
        driver.ready()
        rule.waitUntil(40_000) { app().game.playback.value != null }
        MapTestDriver(rule).waitReady()
        val before = ready().game
        val reports = app().game.lastAdvance!!.phases
        val model = runBlocking { MapAssets.load(before.variant) }
        return Begun(reports, model, timeline(model, before, reports, view()))
    }

    private fun play(name: String, shot: String, check: (List<AnimSample>, TurnTimeline, MapModel) -> Unit) {
        val begun = begin(name)
        val frames = ArrayList<AnimSample>()
        var t = 0
        while (t < begun.tl.durationMs) {
            setTime(t)
            val ui = drawn(sample() ?: error("$name sample missing at $t"), begun.model, view())
            assertSamePicture("$name@$t", ui, begun.tl.sample(t))
            if (t % 100 == 0) saveNode("screen:game", "anim-$shot-$t")
            frames += ui
            t += 50
        }
        val endT = (begun.tl.durationMs - 1).coerceAtLeast(0)
        setTime(endT)
        val end = drawn(sample() ?: error("$name missing the last frame"), begun.model, view())
        assertSamePicture("$name@end", end, begun.tl.sample(endT))
        frames += end
        check(frames, begun.tl, begun.model)
        setTime(begun.tl.durationMs + 20)
        rule.waitUntil(10_000) { app().game.playback.value == null }
        rule.waitUntil(20_000) { !app().game.orders.value.busy }
        driver.nextIfResults()
        MapTestDriver(rule).waitReady()
        assertUnitsMatchState()
        saveNode("screen:game", "anim-$shot-final")
    }

    private fun finish(name: String, skipAt: Int?): Bitmap {
        val begun = begin(name)
        if (skipAt == null) {
            setTime(begun.tl.durationMs + 20)
        } else {
            setTime(skipAt)
            assertTrue("$name skip missing", skipVisible())
            driver.click("btn:skip-anim")
        }
        rule.waitUntil(15_000) { app().game.playback.value == null }
        rule.waitUntil(20_000) { !app().game.orders.value.busy }
        driver.nextIfResults()
        MapTestDriver(rule).waitReady()
        settleBoard()
        val label = if (skipAt == null) "full" else "skip"
        return saveNode("screen:game", "anim-016-$name-$label")
    }

    private fun reload(save: String) {
        onApp {
            it.game.manualAnimTime = null
            it.loadGame(save)
        }
        rule.waitUntil(20_000) {
            val state = app().game.state.value as? GameUiState.Ready
            state != null && app().game.orders.value.entry != null && app().game.playback.value == null
        }
        // A loaded game opens at its default view; the compared frames are at zoom 1.
        MapTestDriver(rule).waitReady(fitWhole = true)
        settleBoard()
    }

    /**
     * Waits for a board that no longer changes: every tile decoded, no core call, the Ready
     * button enabled and two equal captures in a row.
     */
    private fun waitIdleBoard() {
        MapTestDriver(rule).waitReady()
        rule.waitUntil(20_000) {
            !app().game.orders.value.busy && runCatching {
                rule.onNodeWithTag("btn:ready").fetchSemanticsNode().config.getOrNull(SemanticsProperties.Disabled) == null
            }.getOrDefault(false)
        }
        settleBoard()
        var last = capture("screen:game")
        val until = android.os.SystemClock.uptimeMillis() + 10_000
        while (android.os.SystemClock.uptimeMillis() < until) {
            Thread.sleep(200)
            rule.waitForIdle()
            val next = capture("screen:game")
            if (diffRatio(last, next, tol = 0) == 0f) return
            last = next
        }
        error("board kept changing for 10 s")
    }

    private fun capture(tag: String): Bitmap {
        val raw = rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        return if (raw.config == Bitmap.Config.HARDWARE) raw.copy(Bitmap.Config.ARGB_8888, false) else raw
    }

    /** Writes [a] with every pixel that differs from [b] by more than 8 per channel in magenta. */
    private fun saveDiff(a: Bitmap, b: Bitmap, name: String) {
        val out = a.copy(Bitmap.Config.ARGB_8888, true)
        for (y in 0 until a.height) for (x in 0 until a.width) {
            if (channelDelta(a.getPixel(x, y), b.getPixel(x, y)) > 8) out.setPixel(x, y, AColor.MAGENTA)
        }
        File(TestOutput.dir, "$name.png").outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Lets the Ready button leave its pressed colour before a pixel compare. */
    private fun settleBoard() {
        rule.waitForIdle()
        Thread.sleep(400)
        rule.waitForIdle()
    }

    private fun assertUnitsMatchState() {
        val state = ready().game
        assertEquals(state.units.map { it.province.substringBefore('/') }.toSet(), driver.tags("unit:"))
        assertEquals(state.dislodged.map { it.province.substringBefore('/') }.toSet(), driver.tags("unit-dislodged:"))
    }

    private fun saveNode(tag: String, name: String): Bitmap {
        val raw = rule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        val bmp = if (raw.config == Bitmap.Config.HARDWARE) raw.copy(Bitmap.Config.ARGB_8888, false) else raw
        File(TestOutput.dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    private fun tokenRadius(): Float {
        val v = view()
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val zoom = v.zoom.coerceAtLeast(0.01f)
        return (15f * density * zoom.pow(0.35f) / zoom) / 2f / v.fitScale
    }

    private fun assertWipeEdge(model: MapModel, beforeMs: Int, midMs: Int) {
        setTime(beforeMs)
        val before = saveNode(MAP_TAG, "anim-010-before")
        setTime(midMs)
        val mid = saveNode(MAP_TAG, "anim-010-mid")
        val v = view()
        val left = changedShare(model, before, mid, v, 0.15f, 0.45f)
        val right = changedShare(model, before, mid, v, 0.65f, 0.95f)
        assertTrue("nwy wipe left $left right $right", left > 0.2f && left > right * 3f)
    }

    /** Share of [nwy] pixels in the x fraction band whose colour moved by more than 12 per channel. */
    private fun changedShare(model: MapModel, before: Bitmap, mid: Bitmap, v: MapViewState, from: Float, to: Float): Float {
        val b = model.ownerFillPath("nwy")?.getBounds() ?: return 0f
        var seen = 0
        var moved = 0
        var y = b.top
        while (y <= b.bottom) {
            var x = b.left + b.width * from
            val end = b.left + b.width * to
            while (x <= end) {
                val p = Offset(x, y)
                if (model.provinceAt(p) == "nwy") {
                    seen++
                    if (channelDelta(before.at(v, p), mid.at(v, p)) > 12) moved++
                }
                x += 10f
            }
            y += 10f
        }
        return if (seen == 0) 0f else moved.toFloat() / seen
    }
}

private class Begun(val reports: List<PhaseReportDto>, val model: MapModel, val tl: TurnTimeline)

/** The dislodged disc's offset from its province anchor in map pixels at [view]'s zoom (0.72 tokens). */
private fun dislodgedShift(view: MapViewState): Float {
    val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
    val zoom = view.zoom.coerceAtLeast(0.01f)
    return 15f * density * zoom.pow(0.35f) / zoom * 0.72f / view.fitScale
}

/**
 * [ui] with every token where the turn layer draws it: the product keeps a dislodged token at its
 * province anchor with a shift fraction, and the layer adds that fraction of the live-zoom offset
 * along the province's dislodged direction. The reference [timeline] bakes the offset instead.
 */
private fun drawn(ui: AnimSample, model: MapModel, view: MapViewState): AnimSample {
    val shift = dislodgedShift(view)
    return ui.copy(
        tokens = ui.tokens.map { t ->
            if (t.shift == 0f) t else t.copy(at = t.at + model.dislodgedDirection(t.province) * (shift * t.shift), shift = 0f)
        },
    )
}

private fun timeline(model: MapModel, before: StateDto, reports: List<PhaseReportDto>, view: MapViewState): TurnTimeline {
    val shift = dislodgedShift(view)
    val dislodgedAt: (String) -> Offset? = dislodgedAt@{ node ->
        val at = model.unitAnchor(node) ?: return@dislodgedAt null
        at + model.dislodgedDirection(node) * shift
    }
    return TurnTimeline.from(before, reports, model::unitAnchor, dislodgedAt)
}

private fun holdSources(reports: List<PhaseReportDto>): Set<String> =
    reports.flatMap { it.orders }
        .filter { it.result == "success" && it.order.getOrNull(1) == "Hold" }
        .map { it.order[0].substringBefore('/') }
        .toSet()

private fun List<AnimSample>.near(timeMs: Int): AnimSample = minBy { abs(it.timeMs - timeMs) }

private fun AnimSample.tok(origin: String, nation: String? = null) =
    tokens.firstOrNull { it.origin == origin && (nation == null || it.nation == nation) }
        ?: error("no token $origin $nation among ${tokens.map { it.origin to it.nation }}")

private fun AnimSample.atBase(id: String): Offset? =
    tokens.find { it.origin.substringBefore('/') == id }?.at

private fun between(p: Offset, a: Offset, b: Offset, radius: Float): Boolean {
    val ab = b - a
    val len2 = ab.x * ab.x + ab.y * ab.y
    if (len2 < 1f) return false
    val t = ((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / len2
    if (t !in 0.2f..0.8f) return false
    val proj = Offset(a.x + ab.x * t, a.y + ab.y * t)
    if ((p - proj).getDistance() > 4f) return false
    return (p - a).getDistance() > radius && (p - b).getDistance() > radius
}

private fun southOf(a: Offset, b: Offset, p: Offset): Boolean {
    if (abs(b.x - a.x) < 0.01f) return false
    val lineY = a.y + (b.y - a.y) * ((p.x - a.x) / (b.x - a.x))
    return p.y > lineY + 1f
}

private fun assertNear(message: String, got: Offset, want: Offset, tol: Float) {
    assertTrue("$message got $got want $want", (got - want).getDistance() <= tol)
}

private fun assertSamePicture(where: String, ui: AnimSample, want: AnimSample) {
    assertEquals("$where segment", want.segment, ui.segment)
    assertEquals("$where report", want.reportIndex, ui.reportIndex)
    assertEquals("$where token count", want.tokens.size, ui.tokens.size)
    for (token in want.tokens) {
        val got = ui.tokens.firstOrNull { it.origin == token.origin && it.nation == token.nation && it.dislodged == token.dislodged }
            ?: error("$where missing ${token.origin} ${token.nation} dislodged=${token.dislodged}")
        assertTrue("$where ${token.origin} at ${got.at} want ${token.at}", (got.at - token.at).getDistance() < 1.5f)
        assertTrue("$where ${token.origin} alpha ${got.alpha} want ${token.alpha}", abs(got.alpha - token.alpha) < 0.02f)
    }
    assertEquals("$where bumps", want.bumps.size, ui.bumps.size)
    for (bump in want.bumps) {
        val got = ui.bumps.firstOrNull { it.province == bump.province } ?: error("$where missing bump ${bump.province}")
        assertTrue("$where bump ${bump.province}", abs(got.alpha - bump.alpha) < 0.02f)
    }
    val wantWipes = want.wipes.map { it.province to it.progress }.sortedBy { it.first }
    val gotWipes = ui.wipes.map { it.province to it.progress }.sortedBy { it.first }
    assertEquals("$where wipes", wantWipes, gotWipes)
}

private fun inside(model: MapModel, province: String, xFrac: Float): Offset? {
    val bounds = model.ownerFillPath(province)?.getBounds() ?: return null
    val x = bounds.left + bounds.width * xFrac
    var y = bounds.top
    while (y <= bounds.bottom) {
        val p = Offset(x, y)
        if (model.provinceAt(p) == province) return p
        y += 6f
    }
    return null
}

private fun Bitmap.at(view: MapViewState, p: Offset): Int {
    val v = view.mapToView(p.x, p.y)
    return getPixel(v.x.toInt().coerceIn(0, width - 1), v.y.toInt().coerceIn(0, height - 1))
}

private fun channelDelta(a: Int, b: Int): Int =
    maxOf(abs(AColor.red(a) - AColor.red(b)), abs(AColor.green(a) - AColor.green(b)), abs(AColor.blue(a) - AColor.blue(b)))

/** Fraction of pixels whose channels differ by more than 8. The contract allows 0.1%. */
private fun diffRatio(a: Bitmap, b: Bitmap, tol: Int = 8): Float {
    assertEquals("width", a.width, b.width)
    assertEquals("height", a.height, b.height)
    val pa = IntArray(a.width * a.height)
    val pb = IntArray(b.width * b.height)
    a.getPixels(pa, 0, a.width, 0, 0, a.width, a.height)
    b.getPixels(pb, 0, b.width, 0, 0, b.width, b.height)
    var n = 0
    for (i in pa.indices) {
        if (abs(AColor.red(pa[i]) - AColor.red(pb[i])) > tol ||
            abs(AColor.green(pa[i]) - AColor.green(pb[i])) > tol ||
            abs(AColor.blue(pa[i]) - AColor.blue(pb[i])) > tol
        ) n++
    }
    return n.toFloat() / pa.size
}
