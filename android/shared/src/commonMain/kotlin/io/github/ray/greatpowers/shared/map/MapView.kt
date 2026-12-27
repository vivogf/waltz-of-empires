package io.github.ray.greatpowers.shared.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.SemanticsModifierNode
import androidx.compose.ui.node.invalidateSemantics
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import io.github.ray.greatpowers.shared.tutorial.spotTarget
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import io.github.ray.greatpowers.shared.model.DislodgedDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.EnemyReach
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.map_fit_whole
import io.github.ray.greatpowers.shared.resources.unit_army
import io.github.ray.greatpowers.shared.resources.unit_dislodged
import io.github.ray.greatpowers.shared.resources.unit_fleet
import io.github.ray.greatpowers.shared.ui.traced
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

private val UNIT_NODE_SIZE = 14.dp
// Larger than the unit node at the same anchor, so the unit node never covers it completely
// (Android accessibility drops nodes fully covered by siblings drawn above them).
private val PROVINCE_NODE_SIZE = 20.dp

/** Gold of the selection highlight; it stands out on every power colour and on the sea. */
private val SelectionColor = Color(0xFFFFC928)

/**
 * The game map (architecture §6.1): tiles of styles A and B with a zoom crossfade, territory
 * fill from `State.control`, borders, supply-centre markers, runtime labels and unit tokens.
 * Pan and zoom only change one `graphicsLayer`; the fills are baked into bitmap tiles at the
 * zoom where a gesture ends ([OverlayTiles]); the borders are baked into tiles at four level
 * zooms and crossfaded by the live zoom ([BorderTiles], [BorderLayer]); names, markers and
 * tokens ([MapPieces]) are drawn live each frame at the live zoom, the names from sprites baked
 * once. The layers stack in the order of [mapContentLayers].
 * A tap selects the province under the finger ([onSelect] gets its id, or null off the provinces);
 * a tap on a dislodged unit goes to [onSelectDislodged] (base id of its province);
 * [selected] is outlined, [targets] (base ids) are highlighted as order targets and [orders]
 * (token lists) are drawn as arrows and marks ([OrderMarks]; the plain Move of a source in
 * [convoyOnly] is dashed like a convoyed one). [reach] (another power's unit
 * selected) outlines where that unit can move ([ReachHighlight]). The [targetDots] in
 * [targetConvoy] (node to spoken description) are reached only by convoy ([TargetDots]).
 */
@Composable
fun MapView(
    model: MapModel,
    state: StateDto,
    modifier: Modifier = Modifier,
    viewport: MapViewport = remember(model) { MapViewport(model.width, model.height) },
    tileLoader: suspend (TileKey) -> ImageBitmap = remember(model) { resourceTileLoader(model.mapId) },
    selected: String? = null,
    onSelect: (String?) -> Unit = {},
    onSelectDislodged: (String) -> Unit = onSelect,
    targets: Set<String> = emptySet(),
    orders: List<List<String>> = emptyList(),
    animReports: List<io.github.ray.greatpowers.shared.model.PhaseReportDto>? = null,
    // The board the turn ends on: its fills bake while the turn plays and show when it ends.
    animAfter: StateDto? = null,
    animClockMs: () -> Int = { 0 },
    animFrozenMs: Int? = null,
    onAnimFinished: () -> Unit = {},
    colorBlind: Boolean = LocalColorBlind.current,
    interactive: Boolean = true,
    targetDots: Map<String, String> = emptyMap(),
    onTarget: (String, Offset?) -> Unit = { _, _ -> },
    targetsAccessible: Boolean = true,
    results: ResultsLayer? = null,
    reach: EnemyReach? = null,
    convoyOnly: Set<String> = emptySet(),
    targetConvoy: Map<String, String> = emptyMap(),
    resultFocus: ResultFocus? = null,
    onResultTap: ((Int?) -> Unit)? = null,
) {
    val outer = LocalDensity.current
    val labelScale = LocalMapFontScale.current ?: outer.fontScale
    val density = remember(outer, labelScale) { if (labelScale == outer.fontScale) outer else Density(outer.density, labelScale) }
    CompositionLocalProvider(LocalDensity provides density) {
        MapViewBody(
            model, state, modifier, viewport, tileLoader, selected, onSelect, onSelectDislodged, targets, orders,
            animReports, animAfter, animClockMs, animFrozenMs, onAnimFinished, colorBlind, interactive,
            targetDots, onTarget, targetsAccessible, results, reach, convoyOnly, targetConvoy, resultFocus, onResultTap,
        )
    }
}

/**
 * Counts recompositions of the map body, so tests can check that a HUD change (Ready's busy
 * state, the Ready card) leaves the map alone.
 */
internal object MapViewProbe {
    @kotlin.concurrent.Volatile
    var compositions = 0

    /** Compositions of the border layer ([BorderLayer]). */
    @kotlin.concurrent.Volatile
    var borderCompositions = 0
}

@Composable
private fun MapViewBody(
    model: MapModel,
    state: StateDto,
    modifier: Modifier = Modifier,
    viewport: MapViewport = remember(model) { MapViewport(model.width, model.height) },
    tileLoader: suspend (TileKey) -> ImageBitmap = remember(model) { resourceTileLoader(model.mapId) },
    selected: String? = null,
    onSelect: (String?) -> Unit = {},
    onSelectDislodged: (String) -> Unit = onSelect,
    targets: Set<String> = emptySet(),
    orders: List<List<String>> = emptyList(),
    animReports: List<io.github.ray.greatpowers.shared.model.PhaseReportDto>? = null,
    animAfter: StateDto?,
    animClockMs: () -> Int = { 0 },
    animFrozenMs: Int?,
    onAnimFinished: () -> Unit,
    colorBlind: Boolean,
    interactive: Boolean,
    targetDots: Map<String, String>,
    onTarget: (String, Offset?) -> Unit,
    targetsAccessible: Boolean,
    results: ResultsLayer?,
    reach: EnemyReach?,
    convoyOnly: Set<String>,
    targetConvoy: Map<String, String>,
    resultFocus: ResultFocus?,
    onResultTap: ((Int?) -> Unit)?,
) {
    // While the turn results show, the map shows the board their phase left (the centres as they were before it).
    @Suppress("NAME_SHADOWING")
    val state = if (results != null) state.copy(units = results.units, dislodged = results.retreating, supplyCenters = results.centres) else state
    MapViewProbe.compositions++
    val wheelZoom = LocalMapWheelZoom.current
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentOnTarget by rememberUpdatedState(onTarget)
    val currentDots by rememberUpdatedState(targetDots)
    val currentTargets by rememberUpdatedState(targets)
    val dotHitPx = with(LocalDensity.current) { TARGET_DOT_HIT.toPx() }
    val pulse = rememberTargetPulse(targets.isNotEmpty() || targetDots.isNotEmpty())
    val currentOnSelectDislodged by rememberUpdatedState(onSelectDislodged)
    val currentDislodged by rememberUpdatedState(state.dislodged)
    val currentResults by rememberUpdatedState(results)
    val currentOnResultTap by rememberUpdatedState(onResultTap)
    val resultReachPx = with(LocalDensity.current) { RESULT_TAP_REACH.toPx() }
    val resultWidthPx = with(LocalDensity.current) { RESULT_LINE_WIDTH.toPx() }
    val currentHuman by rememberUpdatedState(state.human)
    val currentBoard by rememberUpdatedState(state)
    val tokenPx = with(LocalDensity.current) { TOKEN_SIZE.toPx() }
    val markerPx = with(LocalDensity.current) { SC_RADIUS.toPx() }
    val cache = remember(model) { TileCache(loader = tileLoader) }
    DisposableEffect(cache) { onDispose { cache.clear() } }
    val setA = model.json.tiles["A"]
    val setB = model.json.tiles["B"]
    val windowA = remember(model, viewport) { derivedStateOf { setA?.let { tileWindow("A", it, viewport) } } }
    val windowB = remember(model, viewport) { derivedStateOf { setB?.let { tileWindow("B", it, viewport) } } }
    val reliefNear = LocalReliefNear.current
    val needA = remember(viewport, reliefNear) { derivedStateOf { crossfade(viewport.zoom, reliefNear).alphaA > 0f } }
    val needB = remember(viewport, reliefNear) { derivedStateOf { crossfade(viewport.zoom, reliefNear).alphaB > 0f } }
    val baseA = remember(setA) { setA?.let { TilePlanner.baseKeys("A", it) }.orEmpty() }

    // With relief near off, not even the relief base tiles load: the paper map never needs them.
    LaunchedEffect(cache, reliefNear) {
        val base = baseA.takeIf { reliefNear }.orEmpty() + setB?.let { TilePlanner.baseKeys("B", it) }.orEmpty()
        snapshotFlow { windowA.value.takeIf { needA.value } to windowB.value.takeIf { needB.value } }
            .collectLatest { (a, b) ->
                cache.request(base + a?.keys().orEmpty() + b?.keys().orEmpty(), base.toSet())
            }
    }

    val labels = rememberMapLabels(model)
    val timeline = rememberTurnTimeline(model, state, viewport, animReports, animFrozenMs, onAnimFinished)
    val currentTimeline by rememberUpdatedState(timeline)
    val frozenSample = if (timeline != null && animFrozenMs != null) timeline.sample(animFrozenMs) else null
    // Baked tokens would stay at the start anchors while the live tokens move.
    val shown = if (timeline != null) state.copy(units = emptyList(), dislodged = emptyList()) else state
    // The turn results ring each centre that changed owner; around a badge the pieces draw the ring under the tokens.
    val changeRings = remember(model, results, state.human) { results?.let { changeRings(model, it, state.human) }.orEmpty() }
    // Under a pick, the provinces whose change rings keep full strength.
    val ringsNamed = remember(results, resultFocus) { if (results != null && resultFocus != null) linkedProvinces(results.marks, resultFocus.linked) else null }
    val patterns = if (colorBlind) model.powerPatterns else emptyMap()
    val overlay = rememberOverlayTiles(model, shown, animAfter, viewport, patterns)
    val borderTiles = rememberBorderTiles(overlay.borders, viewport)
    val boardLabels = rememberBoardLabels(model, labels)
    val fit = viewport.fitScale
    val names = rememberMapNames(model, boardLabels, fit)
    val japan = model.mapId == "sengoku8"
    val makeDraftPlan = if (fit > 0f && timeline == null && results == null && orders.isNotEmpty()) {
        // In a Retreat phase the orders start at the dislodged units.
        val retreatFrom = if (state.phase.type == "Retreat") state.dislodged.mapTo(mutableSetOf()) { it.province } else emptySet()
        remember(model, orders, retreatFrom, state.units, state.dislodged, state.supplyCenters, state.human, patterns) {
            { DraftOrderPlan(model, orders, retreatFrom, state.units, state.dislodged, state.supplyCenters, state.human, patterns) }
        }
    } else null
    val draftPlan = remember(makeDraftPlan) { makeDraftPlan?.invoke() }
    // Japan uses a separate plan for the worker. Other maps keep using the drawing plan.
    val draftNames = if (japan) makeDraftPlan else remember(draftPlan) { draftPlan?.let { plan -> { plan } } }
    val solvedNames = if (fit > 0f) {
        rememberSolvedNames(model, state, names.content, results, draftNames, fit, LocalDensity.current.density, patterns)
    } else null
    val namesPending = if (names.stale || (fit > 0f && names.content != null && solvedNames == null)) 1 else 0
    val fitWholeLabel = stringResource(Res.string.map_fit_whole)
    val table = remember(viewport.table) { if (viewport.table) MapTable() else null }
    Box(
        modifier
            .clipToBounds()
            .background(if (model.painted) Color(0xFF132323) else MapBackdrop)
            // A map on a table lies in its frame: the table and the frame under the map, the
            // frame's shadow on the map's edges over it. The viewport is read in draw, so camera
            // frames do not recompose the map.
            .drawWithContent {
                val s = viewport.fitScale * viewport.zoom
                if (table == null || s <= 0f) {
                    drawContent()
                } else {
                    val l = viewport.offsetX
                    val t = viewport.offsetY
                    val r = l + viewport.mapWidth * s
                    val b = t + viewport.mapHeight * s
                    with(table) { drawTable(l, t, r, b, s, viewport.zoom, viewport.mapWidth, viewport.mapHeight) }
                    drawContent()
                    with(table) { drawFrameShade(l, t, r, b, s, viewport.mapWidth, viewport.mapHeight) }
                }
            }
            .onSizeChanged { viewport.resize(it.width.toFloat(), it.height.toFloat()) }
            .then(
                if (!interactive) {
                    Modifier.clearAndSetSemantics {}
                } else {
                    val mouse = if (wheelZoom) Modifier.mapWheelZoom(viewport) else Modifier
                    mouse.pointerInput(viewport, model, tokenPx, markerPx, dotHitPx) {
                        // The transform the player saw when the finger went down: a selection
                        // camera move may still have been running then.
                        var downView = viewport.current()
                        detectMapGestures(
                            onDown = {
                                downView = viewport.current()
                                viewport.touch()
                            },
                            onGesture = viewport::gesture,
                            onEnd = viewport::settle,
                            onTap = { at ->
                                val view = downView
                                val contentPoint = (at - Offset(view.offsetX, view.offsetY)) / view.zoom
                                val token = tokenContentPx(tokenPx, view.zoom)
                                // The turn results: a tap picks the order of the line or token under the finger.
                                val shownResults = currentResults
                                val resultTap = currentOnResultTap
                                if (shownResults != null && resultTap != null) {
                                    val fit = view.fitScale
                                    val shapes = plannedResults(model, shownResults, fit, view.zoom, tokenPx, resultWidthPx, currentHuman)
                                    val destroyed = plannedDestroyed(model, shownResults, fit, view.zoom, tokenPx, resultWidthPx, currentHuman)
                                    resultTap(
                                        pickResult(
                                            model, shownResults, shapes, destroyed, contentPoint, fit, token,
                                            resultReachPx / view.zoom, resultWidthPx / view.zoom,
                                        ),
                                    )
                                    return@detectMapGestures
                                }
                                // The painted disc of a dislodged unit owns its touches, even over a target.
                                val hit = currentDislodged.lastOrNull { unit ->
                                    dislodgedCenter(model, unit.province, view.fitScale, token)?.let { center ->
                                        // The outer half of the ink stroke belongs to the painted disc's hit target.
                                        (contentPoint - center).getDistance() <= token * (PieceSizes.DISLODGED_RADIUS + PieceSizes.DISLODGED_STROKE / 2f)
                                    } == true
                                }
                                if (hit != null) {
                                    currentOnSelectDislodged(hit.province.substringBefore('/'))
                                    return@detectMapGestures
                                }
                                // Then the nearest target dot in the province under the finger: it names the
                                // exact node (a coast of a split province). A dot never takes a tap on
                                // another province, which may not be a target.
                                val province = model.provinceAt(view.viewToMap(at))
                                val dot = currentDots.keys
                                    .filter { province != null && it.substringBefore('/') == province }
                                    .mapNotNull { node -> targetDotCenter(model, node, view)?.let { node to (it - at).getDistance() } }
                                    .filter { it.second <= dotHitPx }
                                    .minByOrNull { it.second }?.first
                                if (dot != null) currentOnTarget(dot, at)
                                else {
                                    // On the normal board, the paper circle of the human's own occupied
                                    // centre under a human fleet owns the tap drawn there, unless a
                                    // target dot or target province conflicts locally with the tap.
                                    val badge = if (shownResults == null && currentTimeline == null) {
                                        humanFleetBadgeTapProvince(
                                            model,
                                            currentBoard,
                                            contentPoint,
                                            view.fitScale,
                                            token,
                                            tokenContentPx(markerPx, view.zoom),
                                        )
                                    } else null
                                    val targetProvinces = (currentTargets + currentDots.keys)
                                        .mapTo(HashSet()) { it.substringBefore('/') }
                                    val badgePick = badge?.takeIf { badgeProvince ->
                                        val dotConflict = currentDots.keys.any { node ->
                                            targetDotCenter(model, node, view)?.let { (it - at).getDistance() <= dotHitPx } == true
                                        }
                                        val targetConflict = targetProvinces.any { it == province || it == badgeProvince }
                                        !dotConflict && !targetConflict
                                    }
                                    currentOnSelect(badgePick ?: province)
                                }
                            },
                        )
                    }.liveMapSemantics({ viewport.settled }, { cache.pending + overlay.pending + borderTiles.pending + namesPending }).semantics {
                        mapTargets = targets
                        mapReach = reach?.provinces.orEmpty()
                        mapOrders = orders
                        if (results != null) mapResults = results.marks.map { it.order + it.result }
                        if (resultFocus != null) mapResultFocus = listOf(resultFocus.selected) + (resultFocus.linked - resultFocus.selected).sorted()
                        // A sample that changes every frame would flood accessibility with tree updates
                        // (and stall UI tools until the motion ends), so it is published only when frozen.
                        animSample = frozenSample
                        mapPatterns = patterns
                        customActions = listOf(CustomAccessibilityAction(fitWholeLabel) { viewport.fitWhole(); true })
                    }.testTag(MAP_TAG)
                },
            ),
    ) {
        if (fit > 0f) {
            // The map content at zoom 1 (fit-screen); the layer below scales and moves it.
            val contentW = viewport.fitWidth.roundToInt()
            val contentH = viewport.fitHeight.roundToInt()
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val p = measurable.measure(Constraints.fixed(contentW, contentH))
                        // Report at most the parent size, so the parent does not centre the
                        // larger content; the layer transform positions it instead.
                        layout(min(p.width, constraints.maxWidth), min(p.height, constraints.maxHeight)) { p.place(0, 0) }
                    }
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = viewport.zoom
                        scaleY = viewport.zoom
                        translationX = viewport.offsetX
                        translationY = viewport.offsetY
                    },
            ) {
                for (layer in mapContentLayers()) when (layer) {
                    MapContentLayer.PaperTiles -> if (setB != null) {
                        TileLayer(
                            fit, setB, "B", cache, windowB,
                            Modifier.fillMaxSize().graphicsLayer {
                                // Relief turned on up close finds no relief tile in the cache: the paper stays until they load.
                                alpha = if (crossfade(viewport.zoom, reliefNear).alphaB > 0f || baseA.any { it !in cache.tiles }) 1f else 0f
                            },
                        )
                    }
                    MapContentLayer.ReliefTiles -> if (setA != null) {
                        TileLayer(
                            fit, setA, "A", cache, windowA,
                            Modifier.fillMaxSize().graphicsLayer {
                                // A is drawn over an opaque B, so alpha A gives the linear blend A·a + B·(1 − a).
                                alpha = crossfade(viewport.zoom, reliefNear).alphaA
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            },
                        )
                    }
                    MapContentLayer.Overlay -> OverlayLayer(overlay, viewport, contentW, contentH, fit, Modifier.fillMaxSize())
                    MapContentLayer.Borders -> BorderLayer(borderTiles, viewport, Modifier.fillMaxSize())
                    MapContentLayer.Crossings -> if (model.crossings.isNotEmpty()) {
                        val bank = if (timeline == null && results == null) model.crossingBank(state, selected) else null
                        CrossingLayer(model.crossings, viewport, bank, Modifier.fillMaxSize())
                    }
                    // While a turn plays, its frames draw the centres with the moving tokens.
                    MapContentLayer.Pieces -> MapPieces(
                        model, shown, names.content, solvedNames, viewport, patterns, showCentres = timeline == null, Modifier.fillMaxSize(),
                        // The turn results show a dislodged unit as variant Б does: on a magenta disc.
                        changeRings = changeRings,
                        ringsNamed = ringsNamed,
                    )
                    MapContentLayer.TurnPieces -> TurnPieces(model, timeline, { animFrozenMs ?: animClockMs() }, viewport, Modifier.fillMaxSize(), patterns, state.supplyCenters, state.human)
                    MapContentLayer.Targets -> {
                        TargetHighlight(model, targets, viewport, Modifier.fillMaxSize()) { pulse.value }
                        // Never with targets: the reach shows only while no order is entered.
                        if (reach != null) ReachHighlight(model, reach.provinces, model.powerColors[reach.nation] ?: Color.Gray, viewport, Modifier.fillMaxSize())
                    }
                    MapContentLayer.Selection -> SelectionHighlight(model, selected, viewport, Modifier.fillMaxSize())
                    MapContentLayer.Results -> if (results != null) ResultMarks(model, results, viewport, Modifier.fillMaxSize(), state.human, patterns, resultFocus, borderTiles)
                    MapContentLayer.Orders -> if (timeline == null && results == null) draftPlan?.OrderMarks(viewport, Modifier.fillMaxSize(), convoyOnly)
                }
                if (interactive) ProvinceNodes(model, fit, labels, selected, currentOnSelect)
                if (timeline == null && interactive) {
                    UnitNodes(model, state.units, fit, labels, patterns)
                    DislodgedNodes(model, state.dislodged, fit, viewport, labels, patterns, currentOnSelectDislodged)
                }
            }
            if (resultFocus != null) ResultEndNames(model, resultFocus, state.units, labels, viewport, tokenPx, results, state.human)
            if (interactive && targetDots.isNotEmpty()) {
                TargetDots(model, targetDots, viewport, pulse, targetsAccessible, targetConvoy, selected) { currentOnTarget(it, null) }
            }
        }
    }
}

/**
 * The map node's view and tile-loading state ([mapViewState], [mapTilesPending]), read in the
 * semantics node itself: both change while the map moves and tiles load, and a read in
 * [MapViewBody] would recompose the whole map on every change (several times per camera move).
 */
private fun Modifier.liveMapSemantics(settled: () -> MapViewState, pending: () -> Int): Modifier =
    this then LiveMapSemanticsElement(settled, pending)

private data class LiveMapSemanticsElement(val settled: () -> MapViewState, val pending: () -> Int) : ModifierNodeElement<LiveMapSemanticsNode>() {
    override fun create() = LiveMapSemanticsNode(settled, pending)

    override fun update(node: LiveMapSemanticsNode) {
        node.settled = settled
        node.pending = pending
        node.read()
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "liveMapSemantics"
    }
}

private class LiveMapSemanticsNode(var settled: () -> MapViewState, var pending: () -> Int) :
    Modifier.Node(), SemanticsModifierNode, ObserverModifierNode {
    private var shownSettled: MapViewState? = null
    private var shownPending = 0

    override fun onAttach() = read()

    override fun onObservedReadsChanged() = read()

    fun read() {
        if (!isAttached) return
        var s: MapViewState? = null
        var p = 0
        observeReads {
            s = settled()
            p = pending()
        }
        if (s != shownSettled || p != shownPending) {
            shownSettled = s
            shownPending = p
            invalidateSemantics()
        }
    }

    override fun SemanticsPropertyReceiver.applySemantics() {
        shownSettled?.let { mapViewState = it }
        mapTilesPending = shownPending
    }
}

fun resourceTileLoader(mapId: String): suspend (TileKey) -> ImageBitmap = { key ->
    Res.readBytes(TilePlanner.tilePath(mapId, key)).decodeToImageBitmap()
}

private fun tileWindow(style: String, set: TileSetJson, vp: MapViewport): TileWindow? {
    if (vp.fitScale == 0f) return null
    val at = vp.aim ?: vp.current()
    val level = TilePlanner.levelFor(set, at.fitScale * at.zoom)
    return TilePlanner.window(style, set, level, vp.visibleMapRect(at))
}

@Composable
private fun TileLayer(
    fit: Float,
    set: TileSetJson,
    style: String,
    cache: TileCache,
    window: State<TileWindow?>,
    modifier: Modifier,
) {
    // No anti-aliasing: tile edges snap to the pixel grid, so neighbours meet without a seam.
    val paint = remember { Paint().apply { isAntiAlias = false; filterQuality = FilterQuality.Low } }
    val base = remember(set, style) { TilePlanner.baseKeys(style, set) }
    Canvas(modifier) {
        val detail = window.value?.takeIf { it.level != 0 }?.keys().orEmpty()
        val detailComplete = detail.isNotEmpty() && detail.all { it in cache.tiles }
        scale(fit, fit, pivot = Offset.Zero) {
            drawIntoCanvas { canvas ->
                if (!detailComplete) base.forEach { k -> cache.tiles[k]?.let { drawTile(canvas, set, k, it, paint) } }
                detail.forEach { k -> cache.tiles[k]?.let { drawTile(canvas, set, k, it, paint) } }
            }
        }
    }
}

private fun drawTile(canvas: Canvas, set: TileSetJson, key: TileKey, image: ImageBitmap, paint: Paint) {
    val scale = set.levels[key.level].scale
    val span = set.tileSize / scale
    canvas.drawImageRect(
        image,
        IntOffset.Zero,
        IntSize(image.width, image.height),
        IntOffset((key.x * span).roundToInt(), (key.y * span).roundToInt()),
        IntSize((image.width / scale).roundToInt(), (image.height / scale).roundToInt()),
        paint,
    )
}

/** Content of type [T] in use and whether a newer one is still being built. */
private class Built<T>(val content: T?, val stale: Boolean)

/**
 * Builds [build] on [dispatcher] whenever [wanted] changes. The old content stays in use (and
 * the result reports stale) until the new one is ready, so the map never shows a gap.
 */
@Composable
private fun <T : Any> rememberBuilt(
    owner: Any,
    wanted: List<Any?>,
    dispatcher: CoroutineDispatcher,
    onReplaced: (T) -> Unit = {},
    traceName: String? = null,
    build: () -> T?,
): Built<T> = rememberBuilt(owner, wanted, dispatcher, onReplaced, releaseFirst = false, prepare = { Unit }, build = { build() }, traceName = traceName)

/**
 * Builds content on [dispatcher] whenever [wanted] changes: [prepare] (no big allocations), then
 * [build] from its result. With [releaseFirst] the old content leaves the screen and is released
 * between the two steps, so old and new never hold memory at once and the gap lasts only [build].
 */
@Composable
private fun <P : Any, T : Any> rememberBuilt(
    owner: Any,
    wanted: List<Any?>,
    dispatcher: CoroutineDispatcher,
    onReplaced: (T) -> Unit,
    releaseFirst: Boolean,
    prepare: () -> P?,
    build: (P) -> T?,
    traceName: String? = null,
): Built<T> {
    val built = remember(owner) { mutableStateOf<Pair<List<Any?>, T>?>(null) }
    val latestPrepare by rememberUpdatedState(prepare)
    val latestBuild by rememberUpdatedState(build)
    val release by rememberUpdatedState(onReplaced)
    // The content in use when the owner changes or the map leaves is released too, not only replaced ones.
    DisposableEffect(built) { onDispose { built.value?.second?.let(release) } }
    LaunchedEffect(wanted) {
        // Empty marker sections on the main thread: the time from a request to the new content in
        // use is the wait a trace (MapNamesTimingBenchmark) reads.
        if (traceName != null) traced("$traceName.request") {}
        val plan = withContext(dispatcher) { latestPrepare() } ?: return@LaunchedEffect
        if (releaseFirst) built.value?.second?.let { old ->
            built.value = null
            // Two frames drawn without it: no frame on its way to the screen still uses its pixels.
            try {
                withFrameNanos {}
                withFrameNanos {}
            } finally {
                release(old)
            }
        }
        var made: T? = null
        val content = try {
            withContext(dispatcher) {
                val c = latestBuild(plan)
                // A build is not cancellable midway: one finished for a cancelled request is freed here,
                // on the build thread, before the next build there allocates its own.
                if (c != null && !isActive) {
                    release(c)
                    null
                } else {
                    c.also { made = it }
                }
            }
        } catch (e: CancellationException) {
            made?.let(release)
            throw e
        } ?: return@LaunchedEffect
        val old = built.value?.second
        built.value = wanted to content
        if (traceName != null) traced("$traceName.shown") {}
        if (old != null && old !== content) release(old)
    }
    val current = built.value
    return Built(current?.second, stale = current?.first != wanted)
}

/**
 * The fills and patterns of one board for the overlay tiles, built off the main thread. During a
 * turn they are those of the board the turn ends on, and of the board on screen ([rememberOverlayTiles]).
 */
@Composable
private fun rememberFillContent(model: MapModel, control: Map<String, String>, fit: Float, patterns: Map<String, String>): Built<OverlayContent> =
    rememberBuilt(model, listOf(model, control, fit, patterns), Dispatchers.Default) {
        if (fit <= 0f) null else overlayContent(model, control, patterns)
    }

/**
 * The border paths of the board on screen, built off the main thread: border chains and their
 * simplification take about 10–20 ms per board on a phone, and on the main thread they would
 * lengthen the frame that shows a new phase. The borders follow the board on screen, so their
 * lines change when the turn ends, and their tiles are then swapped in ([rememberBorderTiles]).
 */
@Composable
private fun rememberBorderPaths(model: MapModel, control: Map<String, String>, fit: Float): Built<BorderPaths> =
    rememberBuilt(model, listOf(model, control, fit), Dispatchers.Default) {
        if (fit <= 0f) null else BorderPaths.build(model.geometry, control, fit, model.painted)
    }

@Composable
private fun rememberMapNames(model: MapModel, labels: MapLabelTexts, fit: Float): Built<MapNames> {
    val fonts = mapFontFamily()
    val measurer = rememberMeasurers()
    val density = LocalDensity.current
    val wanted = listOf(model, labels, fonts, fit, density.density, density.fontScale)
    // Released first: two sets at once could take twice the budget (MAX_NAME_SPRITE_BYTES). The old
    // names stay up while the new ones are laid out, and leave only for the bake (about 0.1–0.3 s)
    // when the language, fit or font scale changes.
    return rememberBuilt(
        model, wanted, NamesBakeDispatcher, onReplaced = MapNames::release, releaseFirst = true,
        prepare = {
            if (fit <= 0f) null else traced("MapNames.plan") {
                ProvinceNamesGate.before?.invoke()
                planMapNames(model, labels, fonts, measurer, fit, density, MAX_NAME_SPRITE_BYTES)
            }
        },
        build = { traced("MapNames.bake") { bakeMapNames(it) } },
        traceName = "MapNames",
    )
}

/** New text measurers for this screen: one per thread that measures names, none cached. */
@Composable
private fun rememberMeasurers(): () -> TextMeasurer {
    val resolver = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return remember(resolver, density, direction) { { TextMeasurer(resolver, density, direction, cacheSize = 0) } }
}

/** Tests hold the province names here, on their build thread, to act while they are still on the way. */
internal object ProvinceNamesGate {
    @kotlin.concurrent.Volatile
    var before: (() -> Unit)? = null
}

/** One thread bakes the overlay tiles (fills and colour-blind patterns) and the border tiles. */
private val OverlayBakeDispatcher = Dispatchers.Default.limitedParallelism(1)

/**
 * Only one thread lays out and draws the names: a TextLayoutResult sets colours on its own paint
 * while drawing. Not the tiles' thread: on opening a game the names would wait about a second
 * behind the first tile bakes.
 */
private val NamesBakeDispatcher = Dispatchers.Default.limitedParallelism(1)

/**
 * The overlay tiles of the current board: the swap state ([OverlayTileSwap]), the board's border
 * paths ([borders]) for the border tiles, and whether the board's content is still being built
 * ([stale]). [pending] counts the tiles still baking, plus one while the content is built.
 */
private class OverlayTileBoard(val tiles: OverlayTileSwap, val borders: BorderPaths?, val stale: Boolean) {
    val pending: Int get() = tiles.pending + if (stale) 1 else 0
}

/** The overlay tile set of [content] at a content size and fit; null while the content is not built. */
private fun overlaySet(content: OverlayContent?, contentW: Int, contentH: Int, fit: Float, density: Density): OverlayTileSet? {
    if (content == null || contentW <= 0 || contentH <= 0) return null
    val cache = TileCache(maxBytes = OverlayTiles.MAX_BYTES, decodeDispatcher = OverlayBakeDispatcher) { key ->
        OverlayTilesGate.onBake?.invoke(key)
        ImageUpload.upload(OverlayTiles.bake(key, contentW, contentH, density) { zoom -> drawOverlay(content, fit, zoom) })
    }
    return OverlayTileSet(cache, contentW, contentH, fit)
}

/**
 * The fills and patterns as tiles baked at the settled zoom. While a gesture runs, the tiles of
 * the last settled zoom are scaled with the layer; the zoom-1 tiles fill every other visible
 * area ([OverlayTiles.plan]). Fills have no width, so the scaling never shows as a jump. A new
 * board's set replaces the shown one once its tiles are baked ([OverlayTileSwap]). During a turn
 * the board on screen keeps its fills, and the set of the board the turn ends on bakes meanwhile
 * and replaces the shown one when the turn ends.
 */
@Composable
private fun rememberOverlayTiles(model: MapModel, state: StateDto, animAfter: StateDto?, viewport: MapViewport, patterns: Map<String, String>): OverlayTileBoard {
    val density = LocalDensity.current
    val contentW = viewport.fitWidth.roundToInt()
    val contentH = viewport.fitHeight.roundToInt()
    val fit = viewport.fitScale
    // The board the turn ends on, or the board on screen when no turn plays. During a turn it bakes.
    val endFills = rememberFillContent(model, (animAfter ?: state).control, fit, patterns)
    // The board on screen during a turn. It is built only during a turn.
    val boardFills = if (animAfter == null) null else rememberFillContent(model, state.control, fit, patterns)
    val borders = rememberBorderPaths(model, state.control, fit)
    val endSet = remember(endFills.content, contentW, contentH, fit, density) {
        overlaySet(endFills.content, contentW, contentH, fit, density)
    }
    val boardSet = remember(boardFills?.content, contentW, contentH, fit, density) {
        overlaySet(boardFills?.content, contentW, contentH, fit, density)
    }
    val swap = remember(viewport) { OverlayTileSwap() }
    // A set replaced before it was shown is released here; a shown one when the next is shown.
    DisposableEffect(endSet) { onDispose { if (endSet != null) swap.dropped(endSet) } }
    DisposableEffect(boardSet) { onDispose { if (boardSet != null) swap.dropped(boardSet) } }
    DisposableEffect(swap) { onDispose { swap.dispose() } }
    val window = remember(viewport, contentW, contentH) {
        derivedStateOf { OverlayTiles.window(viewport, contentW, contentH)?.keys().orEmpty() }
    }
    // A turn holds the set of the board it ends on until the turn ends (animAfter is null then).
    val holding = rememberUpdatedState(animAfter != null)
    LaunchedEffect(endSet, boardSet, swap) {
        if (endSet != null) swap.follow(endSet, snapshotFlow { window.value }, snapshotFlow { holding.value }, boardSet)
    }
    val stale = endFills.stale || boardFills?.stale == true || borders.stale
    // The same board object while nothing it shows changes, so Compose can skip OverlayLayer.
    return remember(swap, borders.content, stale) { OverlayTileBoard(swap, borders.content, stale) }
}

/**
 * The border tiles ([BorderTiles]) of [paths], baked on the overlay's bake thread. The levels
 * drawn at the live zoom and the next level in the zoom's direction are baked for the live view.
 * A newer board's set replaces the shown one once its base tiles and the tiles of the levels drawn
 * now are ready (the level ahead follows after), then the old set is released after two frames;
 * until then the old borders stay. A set for a new size or fit is shown at once: the old tiles
 * would lie in the wrong place.
 */
@Composable
private fun rememberBorderTiles(paths: BorderPaths?, viewport: MapViewport): BorderTileState {
    val density = LocalDensity.current
    val contentW = viewport.fitWidth.roundToInt()
    val contentH = viewport.fitHeight.roundToInt()
    val fit = viewport.fitScale
    val state = remember(viewport) { BorderTileState() }
    val set = remember(paths, contentW, contentH, fit, density) {
        if (paths == null || contentW <= 0 || contentH <= 0) {
            null
        } else {
            val cache = TileCache(maxBytes = BorderTiles.MAX_BYTES, decodeDispatcher = OverlayBakeDispatcher) { key ->
                ImageUpload.upload(BorderTiles.bake(key, paths, fit, contentW, contentH, density))
            }
            BorderTileSet(cache, contentW, contentH, fit, paths)
        }
    }
    // A set replaced before it was shown is released here; a shown one when the next is shown.
    DisposableEffect(set) { onDispose { if (set != null && set !== state.shown) set.cache.clear() } }
    DisposableEffect(state) {
        onDispose {
            state.shown?.cache?.clear()
            state.shown = null
            state.next = null
        }
    }
    LaunchedEffect(set) {
        state.next = set
        if (set == null) return@LaunchedEffect
        val base = BorderTiles.baseKeys(contentW, contentH)
        var last = viewport.zoom
        var direction = 0
        snapshotFlow {
            val zoom = viewport.zoom
            if (zoom > last) direction = 1 else if (zoom < last) direction = -1
            last = zoom
            BorderTiles.wanted(BorderTiles.visibleContent(viewport, contentW, contentH), zoom, direction, contentW, contentH)
        }.collectLatest { keys ->
            val old = state.shown
            if (old !== set) {
                when {
                    // The first set: shown whole, not tile by tile.
                    old == null -> set.cache.request(base + keys, base.toSet())
                    // A new board: shown as soon as the view can be drawn from it, not after the level ahead.
                    old.sameGeometry(set) -> {
                        val drawn = BorderTiles.wanted(BorderTiles.visibleContent(viewport, contentW, contentH), viewport.zoom, 0, contentW, contentH)
                        set.cache.request(base + drawn, base.toSet())
                    }
                }
                state.shown = set
                // Two frames drawn without it: no frame on its way to the screen still uses its pixels.
                if (old != null) try {
                    withFrameNanos {}
                    withFrameNanos {}
                } finally {
                    old.cache.clear()
                }
            }
            set.cache.request(base + keys, base.toSet())
        }
    }
    return state
}

/** The shown overlay set: its tiles of the view, and the base tiles under the rest ([OverlayTiles.drawTiles]). */
@Composable
private fun OverlayLayer(tiles: OverlayTileBoard, viewport: MapViewport, contentW: Int, contentH: Int, fit: Float, modifier: Modifier) {
    Canvas(modifier) {
        val set = tiles.tiles.shown ?: return@Canvas
        // The box has the size of this composition. A set of another size would lie in the wrong place
        // until the swap runs, so it is not drawn before then.
        if (set.contentW != contentW || set.contentH != contentH || set.fit != fit) return@Canvas
        val detail = OverlayTiles.window(viewport, set.contentW, set.contentH)?.keys().orEmpty()
        with(OverlayTiles) { drawTiles(set.cache.tiles, set.base, detail) }
    }
}

/** A unit token to draw: its unit, anchor (map pixels) and power colour. */
private class PieceUnit(val unit: UnitDto, val at: Offset, val colour: Color) {
    /** The unit's province without its coast. */
    val base = unit.province.substringBefore('/')
}

/** Places the names once for the board and its marks, independent of pan and zoom. */
@Composable
private fun rememberSolvedNames(
    model: MapModel,
    board: StateDto,
    names: MapNames?,
    results: ResultsLayer?,
    draft: (() -> DraftOrderPlan)?,
    fit: Float,
    density: Float,
    patterns: Map<String, String>,
): Lazy<BoardNames>? {
    if (names == null) return null
    val japan = model.mapId == "sengoku8"
    val pieces = remember(model, board.units, board.dislodged) {
        boardPieces(model, board.units.map { it.province }, board.dislodged.map { it.province })
    }
    val fitDp = fit / density
    val layout = remember(names, model, pieces, fitDp) {
        val atRest = { ProvinceLabelLayout.atRest(names.placements, pieces, model.width.toFloat(), model.height.toFloat(), fitDp) }
        // Cache the base positions when only an order changes. Japan's geometry caches belong to
        // the same worker as the order-aware pass.
        if (japan) lazy(LazyThreadSafetyMode.NONE, atRest) else lazyOf(atRest())
    }
    val human = board.human
    fun solve(placed: List<LabelPlacement>): BoardNames = when {
        draft != null -> draft().placeNames(placed, pieces, fit, density)
        results != null -> resultNamePlacements(model, placed, pieces, results, fit, density, human, patterns)
        else -> BoardNames(placed)
    }

    if (!japan) return remember(layout, model, pieces, results, draft, fit, density, human, patterns) {
        lazy(LazyThreadSafetyMode.NONE) { solve(layout.value) }
    }

    // Each request owns its result so a cancelled request can never put names on a newer board.
    val built = remember(layout, model, board.gameId, results, draft, fit, density, human, patterns) {
        mutableStateOf<BoardNames?>(null)
    }
    LaunchedEffect(built) {
        built.value = withContext(NamesBakeDispatcher) {
            traced("MapNames.japanBoard") {
                val placed = layout.value
                ensureActive()
                solve(placed)
            }
        }
    }
    return built.value?.let(::lazyOf)
}

/**
 * Names, supply-centre markers and unit tokens, drawn live at the view's zoom in the map content
 * box ([overlayLayers]), with the turn results' [changeRings] around badges over the pieces (under a
 * pick, those of provinces not in [ringsNamed] faded). The names are sprites ([MapNames]): a frame only moves, scales and fades
 * bitmaps, so a pinch shows each name at its fixed map size with its own fade, without a bake.
 * Its own layer keeps the zoom redraws off the static layers below.
 */
@Composable
private fun MapPieces(
    model: MapModel,
    state: StateDto,
    names: MapNames?,
    solvedNames: Lazy<BoardNames>?,
    viewport: MapViewport,
    patterns: Map<String, String>,
    showCentres: Boolean,
    modifier: Modifier,
    changeRings: List<ChangeRing> = emptyList(),
    ringsNamed: Set<String>? = null,
) {
    val ringFade = remember { Paint().apply { alpha = DIMMED_ALPHA } }
    val density = LocalDensity.current
    val tokenPx = with(density) { TOKEN_SIZE.toPx() }
    val markerPx = with(density) { SC_RADIUS.toPx() }
    val units = remember(model, state.units) {
        state.units.mapNotNull { u -> model.unitAnchor(u.province)?.let { PieceUnit(u, it, model.powerColors[u.nation] ?: Color.Gray) } }
    }
    val unitAts = remember(units) { units.map { it.at } }
    val centres = remember(model, state.units, state.supplyCenters, state.human, showCentres) {
        if (showCentres) centrePieces(model, state) else emptyList()
    }
    val dislodged = state.dislodged
    // The tokens that a badge of another unit may reach, drawn again after the badges with their own
    // badges (restackOrder). Found once per board at the farthest zoom, where the pieces reach most.
    val fit0 = viewport.fitScale
    val minZoom = viewport.minZoom
    val restack = remember(units, centres, fit0, minZoom, tokenPx, markerPx) {
        val grow = minZoom.pow(PieceSizes.GROWTH) / minZoom / fit0.coerceAtLeast(1e-6f)
        val badgeOf = centres.filter { it.badge }.associateBy { it.province }
        val badges = units.map { badgeOf[it.base] }
        val radius = FloatArray(units.size) { i -> badges[i]?.let { scBadgeRadius(markerPx * grow, it.own) } ?: 0f }
        restackOrder(units.map { it.at }, radius, tokenPx * grow).map { units[it] to badges[it] }
    }
    // Baked off the main thread (about 10–40 ms on a phone): until it is ready, and while colour-blind
    // marks are baked in, the pieces are drawn as vector paths.
    val stamps = rememberBuilt(model, listOf(model, patterns, tokenPx, markerPx), Dispatchers.Default, onReplaced = { s: MapStamps -> ImageRelease.release(s.image) }) {
        MapStamps.bake(stampKeys(model, patterns), maxOf(tokenPx / 2f, markerPx) * MapViewport.MAX_ZOOM.pow(PieceSizes.GROWTH), ImageUpload.upload)
    }.let { if (it.stale) null else it.content }
    // A name set that arrives while its names are in view fades in rather than popping up whole.
    val namesFade = remember(names) { Animatable(0f) }
    val namesReady by rememberUpdatedState(solvedNames != null)
    LaunchedEffect(namesFade) {
        if (names == null) return@LaunchedEffect
        if (model.mapId == "sengoku8") snapshotFlow { namesReady }.first { it }
        namesFade.animateTo(1f, tween(NAMES_FADE_MS, easing = LinearEasing))
    }
    Canvas(modifier.graphicsLayer()) {
        val fit = viewport.fitScale
        if (fit <= 0f) return@Canvas
        val zoom = viewport.zoom.coerceAtLeast(0.01f)
        val k = 1f / zoom
        val grow = PieceSizes.screenScale(zoom)
        val token = tokenPx * grow
        val markerRadius = markerPx * grow * k
        val visible = viewport.visibleMapRect()
        // A dot that a token or badge would cover is drawn above them, so all centres stay
        // visible. Positions stay in map pixels: the sizes are divided by the fit instead.
        val markers = layerCentres(centres, unitAts, markerRadius / fit, token * k / fit)
        fun drawToken(u: PieceUnit) {
            val mark = patterns[u.unit.nation]
            if (stamps?.draw(this, StampKey(StampKind.Token, u.colour, u.unit.type == "Fleet", mark), u.at * fit, token * k / 2f) != true) {
                drawUnitToken(u.unit.type, u.at * fit, token * k, u.colour, mark)
            }
        }
        fun drawBadge(c: CentrePiece) {
            val fill = model.centreColour(c.owner)
            val at = scBadgeCentre(c.at * fit, token * k)
            if (stamps?.draw(this, StampKey(StampKind.Badge, fill, own = c.own), at, markerRadius) != true) drawScBadge(at, markerRadius, fill, c.own)
        }
        for (layer in overlayLayers()) {
            when (layer) {
                OverlayLayer.MarkersUnder -> markers.under.forEach { drawCentreMark(model, stamps, it, fit, markerRadius) }
                OverlayLayer.ProvinceLabels -> if (names != null && solvedNames != null) drawProvinceNames(names, solvedNames, fit, zoom, visible, namesFade.value, highContrast = model.painted || model.mapId == "sengoku8")
                OverlayLayer.ChangeRings -> drawBadgeRings(changeRings, fit, token * k, markerRadius, zoom, ringsNamed, ringFade)
                OverlayLayer.Tokens -> units.forEach { drawToken(it) }
                OverlayLayer.Badges -> {
                    markers.badges.forEach { drawBadge(it) }
                    // A badge stays under the token of any other unit: such tokens come again, with their badges.
                    restack.forEach { (u, c) ->
                        drawToken(u)
                        if (c != null) drawBadge(c)
                    }
                }
                OverlayLayer.MarkersOver -> markers.over.forEach { drawCentreMark(model, stamps, it, fit, markerRadius) }
                // Dislodged units (Retreat phase): beside the unit that took their place, on a pink disc.
                OverlayLayer.Dislodged -> dislodged.forEach { d ->
                    val at = dislodgedCenter(model, d.province, fit, token * k) ?: return@forEach
                    drawDislodgedToken(d.type, at, token * k, model.powerColors[d.nation] ?: Color.Gray, patterns[d.nation])
                }
            }
        }
    }
}

/** The fill of a centre owned by [owner] (null or a power without a colour: neutral). */
internal fun MapModel.centreColour(owner: String?): Color? = owner?.let { powerColors[it] }

/** Draws the empty-centre dot [c] ([c.at][CentrePiece.at] in map pixels) from its stamp, or as vector paths. */
private fun DrawScope.drawCentreMark(model: MapModel, stamps: MapStamps?, c: CentrePiece, fit: Float, radius: Float) {
    val fill = model.centreColour(c.owner)
    if (stamps?.draw(this, StampKey(StampKind.Mark, fill, own = c.own), c.at * fit, radius) != true) drawScMark(c.at * fit, radius, fill, c.own)
}

/**
 * The stamps of [model]: both unit kinds in every power colour (and gray), with the colour-blind
 * marks of [patterns]; the empty-centre dot and the centre badge in every power colour, with and
 * without the own ring, and neutral.
 */
internal fun stampKeys(model: MapModel, patterns: Map<String, String>): List<StampKey> {
    val tokens = (model.powerColors.entries.map { (n, c) -> c to patterns[n] } + (Color.Gray to null))
        .flatMap { (c, mark) -> listOf(StampKey(StampKind.Token, c, false, mark), StampKey(StampKind.Token, c, true, mark)) }
    val owners = listOf<Pair<Color?, Boolean>>(null to false) + model.powerColors.values.distinct().flatMap { c -> listOf(c to false, c to true) }
    val centres = owners.flatMap { (c, own) -> listOf(StampKey(StampKind.Mark, c, own = own), StampKey(StampKind.Badge, c, own = own)) }
    return tokens + centres
}

/**
 * Draws every province name in [visible] (map pixels) with the names' alpha at [zoom], at its
 * [placements] for this board ([ProvinceLabelLayout.atRest], in the order of [MapNames.placements]):
 * in the form and at the size each placement gives, from the sprite baked for that form at the
 * layout's size. Every name is drawn: one with no clear place stands under the pieces ([NamePlace.Covered]).
 */
private fun DrawScope.drawProvinceNames(names: MapNames, placements: Lazy<BoardNames>, fit: Float, zoom: Float, visible: Rect, fade: Float, highContrast: Boolean) {
    // One alpha for every name ([ProvinceLabelLayout.alpha]): none below its fade band.
    val opacity = if (highContrast) ProvinceLabelLayout.fadeIn(zoom) * 0.96f else ProvinceLabelLayout.alpha(zoom)
    val alpha = opacity * fade
    if (alpha <= MIN_ALPHA) return
    val level = NAME_ZOOMS.indexOfFirst { it >= zoom - 0.001f }.let { if (it < 0) NAME_ZOOMS.lastIndex else it }
    val pages = names.levels[level]
    val labelScale = if (names.placements.firstOrNull()?.request?.stayInside == true) ProvinceLabelLayout.labelScale(zoom) else 1f
    val scale = labelScale / names.rasterZooms[level]
    val board = placements.value
    board.placements.forEachIndexed { i, p ->
        val pin = board.battlePins[p.id]
        val at = p.center
        val h = LINE_EM * p.size
        val reach = names.widths[i] / 2f + h + (pin?.let { (it - at).getDistance() } ?: 0f)
        if (at.x + reach < visible.left || at.x - reach > visible.right || at.y + reach < visible.top || at.y - reach > visible.bottom) return@forEachIndexed
        val sprite = pages.sprites.getOrNull(names.spriteOf(i, p.form)) ?: return@forEachIndexed
        // A seated name may take its smallest size ([LabelPlacement.floor]): its sprite is drawn smaller.
        if (pin != null) drawBattleCallout(p, pin, fit, labelScale, alpha)
        drawSprite(pages, sprite, at * fit, p.angleDeg, scale * p.size / names.bakedSize(i, p.form), alpha)
    }
}

/** The fade-in of a name set that has just been baked. */
private const val NAMES_FADE_MS = 200

/** Draws [sprite] with its pivot on [at] (content pixels), turned by [angle] and scaled by [scale]. */
private fun DrawScope.drawSprite(pages: SpritePages, sprite: LabelSprite, at: Offset, angle: Float, scale: Float, alpha: Float) {
    withTransform({
        translate(at.x, at.y)
        if (angle != 0f) rotate(angle, Offset.Zero)
        scale(scale * sprite.scale, scale * sprite.scale, Offset.Zero)
        translate(-sprite.pivot.x, -sprite.pivot.y)
    }) {
        drawImage(pages.pages[sprite.page], srcOffset = sprite.src, srcSize = sprite.size, dstSize = sprite.size, alpha = alpha.coerceAtMost(1f))
    }
}

/** A dislodged unit and its retreat arrow share a single pink. */
val DislodgedColor = ResultColors.Retreat

/** A displaced unit's national token on the retreat disc with an ink edge. */
fun DrawScope.drawDislodgedToken(type: String, center: Offset, size: Float, fill: Color, mark: String? = null, disc: Color = DislodgedColor) {
    drawCircle(disc, size * PieceSizes.DISLODGED_RADIUS, center)
    drawCircle(MapInk, size * PieceSizes.DISLODGED_RADIUS, center, style = Stroke(width = size * PieceSizes.DISLODGED_STROKE))
    drawUnitToken(type, center, size * 0.76f, fill, mark)
}

/**
 * Where the dislodged unit of [node] is drawn, in content pixels ([fit] content pixels per map
 * pixel), for a token [tokenContentPx] content pixels wide: its unit anchor shifted along
 * [MapModel.dislodgedDirection] by [PieceSizes.DISLODGED_SHIFT] tokens, so it never hides under the
 * attacker's token at any zoom.
 */
fun dislodgedCenter(model: MapModel, node: String, fit: Float, tokenContentPx: Float): Offset? {
    val at = model.unitAnchor(node) ?: return null
    return at * fit + model.dislodgedDirection(node) * (tokenContentPx * PieceSizes.DISLODGED_SHIFT)
}

/** Width in content pixels of a unit token drawn for a view at [zoom] (tokens grow slowly with zoom). */
fun tokenContentPx(tokenPx: Float, zoom: Float): Float = tokenPx * PieceSizes.screenScale(zoom) / zoom

/**
 * The province whose painted badge owns a normal board tap at [point] (content pixels), or
 * null. Only a human's own occupied centre carrying a human fleet can take a tap this way,
 * and only inside the exact paper circle drawn at [scBadgeCentre] with [scBadgeRadius]; a
 * token body that overlaps the circle keeps its own tap, as the pieces' restack draws it.
 */
private fun humanFleetBadgeTapProvince(
    model: MapModel,
    state: StateDto,
    point: Offset,
    fit: Float,
    token: Float,
    markerRadius: Float,
): String? {
    val human = state.human
    if (human.isEmpty()) return null
    val fleets = state.units
        .filter { it.type == "Fleet" && it.nation == human }
        .mapTo(HashSet()) { it.province.substringBefore('/') }
    if (fleets.isEmpty()) return null
    val centres = centrePieces(model, state)
    val badge = centres
        .asSequence()
        .filter { it.badge && it.own && it.province in fleets }
        .mapNotNull { centre ->
            val at = scBadgeCentre(centre.at * fit, token)
            val d = (point - at).getDistance()
            if (d <= scBadgeRadius(markerRadius, centre.own)) centre.province to d else null
        }
        .minByOrNull { it.second } ?: return null
    val badgeProvince = badge.first
    // Abstain when another badge, a free-centre dot drawn over it, or a neighbour's body covers the point.
    for (centre in centres) {
        if (centre.province == badgeProvince) continue
        if (centre.badge) {
            val at = scBadgeCentre(centre.at * fit, token)
            if ((point - at).getDistance() <= scBadgeRadius(markerRadius, centre.own)) return null
        } else {
            val radius = if (centre.own) markerRadius * PieceSizes.MARK_OWN else markerRadius
            if ((point - centre.at * fit).getDistance() <= radius) return null
        }
    }
    val body = state.units.any { u ->
        u.province.substringBefore('/') != badgeProvince &&
            model.unitAnchor(u.province)?.let { (point - it * fit).getDistance() <= token * 0.5f } == true
    }
    if (body) return null
    return badgeProvince
}

private fun line(width: Float) = Stroke(width = width, cap = StrokeCap.Round, join = StrokeJoin.Round)
/** Invisible nodes `unit:<province>` at the unit anchors, for TalkBack, Maestro and tests. */
@Composable
private fun UnitNodes(model: MapModel, units: List<UnitDto>, fit: Float, labels: MapLabelTexts, patterns: Map<String, String>) {
    val half = with(LocalDensity.current) { UNIT_NODE_SIZE.toPx() / 2f }
    units.forEach { u ->
        val at = model.unitAnchor(u.province) ?: return@forEach
        val nation = labels.powers[u.nation] ?: u.nation
        val base = u.province.substringBefore('/')
        val desc = stringResource(if (u.type == "Fleet") Res.string.unit_fleet else Res.string.unit_army, nation, labels.provinces[base] ?: base)
        val mark = patterns[u.nation]
        key(u.province) {
            Box(
                Modifier
                    .offset { IntOffset((at.x * fit - half).roundToInt(), (at.y * fit - half).roundToInt()) }
                    .size(UNIT_NODE_SIZE)
                    .semantics {
                        contentDescription = desc
                        if (mark != null) unitMark = mark
                    }
                    .testTag("unit:$base")
                    .spotTarget("unit:$base"),
            )
        }
    }
}

/**
 * Nodes `unit-dislodged:<province>` (base id) on the dislodged tokens, drawn after the unit
 * nodes so they are never covered. A dislodged token can stick out of a small province, so a
 * semantics click goes to [onDislodged]. Pointer taps use the map's painted-disc hit test,
 * not this accessibility box: only points outside the disc reach the underlying province.
 */
@Composable
private fun DislodgedNodes(
    model: MapModel,
    dislodged: List<DislodgedDto>,
    fit: Float,
    viewport: MapViewport,
    labels: MapLabelTexts,
    patterns: Map<String, String>,
    onDislodged: (String) -> Unit,
) {
    if (dislodged.isEmpty()) return
    val density = LocalDensity.current
    val half = with(density) { UNIT_NODE_SIZE.toPx() / 2f }
    val token = with(density) { TOKEN_SIZE.toPx() }
    NoMinimumTouchTarget {
        dislodged.forEach { d ->
            // No node without an anchor: the offset lambda cannot skip composition, so guard here
            // (a missing anchor must not leave a stray TalkBack node at the map origin).
            model.unitAnchor(d.province) ?: return@forEach
            val base = d.province.substringBefore('/')
            val nation = labels.powers[d.nation] ?: d.nation
            val desc = stringResource(Res.string.unit_dislodged, stringResource(if (d.type == "Fleet") Res.string.unit_fleet else Res.string.unit_army, nation, labels.provinces[base] ?: base))
            val mark = patterns[d.nation]
            key(d.province) {
                Box(
                    Modifier
                        // The live zoom, read in the placement step: the touch box follows the
                        // drawn disc mid-pinch without recomposing the map.
                        .offset {
                            val at = dislodgedCenter(model, d.province, fit, tokenContentPx(token, viewport.zoom.coerceAtLeast(0.01f)))
                                ?: return@offset IntOffset.Zero
                            IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt())
                        }
                        .size(UNIT_NODE_SIZE)
                        .semantics {
                            contentDescription = desc
                            if (mark != null) unitMark = mark
                            onClick { onDislodged(base); true }
                        }
                        .testTag("unit-dislodged:$base"),
                )
            }
        }
    }
}

/** Clickable nodes inside get no 48 dp minimum touch target (on a dense map they would cut each other). */
@Composable
private fun NoMinimumTouchTarget(content: @Composable () -> Unit) {
    val base = LocalViewConfiguration.current
    val noTouchTarget = remember(base) {
        object : ViewConfiguration by base {
            override val minimumTouchTargetSize: DpSize get() = DpSize.Zero
        }
    }
    CompositionLocalProvider(LocalViewConfiguration provides noTouchTarget, content = content)
}

/**
 * Invisible nodes `province:<id>` at the unit anchors (Canvas regions are invisible to
 * TalkBack and Maestro). A node reports `selected` and selects its province on an
 * accessibility click; touches fall through to the map, which hit-tests them.
 *
 * Role.Tab: Compose reports `selected` to UiAutomator only for tabs (other roles become
 * `checked`). No minimum touch target: clickable nodes are otherwise widened to 48 dp for
 * accessibility, and on a dense map the widened nodes cut each other and move off their anchors.
 */
@Composable
private fun ProvinceNodes(model: MapModel, fit: Float, labels: MapLabelTexts, selected: String?, onSelect: (String?) -> Unit) {
    val half = with(LocalDensity.current) { PROVINCE_NODE_SIZE.toPx() / 2f }
    val latest = rememberUpdatedState(onSelect)
    // One lambda for the life of the map: a new one per selection would update all ~75 nodes.
    val select = remember { { id: String -> latest.value(id) } }
    NoMinimumTouchTarget { ProvinceNodeList(model, fit, half, labels, selected, select) }
}

@Composable
private fun ProvinceNodeList(model: MapModel, fit: Float, half: Float, labels: MapLabelTexts, selected: String?, onSelect: (String) -> Unit) {
    model.json.provinces.forEach { p ->
        val at = model.unitAnchor(p.id) ?: return@forEach
        key(p.id) {
            ProvinceNode(p.id, labels.provinces[p.id] ?: p.id, at.x * fit - half, at.y * fit - half, p.id == selected, onSelect)
        }
    }
}

/** One node; it skips recomposition unless its own selection changes. */
@Composable
private fun ProvinceNode(id: String, name: String, left: Float, top: Float, isSelected: Boolean, onSelect: (String) -> Unit) {
    Box(
        Modifier
            .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
            .size(PROVINCE_NODE_SIZE)
            .semantics {
                contentDescription = name
                role = Role.Tab
                this.selected = isSelected
                onClick { onSelect(id); true }
            }
            .testTag("province:$id"),
    )
}

/**
 * Outline and light fill of the selected province. The stroke
 * comes from the live zoom, so it keeps its screen width while a pinch or camera move runs.
 */
@Composable
private fun SelectionHighlight(model: MapModel, selected: String?, viewport: MapViewport, modifier: Modifier) {
    val path = selected?.let { model.provincePaths[it] } ?: return
    // A layer of its own: its zoom frames re-record only the outline.
    Canvas(modifier.graphicsLayer()) {
        val fit = viewport.fitScale
        if (fit <= 0f) return@Canvas
        val width = BorderStrokes.mapPx(BorderStrokes.SELECTION, viewport, density)
        highlightBanks(model, viewport, { it == selected }) {
            drawPath(path, SelectionColor.copy(alpha = 0.28f))
            drawPath(path, MapInk, style = line(width * 1.8f))
            drawPath(path, SelectionColor, style = line(width))
        }
    }
}
