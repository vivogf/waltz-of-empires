package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The visible support line in the real Task10 scene 3 shell (Venice supports Etruria into
 * Rhaetia on the Ancient Mediterranean, planned at the short phone's fit and zoom 4), and a
 * normal support path that must keep its first middle join and straight line.
 */
class SupportJoinVisibilityTest {
    private val model get() = AmBotGame.model
    private val screen = TestScreen.SHORT
    private val pxPerDp = screen.density.density
    private val fit = MapViewport.fitScale(model.width, model.height, screen.size.width, screen.size.height)
    private val tokenPx = PieceSizes.TOKEN_DP * pxPerDp
    private val linePx = RESULT_LINE_WIDTH.value * pxPerDp

    private fun length(pts: List<Offset>): Float = pts.zipWithNext { a, b -> (b - a).getDistance() }.sum()

    private fun distanceTo(p: Offset, pts: List<Offset>): Float =
        pts.zipWithNext { a, b ->
            val v = b - a
            val l2 = v.x * v.x + v.y * v.y
            val t = if (l2 == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / l2).coerceIn(0f, 1f)
            (a + v * t - p).getDistance()
        }.min()

    private fun fraction(p: Offset, pts: List<Offset>): Float {
        val total = length(pts)
        var best = Float.MAX_VALUE
        var at = 0f
        var run = 0f
        for ((a, b) in pts.zipWithNext()) {
            val v = b - a
            val l = v.getDistance()
            val t = if (l == 0f) 0f else (((p - a).x * v.x + (p - a).y * v.y) / (l * l)).coerceIn(0f, 1f)
            val d = (a + v * t - p).getDistance()
            if (d < best) { best = d; at = run + t * l }
            run += l
        }
        return if (total == 0f) 0f else at / total
    }

    /** The legal Spring 2 shell of Task10 scene 3: Rome's Army at Rhaetia and Venice. */
    private fun sceneLayer() = ResultsLayer(
        units = listOf(UnitDto("rha", "Rome", "Army"), UnitDto("ven", "Rome", "Army")),
        retreating = emptyList(),
        centres = AmBotGame.start.supplyCenters,
        marks = listOf(
            ResultMark(listOf("etr", "Move", "rha"), "Rome", "success", own = true),
            ResultMark(listOf("ven", "Support", "etr", "rha"), "Rome", "success", own = true),
        ),
        centreChanges = emptyList(),
    )

    /** A small map of square provinces around [anchors] for purposeful result-geometry cases. */
    private fun syntheticBoard(width: Int, height: Int, anchors: Map<String, Offset>): MapModel {
        fun num(v: Float): String = if (v == v.toInt().toFloat()) v.toInt().toString() else v.toString()
        fun square(at: Offset): String {
            val left = (at.x - 2f).roundToInt()
            val top = (at.y - 2f).roundToInt()
            return "M$left $top" + "l4 0l0 4l-4 0z"
        }
        val provinces = anchors.entries.joinToString(",") { (id, at) ->
            "{\"id\":\"$id\",\"kind\":\"land\",\"path\":\"${square(at)}\",\"label\":{\"x\":${num(at.x)},\"y\":${num(at.y)}}}"
        }
        val units = anchors.entries.joinToString(",") { (id, at) ->
            "\"$id\":[${num(at.x)},${num(at.y)}]"
        }
        val json = "{\"version\":1,\"variant\":\"test\",\"width\":$width,\"height\":$height," +
            "\"provinces\":[$provinces],\"anchors\":{\"unit\":{$units}},\"tiles\":{},\"powers\":{\"Rome\":{\"color\":\"#2040A0\"}}}"
        return MapModel(MapJsonCodec.decode(json, placement = null), "test")
    }

    @Test
    fun veniceSupportOfEtruriaIntoRhaetiaShowsADashedLineOnItsMove() {
        val shape = sceneLayer()
        val zoom = 4f
        val plannedZoom = planZoom(zoom)
        assertEquals(zoom, plannedZoom, 1e-4f, "zoom 4 is the scene's planning step")
        val shapes = plannedResults(model, shape, fit, zoom, tokenPx, linePx, AmBotGame.PLAYER)
        assertEquals(listOf(0, 1), shapes.map { it.index })
        val move = shapes.single { it.index == 0 }
        val support = shapes.single { it.index == 1 }
        assertEquals(ResultKind.Move, move.kind)
        assertEquals(ResultKind.SupportMove, support.kind)
        assertFalse(move.failed || support.failed)
        assertTrue(move.points.size >= 2 && support.points.size >= 2)
        assertTrue(support.points.all { it.x.isFinite() && it.y.isFinite() }, "support has non-finite points: ${support.points}")

        // The support joins the one intended move, at the end of its own line.
        assertEquals(
            1,
            shapes.count { it.kind == ResultKind.Move || it.kind == ResultKind.Retreat || it.kind == ResultKind.Convoy },
            "the shell has more than its intended move",
        )
        val join = assertNotNull(support.join, "Venice's support has no join on Etruria -> Rhaetia")
        assertTrue(distanceTo(join, move.points) < 1e-2f, "join $join is off Etruria -> Rhaetia ${move.points}")
        assertTrue((support.points.last() - join).getDistance() < 1e-4f, "support line does not end at its join $join")
        val at = fraction(join, move.points)
        assertTrue(at in 0.45f..0.65f, "join at $at of Etruria -> Rhaetia is not a middle join")

        // One dash and one gap of the dashed support line at the width the own mark draws
        // (RESULT_LINE_WIDTH * OWN_WIDTH, with the shared dash/gap shares) is the least length
        // that reads as dashes rather than a stub.
        val contentWidth = linePx / plannedZoom
        val drawnWidth = resultLineWidth(contentWidth, own = true)
        val minVisible = supportDashSpan(drawnWidth)
        val lineLength = length(support.points)
        assertTrue(
            lineLength >= minVisible - 1e-3f,
            "Venice's support line is $lineLength content px, under one dash and gap ($minVisible) at $drawnWidth own line width",
        )
    }

    @Test
    fun aNormalSupportPathKeepsItsFirstMiddleJoinAndStraightLine() {
        // Gaul supports Etruria into Rhaetia from a clear distance: the original planner takes
        // the first candidate (0.56 of the move, no bend) and this change must leave it as is.
        val layer = ResultsLayer(
            units = listOf(UnitDto("rha", "Rome", "Army"), UnitDto("gau", "Rome", "Army")),
            retreating = emptyList(),
            centres = AmBotGame.start.supplyCenters,
            marks = listOf(
                ResultMark(listOf("etr", "Move", "rha"), "Rome", "success", own = true),
                ResultMark(listOf("gau", "Support", "etr", "rha"), "Rome", "success", own = true),
            ),
            centreChanges = emptyList(),
        )
        val zoom = 4f
        val shapes = plannedResults(model, layer, fit, zoom, tokenPx, linePx, AmBotGame.PLAYER)
        val move = shapes.single { it.index == 0 }
        val support = shapes.single { it.index == 1 }
        assertEquals(ResultKind.SupportMove, support.kind)
        val join = assertNotNull(support.join)
        val expected = pointAt(move.points, 0.56f)
        assertTrue((join - expected).getDistance() < 1e-3f, "normal support join $join != first middle candidate $expected")
        val source = assertNotNull(model.unitAnchor("gau")) * fit
        assertTrue(
            support.points.all { distanceTo(it, listOf(source, join)) < 1e-2f },
            "normal support line changed from the straight line to its join",
        )
        val contentWidth = linePx / planZoom(zoom)
        val minVisible = supportDashSpan(resultLineWidth(contentWidth, own = true))
        assertTrue(length(support.points) >= minVisible, "normal support line unexpectedly short")
    }

    @Test
    fun ownSupportBetweenForeignAndOwnDashSpanImprovesWhileForeignIsUnchanged() {
        // Move a -> b is horizontal (10,10) -> (20,10); s sits straight above the first join
        // (0.56 of the trimmed move) so the trimmed straight support is 5.7 base line widths:
        // above a foreign dash+gap (4.2) but below an own one (5.88). A bent candidate of the
        // same move is longer than 5.88, so only the own mark should switch to it.
        val model = syntheticBoard(
            30,
            25,
            linkedMapOf(
                "a" to Offset(10f, 10f),
                "b" to Offset(20f, 10f),
                "s" to Offset(15.472f, 16.3f),
            ),
        )
        fun layer(supportOwn: Boolean) = ResultsLayer(
            units = listOf(UnitDto("b", "Rome", "Army"), UnitDto("s", "Rome", "Army")),
            retreating = emptyList(),
            centres = emptyMap(),
            marks = listOf(
                ResultMark(listOf("a", "Move", "b"), "Rome", "success", own = true),
                ResultMark(listOf("s", "Support", "a", "b"), "Rome", "success", own = supportOwn),
            ),
            centreChanges = emptyList(),
        )
        fun shapes(layer: ResultsLayer) = plannedResults(model, layer, 1f, 1f, 1f, 1f, "Rome")

        val foreignLayer = layer(false)
        val ownLayer = layer(true)
        assertTrue(foreignLayer != ownLayer, "own and foreign layers compare equal")
        assertEquals(foreignLayer.units, ownLayer.units)
        assertEquals(foreignLayer.centres, ownLayer.centres)
        assertEquals(foreignLayer.marks[0], ownLayer.marks[0])
        assertEquals(foreignLayer.marks[1].copy(own = false), ownLayer.marks[1].copy(own = false))
        assertFalse(foreignLayer.marks[1].own)
        assertTrue(ownLayer.marks[1].own)

        val w = 1f
        val foreignSpan = supportDashSpan(resultLineWidth(w, own = false))
        val ownSpan = supportDashSpan(resultLineWidth(w, own = true))
        assertEquals(4.2f, foreignSpan, 1e-5f)
        assertEquals(5.88f, ownSpan, 1e-5f)

        // Both request orders at the same camera: own and foreign must never reuse each other's
        // plannedResults geometry.
        for (ownFirst in listOf(false, true)) {
            val first = shapes(if (ownFirst) ownLayer else foreignLayer).single { it.index == 1 }
            val second = shapes(if (ownFirst) foreignLayer else ownLayer).single { it.index == 1 }
            val own = if (ownFirst) first else second
            val foreign = if (ownFirst) second else first
            val move = shapes(foreignLayer).single { it.index == 0 }
            assertEquals(ResultKind.Move, move.kind)

            assertEquals(ResultKind.SupportMove, foreign.kind)
            assertFalse(foreign.failed)
            val oldLength = length(foreign.points)
            assertTrue(
                oldLength > foreignSpan && oldLength < ownSpan,
                "old selected support length $oldLength is not strictly between $foreignSpan and $ownSpan",
            )
            val foreignJoin = assertNotNull(foreign.join)
            assertTrue(
                (foreignJoin - pointAt(move.points, 0.56f)).getDistance() < 1e-3f,
                "foreign support left its straight first-middle join: $foreignJoin",
            )
            val source = assertNotNull(model.unitAnchor("s")) * 1f
            assertTrue(
                foreign.points.all { distanceTo(it, listOf(source, foreignJoin)) < 1e-2f },
                "foreign support is not the straight line to its first join",
            )

            assertEquals(ResultKind.SupportMove, own.kind)
            assertFalse(own.failed)
            val ownLength = length(own.points)
            assertTrue(
                ownLength >= ownSpan - 1e-3f,
                "own support length $ownLength is under one own dash and gap ($ownSpan)",
            )
            assertTrue(
                ownLength > oldLength + 0.1f,
                "own support did not get longer than the old selected stub: $ownLength vs $oldLength",
            )
            val ownJoin = assertNotNull(own.join)
            assertTrue(distanceTo(ownJoin, move.points) < 1e-3f, "own support join $ownJoin is off its move")
            assertTrue((own.points.last() - ownJoin).getDistance() < 1e-4f, "own support does not end at its join")
            assertTrue(
                own.points.any { distanceTo(it, foreign.points) > 0.1f },
                "own support kept the old straight geometry instead of using a longer candidate",
            )
        }
    }

    @Test
    fun aCutSupportKeepsItsCrossAndEveryHelperJoinsItsOwnMove() {
        // Two parallel, well-separated moves (a -> b at y=10, c -> d at y=30) have helpers s1
        // and s3 (s3 is cut), s2 on the second move. Wrong-move joins would lie on the other row.
        val model = syntheticBoard(
            40,
            45,
            linkedMapOf(
                "a" to Offset(10f, 10f),
                "b" to Offset(30f, 10f),
                "c" to Offset(10f, 30f),
                "d" to Offset(30f, 30f),
                "s1" to Offset(12f, 18f),
                "s2" to Offset(12f, 38f),
                "s3" to Offset(21.072f, 18f),
            ),
        )
        val layer = ResultsLayer(
            units = listOf(
                UnitDto("b", "Rome", "Army"),
                UnitDto("d", "Rome", "Army"),
                UnitDto("s1", "Rome", "Army"),
                UnitDto("s2", "Rome", "Army"),
                UnitDto("s3", "Rome", "Army"),
            ),
            retreating = emptyList(),
            centres = emptyMap(),
            marks = listOf(
                ResultMark(listOf("a", "Move", "b"), "Rome", "success", own = true),
                ResultMark(listOf("c", "Move", "d"), "Rome", "success", own = true),
                ResultMark(listOf("s1", "Support", "a", "b"), "Rome", "success", own = true),
                ResultMark(listOf("s2", "Support", "c", "d"), "Rome", "success", own = true),
                ResultMark(listOf("s3", "Support", "a", "b"), "Rome", "supportCut", own = true),
            ),
            centreChanges = emptyList(),
        )
        val shapes = plannedResults(model, layer, 1f, 1f, 1f, 1f, "Rome")
        val move1 = shapes.single { it.index == 0 }
        val move2 = shapes.single { it.index == 1 }
        assertEquals(ResultKind.Move, move1.kind)
        assertEquals(ResultKind.Move, move2.kind)
        assertTrue(distanceTo(move1.points.first(), move2.points) > 10f, "the two moves coincide")

        val helpers = listOf(
            Triple(2, move1, move2),
            Triple(3, move2, move1),
            Triple(4, move1, move2),
        )
        for ((index, intended, wrong) in helpers) {
            val support = shapes.single { it.index == index }
            assertEquals(ResultKind.SupportMove, support.kind, "helper $index kind")
            assertEquals(index == 4, support.failed, "helper $index failed flag")
            val join = assertNotNull(support.join, "helper $index has no join")
            assertEquals(
                ResultKind.Move,
                shapes.single { it.index == (if (index == 3) 1 else 0) }.kind,
                "helper $index intended move kind",
            )
            assertTrue((support.points.last() - join).getDistance() < 1e-4f, "helper $index does not end at its join")
            assertTrue(distanceTo(join, intended.points) < 1e-3f, "helper $index join $join is off its intended move")
            assertTrue(distanceTo(join, wrong.points) > 5f, "helper $index join $join lies on the wrong move")
            val at = fraction(join, intended.points)
            assertTrue(at in 0.4f..0.7f, "helper $index join is at $at, not a middle join")
        }

        val cut = shapes.single { it.index == 4 }
        assertTrue(cut.failed, "cut support is not marked failed")
        val cross = assertNotNull(cut.cross, "cut support lost its cross marker")
        assertTrue(distanceTo(cross, cut.points) < 1e-2f, "cut cross $cross is off its support line")
        val cutJoin = assertNotNull(cut.join, "cut support lost its join")
        assertTrue(distanceTo(cutJoin, move1.points) < 1e-3f, "cut support joined the wrong move")
        assertTrue(distanceTo(cutJoin, move2.points) > 5f, "cut support join lies on the other move")
    }
}
