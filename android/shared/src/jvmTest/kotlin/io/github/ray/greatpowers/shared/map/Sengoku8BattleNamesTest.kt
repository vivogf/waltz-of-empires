package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import io.github.ray.greatpowers.shared.model.ScChangeDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.ui.ResultMark
import java.awt.BasicStroke
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Sengoku8BattleNamesTest {
    @Test
    fun aSuggestedSiteMustFitItsOwnLandAndAvoidNewObstacles() {
        val middle = Offset(60f, 60f)
        val land = listOf(intArrayOf(20,20, 100,20, 100,100, 20,100))
        val request = LabelRequest(
            "test", middle, land, 2f, false, emptyList(), centre = middle, interiorOutline = land,
            labelSites = listOf(MapLabelJson(12f, 60f), MapLabelJson(40f, 60f), MapLabelJson(75f, 60f)),
        )
        val name = LabelPlacement("test", middle, 0f, 10f, NamePlace.Centre, request = request)
        val free = ProvinceLabelLayout.interiorGap(name, 120f, 120f) { !it.box.touchesDisc(Offset(40f, 60f), 4f) }
        assertEquals(Offset(75f, 60f), free?.center)
        val fallback = ProvinceLabelLayout.interiorGap(name, 120f, 120f) { it.box.cx in 57f..63f }
        assertTrue(fallback != null && fallback.center.x in 57f..63f)
    }

    @Test
    fun kansaiBattleKeepsYamashAndKawachiClearAtFullSize() {
        val model = ShippedMap.modelOf("sengoku8")
        val phone = TestScreen.PHONE
        val fit = MapViewport.fitScale(model.width, model.height, phone.size.width, phone.size.height)
        checkKansai(model, fit, phone.density.density, 1f)
        // Galaxy S21 Ultra in portrait and a narrow phone with larger UI type.
        checkKansai(model, 1080f / model.width, 2.8125f, 1.15f)
        checkKansai(model, 1080f / model.width, 3f, 1.3f)
    }

    @Test
    fun kansaiDraftKeepsAllNamesHorizontalAtTheOpeningSize() {
        val model = ShippedMap.modelOf("sengoku8")
        val layer = kansaiResults(model)
        val draft = DraftOrderPlan(
            model, layer.marks.filter { it.own }.map { it.order },
            units = layer.units, human = "Asakura",
        )
        val nodes = layer.units.map { it.province }
        val pieces = boardPieces(model, nodes, emptyList())
        for ((fitDp, fontScale) in listOf(NameInk.fitDp(model) to 1f, 384f / model.width to 1.15f, 360f / model.width to 1.3f)) {
            val requests = NameInk.requests(model, NameInk.en)
            val placed = ProvinceLabelLayout.place(
                requests, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fitDp, fontScale,
            )
            val before = ProvinceLabelLayout.atRest(placed, pieces, model.width.toFloat(), model.height.toFloat(), fitDp)
            val result = draft.placeNames(before, pieces, fitDp, 1f)
            assertEquals(81, result.placements.size)
            assertEquals(before.map { it.id }, result.placements.map { it.id })
            for ((original, name) in before.zip(result.placements)) {
                val label = "draft fit=$fitDp ${name.id}"
                assertTrue(name.angleDeg == 0f, "$label must read horizontally")
                assertEquals(original.size, name.size, "$label changed size")
                assertEquals(0, name.form, "$label uses a shorter form")
                assertTrue(name.place != NamePlace.Covered, "$label is covered")
                assertEquals(name.id, model.provinceAt(result.battlePins[name.id] ?: name.center), "$label wrong province")
            }
        }
    }

    private fun checkKansai(model: MapModel, fit: Float, density: Float, fontScale: Float) {
        val fitDp = fit / density
        val layer = kansaiResults(model)
        val nodes = layer.units.map { it.province }
        val pieces = boardPieces(model, nodes, emptyList())

        for ((language, resources) in listOf("en" to NameInk.en, "ru" to NameInk.ru)) {
            val requests = NameInk.requests(model, resources)
            val placed = ProvinceLabelLayout.place(
                requests, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(),
                fitDp, fontScale,
            )
            val layout = BoardInk.Layout(model, language, requests, placed, fitDp = fitDp)
            val before = ProvinceLabelLayout.atRest(
                placed, pieces, model.width.toFloat(), model.height.toFloat(), fitDp,
            )
            val result = resultNamePlacements(model, before, pieces, layer, fit, density, "Asakura")
            val after = result.placements
            assertEquals(before.map { it.id }, after.map { it.id }, "sprite order")
            assertTrue(after.map { it.id }.containsAll(result.battlePins.keys))
            val zooms = listOf(3.4f, 4f, 5.6f, 5.99f, 6f, 6.1f, 7.49f, 7.5f, 7.51f, 8f)
            val steps = planZooms(3.4f, 8f)
            val samples = (zooms + steps + steps.map { planZoom(it) + 0.0001f })
                .filter { it in 3.4f..8f }.distinct().sorted()
            val original = before.associateBy { it.id }
            val nominal = placed.associateBy { it.id }
            for (zoom in samples + samples.asReversed()) {
                val scale = ProvinceLabelLayout.labelScale(zoom)
                val marks = battleInk(model, layer, fit, density, zoom)
                val markers = pieceInk(model, nodes, fitDp, zoom)
                val drawnNames = after.map { it.copy(size = it.size * scale) }
                val collisions = BoardInk.Rest(layout, nodes, emptyList(), drawnNames).touching(zoom)
                assertTrue(collisions.isEmpty(), "$language fit=$fitDp ${zoom}× behind a piece: $collisions")
                val shapes = drawnNames.map { drawn ->
                    nameInk(layout, drawn, result.battlePins[drawn.id])
                }
                val bounds = shapes.map { it.bounds2D }
                for ((i, drawn) in drawnNames.withIndex()) {
                    val id = drawn.id
                    val name = after[i]
                    val anchor = result.battlePins[id]
                    val label = "$language fit=$fitDp ${zoom}× $id"
                    assertEquals(id, model.provinceAt(anchor ?: name.center), "$label wrong province")
                    assertEquals(0, name.form, "$label uses a shorter form")
                    assertTrue(name.angleDeg == 0f, "$label must read horizontally: ${name.angleDeg}°")
                    assertTrue(name.place != NamePlace.Covered, "$label is covered")
                    assertEquals(original.getValue(id).size, name.size, "$label changed size")
                    val normal = nominal.getValue(id).floor
                    assertEquals(normal * minOf(zoom, 5.6f), zoom * drawn.size, 0.001f, "$label screen type size")
                    if (anchor == null) {
                        val r = checkNotNull(name.request)
                        val share = ProvinceLabelLayout.bodyShareIn(r, r.widthEm, name.center, drawn.size, name.angleDeg)
                        val inside = if (id == "yas" || id == "kaw") share > 0.995f else share >= 0.9f
                        assertTrue(inside, "$label only $share of the letter body inside its province")
                    }
                    val shape = shapes[i]
                    for (j in i + 1 until shapes.size) {
                        if (!bounds[i].intersects(bounds[j])) continue
                        assertTrue(!overlaps(shape, shapes[j]), "$label touches ${drawnNames[j].id}")
                    }
                    assertTrue(!overlaps(shape, marks), "$label overlaps a battle mark at ${name.center}")
                    if (anchor != null) {
                        assertTrue(!overlaps(shape, markers), "$label pin or name touches a piece or marker")
                    }
                }
            }
        }
    }

    private fun nameInk(layout: BoardInk.Layout, name: LabelPlacement, pin: Offset?): Area {
        val ink = layout.ink(name)
        val x = Offset(ink.ux, ink.uy) * ink.hw
        val y = Offset(-ink.uy, ink.ux) * ink.hh
        val shape = Area(path(listOf(ink.c - x - y, ink.c + x - y, ink.c + x + y, ink.c - x + y), close = true))
        if (pin != null) {
            val stem = path(listOf(pin, name.center), close = false)
            shape.add(Area(BasicStroke(name.size * 0.18f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
                .createStrokedShape(stem)))
            shape.add(Area(disc(pin, name.size * 0.2f)))
            val hw = (checkNotNull(name.request).widthEm / 2f + 0.29f) * name.size
            val hh = 0.60f * name.size
            shape.add(Area(Rectangle2D.Float(name.center.x - hw, name.center.y - hh, hw * 2, hh * 2)))
        }
        return shape
    }

    private fun overlaps(a: Area, b: Area): Boolean {
        if (!a.bounds2D.intersects(b.bounds2D)) return false
        val intersection = Area(a)
        intersection.intersect(b)
        return !intersection.isEmpty
    }

    private fun pieceInk(model: MapModel, nodes: List<String>, fitDp: Float, zoom: Float): Area {
        val token = PieceSizes.TOKEN_DP * PieceSizes.screenScale(zoom) / (fitDp * zoom)
        val mark = PieceSizes.MARK_DP * PieceSizes.screenScale(zoom) / (fitDp * zoom)
        val centres = model.json.anchors.sc
        val held = nodes.mapTo(HashSet()) { it.substringBefore('/') }
        val shape = Area()
        for (node in nodes) {
            val at = checkNotNull(model.unitAnchor(node))
            shape.add(Area(Rectangle2D.Float(at.x - token / 2, at.y - token / 2, token, token)))
            val powerMark = at + Offset(PieceSizes.POWER_MARK_AT * token, -PieceSizes.POWER_MARK_AT * token)
            shape.add(Area(disc(powerMark, PieceSizes.POWER_MARK_RADIUS * 1.08f * token)))
            if (node.substringBefore('/') in centres) {
                shape.add(Area(disc(scBadgeCentre(at, token), scBadgeRadius(mark, own = true))))
            }
        }
        for ((id, at) in centres) {
            if (id !in held) shape.add(Area(disc(Offset(at[0], at[1]), mark * PieceSizes.MARK_OWN)))
        }
        return shape
    }

    private fun disc(at: Offset, radius: Float) =
        Ellipse2D.Float(at.x - radius, at.y - radius, 2f * radius, 2f * radius)

    // Same orders and final board as the Kansai AtlasShots fixture.
    private fun kansaiResults(model: MapModel): ResultsLayer {
        fun army(province: String, power: String) = UnitDto(province, power, "Army")
        fun fleet(province: String, power: String) = UnitDto(province, power, "Fleet")
        val neutrals = listOf("biz", "bug", "hiz", "izm", "min", "mus", "yas")
        val units = neutrals.map { army(it, "Neutral") } + listOf(
            fleet("ecg", "Uesugi"), army("koz", "Uesugi"),
            fleet("ecz", "Asakura"), army("omi", "Asakura"),
            fleet("iyo", "Chosokabe"), fleet("toa", "Chosokabe"),
            fleet("izu", "Hojo"), army("saa", "Hojo"),
            army("iwm", "Mori"), fleet("nag", "Mori"),
            fleet("mik", "Oda"), army("owa", "Oda"),
            fleet("osu", "Shimazu"), army("sat", "Shimazu"),
            army("kai", "Takeda"), army("sos", "Takeda"),
            army("ise", "Oda"), army("kaw", "Asakura"), army("shi", "Oda"), army("awa", "Chosokabe"),
        )
        val centres = buildMap {
            for ((power, config) in model.json.powers) for (home in config.home) put(home, power)
            for (id in neutrals) put(id, "Neutral")
        }
        return ResultsLayer(
            units, emptyList(), centres,
            listOf(
                ResultMark(listOf("omi", "Move", "yas"), "Asakura", "success", own = true),
                ResultMark(listOf("owa", "Support", "omi", "yas"), "Asakura", "success", own = true),
                ResultMark(listOf("kaw", "Support", "yas", "yas"), "Asakura", "supportCut", own = true),
                ResultMark(listOf("mik", "Move", "shi"), "Oda", "bounce", own = false),
                ResultMark(listOf("awa", "Move", "kii"), "Chosokabe", "success", own = false),
                ResultMark(listOf("ise", "Support", "mik", "shi"), "Oda", "success", own = false),
            ),
            listOf(ScChangeDto("yas", "Neutral", "Asakura")),
        )
    }

    // Read the plans used for rendering and intersect independent Java2D shapes with real glyph bounds.
    private fun battleInk(model: MapModel, layer: ResultsLayer, fit: Float, density: Float, zoom: Float): Area {
        val plan = planZoom(zoom)
        val tokenPx = PieceSizes.TOKEN_DP * density
        val widthPx = RESULT_LINE_WIDTH.value * density
        val width = widthPx / (fit * plan)
        val edge = width * EDGE_SHARE
        val ink = Area()
        fun stroke(points: List<Offset>, thickness: Float, dash: FloatArray? = null, close: Boolean = false) {
            if (points.size < 2) return
            val paint = BasicStroke(thickness, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 10f, dash, 0f)
            ink.add(Area(paint.createStrokedShape(path(points, close))))
        }

        for (shape in plannedResults(model, layer, fit, zoom, tokenPx, widthPx, "Asakura")) {
            val line = resultLineWidth(width, layer.marks[shape.index].own)
            val dash = when (shape.kind) {
                ResultKind.SupportMove, ResultKind.SupportHold -> floatArrayOf(line * SUPPORT_DASH_SHARE, line * SUPPORT_GAP_SHARE)
                else -> null
            }
            stroke(shape.points.map { it / fit }, line + 2f * edge, dash)
            shape.head?.let { head ->
                val corners = headTriangle(head).map { it / fit }
                if (head.open) {
                    stroke(listOf(corners[1], corners[0], corners[2]), width + 2f * edge)
                } else {
                    ink.add(Area(path(corners, close = true)))
                    stroke(corners, 2f * edge, close = true)
                }
            }
            shape.join?.let { ink.add(Area(disc(it / fit, line * 1.1f + edge))) }
            shape.held?.let {
                val at = it / fit
                val radius = tokenContentPx(tokenPx, plan) * HOLD_RING_RADIUS / fit
                val ring = Area(disc(at, radius + line * 0.39f + edge))
                ring.subtract(Area(disc(at, radius - line * 0.39f - edge)))
                ink.add(ring)
            }
            shape.cross?.let {
                val at = it / fit
                val arm = width * CROSS_ARM * shape.crossSize
                val thickness = (width * (CROSS_STROKE + 1f) + 2f * edge) * shape.crossSize
                for (diagonal in listOf(Offset(arm, arm), Offset(arm, -arm))) {
                    stroke(listOf(at - diagonal, at + diagonal), thickness)
                }
                shape.holdCutRim?.let { rim -> stroke(listOf(rim / fit, at), width * 0.35f) }
            }
        }
        // The badge follows the actual zoom, unlike the arrows snapped to planning steps.
        val unit = tokenContentPx(tokenPx, zoom) / fit
        val dot = tokenContentPx(SC_RADIUS.value * density, zoom) / fit
        val w = widthPx / (fit * zoom)
        for (ring in changeRings(model, layer, "Asakura")) {
            val at = if (ring.onBadge) scBadgeCentre(ring.at, unit) else ring.at
            val radius = if (ring.onBadge) changeRingRadius(scBadgeRadius(dot, ring.own), w) else unit * CHANGE_RING
            ink.add(Area(disc(at, changeRingOuter(radius, w) + density / (fit * zoom))))
        }
        return ink
    }

    private fun path(points: List<Offset>, close: Boolean) = Path2D.Float().apply {
        moveTo(points.first().x.toDouble(), points.first().y.toDouble())
        for (point in points.drop(1)) lineTo(point.x.toDouble(), point.y.toDouble())
        if (close) closePath()
    }
}
