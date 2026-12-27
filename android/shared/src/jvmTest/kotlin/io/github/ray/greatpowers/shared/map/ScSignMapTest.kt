package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.anim.TurnTimeline
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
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
 * The supply-centre signs on the real map ([MapView], [TurnPieces], [OrderMarks]), from pixels of
 * the 1901 start on a PHONE screen: the badges are where they belong, stay off other provinces'
 * tokens, and an occupied centre shows no dot.
 */
@OptIn(ExperimentalTestApi::class)
class ScSignMapTest {
    private val model = ShippedMap.model
    private val start = ShippedMap.start
    private val pxPerDp = TestScreen.PHONE.density.density
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun near(a: Color, b: Color, tol: Float = 0.08f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    private fun PixelMap.at(p: Offset): Color = this[p.x.toInt().coerceIn(0, width - 1), p.y.toInt().coerceIn(0, height - 1)]

    private fun around(c: Offset, r: Float, n: Int = 8) = (0 until n).map { k ->
        val t = 2.0 * PI * k / n
        c + Offset(cos(t).toFloat() * r, sin(t).toFloat() * r)
    }

    /**
     * Whether a badge of a centre owned by [owner] shows at [c] with dots of [dot] radius: the
     * white centre dot, the owner's colour around it, and outside the mark's edge the paper (a
     * plain badge) or the white ring ([own]).
     */
    private fun PixelMap.badgeAt(c: Offset, dot: Float, owner: Color, own: Boolean): Boolean {
        val m = dot * PieceSizes.BADGE_MARK
        val centre = near(at(c), Color.White)
        val fill = around(c, 0.5f * m).count { near(at(it), owner) } >= 6
        val edge = around(c, 1.1f * m).count { near(at(it), if (own) Color.White else MapPaper, 0.06f) } >= 6
        return centre && fill && edge
    }

    /** Renders [board] (with [orders]) on a PHONE screen with blank tiles, once the tiles are in. */
    private fun ComposeUiTest.render(board: androidx.compose.runtime.MutableState<StateDto>, vp: MapViewport, orders: List<List<String>> = emptyList(), model: MapModel = this@ScSignMapTest.model) {
        setContent { MapView(model, board.value, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders) }
        settle()
    }

    private fun ComposeUiTest.settle(): PixelMap {
        waitUntil(timeoutMillis = 20_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
        return onRoot().captureToImage().toPixelMap()
    }

    /** Token width and dot radius on screen at [view]'s zoom. */
    private fun sizes(view: MapViewState): Pair<Float, Float> {
        val grow = view.zoom.pow(PieceSizes.GROWTH)
        return PieceSizes.TOKEN_DP * pxPerDp * grow to PieceSizes.MARK_DP * pxPerDp * grow
    }

    private fun base(u: UnitDto) = u.province.substringBefore('/')

    /**
     * Start units of another power than the human's whose badge lies clear of every other token
     * and every empty-centre dot of [board], so nothing else is drawn there.
     */
    private fun clearBadges(board: StateDto, view: MapViewState): List<UnitDto> {
        val (token, dot) = sizes(view)
        val outer = dot * PieceSizes.BADGE_OUTER
        val units = board.units.associateWith { view.mapToView(model.unitAnchor(it.province)!!.x, model.unitAnchor(it.province)!!.y) }
        val occupied = board.units.map { base(it) }.toSet()
        val dots = model.scAnchors().filterKeys { it !in occupied }.values.map { view.mapToView(it.x, it.y) }
        return board.units.filter { u ->
            val b = scBadgeCentre(units.getValue(u), token)
            board.supplyCenters[base(u)] != board.human &&
                units.none { (o, at) -> o != u && (at - b).getDistance() < token * 0.8f + outer + 2f } &&
                dots.none { (it - b).getDistance() < dot * PieceSizes.MARK_OWN + outer + 2f }
        }
    }

    /** Review fix: the real map draws each badge at its token's bottom-left, in the owner's colour. */
    @Test
    fun theMapDrawsTheStartBadgesAtTheTokensBottomLeft() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        render(mutableStateOf(start), vp)
        val shot = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val (token, dot) = sizes(view)
        val picked = clearBadges(start, view).take(3)
        assertTrue(picked.size == 3, "three start badges clear of other pieces: $picked")
        for (u in picked) {
            val a = model.unitAnchor(u.province)!!
            val b = scBadgeCentre(view.mapToView(a.x, a.y), token)
            val owner = model.powerColors.getValue(start.supplyCenters.getValue(base(u)))
            assertTrue(shot.badgeAt(b, dot, owner, own = false), "no badge of ${u.province} at $b")
        }
    }

    /** Review fix: a turn frame draws the badges of standing tokens and of a token in mid-move. */
    @Test
    fun aTurnFrameDrawsTheBadgesOfStandingAndMovingTokens() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height).apply { resize(TestScreen.PHONE.size.width, TestScreen.PHONE.size.height) }
        val report = PhaseReportDto(
            phase = start.phase,
            moves = listOf(MoveDto("lvp", "wal", "England", "Army")),
            orders = emptyList(), bounces = emptyList(), dislodged = emptyList(),
            retreats = emptyList(), disbanded = emptyList(), built = emptyList(),
            scChanges = emptyList(), botThinkMs = emptyMap(),
        )
        val timeline = TurnTimeline(listOf(report), start.units, emptyList(), model::unitAnchor, model::unitAnchor)
        val from = model.unitAnchor("lvp")!!
        val to = model.unitAnchor("wal")!!
        val mid = (0..10_000 step 20).first { ms ->
            val t = timeline.sample(ms).tokens.first { it.origin == "lvp" }.at
            (t - from).getDistance() > 0.4f * (to - from).getDistance() && (t - to).getDistance() > 0.4f * (to - from).getDistance()
        }
        setContent {
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize()) { drawRect(Color.White) }
                TurnPieces(model, timeline, { mid }, vp, Modifier.fillMaxSize(), owners = start.supplyCenters, human = start.human)
            }
        }
        waitForIdle()
        val shot = onRoot().captureToImage().toPixelMap()
        val fit = vp.fitScale
        val token = PieceSizes.TOKEN_DP * pxPerDp
        val dot = PieceSizes.MARK_DP * pxPerDp
        val moving = timeline.sample(mid).tokens.first { it.origin == "lvp" }
        assertTrue(shot.badgeAt(scBadgeCentre(moving.at * fit, token), dot, model.powerColors.getValue("England"), own = true), "no badge on the moving lvp token")
        for (p in listOf("par", "mos")) {
            val b = scBadgeCentre(model.unitAnchor(p)!! * fit, token)
            assertTrue(shot.badgeAt(b, dot, model.powerColors.getValue(start.supplyCenters.getValue(p)), own = false), "no badge of $p in the frame")
        }
    }

    /**
     * A crowded board: units on the neighbours of centres, where a badge at the bottom-left of
     * its token reaches over the next token (edi→cly, bel→pic, hol→bel, ven→tus, mar→gol...).
     */
    private val crowd: StateDto by lazy {
        start.copy(
            units = start.units + listOf(
                UnitDto("cly", "France", "Army"),
                UnitDto("bel", "Germany", "Army"),
                UnitDto("pic", "France", "Army"),
                UnitDto("hol", "England", "Army"),
                UnitDto("tus", "Austria", "Army"),
                UnitDto("gol", "Italy", "Fleet"),
                UnitDto("bul/ec", "Russia", "Fleet"),
                UnitDto("wal", "Germany", "Army"),
            ),
        )
    }

    private val bodies = HashMap<Pair<String, Float>, PixelMap>()

    /** A token of [type] and width [token] drawn alone at the centre of a transparent square. */
    private fun body(type: String, token: Float): PixelMap = bodies.getOrPut(type to token) {
        val n = (token * 1.6f).toInt() / 2 * 2
        val image = ImageBitmap(n, n)
        CanvasDrawScope().draw(UNIT_DENSITY, LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(image), Size(n.toFloat(), n.toFloat())) {
            drawUnitToken(type, Offset(n / 2f, n / 2f), token, Color.Red)
        }
        image.toPixelMap()
    }

    /**
     * True when screen point [p] is inside the body of a token of width [token] at [c]: its drawn
     * pixels, two pixels in from their edge (so a sub-pixel offset and the edge's blend stay out).
     */
    private fun inCore(p: Offset, c: Offset, token: Float, type: String): Boolean {
        val m = body(type, token)
        val x = (p.x - c.x + m.width / 2f).toInt()
        val y = (p.y - c.y + m.height / 2f).toInt()
        for (dy in -2..2) for (dx in -2..2) {
            val u = x + dx
            val v = y + dy
            if (u !in 0 until m.width || v !in 0 until m.height || m[u, v].alpha < 0.99f) return false
        }
        return true
    }

    /** A token on the screen: its [name], centre, unit kind and its centre's badge radius (0: none). */
    private class Piece(val name: String, val at: Offset, val type: String, val badge: Float)

    /** The pieces of [units] on screen at [view] ([screen]: map pixels to screen), badges for [owners] and [human]. */
    private fun pieces(units: List<UnitDto>, owners: Map<String, String>, human: String, dot: Float, screen: (Offset) -> Offset): List<Piece> {
        val scs = model.scAnchors()
        return units.map { u ->
            val own = owners[base(u)] == human
            Piece(u.province, screen(model.unitAnchor(u.province)!!), u.type, if (base(u) in scs) scBadgeRadius(dot, own) else 0f)
        }
    }

    /** The pairs (badge holder, other piece) where the holder's badge disc reaches the other's body. */
    private fun reaching(pieces: List<Piece>, token: Float): List<Pair<Piece, Piece>> = buildList {
        for (i in pieces) {
            if (i.badge <= 0f) continue
            val b = scBadgeCentre(i.at, token)
            val r = i.badge
            for (j in pieces) {
                if (j === i) continue
                val hit = (-r.toInt()..r.toInt()).any { dx ->
                    (-r.toInt()..r.toInt()).any { dy -> dx * dx + dy * dy < (r - 1f) * (r - 1f) && inCore(b + Offset(dx.toFloat(), dy.toFloat()), j.at, token, j.type) }
                }
                if (hit) add(i to j)
            }
        }
    }

    /**
     * Compares the body of each token under another piece's badge in [shot] with [reference], a
     * draw without the badge holders ([offenders]). Left out: the holder's own token, every dot
     * ([dots]) and the token's own badge, which change with the holder. Returns the pixels
     * compared and the pairs that differ.
     */
    private fun foreignBadgePixels(pairs: List<Pair<Piece, Piece>>, shot: PixelMap, reference: PixelMap, token: Float, dot: Float, dots: List<Offset>): Pair<Int, List<String>> {
        val offenders = pairs.map { it.first.name }.toSet()
        var compared = 0
        val covered = mutableListOf<String>()
        for ((i, j) in pairs) {
            if (j.name in offenders) continue
            val b = scBadgeCentre(i.at, token)
            val r = i.badge
            val jBadge = scBadgeCentre(j.at, token)
            var differ = 0
            var worst = 0f
            for (dx in -r.toInt()..r.toInt()) for (dy in -r.toInt()..r.toInt()) {
                if (dx * dx + dy * dy >= (r - 1f) * (r - 1f)) continue
                val p = b + Offset(dx.toFloat(), dy.toFloat())
                if (!inCore(p, j.at, token, j.type)) continue
                if (abs(p.x - i.at.x) < token * 0.5f + 2f && abs(p.y - i.at.y) < token * 0.56f + 2f) continue
                if (dots.any { (it - p).getDistance() < dot * PieceSizes.MARK_OWN + 2f }) continue
                if ((p - jBadge).getDistance() < scBadgeRadius(dot, true) + 2f) continue
                compared++
                // 0.12: the order layer draws a token again as paths, the pieces layer from its stamp.
                if (!near(shot.at(p), reference.at(p), 0.12f)) differ++
                val a = shot.at(p)
                val z = reference.at(p)
                worst = maxOf(worst, abs(a.red - z.red), abs(a.green - z.green), abs(a.blue - z.blue))
            }
            if (differ > 0) covered += "${i.name}→${j.name} $differ px, worst $worst"
        }
        return compared to covered
    }

    /**
     * Review fix: a badge never draws over another province's token. On the crowded board at
     * [zoom] (1×: the whole map; else the west at that zoom), every pixel of a token's body under a
     * foreign badge looks the same as on the board without the badge's unit.
     */
    private fun noBadgeOverAForeignToken(zoom: Float, first: StateDto = crowd) = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = mutableStateOf(first)
        render(board, vp)
        if (first != crowd) {
            board.value = crowd
            settle()
        }
        if (zoom != 1f) {
            val lvp = model.unitAnchor("lvp")!!
            runOnIdle { vp.moveTo(zoom, 340f - lvp.x * vp.fitScale * zoom, 210f - lvp.y * vp.fitScale * zoom); vp.settle() }
        }
        val shot = settle()
        val view = vp.current()
        val (token, dot) = sizes(view)
        val pairs = reaching(pieces(crowd.units, crowd.supplyCenters, crowd.human, dot) { view.mapToView(it.x, it.y) }, token)
        val offenders = pairs.map { it.first.name }.toSet()
        assertTrue(pairs.any { it.second.name !in offenders }, "the crowded board has badges reaching foreign tokens at ${zoom}x")
        board.value = crowd.copy(units = crowd.units.filter { it.province !in offenders })
        val reference = settle()
        val dots = model.scAnchors().values.map { view.mapToView(it.x, it.y) }
        val (compared, covered) = foreignBadgePixels(pairs, shot, reference, token, dot, dots)
        // Close up the pieces reach less: at 2.2x only a sliver of cly lies under edi's badge.
        assertTrue(compared >= 8, "token pixels under foreign badges compared at ${zoom}x: $compared, pairs ${pairs.map { "${it.first.name}→${it.second.name}" }}")
        assertTrue(covered.isEmpty(), "badges over other provinces' tokens at ${zoom}x: $covered")
    }

    @Test
    fun noBadgeDrawsOverAnotherProvincesToken() = noBadgeOverAForeignToken(1f)

    @Test
    fun noBadgeDrawsOverAnotherProvincesTokenAt22x() = noBadgeOverAForeignToken(2.2f)

    /** The tokens drawn again follow the board: the opening board first, then the crowded one. */
    @Test
    fun noBadgeDrawsOverAnotherProvincesTokenAfterTheBoardChanges() = noBadgeOverAForeignToken(1f, first = start)

    /**
     * The tokens drawn again follow the farthest zoom: the game screen swaps in a table viewport
     * (farthest zoom 0.9) on the same board and screen, where badges reach tokens they miss at 1.0.
     */
    @Test
    fun noBadgeDrawsOverAnotherProvincesTokenOnATable() = runAt(TestScreen.PHONE) {
        // With the shared centre position, Kiel's badge reaches Ruhr only at 0.9×.
        val tableCrowd = crowd.copy(units = crowd.units + UnitDto("ruh", "Germany", "Army"))
        val vp = mutableStateOf(MapViewport(model.width, model.height))
        val board = mutableStateOf(tableCrowd)
        setContent { MapView(model, board.value, Modifier.fillMaxSize(), viewport = vp.value, tileLoader = blankTiles) }
        settle()
        vp.value = MapViewport(model.width, model.height, table = true)
        val shot = settle()
        val view = vp.value.current()
        assertEquals(MapViewport.TABLE_MIN_ZOOM, view.zoom)
        fun pairsAt(v: MapViewState): List<Pair<Piece, Piece>> {
            val (token, dot) = sizes(v)
            return reaching(pieces(tableCrowd.units, tableCrowd.supplyCenters, tableCrowd.human, dot) { v.mapToView(it.x, it.y) }, token)
        }
        val pairs = pairsAt(view)
        val names = { ps: List<Pair<Piece, Piece>> -> ps.map { "${it.first.name}→${it.second.name}" }.toSet() }
        assertTrue((names(pairs) - names(pairsAt(view.copy(zoom = 1f)))).isNotEmpty(), "badges that reach a token at 0.9 only: ${names(pairs)}")
        val offenders = pairs.map { it.first.name }.toSet()
        board.value = tableCrowd.copy(units = tableCrowd.units.filter { it.province !in offenders })
        val reference = settle()
        val (token, dot) = sizes(view)
        val dots = model.scAnchors().values.map { view.mapToView(it.x, it.y) }
        val (compared, covered) = foreignBadgePixels(pairs, shot, reference, token, dot, dots)
        assertTrue(compared >= 8, "token pixels under foreign badges compared: $compared")
        assertTrue(covered.isEmpty(), "badges over other provinces' tokens on a table: $covered")
    }

    /**
     * A token drawn again over a badge comes with its own badge in its centre's current owner:
     * Holland's badge reaches the army in Belgium, and Belgium changes hands on the same units:
     * the fill of Belgium's badge shows the new owner's colour.
     */
    @Test
    fun aBadgeDrawnAgainTakesItsCentresNewOwner() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = mutableStateOf(crowd)
        render(board, vp)
        val view = vp.current()
        val (token, dot) = sizes(view)
        fun screen(p: Offset) = view.mapToView(p.x, p.y)
        val pairs = reaching(pieces(crowd.units, crowd.supplyCenters, crowd.human, dot, ::screen), token)
        assertTrue(pairs.any { it.first.name == "hol" && it.second.name == "bel" }, "Holland's badge reaches Belgium: ${pairs.map { "${it.first.name}→${it.second.name}" }}")
        val bel = scBadgeCentre(screen(model.unitAnchor("bel")!!), token)
        for (owner in listOf("France", "Russia")) {
            board.value = crowd.copy(supplyCenters = crowd.supplyCenters + ("bel" to owner))
            val shot = settle()
            // Picardy's token, drawn again over Belgium's badge, hides part of its fill.
            val fill = around(bel, 0.5f * dot * PieceSizes.BADGE_MARK, 16).count { near(shot.at(it), model.powerColors.getValue(owner)) }
            assertTrue(fill >= 5, "Belgium's badge shows $owner's colour at $fill of 16 points")
        }
    }

    /**
     * The tokens drawn again follow the map's size: a board laid out on a screen four times as
     * large, where no badge reaches another token, then on the phone, where they do.
     */
    @Test
    fun noBadgeDrawsOverAnotherProvincesTokenAfterAResize() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = mutableStateOf(start)
        val large = mutableStateOf(true)
        setContent {
            Box(Modifier.fillMaxSize()) {
                val size = if (large.value) Modifier.requiredSize((1600 * 4 / pxPerDp).dp, (720 * 4 / pxPerDp).dp) else Modifier.fillMaxSize()
                MapView(model, board.value, size, viewport = vp, tileLoader = blankTiles)
            }
        }
        settle()
        // The crowded board laid out large, then the phone's size.
        board.value = crowd
        settle()
        large.value = false
        val shot = settle()
        val view = vp.current()
        val (token, dot) = sizes(view)
        val pairs = reaching(pieces(crowd.units, crowd.supplyCenters, crowd.human, dot) { view.mapToView(it.x, it.y) }, token)
        val offenders = pairs.map { it.first.name }.toSet()
        assertTrue(pairs.any { it.second.name !in offenders }, "the crowded board has badges reaching foreign tokens")
        board.value = crowd.copy(units = crowd.units.filter { it.province !in offenders })
        val reference = settle()
        val dots = model.scAnchors().values.map { view.mapToView(it.x, it.y) }
        val (compared, covered) = foreignBadgePixels(pairs, shot, reference, token, dot, dots)
        assertTrue(compared >= 8, "token pixels under foreign badges compared: $compared")
        assertTrue(covered.isEmpty(), "badges over other provinces' tokens after a resize: $covered")
    }

    /** Review fix: the same in a frozen turn frame of the crowded board ([TurnPieces]). */
    @Test
    fun noBadgeDrawsOverAnotherProvincesTokenInATurnFrame() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height).apply { resize(TestScreen.PHONE.size.width, TestScreen.PHONE.size.height) }
        fun timeline(units: List<UnitDto>): TurnTimeline {
            val moves = if (units.any { it.province == "mos" }) listOf(MoveDto("mos", "ukr", "Russia", "Army")) else emptyList()
            val report = PhaseReportDto(
                phase = start.phase, moves = moves, orders = emptyList(), bounces = emptyList(), dislodged = emptyList(),
                retreats = emptyList(), disbanded = emptyList(), built = emptyList(), scChanges = emptyList(), botThinkMs = emptyMap(),
            )
            return TurnTimeline(listOf(report), units, emptyList(), model::unitAnchor, model::unitAnchor)
        }
        val shown = mutableStateOf(timeline(crowd.units))
        setContent {
            Box(Modifier.fillMaxSize()) {
                Canvas(Modifier.fillMaxSize()) { drawRect(Color.White) }
                TurnPieces(model, shown.value, { 400 }, vp, Modifier.fillMaxSize(), owners = crowd.supplyCenters, human = crowd.human)
            }
        }
        waitForIdle()
        val shot = onRoot().captureToImage().toPixelMap()
        val fit = vp.fitScale
        val token = tokenContentPx(PieceSizes.TOKEN_DP * pxPerDp, vp.zoom)
        val dot = tokenContentPx(PieceSizes.MARK_DP * pxPerDp, vp.zoom)
        // At 400 ms the mos army is under way; the crowded west stands still.
        val standing = crowd.units.filter { it.province != "mos" }
        val pairs = reaching(pieces(standing, crowd.supplyCenters, crowd.human, dot) { it * fit }, token)
        val offenders = pairs.map { it.first.name }.toSet()
        assertTrue(pairs.any { it.second.name !in offenders }, "the frame has badges reaching foreign tokens")
        runOnIdle { shown.value = timeline(crowd.units.filter { it.province !in offenders }) }
        waitForIdle()
        val reference = onRoot().captureToImage().toPixelMap()
        val dots = model.scAnchors().values.map { it * fit }
        val (compared, covered) = foreignBadgePixels(pairs, shot, reference, token, dot, dots)
        assertTrue(compared > 30, "token pixels under foreign badges compared: $compared")
        assertTrue(covered.isEmpty(), "badges over other provinces' tokens in the frame: $covered")
    }

    /**
     * Review fix: the badge of a pending build stays under a neighbour's token. Builds at edi and
     * hol on the crowded board: their badges reach cly and bel; those tokens look as without the builds.
     */
    @Test
    fun aBuildBadgeStaysUnderANeighboursToken() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val builds = listOf(listOf("edi", "Build", "Fleet"), listOf("hol", "Build", "Army"))
        val units = crowd.units.filter { it.province !in setOf("edi", "hol") }
        val owners = crowd.supplyCenters + ("hol" to "England")
        val orders = mutableStateOf(builds)
        val board = crowd.copy(units = units, supplyCenters = owners)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders.value) }
        val shot = settle()
        val view = vp.current()
        val (token, dot) = sizes(view)
        fun screen(p: Offset) = view.mapToView(p.x, p.y)
        val buildPieces = builds.map { o -> Piece(o[0], screen(model.unitAnchor(o[0])!!), o[2], scBadgeRadius(dot, own = true)) }
        val pairs = reaching(buildPieces + pieces(units, owners, crowd.human, dot, ::screen), token).filter { it.first in buildPieces }
        assertTrue(pairs.map { it.second.name }.containsAll(listOf("cly", "bel")), "build badges reach: ${pairs.map { "${it.first.name}→${it.second.name}" }}")
        runOnIdle { orders.value = emptyList() }
        val reference = settle()
        // The dots drawn in either frame: an occupied centre has none.
        val dots = model.scAnchors().filterKeys { id -> units.none { base(it) == id } }.values.map(::screen)
        val (compared, covered) = foreignBadgePixels(pairs, shot, reference, token, dot, dots)
        assertTrue(compared >= 15, "token pixels under build badges compared: $compared")
        assertTrue(covered.isEmpty(), "build badges over other tokens: $covered")
    }

    /**
     * The same in the turn results: units built in the Winter adjustments ([ResultMarks]) keep
     * their badges under the tokens of Clyde and Belgium, as the board without the results does.
     */
    @Test
    fun aBuildBadgeStaysUnderANeighboursTokenInTheResults() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val builds = listOf(listOf("edi", "Build", "Fleet"), listOf("hol", "Build", "Army"))
        val units = crowd.units.filter { it.province !in setOf("edi", "hol") } + builds.map { UnitDto(it[0], "England", it[2]) }
        val owners = crowd.supplyCenters + ("hol" to "England")
        val board = crowd.copy(units = units, supplyCenters = owners)
        val layer = ResultsLayer(units, emptyList(), owners, builds.map { ResultMark(it, "England", "success", true) }, emptyList())
        val results = mutableStateOf<ResultsLayer?>(layer)
        setContent { MapView(model, board, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, results = results.value) }
        val shot = settle()
        val view = vp.current()
        val (token, dot) = sizes(view)
        fun screen(p: Offset) = view.mapToView(p.x, p.y)
        val buildPieces = builds.map { o -> Piece(o[0], screen(model.unitAnchor(o[0])!!), o[2], scBadgeRadius(dot, own = true)) }
        val others = units.filter { it.province !in setOf("edi", "hol") }
        val pairs = reaching(buildPieces + pieces(others, owners, crowd.human, dot, ::screen), token).filter { it.first in buildPieces }
        assertTrue(pairs.map { it.second.name }.containsAll(listOf("cly", "bel")), "build badges reach: ${pairs.map { "${it.first.name}→${it.second.name}" }}")
        runOnIdle { results.value = null }
        val reference = settle()
        // The dots drawn in either frame: an occupied centre has none.
        val dots = model.scAnchors().filterKeys { id -> units.none { base(it) == id } }.values.map(::screen)
        val (compared, covered) = foreignBadgePixels(pairs, shot, reference, token, dot, dots)
        assertTrue(compared >= 15, "token pixels under build badges compared: $compared")
        assertTrue(covered.isEmpty(), "build badges over other tokens in the results: $covered")
    }

    /**
     * A token drawn again over a build's badge leaves the dots it touches on top, as the board
     * does ([layerCentres]): Venice built beside an army in Tuscany, whose token reaches the dot
     * of an empty Rome (and Kiel beside the Ruhr, by Holland's dot), at the phone's and the
     * table's farthest zoom. With the build order and in the results, the dot looks as on the
     * board without them (the stamp and the vector dot differ by under 0.3 a channel). Rome
     * again as Italy's own centre, with Italy the human: its dot keeps its white own ring.
     */
    @Test
    fun aTokenDrawnAgainOverABuildKeepsTheDotsItTouches() {
        val covered = mutableListOf<String>()
        for ((build, next, empty) in listOf(Triple("ven", "tus", "rom"), Triple("kie", "ruh", "hol"))) for (table in listOf(false, true)) {
            covered += dotUnderBuild(build, next, empty, table)
        }
        for (table in listOf(false, true)) covered += dotUnderBuild("ven", "tus", "rom", table, human = "Italy")
        assertTrue(covered.isEmpty(), "dots covered: $covered")
    }

    /**
     * Pixels of the dot of [empty] that differ from the board under a build in [build] beside an
     * army in [next]: with the order, in the results. With a [human] who owns [empty], its own dot.
     */
    private fun dotUnderBuild(build: String, next: String, empty: String, table: Boolean, human: String = start.human): List<String> {
        val found = mutableListOf<String>()
        runAt(TestScreen.PHONE) {
            val vp = MapViewport(model.width, model.height, table = table)
            val order = listOf(build, "Build", "Army")
            val board = start.copy(units = start.units.filter { base(it) != build && base(it) != empty } + UnitDto(next, "Germany", "Army"), human = human)
            val own = board.supplyCenters[empty] == human
            assertTrue(human == start.human || own, "$empty is not $human's own centre")
            val built = board.copy(units = board.units + UnitDto(build, "Germany", "Army"))
            val layer = ResultsLayer(built.units, emptyList(), built.supplyCenters, listOf(ResultMark(order, "Germany", "success", false)), emptyList())
            val shown = mutableStateOf(board)
            val orders = mutableStateOf(listOf(order))
            val results = mutableStateOf<ResultsLayer?>(null)
            setContent { MapView(model, shown.value, Modifier.fillMaxSize(), viewport = vp, tileLoader = blankTiles, orders = orders.value, results = results.value) }
            val withOrder = settle()
            val view = vp.current()
            val (token, dot) = sizes(view)
            val at = view.mapToView(model.scAnchors().getValue(empty).x, model.scAnchors().getValue(empty).y)
            val by = model.unitAnchor(next)!!.let { view.mapToView(it.x, it.y) }
            assertTrue(tokenTouchesMarker(by, token, at, dot), "$next's token does not reach $empty's dot")
            fun differ(a: PixelMap, b: PixelMap): Int {
                var bad = 0
                // An own dot is wider ([PieceSizes.MARK_OWN]); its stamp and vector edges differ on 3-4 px.
                val r = if (own) dot * PieceSizes.MARK_OWN * 0.95f else dot * 0.9f
                for (y in -r.toInt()..r.toInt()) for (x in -r.toInt()..r.toInt()) {
                    if (x * x + y * y > r * r) continue
                    val p = a[(at.x + x).toInt(), (at.y + y).toInt()]
                    val q = b[(at.x + x).toInt(), (at.y + y).toInt()]
                    if (maxOf(abs(p.red - q.red), abs(p.green - q.green), abs(p.blue - q.blue)) > 0.3f) bad++
                }
                return bad
            }
            runOnIdle { orders.value = emptyList() }
            val plain = settle()
            runOnIdle { shown.value = built; results.value = layer }
            val withResults = settle()
            runOnIdle { results.value = null }
            val plainBuilt = settle()
            val zoom = if (table) "table" else "phone"
            val noise = if (own) 6 else 2
            differ(withOrder, plain).let { if (it > noise) found += "$empty (own: $own) under the $build build order at the $zoom zoom: $it px" }
            differ(withResults, plainBuilt).let { if (it > noise) found += "$empty (own: $own) under the $build build in the results at the $zoom zoom: $it px" }
        }
        return found
    }

    /**
     * An occupied centre has no separate dot, even when its fleet stands on a distant coast.
     * Recheck each visible dot after removing the fleet, with the same owner and camera.
     */
    @Test
    fun anOccupiedCentreShowsNoDotAroundItsToken() {
        val scenes = mapOf(
            "classical" to mapOf("bul/ec" to "Turkey", "spa/sc" to "France", "stp/sc" to "Russia"),
            "treatyofverdun" to mapOf("neu/nc" to "West Francia", "sax/ec" to "East Francia", "tus/wc" to "Middle Francia"),
        )
        var checked = 0
        val shown = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for ((mapId, fleets) in scenes) runAt(TestScreen.PHONE) {
            val model = ShippedMap.modelOf(mapId)
            val vp = MapViewport(model.width, model.height)
            val units = fleets.map { (coast, nation) -> UnitDto(coast, nation, "Fleet") }
            val owners = units.associate { base(it) to it.nation }
            val board = mutableStateOf(start.copy(
                variant = mapId, human = fleets.values.first(), units = units,
                supplyCenters = owners, control = owners, scCounts = owners.values.groupingBy { it }.eachCount(),
            ))
            render(board, vp, model = model)
            val occupied = onRoot().captureToImage().toPixelMap()
            runOnIdle { board.value = board.value.copy(units = emptyList()) }
            val vacant = settle()
            val view = vp.current()
            val (token, dot) = sizes(view)
            val tokens = units.map { model.unitAnchor(it.province)!!.let { a -> view.mapToView(a.x, a.y) } }
            val badges = tokens.map { scBadgeCentre(it, token) }
            val outer = scBadgeRadius(dot, own = true)
            fun covered(p: Offset) = tokens.any { abs(it.x - p.x) < token * 0.5f + 1f && abs(it.y - p.y) < token * 0.56f + 1f } ||
                badges.any { (it - p).getDistance() < outer + 1f }

            for (u in units) {
                val id = base(u)
                val sc = model.scAnchors().getValue(id)
                val p = view.mapToView(sc.x, sc.y)
                val ring = around(p, 0.5f * dot, 12).filterNot(::covered)
                if (covered(p) || ring.size < 4) continue
                checked++
                val owner = model.powerColors.getValue(owners.getValue(id))
                fun PixelMap.showsDot() = near(at(p), Color.White) && ring.count { near(at(it), owner) } * 4 >= ring.size * 3
                if (occupied.showsDot()) shown += "$mapId/$id"
                if (!vacant.showsDot()) missing += "$mapId/$id"
            }
        }
        assertTrue(checked >= 5, "occupied centres with their dot place clear of tokens and badges: $checked")
        assertTrue(shown.isEmpty(), "dots of occupied centres: $shown")
        assertTrue(missing.isEmpty(), "missing dots after making the same centres vacant: $missing")
    }

    /**
     * Review fix: a pending build keeps the centre's one sign: its silhouette covers the dot of a
     * home centre on the unit place, so the centre's badge sits at the silhouette's bottom-left.
     */
    @Test
    fun aPendingBuildCarriesTheCentresBadge() = runAt(TestScreen.PHONE) {
        val vp = MapViewport(model.width, model.height)
        val board = start.copy(units = start.units.filter { it.province !in setOf("lon", "kie") })
        render(mutableStateOf(board), vp, orders = listOf(listOf("lon", "Build", "Fleet"), listOf("kie", "Build", "Army")))
        val shot = onRoot().captureToImage().toPixelMap()
        val view = vp.current()
        val (token, dot) = sizes(view)
        for ((p, own) in listOf("lon" to true, "kie" to false)) {
            val a = model.unitAnchor(p)!!
            val b = scBadgeCentre(view.mapToView(a.x, a.y), token)
            val owner = model.powerColors.getValue(start.supplyCenters.getValue(p))
            assertTrue(shot.badgeAt(b, dot, owner, own), "no badge on the build in $p")
        }
    }
}
