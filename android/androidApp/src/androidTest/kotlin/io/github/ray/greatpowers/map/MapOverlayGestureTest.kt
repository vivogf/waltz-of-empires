package io.github.ray.greatpowers.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.GreatPowersApplication
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.map.OverlayTiles
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * A pinch-out from a settled 4× view, screenshotted while both fingers are still down: the map
 * area the pinch exposes (outside the settled 4× view) must already show the overlay. Every
 * supply centre there (its mark, or the ring around the unit on it) is checked by pixels. Files `overlay-zoomout-midgesture.png` and
 * `overlay-zoomout-midgesture.txt` go to the additional test output dir.
 */
@RunWith(AndroidJUnit4::class)
class MapOverlayGestureTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun zoomOutFromSettled4xShowsOverlayBeforeTheFingersLift() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var app: GreatPowersApplication
            scenario.onActivity {
                app = it.application as GreatPowersApplication
                app.startGame()
            }
            var fingersDown = false
            try {
                val d = MapTestDriver(rule)
                d.waitReady(fitWhole = true)
                val model = runBlocking { MapAssets.load("classical") }
                d.zoomTo(4f)
                // A landscape 4× view and its detail tiles span about 40% of the map; settling it in
                // the north-west leaves most supply centres outside, for the pinch to expose.
                d.centerOn(model.unitAnchor("nat") ?: Offset(0f, 0f))
                d.waitReady()
                val settled = d.viewState()
                assertEquals(4f, settled.zoom, 0.04f)
                val (w, h) = d.viewportSize()
                // Both fingers on the map part that the order panel does not cover.
                val free = d.freeRange()
                val c = Offset((free.start + free.endInclusive) / 2f, h / 2f)
                val d0 = (free.endInclusive - free.start) * 0.85f
                val ratio = 0.3f
                rule.onNodeWithTag(MAP_TAG).performTouchInput {
                    down(0, Offset(c.x - d0 / 2f, c.y))
                    down(1, Offset(c.x + d0 / 2f, c.y))
                    for (i in 1..STEPS) {
                        val span = d0 * (1f + (ratio - 1f) * i / STEPS)
                        updatePointerTo(0, Offset(c.x - span / 2f, c.y))
                        updatePointerTo(1, Offset(c.x + span / 2f, c.y))
                        move()
                    }
                }
                fingersDown = true
                rule.waitForIdle()
                // The settled transform is unchanged while the fingers are down.
                assertEquals(settled, d.viewState())
                val now = pinched(settled, c, ratio, w, h, model.width, model.height)
                val shot = TestOutput.capture("overlay-zoomout-midgesture")

                val origin = rule.onNodeWithTag(MAP_TAG).fetchSemanticsNode().positionOnScreen
                val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
                // The pieces are drawn live at the pinch's zoom.
                val grow = now.zoom.pow(PieceSizes.GROWTH)
                val markPx = PieceSizes.MARK_DP * density * grow
                val tokenPx = PieceSizes.TOKEN_DP * density * grow
                val game = (app.game.state.value as GameUiState.Ready).game
                // The 4x detail tiles (whole tiles around the settled view) are already sharp; the
                // pinch exposes everything else.
                val detail = detailTilesMapRect(settled, w, h, model.width, model.height)
                val nowView = visibleMapRect(now, w, h)
                val log = StringBuilder("settled=$settled now=$now origin=$origin\n4x detail tiles (map px)=$detail\n")
                val checked = mutableListOf<String>()
                val hidden = mutableListOf<String>()
                for (id in model.scAnchors().keys.sorted()) {
                    val seen = shot.centreSeen(model, id, game.units, game.supplyCenters, { origin + now.mapToView(it.x, it.y) }, markPx, tokenPx)
                    val a = now.viewToMap(seen.at - origin)
                    // Exposed by the pinch, and not too close to the screen edge for the ring check.
                    val margin = (tokenPx * PieceSizes.RING_OUTER / 2f + 4f) / (now.fitScale * now.zoom)
                    if (detail.inflate(margin).contains(a) || !nowView.deflate(margin).contains(a)) continue
                    val reach = Offset(tokenPx * PieceSizes.RING_OUTER / 2f + 4f, tokenPx * PieceSizes.RING_OUTER / 2f + 4f)
                    if (d.coveredByHud(seen.at - reach) || d.coveredByHud(seen.at + reach) || d.coveredByHud(seen.at)) continue
                    log.append("$id at (${seen.at.x.roundToInt()}, ${seen.at.y.roundToInt()}) ${seen.detail}\n")
                    checked += id
                    if (!seen.visible) hidden += id
                }
                log.append("exposed markers checked ${checked.size}, hidden ${hidden.size}: $hidden\n")
                TestOutput.write("overlay-zoomout-midgesture.txt", log.toString())
                assertTrue("too few exposed markers to judge: $checked", checked.size >= 8)
                assertTrue("SC markers missing mid-gesture outside the settled 4x view: $hidden", hidden.isEmpty())
            } finally {
                if (fingersDown) {
                    rule.onNodeWithTag(MAP_TAG).performTouchInput {
                        up(0)
                        up(1)
                    }
                }
                scenario.backToHome()
            }
        }
    }

    /** The transform after a pinch by [ratio] around [c] from [s], as [MapViewport.gesture] computes it. */
    private fun pinched(s: MapViewState, c: Offset, ratio: Float, w: Float, h: Float, mapW: Int, mapH: Int): MapViewState {
        val zoom = (s.zoom * ratio).coerceIn(MapViewport.TABLE_MIN_ZOOM, MapViewport.MAX_ZOOM)
        val k = zoom / s.zoom
        val m = MapViewport.TABLE_MARGIN_SHARE * minOf(mapW, mapH) * s.fitScale * zoom
        val ox = MapViewport.clampOffset(c.x - (c.x - s.offsetX) * k, mapW * s.fitScale * zoom, w, margin = m)
        val oy = MapViewport.clampOffset(c.y - (c.y - s.offsetY) * k, mapH * s.fitScale * zoom, h, margin = m)
        return MapViewState(zoom, ox, oy, s.fitScale)
    }

    /** Map pixels covered by the overlay detail tiles of settled view [v]. */
    private fun detailTilesMapRect(v: MapViewState, w: Float, h: Float, mapW: Int, mapH: Int): Rect {
        val fit = v.fitScale
        val contentW = (mapW * fit).roundToInt()
        val contentH = (mapH * fit).roundToInt()
        val m = visibleMapRect(v, w, h)
        val win = OverlayTiles.window(Rect(m.left * fit, m.top * fit, m.right * fit, m.bottom * fit), contentW, contentH, OverlayTiles.level(v.zoom))
        val r = OverlayTiles.contentRect(win.keys().first()).let { a ->
            val b = OverlayTiles.contentRect(win.keys().last())
            Rect(a.left, a.top, b.right, b.bottom)
        }
        return Rect(r.left / fit, r.top / fit, r.right / fit, r.bottom / fit)
    }

    private fun visibleMapRect(v: MapViewState, w: Float, h: Float): Rect {
        val s = v.fitScale * v.zoom
        return Rect(-v.offsetX / s, -v.offsetY / s, (w - v.offsetX) / s, (h - v.offsetY) / s)
    }

    private companion object {
        const val STEPS = 24
    }
}
