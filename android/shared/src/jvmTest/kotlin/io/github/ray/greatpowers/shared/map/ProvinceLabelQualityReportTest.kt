package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.font.TextAttribute
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test

/**
 * A report, not a gate: how well the province names read on every shipped map, on the owner's
 * phone (the OPPO A17's 806 × 360 dp map area, [NameInk.fitDp]), in English at font scale 1.
 * Per map: names; names with no free place; names moved far from their visual centre (more than
 * [FAR_EM] of their own size); names that step aside on a board with a unit in every province and
 * keep under 60 % of their ink inside; names steeper than 30°; the share of each name's real ink
 * inside its own province (median, 10th percentile); the largest size over the smallest; short
 * forms drawn; the layout's time.
 *
 * Writes build/reports/province-labels-quality.txt. With the environment variable LABEL_SHOTS set
 * to a folder it also draws each map with its names to `<folder>/<map>.png` (plain Java2D: the
 * province outlines, the supply-centre marks, the unit anchors as token circles, the names in EB
 * Garamond with the paper halo where the layout puts them).
 */
class ProvinceLabelQualityReportTest {
    @Test
    fun report() {
        val out = StringBuilder("map: names; no room; moved far; aside <60%; steep >30deg; ink inside median / p10; size max/min; short; layout ms\n")
        val shots = System.getenv("LABEL_SHOTS")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }
        for (mapId in NameInk.maps) {
            val model = NameInk.model(mapId)
            val fitDp = NameInk.fitDp(model)
            val w = model.width.toFloat()
            val h = model.height.toFloat()
            val names = shippedNames(model)
            val reqs = names.requests
            val req = reqs.associateBy { it.id }
            val obstacles = provinceLabelObstacles(model)
            ProvinceLabelLayout.place(reqs, obstacles, w, h, fitDp)
            val times = (0 until 3).map {
                val t0 = System.nanoTime()
                ProvinceLabelLayout.place(reqs, obstacles, w, h, fitDp)
                (System.nanoTime() - t0) / 1e6
            }.sorted()
            val placed = ProvinceLabelLayout.place(reqs, obstacles, w, h, fitDp)
            val byId = model.json.provinces.associateBy { it.id }
            val texts = placed.associate { it.id to NameInk.text(mapId, byId.getValue(it.id), NameInk.en, it) }
            val rings = model.geometry.provinceRings
            fun share(p: LabelPlacement): Float {
                val r = req.getValue(p.id)
                val t = texts.getValue(p.id)
                return inkShare(rings[p.id].orEmpty(), NameInk.box(NameInk.inkEm(t, r.sea, r.widthOf(p.form), mapId), p.size, p.center, p.angleDeg))
            }
            val shares = placed.map { share(it) }.sorted()
            val far = placed.count { p -> req.getValue(p.id).centre?.let { c -> hypot(p.center.x - c.x, p.center.y - c.y) > FAR_EM * p.size } ?: false }
            // A unit on every province's main anchor: the names its pieces cover step aside.
            val unitAt = model.json.provinces.mapNotNull { p -> model.unitAnchor(p.id)?.let { p.id to it } }.toMap()
            val board = boardPieces(model, unitAt.keys.toList(), emptyList())
            val rest = ProvinceLabelLayout.atRest(placed, board, w, h, fitDp)
            val aside = rest.zip(placed).count { (q, p) -> q.center != p.center && share(q) < 0.6f }
            val sizes = placed.map { it.size }
            out.append(
                "$mapId: ${placed.size}; ${placed.count { it.place == NamePlace.NoRoom }}; $far; $aside; ${placed.count { abs(it.angleDeg) > 30f }}; " +
                    "${pct(shares[shares.size / 2])} / ${pct(shares[shares.size / 10])}; ${"%.2f".format(sizes.max() / sizes.min())}; " +
                    "${names.shortCount + placed.count { it.form > 0 }}; ${"%.0f".format(times[1])}\n",
            )
            shots?.let { draw(model, placed, texts, req, File(it, "$mapId.png")) }
        }
        File("build/reports").mkdirs()
        File("build/reports/province-labels-quality.txt").writeText(out.toString())
        println(out)
    }

    /** The name requests the app makes on [model] in English ([layoutProvinceNames]); [shortCount] the labels map.json flags short. */
    private class Names(val requests: List<LabelRequest>, val shortCount: Int)

    private fun shippedNames(model: MapModel) = Names(NameInk.requests(model, NameInk.en), model.json.provinces.count { it.label.short })

    private fun pct(x: Float) = "%.0f%%".format(x * 100)

    private fun path(rings: List<IntArray>): Path2D.Float {
        val path = Path2D.Float(Path2D.WIND_EVEN_ODD)
        for (ring in rings) {
            for (k in 0 until ring.size / 2) {
                if (k == 0) path.moveTo(ring[0].toFloat(), ring[1].toFloat()) else path.lineTo(ring[2 * k].toFloat(), ring[2 * k + 1].toFloat())
            }
            path.closePath()
        }
        return path
    }

    /** Share of the ink box [b] inside [rings], on a 40 × 10 grid of cell middles. */
    private fun inkShare(rings: List<IntArray>, b: ProvinceLabelLayout.Box): Float {
        val shape = path(rings)
        var inside = 0
        for (i in 0 until 40) for (j in 0 until 10) {
            val u = -b.hw + 2f * b.hw * (i + 0.5f) / 40
            val v = -b.hh + 2f * b.hh * (j + 0.5f) / 10
            if (shape.contains((b.c.x + u * b.ux - v * b.uy).toDouble(), (b.c.y + u * b.uy + v * b.ux).toDouble())) inside++
        }
        return inside / 400f
    }

    private val garamond by lazy { Font.createFont(Font.TRUETYPE_FONT, File("src/commonMain/composeResources/font/ebgaramond_regular.ttf")) }

    private fun draw(model: MapModel, placed: List<LabelPlacement>, texts: Map<String, String>, req: Map<String, LabelRequest>, file: File) {
        val img = BufferedImage(model.width, model.height, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
        g.color = Color(200, 214, 220)
        g.fillRect(0, 0, model.width, model.height)
        val fitDp = NameInk.fitDp(model)
        for (p in model.json.provinces) {
            val shape = path(model.geometry.provinceRings[p.id].orEmpty())
            g.color = if (p.kind == "sea") Color(196, 214, 222) else Color(236, 226, 200)
            g.fill(shape)
        }
        g.color = Color(110, 90, 70)
        g.stroke = BasicStroke(2f)
        for (p in model.json.provinces) g.draw(path(model.geometry.provinceRings[p.id].orEmpty()))
        // Unit anchors as token circles at the zoom the names are kept clear at; supply centres as dots.
        val token = ProvinceLabelLayout.tokenMap(ProvinceLabelLayout.CLEAR_ZOOM, fitDp)
        g.color = Color(120, 120, 160, 90)
        for ((_, v) in model.json.anchors.unit) g.fillOval((v[0] - token / 2).toInt(), (v[1] - token / 2).toInt(), token.toInt(), token.toInt())
        g.color = Color(60, 60, 60)
        for ((_, v) in model.json.anchors.sc) g.fillOval((v[0] - 6).toInt(), (v[1] - 6).toInt(), 12, 12)
        for (p in placed) {
            val r = req.getValue(p.id)
            val t = texts.getValue(p.id)
            val font = garamond.deriveFont(mapOf(TextAttribute.SIZE to p.size, TextAttribute.TRACKING to provinceLetterSpacingEm(r.sea, model.mapId)))
            val gv = font.createGlyphVector(g.fontRenderContext, t)
            val adv = r.widthOf(p.form) * p.size
            val outline = gv.getOutline(-adv / 2f, CAP_EM * p.size / 2f)
            val at = java.awt.geom.AffineTransform()
            at.translate(p.center.x.toDouble(), p.center.y.toDouble())
            at.rotate(Math.toRadians(p.angleDeg.toDouble()))
            val shape = at.createTransformedShape(outline)
            g.color = Color(244, 236, 214)
            g.stroke = BasicStroke(HALO_EM * p.size, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            g.draw(shape)
            g.color = when (p.place) {
                NamePlace.NoRoom, NamePlace.NoRoomAside -> Color(170, 30, 30)
                NamePlace.Moved, NamePlace.Seated, NamePlace.Covered -> Color(30, 60, 150)
                NamePlace.Centre -> if (r.sea) Color(40, 70, 90) else Color(50, 40, 30)
            }
            g.fill(shape)
        }
        g.dispose()
        ImageIO.write(img, "png", file)
    }

    private companion object {
        /** A name more than this many of its own sizes from its visual centre counts as moved far. */
        const val FAR_EM = 2f
    }
}
