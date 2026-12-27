package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Colour-blind mode (VAL-A11Y-006/007/008) and map semantics for TalkBack (VAL-A11Y-009/010).
 */
@OptIn(ExperimentalTestApi::class)
class AccessibilityMapTest {
    private val blankTiles: suspend (TileKey) -> ImageBitmap = { ImageBitmap(512, 512) }

    @Test
    fun everyShippedMapHasOneDistinctDrawablePatternPerPower() {
        val dirs = File("src/commonMain/composeResources/files/maps").listFiles()!!.filter { File(it, "map.json").isFile }.sortedBy { it.name }
        assertEquals(fixtureVariants().map { it.modeOf ?: it.id }.distinct().sorted(), dirs.map { it.name })
        assertEquals(13, dirs.size)
        for (d in dirs) {
            val json = ShippedMap.decode(d.name)
            val pats = json.powers.values.map { it.pattern }
            assertTrue(pats.all { it in TERRITORY_PATTERNS }, "${d.name}: unknown pattern in $pats")
            assertEquals(pats.size, pats.toSet().size, "${d.name}: patterns repeat: $pats")
        }
    }

    private fun render(px: Int, draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit): IntArray {
        val img = ImageBitmap(px, px)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(img), Size(px.toFloat(), px.toFloat())) {
            drawRect(Color.White)
            draw()
        }
        val map = img.toPixelMap()
        return IntArray(px * px) { i ->
            val c = map[i % px, i / px]
            // Greyscale (luma): patterns must differ without colour.
            ((0.299f * c.red + 0.587f * c.green + 0.114f * c.blue) * 255f).toInt()
        }
    }

    private fun difference(a: IntArray, b: IntArray): Float = a.indices.count { abs(a[it] - b[it]) > 60 }.toFloat() / a.size

    @Test
    fun territoryPatternsDifferInGreyscale() {
        val images = TERRITORY_PATTERNS.associateWith { p -> render(96) { drawTerritoryPattern(p, Rect(0f, 0f, 96f, 96f), step = 12f, stroke = 1.5f, color = MapInk) } }
        for (p in TERRITORY_PATTERNS) assertTrue(images.getValue(p).count { it < 160 } > 96 * 96 / 30, "$p draws almost nothing")
        val list = images.entries.toList()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val d = difference(list[i].value, list[j].value)
            assertTrue(d > 0.04f, "${list[i].key} and ${list[j].key} look alike in greyscale: $d")
        }
    }

    @Test
    fun powerMarksDifferInGreyscale() {
        val images = TERRITORY_PATTERNS.associateWith { p -> render(48) { drawPowerMark(p, Offset(24f, 24f), 20f) } }
        val list = images.entries.toList()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val d = difference(list[i].value, list[j].value)
            assertTrue(d > 0.04f, "marks ${list[i].key} and ${list[j].key} look alike: $d")
        }
    }

    /** A fleet is a disc of its power's colour around the ship, not a bare ship (power colour must show). */
    @Test
    fun fleetTokenIsAFilledDisc() {
        val red = Color(0xFFC23B3B)
        val img = ImageBitmap(64, 64)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(img), Size(200f, 200f)) {
            drawRect(Color.White)
            drawUnitToken("Fleet", Offset(32f, 32f), 40f, red)
        }
        val px = img.toPixelMap()
        // Inside the disc, away from the ship: left of the hull and above the sails.
        for ((x, y) in listOf(16 to 32, 32 to 16, 44 to 26)) {
            val c = px[x, y]
            assertTrue(abs(c.red - red.red) < 0.05f && abs(c.green - red.green) < 0.05f, "($x, $y) is $c, not the fleet colour")
        }
    }

    private fun mapNodes(colorBlind: Boolean, locale: String = "en", check: androidx.compose.ui.test.ComposeUiTest.() -> Unit) = runAt(TestScreen.EMULATOR, locale) {
        setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 340.dp), tileLoader = blankTiles, colorBlind = colorBlind) }
        waitForIdle()
        check()
    }

    @Test
    fun colourBlindModePublishesPatternsAndUnitMarks() = mapNodes(true) {
        val patterns = onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapPatternsKey]
        assertEquals(ShippedMap.json.powers.mapValues { it.value.pattern }, patterns)
        val units = onAllNodes(SemanticsMatcher("unit") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("unit:") == true }).fetchSemanticsNodes()
        assertEquals(22, units.size)
        val byNation = HashMap<String, MutableSet<String>>()
        for (u in ShippedMap.start.units) {
            val mark = onNodeWithTag("unit:" + u.province.substringBefore('/')).fetchSemanticsNode().config[UnitMarkKey]
            byNation.getOrPut(u.nation) { HashSet() } += mark!!
        }
        assertEquals(7, byNation.size)
        assertTrue(byNation.values.all { it.size == 1 }, "one mark per power: $byNation")
        assertEquals(7, byNation.values.map { it.single() }.toSet().size, "marks repeat: $byNation")
        // Fleets at sea or on a coast carry the mark too.
        assertTrue(ShippedMap.start.units.any { it.type == "Fleet" })
    }

    @Test
    fun colourBlindOffHasNoPatternsOrMarks() = mapNodes(false) {
        assertEquals(emptyMap(), onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapPatternsKey])
        assertNull(onNodeWithTag("unit:lon").fetchSemanticsNode().config.getOrNull(UnitMarkKey))
    }

    /** The overlay draws the patterns: the map's pixels change inside owned provinces only when the mode is on. */
    @Test
    fun colourBlindModeChangesTheDrawnMap() {
        fun shot(colorBlind: Boolean): IntArray {
            var px = IntArray(0)
            runAt(TestScreen.EMULATOR) {
                setContent { MapView(ShippedMap.model, ShippedMap.start, Modifier.size(800.dp, 340.dp), tileLoader = blankTiles, colorBlind = colorBlind) }
                waitUntil(timeoutMillis = 10_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
                waitForIdle()
                val img = onNodeWithTag(MAP_TAG).captureToImage().toPixelMap()
                px = IntArray(img.width * img.height) { i -> img[i % img.width, i / img.width].let { ((0.299f * it.red + 0.587f * it.green + 0.114f * it.blue) * 255).toInt() } }
            }
            return px
        }
        val off = shot(false)
        val on = shot(true)
        assertEquals(off.size, on.size)
        val changed = off.indices.count { abs(off[it] - on[it]) > 30 }
        assertTrue(changed > off.size / 100, "patterns change only $changed of ${off.size} pixels")
    }

    private fun provinceAndUnitDescriptions(locale: String, army: String, fleet: String) = mapNodes(false, locale) {
        val nodes = onAllNodes(SemanticsMatcher("province") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("province:") == true }).fetchSemanticsNodes()
        assertEquals(75, nodes.size)
        val names = nodes.map { n ->
            val id = n.config[SemanticsProperties.TestTag].removePrefix("province:")
            val desc = n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString()
            assertTrue(desc.isNotBlank() && desc != id, "province:$id has description '$desc'")
            assertTrue(SemanticsActions.OnClick in n.config, "province:$id is not clickable")
            if (locale == "ru") assertTrue(desc.none { it in 'a'..'z' || it in 'A'..'Z' }, "province:$id not in Russian: $desc")
            desc
        }
        assertEquals(75, names.toSet().size, "province descriptions repeat")
        val provinceNames = nodes.associate { it.config[SemanticsProperties.TestTag].removePrefix("province:") to it.config[SemanticsProperties.ContentDescription].joinToString() }
        for (u in ShippedMap.start.units) {
            val base = u.province.substringBefore('/')
            val desc = onNodeWithTag("unit:$base").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString()
            val power = if (locale == "ru") RU_POWERS.getValue(u.nation) else u.nation
            assertTrue(power in desc, "unit:$base '$desc' does not name $power")
            assertTrue((if (u.type == "Fleet") fleet else army) in desc, "unit:$base '$desc' does not name the unit type")
            assertTrue(provinceNames.getValue(base) in desc, "unit:$base '$desc' does not name ${provinceNames.getValue(base)}")
        }
    }

    @Test fun provinceAndUnitDescriptionsEn() = provinceAndUnitDescriptions("en", "army", "fleet")
    @Test fun provinceAndUnitDescriptionsRu() = provinceAndUnitDescriptions("ru", "Армия", "Флот")

    private companion object {
        val RU_POWERS = mapOf(
            "Austria" to "Австрия", "England" to "Англия", "France" to "Франция", "Germany" to "Германия",
            "Italy" to "Италия", "Russia" to "Россия", "Turkey" to "Турция",
        )
    }
}
