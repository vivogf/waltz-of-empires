package io.github.ray.greatpowers.shared.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.MapBackdrop
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.app_title
import io.github.ray.greatpowers.shared.resources.authors_title
import io.github.ray.greatpowers.shared.resources.continue_detail
import io.github.ray.greatpowers.shared.resources.continue_game
import io.github.ray.greatpowers.shared.resources.core_failed
import io.github.ray.greatpowers.shared.resources.core_loading
import io.github.ray.greatpowers.shared.resources.core_ready
import io.github.ray.greatpowers.shared.resources.debug_open
import io.github.ray.greatpowers.shared.resources.home_subtitle
import io.github.ray.greatpowers.shared.resources.friends_open
import io.github.ray.greatpowers.shared.resources.friends_subtitle
import io.github.ray.greatpowers.shared.resources.new_game
import io.github.ray.greatpowers.shared.resources.rules
import io.github.ray.greatpowers.shared.resources.saved_games
import io.github.ray.greatpowers.shared.resources.settings
import io.github.ray.greatpowers.shared.resources.tutorial_title
import org.jetbrains.compose.resources.stringResource

/**
 * Root of the app UI (architecture §13): one screen. The bottom layer depends on the mode (the
 * live dimmed map under the Home card, a game, the tutorial or the debug bots); the overlays of
 * [navigator] lie over it as glass sheets. Every overlay stays inside the safe drawing area.
 * [debugBots] is non-null only in debug builds. A non-null [fixedSeed] (launch extra "seed", test flows) is
 * the seed of every game started from the New game sheet. [mapOpensAtFit] (debug test flows)
 * opens games at zoom 1 instead of the default view. [selectionCamera] false (a debug launch
 * extra for test flows, never a player setting) turns the selection camera off. [allMaps] false
 * (release builds) offers only [RELEASE_MAPS] for a new game; saves on other maps still open.
 */
@Composable
fun GreatPowersApp(
    home: HomeStateHolder,
    navigator: AppNavigator = remember { AppNavigator() },
    debugBots: DebugBotsStateHolder? = null,
    game: GameStateHolder? = null,
    fixedSeed: Long? = null,
    settings: AppSettings? = null,
    tutorial: TutorialStateHolder? = null,
    mapOpensAtFit: Boolean = false,
    selectionCamera: Boolean = true,
    allMaps: Boolean = true,
    friends: (@Composable () -> Unit)? = null,
) {
    val resolvedSettings = settings ?: remember { MemoryAppSettings() }
    val state by home.state.collectAsState()
    val nav by navigator.nav.collectAsState()
    val saves by home.saves.collectAsState()
    val variantsLoad by home.variants.collectAsState()
    val variants = (variantsLoad as? VariantsLoad.Loaded)?.variants.orEmpty()
    val draft by navigator.newGame.collectAsState()
    val rulesVariant by navigator.rulesVariant.collectAsState()
    val gameState = game?.state?.collectAsState()?.value
    LaunchedEffect(home) { home.loadVariants() }
    // However the tutorial is left (Exit, Finish, back, menu Home), it stops following its game.
    LaunchedEffect(nav.mode, tutorial) {
        if (nav.mode != AppMode.Tutorial) tutorial?.stop()
    }
    val gameBack = when (nav.mode) {
        AppMode.Game -> game
        AppMode.Tutorial -> tutorial?.game
        else -> null
    }
    DisposableEffect(navigator, gameBack) {
        navigator.gameBack = gameBack?.let { g -> { g.back() } }
        onDispose { navigator.gameBack = null }
    }
    // The list must be fresh every time the Home card or the Saved games sheet is shown (a game
    // may have saved meanwhile).
    val savesShown = Overlay.SavedGames in nav.overlays
    LaunchedEffect(nav.mode, savesShown) {
        if (nav.mode == AppMode.Home || savesShown) home.refreshSaves()
    }
    // Reading [saves] keeps Continue in step with the saves list: mostRecentSaveId recomputes with it.
    val recent = if (saves.isEmpty()) null else home.mostRecentSaveId?.let { id -> saves.firstOrNull { it.entry.saveId == id }?.entry }
    val lastGame = (gameState as? GameUiState.Ready)?.game
    val backdropVariant = lastGame?.variant ?: recent?.variant?.takeIf { it.isNotEmpty() } ?: "classical"
    AppAccessibility(resolvedSettings) {
        AppTheme {
            val overlayBounds = remember { OverlayBounds() }
            CompositionLocalProvider(
                LocalMapOpensAtFit provides mapOpensAtFit,
                LocalOverlayBounds provides overlayBounds,
                LocalSelectionCamera provides selectionCamera,
            ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(MapBackdrop)
                    // A tap on the map outside a dismissable top overlay closes just that overlay.
                    .dismissTaps { pos ->
                        val top = navigator.top
                        val rect = top?.let { overlayBounds.rects[it] }
                        if (top != null && top.dismissable && rect != null && !rect.contains(pos)) navigator.back() else false
                    },
            ) {
                val full = Modifier.fillMaxSize()
                when {
                    nav.mode == AppMode.Friends && friends != null -> friends()
                    nav.mode == AppMode.Game && game != null -> GamePlayScreen(
                        game,
                        full,
                        onHome = { navigator.setMode(AppMode.Home) },
                        onNewGame = { navigator.push(Overlay.NewGame) },
                        onRules = navigator::openRules,
                        onSettings = { navigator.push(Overlay.Settings) },
                        menuOpen = Overlay.Menu in nav.overlays,
                        onMenuOpen = { if (it) navigator.push(Overlay.Menu) else navigator.close(Overlay.Menu) },
                        scoresOpen = Overlay.Scores in nav.overlays,
                        onScoresOpen = { if (it) navigator.push(Overlay.Scores) else navigator.close(Overlay.Scores) },
                    )
                    nav.mode == AppMode.Tutorial && tutorial != null -> TutorialScreen(
                        tutorial,
                        full,
                        onExit = { navigator.setMode(AppMode.Home) },
                        onRules = navigator::openRules,
                        onSettings = { navigator.push(Overlay.Settings) },
                        menuOpen = Overlay.Menu in nav.overlays,
                        onMenuOpen = { if (it) navigator.push(Overlay.Menu) else navigator.close(Overlay.Menu) },
                    )
                    else -> HomeBackdrop(backdropVariant, lastGame?.takeIf { it.variant == backdropVariant })
                }
                if (nav.mode == AppMode.DebugBots && debugBots != null) {
                    val debugState by debugBots.state.collectAsState()
                    DebugSheet(onClose = { navigator.back() }) {
                        DebugBotsScreen(debugState, onRun = debugBots::run, modifier = SheetContent, onBack = { navigator.back() })
                    }
                }
                val homeCard = nav.mode == AppMode.Home && nav.overlays.isEmpty()
                AnimatedVisibility(
                    homeCard,
                    modifier = Modifier.fillMaxSize(),
                    enter = fadeIn(Motion.enter()) + scaleIn(Motion.enter(), initialScale = 0.96f),
                    exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.96f),
                ) {
                    HomeCardFrame {
                        HomeScreen(
                            state,
                            Modifier.widthIn(max = 860.dp).fillMaxWidth(),
                            continueLabel = recent?.let { e ->
                                val map = variants.firstOrNull { it.id == e.variant }?.let { variantName(it) } ?: e.variant
                                val phase = e.phase?.let { seasonYearText(it) } ?: e.phaseLabel
                                stringResource(Res.string.continue_detail, map, powerName(e.human), phase)
                            },
                            onNewGame = game?.let { { navigator.push(Overlay.NewGame) } },
                            onContinue = if (game != null && recent != null) {
                                {
                                    game.loadFromStore(recent.saveId)
                                    navigator.setMode(AppMode.Game)
                                }
                            } else {
                                null
                            },
                            onSavedGames = game?.let { { navigator.push(Overlay.SavedGames) } },
                            onTutorial = tutorial?.let {
                                {
                                    it.start()
                                    navigator.setMode(AppMode.Tutorial)
                                }
                            },
                            onOpenDebugBots = debugBots?.let { { navigator.setMode(AppMode.DebugBots) } },
                            onFriends = friends?.let { { navigator.setMode(AppMode.Friends) } },
                            onSettings = { navigator.push(Overlay.Settings) },
                            onRules = { navigator.openRules(backdropVariant) },
                            onAuthors = { navigator.push(Overlay.Authors) },
                        )
                    }
                }
                OverlaySheet(nav.top == Overlay.NewGame && game != null, Overlay.NewGame, navigator) {
                    NewGameScreen(
                        variantsLoad,
                        draft = draft,
                        onDraft = navigator::setNewGame,
                        modifier = SheetContent,
                        seed = fixedSeed,
                        onRules = navigator::openRules,
                        includeRandom = debugBots != null,
                        allMaps = allMaps,
                        onStart = { config ->
                            game?.newGame(config)
                            navigator.setMode(AppMode.Game)
                        },
                        onBack = { navigator.back() },
                    )
                }
                OverlaySheet(nav.top == Overlay.SavedGames && game != null, Overlay.SavedGames, navigator, SheetSide.Right) {
                    SavedGamesScreen(
                        saves,
                        SheetContent,
                        variantNames = variantNames(variants),
                        onOpen = { id ->
                            game?.loadFromStore(id)
                            navigator.setMode(AppMode.Game)
                        },
                        onDelete = { id -> home.deleteSave(id) },
                        onBack = { navigator.back() },
                    )
                }
                OverlaySheet(nav.top == Overlay.Settings, Overlay.Settings, navigator, SheetSide.Right) {
                    SettingsScreen(resolvedSettings, onBack = { navigator.back() }, SheetContent)
                }
                OverlaySheet(nav.top == Overlay.Authors, Overlay.Authors, navigator) {
                    AuthorsScreen(variants, onBack = { navigator.back() }, SheetContent)
                }
                OverlaySheet(nav.top == Overlay.Rules, Overlay.Rules, navigator) {
                    RulesScreen(
                        variants.firstOrNull { it.id == rulesVariant },
                        onBack = { navigator.back() },
                        SheetContent,
                        onOpenLesson = tutorial?.let { t ->
                            { lesson ->
                                navigator.setMode(AppMode.Tutorial)
                                t.start(lesson)
                            }
                        },
                    )
                }
            }
            }
        }
    }
}

/** The Home card's place: centred in the safe drawing area. */
@Composable
internal fun HomeCardFrame(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize().overlaySafePadding().padding(16.dp), contentAlignment = Alignment.Center, content = content)
}

/** Default modifier for sheet content; header clearance for the close button comes from [LocalSheetCloseReserve]. */
internal val SheetContent = Modifier.fillMaxSize()

/**
 * A side sheet (mockup: Settings, Saved games) takes about half the screen, full height; the map
 * stays visible on the left. With large text it takes most of the width, so a card's words keep
 * to a few lines and the card stays shorter than the sheet.
 */
@Composable
private fun sideSheetSize(maxWidth: Dp, maxHeight: Dp): Modifier {
    val share = if (LocalDensity.current.fontScale > LARGE_TEXT_SCALE) 0.8f else 0.52f
    return if (maxHeight > maxWidth) {
        // Leave a tappable scrim peek on the left; never overflow narrow portrait screens.
        Modifier.fillMaxHeight().padding(bottom = 12.dp).widthIn(max = (maxWidth - 24.dp).coerceAtLeast(0.dp)).fillMaxWidth()
    } else {
        Modifier.fillMaxHeight().padding(bottom = 12.dp).fillMaxWidth(share).widthIn(min = 440.dp)
    }
}

/** Places a sheet inside the safe drawing area; outside the sheet the map gets every gesture. */
@Composable
private fun SheetFrame(side: SheetSide = SheetSide.Bottom, content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.fillMaxSize().overlaySafePadding().padding(start = 12.dp, end = 12.dp, top = 12.dp),
        contentAlignment = if (side == SheetSide.Right) Alignment.TopEnd else Alignment.BottomCenter,
        content = content,
    )
}

@Composable
private fun OverlaySheet(
    visible: Boolean,
    overlay: Overlay,
    navigator: AppNavigator,
    side: SheetSide = SheetSide.Bottom,
    content: @Composable BoxScope.() -> Unit,
) {
    val enter = if (side == SheetSide.Right) slideInHorizontally(Motion.enter()) { it / 3 } else slideInVertically(Motion.enter()) { it / 4 }
    val exit = if (side == SheetSide.Right) slideOutHorizontally(Motion.exit()) { it / 3 } else slideOutVertically(Motion.exit()) { it / 4 }
    AnimatedVisibility(
        visible,
        modifier = Modifier.fillMaxSize(),
        enter = enter + fadeIn(Motion.enter()),
        exit = exit + fadeOut(Motion.exit()),
    ) {
        MenuSheet(overlay, side, onClose = { navigator.close(overlay) }, content)
    }
}

/** [overlay]'s glass sheet in its place: from the bottom, or on the right for [SheetSide.Right]. */
@Composable
internal fun MenuSheet(overlay: Overlay, side: SheetSide, onClose: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    SheetFrame(side) {
        BoxWithConstraints {
            val size = if (side == SheetSide.Right) sideSheetSize(maxWidth, maxHeight) else Modifier.widthIn(max = 1000.dp).fillMaxWidth().fillMaxHeight()
            GlassSheet(overlay.tag, onClose = onClose, size.reportOverlayBounds(overlay), side, content)
        }
    }
}

/** The debug bots sheet (`sheet:debug`) on the right, like Settings. */
@Composable
internal fun DebugSheet(onClose: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    SheetFrame(SheetSide.Right) {
        BoxWithConstraints {
            GlassSheet("sheet:debug", onClose = onClose, sideSheetSize(maxWidth, maxHeight), SheetSide.Right, content)
        }
    }
}

/**
 * The Home card (`home-card`, architecture §13): on the left the title,
 * Continue (gold, naming the map, power and phase of the most recent save in [continueLabel];
 * absent without a save), the description and the engine line; on the right an even
 * grid of tiles New game, Saved games, Tutorial, Settings, Rules, Authors & Licenses and, in debug
 * builds, Debug bots. All tiles share one height and put their icon left of the label. Two
 * columns at normal text, one at large text; each half scrolls with a cue when it is cut. A
 * missing callback hides its button.
 */
@Composable
fun HomeScreen(
    state: HomeUiState,
    modifier: Modifier = Modifier,
    onNewGame: (() -> Unit)? = null,
    onContinue: (() -> Unit)? = null,
    onSavedGames: (() -> Unit)? = null,
    onTutorial: (() -> Unit)? = null,
    onOpenDebugBots: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    onAuthors: (() -> Unit)? = null,
    onRules: (() -> Unit)? = null,
    continueLabel: String? = null,
    onFriends: (() -> Unit)? = null,
) {
    Glass(modifier.testTag("home-card"), shape = RoundedCornerShape(28.dp)) {
        val fontScale = LocalDensity.current.fontScale
        val large = fontScale > LARGE_TEXT_SCALE
        val display = MaterialTheme.typography.displaySmall
        val status = when (state) {
            HomeUiState.Loading -> stringResource(Res.string.core_loading)
            is HomeUiState.Ready -> stringResource(Res.string.core_ready, state.coreVersion, state.engineVersion)
            is HomeUiState.Failed -> stringResource(Res.string.core_failed, state.message)
        }
        val tiles = buildList {
            onNewGame?.let { add(Tile(Res.string.new_game, AppIcon.Plus, "btn:new-game", it)) }
            onFriends?.let { add(Tile(Res.string.friends_open, AppIcon.Swords, "btn:friends", it)) }
            onSavedGames?.let { add(Tile(Res.string.saved_games, AppIcon.Bookmark, "btn:saved-games", it)) }
            onTutorial?.let { add(Tile(Res.string.tutorial_title, AppIcon.Bulb, "btn:tutorial", it)) }
            onSettings?.let { add(Tile(Res.string.settings, AppIcon.Sliders, "btn:settings", it)) }
            onRules?.let { add(Tile(Res.string.rules, AppIcon.Book, "btn:rules", it)) }
            onAuthors?.let { add(Tile(Res.string.authors_title, AppIcon.People, "btn:authors", it)) }
            onOpenDebugBots?.let { add(Tile(Res.string.debug_open, AppIcon.Bug, "btn:debug-bots", it)) }
        }
        val labels = tiles.map { stringResource(it.label) }
        val measurer = rememberTextMeasurer()
        val style = MaterialTheme.typography.bodyLarge
        val infoContent: @Composable () -> Unit = {
            // Display text grows less than body text at large sizes (like Android 14's
            // non-linear font scaling), so Continue stays near the top of a short screen.
            Text(
                stringResource(Res.string.app_title),
                style = if (fontScale > TITLE_MAX_SCALE) display.copy(fontSize = display.fontSize * (TITLE_MAX_SCALE / fontScale)) else display,
                color = Palette.Paper,
                modifier = Modifier.testTag("home-title"),
            )
            if (onContinue != null) ContinueButton(continueLabel, onContinue)
            Text(stringResource(if (onFriends == null) Res.string.home_subtitle else Res.string.friends_subtitle), style = MaterialTheme.typography.bodyMedium, color = Palette.Text2)
            Box(
                Modifier
                    .background(Palette.Text.copy(alpha = 0.05f), RoundedCornerShape(14.dp))
                    .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.24f)), RoundedCornerShape(14.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = Palette.Text2, modifier = Modifier.testTag("core-status"))
            }
        }
        BoxWithConstraints {
            val portrait = maxHeight > maxWidth
            if (portrait) {
                val scroll = rememberScrollState()
                Column(
                    Modifier.bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { infoContent() }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val density = LocalDensity.current
                        fun textRoom(columns: Int) = with(density) { ((maxWidth - TILE_GAP * (columns - 1)) / columns - TILE_CHROME).roundToPx() }
                        val columns = if (!large && labels.all { widestWord(measurer, it, style) <= textRoom(2) }) 2 else 1
                        val room = textRoom(columns)
                        EvenGrid(columns, TILE_GAP, Modifier.fillMaxWidth()) {
                            tiles.forEachIndexed { i, t ->
                                HomeTile(labels[i], wordFitStyle(measurer, labels[i], style, room), t.icon, t.onClick, Modifier.testTag(t.tag))
                            }
                        }
                    }
                }
            } else {
                // The info column starts at the grid's top, so without Continue it does not float
                // half-way down beside the tiles.
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    val info = rememberScrollState()
                    Column(
                        Modifier.weight(if (large) 0.45f else 0.34f).bottomScrollCue(info).verticalScroll(info),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) { infoContent() }
                    BoxWithConstraints(Modifier.weight(if (large) 0.55f else 0.66f)) {
                        val density = LocalDensity.current
                        fun textRoom(columns: Int) = with(density) { ((maxWidth - TILE_GAP * (columns - 1)) / columns - TILE_CHROME).roundToPx() }
                        // Two columns unless a label word would not fit a half-width tile beside its icon.
                        val columns = if (!large && labels.all { widestWord(measurer, it, style) <= textRoom(2) }) 2 else 1
                        val room = textRoom(columns)
                        val grid = rememberScrollState()
                        EvenGrid(columns, TILE_GAP, Modifier.bottomScrollCue(grid).verticalScroll(grid)) {
                            tiles.forEachIndexed { i, t ->
                                HomeTile(labels[i], wordFitStyle(measurer, labels[i], style, room), t.icon, t.onClick, Modifier.testTag(t.tag))
                            }
                        }
                    }
                }
            }
        }
    }
}

private val TILE_GAP = 8.dp
private val TILE_ICON = 22.dp
private val TILE_ICON_GAP = 10.dp
private val TILE_PAD = 12.dp

/** A tile's width that is not its label: both paddings, the icon and the gap after it. */
private val TILE_CHROME = TILE_PAD * 2 + TILE_ICON + TILE_ICON_GAP

/** A Home tile: the icon on the left, the label beside it, centred in whatever height the grid gives. */
@Composable
private fun HomeTile(text: String, style: androidx.compose.ui.text.TextStyle, icon: AppIcon, onClick: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(Palette.Text.copy(alpha = 0.05f), shape)
            .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.28f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = TILE_PAD, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(TILE_ICON_GAP),
    ) {
        AppIconView(icon, Palette.Gold, Modifier.size(TILE_ICON).testTag("tile-icon"))
        Text(text, style = style, color = Palette.Text)
    }
}

/**
 * Lays its children in [columns] equal columns, every cell as tall as the tallest child at that
 * width, rows filled in order.
 */
@Composable
private fun EvenGrid(columns: Int, gap: Dp, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gapPx = gap.roundToPx()
        val w = ((constraints.maxWidth - gapPx * (columns - 1)) / columns).coerceAtLeast(0)
        val h = measurables.maxOfOrNull { it.maxIntrinsicHeight(w) } ?: 0
        val cells = measurables.map { it.measure(Constraints(minWidth = w, maxWidth = w, minHeight = h, maxHeight = h)) }
        val rows = (cells.size + columns - 1) / columns
        layout(constraints.maxWidth, (rows * h + (rows - 1).coerceAtLeast(0) * gapPx).coerceAtLeast(0)) {
            cells.forEachIndexed { i, c -> c.place((i % columns) * (w + gapPx), (i / columns) * (h + gapPx)) }
        }
    }
}

private const val TITLE_MAX_SCALE = 1.2f

private class Tile(
    val label: org.jetbrains.compose.resources.StringResource,
    val icon: AppIcon,
    val tag: String,
    val onClick: () -> Unit,
)

@Composable
private fun ContinueButton(detail: String?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(shape)
            .background(Palette.Gold, shape)
            .border(BorderStroke(1.dp, Palette.Gold2.copy(alpha = 0.65f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .testTag("btn:continue"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).background(Palette.GoldInk, CircleShape), contentAlignment = Alignment.Center) {
            AppIconView(AppIcon.Play, Palette.Gold, Modifier.size(18.dp))
        }
        Column {
            WordWrapText(stringResource(Res.string.continue_game), MaterialTheme.typography.titleMedium, Palette.GoldInk)
            // Two lines at most, so Continue stays shorter than the card at any text size.
            if (detail != null) WordWrapText(detail, MaterialTheme.typography.bodySmall, Palette.GoldInk, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}
