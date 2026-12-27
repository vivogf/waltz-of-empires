package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import io.github.ray.greatpowers.shared.map.ArcSide
import io.github.ray.greatpowers.shared.map.ResultsLayer
import io.github.ray.greatpowers.shared.map.crossingRoute
import io.github.ray.greatpowers.shared.orders.BuildCount
import io.github.ray.greatpowers.shared.orders.ConvoyOnly
import io.github.ray.greatpowers.shared.orders.EnemyReach
import io.github.ray.greatpowers.shared.orders.OrderSession
import io.github.ray.greatpowers.shared.orders.Step
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.order_cancel
import io.github.ray.greatpowers.shared.resources.target_via_convoy
import org.jetbrains.compose.resources.stringResource

/**
 * Game mode wired to [game] (architecture §13, variant E): the full-screen map with the order
 * fan beside the selected unit, pulsing target dots and order marks; the unit column with the
 * orders button and Ready on the right edge, the orders sheet beside it, and the order line at
 * the bottom left. [LocalHudPrefs] mirrors the layout for left-handed players (fan left of the
 * unit, column on the left edge) and hides the fan's labels. Map taps and control actions go to
 * the state holder; the composables decide
 * nothing about orders. A finished game shows the centred [GameOverCard] once its last turn
 * animation ends, and no order controls; its New game button calls [onNewGame], Home calls
 * [onHome]. A [panelHeader] (the tutorial's lesson card) floats under the phase pill, tagged
 * [panelTag]; [topAction] sits in the top row beside the menu while the HUD shows;
 * [readyEnabled] false keeps Ready disabled. [coach] lies over the whole screen.
 * Selecting a unit moves the map to frame it and its targets ([SelectionCamera]) unless
 * [selectionCamera] is false (the tutorial, which has its own spotlight camera). With [hideable]
 * false (the tutorial, whose lesson card and coach marks point at the frame) there is no hide button
 * and the centre count opens no scores card ([scoresOpen] as [menuOpen]). Ready with
 * orders missing opens the centred [ReadyConfirmCard] first (architecture §13). A tap on another
 * power's unit in a Movement phase outlines where it can move ([EnemyReach]) unless [enemyReach]
 * is false (the tutorial); the map does not move for it.
 */
@Composable
fun GamePlayScreen(
    game: GameStateHolder,
    modifier: Modifier = Modifier,
    onHome: (() -> Unit)? = null,
    onNewGame: () -> Unit = {},
    onRules: ((String) -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    menuOpen: Boolean? = null,
    onMenuOpen: (Boolean) -> Unit = {},
    scoresOpen: Boolean? = null,
    onScoresOpen: (Boolean) -> Unit = {},
    readyEnabled: Boolean = true,
    panelTag: String = "start-card",
    panelHeader: (@Composable () -> Unit)? = null,
    panelAtEnd: Boolean = false,
    coach: (@Composable () -> Unit)? = null,
    selectionCamera: Boolean = true,
    hideable: Boolean = true,
    enemyReach: Boolean = true,
    topAction: (@Composable () -> Unit)? = null,
) {
    val board by game.board.collectAsState()
    val gameState = board.state
    val graph by game.graph.collectAsState()
    val animationOn by game.animationOn.collectAsState()
    val cameraOn = selectionCamera && LocalSelectionCamera.current
    val orders by game.orders.collectAsState()
    val playback = board.playback
    val sheetOpen by game.sheetOpen.collectAsState()
    val hudHidden by game.hudHidden.collectAsState()
    val missingFirst by game.missingFirst.collectAsState()
    val results = board.results
    val resultsFocus = board.resultsFocus
    val resultsPicks by game.resultsPicks.collectAsState()
    val resultsView = board.resultsView
    // The layer reads the card state itself: opening the card must not recompose this screen and the map.
    val readyConfirm = remember(game) { @Composable { ReadyConfirmLayer(game) } }
    // Read only inside the map's draw phase: a clock tick must not recompose this screen.
    val elapsed = game.animElapsed.collectAsState()
    val playing = playback != null
    val focus = LocalFocusManager.current
    // A click on Ready leaves the button focused. Its focused colour would then differ from a
    // reloaded game, so the settled board would not match the reference render.
    LaunchedEffect(orders.busy) {
        if (!orders.busy) focus.clearFocus(force = true)
    }
    val slop = LocalViewConfiguration.current.touchSlop
    val press = remember(slop) { PanelPress(slop) }
    // The hit radius of a fan button, for the map tap on a button the pick took away.
    val fanHitRadius = with(LocalDensity.current) { FAN_HIT.toPx() / 2f }
    val prefs = LocalHudPrefs.current
    val fanSide = if (prefs.leftHanded) ArcSide.Left else ArcSide.Right
    val actions = remember(game, press) {
        pressed(
            OrderPanelActions(
                onChip = game::chooseType,
                onBackToTypes = game::backToTypes,
                onViaConvoy = game::setViaConvoy,
                onPick = game::pick,
                onCancel = game::cancelOrder,
                onCancelOrder = game::cancelEnteredOrder,
                onDelete = game::deleteOrder,
                // Ready with orders missing asks first (the confirmation card), else starts the turn.
                onReady = game::requestReady,
                // A "no order" row of the sheet or a unit tile selects its unit on the map; the sheet makes way for the fan.
                onSelect = { src ->
                    game.closeSheet()
                    game.selectUnit(src)
                },
            ),
            press,
        )
    }
    val ready = gameState as? GameUiState.Ready
    val finished = ready?.game?.takeIf { it.finished }
    // The results panel of the last turn comes before any order entry and before the game-over card.
    val showingResults = results != null && !playing
    val entering = !game.readOnly && !playing && finished == null && !showingResults
    // While the results show, the province the picked order aims at is outlined (android.md §3).
    val resultFocus = if (showingResults) resultsView?.selection else null
    val selected = if (showingResults) resultFocus?.target else orders.draft?.source ?: orders.selected
    // The same instance while its inputs stay, so the map is not recomposed for it.
    val reach = remember(enemyReach, entering, graph, ready?.game, orders) {
        if (enemyReach && entering && ready != null) EnemyReach.of(graph, ready.game, orders) else null
    }
    // The entered plain army Moves that need a convoy: their rows and arrows say so. The same
    // instance while its inputs stay, so the map is not recomposed for it.
    val convoyOnly = remember(graph, ready?.game, orders.orders) {
        ready?.game?.let { ConvoyOnly.sources(graph, it, orders.orders) }.orEmpty()
    }
    // The arc chips and target labels are built here, outside the Game screen, so they need the names too.
    val model = ready?.game?.variant?.let { (rememberMapLoad(it) as? MapLoad.Ready)?.model }
    val picked = if (showingResults) resultsFocus?.let { resultCameraRequest(it, resultsPicks, resultsView) } else null
    // A long horizontal route needs room above the card. Steeper routes need room beside it.
    val wideRetreat = if (picked?.retreat == true && model != null) {
        val a = model.unitAnchor(picked.provinces.first())
        val b = model.unitAnchor(picked.provinces.last())
        a != null && b != null && kotlin.math.abs(a.x - b.x) > maxOf(model.width / 2f, 2f * kotlin.math.abs(a.y - b.y))
    } else false
    ProvideProvinceNames(model) {
    val chips = if (entering) arcChips(orders, actions) else emptyList()
    val cancelLabel = stringResource(Res.string.order_cancel)
    val labels = if (entering) targetLabels(orders) else emptyMap()
    // The targets of an army's plain Move pick that only a convoy reaches: marked, and said so.
    val viaConvoy = stringResource(Res.string.target_via_convoy, "%s")
    val targetConvoy = remember(graph, ready?.game, orders, entering, labels, viaConvoy) {
        val nodes = if (entering && ready != null) ConvoyOnly.pickTargets(graph, ready.game, orders) else emptySet()
        labels.filterKeys { it in nodes }.mapValues { (_, label) -> viaConvoy.replace("%s", label) }
    }
    // Hidden, the HUD leaves the map's bottom edge clear: the count is no selected unit's line.
    val buildCount = if (hudHidden && hideable) null else ready?.game?.let { BuildCount.of(it, orders.entry?.tree) }
    // The rows of the open fan: during a pick the type buttons go (no rows, or the choices of a
    // build or a coast; a Move pick has none, its via-convoy switch is in the order line).
    val fanRows = when {
        !entering || selected == null || chips.isEmpty() -> 0
        orders.step is Step.ChooseType -> fanSlots(orders, chips)
        else -> chips.maxOf { it.slot + 1 }
    }
    // The selection camera keeps the fan's room free on its side of the unit, so the fan never
    // flips: the depth of the fan with the labels setting for the whole entry, and the span of
    // the rows the step shows (none during a Move pick). A type chosen only takes rows away, so
    // the unit stays in its home and the map does not move while the new targets are in view.
    CompositionLocalProvider(
        LocalArcRoom provides ArcRoomSpec(fanSide, depth = fanDepth(prefs.orderLabels, LocalDensity.current.fontScale), halfSpan = FAN_HIT * (fanRows / 2f)),
    ) {
    GameScreen(
        gameState,
        modifier,
        selected = selected,
        // On the results a province's accessible node picks the order of the unit shown there.
        onSelect = if (showingResults) game::tapResultProvince else game::select,
        onSelectDislodged = game::selectDislodged,
        // Same instances while the inputs stay: Ready's busy state alone must not recompose the map.
        targets = remember(playing, orders.targets, showingResults) {
            if (playing || showingResults) emptySet() else orders.targets.mapTo(mutableSetOf(), ::baseOf)
        },
        orders = remember(playing, showingResults, orders.orders) {
            if (playing || showingResults) emptyList() else mapOrders(orders)
        },
        onHome = onHome,
        onRules = onRules,
        onSettings = onSettings,
        // The tutorial keeps no history; a game at its start has none yet.
        onHistory = if (game.turnResults && ready != null && game.hasHistory(ready.game)) game::openHistory else null,
        menuOpen = menuOpen,
        onMenuOpen = onMenuOpen,
        scores = hideable,
        scoresOpen = scoresOpen,
        onScoresOpen = onScoresOpen,
        sheetShown = sheetOpen,
        onMenuShown = game::closeSheet,
        // The panel shows even when the frame was hidden; it has no hide button.
        hudHidden = hudHidden && hideable && !showingResults,
        onHudHidden = if (hideable && !showingResults) game::setHudHidden else null,
        animReports = playback?.reports,
        animAfter = playback?.after,
        animClockMs = { elapsed.value },
        animFrozenMs = game.manualAnimTime,
        onAnimFinished = game::finishAnimation,
        centerCard = if (finished != null && !playing && !showingResults) {
            {
                GameOverCard(finished, powerColors(finished.variant), onNewGame, onHome, isRemote = game.isRemote)
            }
        } else {
            null
        },
        targetDots = labels,
        // A dot tap carries its position for the double-tap guard, like a tap on a list item.
        onTarget = { node, at -> game.pick(node, at?.let { PanelTap(it.x, it.y, slop) }) },
        // One accessible copy of each target: the sheet's list while it is open, else the dots.
        targetsAccessible = !sheetOpen,
        reach = reach,
        convoyOnly = convoyOnly,
        targetConvoy = targetConvoy,
        // With the sheet open a tap on the map only closes it (VAL-UI-014 c). A tap where the fan
        // button that opened the pick was is the late second tap of a double tap on it: dropped.
        onMapTap = { at ->
            if (game.sheetOpen.value) {
                game.closeSheet()
                true
            } else {
                game.mapTapOnOldButton(PanelTap(at.x, at.y, slop), fanHitRadius)
            }
        },
        mapOverlay = if (ready != null) {
            val entry = entering && selected != null
            // During a pick the fan may have no buttons; the camera still frames the unit and its targets.
            val open = entry && chips.isNotEmpty()
            // The camera frames the unit and its targets while an order is entered (architecture §13),
            // and what the results draw after the player chose a phase, a filter or a conflict.
            val camera = when {
                !cameraOn -> null
                showingResults -> picked
                entry -> OrderSession.framingSet(orders)?.let { CameraRequest(it.first(), it) }
                else -> null
            }
            val arc = if (open) {
                ArcSpec(
                    baseOf(selected), ready.game, chips, enabled = !orders.busy, slots = fanSlots(orders, chips),
                    side = fanSide, labels = prefs.orderLabels, cancel = cancelLabel to { if (!game.orders.value.busy) game.cancelOrder() },
                )
            } else {
                null
            }
            { model, viewport ->
                if (cameraOn) {
                    SelectionCamera(
                        model, ready.game, viewport, camera, instant = !animationOn,
                        freeTable = showingResults, targetNodes = if (entry) labels.keys else emptySet(),
                        waitForPortraitHud = entry && !(hudHidden && hideable),
                    )
                }
                AnimatedOrderArc(model, viewport, arc, press)
            }
        } else {
            null
        },
        startCard = panelHeader?.let { header -> { Box(Modifier.testTag(panelTag)) { header() } } },
        cardAtEnd = panelAtEnd,
        // While a unit or province is selected, and in an Adjustment phase the build count
        // (not while the HUD is hidden); otherwise, idle, the bottom edge is the map's.
        bottomLine = if (entering) {
            {
                val route = if (ready != null && reach == null) model?.crossingRoute(ready.game, selected) else null
                OrderLine(orders, actions, count = buildCount, reach = reach, press = press, crossingRoute = route)
            }
        } else if (showingResults && resultsView != null && ready != null) {
            {
                val v = resultsView
                ResultsStrip(
                    v,
                    remember(v.reports) { game.powerOrder(ready.game.variant, v.reports) },
                    powerColors(ready.game.variant),
                    onPart = game::chooseResultsPart,
                    onFilter = game::chooseResultsFilter,
                    onStep = game::stepConflict,
                    onNext = { game.dismissResults(tapped = true) },
                    onTurnStep = game::stepResults,
                    onOrderStep = game::stepResultOrder,
                    onOrderChoose = game::chooseResultOrder,
                    onBefore = game::toggleResultsBefore,
                    wideRetreat = wideRetreat,
                    hasCrossings = !model?.crossings.isNullOrEmpty(),
                )
            }
        } else {
            null
        },
        fanRows = fanRows,
        choosingType = entering && orders.draft != null && orders.step is Step.ChooseType,
        side = if (entering && ready != null) {
            {
                if (LocalPortraitHud.current) {
                    val outerPad = LocalEdgePad.current
                    val readyOnLeft = prefs.leftHanded != (LocalLayoutDirection.current == LayoutDirection.Rtl)
                    val unitPad = if (readyOnLeft) {
                        EdgePad(top = outerPad.top, right = outerPad.right, bottom = outerPad.bottom)
                    } else {
                        EdgePad(left = outerPad.left, top = outerPad.top, bottom = outerPad.bottom)
                    }
                    val readyPad = if (readyOnLeft) {
                        EdgePad(left = outerPad.left, bottom = outerPad.bottom)
                    } else {
                        EdgePad(right = outerPad.right, bottom = outerPad.bottom)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val readyControl: @Composable () -> Unit = {
                            CompositionLocalProvider(LocalEdgePad provides readyPad) {
                                ReadyFab(orders, readyEnabled, actions.onReady)
                            }
                        }
                        if (prefs.leftHanded) readyControl()
                        Box(Modifier.weight(1f)) {
                            CompositionLocalProvider(LocalEdgePad provides unitPad) {
                                UnitColumn(
                                    orders, ready.game, sheetOpen,
                                    onOrders = { if (game.sheetOpen.value) game.closeSheet() else game.openSheet() },
                                    onSelect = actions.onSelect,
                                    modifier = Modifier.fillMaxWidth(),
                                    convoyOnly = convoyOnly,
                                )
                            }
                        }
                        if (!prefs.leftHanded) readyControl()
                    }
                } else {
                    // As wide as its widest part: the rail's width, more when large text needs it. The
                    // column fills the rail from the menu down to Ready.
                    Column(Modifier.fillMaxHeight().width(IntrinsicSize.Max)) {
                        UnitColumn(
                            orders, ready.game, sheetOpen,
                            onOrders = { if (game.sheetOpen.value) game.closeSheet() else game.openSheet() },
                            onSelect = actions.onSelect,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            convoyOnly = convoyOnly,
                        )
                        ReadyFab(orders, readyEnabled, actions.onReady, Modifier.fillMaxWidth())
                    }
                }
            }
        } else {
            null
        },
        sidePanel = if (entering) {
            {
                // The sheet slides out from the unit column and back (VAL-UI-026).
                val portrait = LocalPortraitHud.current
                val from = if (prefs.leftHanded) -1 else 1
                AnimatedVisibility(
                    sheetOpen,
                    enter = (if (portrait) slideInVertically(Motion.enter()) { it / 4 } else slideInHorizontally(Motion.enter()) { from * it / 4 }) + fadeIn(Motion.enter()),
                    exit = (if (portrait) slideOutVertically(Motion.exit()) { it / 4 } else slideOutHorizontally(Motion.exit()) { from * it / 4 }) + fadeOut(Motion.exit()),
                ) {
                    // Square where it meets the rail/bar, rounded towards the map.
                    val shape = if (portrait) {
                        RoundedCornerShape(topStart = HudGrid.RADIUS, topEnd = HudGrid.RADIUS)
                    } else if (prefs.leftHanded) {
                        RoundedCornerShape(topEnd = HudGrid.RADIUS, bottomEnd = HudGrid.RADIUS)
                    } else {
                        RoundedCornerShape(topStart = HudGrid.RADIUS, bottomStart = HudGrid.RADIUS)
                    }
                    OrdersSheet(orders, actions, onClose = game::closeSheet, press = press, missingFirst = missingFirst, shape = shape, convoyOnly = convoyOnly, targetConvoy = targetConvoy)
                }
            }
        } else {
            null
        },
        mirrored = prefs.leftHanded,
        modal = if (entering) readyConfirm else null,
        coach = coach,
        results = if (showingResults) {
            resultsView?.let { v ->
                // «До хода»: the board the part began on, with no result lines.
                remember(v) {
                    if (v.before) ResultsLayer(v.board.units, v.waiting, v.centresBefore, emptyList(), emptyList())
                    else ResultsLayer(
                        v.after.units, v.retreating, v.centresBefore, v.marks, v.centreChanges,
                        v.retreatStarts, v.destroyed, builtProvinces = v.builtProvinces,
                    )
                }
            }
        } else {
            null
        },
        resultPhase = if (showingResults) resultsView?.report?.phase else null,
        resultFocus = resultFocus,
        onResultTap = if (showingResults) game::tapResult else null,
        topAction = topAction,
    )
    }
    }
}

@Composable
private fun powerColors(variant: String): Map<String, androidx.compose.ui.graphics.Color> =
    (rememberMapLoad(variant) as? MapLoad.Ready)?.model?.powerColors.orEmpty()
