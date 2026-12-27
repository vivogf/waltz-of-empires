package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import io.github.ray.greatpowers.shared.anim.AnimSample
import io.github.ray.greatpowers.shared.anim.AnimToken
import io.github.ray.greatpowers.shared.anim.AnimWipe
import io.github.ray.greatpowers.shared.anim.TurnTimeline
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.DislodgedReportDto
import io.github.ray.greatpowers.shared.model.MoveDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReportOrderDto
import io.github.ray.greatpowers.shared.model.UnitDto
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One sign per supply centre: an empty centre is a dot in its owner's colour at its SC anchor; a
 * unit on a centre carries a badge in the centre owner's colour at its token's bottom-left corner,
 * and the centre's dot is hidden. The human's own centres are marked. Dots that a token or a badge
 * touches are drawn above the tokens.
 */
class MarkerLayersTest {
    private val model = ShippedMap.model
    private val start = ShippedMap.start
    private val neutralAtStart = setOf("nwy", "swe", "den", "hol", "bel", "spa", "por", "tun", "gre", "ser", "rum", "bul")

    private fun centres(units: List<UnitDto>, owners: Map<String, String>, human: String, dislodged: List<DislodgedDto> = emptyList()) =
        centrePieces(model, start.copy(units = units, supplyCenters = owners, human = human, dislodged = dislodged))

    private fun List<CentrePiece>.of(id: String) = single { it.province == id }

    /**
     * Landscape map areas to check: emulator-5580 (2400 × 1080, 420 dpi) and the OPPO
     * (1612 × 720, 320 dpi), each full height and with system bars and the top bar taken off.
     */
    private val screens = listOf(
        MapViewport.fitScale(4096, 3835, 2400f, 1080f) to Density(2.625f),
        MapViewport.fitScale(4096, 3835, 2232f, 880f) to Density(2.625f),
        MapViewport.fitScale(4096, 3835, 1612f, 720f) to Density(2f),
        MapViewport.fitScale(4096, 3835, 1500f, 600f) to Density(2f),
    )

    @Test
    fun classicalStartHas22BadgesAnd12Dots() {
        assertEquals(34, model.scAnchors().size)
        assertEquals(22, start.units.size)
        val pieces = centrePieces(model, start)
        assertEquals(34, pieces.size, "one sign per centre")
        assertEquals(22, pieces.count { it.badge })
        assertEquals(12, pieces.count { !it.badge })
        assertEquals(neutralAtStart, pieces.filter { !it.badge }.map { it.province }.toSet())
        assertTrue(pieces.filter { !it.badge }.all { it.owner == null && !it.own }, "start dots are neutral")
        // Every badge goes with its unit's token, in the colour of its home power.
        for (u in start.units) {
            val badge = pieces.of(u.province.substringBefore('/'))
            assertTrue(badge.badge)
            assertEquals(model.unitAnchor(u.province), badge.at)
            assertEquals(u.nation, badge.owner)
        }
    }

    @Test
    fun anOccupiedCentreDrawsNoDot() {
        val pieces = centrePieces(model, start)
        val occupied = start.units.map { it.province.substringBefore('/') }.toSet()
        assertTrue(pieces.none { !it.badge && it.province in occupied }, "a dot under a unit: ${pieces.filter { !it.badge && it.province in occupied }}")
        // At every zoom the layers keep it so: no dot layer holds an occupied centre.
        for ((fit, density) in screens) {
            val (layers, _, _) = layersAt(fit, density, 1f)
            assertTrue((layers.under + layers.over).none { it.province in occupied })
            assertEquals(occupied, layers.badges.map { it.province }.toSet())
        }
    }

    @Test
    fun theBadgeSitsAtTheTokensBottomLeftCorner() {
        val token = Offset(400f, 300f)
        val c = scBadgeCentre(token, 50f)
        assertEquals(-0.43f, (c.x - token.x) / 50f, 1e-4f)
        assertEquals(0.37f, (c.y - token.y) / 50f, 1e-4f)
    }

    @Test
    fun ownMarkOnlyOnTheHumansCentres() {
        val pieces = centrePieces(model, start)
        assertEquals("England", start.human)
        assertEquals(setOf("lon", "edi", "lvp"), pieces.filter { it.own }.map { it.province }.toSet())
    }

    @Test
    fun aBotsOnlyGameHasNoOwnMark() {
        val pieces = centres(start.units, start.supplyCenters, human = "")
        assertTrue(pieces.none { it.own }, "own mark with no human: ${pieces.filter { it.own }}")
        assertEquals(22, pieces.count { it.badge })
    }

    @Test
    fun aBadgeTakesTheCentreOwnersColourNotTheUnits() {
        // A German army in Belgium, a French centre: the badge is French; the own mark only for France's player.
        val units = listOf(UnitDto(province = "bel", nation = "Germany", type = "Army"))
        val owners = mapOf("bel" to "France", "mun" to "Germany")
        val asEngland = centres(units, owners, human = "England")
        val bel = asEngland.of("bel")
        assertTrue(bel.badge)
        assertEquals("France", bel.owner)
        assertEquals(false, bel.own)
        assertEquals(model.unitAnchor("bel"), bel.at)
        assertTrue(centres(units, owners, human = "France").of("bel").own)
        assertEquals(false, centres(units, owners, human = "Germany").of("bel").own)
        // The empty German centre is a German dot at its SC anchor, own for Germany's player.
        val mun = centres(units, owners, human = "Germany").of("mun")
        assertEquals(false, mun.badge)
        assertEquals("Germany", mun.owner)
        assertTrue(mun.own)
        assertEquals(model.scAnchors().getValue("mun"), mun.at)
    }

    @Test
    fun aNeutralCentreUnderAUnitGetsANeutralBadge() {
        val hol = centres(listOf(UnitDto(province = "hol", nation = "Germany", type = "Army")), emptyMap(), human = "Germany").of("hol")
        assertTrue(hol.badge)
        assertNull(hol.owner)
        assertEquals(false, hol.own)
    }

    @Test
    fun multiCoastUnitsCountForTheBaseCentre() {
        val cases = listOf("stp/nc" to "Russia", "stp/sc" to "Russia", "spa/nc" to "France", "spa/sc" to "France", "bul/ec" to "Turkey", "bul/sc" to "Turkey")
        for ((node, owner) in cases) {
            val base = node.substringBefore('/')
            val pieces = centres(listOf(UnitDto(province = node, nation = owner, type = "Fleet")), mapOf(base to owner), human = owner)
            val at = pieces.filter { it.province == base }
            assertEquals(1, at.size, "$node: one piece for $base, no extra dot")
            assertTrue(at[0].badge, "$node: badge")
            assertEquals(owner, at[0].owner)
            assertTrue(at[0].own, "$node: the human's centre")
            assertEquals(model.unitAnchor(node), at[0].at, "$node: badge on the coast token")
        }
    }

    @Test
    fun aDislodgedUnitGetsNoBadge() {
        // Retreat phase: England took Holland from Germany; the German army waits on its pink disc.
        val units = listOf(UnitDto(province = "hol", nation = "England", type = "Army"))
        val dislodged = listOf(DislodgedDto("hol", "Germany", "Army", "bel"), DislodgedDto("mun", "Germany", "Army", "boh"))
        val pieces = centres(units, mapOf("mun" to "Germany"), human = "England", dislodged = dislodged)
        val hol = pieces.of("hol")
        assertTrue(hol.badge, "the attacker on hol carries the badge")
        assertEquals(model.unitAnchor("hol"), hol.at)
        // Munich holds only a dislodged unit: the centre counts as empty.
        val mun = pieces.of("mun")
        assertEquals(false, mun.badge)
        assertEquals(model.scAnchors().getValue("mun"), mun.at)
        assertEquals(1, pieces.count { it.badge })
    }

    private fun layersAt(fit: Float, density: Density, zoom: Float): Triple<MarkerLayers, List<Offset>, Pair<Float, Float>> {
        val grow = zoom.pow(PieceSizes.GROWTH)
        val r = with(density) { SC_RADIUS.toPx() } * grow
        val token = with(density) { TOKEN_SIZE.toPx() } * grow
        val scale = fit * zoom
        val pieces = centrePieces(model, start).map { it.copy(at = it.at * scale) }
        val tokens = start.units.mapNotNull { u -> model.unitAnchor(u.province)?.times(scale) }
        return Triple(layerCentres(pieces, tokens, r, token), tokens, r to token)
    }

    @Test
    fun noTokenOrBadgeCoversADotDrawnUnderTheTokens() {
        for ((fit, density) in screens) for (zoom in listOf(MapViewport.TABLE_MIN_ZOOM, 1f, 1.65f, 2f, 4f)) {
            val (layers, tokens, sizes) = layersAt(fit, density, zoom)
            val (r, token) = sizes
            assertEquals(22, layers.badges.size)
            assertEquals(12, layers.under.size + layers.over.size)
            fun covers(at: Offset, half: Float, m: CentrePiece): Boolean {
                // Dot disc against the piece's square bounding box.
                val dx = (abs(m.at.x - at.x) - half).coerceAtLeast(0f)
                val dy = (abs(m.at.y - at.y) - half).coerceAtLeast(0f)
                return dx * dx + dy * dy < r * r
            }
            for (m in layers.under) {
                for (t in tokens) assertTrue(!covers(t, token / 2f, m), "dot ${m.province} at ${m.at} is under the token at $t (fit $fit, zoom $zoom)")
                for (b in layers.badges) {
                    val half = scBadgeRadius(r, b.own)
                    assertTrue(!covers(scBadgeCentre(b.at, token), half, m), "dot ${m.province} is under the badge of ${b.province} (fit $fit, zoom $zoom)")
                }
            }
        }
    }

    @Test
    fun dotsAboveTokensKeepTheirAnchor() {
        val marks = listOf(CentrePiece("a", Offset(0f, 0f), null, false, badge = false), CentrePiece("b", Offset(100f, 0f), null, false, badge = false))
        val layers = layerCentres(marks, listOf(Offset(3f, 3f)), markerRadius = 4f, tokenSize = 15f)
        assertEquals(listOf("a"), layers.over.map { it.province })
        assertEquals(listOf("b"), layers.under.map { it.province })
        assertEquals(Offset(0f, 0f), layers.over.single().at)
    }

    @Test
    fun aBadgeReachesPastItsTokensBottomLeftCorner() {
        // A dot just left of a bare token's box, level with the badge, goes above the tokens only when the badge is there.
        val badge = CentrePiece("r", Offset(0f, 0f), "France", false, badge = true)
        val dot = CentrePiece("m", Offset(-(15f / 2f + 4f + 1f), 15f * PieceSizes.BADGE_DY), null, false, badge = false)
        assertEquals(listOf("m"), layerCentres(listOf(badge, dot), listOf(Offset(0f, 0f)), 4f, 15f).over.map { it.province })
        val bare = layerCentres(listOf(dot), listOf(Offset(0f, 0f)), 4f, 15f)
        assertEquals(listOf("m"), bare.under.map { it.province })
    }

    @Test
    fun aBadgeMovesWithItsTokenDuringTheAnimation() {
        val kie = model.unitAnchor("kie")!!
        val hol = model.unitAnchor("hol")!!
        val mid = (kie + hol) / 2f
        val sample = AnimSample(
            tokens = listOf(
                AnimToken("kie", "kie", "Germany", "Fleet", mid, 1f, dislodged = false),
                AnimToken("ber", "ber", "Germany", "Army", model.unitAnchor("ber")!!, 1f, dislodged = false),
                AnimToken("mun", "mun", "Germany", "Army", model.unitAnchor("mun")!! + Offset(30f, 0f), 1f, dislodged = true),
            ),
            bumps = emptyList(), wipes = emptyList(), reportIndex = 0, segment = "motion", timeMs = 500, done = false,
        )
        val pieces = animCentrePieces(model.scAnchors(), sample, start.supplyCenters, human = "Germany")
        val kieBadge = pieces.of("kie")
        assertTrue(kieBadge.badge)
        assertEquals(mid, kieBadge.at, "the badge goes with the moving token")
        assertTrue(kieBadge.own)
        assertTrue(pieces.of("ber").badge)
        // The dislodged Munich army has no badge: its centre shows its dot.
        assertEquals(false, pieces.of("mun").badge)
        assertEquals(model.scAnchors().getValue("mun"), pieces.of("mun").at)
        // Holland is still empty until the fleet arrives.
        assertEquals(false, pieces.of("hol").badge)
        assertEquals(2, pieces.count { it.badge })
    }

    @Test
    fun aCentreRecoloursWithItsOwnershipWipe() {
        fun at(progress: Float, tokens: List<AnimToken> = emptyList()) = animCentrePieces(
            model.scAnchors(),
            AnimSample(tokens, emptyList(), listOf(AnimWipe("hol", "", "England", progress), AnimWipe("bel", "France", "", progress)), 0, "wipe", 0, false),
            mapOf("bel" to "France"),
            human = "England",
        )
        assertNull(at(0.2f).of("hol").owner)
        assertEquals("France", at(0.2f).of("bel").owner)
        val after = at(0.8f)
        assertEquals("England", after.of("hol").owner)
        assertTrue(after.of("hol").own)
        assertNull(after.of("bel").owner, "an empty toNation leaves the centre unowned")
        // A unit staying on the captured centre: its badge recolours too.
        val stays = at(1f, listOf(AnimToken("hol", "hol", "England", "Army", model.unitAnchor("hol")!!, 1f, dislodged = false))).of("hol")
        assertTrue(stays.badge)
        assertEquals("England", stays.owner)
        assertTrue(stays.own)
    }

    @Test
    fun aBadgeStaysWithTheAttackerWhileTheDefenderSlidesAway() {
        // The dislodge step: both tokens are on bel and the loser is sliding, not dislodged yet; list order must not matter.
        val bel = model.unitAnchor("bel")!!
        val attacker = AnimToken("pic", "bel", "France", "Army", bel, 1f, dislodged = false)
        val defender = AnimToken("bel", "bel", "Germany", "Army", bel + Offset(8f, -8f), 1f, dislodged = false, sliding = true)
        for (tokens in listOf(listOf(attacker, defender), listOf(defender, attacker))) {
            val sample = AnimSample(tokens, emptyList(), emptyList(), 0, "dislodge", 2200, false)
            val badge = animCentrePieces(model.scAnchors(), sample, mapOf("bel" to "Germany"), human = "").of("bel")
            assertTrue(badge.badge)
            assertEquals(bel, badge.at, "the badge stays on the attacker")
        }
    }

    /**
     * One Advance that plays two Movement reports. In the first, [first] moves; in the second,
     * the French army from pic dislodges the German army that holds bel. Tokens keep the origin
     * of the whole timeline, so it tells nothing about who moved in during the second report.
     */
    private fun twoMovementTimeline(units: List<UnitDto>, first: List<MoveDto>): TurnTimeline {
        fun report(season: String, moves: List<MoveDto>, dislodged: List<DislodgedReportDto>) = PhaseReportDto(
            phase = PhaseDto(1901, season, "Movement"),
            orders = moves.map { ReportOrderDto(it.nation, listOf(it.from, "Move", it.to), "success") },
            moves = moves,
            bounces = emptyList(),
            dislodged = dislodged,
            retreats = emptyList(),
            disbanded = emptyList(),
            built = emptyList(),
            scChanges = emptyList(),
            botThinkMs = emptyMap(),
        )
        val reports = listOf(
            report("Spring", first, emptyList()),
            report("Fall", listOf(MoveDto("pic", "bel", "France", "Army")), listOf(DislodgedReportDto("bel", "Germany", "Army", "pic"))),
        )
        return TurnTimeline(reports, units, emptyList(), model::unitAnchor) { node ->
            model.unitAnchor(node)?.let { it + model.dislodgedDirection(node) * 80f }
        }
    }

    @Test
    fun aBadgeStaysWithTheAttackerWhenTwoMovementReportsPlayInOneAdvance() {
        val bel = model.unitAnchor("bel")!!
        val cases = mapOf(
            // The defender moved into bel in the first report; it comes last in the token list.
            "defender moved in earlier" to twoMovementTimeline(
                listOf(UnitDto("pic", "France", "Army"), UnitDto("hol", "Germany", "Army")),
                listOf(MoveDto("hol", "bel", "Germany", "Army")),
            ),
            // The attacker started on bel, left it, and comes back: its origin is the centre itself.
            "attacker comes back" to twoMovementTimeline(
                listOf(UnitDto("bel", "France", "Army"), UnitDto("ruh", "Germany", "Army")),
                listOf(MoveDto("bel", "pic", "France", "Army"), MoveDto("ruh", "bel", "Germany", "Army")),
            ),
        )
        for ((name, tl) in cases) {
            var checked = 0
            for (t in 0..tl.durationMs step 10) {
                val sample = tl.sample(t)
                if (sample.reportIndex != 1 && !sample.done) continue
                if (sample.segment == "motion") continue
                val attacker = sample.tokens.single { it.nation == "France" }
                val defender = sample.tokens.single { it.nation == "Germany" }
                assertEquals("bel", attacker.province, "$name at $t")
                val badge = animCentrePieces(model.scAnchors(), sample, mapOf("bel" to "Germany"), human = "").of("bel")
                assertTrue(badge.badge, "$name at $t: the attacker holds bel")
                assertEquals(attacker.at, badge.at, "$name at $t (${sample.segment}): the badge left the attacker for the defender at ${defender.at}")
                assertEquals(bel, badge.at, "$name at $t")
                checked++
            }
            assertTrue(checked >= TurnTimeline.DISLODGE_MS / 10, "$name: only $checked samples after the motion step")
        }
    }

    @Test
    fun aBuildCrossFadesTheDotIntoItsBadge() {
        val bel = model.unitAnchor("bel")!!
        val sample = AnimSample(listOf(AnimToken("build:bel", "bel", "France", "Army", bel, 0.3f, dislodged = false)), emptyList(), emptyList(), 0, "build", 100, false)
        val bels = animCentrePieces(model.scAnchors(), sample, mapOf("bel" to "France"), human = "").filter { it.province == "bel" }
        val badge = bels.single { it.badge }
        val mark = bels.single { !it.badge }
        assertEquals(0.3f, badge.alpha, 1e-4f)
        assertEquals(0.7f, mark.alpha, 1e-4f)
        assertEquals(model.scAnchors().getValue("bel"), mark.at)
        assertEquals("France", mark.owner)
    }

    /**
     * Review fix: the tokens drawn again after the badges. A chain a→b→c (each badge reaches the
     * next token, down to the left) draws b then c; a, reached by no badge, is not drawn again;
     * a far token is untouched; a token without a badge reaches nothing. With from, only what the
     * given pieces reach counts.
     */
    @Test
    fun restackDrawsAReachedTokenAfterTheBadgesThatReachIt() {
        val t = 30f
        val r = 7f
        val a = Offset(100f, 100f)
        val b = a + Offset(-0.8f * t, 0.7f * t)
        val c = b + Offset(-0.8f * t, 0.7f * t)
        val far = Offset(400f, 400f)
        // The same pieces listed in reverse: the order still follows the badges.
        val at = listOf(c, far, b, a)
        val order = restackOrder(at, floatArrayOf(r, r, r, r), t).toList()
        assertEquals(listOf(2, 0), order)
        // From a only: b and c; from far: nothing; a piece without a badge reaches nothing.
        assertEquals(listOf(2, 0), restackOrder(at, floatArrayOf(r, r, r, r), t, from = listOf(3)).toList())
        assertEquals(emptyList(), restackOrder(at, floatArrayOf(r, r, r, r), t, from = listOf(1)).toList())
        assertEquals(listOf(2), restackOrder(at, floatArrayOf(r, r, 0f, r), t).toList())
        // Two tokens on top of each other reach each other: each is drawn again once.
        assertEquals(listOf(0, 1), restackOrder(listOf(a, a + Offset(1f, 1f)), floatArrayOf(r, r), t).toList())
    }

    /** The first [restackOrder], allocating per call: the reference for the buffered one. */
    private fun plainRestackOrder(at: List<Offset>, badge: FloatArray, tokenSize: Float, from: Collection<Int>?): List<Int> {
        val n = at.size
        val reaches = Array(n) { i ->
            if (badge[i] <= 0f) IntArray(0)
            else (0 until n).filter { j -> j != i && badgeMayReach(scBadgeCentre(at[i], tokenSize), badge[i], at[j], tokenSize) }.toIntArray()
        }
        val wanted = BooleanArray(n)
        if (from == null) reaches.forEach { r -> r.forEach { wanted[it] = true } }
        else {
            val todo = ArrayDeque(from.flatMap { reaches[it].toList() })
            while (todo.isNotEmpty()) {
                val j = todo.removeFirst()
                if (!wanted[j]) { wanted[j] = true; todo.addAll(reaches[j].toList()) }
            }
        }
        val waits = IntArray(n)
        for (i in 0 until n) if (wanted[i]) reaches[i].forEach { if (wanted[it]) waits[it]++ }
        val out = ArrayList<Int>()
        val done = BooleanArray(n)
        while (true) {
            val next = (0 until n).firstOrNull { wanted[it] && !done[it] && waits[it] == 0 } ?: (0 until n).firstOrNull { wanted[it] && !done[it] } ?: break
            done[next] = true
            out += next
            reaches[next].forEach { if (wanted[it]) waits[it]-- }
        }
        return out
    }

    /**
     * The restack an animation frame computes into buffers kept between frames
     * ([restackOrderInto]) is the plain one, on crowded random boards of changing sizes (the
     * buffers grow and are reused), with and without a start set.
     */
    @Test
    fun theBufferedRestackIsThePlainOne() {
        val random = kotlin.random.Random(7)
        val scratch = RestackScratch()
        var wanted = 0
        for (round in 0 until 300) {
            val n = listOf(3, 12, 34, 8, 40, 1, 0)[round % 7]
            val at = List(n) { Offset(random.nextFloat() * 120f, random.nextFloat() * 120f) }
            scratch.ensure(n)
            for (i in 0 until n) scratch.radius[i] = if (random.nextFloat() < 0.6f) 4f + random.nextFloat() * 3f else 0f
            val badge = scratch.radius.copyOf(n)
            val from = if (round % 2 == 0 || n == 0) null else (0 until n).filter { random.nextFloat() < 0.3f }
            restackOrderInto(at, scratch.radius, 15f, scratch, from)
            val buffered = scratch.order.copyOf(scratch.count).toList()
            assertEquals(plainRestackOrder(at, badge, 15f, from), buffered, "round $round, $n pieces, from $from")
            assertEquals(buffered, restackOrder(at, badge, 15f, from).toList())
            wanted += buffered.size
        }
        assertTrue(wanted > 1000, "the boards are crowded: $wanted pieces drawn again")
    }

    /**
     * A frame's [RestackScratch.ensure] clears what the last frame left in [RestackScratch.radius]
     * and [RestackScratch.badgeOf], on a board of the same size, a smaller one and a larger one: a
     * piece that lost its badge since keeps no reach.
     */
    @Test
    fun aRestackBufferForgetsTheLastFramesBadges() {
        val scratch = RestackScratch()
        val piece = CentrePiece("bel", Offset(1f, 2f), "France", own = false, badge = true)
        for ((last, next) in listOf(5 to 5, 5 to 3, 3 to 8)) {
            scratch.ensure(last)
            for (i in 0 until last) {
                scratch.radius[i] = 6f
                scratch.badgeOf[i] = piece
            }
            scratch.ensure(next)
            for (i in 0 until next) {
                assertEquals(0f, scratch.radius[i], "radius $i after $last then $next pieces")
                assertEquals(null, scratch.badgeOf[i], "badge $i after $last then $next pieces")
            }
        }
    }
}
