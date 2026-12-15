package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlinx.serialization.json.jsonObject
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * Province names of the classic 1901 start on the rendered map with its real tiles, for review:
 * the Balkans, Benelux, Italy and St Petersburg at 3.5× (the names have just faded in) and 4×,
 * in ru and en, at text 100 % and 130 %. The PNGs go to `build/province-names-shots/`, or to the
 * folder in the system property `namesShots`.
 */
@OptIn(ExperimentalTestApi::class)
class ProvinceNamesShotsTest {
    private val model = ShippedMap.model
    private val out = File(System.getProperty("namesShots") ?: "build/province-names-shots").apply { mkdirs() }

    private val tiles: suspend (TileKey) -> ImageBitmap = { key ->
        File("src/commonMain/composeResources/" + TilePlanner.tilePath(model.mapId, key)).readBytes().decodeToImageBitmap()
    }

    private fun ComposeUiTest.waitDrawn() {
        waitUntil(timeoutMillis = 30_000) { onNodeWithTag(MAP_TAG).fetchSemanticsNode().config[MapTilesPendingKey] == 0 }
        waitForIdle()
    }

    private val regions = listOf(
        "balkans" to Offset(2350f, 2900f),
        "benelux" to Offset(1350f, 2150f),
        "italy" to Offset(1720f, 3000f),
        "stp" to Offset(2600f, 1150f),
    )

    private fun shoot(lang: String, fontScale: Float) = runAt(TestScreen.PHONE, lang, fontScale) {
        NameLayoutCache.clear()
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, ShippedMap.start, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles) }
        waitDrawn()
        for ((name, at) in regions) for (zoom in listOf(3.5f, 4f)) {
            runOnIdle {
                val s = vp.fitScale * zoom
                vp.moveTo(zoom, 800f - at.x * s, 360f - at.y * s)
                vp.settle()
            }
            waitDrawn()
            Thread.sleep(300)
            waitDrawn()
            val file = File(out, "$name-${zoom}x-$lang-fs${(fontScale * 100).toInt()}.png")
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", file)
        }
    }

    /**
     * Names stay put while the map is dragged (android spec §2): Benelux at 4×, then the same view
     * panned by whole pixels far enough that pieces leave and enter the view, matches pixel for
     * pixel where both frames show the map.
     */
    @Test
    fun namesStayPutWhilePanning() = runAt(TestScreen.PHONE, "en", 1f) {
        NameLayoutCache.clear()
        val vp = MapViewport(model.width, model.height)
        setContent { MapView(model, ShippedMap.start, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles) }
        waitDrawn()
        val at = Offset(1350f, 2150f)
        val zoom = 4f
        fun frame(shiftX: Int, shiftY: Int): java.awt.image.BufferedImage {
            runOnIdle {
                val s = vp.fitScale * zoom
                vp.moveTo(zoom, kotlin.math.round(800f - at.x * s) + shiftX, kotlin.math.round(360f - at.y * s) + shiftY)
            }
            waitDrawn()
            Thread.sleep(300)
            waitDrawn()
            return onRoot().captureToImage().toAwtImage()
        }
        val a = frame(0, 0)
        ImageIO.write(a, "png", File(out, "pan-a.png"))
        val misses = ArrayList<String>()
        for ((dx, dy) in listOf(37 to 23, -640 to 0, -640 to 300, 0 to 330, 0 to -330, -520 to -280, 200 to -200)) {
            val b = frame(dx, dy)
            ImageIO.write(b, "png", File(out, "pan-$dx-$dy.png"))
            var differ = 0
            var seen = 0
            for (y in maxOf(0, -dy) until minOf(a.height, a.height - dy)) for (x in maxOf(0, -dx) until minOf(a.width, a.width - dx)) {
                seen++
                if (inkDiff(a.getRGB(x, y), b.getRGB(x + dx, y + dy)) > 24) differ++
            }
            println("pan by ($dx, $dy): $differ of $seen pixels differ")
            if (differ > 0) misses += "($dx, $dy): $differ of $seen"
        }
        kotlin.test.assertTrue(misses.isEmpty(), "pixels differ after a pan: $misses")
    }

    /**
     * While a turn plays, the names keep the places of the board the turn starts from, and switch
     * once when it ends (review q8-names-adv F3): the frame of a turn parked at its start matches
     * the board at rest where it shows names. Before, the map gave the names a board with no
     * units while the turn played, and 24–39 of them moved there and back.
     */
    @Test
    fun namesKeepTheirPlacesWhileTheTurnPlays() = turnKeepsNames("f-perf", Scenarios.read("f-perf.load.json"), Scenarios.advance("f-perf"))

    /** The same for a Retreat turn: the board starts with a dislodged unit (Holland), whose disc the names keep clear of. */
    @Test
    fun namesKeepTheirPlacesWhileARetreatPlays() = turnKeepsNames(
        "f-own-retreat", Scenarios.read("f-own-retreat.load.json"),
        CoreJson.parseToJsonElement(Scenarios.read("f-own-retreat.advance-retreat-bel.json")).jsonObject.getValue("advance").toString(),
    )

    /** The same for a build turn: the board it starts from has fewer units than the one it ends on. */
    @Test
    fun namesKeepTheirPlacesWhileBuildsPlay() = turnKeepsNames("f-build-a", Scenarios.read("f-build-a.load.json"), Scenarios.advance("f-build-a"))

    private fun turnKeepsNames(tag: String, load: String, advanceJson: String) = runAt(TestScreen.PHONE, "en", 1f) {
        NameLayoutCache.clear()
        val before = CoreJson.decodeFromString(GameHandleDto.serializer(), load).state
        val advance = CoreJson.decodeFromString(AdvanceDto.serializer(), advanceJson)
        val vp = MapViewport(model.width, model.height)
        var playing by mutableStateOf(false)
        setContent {
            MapView(
                model, before, Modifier.fillMaxSize(), viewport = vp, tileLoader = tiles,
                animReports = if (playing) advance.phases else null, animFrozenMs = if (playing) 0 else null,
            )
        }
        waitDrawn()
        val zoom = 4f
        var differ = 0
        var seen = 0
        for ((name, at) in regions) {
            fun frame(play: Boolean): java.awt.image.BufferedImage {
                runOnIdle {
                    playing = play
                    val s = vp.fitScale * zoom
                    vp.moveTo(zoom, kotlin.math.round(800f - at.x * s), kotlin.math.round(360f - at.y * s))
                }
                waitDrawn()
                Thread.sleep(300)
                waitDrawn()
                return onRoot().captureToImage().toAwtImage()
            }
            val rest = frame(false)
            val turn = frame(true)
            ImageIO.write(rest, "png", File(out, "turn-$tag-$name-rest.png"))
            ImageIO.write(turn, "png", File(out, "turn-$tag-$name-start.png"))
            var d = 0
            for (y in 0 until rest.height) for (x in 0 until rest.width) {
                seen++
                if (inkDiff(rest.getRGB(x, y), turn.getRGB(x, y)) > 24) d++
            }
            println("$tag: turn start vs rest, $name: $d px differ")
            differ += d
        }
        // The turn draws its own tokens and badges, a few pixels apart from the board's (0.1 % on
        // 2026-12-13); the names moving gave 1.7 %.
        kotlin.test.assertTrue(differ <= seen / 500, "$tag: $differ of $seen pixels differ between the board at rest and the turn parked at its start")
    }

    private fun inkDiff(p: Int, q: Int) =
        maxOf(kotlin.math.abs((p shr 16 and 255) - (q shr 16 and 255)), kotlin.math.abs((p shr 8 and 255) - (q shr 8 and 255)), kotlin.math.abs((p and 255) - (q and 255)))

    @Test
    fun ru100() = shoot("ru", 1f)

    @Test
    fun en100() = shoot("en", 1f)

    @Test
    fun ru130() = shoot("ru", 1.3f)

    @Test
    fun en130() = shoot("en", 1.3f)
}
