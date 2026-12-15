package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.ui.ResultMark
import io.github.ray.greatpowers.shared.testing.runAt
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The supply-centre signs under the turn results, as drawn: a centre that changed owner is ringed
 * where its sign is (the badge of the unit on it, else its dot), and a unit built in the Winter
 * adjustments carries its centre's badge as on the board.
 */
@OptIn(ExperimentalTestApi::class)
class ResultSignsRenderTest {
    private val model = ShippedMap.model
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun near(a: Color, b: Color, tol: Float = 0.1f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    /** Moves [vp] to [zoom] with map point [at] at the middle of the phone screen. */
    private fun ComposeUiTest.lookAt(vp: MapViewport, zoom: Float, at: Offset) {
        runOnIdle {
            val s = vp.fitScale * zoom
            vp.moveTo(zoom, 800f - at.x * s, 360f - at.y * s)
            vp.settle()
        }
        waitDrawn()
    }

    /**
     * Fall 1904's Retreat part: every centre that changed owner has a unit on it. Its ring in the
     * new owner's colour hugs the unit's badge ([changeRingRadius]): sampled on the ring's left
     * and lower arc, outside the unit's token. Review fix: the ring is cut out of the token and never
     * crosses it, so the token's pixels outside the badge match the same board without the results.
     */
    @Test
    fun aChangedCentreWithAUnitOnItIsRingedAroundItsBadge() = runAt(TestScreen.PHONE) {
        val turn = HistoryTurn(PhaseDto(1904, "Fall", "Movement"), part = 1)
        val layer = turn.layer
        val held = layer.units.associateBy { baseOf(it.province) }
        val changes = layer.centreChanges.filter { it.province in held }
        assertTrue(changes.size >= 4, "Fall 1904 has centres changing hands under units: ${layer.centreChanges}")
        val board = turn.state.copy(units = layer.units, dislodged = layer.retreating, supplyCenters = layer.centres)
        var results by mutableStateOf<ResultsLayer?>(layer)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val missed = mutableListOf<String>()
        val crossed = mutableListOf<String>()
        var compared = 0
        for (c in changes) {
            val anchor = model.unitAnchor(held.getValue(c.province).province)!!
            lookAt(vp, 3f, anchor)
            results = layer
            waitDrawn()
            val shot = onRoot().captureToImage().toPixelMap()
            results = null
            waitDrawn()
            val plain = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val grow = view.zoom.pow(PieceSizes.GROWTH)
            val token = PieceSizes.TOKEN_DP * density * grow
            val at = view.mapToView(anchor.x, anchor.y)
            val badge = scBadgeCentre(at, token)
            val badgeR = scBadgeRadius(PieceSizes.MARK_DP * density * grow, own = layer.centres[c.province] == board.human)
            // The ring's middle, as in [changeRingRadius] but worked out here: a gap of 0.3 line widths
            // off the badge, a 0.3 dark edge, half the 2.5 dp line.
            val r = badgeR + 1.1f * 2.5f * density
            val colour = markColour(model, c.to)
            var hits = 0
            var samples = 0
            for (k in 0..12) {
                val t = PI / 2 + PI * 0.75 * k / 12
                val p = badge + Offset(cos(t).toFloat(), sin(t).toFloat()) * r
                if (abs(p.x - at.x) < token * 0.55f && abs(p.y - at.y) < token * 0.55f) continue
                samples++
                if (near(shot[p.x.toInt(), p.y.toInt()], colour)) hits++
            }
            if (samples < 6 || hits < samples * 0.6f) missed += "${c.province} ${c.from}->${c.to}: $hits/$samples"
            // Inside the token, off its badge and off any dislodged unit's disc (magenta under the results).
            val discs = layer.retreating.mapNotNull { d -> dislodgedCenter(model, d.province, 1f, token / view.fitScale / view.zoom)?.let { view.mapToView(it.x, it.y) } }
            val disc = token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f) + 2f
            val half = (token * 0.42f).toInt()
            var differ = 0
            var inside = 0
            for (dy in -half..half) for (dx in -half..half) {
                val p = at + Offset(dx.toFloat(), dy.toFloat())
                if ((p - badge).getDistance() < badgeR + 2f || discs.any { (p - it).getDistance() < disc }) continue
                inside++
                if (!near(shot[p.x.toInt(), p.y.toInt()], plain[p.x.toInt(), p.y.toInt()], 0.05f)) differ++
            }
            compared += inside
            if (inside < half * half || differ > inside / 50) crossed += "${c.province} ${c.from}->${c.to}: $differ of $inside token px differ"
        }
        assertTrue(missed.isEmpty() && crossed.isEmpty(), "no ring around the badge: $missed; the ring crosses the token: $crossed")
        assertTrue(compared > 1000, "token pixels compared: $compared")
    }

    /**
     * At the phone's farthest zoom and where a game opens, the ring of a centre that changed
     * owner under a unit stays at least half visible among the neighbouring tokens (13 of 25
     * ways out from its badge show its line or its paper casing), and its own token's pixels off
     * the badge stay as on the board: a fleet's disc and an army's shield, a little inside their
     * outlines. Every Fall of the test game, its Movement and Retreat parts; each ring alone, no lines.
     */
    @Test
    fun aChangeRingStaysHalfVisibleAmongTheTokens() = changeRingsStayHalfVisible(
        model,
        (1901..1904).flatMap { y -> listOf(0, 1).map { part -> HistoryTurn(PhaseDto(y, "Fall", "Movement"), part).let { RingScene("$y part $part", it.layer, it.state) } } },
    )

    /** The same on the Ancient Mediterranean bot game: every Fall, its Movement and Retreat parts. */
    @Test
    fun aChangeRingStaysHalfVisibleAmongTheTokensOnTheAncientMediterranean() = changeRingsStayHalfVisible(
        AmBotGame.model,
        AmBotGame.seasons.filter { it.startsWith("Fall") }.flatMap { s -> listOf(0, 1).map { part -> AmBotGame.Turn(s, part).let { RingScene("$s part $part", it.layer, it.state) } } },
    )

    /** A turn part for [changeRingsStayHalfVisible]: its [layer] over [state]. */
    private class RingScene(val name: String, val layer: ResultsLayer, val state: StateDto)

    private fun changeRingsStayHalfVisible(model: MapModel, all: List<RingScene>) = runAt(TestScreen.PHONE) {
        val scenes = all.map { it.layer.copy(marks = emptyList(), destroyed = emptyList()) to it }
            .filter { (layer, _) -> layer.centreChanges.any { c -> layer.units.any { baseOf(it.province) == c.province } } }
        assertTrue(scenes.size >= 3, "Falls with centres changing hands under units: ${scenes.size}")
        val vp = MapViewport(model.width, model.height)
        var board by mutableStateOf(scenes.first().second.state)
        var results by mutableStateOf<ResultsLayer?>(null)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val hidden = mutableListOf<String>()
        val crossed = mutableListOf<String>()
        var rings = 0
        for ((layer, turn) in scenes) {
            board = turn.state.copy(units = layer.units, dislodged = layer.retreating, supplyCenters = layer.centres)
            val held = layer.units.associateBy { baseOf(it.province) }
            for (c in layer.centreChanges.filter { it.province in held }) for (zoom in listOf(MapViewport.MIN_ZOOM, 1600f / model.width * model.height / 720f)) {
                val anchor = model.unitAnchor(held.getValue(c.province).province)!!
                lookAt(vp, zoom, anchor)
                // This ring alone: a neighbour's ring may cross this token, as it crosses others.
                results = layer.copy(centreChanges = listOf(c))
                waitDrawn()
                val shot = onRoot().captureToImage().toPixelMap()
                results = null
                waitDrawn()
                val plain = onRoot().captureToImage().toPixelMap()
                val view = vp.current()
                val grow = view.zoom.pow(PieceSizes.GROWTH)
                val token = PieceSizes.TOKEN_DP * density * grow
                val at = view.mapToView(anchor.x, anchor.y)
                val badge = scBadgeCentre(at, token)
                val badgeR = scBadgeRadius(PieceSizes.MARK_DP * density * grow, own = layer.centres[c.province] == board.human)
                // The ring's middle: a gap of 0.3 line widths off the badge, a 0.3 dark edge, half the
                // line; and the middle of its 1 dp paper casing past the outer dark edge.
                val r = badgeR + 1.1f * 2.5f * density
                val casing = r + (0.5f * 2.5f + 0.75f + 0.5f) * density
                fun onScreen(p: Offset) = p.x >= 0f && p.y >= 0f && p.x < shot.width && p.y < shot.height
                val ways = (0 until 25).map { k ->
                    val t = 2.0 * PI * k / 25
                    Offset(cos(t).toFloat(), sin(t).toFloat())
                }.filter { onScreen(badge + it * casing) }
                // A centre at the map's edge shows part of its ring on the screen only.
                if (ways.size < 20) continue
                // A way shows the ring when its line or its casing differs from the board: over a
                // token of the ring's colour the casing outlines it.
                fun differs(p: Offset) = !near(shot[p.x.toInt(), p.y.toInt()], plain[p.x.toInt(), p.y.toInt()], 0.1f)
                val points = ways
                val shown = ways.count { differs(badge + it * r) || differs(badge + it * casing) }
                rings++
                val name = "${turn.name} ${c.province} at zoom ${view.zoom}"
                if (shown * 2 < points.size) hidden += "$name: $shown of ${points.size}"
                // Its own token, off its badge, a pixel or two inside its outline: the ring passes under it.
                val fleet = held.getValue(c.province).type == "Fleet"
                fun onToken(d: Offset): Boolean {
                    val u = d.x / (token / 2f)
                    val v = d.y / (token / 2f)
                    if (fleet) return u * u + v * v < 0.85f * 0.85f
                    val half = if (v < 0.06f) 0.74f else 0.74f * (1f - (v - 0.06f) / 0.94f)
                    return v > -0.78f && abs(u) < half
                }
                val half = (token / 2f).toInt()
                var differ = 0
                var inside = 0
                for (dy in -half..half) for (dx in -half..half) {
                    val d = Offset(dx.toFloat(), dy.toFloat())
                    val p = at + d
                    if (!onToken(d) || (p - badge).getDistance() < badgeR + 2f || !onScreen(p)) continue
                    inside++
                    if (!near(shot[p.x.toInt(), p.y.toInt()], plain[p.x.toInt(), p.y.toInt()], 0.05f)) differ++
                }
                if (differ > inside / 50) crossed += "$name: $differ of $inside token px"
            }
        }
        println("CHANGE RINGS ${model.mapId}: $rings checked, ${hidden.size} hidden, ${crossed.size} crossed")
        assertTrue(rings >= 8, "rings checked: $rings")
        assertTrue(hidden.isEmpty() && crossed.isEmpty(), "rings hidden by tokens: $hidden; rings over their own token: $crossed")
    }

    /**
     * Winter 1901: each unit built on a supply centre carries that centre's badge, drawn as on the
     * board (the same board without the results): inside each badge the pixels match.
     */
    @Test
    fun aBuildInTheWinterResultsCarriesItsCentresBadgeAsOnTheBoard() = runAt(TestScreen.PHONE) {
        val turn = HistoryTurn(PhaseDto(1901, "Fall", "Movement"), part = 2)
        val layer = turn.layer
        assertEquals("Adjustment", turn.view.report.phase.type)
        val sc = model.scAnchors()
        val builds = layer.marks.filter { it.order.getOrNull(1) == "Build" && baseOf(it.order[0]) in sc }
        assertTrue(builds.size >= 8, "Winter 1901 builds on home centres: ${builds.map { it.order }}")
        val board = turn.state.copy(units = layer.units, supplyCenters = layer.centres)
        var results by mutableStateOf<ResultsLayer?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val off = mutableListOf<String>()
        for (b in builds) {
            val anchor = model.unitAnchor(b.order[0])!!
            lookAt(vp, 3f, anchor)
            results = null
            waitDrawn()
            val plain = onRoot().captureToImage().toPixelMap()
            results = layer
            waitDrawn()
            val shown = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val grow = view.zoom.pow(PieceSizes.GROWTH)
            val badge = scBadgeCentre(view.mapToView(anchor.x, anchor.y), PieceSizes.TOKEN_DP * density * grow)
            // The player's own centres have the wider badge with a light ring: the results know the player.
            val own = layer.centres[baseOf(b.order[0])] == board.human
            val r = scBadgeRadius(PieceSizes.MARK_DP * density * grow, own) * 0.9f
            // The board's badge comes from a baked stamp, this one is drawn as paths: their edges
            // differ by up to 0.15 a channel. A silhouette over the badge differs by far more.
            val diff = differing(plain, shown, badge, r, tol = 0.3f)
            if (diff.first > diff.second * 0.03f) off += "${b.order}: ${diff.first}/${diff.second} px differ"
        }
        assertTrue(builds.any { layer.centres[baseOf(it.order[0])] == board.human }, "the player builds in Winter 1901")
        assertTrue(off.isEmpty(), "built units without their board badge: $off")
    }

    /**
     * Winter 1901 for a colour-blind player: a built unit's silhouette leaves its power's mark
     * (top right of the token) as on the board without the results.
     */
    @Test
    fun aBuildKeepsItsPowersMarkForColourBlindPlayers() = runAt(TestScreen.PHONE) {
        val turn = HistoryTurn(PhaseDto(1901, "Fall", "Movement"), part = 2)
        val layer = turn.layer
        val builds = layer.marks.filter { it.order.getOrNull(1) == "Build" }
        val board = turn.state.copy(units = layer.units, supplyCenters = layer.centres)
        var results by mutableStateOf<ResultsLayer?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results, colorBlind = true) }
        waitDrawn()
        val density = TestScreen.PHONE.density.density
        val off = mutableListOf<String>()
        for (b in builds.take(4)) {
            val anchor = model.unitAnchor(b.order[0])!!
            lookAt(vp, 3f, anchor)
            results = null
            waitDrawn()
            val plain = onRoot().captureToImage().toPixelMap()
            results = layer
            waitDrawn()
            val shown = onRoot().captureToImage().toPixelMap()
            val view = vp.current()
            val half = PieceSizes.TOKEN_DP * density * view.zoom.pow(PieceSizes.GROWTH) / 2f
            val mark = view.mapToView(anchor.x, anchor.y) + Offset(0.8f, -0.8f) * half
            val diff = differing(plain, shown, mark, 0.6f * half * 0.9f, tol = 0.3f)
            if (diff.first > diff.second * 0.05f) off += "${b.order}: ${diff.first}/${diff.second} px differ"
        }
        assertTrue(off.isEmpty(), "built units that hide their power's mark: $off")
    }

    /**
     * A build that failed adds no unit: the results draw no silhouette and no badge there, and the
     * centre looks as on the board without the results.
     */
    @Test
    fun aFailedBuildDrawsNoUnitAndNoBadge() = runAt(TestScreen.PHONE) {
        val start = ShippedMap.start
        val board = start.copy(units = start.units.filter { baseOf(it.province) != "lon" })
        val layer = ResultsLayer(board.units, emptyList(), board.supplyCenters, listOf(ResultMark(listOf("lon", "Build", "Army"), "England", "failure", true)), emptyList())
        assertTrue(layer.marks.single().failed)
        var results by mutableStateOf<ResultsLayer?>(null)
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results) }
        waitDrawn()
        val anchor = model.unitAnchor("lon")!!
        lookAt(vp, 3f, anchor)
        val plain = onRoot().captureToImage().toPixelMap()
        results = layer
        waitDrawn()
        val shown = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val token = PieceSizes.TOKEN_DP * TestScreen.PHONE.density.density * view.zoom.pow(PieceSizes.GROWTH)
        val diff = differing(plain, shown, view.mapToView(anchor.x, anchor.y), token * 0.9f, tol = 0.1f)
        assertEquals(0, diff.first, "the failed build in London changed ${diff.first} of ${diff.second} px")
    }

    /** Pixels that differ by more than [tol] a channel between [a] and [b] inside the disc at [c] of radius [r], and the pixels checked. */
    private fun differing(a: PixelMap, b: PixelMap, c: Offset, r: Float, tol: Float): Pair<Int, Int> {
        var n = 0
        var bad = 0
        val ri = r.toInt()
        for (y in -ri..ri) for (x in -ri..ri) {
            if (x * x + y * y > r * r) continue
            val px = (c.x + x).toInt()
            val py = (c.y + y).toInt()
            if (px !in 0 until a.width || py !in 0 until a.height) continue
            n++
            if (!near(a[px, py], b[px, py], tol)) bad++
        }
        return bad to n
    }
}
