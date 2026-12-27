package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.MapAssets
import io.github.ray.greatpowers.shared.map.MapBackdrop
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.MapView
import io.github.ray.greatpowers.shared.map.MapViewState
import io.github.ray.greatpowers.shared.map.PieceSizes
import io.github.ray.greatpowers.shared.map.drawScMark
import io.github.ray.greatpowers.shared.map.MapViewport
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.tutorial.LocalSpotTargets
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.back
import io.github.ray.greatpowers.shared.resources.bar_centres_of
import io.github.ray.greatpowers.shared.resources.bots_only
import io.github.ray.greatpowers.shared.resources.game_failed
import io.github.ray.greatpowers.shared.resources.game_loading
import io.github.ray.greatpowers.shared.resources.game_over_title
import io.github.ray.greatpowers.shared.resources.hud_hide
import io.github.ray.greatpowers.shared.resources.hud_show
import io.github.ray.greatpowers.shared.resources.map_failed
import io.github.ray.greatpowers.shared.resources.menu
import io.github.ray.greatpowers.shared.resources.menu_home
import io.github.ray.greatpowers.shared.resources.menu_history
import io.github.ray.greatpowers.shared.resources.phase_label
import io.github.ray.greatpowers.shared.resources.rules
import io.github.ray.greatpowers.shared.resources.phase_season_year
import io.github.ray.greatpowers.shared.resources.scores_open
import io.github.ray.greatpowers.shared.resources.settings
import io.github.ray.greatpowers.shared.resources.skip_animation
import kotlinx.coroutines.CancellationException
import org.jetbrains.compose.resources.stringResource

/**
 * True opens every game at zoom 1 (the whole map) instead of the default view: a debug launch
 * extra for UI test flows that tap provinces all over the map (android/maestro/README.md).
 */
val LocalMapOpensAtFit = staticCompositionLocalOf { false }

/** True while [GameScreen] renders its portrait stacked HUD (`maxHeight > maxWidth`). */
val LocalPortraitHud = staticCompositionLocalOf { false }

internal const val PORTRAIT_HEADER_RECT = "portrait-header"
internal val PORTRAIT_LESSON_GAP = 8.dp

/** Leave room for the map and the order controls under the lesson, even on a short screen. */
internal fun portraitLessonMaxHeight(safeHeight: Dp, headerHeight: Dp): Dp {
    val mapAndCard = (safeHeight - headerHeight - PORTRAIT_LESSON_GAP - HudGrid.ROW - 24.dp).coerceAtLeast(0.dp)
    return minOf((safeHeight * 0.48f).coerceIn(220.dp, 380.dp), mapAndCard * 0.58f)
}

/** Focus province ids used to frame the tutorial map clear of its lesson card. */
internal val LocalTutorialFocusProvinces = compositionLocalOf<List<String>> { emptyList() }

/** Upper auto-zoom cap for tutorial framing so manual pinch gestures keep >2x zoom headroom. */
private const val TUTORIAL_MAX_ZOOM = 3.5f

internal sealed interface MapLoad {
    data object Loading : MapLoad
    data class Ready(val model: MapModel) : MapLoad
    data class Failed(val message: String) : MapLoad
}

/** Loads the map of [variant] for a composable; [MapLoad.Loading] until it is parsed. */
@Composable
internal fun rememberMapLoad(variant: String): MapLoad {
    val load by produceState<MapLoad>(MapLoad.Loading, variant) {
        value = try {
            MapLoad.Ready(MapAssets.load(variant))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MapLoad.Failed(e.message.orEmpty())
        }
    }
    return load
}

/**
 * Game mode (architecture §13, variant E): the map fills the whole screen, insets included, and
 * the HUD frame lies on the screen edges over it; its controls keep inside the overlay-safe area. Zoom 1 fits the whole map into the whole screen; a game opens
 * at the default view (cover-width on the human's home centres). The HUD: the 32 dp top bar at the top start
 * (`top-bar`: the power badge, its supply centres and units, the date `phase-label` inside
 * `phase-pill`, the menu button `btn:menu` with the menu `sheet:menu`: Home, Turn history, Rules, Settings),
 * [topAction] in the top row beside the menu in landscape, or below the top bar in portrait,
 * [side] on the end edge under the bar (the unit column and Ready), [sidePanel] beside it (the
 * orders sheet), [bottomLine] at the bottom start (the order line; the skip button during a
 * turn animation; it gives way to an open fan of [fanRows] rows that does not fit above it, one
 * line high while [choosingType]) and
 * [startCard] under the bar at the start ([cardAtEnd]: at the end). With
 * [mirrored] (left-handed) start and end swap. [mapOverlay] lies on the map under the HUD (the
 * order fan); [targetDots] are the labelled target dots on the map, [onTarget] picks one.
 * [onMapTap] sees every tap on the map first (its position in the root) and returns true to
 * consume it (closing a sheet, the second tap of a double tap on a fan button that left).
 * The menu is open when [menuOpen] is true; with [menuOpen] null the screen keeps that state itself.
 * Opening the menu calls [onMenuShown]; [sheetShown] turning true closes the menu. With [scores]
 * the top bar's centre count opens the power scores card ([ScoresCard]), kept like the menu in
 * [scoresOpen]; the card, the menu and the sheet close one another, and hiding the HUD or the end
 * of the game closes it. In the app the card is a dismissable overlay ([Overlay.Scores]): as for
 * the menu, a tap outside it, on the map or on another HUD control, only closes it.
 * With [onHudHidden] the top bar has a hide button: with [hudHidden] the frame is gone but for one
 * restore button, and the order line of a selected unit and the map overlay stay.
 * Every HUD part reports its bounds to [LocalHudRects], and each panel over the map reports
 * itself with [coversMap], so the selection camera frames units in the free map area.
 * [modal] (the Ready confirmation layer, which shows and hides its card itself) lies over the HUD;
 * [coach] (the tutorial's coach mark and spotlight) lies over everything. [results] are the
 * turn results drawn on the map ([io.github.ray.greatpowers.shared.map.ResultMarks]); a tap on
 * them goes to [onResultTap] with the order it hit, and [resultFocus] is the picked one.
 * In portrait the menu sits at the top end and opens below [topAction]. The unit and Ready
 * controls have their own bottom row while [side] is present.
 */
@Composable
fun GameScreen(
    state: GameUiState,
    modifier: Modifier = Modifier,
    selected: String? = null,
    onSelect: (String?) -> Unit = {},
    onSelectDislodged: (String) -> Unit = onSelect,
    targets: Set<String> = emptySet(),
    orders: List<List<String>> = emptyList(),
    onHome: (() -> Unit)? = null,
    onRules: ((String) -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    onHistory: (() -> Unit)? = null,
    animReports: List<io.github.ray.greatpowers.shared.model.PhaseReportDto>? = null,
    animAfter: StateDto? = null,
    animClockMs: () -> Int = { 0 },
    animFrozenMs: Int? = null,
    onAnimFinished: () -> Unit = {},
    menuOpen: Boolean? = null,
    onMenuOpen: (Boolean) -> Unit = {},
    scores: Boolean = false,
    scoresOpen: Boolean? = null,
    onScoresOpen: (Boolean) -> Unit = {},
    sheetShown: Boolean = false,
    onMenuShown: () -> Unit = {},
    hudHidden: Boolean = false,
    onHudHidden: ((Boolean) -> Unit)? = null,
    centerCard: (@Composable () -> Unit)? = null,
    targetDots: Map<String, String> = emptyMap(),
    onTarget: (String, androidx.compose.ui.geometry.Offset?) -> Unit = { _, _ -> },
    targetsAccessible: Boolean = true,
    reach: io.github.ray.greatpowers.shared.orders.EnemyReach? = null,
    convoyOnly: Set<String> = emptySet(),
    targetConvoy: Map<String, String> = emptyMap(),
    onMapTap: (androidx.compose.ui.geometry.Offset) -> Boolean = { false },
    mapOverlay: (@Composable (MapModel, MapViewport) -> Unit)? = null,
    startCard: (@Composable () -> Unit)? = null,
    cardAtEnd: Boolean = false,
    bottomLine: (@Composable () -> Unit)? = null,
    fanRows: Int = 0,
    choosingType: Boolean = false,
    side: (@Composable () -> Unit)? = null,
    sidePanel: (@Composable () -> Unit)? = null,
    mirrored: Boolean = false,
    modal: (@Composable () -> Unit)? = null,
    coach: (@Composable () -> Unit)? = null,
    results: io.github.ray.greatpowers.shared.map.ResultsLayer? = null,
    resultFocus: io.github.ray.greatpowers.shared.map.ResultFocus? = null,
    topAction: (@Composable () -> Unit)? = null,
    resultPhase: PhaseDto? = null,
    onResultTap: ((Int?) -> Unit)? = null,
) {
    var localMenu by remember { mutableStateOf(false) }
    val menuShown = menuOpen ?: localMenu
    var localScores by remember { mutableStateOf(false) }
    // A finished game has no count to open it from, and its results and game-over card need the taps.
    val finished = (state as? GameUiState.Ready)?.game?.finished == true
    val scoresShown = scores && !hudHidden && !finished && (scoresOpen ?: localScores)
    val setScores: (Boolean) -> Unit = {
        if (scoresOpen == null) localScores = it else onScoresOpen(it)
    }
    val setMenu: (Boolean) -> Unit = {
        if (it) onMenuShown()
        if (it && scoresShown) setScores(false)
        if (menuOpen == null) localMenu = it else onMenuOpen(it)
    }
    // The menu and the orders sheet close one another.
    LaunchedEffect(sheetShown) { if (sheetShown && menuShown) setMenu(false) }
    LaunchedEffect(menuShown) { if (menuShown && sheetShown) onMenuShown() }
    // The scores card takes turns with them the same way; hidden, the HUD takes it along.
    LaunchedEffect(sheetShown) { if (sheetShown && scoresShown) setScores(false) }
    LaunchedEffect(hudHidden, finished) { if ((hudHidden || finished) && (scoresOpen ?: localScores)) setScores(false) }
    val toggleScores: () -> Unit = {
        if (scoresShown) {
            setScores(false)
        } else {
            if (menuShown) setMenu(false)
            onMenuShown()
            setScores(true)
        }
    }
    val hudRects = remember { HudRects() }
    CompositionLocalProvider(LocalHudRects provides hudRects) {
    Box(modifier.fillMaxSize().background(MapBackdrop).testTag("screen:game")) {
        when (state) {
            GameUiState.Idle, GameUiState.Loading -> Centered {
                CircularProgressIndicator()
                Text(stringResource(Res.string.game_loading))
            }
            is GameUiState.Failed -> Centered {
                // A refused save (damaged file, future version) shows its error here, with a way back.
                Text(stringResource(Res.string.game_failed, state.message), modifier = Modifier.testTag("game-error"))
                if (onHome != null) {
                    TextButton(onClick = onHome, modifier = Modifier.heightIn(min = 48.dp).testTag("btn:back")) {
                        Text(stringResource(Res.string.back))
                    }
                }
            }
            is GameUiState.Ready -> {
                val load = rememberMapLoad(state.game.variant)
                ProvideProvinceNames((load as? MapLoad.Ready)?.model) {
                when (val l = load) {
                    MapLoad.Loading -> Centered { CircularProgressIndicator() }
                    is MapLoad.Failed -> Centered { Text(stringResource(Res.string.map_failed, l.message)) }
                    is MapLoad.Ready -> {
                        // A new viewport per game: each game opens at its own default view.
                        val atFit = LocalMapOpensAtFit.current
                        val spots = LocalSpotTargets.current
                        val tutorialFocus = LocalTutorialFocusProvinces.current
                        val tutorialCamera = spots != null || tutorialFocus.isNotEmpty()
                        val viewport = remember(l.model, state.game.gameId, state.game.human, atFit) {
                            MapViewport(
                                l.model.width, l.model.height, if (atFit) null else l.model.defaultFocus(state.game.human),
                                table = true, adaptToRotation = !tutorialCamera,
                            )
                        }
                        if (spots != null) SideEffect { spots.viewport = viewport }
                        val density = LocalDensity.current
                        val layoutDirection = LocalLayoutDirection.current
                        val safeInsets = WindowInsets.overlaySafe
                        val viewportWidth = viewport.viewWidth
                        val viewportHeight = viewport.viewHeight
                        val portraitWindow = viewportHeight > viewportWidth
                        val portraitHeader = hudRects.rects[PORTRAIT_HEADER_RECT]?.height
                        val portraitRail = hudRects.rects["rail"]?.height
                        val openingRotation = viewport.openingRotation
                        var framedOpening by remember(viewport) { mutableStateOf<Long?>(null) }
                        val pieces = remember(l.model, state.game.units, state.game.dislodged) {
                            (state.game.units.map { it.province } + state.game.dislodged.map { it.province })
                                .mapNotNull(l.model::unitAnchor)
                        }
                        val openingPieces = remember(l.model, state.game.units, state.game.human) {
                            state.game.units.filter { it.nation == state.game.human }.mapNotNull { l.model.unitAnchor(it.province) }
                        }
                        LaunchedEffect(viewport, viewportWidth, viewportHeight, portraitHeader, portraitRail, openingRotation,
                            hudHidden, tutorialCamera, pieces, openingPieces, density, safeInsets, side != null) {
                            // A layout can run before this effect. Use the same measured size
                            // for orientation and readiness, then wait for its HUD.
                            if (viewportWidth <= 0f || viewportHeight <= 0f ||
                                viewportWidth != viewport.viewWidth || viewportHeight != viewport.viewHeight
                            ) return@LaunchedEffect
                            if (!portraitWindow || tutorialCamera || hudHidden) {
                                viewport.setPortraitPan(0f, 0f, emptyList(), 0f)
                                if (!portraitWindow) framedOpening = openingRotation
                                return@LaunchedEffect
                            }
                            if (portraitHeader == null || (side != null && portraitRail == null)) return@LaunchedEffect
                            val bottom = portraitRail ?: safeInsets.getBottom(density).toFloat()
                            val reach = with(density) {
                                (PieceSizes.TOKEN_DP * maxOf(PieceSizes.REACH_MARK, PieceSizes.REACH_BADGE) + 2f).dp.toPx()
                            }
                            viewport.setPortraitPan(portraitHeader, bottom, pieces, reach)
                            if (framedOpening != openingRotation) {
                                framedOpening = openingRotation
                                if (!atFit) viewport.clearPortraitOpening(openingPieces)
                            }
                        }
                        val tutorialHeaderHeight = if (tutorialFocus.isNotEmpty() && portraitWindow) {
                            hudRects.rects[PORTRAIT_HEADER_RECT]?.height
                        } else null
                        LaunchedEffect(tutorialFocus, viewport, viewport.viewWidth, viewport.viewHeight, tutorialHeaderHeight) {
                            if (tutorialFocus.isEmpty() || viewport.viewWidth <= 0f || viewport.viewHeight <= 0f) return@LaunchedEffect
                            if (portraitWindow && tutorialHeaderHeight == null) return@LaunchedEffect
                            val model = l.model
                            val scAnchors = model.scAnchors()
                            val points = buildList {
                                for (raw in tutorialFocus) {
                                    val id = raw.lowercase()
                                    val base = id.substringBefore('/')
                                    val unit = model.unitAnchor(id)
                                    val sc = scAnchors[base]
                                    if (unit != null) add(unit)
                                    if (sc != null) add(sc)
                                    if (unit == null && sc == null) {
                                        model.provincePaths.entries
                                            .firstOrNull { it.key.equals(base, ignoreCase = true) }
                                            ?.value?.getBounds()?.center?.let(::add)
                                    }
                                }
                            }
                            if (points.isEmpty()) return@LaunchedEffect
                            var minX = Float.MAX_VALUE
                            var maxX = Float.MIN_VALUE
                            var minY = Float.MAX_VALUE
                            var maxY = Float.MIN_VALUE
                            for (p in points) {
                                if (p.x < minX) minX = p.x
                                if (p.x > maxX) maxX = p.x
                                if (p.y < minY) minY = p.y
                                if (p.y > maxY) maxY = p.y
                            }
                            val rawW = (maxX - minX).coerceAtLeast(1f)
                            val rawH = (maxY - minY).coerceAtLeast(1f)
                            val bboxW = rawW * 1.4f
                            val bboxH = rawH * 1.4f
                            val focusX = (minX + maxX) / 2f
                            val focusY = (minY + maxY) / 2f
                            val viewW = viewport.viewWidth
                            val viewH = viewport.viewHeight
                            val fit = viewport.fitScale
                            if (fit <= 0f) return@LaunchedEffect
                            val insetLeft = safeInsets.getLeft(density, layoutDirection).toFloat()
                            val insetRight = safeInsets.getRight(density, layoutDirection).toFloat()
                            val insetTop = safeInsets.getTop(density).toFloat()
                            val insetBottom = safeInsets.getBottom(density).toFloat()
                            val safeLeft: Float
                            val safeRight: Float
                            val safeTop: Float
                            val safeBottom: Float
                            with(density) {
                                if (tutorialHeaderHeight != null) {
                                    val safeHeightDp = (viewH - insetTop - insetBottom).toDp()
                                    val header = (tutorialHeaderHeight - insetTop).coerceAtLeast(0f).toDp()
                                    val cardMaxH = portraitLessonMaxHeight(safeHeightDp, header)
                                    safeLeft = insetLeft + 12.dp.toPx()
                                    safeRight = (viewW - insetRight - 12.dp.toPx()).coerceAtLeast(safeLeft + 1f)
                                    safeTop = tutorialHeaderHeight + (PORTRAIT_LESSON_GAP + cardMaxH + 8.dp).toPx()
                                    safeBottom = (viewH - insetBottom - HudGrid.ROW.toPx() - 12.dp.toPx()).coerceAtLeast(safeTop + 1f)
                                } else {
                                    safeLeft = (insetLeft + (12.dp + 330.dp + 12.dp).toPx()).coerceAtMost(viewW * 0.6f)
                                    safeRight = (viewW - insetRight - HudGrid.RAIL.toPx() - 12.dp.toPx()).coerceAtLeast(safeLeft + 1f)
                                    safeTop = (insetTop + (HudGrid.BAR + 12.dp).toPx()).coerceAtMost(viewH * 0.3f)
                                    safeBottom = (viewH - insetBottom - 12.dp.toPx()).coerceAtLeast(safeTop + 1f)
                                }
                            }
                            val freeW = (safeRight - safeLeft).coerceAtLeast(1f)
                            val freeH = (safeBottom - safeTop).coerceAtLeast(1f)
                            val targetZoom = minOf(freeW / (bboxW * fit), freeH / (bboxH * fit), TUTORIAL_MAX_ZOOM)
                                .coerceIn(viewport.minZoom, MapViewport.MAX_ZOOM)
                            val scale = fit * targetZoom
                            val targetX = (safeLeft + safeRight) / 2f - focusX * scale
                            val targetY = (safeTop + safeBottom) / 2f - focusY * scale
                            val needed = viewport.slackUsed(MapViewState(targetZoom, targetX, targetY, fit))
                            viewport.slack = needed
                            viewport.moveTo(targetZoom, targetX, targetY)
                            viewport.settle()
                        }
                        // A tap on the map outside the scores card closes it alone.
                        val mapTap by rememberUpdatedState({ at: androidx.compose.ui.geometry.Offset -> if (scoresShown) { setScores(false); true } else onMapTap(at) })
                        // Kept across recompositions: a new `composed` chain would recompose the whole map.
                        val mapModifier = remember {
                            // The map's place in the root, so a tap reports root coordinates like a panel tap.
                            val origin = floatArrayOf(0f, 0f)
                            Modifier.fillMaxSize()
                                .onGloballyPositioned { val p = it.positionInRoot(); origin[0] = p.x; origin[1] = p.y }
                                .dismissTaps { mapTap(it + androidx.compose.ui.geometry.Offset(origin[0], origin[1])) }
                        }
                        MapView(
                            l.model, state.game,
                            mapModifier,
                            viewport = viewport,
                            selected = selected, onSelect = onSelect, onSelectDislodged = onSelectDislodged,
                            targets = targets, orders = orders,
                            animReports = animReports, animAfter = animAfter, animClockMs = animClockMs, animFrozenMs = animFrozenMs,
                            onAnimFinished = onAnimFinished,
                            targetDots = targetDots, onTarget = onTarget, targetsAccessible = targetsAccessible,
                            results = results,
                            resultFocus = resultFocus,
                            onResultTap = onResultTap,
                            reach = reach,
                            convoyOnly = convoyOnly,
                            targetConvoy = targetConvoy,
                        )
                        mapOverlay?.invoke(l.model, viewport)
                    }
                }
                if (centerCard != null) {
                    Box(Modifier.fillMaxSize().overlaySafePadding().padding(16.dp), contentAlignment = Alignment.Center) { centerCard() }
                }
                Hud(
                    state.game, state.soloScs, onHome, onRules, onSettings, onHistory,
                    powerColor = (load as? MapLoad.Ready)?.model?.powerColors?.get(state.game.human),
                    skip = if (animReports != null) onAnimFinished else null,
                    menuShown = menuShown, setMenu = setMenu,
                    hidden = hudHidden,
                    onHide = onHudHidden?.let { set -> { hide: Boolean -> if (hide) { setMenu(false); setScores(false) }; set(hide) } },
                    startCard = startCard, cardAtEnd = cardAtEnd, bottomLine = bottomLine, fanRows = fanRows, choosingType = choosingType, side = side, sidePanel = sidePanel, mirrored = mirrored,
                    onScores = if (scores) toggleScores else null,
                    scoresCard = if (scoresShown) {
                        { m -> ScoresCard(state.game, state.powers, state.soloScs, (load as? MapLoad.Ready)?.model?.powerColors.orEmpty(), m) }
                    } else {
                        null
                    },
                    topAction = topAction,
                    resultPhase = resultPhase,
                )
                modal?.invoke()
                // The coach mark fades in and out (VAL-UI-026); while it leaves it shows its last content.
                val lastCoach = remember { arrayOfNulls<@Composable () -> Unit>(1) }
                if (coach != null) lastCoach[0] = coach
                AnimatedVisibility(coach != null, enter = fadeIn(Motion.enter()), exit = fadeOut(Motion.exit())) {
                    (coach ?: lastCoach[0])?.invoke()
                }
                }
            }
        }
    }
    }
}

@Composable
private fun Hud(
    game: StateDto,
    soloScs: Int?,
    onHome: (() -> Unit)?,
    onRules: ((String) -> Unit)?,
    onSettings: (() -> Unit)?,
    onHistory: (() -> Unit)?,
    powerColor: Color?,
    skip: (() -> Unit)?,
    menuShown: Boolean,
    setMenu: (Boolean) -> Unit,
    hidden: Boolean,
    onHide: ((Boolean) -> Unit)?,
    startCard: (@Composable () -> Unit)?,
    cardAtEnd: Boolean,
    bottomLine: (@Composable () -> Unit)?,
    fanRows: Int,
    choosingType: Boolean,
    side: (@Composable () -> Unit)?,
    sidePanel: (@Composable () -> Unit)?,
    mirrored: Boolean,
    onScores: (() -> Unit)? = null,
    scoresCard: (@Composable (Modifier) -> Unit)? = null,
    topAction: (@Composable () -> Unit)? = null,
    resultPhase: PhaseDto?,
) {
    // The compact frame on the screen edges: the rail on the end edge (menu, unit column, Ready)
    // from the top edge to the bottom edge, the top bar at the start of the top edge, the order
    // line at the start of the bottom edge while a unit is selected. Each panel's glass reaches
    // the screen edges it touches and pads its controls by the overlay-safe inset there
    // ([EdgePad]). Hidden, only the restore button stays in the rail's corner; the order line is
    // the selected unit's and stays.
    val density = LocalDensity.current
    val safe = WindowInsets.overlaySafe
    val left = with(density) { safe.getLeft(this, LayoutDirection.Ltr).toDp() }
    val right = with(density) { safe.getRight(this, LayoutDirection.Ltr).toDp() }
    val top = with(density) { safe.getTop(this).toDp() }
    val bottom = with(density) { safe.getBottom(this).toDp() }
    // The visible bars alone on the sides: the top bar and the order line keep the cutout inset
    // only when the cutout lies in their band of the edge.
    val bars = WindowInsets.systemBars
    val barLeft = with(density) { bars.getLeft(this, LayoutDirection.Ltr).toDp() }
    val barRight = with(density) { bars.getRight(this, LayoutDirection.Ltr).toDp() }
    val cutouts = cutoutRects
    // The rail's edge and the far edge: right and left, mirrored left and right.
    val endPad = if (mirrored) EdgePad(left = left) else EdgePad(right = right)
    val startPad = if (mirrored) EdgePad(right = right) else EdgePad(left = left)
    val start = if (mirrored) Alignment.TopEnd else Alignment.TopStart
    val end = if (mirrored) Alignment.TopStart else Alignment.TopEnd
    val bottomStart = if (mirrored) Alignment.BottomEnd else Alignment.BottomStart
    BoxWithConstraints(Modifier.fillMaxSize()) {
    val screenWidth = maxWidth
    val screenHeight = maxHeight
    val portrait = screenHeight > screenWidth
    /** [startPad] where a cutout lies in the rows from [from] to [to], else the bars' inset alone. */
    fun startPadIn(from: Dp, to: Dp): EdgePad = with(density) {
        if (cutouts.inBand(from.toPx(), to.toPx(), left = !mirrored, width = screenWidth.toPx())) startPad
        else if (mirrored) EdgePad(right = minOf(barRight, right)) else EdgePad(left = minOf(barLeft, left))
    }
    if (portrait) {
        val hasBottomBar = !hidden && side != null
        val sidePanelBelow = !hidden && sidePanel != null
        val endOnLeft = mirrored != (LocalLayoutDirection.current == LayoutDirection.Rtl)
        val portraitEndPad = if (endOnLeft) EdgePad(left = left) else EdgePad(right = right)
        CompositionLocalProvider(LocalPortraitHud provides true) {
            Column(Modifier.fillMaxSize()) {
                // Top band: TopBar + optional topAction stacked cleanly below it so neither is crushed.
                if (!hidden) {
                    Column(Modifier.fillMaxWidth().hudRect(PORTRAIT_HEADER_RECT)) {
                        PortraitTopBar(
                            game, soloScs, powerColor, mirrored, EdgePad(left = left, top = top, right = right),
                            onHide = if (skip == null) onHide?.let { { it(true) } } else null,
                            onScores = onScores,
                            resultPhase = resultPhase,
                            onMenu = onHome?.let { { setMenu(!menuShown) } },
                        )
                        if (topAction != null) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(PaddingValues.Absolute(
                                        left = left + HudGrid.GAP,
                                        right = right + HudGrid.GAP,
                                        top = 4.dp,
                                    ))
                                    .hudRect("top-action")
                                    .coversMap(),
                            ) { topAction() }
                        }
                    }
                }
                // The menu opens at the top of the map band, below the header and chat.
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val mapPad = EdgePad(
                        left = left,
                        right = right,
                        top = if (hidden) top else 0.dp,
                        bottom = if (hasBottomBar || sidePanelBelow) 0.dp else bottom,
                    )
                    val cardMaxW = minOf(340.dp, (maxWidth - left - right - 16.dp).coerceAtLeast(0.dp))
                    val cardMaxH = (maxHeight * 0.55f).coerceAtLeast(0.dp)
                    if (!hidden) {
                        if (cardMaxW >= 80.dp) {
                            Box(Modifier.fillMaxSize().padding(PaddingValues.Absolute(left = left, right = right))) {
                                if (startCard != null) {
                                    val atEnd = cardAtEnd != mirrored
                                    Box(
                                        Modifier
                                            .align(if (atEnd) Alignment.TopEnd else Alignment.TopStart)
                                            .padding(HudGrid.GAP)
                                            .widthIn(max = cardMaxW)
                                            .heightIn(max = cardMaxH)
                                            .hudRect("start-card")
                                            .coversMap(),
                                    ) { startCard() }
                                }
                                scoresCard?.invoke(
                                    Modifier
                                        .align(if (mirrored) Alignment.TopEnd else Alignment.TopStart)
                                        .padding(HudGrid.GAP)
                                        .widthIn(max = cardMaxW)
                                        .heightIn(max = cardMaxH)
                                        .reportOverlayBounds(Overlay.Scores)
                                        .hudRect("scores-card")
                                        .coversMap(),
                                )
                            }
                        }
                    } else if (onHide != null) {
                        RestoreButton(portraitEndPad.copy(top = top), mirrored, Modifier.align(end)) { onHide(false) }
                    }
                    val line: (@Composable () -> Unit)? = if (skip != null) {
                        { SkipButton(skip, mirrored) }
                    } else {
                        bottomLine
                    }
                    if (line != null) {
                        val linePad = EdgePad(left = mapPad.left, right = mapPad.right, bottom = mapPad.bottom)
                        Box(
                            Modifier
                                .align(bottomStart)
                                .fillMaxWidth()
                                .heightIn(max = (maxHeight * 0.65f).coerceAtLeast(0.dp)),
                            contentAlignment = bottomStart,
                        ) {
                            CompositionLocalProvider(LocalEdgePad provides linePad) { line() }
                        }
                    }
                    if (!hidden && onHome != null) {
                        Box(Modifier.fillMaxSize().padding(mapPad.values())) {
                            MenuPopup(
                                menuShown,
                                Modifier.align(end).padding(top = HudGrid.GAP),
                                endOnLeft,
                                portrait = true,
                                onHome = { setMenu(false); onHome() },
                                onRules = onRules?.let { { setMenu(false); it(game.variant) } },
                                onSettings = onSettings?.let { { setMenu(false); it() } },
                                onHistory = onHistory?.let { { setMenu(false); it() } },
                            )
                        }
                    }
                }
                // Dock the orders sheet above the unit and Ready controls.
                if (!hidden && sidePanel != null) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(PaddingValues.Absolute(left = left, right = right, bottom = if (hasBottomBar) 0.dp else bottom))
                            .heightIn(max = (screenHeight * 0.42f).coerceAtLeast(0.dp))
                            .hudRect("side-panel")
                            .coversMap(),
                    ) { sidePanel() }
                }
                if (!hidden && side != null) {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = HudGrid.ROW).hudRect("rail").coversMap().testTag("rail"),
                        contentAlignment = Alignment.Center,
                    ) {
                        CompositionLocalProvider(LocalEdgePad provides EdgePad(left = left, right = right, bottom = bottom)) { side() }
                    }
                }
            }
        }
    } else {
    Row(Modifier.fillMaxSize()) {
        val rail: @Composable () -> Unit = {
            if (!hidden && (onHome != null || side != null)) {
                Column(Modifier.fillMaxHeight().width(IntrinsicSize.Max).hudRect("rail").testTag("rail")) {
                    if (onHome != null) MenuButton(endPad.copy(top = top), onClick = { setMenu(!menuShown) })
                    if (side != null) {
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            CompositionLocalProvider(LocalEdgePad provides endPad.copy(top = if (onHome == null) top else 0.dp, bottom = bottom)) { side() }
                        }
                    }
                }
            }
        }
        if (mirrored) rail()
        // The map side: its far edge, top and bottom are screen edges; its rail side is not.
        val farPad = startPad.copy(top = top, bottom = bottom)
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            // The top row's height (the bar, the top action, or the hide button's tap cell below it), inset included.
            var topRow by remember { mutableStateOf(0.dp) }
            val actionRoom = if (topAction == null) 0.dp else minOf(maxWidth * .30f, 168.dp)
            // The bottom line's height (two lines of text at large sizes, or its tabs), inset included.
            var lineRow by remember { mutableStateOf(0.dp) }
            if (!hidden) {
                TopBar(
                    game, soloScs, powerColor, mirrored, startPadIn(0.dp, maxOf(topRow, top + HudGrid.ROW)).copy(top = top),
                    // Not during a turn animation: hidden, its skip button would be gone too.
                    onHide = if (skip == null) onHide?.let { { it(true) } } else null,
                    onScores = onScores,
                    resultPhase = resultPhase,
                    modifier = Modifier.align(start).widthIn(max = (maxWidth - actionRoom).coerceAtLeast(0.dp))
                        .onSizeChanged { topRow = with(density) { it.height.toDp() } },
                )
                if (topAction != null) {
                    Box(
                        Modifier.align(end).widthIn(max = actionRoom)
                            .padding(top = top, end = if (mirrored) 0.dp else HudGrid.GAP, start = if (mirrored) HudGrid.GAP else 0.dp)
                            .hudRect("top-action").coversMap(),
                    ) { topAction() }
                }
                // Floating parts keep inside the overlay-safe area, the menu and the orders sheet
                // under the top row (the bar and its hide button's tap cell).
                BoxWithConstraints(Modifier.fillMaxSize().padding(farPad.values())) {
                    val underTop = Modifier.padding(top = maxOf(HudGrid.ROW, topRow - top))
                    if (sidePanel != null) {
                        Box(
                            Modifier
                                .align(end)
                                .then(underTop)
                                // It stays on its half of the screen: the centre is the map's.
                                .width(minOf(SHEET_WIDTH, screenWidth * 0.42f, maxWidth - screenWidth / 2).coerceAtLeast(0.dp))
                                // Above the order line and its tabs.
                                .heightIn(
                                    max = (
                                        maxHeight - maxOf(HudGrid.ROW, topRow - top) -
                                            if (bottomLine != null) maxOf(HudGrid.ROW, lineRow - bottom) + HudGrid.GAP else 0.dp
                                        ).coerceAtLeast(HudGrid.ROW),
                                ),
                        ) { sidePanel() }
                    }
                    if (startCard != null) {
                        val atEnd = cardAtEnd != mirrored
                        Box(
                            Modifier
                                .align(if (atEnd) Alignment.TopEnd else Alignment.TopStart)
                                .padding(top = HudGrid.ROW + HudGrid.GAP, start = HudGrid.GAP, end = HudGrid.GAP)
                                .widthIn(max = minOf(if (cardAtEnd) 240.dp else 320.dp, maxWidth * 0.4f))
                                .heightIn(max = (maxHeight - HudGrid.ROW - HudGrid.GAP * 2).coerceAtLeast(120.dp))
                                .hudRect("start-card")
                                .coversMap(),
                        ) { startCard() }
                    }
                    // Under the top row on its side, over the start card, above the bottom line (or
                    // Skip); it scrolls when taller than its room.
                    val lineRoom = if (skip != null || bottomLine != null) maxOf(HudGrid.ROW, lineRow - bottom) + HudGrid.GAP else 0.dp
                    scoresCard?.invoke(
                        Modifier
                            .align(start)
                            .then(underTop)
                            .padding(top = HudGrid.GAP)
                            // At most 45 % of the map beside the rail, so the map stays in view, but
                            // 300 dp where the map is narrow (the short screen at large text).
                            .widthIn(max = maxOf(maxWidth * 0.45f, minOf(300.dp, maxWidth)))
                            .heightIn(max = (maxHeight - maxOf(HudGrid.ROW, topRow - top) - HudGrid.GAP - lineRoom).coerceAtLeast(HudGrid.ROW))
                            .reportOverlayBounds(Overlay.Scores)
                            .hudRect("scores-card")
                            .coversMap(),
                    )
                    if (onHome != null) {
                        MenuPopup(
                            menuShown,
                            Modifier.align(end).then(underTop),
                            mirrored,
                            onHome = { setMenu(false); onHome() },
                            onRules = onRules?.let { { setMenu(false); it(game.variant) } },
                            onSettings = onSettings?.let { { setMenu(false); it() } },
                            onHistory = onHistory?.let { { setMenu(false); it() } },
                        )
                    }
                }
            } else if (onHide != null) {
                RestoreButton(endPad.copy(top = top), mirrored, Modifier.align(end)) { onHide(false) }
            }
            // Skip shows also while hidden: a hide tapped during the Advance must not take it away.
            // While the fan is open, the line gives way to it when the fan's [fanRows] rows do not
            // fit between the top row and the line at its tallest for this text size (very large
            // text on a short screen). Decided from the layout alone, never from the line's
            // current height, so it does not flicker; the fan's buttons offer the cancel then.
            val lineHeight = with(density) { HudText.body.lineHeight.toDp() }
            val lineLines = orderLineLines(density.fontScale, choosingType)
            val tallestLine = maxOf(HudGrid.ROW, HudGrid.LINE, lineHeight * lineLines) + bottom
            val band = maxHeight - (if (hidden) top else maxOf(top, topRow)) - tallestLine - FAN_MARGIN * 2
            val lineGivesWay = fanRows > 0 && band < HudGrid.ROW * fanRows
            val line: (@Composable () -> Unit)? = if (skip != null) {
                { SkipButton(skip, mirrored) }
            } else if (lineGivesWay) {
                null
            } else {
                bottomLine
            }
            if (line != null) {
                // Hidden, the line keeps clear of the restore button's column.
                val room = if (hidden && onHide != null) maxWidth - HudGrid.ROW - HudGrid.GAP - (if (mirrored) left else right) else maxWidth
                // Without the rail beside it (hidden), the line's rail side is no screen edge either.
                // It stays below the top row: a tall card above it (the turn results') yields.
                val below = maxHeight - (if (hidden) top else maxOf(top + HudGrid.ROW, topRow)) - HudGrid.GAP
                Box(
                    Modifier.align(bottomStart).widthIn(max = room).heightIn(max = below.coerceAtLeast(HudGrid.ROW))
                        .onSizeChanged { lineRow = with(density) { it.height.toDp() } },
                ) {
                    val linePad = startPadIn(screenHeight - maxOf(lineRow, tallestLine), screenHeight)
                    CompositionLocalProvider(LocalEdgePad provides linePad.copy(bottom = bottom)) { line() }
                }
            }
        }
        if (!mirrored) rail()
    }
    }
    }
}

/** Widest the orders sheet beside the rail gets. */
private val SHEET_WIDTH = 320.dp

/** The order fan's margin from the HUD panels and the safe area's edges (its SAFE_MARGIN). */
private val FAN_MARGIN = 8.dp

/** The rounded corner of a frame panel at the start of an edge: the one towards the map. */
internal fun innerCorner(top: Boolean, mirrored: Boolean): RoundedCornerShape = when {
    top && !mirrored -> RoundedCornerShape(bottomEnd = HudGrid.RADIUS)
    top -> RoundedCornerShape(bottomStart = HudGrid.RADIUS)
    !mirrored -> RoundedCornerShape(topEnd = HudGrid.RADIUS)
    else -> RoundedCornerShape(topStart = HudGrid.RADIUS)
}

/** Skip of a turn animation, in the order line's place: a [HudGrid.ROW] tall button on the bottom edge. */
@Composable
private fun SkipButton(onClick: () -> Unit, mirrored: Boolean) {
    val pad = LocalEdgePad.current
    val shape = innerCorner(top = false, mirrored)
    Glass(Modifier.coversMap(), shape = shape) {
        Box(
            Modifier
                // The dark glass alone is too close to the sea (2.3:1); the gold ring holds 3:1 there.
                .border(BorderStroke(1.5.dp, Palette.Gold), shape)
                .padding(pad.values())
                .heightIn(min = HudGrid.ROW)
                .hudRect("btn:skip-anim")
                .clickable(role = Role.Button, onClick = onClick)
                .testTag("btn:skip-anim")
                .padding(horizontal = HudGrid.PAD),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(Res.string.skip_animation), style = HudText.bodyBold, color = Palette.Gold, maxLines = 1) }
    }
}

/** The phase and facts sit in one column. Their height is independent of the menu and eye cells. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortraitTopBar(
    game: StateDto,
    soloScs: Int?,
    powerColor: Color?,
    mirrored: Boolean,
    pad: EdgePad,
    onHide: (() -> Unit)?,
    onScores: (() -> Unit)?,
    resultPhase: PhaseDto?,
    onMenu: (() -> Unit)?,
) {
    val hasCounts = game.human.isNotEmpty() && !game.finished
    val centresText = if (hasCounts) centreCountText(game, soloScs) else ""
    val label = topBarPhaseText(game, resultPhase)
    val controls: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val menu: @Composable () -> Unit = {
                if (onMenu != null) {
                    PortraitTopControl("btn:menu", stringResource(Res.string.menu), onMenu) {
                        AppIconView(AppIcon.Menu, Palette.Text, Modifier.size(24.dp))
                    }
                }
            }
            val eye: @Composable () -> Unit = {
                if (onHide != null) {
                    PortraitTopControl("btn:hide-hud", stringResource(Res.string.hud_hide), onHide) {
                        PortraitHideIcon()
                    }
                }
            }
            if (mirrored) menu()
            eye()
            if (!mirrored) menu()
        }
    }
    Glass(Modifier.fillMaxWidth().coversMap().testTag("top-bar-glass"), shape = RectangleShape) {
        Row(
            Modifier.fillMaxWidth().padding(pad.values()).heightIn(min = 64.dp)
                .hudRect("top-bar").testTag("top-bar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val hasControls = onHide != null || onMenu != null
            if (mirrored && hasControls) {
                controls()
                PortraitTopDivider()
            }
            Column(
                Modifier.weight(1f).padding(horizontal = HudGrid.GAP, vertical = 2.dp)
                    .hudRect("phase-pill").testTag("phase-pill"),
            ) {
                Text(
                    label, style = HudText.date, color = Palette.Text,
                    modifier = Modifier.fillMaxWidth().testTag("phase-label"),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    PowerBadge(game, powerColor, wrap = true)
                    if (hasCounts) {
                        val centres: @Composable () -> Unit = {
                            BarCount(centresText, "bar-centres") {
                                ScMarkIcon(powerColor, Modifier.size(HudGrid.ICON).testTag("icon:sc-mark"))
                            }
                        }
                        if (onScores != null) {
                            val desc = stringResource(Res.string.scores_open, centresText)
                            Box(
                                Modifier.sizeIn(minWidth = HudGrid.ROW, minHeight = HudGrid.ROW)
                                    .hudRect("btn:scores")
                                    .clickable(role = Role.Button, onClick = onScores)
                                    .semantics { contentDescription = desc }
                                    .testTag("btn:scores"),
                                contentAlignment = Alignment.Center,
                            ) { centres() }
                        } else centres()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) { UnitCounts(game) }
                    }
                }
            }
            if (!mirrored && hasControls) {
                PortraitTopDivider()
                controls()
            }
        }
    }
}

@Composable
private fun PortraitTopDivider() {
    Box(Modifier.width(1.dp).height(48.dp).background(Palette.Line.copy(alpha = 0.28f)))
}

@Composable
private fun PortraitTopControl(tag: String, description: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Box(
        Modifier.size(HudGrid.ROW).hudRect(tag)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
private fun PortraitHideIcon() {
    Canvas(Modifier.size(24.dp)) {
        val path = Path().apply {
            moveTo(size.width * 0.04f, center.y)
            quadraticTo(size.width * 0.5f, -size.height * 0.16f, size.width * 0.96f, center.y)
            quadraticTo(size.width * 0.5f, size.height * 1.16f, size.width * 0.04f, center.y)
            close()
        }
        drawPath(path, Palette.Text)
        drawCircle(Palette.Ink, radius = size.width * 0.17f, center = center)
    }
}

/** The single-row landscape bar. Its scores and hide tap cells extend below the glass. */
@Composable
private fun TopBar(
    game: StateDto,
    soloScs: Int?,
    powerColor: Color?,
    mirrored: Boolean,
    pad: EdgePad,
    onHide: (() -> Unit)?,
    onScores: (() -> Unit)?,
    modifier: Modifier,
    resultPhase: PhaseDto?,
) {
    var barX by remember { mutableStateOf(0f) }
    var countX by remember { mutableStateOf(0f) }
    var countWidth by remember { mutableStateOf(0) }
    val hasCounts = game.human.isNotEmpty() && !game.finished
    val centresText = if (hasCounts) centreCountText(game, soloScs) else ""
    val label = topBarPhaseText(game, resultPhase)
    Box(
        modifier.onGloballyPositioned { barX = it.positionInRoot().x },
        contentAlignment = if (mirrored) Alignment.TopEnd else Alignment.TopStart,
    ) {
        Glass(Modifier.coversMap().testTag("top-bar-glass"), shape = innerCorner(top = true, mirrored)) {
            Row(
                Modifier.padding(pad.values()).heightIn(min = HudGrid.BAR).hudRect("top-bar").testTag("top-bar"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val eye: @Composable () -> Unit = {
                    if (onHide != null) {
                        Box(Modifier.width(HudGrid.ROW), contentAlignment = Alignment.Center) {
                            AppIconView(AppIcon.EyeOff, Palette.Text, Modifier.size(HudGrid.ICON))
                        }
                    }
                }
                if (mirrored) eye()
                Row(
                    Modifier.weight(1f, fill = false)
                        .padding(start = HudGrid.GAP, end = if (onHide == null) HudGrid.GAP else 0.dp)
                        .hudRect("phase-pill").testTag("phase-pill"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(HudGrid.GAP),
                ) {
                    PowerBadge(game, powerColor)
                    if (hasCounts) {
                        UnitCounts(game)
                        BarCount(centresText, "bar-centres", Modifier.onGloballyPositioned {
                            countX = it.positionInRoot().x
                            countWidth = it.size.width
                        }) {
                            ScMarkIcon(powerColor, Modifier.size(HudGrid.ICON).testTag("icon:sc-mark"))
                        }
                    }
                    Text(
                        label,
                        style = HudText.date,
                        color = Palette.Text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).testTag("phase-label"),
                    )
                }
                if (!mirrored) eye()
            }
        }
        if (onHide != null) {
            val desc = stringResource(Res.string.hud_hide)
            Box(
                Modifier.align(if (mirrored) Alignment.TopStart else Alignment.TopEnd)
                    .padding(top = pad.top)
                    .size(HudGrid.ROW)
                    .blockMapGestures()
                    .coversMap()
                    .hudRect("btn:hide-hud")
                    .clickable(role = Role.Button, onClick = onHide)
                    .semantics { contentDescription = desc }
                    .testTag("btn:hide-hud"),
            )
        }
        // Anchor the landscape scores target to the measured count, including on right-to-left screens.
        if (onScores != null && centresText.isNotEmpty() && countWidth > 0) {
            val desc = stringResource(Res.string.scores_open, centresText)
            val density = LocalDensity.current
            val width = maxOf(HudGrid.ROW, with(density) { countWidth.toDp() })
            val x = with(density) { (countX - barX + countWidth / 2f).toDp() } - width / 2
            Box(
                Modifier.align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(x = x, y = pad.top)
                    .size(width, HudGrid.ROW)
                    .blockMapGestures()
                    .coversMap()
                    .hudRect("btn:scores")
                    .clickable(role = Role.Button, onClick = onScores)
                    .semantics { contentDescription = desc }
                    .testTag("btn:scores"),
            )
        }
    }
}

@Composable
private fun centreCountText(game: StateDto, soloScs: Int?): String {
    val centres = game.scCounts[game.human] ?: 0
    return if (soloScs != null) stringResource(Res.string.bar_centres_of, centres, soloScs) else centres.toString()
}

@Composable
private fun topBarPhaseText(game: StateDto, resultPhase: PhaseDto?): String {
    // A completed game may already point at the next, unplayed phase.
    if (game.finished) return stringResource(Res.string.game_over_title)
    val phase = (resultPhase ?: game.phase).forResultsDisplay()
    return if (phase.type == "Movement") seasonYearText(phase) else phaseText(phase)
}

@Composable
private fun UnitCounts(game: StateDto) {
    BarCount(game.units.count { it.nation == game.human && it.type == "Army" }.toString(), "bar-armies") {
        AppIconView(AppIcon.Swords, Palette.Gold, Modifier.size(HudGrid.ICON))
    }
    BarCount(game.units.count { it.nation == game.human && it.type == "Fleet" }.toString(), "bar-fleets") {
        AppIconView(AppIcon.Ship, Palette.Gold, Modifier.size(HudGrid.ICON))
    }
}

@Composable
private fun BarCount(text: String, tag: String, modifier: Modifier = Modifier, icon: @Composable () -> Unit) {
    Row(modifier.testTag(tag), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        icon()
        // At least an icon wide: a lone digit's glyph runs past its measured width in some fonts.
        Text(text, style = HudText.small, color = Palette.Text, maxLines = 1, modifier = Modifier.widthIn(min = HudGrid.ICON))
    }
}

/**
 * The map's mark of one of the human's own supply centres ([powerColor] with the own ring, white
 * in a dark frame), drawn by the map's own code, the ring filling [modifier]'s box.
 */
@Composable
internal fun ScMarkIcon(powerColor: Color?, modifier: Modifier) {
    Canvas(modifier) { drawScMark(center, size.minDimension / 2f / PieceSizes.MARK_OWN, powerColor, own = true) }
}

/**
 * The one control of the hidden frame, in the rail's corner: [HudGrid.CORNER] glass reaching the
 * two screen edges of the corner (plus their insets [pad]), in a [HudGrid.ROW] tap cell.
 */
@Composable
private fun RestoreButton(pad: EdgePad, mirrored: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val desc = stringResource(Res.string.hud_show)
    val corner = if (mirrored) Alignment.TopStart else Alignment.TopEnd
    Box(modifier, contentAlignment = corner) {
        Glass(Modifier.coversMap().hudRect("restore-glass").testTag("restore-glass"), shape = innerCorner(top = true, !mirrored)) {
            Box(Modifier.padding(pad.values()).size(HudGrid.CORNER), contentAlignment = Alignment.Center) {
                AppIconView(AppIcon.Eye, Palette.Text, Modifier.size(HudGrid.ICON))
            }
        }
        Box(
            Modifier
                .padding(pad.values())
                .size(HudGrid.ROW)
                .blockMapGestures()
                .coversMap()
                .hudRect("btn:show-hud")
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = desc }
                .testTag("btn:show-hud"),
        )
    }
}

/** A menu cell as wide as the landscape rail. */
@Composable
private fun MenuButton(pad: EdgePad, onClick: () -> Unit) {
    val desc = stringResource(Res.string.menu)
    Glass(Modifier.fillMaxWidth().coversMap().hudRect("menu-glass").testTag("menu-glass"), shape = RectangleShape) {
        Box(
            Modifier
                .padding(pad.values())
                .widthIn(min = HudGrid.RAIL).fillMaxWidth().height(HudGrid.ROW)
                .hudRect("btn:menu")
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = desc }
                .testTag("btn:menu"),
            contentAlignment = Alignment.Center,
        ) { AppIconView(AppIcon.Menu, Palette.Text, Modifier.size(HudGrid.ICON)) }
    }
}

/**
 * Bounds of the Game HUD parts in root coordinates, by name (tests and the selection camera
 * read them).
 */
class HudRects {
    val rects = mutableStateMapOf<String, Rect>()
}

val LocalHudRects = staticCompositionLocalOf<HudRects?> { null }

/**
 * Reports this element's bounds under [name] to [LocalHudRects] while it is shown. A modifier
 * node, not `composed`: equal on every recomposition, so the HUD parts that carry it can skip.
 */
fun Modifier.hudRect(name: String): Modifier = this then HudRectElement(name)

private data class HudRectElement(val name: String) : ModifierNodeElement<HudRectNode>() {
    override fun create() = HudRectNode(name)

    override fun update(node: HudRectNode) {
        if (node.name != name) {
            node.release()
            node.name = name
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        this.name = "hudRect"
        properties["name"] = this@HudRectElement.name
    }
}

private class HudRectNode(var name: String) : Modifier.Node(), GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    private var reported: HudRects? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val rects = currentValueOf(LocalHudRects) ?: return
        val bounds = coordinates.boundsInRoot()
        if (rects.rects[name] != bounds) rects.rects[name] = bounds
        reported = rects
    }

    fun release() {
        reported?.rects?.remove(name)
        reported = null
    }

    override fun onDetach() = release()
}

@Composable
private fun MenuPopup(shown: Boolean, modifier: Modifier, anchorOnLeft: Boolean, portrait: Boolean = false, onHome: () -> Unit, onRules: (() -> Unit)?, onSettings: (() -> Unit)?, onHistory: (() -> Unit)?) {
    // It grows out of the corner by the menu button.
    val origin = TransformOrigin(if (anchorOnLeft) 0f else 1f, 0f)
    AnimatedVisibility(
        shown,
        modifier = modifier,
        enter = fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.92f, transformOrigin = origin),
        exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.92f, transformOrigin = origin),
    ) { GameMenu(onHome, onRules, onSettings, onHistory, scrollable = portrait) }
}

@Composable
private fun GameMenu(onHome: () -> Unit, onRules: (() -> Unit)?, onSettings: (() -> Unit)?, onHistory: (() -> Unit)?, scrollable: Boolean) {
    val title = stringResource(Res.string.menu)
    Glass(
        Modifier.width(MENU_WIDTH).reportOverlayBounds(Overlay.Menu).hudRect("sheet:menu").semantics { paneTitle = title }.testTag("sheet:menu"),
        shape = HudGrid.shape,
        high = true,
    ) {
        val scroll = if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier
        Column(scroll.padding(vertical = HudGrid.TILE_GAP)) {
            MenuItem(AppIcon.Home, stringResource(Res.string.menu_home), "menu:home", onHome)
            if (onHistory != null) MenuItem(AppIcon.List, stringResource(Res.string.menu_history), "menu:history", onHistory)
            if (onRules != null) MenuItem(AppIcon.Book, stringResource(Res.string.rules), "btn:rules", onRules)
            if (onSettings != null) MenuItem(AppIcon.Sliders, stringResource(Res.string.settings), "menu:settings", onSettings)
        }
    }
}

private val MENU_WIDTH = 248.dp

@Composable
private fun MenuItem(icon: AppIcon, text: String, tag: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = HudGrid.ROW)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = HudGrid.PAD)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(HudGrid.PAD),
    ) {
        AppIconView(icon, Palette.Gold, Modifier.size(HudGrid.ICON))
        Text(text, style = HudText.body, color = Palette.Text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The power badge of the top bar: the human's power, filled with the power's map colour
 * ([powerColor]) and a shield; "Bots only" in a game without a human.
 */
@Composable
private fun PowerBadge(game: StateDto, powerColor: Color?, wrap: Boolean = false) {
    if (game.human.isEmpty()) {
        Text(
            stringResource(Res.string.bots_only),
            style = HudText.small,
            color = Palette.Gold,
            maxLines = if (wrap) Int.MAX_VALUE else 1,
            modifier = Modifier.testTag("power-label"),
        )
        return
    }
    val fill = powerColor ?: Palette.Ink3
    val ink = if (fill.luminance() > 0.4f) Palette.GoldInk else Color.White
    Row(
        Modifier
            .heightIn(min = 22.dp)
            .background(fill, HudGrid.shape)
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)), HudGrid.shape)
            .padding(horizontal = 6.dp)
            .testTag("power-badge"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AppIconView(AppIcon.Shield, ink.copy(alpha = 0.85f), Modifier.size(14.dp))
        Text(
            powerName(game.human), style = HudText.small, color = ink,
            maxLines = if (wrap) Int.MAX_VALUE else 1, modifier = Modifier.testTag("power-label"),
        )
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().overlaySafePadding(), contentAlignment = Alignment.Center) {
        Glass {
            Column(
                Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content() }
        }
    }
}

/** The core records winter construction as Fall Adjustment. Use Winter in result labels. */
internal fun PhaseDto.forResultsDisplay(): PhaseDto =
    if (season == "Fall" && type == "Adjustment") copy(season = "Winter") else this

/** "Spring 1901 Movement" in the UI language; unknown words are shown as the core sent them. */
@Composable
fun phaseText(phase: PhaseDto): String {
    val all = Res.allStringResources
    val season = all["season_${phase.season.lowercase()}"]?.let { stringResource(it) } ?: phase.season
    val type = all["phase_${phase.type.lowercase()}"]?.let { stringResource(it) } ?: phase.type
    return stringResource(Res.string.phase_label, season, phase.year, type)
}

/** "Spring 1901" in the UI language. */
@Composable
fun seasonYearText(phase: PhaseDto): String {
    val season = Res.allStringResources["season_${phase.season.lowercase()}"]?.let { stringResource(it) } ?: phase.season
    return stringResource(Res.string.phase_season_year, season, phase.year)
}
