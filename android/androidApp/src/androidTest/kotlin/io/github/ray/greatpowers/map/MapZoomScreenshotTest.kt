package io.github.ray.greatpowers.map

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Screenshots of the start position at 0.9× (the farthest zoom: the map in its frame on the
 * table), 1×, 1.65×, 2× and 4× (Balkans, Denmark, Aegean, Gibraltar), reached with real pinch
 * and drag input. Files `<variant>-<locale>-<zoom>[-area].png`
 * plus `<variant>-<locale>-zoom.txt` (measured zoom per shot) and
 * `<variant>-<locale>-1.00x-sc-markers.txt` (pixel check: every supply centre, mark or ring, visible at 1×) go to
 * the additional test output dir:
 * `androidApp/build/outputs/connected_android_test_additional_output/debugAndroidTest/connected/<device>/`.
 *
 * Instrumentation arguments: `variant` (default `classical`) and `locale` (per-app locale such
 * as `ru`; default: the device locale), e.g.
 * `-Pandroid.testInstrumentationRunnerArguments.locale=ru`.
 *
 * Two more arguments are additive; without them the run is the same as before:
 * - `ownedDen=true`: the start save with Denmark (`den`) owned by Germany. The test edits
 *   `supplyCenters` in the core's own save and loads it with the core, so the core derives the
 *   owner fill. The zoom file records the `control` the core reports. Files get the infix
 *   `-owned-den` after the locale.
 * - `coastOnly=true`: only the 2× and 4× shots of the Denmark, Aegean and Gibraltar areas (no
 *   1×, 1.65×, central 2× or Balkans shot). Files get the infix `-coast` and the run also writes
 *   `<prefix>-geometry.txt` (map origin and size on screen).
 * - `review=true`: the style review views of any map: the fit-screen 1× whole map and the 4×
 *   view of one coastal area ([reviewCoast]; none for maps without coasts, such as `pure`), plus
 *   the 4× views of the crowded label areas of the map ([labelAreas]). Files get the infix
 *   `-review`.
 * - `labels=true`: the province-name views of any map: 1×, then 1.65×, 2.2× and 4× on the
 *   busiest part of the map ([busiest]) and 2.2× and 4× on its crowded label areas. Files get
 *   the infix `-labels`.
 * - `focus=rom,tus`: a 4× view centred on the label anchor of each listed province. Files get
 *   the infix `-focus`.
 * - `human=England`: the human plays that power (default: a bots-only game), so the human's
 *   own centres show their gold rings. Files get the suffix `-human-<power>` after the other infixes.
 * - `zooms=0.9,2.2,3`: one view per listed zoom on the busiest part of the map ([busiest]);
 *   0.9 (or less) is «Show the whole map». Files get the infix `-zooms`.
 * - `at=ser`: with `zooms`, the views centre on that province's unit anchor instead. Files get
 *   the infix `-at-<id>`.
 * - `save=saves/v1/classical_england_s1902m_pending.json`: the game is that save from the test
 *   APK's assets instead of the start position (`variant` must match it). Files get the infix `-save`.
 * - `frame=true`: the table and frame views: 0.9× (whole map centred in its frame), 1×, 1.65×,
 *   2× pulled into the top-left and the bottom-right corner (one table margin past two edges),
 *   3×, then «Show the whole map» (0.9×, centred within 2 px). Files get the infix `-frame`;
 *   the zoom file also records the table strips of each corner and fit view.
 * - `relief=true` or `relief=false`: the «Relief up close» setting for the run (restored
 *   afterwards). With `true` files get the infix `-relief`.
 *
 * The modes other than `focus` and `frame` start with the 0.9× view and then pinch to 1×.
 */
@RunWith(AndroidJUnit4::class)
class MapZoomScreenshotTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun zoomLevels() {
        val args = InstrumentationRegistry.getArguments()
        val variant = args.getString("variant") ?: "classical"
        val ownedDen = args.getString("ownedDen") == "true"
        val coastOnly = args.getString("coastOnly") == "true"
        val review = args.getString("review") == "true"
        val labels = args.getString("labels") == "true"
        val frame = args.getString("frame") == "true"
        val focus = args.getString("focus")?.split(',')?.filter { it.isNotBlank() }.orEmpty()
        val human = args.getString("human").orEmpty()
        val at = args.getString("at").orEmpty()
        val saveAsset = args.getString("save").orEmpty()
        val relief = args.getString("relief")?.toBoolean()
        val zooms = args.getString("zooms")?.let { list ->
            list.split(',').map { s ->
                val z = s.trim().toFloatOrNull()
                require(z != null && z.isFinite()) { "zooms: bad value '$s' in '$list'" }
                z.coerceIn(MapTestDriver.FAR_ZOOM, 4f)
            }
        }.orEmpty()
        val config = NewGameConfig(variant, seed = 1, human = human, botLevel = "random")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as GreatPowersApplication
        // Core calls run here, before the activity starts: the Go bridge must not run on the main thread.
        val ownedSave = when {
            saveAsset.isNotEmpty() -> InstrumentationRegistry.getInstrumentation().context.assets.open(saveAsset).bufferedReader().use { it.readText() }
            ownedDen -> startSaveOwning(app, config, sc = "den", nation = "Germany")
            else -> null
        }
        val reliefBefore = app.settings.reliefNear.value
        relief?.let(app.settings::setReliefNear)
        try { withAppLocale(args.getString("locale")) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                var lang = "default"
                scenario.onActivity {
                    lang = it.resources.configuration.locales[0].language
                    if (ownedSave != null) app.loadGame(ownedSave) else app.startGame(config)
                }
                try {
                    val d = MapTestDriver(rule)
                    val prefix = "$variant-$lang" + (if (ownedDen) "-owned-den" else "") + (if (coastOnly) "-coast" else "") + (if (review) "-review" else "") + (if (labels) "-labels" else "") + (if (frame) "-frame" else "") + (if (focus.isNotEmpty()) "-focus" else "") + (if (zooms.isNotEmpty()) "-zooms" else "") + (if (saveAsset.isNotEmpty()) "-save" else "") + (if (at.isNotEmpty()) "-at-$at" else "") + (if (human.isNotEmpty()) "-human-$human" else "") + (if (relief == true) "-relief" else "")
                    val report = StringBuilder()
                    if (ownedDen) {
                        // The fixture must reach the core: den owned by Germany, con still by Turkey.
                        rule.waitUntil(30_000) { loadedControl(app)?.get("den") == "Germany" }
                        val control = loadedControl(app).orEmpty()
                        assertEquals("Turkey", control["con"])
                        report.append("control den=${control["den"]} con=${control["con"]} (core state after Load)\n")
                    }
                    d.waitReady(fitWhole = true)
                    val model = runBlocking { MapAssets.load(variant) }
                    fun shot(name: String, want: Float): Bitmap {
                        d.waitReady()
                        val v = d.viewState()
                        val bitmap = TestOutput.capture("$prefix-$name")
                        report.append("$name zoom=${"%.4f".format(v.zoom)} offset=(${v.offsetX}, ${v.offsetY}) fit=${v.fitScale}\n")
                        assertEquals("zoom of $name", want, v.zoom, want * 0.01f)
                        return bitmap
                    }

                    val central = midpoint(model, "vie", "ven")
                    if (zooms.isNotEmpty()) {
                        val busy = if (at.isNotEmpty()) requireNotNull(model.unitAnchor(at)) { "at: no province '$at'" } else busiest(model)
                        for (z in zooms) {
                            val far = z <= MapTestDriver.FAR_ZOOM + 0.001f
                            if (far) d.fitWhole() else {
                                d.zoomTo(z)
                                d.centerOn(busy)
                            }
                            shot("%.2fx".format(java.util.Locale.ROOT, z), if (far) MapTestDriver.FAR_ZOOM else z)
                        }
                    } else if (focus.isNotEmpty()) {
                        d.zoomTo(4f)
                        for (id in focus) {
                            val p = model.json.provinces.first { it.id == id }
                            d.centerOn(Offset(p.label.x, p.label.y))
                            shot("4.00x-$id", 4f)
                        }
                    } else if (frame) {
                        writeGeometry("$prefix-geometry.txt")
                        shot("0.90x", MapTestDriver.FAR_ZOOM)
                        checkCentred("0.90x", d, model, report)
                        d.zoomTo(1f)
                        shot("1.00x", 1f)
                        d.zoomTo(1.65f)
                        d.centerOn(central)
                        shot("1.65x", 1.65f)
                        // 2x with the view pulled as far as it goes into a corner: one table margin past two edges.
                        d.zoomTo(2f)
                        val (w, h) = d.viewportSize()
                        for ((name, dir) in listOf("tl" to Offset(1f, 1f), "br" to Offset(-1f, -1f))) {
                            repeat(5) { d.drag(Offset(dir.x * w * 0.8f, dir.y * h * 0.8f)) }
                            shot("2.00x-corner-$name", 2f)
                            report.append(strips(d, model))
                        }
                        d.zoomTo(3f)
                        d.centerOn(central)
                        shot("3.00x", 3f)
                        // «Show the whole map» after a pinch to 3x.
                        d.fitWhole()
                        shot("0.90x-fitwhole", MapTestDriver.FAR_ZOOM)
                        checkCentred("0.90x-fitwhole", d, model, report)
                    } else if (labels) {
                        shot("0.90x", MapTestDriver.FAR_ZOOM)
                        d.zoomTo(1f)
                        shot("1.00x", 1f)
                        val busy = busiest(model)
                        for (z in listOf(1.65f, 2.2f, 4f)) {
                            d.zoomTo(z)
                            d.centerOn(busy)
                            shot("%.2fx-busiest".format(java.util.Locale.ROOT, z), z)
                        }
                        for ((name, p) in labelAreas(model)) {
                            for (z in listOf(2.2f, 4f)) {
                                d.zoomTo(z)
                                d.centerOn(p)
                                shot("%.2fx-$name".format(java.util.Locale.ROOT, z), z)
                            }
                        }
                    } else if (review) {
                        writeGeometry("$prefix-geometry.txt")
                        shot("0.90x", MapTestDriver.FAR_ZOOM)
                        d.zoomTo(1f)
                        val fit = shot("1.00x", 1f)
                        // Recorded, not asserted: the review needs the 4x view of every map too.
                        runCatching { checkScMarkersVisible(fit, model, d.viewState(), shownGame(app), "$prefix-1.00x-sc-markers.txt") }
                        val areas = listOfNotNull(reviewCoast(model)) + labelAreas(model)
                        if (areas.isNotEmpty()) d.zoomTo(4f)
                        for ((name, p) in areas) {
                            d.centerOn(p)
                            shot("4.00x-$name", 4f)
                        }
                    } else if (coastOnly) {
                        writeGeometry("$prefix-geometry.txt")
                        val areas = coastAreas(model, central)
                        d.zoomTo(2f)
                        for ((name, p) in areas) {
                            d.centerOn(p)
                            shot("2.00x-$name", 2f)
                        }
                        d.zoomTo(4f)
                        for ((name, p) in areas) {
                            d.centerOn(p)
                            shot("4.00x-$name", 4f)
                        }
                    } else {
                        shot("0.90x", MapTestDriver.FAR_ZOOM)
                        d.zoomTo(1f)
                        val fit = shot("1.00x", 1f)
                        checkScMarkersVisible(fit, model, d.viewState(), shownGame(app), "$prefix-1.00x-sc-markers.txt")
                        d.zoomTo(1.65f)
                        d.centerOn(central)
                        shot("1.65x", 1.65f)
                        d.zoomTo(2f)
                        d.centerOn(central)
                        shot("2.00x", 2f)
                        d.zoomTo(4f)
                        val areas = listOf(
                            "balkans" to (model.unitAnchor("ser") ?: central),
                            "denmark" to (model.unitAnchor("den") ?: central),
                            "aegean" to (model.unitAnchor("aeg") ?: central),
                            "gibraltar" to (model.sharedBorderMidpoint("mid", "wes") ?: central),
                        )
                        for ((name, p) in areas) {
                            d.centerOn(p)
                            shot("4.00x-$name", 4f)
                        }
                    }
                    TestOutput.write("$prefix-zoom.txt", report.toString())
                } finally {
                    scenario.backToHome()
                }
            }
        } } finally {
            app.settings.setReliefNear(reliefBefore)
        }
    }

    /**
     * Looks at every supply centre in the screenshot [shot] ([centreSeen]): an empty centre's dot
     * at its SC anchor, or the badge on the token of the unit on the centre, so no token or
     * label covers a centre. A centre under a fixed HUD part (orders handle, Ready, pills) is
     * tinted by the glass: it is logged as under the HUD and not judged.
     */
    private fun checkScMarkersVisible(shot: Bitmap, model: MapModel, v: MapViewState, game: StateDto, log: String) {
        val node = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode()
        val origin = node.positionOnScreen
        val rootOrigin = node.boundsInRoot.topLeft
        val d = MapTestDriver(rule)
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        val grow = v.zoom.pow(PieceSizes.GROWTH)
        val markPx = PieceSizes.MARK_DP * density * grow
        val tokenPx = PieceSizes.TOKEN_DP * density * grow
        val lines = StringBuilder("map origin=$origin density=$density\n")
        val hidden = mutableListOf<String>()
        val underHud = mutableListOf<String>()
        var badges = 0
        for (id in model.scAnchors().keys.sorted()) {
            val seen = shot.centreSeen(model, id, game.units, game.supplyCenters, { origin + v.mapToView(it.x, it.y) }, markPx, tokenPx)
            if (d.coveredByHudOnly(rootOrigin + (seen.at - origin))) {
                underHud += id
                lines.append("$id under the HUD, not judged\n")
                continue
            }
            if (seen.badge) badges++
            val verdict = if (seen.visible) "VISIBLE" else "HIDDEN"
            lines.append("$id at (${seen.at.x.roundToInt()}, ${seen.at.y.roundToInt()}) ${seen.detail} $verdict\n")
            if (!seen.visible) hidden += id
        }
        val total = model.scAnchors().size
        lines.append("visible ${total - underHud.size - hidden.size}/${total - underHud.size} ($badges badges), under the HUD ${underHud.size}: $underHud\n")
        TestOutput.write(log, lines.toString())
        assertTrue("SC markers hidden at 1x: $hidden", hidden.isEmpty())
    }
    /** The table strips (view pixels) left, top, right and bottom of the map in the view now, as a report line. */
    private fun strips(d: MapTestDriver, model: MapModel): String {
        val v = d.viewState()
        val (w, h) = d.viewportSize()
        val s = v.fitScale * v.zoom
        val margin = MapViewport.TABLE_MARGIN_SHARE * minOf(model.width, model.height) * s
        return "  strips left=%.1f top=%.1f right=%.1f bottom=%.1f margin=%.1f\n".format(
            v.offsetX, v.offsetY, w - (v.offsetX + model.width * s), h - (v.offsetY + model.height * s), margin,
        )
    }

    /** Asserts that the whole map is centred in the map area within 2 px on both axes, and reports the strips. */
    private fun checkCentred(name: String, d: MapTestDriver, model: MapModel, report: StringBuilder) {
        val v = d.viewState()
        val (w, h) = d.viewportSize()
        val s = v.fitScale * v.zoom
        val left = v.offsetX
        val top = v.offsetY
        val right = w - (v.offsetX + model.width * s)
        val bottom = h - (v.offsetY + model.height * s)
        report.append("$name centred: " + strips(d, model).trim() + "\n")
        assertTrue("$name: map not centred across: left $left, right $right", kotlin.math.abs(left - right) <= 2f)
        assertTrue("$name: map not centred down: top $top, bottom $bottom", kotlin.math.abs(top - bottom) <= 2f)
        assertTrue("$name: no frame around the map: ($left, $top, $right, $bottom)", minOf(left, top, right, bottom) > 0f)
    }

    private fun midpoint(model: MapModel, a: String, b: String): Offset {
        val pa = model.unitAnchor(a)
        val pb = model.unitAnchor(b)
        return if (pa != null && pb != null) (pa + pb) / 2f else Offset(model.width / 2f, model.height / 2f)
    }

    /** The coast areas of the `coastOnly` run: Denmark, the Aegean (with Constantinople), Gibraltar. */
    private fun coastAreas(model: MapModel, central: Offset) = listOf(
        "denmark" to (model.unitAnchor("den") ?: central),
        "aegean" to (model.unitAnchor("aeg") ?: central),
        "gibraltar" to (model.sharedBorderMidpoint("mid", "wes") ?: central),
    )

    /**
     * The coastal area of the review run: Denmark on the classical map, else the coastal province
     * whose unit anchor is nearest the middle of all coastal anchors (a coast in the busy part of
     * the map). Null when the map has no coastal province.
     */
    private fun reviewCoast(model: MapModel): Pair<String, Offset>? {
        if (model.mapId == "classical") return "denmark" to model.unitAnchor("den")!!
        val coasts = model.json.provinces.filter { it.kind == "coastal" }.mapNotNull { p -> model.unitAnchor(p.id)?.let { p.id to it } }
        if (coasts.isEmpty()) return null
        val mid = coasts.fold(Offset.Zero) { s, (_, a) -> s + a } / coasts.size.toFloat()
        return coasts.minBy { (_, a) -> (a - mid).getDistance() }
    }

    /**
     * The crowded label areas of the review run (short labels, architecture §5.2): the US Northeast
     * on civilwar, Gibraltar on atlanticcolonies, Benelux and the Rhine on wwii. Empty elsewhere.
     */
    private fun labelAreas(model: MapModel): List<Pair<String, Offset>> {
        val areas = when (model.mapId) {
            "civilwar" -> listOf("us-northeast" to listOf("nje", "nys"))
            "atlanticcolonies" -> listOf("gibraltar" to listOf("gib", "sgi"))
            "wwii" -> listOf("benelux-rhine" to listOf("bel", "rhe"))
            else -> emptyList()
        }
        return areas.mapNotNull { (name, ids) ->
            val (a, b) = ids
            if (model.unitAnchor(a) != null && model.unitAnchor(b) != null) name to midpoint(model, a, b) else null
        }
    }

    /** The unit anchor with the most other unit anchors within a tenth of the map width: the densest names. */
    private fun busiest(model: MapModel): Offset {
        val anchors = model.json.provinces.mapNotNull { model.unitAnchor(it.id) }
        val r = model.width / 10f
        return anchors.maxBy { a -> anchors.count { (it - a).getDistance() < r } }
    }

    /** Map origin and size on screen, for measuring coastline offsets from the screenshots. */
    private fun writeGeometry(name: String) {
        val node = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode()
        val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
        TestOutput.write(name, "map origin=${node.positionOnScreen} size=${node.size.width}x${node.size.height} density=$density\n")
    }

    /** The game the app shows now (the core state). */
    private fun shownGame(app: GreatPowersApplication): StateDto = (app.game.state.value as GameUiState.Ready).game

    /** The `control` map of the game the app shows now (the core state), or null before it is Ready. */
    private fun loadedControl(app: GreatPowersApplication): Map<String, String>? =
        (app.game.state.value as? GameUiState.Ready)?.game?.control

    /**
     * The start save of [config] with supply centre [sc] owned by [nation]. The save is the core's
     * own (`supplyCenters` is the input of the owner fill); only that map is edited, then the core
     * loads it. The temporary game is deleted again.
     */
    private fun startSaveOwning(app: GreatPowersApplication, config: NewGameConfig, sc: String, nation: String): String =
        runBlocking {
            val game = app.repository.newGame(config)
            try {
                val save = JSONObject(app.repository.save(game.gameId))
                save.getJSONObject("supplyCenters").put(sc, nation)
                save.toString()
            } finally {
                app.repository.deleteGame(game.gameId)
            }
        }
}
