package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.OrderNode
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.Chips
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrderSession
import io.github.ray.greatpowers.shared.orders.Step
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Taps on the painted circle of an occupied supply-centre badge on the normal board. The
 * Atlantic Colonies fixture is the one where a badge centre lands in neighbouring water; the
 * same nominal badge should select its own island only inside the exact circle drawn by
 * [MapPieces], without taking result picks, dislodged discs, exact target dots or a neighbour's
 * selectable unit body.
 */
@OptIn(ExperimentalTestApi::class)
class OccupiedCentreBadgeTapTest {
    private val pxPerDp = TestScreen.SHORT.density.density
    private val screenW = TestScreen.SHORT.size.width
    private val screenH = TestScreen.SHORT.size.height
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) {
            onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0
        }
        waitForIdle()
    }

    private fun ComposeUiTest.lookAt(vp: MapViewport, c: Offset, zoom: Float = 4f) {
        runOnIdle {
            val s = vp.fitScale * zoom
            vp.moveTo(zoom, screenW / 2f - c.x * s, screenH / 2f - c.y * s)
            vp.settle()
        }
        waitDrawn()
    }

    private fun centreOf(model: MapModel, vararg ids: String): Offset {
        val points = ids.map { model.unitAnchor(it) ?: error("no unit anchor for $it") }
        val x = (points.minOf { it.x } + points.maxOf { it.x }) / 2f
        val y = (points.minOf { it.y } + points.maxOf { it.y }) / 2f
        return Offset(x, y)
    }

    private fun tokenScreen(view: MapViewState): Float =
        PieceSizes.TOKEN_DP * pxPerDp * view.zoom.pow(PieceSizes.GROWTH)

    private fun dotScreen(view: MapViewState): Float =
        PieceSizes.MARK_DP * pxPerDp * view.zoom.pow(PieceSizes.GROWTH)

    private fun onScreen(p: Offset, margin: Float = 2f) =
        p.x in margin..(screenW - margin) && p.y in margin..(screenH - margin)

    private fun board(
        model: MapModel,
        human: String,
        owners: Map<String, String> = emptyMap(),
        units: List<UnitDto> = emptyList(),
        dislodged: List<DislodgedDto> = emptyList(),
    ): StateDto {
        val homes = model.json.powers.flatMap { (nation, power) -> power.home.map { it to nation } }.toMap()
        val supply = homes + owners
        return ShippedMap.start.copy(
            variant = model.mapId,
            human = human,
            units = units,
            dislodged = dislodged,
            supplyCenters = supply,
            control = supply,
        )
    }

    private fun ComposeUiTest.tap(at: Offset) {
        onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
        waitForIdle()
    }

    /** The four old Atlantic badge taps: each lands in the sea around its island, not on it. */
    @Test
    fun atlanticBadgeCentresSelectTheirOwnIslands() = runAt(TestScreen.SHORT) {
        val model = ShippedMap.modelOf("atlanticcolonies")
        val ids = listOf("ber", "jam", "mad", "gor")
        val oldWater = linkedMapOf("ber" to "btr", "jam" to "wca", "mad" to "cse", "gor" to "ggg")
        val human = "England"
        val state = board(model, human, ids.associateWith { human }, ids.map { UnitDto(it, human, "Fleet") })
        val vp = MapViewport(model.width, model.height)
        var lastPick: String? = null
        var calls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                onSelect = {
                    lastPick = it
                    calls++
                },
            )
        }
        waitDrawn()
        lookAt(vp, centreOf(model, *ids.toTypedArray()))
        val view = vp.current()
        assertEquals(4f, view.zoom, 1e-3f, "Atlantic camera zoom")
        val token = tokenScreen(view)
        val dot = dotScreen(view)
        val failures = mutableListOf<String>()
        val diagnostics = mutableListOf<String>()
        for (id in ids) {
            val anchor = assertNotNull(model.unitAnchor(id), "$id has no unit anchor")
            val badgeAt = scBadgeCentre(view.mapToView(anchor.x, anchor.y), token)
            val badgeR = scBadgeRadius(dot, own = true)
            val lookup = model.provinceAt(view.viewToMap(badgeAt))
            val expectedOld = oldWater.getValue(id)
            val before = calls
            lastPick = null
            tap(badgeAt)
            val got = lastPick
            diagnostics += "$id badge=(${badgeAt.x},${badgeAt.y}) r=$badgeR oldWater=$expectedOld lookup=${lookup ?: "none"} pick=${got ?: "none"}"
            if (lookup != expectedOld) failures += "$id fixture moved: badge centre lookup is ${lookup ?: "none"}, expected old water $expectedOld"
            if (calls != before + 1) failures += "$id badge centre at $badgeAt did not reach onSelect"
            if (got != id) failures += "$id badge centre at $badgeAt selected ${got ?: "none"} (lookup ${lookup ?: "none"}), expected $id"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n") + "\n" + diagnostics.joinToString("\n"))
    }

    /** A point just outside the exact painted circle still selects the water under it. */
    @Test
    fun pointOutsidePaintedCircleLeavesWaterUnchanged() = runAt(TestScreen.SHORT) {
        val model = ShippedMap.modelOf("atlanticcolonies")
        val ids = listOf("ber", "jam", "mad", "gor")
        val human = "England"
        val state = board(model, human, ids.associateWith { human }, ids.map { UnitDto(it, human, "Fleet") })
        val kinds = model.json.provinces.associate { it.id to it.kind }
        val vp = MapViewport(model.width, model.height)
        var lastPick: String? = null
        var calls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                onSelect = {
                    lastPick = it
                    calls++
                },
            )
        }
        waitDrawn()
        lookAt(vp, centreOf(model, *ids.toTypedArray()))
        val view = vp.current()
        val token = tokenScreen(view)
        val dot = dotScreen(view)
        val badgeR = scBadgeRadius(dot, own = true)
        val dirs = listOf(
            Offset(-1f, 0f), Offset(-1f, 1f), Offset(0f, 1f), Offset(1f, 1f),
            Offset(1f, 0f), Offset(1f, -1f), Offset(0f, -1f), Offset(-1f, -1f),
        )
        val failures = mutableListOf<String>()
        val diagnostics = mutableListOf<String>()
        for (id in ids) {
            val anchor = assertNotNull(model.unitAnchor(id), "$id has no unit anchor")
            val badgeAt = scBadgeCentre(view.mapToView(anchor.x, anchor.y), token)
            var outside: Offset? = null
            var water: String? = null
            for (d in dirs) {
                val u = d / d.getDistance()
                val p = badgeAt + u * (badgeR + 2f)
                if (!onScreen(p)) continue
                val province = model.provinceAt(view.viewToMap(p)) ?: continue
                if (kinds[province] == "sea") {
                    outside = p
                    water = province
                    break
                }
            }
            if (outside == null || water == null) {
                failures += "$id found no sea point just outside the badge circle r=$badgeR at $badgeAt"
                continue
            }
            val before = calls
            lastPick = null
            tap(outside)
            val got = lastPick
            diagnostics += "$id outside=$outside distance=${(outside - badgeAt).getDistance()} > r=$badgeR water=$water pick=${got ?: "none"}"
            if (calls != before + 1) failures += "$id outside-circle tap at $outside did not reach onSelect"
            if (got != water) failures += "$id outside-circle tap at $outside selected ${got ?: "none"}, expected sea $water"
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n") + "\n" + diagnostics.joinToString("\n"))
    }

    /** An exact target dot under the finger keeps priority over an occupied-centre badge. */
    @Test
    fun exactTargetDotKeepsPriorityOverBadge() = runAt(TestScreen.SHORT) {
        val model = AmBotGame.model
        val id = "bal"
        val human = "Rome"
        val state = board(model, human, mapOf(id to human), listOf(UnitDto(id, human, "Fleet")))
        val anchor = assertNotNull(model.unitAnchor(id), "$id has no unit anchor")
        val vp = MapViewport(model.width, model.height)
        var selected: String? = null
        var selectCalls = 0
        var targetNode: String? = null
        var targetCalls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                targetDots = mapOf(id to "Baleares"),
                onTarget = { node, _ ->
                    targetNode = node
                    targetCalls++
                },
                onSelect = {
                    selected = it
                    selectCalls++
                },
            )
        }
        waitDrawn()
        lookAt(vp, anchor)
        val view = vp.current()
        val badgeAt = scBadgeCentre(view.mapToView(anchor.x, anchor.y), tokenScreen(view))
        val badgeR = scBadgeRadius(dotScreen(view), own = true)
        val dotAt = assertNotNull(targetDotCenter(model, id, view), "$id target has no dot")
        val dotHit = TARGET_DOT_HIT.value * pxPerDp
        val options = buildList {
            add(badgeAt)
            val v = dotAt - badgeAt
            val len = v.getDistance()
            if (len > 0f) {
                val dir = v / len
                for (share in listOf(0.95f, 0.85f, 0.75f, 0.65f, 0.5f)) add(badgeAt + dir * (badgeR * share))
            }
        }
        val tapAt = assertNotNull(
            options.firstOrNull { p ->
                onScreen(p) &&
                    (p - badgeAt).getDistance() <= badgeR &&
                    (p - dotAt).getDistance() <= dotHit &&
                    model.provinceAt(view.viewToMap(p)) == id
            },
            "$id no target-conflict point inside its badge circle at $badgeAt and target dot at $dotAt",
        )
        tap(tapAt)
        assertEquals(1, targetCalls, "$id target tap count at badge $badgeAt / tap $tapAt, dot $dotAt")
        assertEquals(id, targetNode, "$id target node at badge $badgeAt / tap $tapAt")
        assertEquals(
            0,
            selectCalls,
            "$id badge stole a target tap at badge $badgeAt / tap $tapAt that belongs to target $id (selected $selected)",
        )
    }

    /**
     * While London's Move pick shows its target dots, a tap on Jamaica's own occupied-centre
     * badge centre (over wca, not on any target dot) must open Jamaica's own order. Badge v1
     * ignores every own badge while target dots exist, so this tap selects wca and leaves the
     * London Move pick open.
     */
    @Test
    fun londonMoveAllowsSelectingJamaicasBadgeAwayFromTargets() = runAt(TestScreen.SHORT) {
        val model = ShippedMap.modelOf("atlanticcolonies")
        val human = "England"
        val state = board(
            model,
            human,
            owners = mapOf("lon" to human, "jam" to human),
            units = listOf(UnitDto("lon", human, "Fleet"), UnitDto("jam", human, "Fleet")),
        )
        val leaf: (List<String>) -> OrderNode = { tokens -> OrderNode(tokens.associateWith { OrderNode(emptyMap()) }) }
        val empty = OrderNode(emptyMap())
        val tree = OrderTreeDto(
            nation = human,
            phase = PhaseDto(1675, "Spring", "Movement"),
            maxOrders = 2,
            mustDisband = 0,
            tree = OrderNode(
                mapOf(
                    "lon" to OrderNode(mapOf("Hold" to empty, "Move" to leaf(listOf("bri", "ech", "nat", "sco")))),
                    "jam" to OrderNode(mapOf("Hold" to empty, "Move" to leaf(listOf("btr", "cub", "eca", "his", "wca")))),
                ),
            ),
        )
        val move = OrderSession.chooseType(
            OrderSession.tapProvince(OrderSession.withEntry(OrderEntry(tree)), "lon"),
            Chips.MOVE,
        )
        assertEquals(Draft("lon", chip = Chips.MOVE), move.draft, "lon Move fixture")
        assertEquals(listOf("bri", "ech", "nat", "sco"), move.targets, "lon Move targets")
        val orders = mutableStateOf(move)
        val vp = MapViewport(model.width, model.height)
        var selected: String? = null
        var selectCalls = 0
        var targetNode: String? = null
        var targetCalls = 0
        setContent {
            val s = orders.value
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                selected = s.draft?.source ?: s.selected,
                targets = s.targets.mapTo(mutableSetOf()) { it.substringBefore('/') },
                orders = OrderSession.submitList(s),
                targetDots = s.targets.associateWith { it },
                onSelect = {
                    selected = it
                    selectCalls++
                    orders.value = OrderSession.tapProvince(orders.value, it)
                },
                onTarget = { node, _ ->
                    targetNode = node
                    targetCalls++
                    orders.value = OrderSession.pick(orders.value, node)
                },
            )
        }
        waitDrawn()
        val jamAnchor = assertNotNull(model.unitAnchor("jam"), "jam has no unit anchor")
        lookAt(vp, jamAnchor)
        val view = vp.current()
        assertEquals(4f, view.zoom, 1e-3f, "jam camera zoom")
        val badgeAt = scBadgeCentre(view.mapToView(jamAnchor.x, jamAnchor.y), tokenScreen(view))
        val lookup = model.provinceAt(view.viewToMap(badgeAt))
        assertEquals("wca", lookup, "jam badge centre at $badgeAt should lie over wca")
        assertTrue(onScreen(badgeAt), "jam badge centre $badgeAt is off screen")
        assertEquals(Draft("lon", chip = Chips.MOVE), orders.value.draft, "lon Move at touch")
        assertEquals(listOf("bri", "ech", "nat", "sco"), orders.value.targets, "targets at touch")
        val dotHit = TARGET_DOT_HIT.value * pxPerDp
        val nearDots = orders.value.targets.mapNotNull { node ->
            targetDotCenter(model, node, view)?.let { node to (it - badgeAt).getDistance() }
        }.filter { it.second <= dotHit }
        assertTrue(nearDots.isEmpty(), "target dots at jam badge $badgeAt: $nearDots")
        assertTrue(orders.value.targets.none { it.substringBefore('/') == lookup }, "wca is not a target province")
        tap(badgeAt)
        val after = orders.value
        assertEquals(
            Draft("jam"),
            after.draft,
            "jam badge centre at $badgeAt on $lookup must open jam's order (badge v1 leaves the lon Move pick); got draft ${after.draft}, selected ${after.selected}",
        )
        assertEquals("jam", after.selected, "jam badge selected province")
        assertTrue(after.step is Step.ChooseType, "jam badge step at $badgeAt: ${after.step}")
        assertTrue(after.orders.isEmpty(), "jam badge committed an order: ${after.orders}")
        assertEquals(1, selectCalls, "jam badge onSelect count")
        assertEquals("jam", selected, "jam badge onSelect province")
        assertEquals(0, targetCalls, "jam badge at $badgeAt called onTarget ${targetNode ?: "none"}")
    }

    /** The painted disc of a displaced unit keeps priority over a badge under it. */
    @Test
    fun dislodgedDiscKeepsPriorityOverBadge() = runAt(TestScreen.SHORT) {
        val base = AmBotGame.model
        val id = "bal"
        val anchor = assertNotNull(base.unitAnchor(id), "$id has no unit anchor")
        val rawAnchor = assertNotNull(base.json.anchors.unit[id], "$id has no raw unit anchor")
        val model = MapModel(
            base.json.copy(
                anchors = base.json.anchors.copy(
                    dislodged = base.json.anchors.dislodged + (id to listOf(rawAnchor[0] - 1f, rawAnchor[1] + 1f)),
                ),
            ),
            base.mapId,
        )
        val human = "Rome"
        val state = board(
            model,
            human,
            mapOf(id to human),
            listOf(UnitDto(id, human, "Fleet")),
            listOf(DislodgedDto(id, "Carthage", "Army", "x")),
        )
        val vp = MapViewport(model.width, model.height)
        var selected: String? = null
        var selectCalls = 0
        var dislodgedPick: String? = null
        var dislodgedCalls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                onSelect = {
                    selected = it
                    selectCalls++
                },
                onSelectDislodged = {
                    dislodgedPick = it
                    dislodgedCalls++
                },
            )
        }
        waitDrawn()
        lookAt(vp, anchor)
        val view = vp.current()
        val token = tokenScreen(view)
        val contentToken = token / view.zoom
        val badgeAt = scBadgeCentre(view.mapToView(anchor.x, anchor.y), token)
        val contentPoint = (badgeAt - Offset(view.offsetX, view.offsetY)) / view.zoom
        val disc = assertNotNull(dislodgedCenter(model, id, view.fitScale, contentToken), "$id has no dislodged centre")
        val discDistance = (contentPoint - disc).getDistance()
        val discHit = contentToken * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
        assertTrue(discDistance <= discHit, "$id dislodged disc is not a conflict: $discDistance > $discHit")
        tap(badgeAt)
        assertEquals(1, dislodgedCalls, "$id dislodged tap count at badge $badgeAt (disc distance $discDistance <= $discHit)")
        assertEquals(id, dislodgedPick, "$id dislodged pick at badge $badgeAt")
        assertEquals(0, selectCalls, "$id badge stole a dislodged-disc tap at $badgeAt (selected $selected)")
    }

    /** Where a neighbour's token body overlaps the badge circle, the body keeps the tap. */
    @Test
    fun neighbouringUnitBodyKeepsPriorityOverBadge() = runAt(TestScreen.SHORT) {
        val models = listOf(ShippedMap.model, AmBotGame.model, ShippedMap.modelOf("atlanticcolonies"))
        var found: Triple<MapModel, String, String>? = null
        var fallback: Triple<MapModel, String, String>? = null
        for (m in models) {
            val fit = MapViewport.fitScale(m.width, m.height, screenW, screenH)
            val token = PieceSizes.TOKEN_DP * pxPerDp
            val dot = PieceSizes.MARK_DP * pxPerDp
            val badgeR = scBadgeRadius(dot, own = true)
            val bodyR = token / 2f
            val ox = (screenW - m.width * fit) / 2f
            val oy = (screenH - m.height * fit) / 2f
            val lands = m.json.provinces.filter { it.kind != "sea" }
            outer@ for (a in m.scAnchors().keys.sorted()) {
                val ua = m.unitAnchor(a) ?: continue
                val badge = scBadgeCentre(ua * fit, token)
                for (b in lands) {
                    if (b.id == a) continue
                    val ub = m.unitAnchor(b.id) ?: continue
                    val body = ub * fit
                    val d = (body - badge).getDistance()
                    val lo = maxOf(0f, d - bodyR)
                    val hi = minOf(d, badgeR)
                    if (hi - lo < 1f) continue
                    val dir = if (d > 0f) (body - badge) / d else Offset(1f, 0f)
                    val relative = badge + dir * ((lo + hi) / 2f)
                    val p = relative + Offset(ox, oy)
                    if (!onScreen(p, 4f)) continue
                    val lookup = m.provinceAt(relative / fit)
                    if (lookup == a) continue
                    if (fallback == null) fallback = Triple(m, a, b.id)
                    if (lookup == b.id) {
                        found = Triple(m, a, b.id)
                        break@outer
                    }
                }
            }
            if (found != null) break
        }
        if (found == null) found = fallback
        val (model, idA, idB) = assertNotNull(found, "no shipped map has a neighbouring body overlapping a human-fleet own badge circle")
        val human = model.json.powers.keys.first()
        val other = model.json.powers.keys.firstOrNull { it != human } ?: human
        val state = board(
            model,
            human,
            mapOf(idA to human),
            listOf(UnitDto(idA, human, "Fleet"), UnitDto(idB, other, "Army")),
        )
        val vp = MapViewport(model.width, model.height)
        var selected: String? = null
        var calls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                onSelect = {
                    selected = it
                    calls++
                },
            )
        }
        waitDrawn()
        runOnIdle { vp.fitWhole() }
        waitDrawn()
        val view = vp.current()
        assertEquals(1f, view.zoom, 1e-3f, "neighbour camera zoom")
        val token = tokenScreen(view)
        val dot = dotScreen(view)
        val badgeR = scBadgeRadius(dot, own = true)
        val bodyR = token / 2f
        val aAnchor = assertNotNull(model.unitAnchor(idA), "$idA has no unit anchor")
        val bAnchor = assertNotNull(model.unitAnchor(idB), "$idB has no unit anchor")
        val badgeAt = scBadgeCentre(view.mapToView(aAnchor.x, aAnchor.y), token)
        val bodyAt = view.mapToView(bAnchor.x, bAnchor.y)
        val d = (bodyAt - badgeAt).getDistance()
        val lo = maxOf(0f, d - bodyR)
        val hi = minOf(d, badgeR)
        assertTrue(hi - lo >= 1f, "$idA badge and $idB body no longer overlap: d=$d badgeR=$badgeR bodyR=$bodyR")
        val dir = if (d > 0f) (bodyAt - badgeAt) / d else Offset(1f, 0f)
        val point = badgeAt + dir * ((lo + hi) / 2f)
        assertTrue(onScreen(point), "$idA/$idB overlap tap $point is off screen")
        val lookup = model.provinceAt(view.viewToMap(point))
        assertTrue(lookup != idA, "$idA/$idB overlap tap $point still looks up the badge province")
        tap(point)
        assertEquals(
            lookup,
            selected,
            "$idA badge changed the neighbour body tap at $point: selected ${selected ?: "none"}, lookup ${lookup ?: "none"}, body $idB",
        )
        assertEquals(1, calls, "$idA/$idB overlap tap count")
    }

    /** The turn-results callback keeps priority and its pick is unchanged. */
    @Test
    fun resultCallbackKeepsPriorityAndPick() = runAt(TestScreen.SHORT) {
        val model = ShippedMap.modelOf("atlanticcolonies")
        val id = "ber"
        val human = "England"
        val state = board(model, human, mapOf(id to human), listOf(UnitDto(id, human, "Fleet")))
        val layer = ResultsLayer(
            units = state.units,
            retreating = emptyList(),
            centres = state.supplyCenters,
            marks = listOf(ResultMark(listOf(id, "Move", "btr"), human, "success", true)),
            centreChanges = emptyList(),
        )
        val vp = MapViewport(model.width, model.height)
        val resultPicks = mutableListOf<Int?>()
        var selectCalls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                results = layer,
                onResultTap = { resultPicks += it },
                onSelect = { selectCalls++ },
            )
        }
        waitDrawn()
        val anchor = assertNotNull(model.unitAnchor(id), "$id has no unit anchor")
        lookAt(vp, anchor)
        val view = vp.current()
        val badgeAt = scBadgeCentre(view.mapToView(anchor.x, anchor.y), tokenScreen(view))
        tap(badgeAt)
        assertEquals(listOf<Int?>(0), resultPicks, "$id result pick at badge $badgeAt")
        assertEquals(0, selectCalls, "$id badge stole a result tap at $badgeAt")
    }

    /** A badge on the turn-animation layer (MapPieces hidden) does not take the tap. */
    @Test
    fun animationLayerBadgeDoesNotStealTap() = runAt(TestScreen.SHORT) {
        val model = ShippedMap.modelOf("atlanticcolonies")
        val id = "ber"
        val human = "England"
        val state = board(model, human, mapOf(id to human), listOf(UnitDto(id, human, "Fleet")))
        val report = PhaseReportDto(
            phase = state.phase,
            orders = emptyList(),
            moves = listOf(MoveDto(id, "btr", human, "Fleet")),
            bounces = emptyList(),
            dislodged = emptyList(),
            retreats = emptyList(),
            disbanded = emptyList(),
            built = emptyList(),
            scChanges = emptyList(),
            botThinkMs = emptyMap(),
        )
        val vp = MapViewport(model.width, model.height)
        var lastPick: String? = null
        var calls = 0
        setContent {
            MapView(
                model,
                state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = blankTiles,
                animReports = listOf(report),
                animClockMs = { 0 },
                animFrozenMs = 0,
                onSelect = {
                    lastPick = it
                    calls++
                },
            )
        }
        waitDrawn()
        val anchor = assertNotNull(model.unitAnchor(id), "$id has no unit anchor")
        lookAt(vp, anchor)
        val view = vp.current()
        val badgeAt = scBadgeCentre(view.mapToView(anchor.x, anchor.y), tokenScreen(view))
        val lookup = model.provinceAt(view.viewToMap(badgeAt))
        tap(badgeAt)
        assertEquals(1, calls, "$id animation badge centre at $badgeAt did not reach onSelect")
        assertEquals(lookup, lastPick, "$id animation badge centre at $badgeAt changed the picked province")
        assertTrue(lastPick != id, "$id animation badge stole the tap at $badgeAt (selected $lastPick, lookup $lookup)")
    }
}
