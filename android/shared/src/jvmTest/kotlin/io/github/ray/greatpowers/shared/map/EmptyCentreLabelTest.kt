package io.github.ray.greatpowers.shared.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.ray.greatpowers.shared.testing.TestScreen
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The names baked by the map view leave its empty supply centres clear at 4×. */
class EmptyCentreLabelTest {
    @Test
    fun emptyCentresStayClearOfText() {
        val screen = TestScreen.SHORT
        val pixelsPerDp = screen.density.density
        val fontDir = File("src/commonMain/composeResources/font")
        val fonts = FontFamily(
            Font("ebgaramond-regular", File(fontDir, "ebgaramond_regular.ttf").readBytes(), FontWeight.Normal),
            Font("ebgaramond-semibold", File(fontDir, "ebgaramond_semibold.ttf").readBytes(), FontWeight.SemiBold),
        )
        val resolver = createFontFamilyResolver()
        val zoom = 4f
        val radius = PieceSizes.MARK_DP * pixelsPerDp * zoom.pow(PieceSizes.GROWTH) * PieceSizes.MARK_OWN
        val collisions = mutableListOf<String>()
        assertEquals(13, NameInk.maps.size)
        for (id in NameInk.maps) {
            val model = NameInk.model(id)
            val fit = MapViewport.fitScale(model.width, model.height, screen.size.width, screen.size.height)
            val dots = model.scAnchors().mapValues { (_, at) -> at * (fit * zoom) }
            for ((language, strings) in listOf("en" to NameInk.en, "ru" to NameInk.ru)) {
                val provinces = model.json.provinces
                val labels = MapLabelTexts(
                    provinces.associate { it.id to (strings[provinceNameKey(id, it.id)] ?: it.name) },
                    emptyMap(),
                    provinces.mapNotNull { p -> strings[provinceShortKey(id, p.id)]?.let { p.id to it } }.toMap(),
                )
                for (fontScale in listOf(1f, 1.3f, 2f)) {
                    val density = Density(pixelsPerDp, fontScale)
                    val measurer = { TextMeasurer(resolver, density, LayoutDirection.Ltr, cacheSize = 0) }
                    val names = bakeMapNames(planMapNames(model, labels, fonts, measurer, fit, density, MAX_NAME_SPRITE_BYTES))
                    try {
                        val placements = ProvinceLabelLayout.atRest(names.placements, boardPieces(model, emptyList(), emptyList()),
                            model.width.toFloat(), model.height.toFloat(), fit / pixelsPerDp)
                        assertEquals(provinces.size, placements.size, "$id $language $fontScale")
                        val closest = names.levels.last()
                        val pages = closest.pages.map { it.toAwtImage() }
                        for ((i, p) in placements.withIndex()) {
                            val sprite = assertNotNull(closest.sprites.getOrNull(names.spriteOf(i, p.form)), "$id ${p.id} has no name sprite")
                            val scale = zoom / names.rasterZooms.last() * p.size / names.bakedSize(i, p.form) * sprite.scale
                            val sea = p.request?.sea == true
                            val paper = if (model.painted) 18f else MapPaper.green * 255f
                            val ink = if (model.painted) (if (sea) 248f else 241f) else (if (sea) MapSeaInk.green else MapInk.green) * 255f
                            val stamp = NameInkStamp(pages[sprite.page], sprite, p.center * (fit * zoom), scale, p.angleDeg, paper, ink)
                            dots.forEach { (centre, at) ->
                                if (stamp.covers(at, radius)) collisions += "$id $language $fontScale $centre ← ${p.id}"
                            }
                        }
                    } finally {
                        names.release()
                    }
                }
            }
        }
        assertTrue(collisions.isEmpty(), collisions.joinToString("\n", limit = 30))
    }

    private class NameInkStamp(
        val image: BufferedImage, val sprite: LabelSprite, val at: Offset, val scale: Float,
        angle: Float, val paper: Float, val ink: Float,
    ) {
        private val c = cos(angle * (PI / 180).toFloat())
        private val s = sin(angle * (PI / 180).toFloat())
        private val halfDiagonal = scale * hypot(
            maxOf(sprite.pivot.x, sprite.size.width - sprite.pivot.x),
            maxOf(sprite.pivot.y, sprite.size.height - sprite.pivot.y),
        )

        private fun pixel(x: Int, y: Int): Float {
            if (x !in 0 until sprite.size.width || y !in 0 until sprite.size.height) return 0f
            val rgb = image.getRGB(sprite.src.x + x, sprite.src.y + y)
            val alpha = (rgb ushr 24) / 255f
            val green = (rgb ushr 8) and 255
            return alpha * ((paper - green) / (paper - ink)).coerceIn(0f, 1f)
        }

        /** Bilinear letter coverage at a screen pixel, without the paper halo. */
        private fun coverage(point: Offset): Float {
            val d = point - at
            val x = (d.x * c + d.y * s) / scale + sprite.pivot.x - .5f
            val y = (-d.x * s + d.y * c) / scale + sprite.pivot.y - .5f
            val i = floor(x).toInt()
            val j = floor(y).toInt()
            val u = x - i
            val v = y - j
            return (1f - v) * ((1f - u) * pixel(i, j) + u * pixel(i + 1, j)) +
                v * ((1f - u) * pixel(i, j + 1) + u * pixel(i + 1, j + 1))
        }

        fun covers(dot: Offset, radius: Float): Boolean {
            if ((dot - at).getDistance() > halfDiagonal + radius) return false
            var hits = 0
            for (y in floor(dot.y - radius).toInt() until ceil(dot.y + radius).toInt()) {
                for (x in floor(dot.x - radius).toInt() until ceil(dot.x + radius).toInt()) {
                    val point = Offset(x + .5f, y + .5f)
                    if ((point - dot).getDistanceSquared() > radius * radius || coverage(point) < .5f) continue
                    hits++
                    if (hits == 2) return true
                }
            }
            return false
        }
    }
}
