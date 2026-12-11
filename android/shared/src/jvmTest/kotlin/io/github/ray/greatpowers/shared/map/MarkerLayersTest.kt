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
 * K3 supply centres: an empty centre is a mark in its owner's colour at its SC anchor; a unit on a
 * centre gets a ring in the centre owner's colour around its token, gold when the owner is the
 * human. Marks that a token or ring touches are drawn above the tokens.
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
    fun classicalStartHas22RingsAnd12EmptyMarks() {
        assertEquals(34, model.scAnchors().size)
        assertEquals(22, start.units.size)
        val pieces = centrePieces(model, start)
        assertEquals(34, pieces.size)
        assertEquals(22, pieces.count { it.ring })
        assertEquals(12, pieces.count { !it.ring })
        assertEquals(neutralAtStart, pieces.filter { !it.ring }.map { it.province }.toSet())
        assertTrue(pieces.filter { !it.ring }.all { it.owner == null && !it.gold }, "start marks are neutral")
        // Every ring sits on its unit's anchor, in the colour of its home power.
        for (u in start.units) {
            val ring = pieces.of(u.province.substringBefore('/'))
            assertTrue(ring.ring)
            assertEquals(model.unitAnchor(u.province), ring.at)
            assertEquals(u.nation, ring.owner)
        }
    }

    @Test
    fun goldOnlyOnTheHumansCentres() {
        val pieces = centrePieces(model, start)
        assertEquals("England", start.human)
        assertEquals(setOf("lon", "edi", "lvp"), pieces.filter { it.gold }.map { it.province }.toSet())
    }

    @Test
    fun aBotsOnlyGameHasNoGold() {
        val pieces = centres(start.units, start.supplyCenters, human = "")
        assertTrue(pieces.none { it.gold }, "gold with no human: ${pieces.filter { it.gold }}")
        assertEquals(22, pieces.count { it.ring })
    }

    @Test
    fun aRingTakesTheCentreOwnersColourNotTheUnits() {
        // A German army in Belgium, a French centre: the ring is French; gold only for France's player.
        val units = listOf(UnitDto(province = "bel", nation = "Germany", type = "Army"))
        val owners = mapOf("bel" to "France", "mun" to "Germany")
        val asEngland = centres(units, owners, human = "England")
        val bel = asEngland.of("bel")
        assertTrue(bel.ring)
        assertEquals("France", bel.owner)
        assertEquals(false, bel.gold)
        assertEquals(model.unitAnchor("bel"), bel.at)
        assertTrue(centres(units, owners, human = "France").of("bel").gold)
        assertEquals(false, centres(units, owners, human = "Germany").of("bel").gold)
        // The empty German centre is a German mark at its SC anchor, gold for Germany's player.
        val mun = centres(units, owners, human = "Germany").of("mun")
        assertEquals(false, mun.ring)
        assertEquals("Germany", mun.owner)
        assertTrue(mun.gold)
        assertEquals(model.scAnchors().getValue("mun"), mun.at)
    }

    @Test
    fun aNeutralCentreUnderAUnitGetsANeutralRing() {
        val hol = centres(listOf(UnitDto(province = "hol", nation = "Germany", type = "Army")), emptyMap(), human = "Germany").of("hol")
        assertTrue(hol.ring)
        assertNull(hol.owner)
        assertEquals(false, hol.gold)
    }

    @Test
    fun multiCoastUnitsCountForTheBaseCentre() {
        val cases = listOf("stp/nc" to "Russia", "stp/sc" to "Russia", "spa/nc" to "France", "spa/sc" to "France", "bul/ec" to "Turkey", "bul/sc" to "Turkey")
        for ((node, owner) in cases) {
            val base = node.substringBefore('/')
            val pieces = centres(listOf(UnitDto(province = node, nation = owner, type = "Fleet")), mapOf(base to owner), human = owner)
            val at = pieces.filter { it.province == base }
            assertEquals(1, at.size, "$node: one piece for $base, no extra mark")
            assertTrue(at[0].ring, "$node: ring")
            assertEquals(owner, at[0].owner)
            assertTrue(at[0].gold, "$node: the human's centre")
            assertEquals(model.unitAnchor(node), at[0].at, "$node: ring around the coast token")
        }
    }

    @Test
    fun aDislodgedUnitGetsNoRing() {
        // Retreat phase: England took Holland from Germany; the German army waits on its red disc.
        val units = listOf(UnitDto(province = "hol", nation = "England", type = "Army"))
        val dislodged = listOf(DislodgedDto("hol", "Germany", "Army", "bel"), DislodgedDto("mun", "Germany", "Army", "boh"))
        val pieces = centres(units, mapOf("mun" to "Germany"), human = "England", dislodged = dislodged)
        val hol = pieces.of("hol")
        assertTrue(hol.ring, "the attacker on hol follows the ring rule")
        assertEquals(model.unitAnchor("hol"), hol.at)
        // Munich holds only a dislodged unit: the centre counts as empty.
        val mun = pieces.of("mun")
        assertEquals(false, mun.ring)
        assertEquals(model.scAnchors().getValue("mun"), mun.at)
        assertEquals(1, pieces.count { it.ring })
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
    fun noTokenOrRingCoversAMarkDrawnUnderTheTokens() {
        for ((fit, density) in screens) for (zoom in listOf(MapViewport.TABLE_MIN_ZOOM, 1f, 1.65f, 2f, 4f)) {
            val (layers, tokens, sizes) = layersAt(fit, density, zoom)
            val (r, token) = sizes
            assertEquals(22, layers.rings.size)
            assertEquals(12, layers.under.size + layers.over.size)
            val ring = token * PieceSizes.RING_OUTER
            for (m in layers.under) for (t in tokens) {
                // Mark disc against the ring's square bounding box (the token and every ring fit in it).
                val half = ring / 2f
                val dx = (abs(m.at.x - t.x) - half).coerceAtLeast(0f)
                val dy = (abs(m.at.y - t.y) - half).coerceAtLeast(0f)
                val covered = dx * dx + dy * dy < r * r
                assertTrue(!covered, "mark ${m.province} at ${m.at} is under the token at $t (fit $fit, zoom $zoom)")
            }
        }
    }

    @Test
    fun marksAboveTokensKeepTheirAnchor() {
        val marks = listOf(CentrePiece("a", Offset(0f, 0f), null, false, ring = false), CentrePiece("b", Offset(100f, 0f), null, false, ring = false))
        val layers = layerCentres(marks, listOf(Offset(3f, 3f)), markerRadius = 4f, tokenSize = 15f)
        assertEquals(listOf("a"), layers.over.map { it.province })
        assertEquals(listOf("b"), layers.under.map { it.province })
        assertEquals(Offset(0f, 0f), layers.over.single().at)
    }

    @Test
    fun aRingReachesFurtherThanItsToken() {
        // A mark just outside a bare token's box but inside its ring's box goes above the tokens.
        val ring = CentrePiece("r", Offset(0f, 0f), "France", false, ring = true)
        val mark = CentrePiece("m", Offset(15f / 2f + 4f + 2f, 0f), null, false, ring = false)
        assertEquals(listOf("m"), layerCentres(listOf(ring, mark), listOf(Offset(0f, 0f)), 4f, 15f).over.map { it.province })
        val bare = layerCentres(listOf(mark), listOf(Offset(0f, 0f)), 4f, 15f)
        assertEquals(listOf("m"), bare.under.map { it.province })
    }

    @Test
    fun aRingMovesWithItsTokenDuringTheAnimation() {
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
        val kieRing = pieces.of("kie")
        assertTrue(kieRing.ring)
        assertEquals(mid, kieRing.at, "the ring is centred on the moving token")
        assertTrue(kieRing.gold)
        assertTrue(pieces.of("ber").ring)
        // The dislodged Munich army has no ring: its centre shows its mark.
        assertEquals(false, pieces.of("mun").ring)
        assertEquals(model.scAnchors().getValue("mun"), pieces.of("mun").at)
        // Holland is still empty until the fleet arrives.
        assertEquals(false, pieces.of("hol").ring)
        assertEquals(2, pieces.count { it.ring })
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
        assertTrue(after.of("hol").gold)
        assertNull(after.of("bel").owner, "an empty toNation leaves the centre unowned")
        // A unit staying on the captured centre: its ring recolours too.
        val stays = at(1f, listOf(AnimToken("hol", "hol", "England", "Army", model.unitAnchor("hol")!!, 1f, dislodged = false))).of("hol")
        assertTrue(stays.ring)
        assertEquals("England", stays.owner)
        assertTrue(stays.gold)
    }

    @Test
    fun aRingStaysWithTheAttackerWhileTheDefenderSlidesAway() {
        // The dislodge step: both tokens are on bel and the loser is sliding, not dislodged yet; list order must not matter.
        val bel = model.unitAnchor("bel")!!
        val attacker = AnimToken("pic", "bel", "France", "Army", bel, 1f, dislodged = false)
        val defender = AnimToken("bel", "bel", "Germany", "Army", bel + Offset(8f, -8f), 1f, dislodged = false, sliding = true)
        for (tokens in listOf(listOf(attacker, defender), listOf(defender, attacker))) {
            val sample = AnimSample(tokens, emptyList(), emptyList(), 0, "dislodge", 2200, false)
            val ring = animCentrePieces(model.scAnchors(), sample, mapOf("bel" to "Germany"), human = "").of("bel")
            assertTrue(ring.ring)
            assertEquals(bel, ring.at, "the ring stays on the attacker")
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
    fun aRingStaysWithTheAttackerWhenTwoMovementReportsPlayInOneAdvance() {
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
                val ring = animCentrePieces(model.scAnchors(), sample, mapOf("bel" to "Germany"), human = "").of("bel")
                assertTrue(ring.ring, "$name at $t: the attacker holds bel")
                assertEquals(attacker.at, ring.at, "$name at $t (${sample.segment}): the ring left the attacker for the defender at ${defender.at}")
                assertEquals(bel, ring.at, "$name at $t")
                checked++
            }
            assertTrue(checked >= TurnTimeline.DISLODGE_MS / 10, "$name: only $checked samples after the motion step")
        }
    }

    @Test
    fun aBuildCrossFadesTheMarkIntoItsRing() {
        val bel = model.unitAnchor("bel")!!
        val sample = AnimSample(listOf(AnimToken("build:bel", "bel", "France", "Army", bel, 0.3f, dislodged = false)), emptyList(), emptyList(), 0, "build", 100, false)
        val bels = animCentrePieces(model.scAnchors(), sample, mapOf("bel" to "France"), human = "").filter { it.province == "bel" }
        val ring = bels.single { it.ring }
        val mark = bels.single { !it.ring }
        assertEquals(0.3f, ring.alpha, 1e-4f)
        assertEquals(0.7f, mark.alpha, 1e-4f)
        assertEquals(model.scAnchors().getValue("bel"), mark.at)
        assertEquals("France", mark.owner)
    }
}
