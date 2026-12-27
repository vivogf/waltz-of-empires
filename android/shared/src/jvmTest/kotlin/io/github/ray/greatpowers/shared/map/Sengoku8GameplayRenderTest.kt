package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.EnemyReach
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.ResultMark
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class Sengoku8GameplayRenderTest {
    private val model = ShippedMap.modelOf("sengoku8")
    private val out = File("build/reports/sengoku8").apply { mkdirs() }

    private val tiles: suspend (TileKey) -> ImageBitmap = { key ->
        File("src/commonMain/composeResources/" + TilePlanner.tilePath("sengoku8", key)).readBytes().decodeToImageBitmap()
    }

    private fun openingState(): StateDto {
        val base = CoreJson.decodeFromString(
            GameHandleDto.serializer(), Fixtures.read("new_game_classical_england.json"),
        ).state
        val units = listOf(
            UnitDto("biz", "Neutral", "Army"),
            UnitDto("bug", "Neutral", "Army"),
            UnitDto("hiz", "Neutral", "Army"),
            UnitDto("izm", "Neutral", "Army"),
            UnitDto("min", "Neutral", "Army"),
            UnitDto("mus", "Neutral", "Army"),
            UnitDto("yas", "Neutral", "Army"),
            UnitDto("ecg", "Uesugi", "Fleet"),
            UnitDto("koz", "Uesugi", "Army"),
            UnitDto("ecz", "Asakura", "Fleet"),
            UnitDto("omi", "Asakura", "Army"),
            UnitDto("iyo", "Chosokabe", "Fleet"),
            UnitDto("toa", "Chosokabe", "Fleet"),
            UnitDto("izu", "Hojo", "Fleet"),
            UnitDto("saa", "Hojo", "Army"),
            UnitDto("iwm", "Mori", "Army"),
            UnitDto("nag", "Mori", "Fleet"),
            UnitDto("mik", "Oda", "Fleet"),
            UnitDto("owa", "Oda", "Army"),
            UnitDto("osu", "Shimazu", "Fleet"),
            UnitDto("sat", "Shimazu", "Army"),
            UnitDto("kai", "Takeda", "Army"),
            UnitDto("sos", "Takeda", "Army"),
        )
        val scs = buildMap {
            for ((power, cfg) in model.json.powers) for (home in cfg.home) put(home, power)
            for (neutral in listOf("biz", "bug", "hiz", "izm", "min", "mus", "yas")) put(neutral, "Neutral")
        }
        val control = buildMap {
            putAll(scs)
            put("ise", "Oda"); put("shi", "Oda")
            put("har", "Asakura"); put("tan", "Asakura")
            put("awa", "Chosokabe"); put("sau", "Chosokabe")
            put("sur", "Hojo"); put("shs", "Hojo"); put("kaz", "Hojo")
            put("suo", "Mori"); put("aki", "Mori")
            put("hyg", "Shimazu")
            put("nos", "Takeda"); put("too", "Takeda")
            put("etc", "Uesugi"); put("dew", "Uesugi")
        }
        return base.copy(
            gameId = "sengoku8-check",
            variant = "sengoku8",
            human = "Asakura",
            phase = PhaseDto(1570, "Spring", "Movement"),
            units = units,
            dislodged = emptyList(),
            supplyCenters = scs,
            control = control,
            scCounts = model.json.powers.keys.associateWith { 2 },
            adjustments = emptyMap(),
            pendingOrders = emptyMap(),
            winner = "",
            finished = false,
            draw = false,
        )
    }

    @Test
    fun openingProvinceNamesClearUnitsAndSupplyMarkers() {
        val opening = openingState()
        val units = opening.units.map { it.province }
        val dislodged = opening.dislodged.map { it.province }
        for (language in listOf("en", "ru")) {
            val rest = BoardInk.rest(model, language, 1f, units, dislodged)
            assertEquals(model.json.provinces.size, rest.names.size, "$language: every province has a name")
            val covered = rest.names.filter { it.place == NamePlace.Covered }.map { it.id }
            assertTrue(covered.isEmpty(), "$language: opening names under pieces: $covered")
            for (zoom in ProvinceNamesSeatTest.ZOOMS) {
                val touching = rest.touching(zoom)
                assertTrue(touching.isEmpty(), "$language at ${zoom}×: opening names touching pieces: $touching")
            }
        }
    }

    @Test
    fun realJapanHitTestOwnerFillAndBorders() {
        assertEquals(81, model.json.provinces.size)
        for (p in model.json.provinces) {
            val ua = assertNotNull(model.unitAnchor(p.id), "no unitAnchor for ${p.id}")
            assertEquals(p.id, model.provinceAt(ua), "unitAnchor hit-test mismatch for ${p.id}")
            val vc = assertNotNull(model.geometry.visualCentres[p.id], "no visualCentre for ${p.id}")
            assertEquals(p.id, model.provinceAt(vc), "visualCentre hit-test mismatch for ${p.id}")
        }
        for ((id, sc) in model.scAnchors()) {
            assertEquals(id, model.provinceAt(sc), "scAnchor hit-test mismatch for $id")
        }

        // Lake Biwa (center ~2120, 2215) is selectable as omi but must NOT be covered by omi's political fill.
        val biwaWater = Offset(2120f, 2215f)
        assertEquals("omi", model.provinceAt(biwaWater), "Lake Biwa should hit-test to omi")
        val omiPaint = assertNotNull(model.paintOutline("omi"), "omi must have paintPath cutting out Lake Biwa")
        assertNull(ProvinceHitTester(mapOf("omi" to omiPaint)).hit(biwaWater.x, biwaWater.y), "omi paintPath covers Lake Biwa")

        // Uraga Channel / Tokyo Bay mouth owned strip is excluded from saa/kaz political fill.
        val saaPaint = assertNotNull(model.paintOutline("saa"), "saa must have paintPath clipping Tokyo Bay water")
        val kazPaint = assertNotNull(model.paintOutline("kaz"), "kaz must have paintPath clipping Tokyo Bay water")
        val uragaCheck = (2920..3040 step 4).firstNotNullOfOrNull { x ->
            (2040..2180 step 4).map { y -> Offset(x.toFloat(), y.toFloat()) }
                .firstOrNull { pt ->
                    val hit = model.provinceAt(pt)
                    (hit == "saa" && ProvinceHitTester(mapOf("saa" to saaPaint)).hit(pt.x, pt.y) == null) ||
                        (hit == "kaz" && ProvinceHitTester(mapOf("kaz" to kazPaint)).hit(pt.x, pt.y) == null)
                }
        }
        assertNotNull(uragaCheck, "expected Tokyo Bay / Uraga water excluded from saa/kaz paintPath")

        // Border classification: land-land power/province, sea-sea, coast=null, _imp=null.
        val control = mapOf("owa" to "Oda", "mik" to "Oda", "omi" to "Asakura", "min" to "Neutral")
        assertEquals(BorderKind.Province, model.geometry.borderKind("owa", "mik", control))
        assertEquals(BorderKind.Power, model.geometry.borderKind("omi", "min", control))
        assertEquals(BorderKind.Sea, model.geometry.borderKind("osa", "inl", control))
        assertNull(model.geometry.borderKind("owa", "tse", control))
        assertNull(model.geometry.borderKind("mut", "tsu", control))
        assertNull(model.geometry.borderKind("_imp", "tsu", control))
        assertNull(model.geometry.borderKind("_imp", "tus", control))
    }

    @Test
    fun resultGeometryHandlesMovesSupportsConvoysAndAllSixBridges() {
        val state = openingState()
        val extraUnits = state.units + listOf(
            UnitDto("awa", "Chosokabe", "Army"),
            UnitDto("kii", "Oda", "Army"),
            UnitDto("bit", "Mori", "Army"),
            UnitDto("sau", "Chosokabe", "Army"),
            UnitDto("bug", "Shimazu", "Army"),
            UnitDto("chi", "Shimazu", "Army"),
            UnitDto("suo", "Mori", "Army"),
            UnitDto("shi", "Oda", "Army"),
            UnitDto("aki", "Mori", "Army"),
            UnitDto("inl", "Mori", "Fleet"),
            UnitDto("ise", "Oda", "Army"),
            UnitDto("kaw", "Asakura", "Army"),
        )
        // One crossing move/support per bridge, plus Seto convoy, cut support, support-hold, and bounce.
        val marks = listOf(
            ResultMark(listOf("awa", "Move", "kii"), "Chosokabe", "success", own = false),
            ResultMark(listOf("bit", "Move", "sau"), "Mori", "bounce", own = false),
            ResultMark(listOf("bug", "Move", "iyo"), "Shimazu", "bounce", own = false),
            ResultMark(listOf("chi", "Support", "nag", "sus"), "Shimazu", "success", own = false),
            ResultMark(listOf("iyo", "Move", "suo"), "Chosokabe", "bounce", own = false),
            ResultMark(listOf("mik", "Move", "shi"), "Oda", "success", own = false),
            ResultMark(listOf("aki", "Move", "iyo"), "Mori", "success", own = false, sailed = true),
            ResultMark(listOf("inl", "Convoy", "aki", "iyo"), "Mori", "success", own = false),
            ResultMark(listOf("omi", "Move", "yas"), "Asakura", "success", own = true),
            ResultMark(listOf("ise", "Support", "omi", "yas"), "Asakura", "supportCut", own = true),
            ResultMark(listOf("kaw", "Support", "yas", "yas"), "Asakura", "success", own = true),
            ResultMark(listOf("owa", "Move", "ise"), "Oda", "bounce", own = false),
        )
        val layer = ResultsLayer(
            units = extraUnits,
            retreating = emptyList(),
            centres = state.supplyCenters,
            marks = marks,
            centreChanges = listOf(ScChangeDto("yas", "Neutral", "Asakura")),
        )
        val fit = MapViewport.fitScale(model.width, model.height, TestScreen.PHONE.size.width, TestScreen.PHONE.size.height)
        val zoom = 4f
        val token = PieceSizes.TOKEN_DP * TestScreen.PHONE.density.density * zoom.pow(PieceSizes.GROWTH)
        val w = RESULT_LINE_WIDTH.value * TestScreen.PHONE.density.density
        val shapes = planResults(model, layer, fit * zoom, token, w, human = "Asakura")
        assertEquals(marks.size, shapes.size)
        val scale = fit * zoom
        for ((idx, shape) in shapes.withIndex()) {
            assertEquals(idx, shape.index)
            assertTrue(shape.points.isNotEmpty(), "empty points for mark ${shape.index}")
            assertTrue(shape.points.all { it.x.isFinite() && it.y.isFinite() }, "non-finite point for mark ${shape.index}")
            val m = marks[shape.index]
            when (shape.kind) {
                ResultKind.Move, ResultKind.Retreat -> {
                    assertNotNull(shape.head, "missing head for $m")
                    val from = model.unitAnchor(m.order[0])!! * scale
                    val to = model.unitAnchor(m.order[2])!! * scale
                    assertTrue(
                        (shape.points.first() - from).getDistance() < (shape.points.last() - from).getDistance(),
                        "move arrow reversed for $m",
                    )
                    assertTrue(
                        (shape.points.last() - to).getDistance() < (shape.points.first() - to).getDistance(),
                        "move arrow tip not aimed at target for $m",
                    )
                }
                ResultKind.SupportMove -> assertNotNull(shape.join, "missing join for $m")
                ResultKind.Convoy -> assertNotNull(shape.join, "missing convoy join for $m")
                ResultKind.SupportHold -> assertNotNull(shape.held, "missing held ring for $m")
            }
            if (m.result == "supportCut") {
                assertNotNull(shape.cross, "missing cross on cut support")
            }
        }
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private fun ComposeUiTest.shootAt(vp: MapViewport, at: Offset, zoom: Float, fileName: String) {
        runOnIdle {
            val s = vp.fitScale * zoom
            if (zoom <= 1.01f) {
                vp.moveTo(1f, 0f, 0f)
            } else {
                vp.moveTo(zoom, TestScreen.PHONE.size.width / 2f - at.x * s, TestScreen.PHONE.size.height / 2f - at.y * s)
            }
            vp.settle()
        }
        waitDrawn()
        Thread.sleep(300)
        waitDrawn()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, fileName))
    }

    @Test
    fun selectedBankLeavesBothEndsOfTheShortestBridgeVisible() = runAt(TestScreen.PHONE) {
        val state = openingState()
        val vp = MapViewport(model.width, model.height)
        val bridge = model.crossings.single { it.a == "chi" && it.b == "nag" }
        val centre = (bridge.start.toOffset() + bridge.end.toOffset()) / 2f
        val targets = mutableStateOf(emptySet<String>())
        val reach = mutableStateOf<EnemyReach?>(null)
        setContent {
            MapView(
                model, state, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, selected = "chi",
                targets = targets.value, reach = reach.value,
            )
        }
        waitDrawn()
        runOnIdle {
            val scale = vp.fitScale * 4f
            vp.moveTo(4f, vp.viewWidth / 2f - centre.x * scale, vp.viewHeight / 2f - centre.y * scale)
            vp.settle()
        }
        fun checkBeams(mode: String) {
            waitDrawn()
            val image = onRoot().captureToImage().toAwtImage()
            val at = vp.current().mapToView(centre.x, centre.y)
            // On this screen the near-vertical span is shorter than the minimum deck.
            // Both timber ends should survive the province outline, including the near bank.
            for (side in listOf(-1, 1)) {
                val beam = (7..10).any { distance ->
                    val colour = java.awt.Color(image.getRGB(at.x.toInt(), at.y.toInt() + side * distance))
                    colour.red in 185..235 && colour.green in 115..175 && colour.blue in 25..85
                }
                assertTrue(beam, "$mode missing deck beam on side $side of Chikuzen–Nagato")
            }
        }
        checkBeams("selected")
        runOnIdle { targets.value = setOf("nag") }
        checkBeams("destination")
        runOnIdle {
            targets.value = emptySet()
            reach.value = EnemyReach("Mori", setOf("nag"))
        }
        checkBeams("reach")
    }

    @Test
    fun renderSengoku8InAppScreenshots() = runAt(TestScreen.PHONE, "ru", 1f) {
        NameLayoutCache.clear()
        val state = openingState()
        val draftOrders = listOf(
            // Kansai / Ise / Kii
            listOf("omi", "Move", "yas"),
            listOf("ecz", "Move", "wak"),
            listOf("mik", "Move", "shi"),
            listOf("owa", "Support", "mik", "shi"),
            // Seto Inland Sea / Shikoku / Kyushu crossings
            listOf("iyo", "Move", "suo"),
            listOf("toa", "Move", "awa"),
            listOf("nag", "Move", "chi"),
            listOf("iwm", "Support", "nag", "chi"),
            // Kanto / Fuji / Izu
            listOf("saa", "Move", "kaz"),
            listOf("izu", "Move", "sab"),
            listOf("kai", "Support", "saa", "mus"),
            listOf("sos", "Move", "nos"),
        )
        val vp = MapViewport(model.width, model.height)
        setContent {
            MapView(model, state, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, orders = draftOrders)
        }
        waitDrawn()
        shootAt(vp, Offset(model.width / 2f, model.height / 2f), 1f, "sengoku8-ingame-full-ru.png")
        shootAt(vp, Offset(2120f, 2280f), 4f, "sengoku8-ingame-kansai-4x-ru.png")
        shootAt(vp, Offset(1320f, 2540f), 4f, "sengoku8-ingame-seto-4x-ru.png")
        shootAt(vp, Offset(2820f, 2080f), 4f, "sengoku8-ingame-kanto-4x-ru.png")
    }

    private fun kansaiBattle(): Pair<StateDto, ResultsLayer> {
        val state = openingState().copy(
            units = openingState().units + listOf(
                UnitDto("ise", "Oda", "Army"),
                UnitDto("kaw", "Asakura", "Army"),
                UnitDto("shi", "Oda", "Army"),
                UnitDto("awa", "Chosokabe", "Army"),
            ),
        )
        val marks = listOf(
            ResultMark(listOf("omi", "Move", "yas"), "Asakura", "success", own = true),
            ResultMark(listOf("owa", "Support", "omi", "yas"), "Asakura", "success", own = true),
            ResultMark(listOf("kaw", "Support", "yas", "yas"), "Asakura", "supportCut", own = true),
            ResultMark(listOf("mik", "Move", "shi"), "Oda", "bounce", own = false),
            ResultMark(listOf("awa", "Move", "kii"), "Chosokabe", "success", own = false),
            ResultMark(listOf("ise", "Support", "mik", "shi"), "Oda", "success", own = false),
        )
        val results = ResultsLayer(
            units = state.units,
            retreating = emptyList(),
            centres = state.supplyCenters,
            marks = marks,
            centreChanges = listOf(ScChangeDto("yas", "Neutral", "Asakura")),
        )
        return state to results
    }

    @Test
    fun renderSengoku8ResultsKansaiScreenshot() = runAt(TestScreen.PHONE, "ru", 1f) {
        NameLayoutCache.clear()
        val (state, results) = kansaiBattle()
        val vp = MapViewport(model.width, model.height)
        setContent {
            MapView(model, state, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles, results = results)
        }
        waitDrawn()
        shootAt(vp, Offset(2120f, 2290f), 4f, "sengoku8-ingame-results-kansai-ru.png")
    }

    @Test
    fun renderedOpeningNamesStayPutAcrossSixTimesZoom() = checkZoomBoundary(6f, openingState(), null)

    @Test
    fun renderedBattleNamesStayPutAcrossSevenAndAHalfTimesZoom() {
        val (state, results) = kansaiBattle()
        checkZoomBoundary(7.5f, state, results)
    }

    private fun checkZoomBoundary(threshold: Float, state: StateDto, results: ResultsLayer?) =
        runAt(TestScreen.PHONE, "en", 1f) {
            NameLayoutCache.clear()
            val viewport = MapViewport(model.width, model.height)
            val map = onNodeWithTag(MAP_TAG)
            val centre = Offset(2025f, 2350f)
            val started = CountDownLatch(1)
            val release = CountDownLatch(1)
            val previous = ProvinceNamesGate.before
            ProvinceNamesGate.before = {
                started.countDown()
                check(release.await(60, TimeUnit.SECONDS))
            }
            fun move(zoom: Float) = runOnIdle {
                val scale = viewport.fitScale * zoom
                viewport.moveTo(
                    zoom, TestScreen.PHONE.size.width / 2f - centre.x * scale,
                    TestScreen.PHONE.size.height / 2f - centre.y * scale,
                )
                viewport.settle()
                assertEquals(zoom, viewport.zoom)
            }
            try {
                setContent {
                    MapView(model, state, Modifier.fillMaxSize(), viewport = viewport, tileLoader = tiles, results = results)
                }
                waitUntil(timeoutMillis = 30_000) { started.count == 0L }
                runOnIdle {
                    viewport.touch()
                    viewport.gesture(Offset.Zero, Offset.Zero, MapViewport.MAX_MANUAL_ZOOM / viewport.zoom)
                    viewport.settle()
                }
                move(Float.fromBits(threshold.toBits() - 1))
                waitUntil(timeoutMillis = 30_000) { map.fetchSemanticsNode().config[MapTilesPendingKey] == 1 }
                waitForIdle()
                val withoutNames = map.captureToImage().toAwtImage()

                release.countDown()
                waitDrawn()
                mainClock.advanceTimeBy(400)
                val before = map.captureToImage().toAwtImage()
                val namePixels = changedPixels(withoutNames, before)
                assertTrue(namePixels >= 1000, "only $namePixels pixels show names below ${threshold}×")

                move(Float.fromBits(threshold.toBits() + 1))
                waitDrawn()
                val after = map.captureToImage().toAwtImage()
                assertTrue(changedPixels(withoutNames, after) >= 1000, "no names above ${threshold}×")
                val changed = changedPixels(before, after)
                val total = before.width * before.height
                assertTrue(changed <= total * 0.002, "$changed of $total pixels changed at ${threshold}×")
            } finally {
                release.countDown()
                ProvinceNamesGate.before = previous
            }
        }

    private fun changedPixels(a: BufferedImage, b: BufferedImage): Int {
        assertEquals(a.width, b.width)
        assertEquals(a.height, b.height)
        val first = a.getRGB(0, 0, a.width, a.height, null, 0, a.width)
        val second = b.getRGB(0, 0, b.width, b.height, null, 0, b.width)
        fun channelDiff(i: Int, shift: Int) =
            abs((first[i] ushr shift and 255) - (second[i] ushr shift and 255))
        return first.indices.count { i -> channelDiff(i, 16) > 32 || channelDiff(i, 8) > 32 || channelDiff(i, 0) > 32 }
    }
}
