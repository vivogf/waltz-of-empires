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
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ResultMark
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Bounded rendered evidence from the real MapView at the SHORT 1280x600 px frame, density 2,
 * Russian, fontScale 1.3, zoom 4, written to `build/task10-scenes/`:
 *
 * - Scene 1: AmBotGame Spring 6 Movement on the Ancient Mediterranean, Thebes -> Alexandria
 *   with Cyrene's support, all orders and then the move picked.
 * - Scene 2: Atlantic Colonies' ber, jam, mad and gor centres, each free and occupied by a
 *   fleet in the same camera frame.
 * - Scene 3: a synthetic Spring 2 result on the Ancient Mediterranean, Venice supporting
 *   Etruria -> Rhaetia, with the real Army types from the reach fixture.
 */
@OptIn(ExperimentalTestApi::class)
class Task10MapShotsTest {
    private val out = File("build/task10-scenes").apply { mkdirs() }
    private val pxPerDp = TestScreen.SHORT.density.density
    private val screenW = TestScreen.SHORT.size.width
    private val screenH = TestScreen.SHORT.size.height

    private val reachAncient by lazy {
        val path = "/reach/reach_ancientmediterranean.json"
        val text = Task10MapShotsTest::class.java.getResource(path)?.readText()
            ?: error("missing reach fixture $path")
        Json.parseToJsonElement(text).jsonObject
    }

    /** The shipped webp tiles of [model]'s map, loaded the way the app loads them. */
    private fun tiles(model: MapModel): suspend (TileKey) -> ImageBitmap = { key ->
        val path = "src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)
        File(path).readBytes().decodeToImageBitmap()
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) {
            onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0
        }
        waitForIdle()
    }

    /** Centers [c] (map pixels) on screen at [zoom] and lets the camera and tiles settle. */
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

    private fun ComposeUiTest.takeShot(name: String): Pair<ImageBitmap, PixelMap> {
        waitForIdle()
        waitDrawn()
        Thread.sleep(300)
        waitDrawn()
        val image = onRoot().captureToImage()
        assertEquals(screenW.toInt(), image.width, "$name width")
        assertEquals(screenH.toInt(), image.height, "$name height")
        val file = File(out, name)
        ImageIO.write(image.toAwtImage(), "png", file)
        assertTrue(file.length() > 0L, "$name was not written")
        return image to image.toPixelMap()
    }

    private fun near(a: Color, b: Color, tol: Float = 0.08f) =
        abs(a.red - b.red) < tol && abs(a.green - b.green) < tol && abs(a.blue - b.blue) < tol

    private fun PixelMap.at(p: Offset): Color = this[p.x.toInt().coerceIn(0, width - 1), p.y.toInt().coerceIn(0, height - 1)]

    private fun around(c: Offset, r: Float, n: Int = 8) = (0 until n).map { k ->
        val t = 2.0 * PI * k / n
        c + Offset(cos(t).toFloat() * r, sin(t).toFloat() * r)
    }

    /** An empty centre's mark: ink edge, owner fill and white centre dot, as drawScMark draws it. */
    private fun PixelMap.emptyDotAt(c: Offset, dot: Float, owner: Color): Boolean {
        val centre = near(at(c), Color.White)
        val fill = around(c, 0.5f * dot).count { near(at(it), owner) } >= 6
        val ink = around(c, 0.88f * dot).count { near(at(it), MapInk) } >= 6
        return centre && fill && ink
    }

    /** A centre badge on a token: white centre, owner fill inside and paper edge outside, as drawScBadge draws it. */
    private fun PixelMap.badgeAt(c: Offset, dot: Float, owner: Color, own: Boolean): Boolean {
        val m = dot * PieceSizes.BADGE_MARK
        val centre = near(at(c), Color.White)
        val fill = around(c, 0.5f * m).count { near(at(it), owner) } >= 6
        val edge = around(c, 1.1f * m).count { near(at(it), if (own) Color.White else MapPaper, 0.06f) } >= 6
        return centre && fill && edge
    }

    private fun hasRoom(p: Offset, r: Float) =
        p.x - r >= 0f && p.y - r >= 0f && p.x + r <= screenW && p.y + r <= screenH

    private fun assertShape(
        shapes: List<ResultShape>,
        index: Int,
        kind: ResultKind,
        label: String,
    ): ResultShape {
        val shape = assertNotNull(shapes.singleOrNull { it.index == index }, "$label produced no result geometry")
        assertEquals(kind, shape.kind, "$label kind")
        assertFalse(shape.failed, "$label is marked failed")
        assertTrue(shape.points.size >= 2, "$label has too few points: ${shape.points.size}")
        assertTrue(shape.points.all { it.finite() }, "$label has non-finite points: ${shape.points}")
        return shape
    }

    private fun ResultShape.assertHead(label: String) {
        val h = assertNotNull(head, "$label has no head")
        assertTrue(h.tip.finite(), "$label head tip is non-finite: ${h.tip}")
        assertTrue(h.direction.finite() && h.direction.getDistance() > 0f, "$label head direction is bad: ${h.direction}")
        assertTrue(h.length.isFinite() && h.length > 0f, "$label head length is bad: ${h.length}")
    }

    private fun Offset.finite() = x.isFinite() && y.isFinite()

    /**
     * The reach fixture's real unit type at [province] that can reach [canMoveTo]; when [phase] is
     * given only that position is consulted (e.g. Spring 2 Movement has Rome's Army at Venice).
     */
    private fun reachType(province: String, canMoveTo: String, phase: String? = null): String {
        val positions = reachAncient.getValue("positions").jsonArray.map { it.jsonObject }
        val units = positions
            .filter { phase == null || it.getValue("phase").jsonPrimitive.content == phase }
            .flatMap { it.getValue("units").jsonArray }
            .map { it.jsonObject }
        val unit = units.firstOrNull { u ->
            u.getValue("province").jsonPrimitive.content == province &&
                canMoveTo in u.getValue("moves").jsonArray.map { it.jsonPrimitive.content }
        } ?: error("reach fixture has no unit at $province that can move to $canMoveTo")
        return unit.getValue("type").jsonPrimitive.content
    }

    @Test
    fun ancientSpring6MovementThebesAlexandriaCyrene() = runAt(TestScreen.SHORT, locale = "ru", fontScale = 1.3f) {
        val model = AmBotGame.model
        val turn = AmBotGame.Turn("Spring 6")
        val layer = turn.layer
        val moveOrder = listOf("the", "Move", "ale")
        val supportOrder = listOf("cyr", "Support", "the", "ale")
        val moveIndex = layer.marks.indexOfFirst { it.order == moveOrder }
        val supportIndex = layer.marks.indexOfFirst { it.order == supportOrder }
        assertTrue(moveIndex >= 0, "$moveOrder missing from Spring 6 Movement marks")
        assertTrue(supportIndex >= 0, "$supportOrder missing from Spring 6 Movement marks")
        val picked = ResultFocus(
            selected = moveIndex,
            linked = linkedResults(layer.marks, moveIndex),
            start = moveOrder[0],
            target = resultTarget(moveOrder),
        )
        assertTrue(supportIndex in picked.linked, "picked Thebes -> Alexandria does not link Cyrene's support: ${picked.linked}")

        val vp = MapViewport(model.width, model.height)
        var focus by mutableStateOf<ResultFocus?>(null)
        val tiles = tiles(model)
        setContent {
            MapView(
                model,
                turn.state,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = tiles,
                results = layer,
                resultFocus = focus,
            )
        }
        waitDrawn()
        lookAt(vp, centreOf(model, "the", "ale", "cyr"))
        takeShot("scene1-ancient-spring6-movement-all.png")
        runOnIdle { focus = picked }
        takeShot("scene1-ancient-spring6-movement-picked.png")

        val view = vp.current()
        assertEquals(4f, view.zoom, 1e-3f, "scene1 camera is not at zoom 4")
        val shapes = plannedResults(
            model,
            layer,
            view.fitScale,
            view.zoom,
            PieceSizes.TOKEN_DP * pxPerDp,
            RESULT_LINE_WIDTH.value * pxPerDp,
            AmBotGame.PLAYER,
        )
        val move = assertShape(shapes, moveIndex, ResultKind.Move, "Thebes -> Alexandria")
        move.assertHead("Thebes -> Alexandria")
        val support = assertShape(shapes, supportIndex, ResultKind.SupportMove, "Cyrene supports Thebes -> Alexandria")
        val join = assertNotNull(support.join, "Cyrene's support has no join on Thebes -> Alexandria")
        assertTrue(
            distanceToLine(join, move.points) < 1f,
            "Cyrene's support join $join is off Thebes -> Alexandria ${move.points}",
        )
    }

    @Test
    fun atlanticColoniesCentreMarkersFreeAndOccupied() = runAt(TestScreen.SHORT, locale = "ru", fontScale = 1.3f) {
        val after = ShippedMap.modelOf("atlanticcolonies")
        val before = MapModel(
            MapJsonCodec.decode(
                File(ShippedMap.dir, "atlanticcolonies/map.json").readText(),
                placement = null,
            ),
            "atlanticcolonies",
        )
        val versions = listOf("before" to before, "after" to after)
        val owners = linkedMapOf(
            "ber" to "England",
            "jam" to "England",
            "mad" to "France",
            "gor" to "France",
        )
        // Independent geometry at this camera: a badge tap lands in the sea around the island.
        val badgeTarget = mapOf("ber" to "btr", "jam" to "wca", "mad" to "cse")
        val baseFor = { model: MapModel ->
            val homes = model.json.powers.flatMap { (nation, power) -> power.home.map { it to nation } }.toMap()
            val supply = homes + owners
            ShippedMap.start.copy(
                variant = model.mapId,
                human = "Spain",
                units = emptyList(),
                dislodged = emptyList(),
                supplyCenters = supply,
                control = supply,
            )
        }
        val gorBefore = before.scAnchors().getValue("gor")
        val gorAfter = after.scAnchors().getValue("gor")
        assertEquals(Offset(2779.2f, 1487.1f), gorBefore)
        assertEquals(Offset(2783.8f, 1484f), gorAfter)
        assertEquals("gor", after.provinceAt(gorAfter))

        var currentModel by mutableStateOf(before)
        var board by mutableStateOf(baseFor(before))
        val vp = MapViewport(before.width, before.height)
        val tiles = tiles(before)
        var lastPick: String? = null
        var picks = 0
        setContent {
            MapView(
                currentModel,
                board,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = tiles,
                onSelect = {
                    lastPick = it
                    picks++
                },
            )
        }
        waitDrawn()
        lookAt(vp, centreOf(before, "ber", "jam", "mad", "gor"))
        val camera = vp.current()
        assertEquals(4f, camera.zoom, 1e-3f, "scene2 camera is not at zoom 4")

        fun tapAt(at: Offset, label: String): String? {
            val beforePicks = picks
            onNodeWithTag(MAP_TAG).performTouchInput { click(at) }
            waitForIdle()
            assertEquals(beforePicks + 1, picks, "scene2 $label tap at $at did not reach onSelect")
            return lastPick
        }

        fun assertCamera(view: MapViewState, label: String) {
            assertEquals(camera.zoom, view.zoom, 1e-4f, "scene2 $label zoom")
            assertEquals(camera.fitScale, view.fitScale, 1e-6f, "scene2 $label fitScale")
            assertEquals(camera.offsetX, view.offsetX, 1e-3f, "scene2 $label offsetX")
            assertEquals(camera.offsetY, view.offsetY, 1e-3f, "scene2 $label offsetY")
        }

        val badges = linkedMapOf<String, MutableMap<String, String?>>()
        for ((version, model) in versions) {
            if (version != "before") {
                runOnIdle {
                    currentModel = model
                    board = baseFor(model)
                }
                waitForIdle()
                waitDrawn()
            }
            for ((id, owner) in owners) {
                val prefix = "scene2-atlantic-$version-$id"
                val freeShot = takeShot("$prefix-free.png").second
                val freeView = vp.current()
                assertCamera(freeView, "$version $id free")
                val grow = freeView.zoom.pow(PieceSizes.GROWTH)
                val token = PieceSizes.TOKEN_DP * pxPerDp * grow
                val dot = PieceSizes.MARK_DP * pxPerDp * grow
                val ownerColour = model.powerColors.getValue(owner)
                if (version == "after" && id == "jam") {
                    // The Eastern Caribbean name crossed the Windward Islands dot in this frame.
                    val windward = model.scAnchors().getValue("wis")
                    val at = freeView.mapToView(windward.x, windward.y)
                    val blue = model.powerColors.getValue(board.supplyCenters.getValue("wis"))
                    assertTrue(hasRoom(at, dot + 2f), "Windward Islands centre is outside the frame")
                    val fill = around(at, dot * 0.5f, 32).count { near(freeShot.at(it), blue) }
                    val ring = around(at, dot * 0.88f, 32).count { near(freeShot.at(it), MapInk) }
                    assertTrue(fill >= 29 && ring >= 29, "Windward Islands centre crossed by ink: fill $fill/32, ring $ring/32")
                }
                val sc = model.scAnchors().getValue(id)
                val scAt = freeView.mapToView(sc.x, sc.y)
                assertTrue(hasRoom(scAt, dot + 2f), "$version $id free centre is outside the frame: $scAt")
                val freeDot = freeShot.emptyDotAt(scAt, dot, ownerColour)
                assertTrue(freeDot, "$version $id free marker is not drawn at $scAt")
                val freeTap = tapAt(scAt, "$version $id free centre")
                assertEquals(id, freeTap, "$version $id free centre tap at $scAt")

                // The centres are occupied in listed order: each free shot shows its centre still
                // free, then its fleet lands on it, in the same camera frame throughout.
                board = board.copy(units = board.units + UnitDto(id, owner, "Fleet"))
                val occupiedShot = takeShot("$prefix-occupied.png").second
                val occupiedView = vp.current()
                assertCamera(occupiedView, "$version $id occupied")
                val anchor = assertNotNull(model.unitAnchor(id), "no unit anchor for $id")
                val tokenAt = occupiedView.mapToView(anchor.x, anchor.y)
                val badgeAt = scBadgeCentre(tokenAt, token)
                assertTrue(hasRoom(tokenAt, token / 2f + 2f), "$version $id fleet centre is outside the frame: $tokenAt")
                assertTrue(
                    hasRoom(badgeAt, scBadgeRadius(dot, false) + 2f),
                    "$version $id occupied badge is outside the frame: $badgeAt",
                )
                val occupiedBadge = occupiedShot.badgeAt(badgeAt, dot, ownerColour, own = false)
                assertTrue(
                    occupiedBadge,
                    "$version $id occupied fleet badge is not drawn at $badgeAt",
                )
                val fleetTap = tapAt(tokenAt, "$version $id fleet centre")
                assertEquals(id, fleetTap, "$version $id fleet centre tap at $tokenAt")
                val badgeTap = tapAt(badgeAt, "$version $id badge centre")
                val expectedBadge = badgeTarget[id]
                if (expectedBadge != null) {
                    assertEquals(expectedBadge, badgeTap, "$version $id badge tap at $badgeAt")
                } else {
                    println("TAP\tscene2\tgor-diagnostic\tversion=$version\tbadgeTarget=${badgeTap ?: "none"}\tbadgeAt=${badgeAt.x},${badgeAt.y}")
                }
                badges.getOrPut(id) { linkedMapOf() }[version] = badgeTap
                println(
                    "TAP\tscene2\tversion=$version\tid=$id\tfreeDot=$freeDot\toccupiedBadge=$occupiedBadge" +
                        "\tfreeTap=${freeTap ?: "none"}\tfleetTap=${fleetTap ?: "none"}\tbadgeTap=${badgeTap ?: "none"}",
                )
            }
        }

        for (id in owners.keys) {
            val beforeTap = badges.getValue(id).getValue("before")
            val afterTap = badges.getValue(id).getValue("after")
            assertEquals(beforeTap, afterTap, "$id badge target changed between before and after")
            println("TAP\tscene2\tbadge\tid=$id\tbefore=${beforeTap ?: "none"}\tafter=${afterTap ?: "none"}\tsame=true")
        }
        println("TAP\tscene2\tgor\tscBefore=${gorBefore.x},${gorBefore.y}\tscAfter=${gorAfter.x},${gorAfter.y}\tunchanged=${gorBefore == gorAfter}")
        println("TAP\tscene2\tgor\tbadgeBefore=${badges.getValue("gor").getValue("before") ?: "none"}\tbadgeAfter=${badges.getValue("gor").getValue("after") ?: "none"}")
    }

    @Test
    fun ancientNearZeroSupportVeniceEtruriaRhaetia() = runAt(TestScreen.SHORT, locale = "ru", fontScale = 1.3f) {
        val model = AmBotGame.model
        val moveOrder = listOf("etr", "Move", "rha")
        val supportOrder = listOf("ven", "Support", "etr", "rha")
        // "every node" has the Army at Etruria that can move to Rhaetia; Spring 2 Movement has
        // Rome's real Army at Venice, whose reach includes Rhaetia.
        val movedType = reachType("etr", "rha", phase = "every node")
        val supportType = reachType("ven", "rha", phase = "Spring 2 Movement")
        val layer = ResultsLayer(
            units = listOf(
                UnitDto("rha", "Rome", movedType),
                UnitDto("ven", "Rome", supportType),
            ),
            retreating = emptyList(),
            centres = AmBotGame.start.supplyCenters,
            marks = listOf(
                ResultMark(moveOrder, "Rome", "success", own = true),
                ResultMark(supportOrder, "Rome", "success", own = true),
            ),
            centreChanges = emptyList(),
        )
        val vp = MapViewport(model.width, model.height)
        val tiles = tiles(model)
        setContent {
            MapView(
                model,
                AmBotGame.start,
                Modifier.fillMaxSize(),
                viewport = vp,
                tileLoader = tiles,
                results = layer,
            )
        }
        waitDrawn()
        lookAt(vp, centreOf(model, "ven", "etr", "rha"))
        takeShot("scene3-ancient-movement-ven-support-etr-rha.png")

        val view = vp.current()
        assertEquals(4f, view.zoom, 1e-3f, "scene3 camera is not at zoom 4")
        val shapes = plannedResults(
            model,
            layer,
            view.fitScale,
            view.zoom,
            PieceSizes.TOKEN_DP * pxPerDp,
            RESULT_LINE_WIDTH.value * pxPerDp,
            AmBotGame.PLAYER,
        )
        val move = assertShape(shapes, 0, ResultKind.Move, "Etruria -> Rhaetia")
        move.assertHead("Etruria -> Rhaetia")
        val support = assertShape(shapes, 1, ResultKind.SupportMove, "Venice supports Etruria -> Rhaetia")
        val join = assertNotNull(support.join, "Venice's support has no join on Etruria -> Rhaetia")
        assertTrue(
            distanceToLine(join, move.points) < 1f,
            "Venice's support join $join is off Etruria -> Rhaetia ${move.points}",
        )
    }
}
