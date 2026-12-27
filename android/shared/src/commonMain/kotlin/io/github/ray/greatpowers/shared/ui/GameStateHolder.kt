package io.github.ray.greatpowers.shared.ui
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.map.resultOrderAt
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.SubmitResultDto
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrderSession
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.orders.ConvoyOnly
import io.github.ray.greatpowers.shared.orders.ReadyCheck
import io.github.ray.greatpowers.shared.orders.Step
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.anim.TurnTimeline
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

/** One server phase. Never register its id in the local core or the save store. */
class RemoteTurn(
    val state: StateDto,
    val legal: OrderTreeDto,
    val last: ReplayDto?,
    val editable: Boolean,
    val awaitingConfirmation: Boolean = false,
    val submit: (List<List<String>>) -> Unit,
)

sealed interface GameUiState {
    data object Idle : GameUiState
    data object Loading : GameUiState
    /**
     * [soloScs]: the centres a solo win needs on the game's map (`VariantDto.soloSCs`), null while unknown;
     * [powers]: the powers of the variant (`VariantDto.nations`), empty while unknown.
     */
    data class Ready(val gameId: String, val game: StateDto, val soloScs: Int? = null, val powers: List<String> = emptyList()) : GameUiState
    data class Failed(val message: String) : GameUiState
}

/**
 * One turn's animation: the reports to play, and the state to show when they finish; [before] is
 * the state the turn started on (the turn results draw on it).
 */
data class Playback(
    val reports: List<io.github.ray.greatpowers.shared.model.PhaseReportDto>,
    val after: StateDto,
    val gameId: String,
    val before: StateDto,
)

/**
 * Atomic snapshot of the board-level UI state that must transition together so collectors never
 * observe a torn frame (for example [playback] becoming null while [state] is still pre-turn
 * and [results] is not yet open).
 */
data class BoardSnapshot(
    val state: GameUiState = GameUiState.Idle,
    val playback: Playback? = null,
    val results: TurnResultsModel? = null,
    val resultsView: ResultsView? = null,
    val resultsFocus: List<String>? = null,
)

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class BoardFieldFlow<T>(
    private val source: StateFlow<BoardSnapshot>,
    private val pick: (BoardSnapshot) -> T,
) : StateFlow<T> {
    override val value: T get() = pick(source.value)
    override val replayCache: List<T> get() = listOf(value)
    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        var hasLast = false
        var last: T? = null
        source.collect { snapshot ->
            val next = pick(snapshot)
            if (!hasLast || next != last) {
                hasLast = true
                last = next
                collector.emit(next)
            }
        }
    }
}

/**
 * The game shown on the Game screen and the human's orders for the current phase. Starting or
 * loading a game deletes the previous one from the core. Every core call runs through the
 * repository (the engine's single core thread), so the UI thread never waits for Go.
 */
class GameStateHolder(
    private val repository: GameRepository,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = monotonicMs(),
    private val settings: AppSettings = MemoryAppSettings(),
    private val store: SaveStore? = null,
    /** False (the tutorial) never opens the results panel after a turn. */
    val turnResults: Boolean = true,
    private val remote: RemoteTurn? = null,
) {
    internal val isRemote: Boolean get() = remote != null

    /**
     * The saved-game file the current game writes to (a UUID created at New game and kept for the
     * life of the game; architecture §9). Null for a transient game (a debug scenario) or when
     * no store was given.
     */
    var saveId: String? = null
        private set

    /**
     * Double-tap guard: a panel tap is dropped when it lands within touch slop of the previous
     * panel tap that changed the panel, less than this many ms later. The second tap of a double
     * tap would otherwise hit the new item that took the place of the one just tapped. Taps on
     * other spots, taps without a known position (accessibility actions) and taps after a map
     * tap are never dropped. Instrumented tests that click by tag faster set it to 0.
     */
    var pickGuardMs: Long = PICK_GUARD_MS
    private var lastPanelTap: Pair<Long, PanelTap>? = null

    /**
     * The panel tap (time, position) that opened the current target pick from the order types,
     * for [mapTapOnOldButton]; null once any other tap changed the panel or reached the map.
     */
    private var pickOpenedBy: Pair<Long, PanelTap>? = null

    private val _board = MutableStateFlow(BoardSnapshot())

    /**
     * Single atomic source of truth for board state, playback, turn results, and newly-built
     * highlights. Collecting [board] guarantees coherent multi-field transitions with no split frames.
     */
    val board: StateFlow<BoardSnapshot> = _board.asStateFlow()

    val state: StateFlow<GameUiState> = BoardFieldFlow(board) { it.state }

    private val _orders = MutableStateFlow(OrdersUiState())

    /** Order entry state: tree, selection, draft, entered orders, Submit errors, busy flag. */
    val orders: StateFlow<OrdersUiState> = _orders.asStateFlow()

    private val _selected = MutableStateFlow<String?>(null)

    /** The province selected on the map (base id), or null. */
    val selected: StateFlow<String?> = _selected.asStateFlow()

    /** The last Submit result and Advance output of Ready (test evidence and the turn animation). */
    var lastSubmit: SubmitResultDto? = null
        private set
    var lastAdvance: AdvanceDto? = null
        private set

    /** The PhaseReports currently playing, or null when the map shows [state]. */
    val playback: StateFlow<Playback?> = BoardFieldFlow(board) { it.playback }

    private val _turnCues = MutableSharedFlow<CompletedTurn>(extraBufferCapacity = 1)

    /** No replay: loading a game or opening past results is not a new turn. */
    val turnCues = _turnCues.asSharedFlow()

    /**
     * When non-null, the overlay shows this time and the running clock pauses.
     * Tests set it. The product leaves it null.
     * The volatile copy is what the clock reads; the compose state is what the overlay reads.
     */
    @Volatile private var manualAnimTimeVolatile: Int? = null
    private val manualAnimTimeState = androidx.compose.runtime.mutableStateOf<Int?>(null)
    var manualAnimTime: Int?
        get() = manualAnimTimeState.value
        set(value) {
            manualAnimTimeVolatile = value
            manualAnimTimeState.value = value
        }

    private val _animElapsed = MutableStateFlow(0)

    /** Milliseconds since this turn's animation started. Tests that set [manualAnimTime] ignore it. */
    val animElapsed: StateFlow<Int> = _animElapsed.asStateFlow()

    /**
     * Debug hook: the turn animation runs this many times slower. A slow emulator needs seconds
     * per accessibility dump, so UI flows would otherwise miss the whole animation.
     */
    var animSlowdown: Int = 1
        set(value) {
            field = value.coerceAtLeast(1)
        }

    /** The player's animation setting; off makes the selection camera jump instead of glide. */
    val animationOn: StateFlow<Boolean> get() = settings.animation

    private var job: Job? = null
    private var animJob: Job? = null

    /**
     * The results panel's content after a resolved turn (architecture §4.6), or null while it is
     * closed. Set when the turn animation ends or is skipped, or right after the Advance with the
     * animation off; [dismissResults] clears it. While it is set no order entry starts, Ready
     * does nothing and the orders sheet stays closed. A saved game remembers that they were open
     * ([AppSettings.resultsOpenAt]) until they are closed, so a restart opens them again.
     */
    val results: StateFlow<TurnResultsModel?> = BoardFieldFlow(board) { it.results }

    /**
     * What the map draws while the results are open (the chosen phase, filter and conflict), or
     * null while they are closed; set and cleared together with [results].
     */
    val resultsView: StateFlow<ResultsView?> = BoardFieldFlow(board) { it.resultsView }

    /**
     * The provinces the camera frames after the player chose a phase, a filter or a conflict, or
     * null (the results opened and nothing was chosen yet: the camera stays where it is).
     */
    val resultsFocus: StateFlow<List<String>?> = BoardFieldFlow(board) { it.resultsFocus }

    private fun updateBoard(transform: (BoardSnapshot) -> BoardSnapshot): BoardSnapshot =
        _board.updateAndGet(transform)

    private val _resultsPicks = MutableStateFlow(0)

    /**
     * Counts the orders picked in the results: a pick of the same order after a drop has the same
     * [resultsFocus], and the camera frames it again by this number ([CameraRequest.pick]).
     */
    val resultsPicks: StateFlow<Int> = _resultsPicks.asStateFlow()

    /** Shows the resolved phase of part [part] of the results. */
    fun chooseResultsPart(part: Int) = changeResults { it.withPart(part) }

    /**
     * Shows the orders [filter] keeps; «Спорные» starts at the first conflict. A picked order the
     * filter still shows stays picked ([ResultsView.withFilter]).
     */
    fun chooseResultsFilter(filter: ResultsFilter) = changeResults { it.withFilter(filter) }

    /** Under «Спорные», the next ([step] 1) or previous (-1) conflict, wrapping around. */
    fun stepConflict(step: Int) = changeResults { v ->
        val n = v.conflicts.size
        if (n == 0) v else v.copy(conflict = ((v.conflict + step) % n + n) % n, selected = null, before = false)
    }

    /**
     * A tap on the results map that hit order [index] of the drawn marks (null: nothing): picks
     * it, or drops the pick when it was picked already or nothing was hit ([ResultsView.tap]).
     * Ignored under «До хода», whose map draws no orders. A new pick frames its order.
     */
    fun tapResult(index: Int?) {
        if (_board.value.resultsView?.before == true) return
        changeSelection { it.tap(index) }
    }

    /** A province of the results map chosen by its accessible node: the order of the unit shown there. */
    fun tapResultProvince(province: String?) {
        val v = _board.value.resultsView ?: return
        tapResult(province?.let { resultOrderAt(v.marks, it) })
    }

    /** A row of the results order list chooses its order and returns to the after-board. */
    fun chooseResultOrder(index: Int) = changeSelection { it.chooseOrder(index) }

    /** ‹ ([step] -1) / › (1) on the results panel: the previous or next order, framed ([ResultsView.stepOrder]). */
    fun stepResultOrder(step: Int) = changeSelection { it.stepOrder(step) }

    /**
     * «До хода» on the results panel: the map shows the board before the part and back. The camera
     * stays and so does the picked order, shown again with the results.
     */
    fun toggleResultsBefore() {
        if (historyJob?.isActive == true) return
        updateBoard { cur ->
            val v = cur.resultsView ?: return@updateBoard cur
            cur.copy(resultsView = v.copy(before = !v.before))
        }
    }

    /** Changes the picked order; the camera frames a new pick and stays where it is when the pick is dropped. */
    private fun changeSelection(change: (ResultsView) -> ResultsView) {
        if (historyJob?.isActive == true) return
        var picked = false
        updateBoard { cur ->
            picked = false
            val v = cur.resultsView ?: return@updateBoard cur
            val next = change(v)
            picked = next.selected != null && next.selected != v.selected
            if (picked) {
                cur.copy(resultsView = next, resultsFocus = next.selectedFocus.ifEmpty { null })
            } else {
                cur.copy(resultsView = next)
            }
        }
        if (picked) _resultsPicks.value++
    }

    private fun changeResults(change: (ResultsView) -> ResultsView) {
        // A change made now would be undone when the turn being loaded lands.
        if (historyJob?.isActive == true) return
        updateBoard { cur ->
            val v = cur.resultsView ?: return@updateBoard cur
            val next = change(v)
            // A pick kept through the change stays framed.
            cur.copy(
                resultsView = next,
                resultsFocus = (if (next.selected != null) next.selectedFocus else next.focus).ifEmpty { null },
            )
        }
    }

    /** When «Дальше» was tapped last: the second tap of a double tap must not reach the map under it. */
    private var resultsTappedAt: Long? = null

    /**
     * «Дальше» / «Сейчас ▸» (or system Back) on the results panel: closes it, clears its highlight
     * and forgets that it was open, so a restart opens the game without it.
     * [tapped]: a tap on the button, so a map tap within [pickGuardMs] after it is dropped.
     */
    fun dismissResults(tapped: Boolean = false) {
        if (tapped && _board.value.results != null) resultsTappedAt = clockMs()
        saveId?.let { settings.setResultsOpenAt(it, null) }
        closeResults()
    }

    private fun closeResults() {
        historyJob?.cancel()
        historyJob = null
        updateBoard { it.copy(results = null, resultsView = null, resultsFocus = null) }
    }

    private var historyJob: Job? = null

    /**
     * Opens the game's history at its last turn: the results of the last Advance, rebuilt by the
     * core ([GameRepository.replay]). Only between turns: not while results are open, a turn
     * runs or plays, nor in the tutorial; a game with no turn yet opens nothing.
     */
    fun openHistory() {
        val snapshot = _board.value
        val ready = snapshot.state as? GameUiState.Ready ?: return
        if (!turnResults || snapshot.results != null || _orders.value.busy || snapshot.playback != null || historyJob?.isActive == true) return
        if (remote != null) {
            val replay = remote.last ?: return
            cancelOrder()
            closeSheet()
            cancelReady()
            // The server provides only the latest turn, not a local replay archive.
            val view = ResultsView.of(replay.copy(turn = 0, turns = 1), ready.game.human,
                powerOrder(ready.game.variant, replay.phases), atEnd = false) ?: return
            updateBoard { it.copy(results = view.model, resultsView = view) }
            return
        }
        showTurn(ready, -1, atEnd = false, keep = null)
    }

    /**
     * ◀ ([step] -1) / ▶ (1) on the results strip: the previous or next part of the shown turn,
     * past its ends the last part of the previous turn or the first part of the next one.
     */
    fun stepResults(step: Int) {
        val snapshot = _board.value
        val v = snapshot.resultsView ?: return
        val ready = snapshot.state as? GameUiState.Ready ?: return
        if (historyJob?.isActive == true) return
        val part = v.part + step
        if (part in v.model.parts.indices) {
            chooseResultsPart(part)
            return
        }
        val turn = v.turn
        when {
            // The results of the Advance that just ran are the last turn; its number comes with the one before.
            turn == null -> if (step < 0 && v.earlier) showTurn(ready, BEFORE_LAST, atEnd = true, keep = v.filter)
            turn + step in 0 until v.turns -> showTurn(ready, turn + step, atEnd = step < 0, keep = v.filter)
        }
    }

    /** Asks the core for turn [turn] (-1: the last; [BEFORE_LAST]) and shows it in the results panel. */
    private fun showTurn(ready: GameUiState.Ready, turn: Int, atEnd: Boolean, keep: ResultsFilter?) {
        val opening = !locked
        historyJob = scope.launch {
            try {
                val replay = if (turn == BEFORE_LAST) {
                    val turns = repository.replay(ready.gameId, -1).turns
                    if (turns < 2) return@launch
                    repository.replay(ready.gameId, turns - 2)
                } else {
                    repository.replay(ready.gameId, turn)
                }
                val human = ready.game.human
                var view = ResultsView.of(replay, human, powerOrder(ready.game.variant, replay.phases), atEnd) ?: return@launch
                if (keep != null) view = view.copy(filter = keep).withPart(view.part)
                // Closed meanwhile, another game, or a turn started: the answer is stale.
                if (_board.value.state !== ready || (!opening && !locked) || (opening && (locked || _orders.value.busy))) return@launch
                if (opening) {
                    updateOrders { OrderSession.cancel(it) }
                    closeSheet()
                    _readyConfirm.value = null
                }
                updateBoard {
                    it.copy(
                        results = view.model,
                        resultsView = view,
                        resultsFocus = view.focus.ifEmpty { null },
                    )
                }
            } catch (e: CoreException) {
                // The history stays as it was; nothing to show for this turn.
            }
        }
    }

    private fun nextJustTapped(): Boolean = resultsTappedAt?.let { clockMs() - it < pickGuardMs } == true

    private val locked: Boolean get() = _board.value.results != null

    /**
     * Builds the turn results for [phases], played from [before] into [after]; the tutorial and an
     * empty Advance return null.
     */
    private fun buildResults(
        phases: List<PhaseReportDto>,
        before: StateDto,
        after: StateDto,
    ): Pair<TurnResultsModel, ResultsView>? {
        if (!turnResults || phases.isEmpty()) return null
        val model = TurnResultsModel.from(phases, after.human, powerOrder(after.variant, phases))
        val view = ResultsView.of(model, phases, before, after.human, earlier = hasHistory(before))
        return model to view
    }

    /**
     * [state] comes after at least one turn: it is not its variant's start phase. True while the
     * variants are not known (the history then opens nothing when there is none).
     */
    fun hasHistory(state: StateDto): Boolean =
        if (remote != null) remote.last != null
        else variantTable?.get(state.variant)?.startPhase?.let { it != state.phase } ?: true

    /** The powers of [variant] in the core's order (the order of the power filters). */
    fun powerOrder(variant: String, phases: List<io.github.ray.greatpowers.shared.model.PhaseReportDto>): List<String> =
        variantTable?.get(variant)?.nations ?: phases.flatMap { p -> p.orders.map { it.nation } }.distinct().sorted()

    /** The core's variants by id, from its Variants on the first game shown; null until then. */
    @Volatile private var variantTable: Map<String, VariantDto>? = null

    /**
     * The solo target of [variant]. The first call asks the core for its variants; a failed call
     * leaves the target unknown (the bar shows the count alone) until a later published state
     * (a new game, a load, or a turn without animation) asks again and succeeds.
     */
    private suspend fun soloScsOf(variant: String): Int? {
        val table = variantTable ?: try {
            repository.variants().associateBy { it.id }.also { variantTable = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return table?.get(variant)?.soloSCs
    }

    private fun updateOrders(f: (OrdersUiState) -> OrdersUiState) {
        if (readOnly) return
        val next = _orders.updateAndGet(f)
        _selected.value = next.selected
    }

    /** Applies a panel tap at [tap] (null: position unknown) unless it is the second tap of a double tap. */
    private fun guarded(tap: PanelTap?, f: (OrdersUiState) -> OrdersUiState) {
        if (locked) return
        val now = clockMs()
        val prev = lastPanelTap
        if (tap != null && prev != null && now - prev.first < pickGuardMs && tap.near(prev.second)) return
        val before = _orders.value
        updateOrders(f)
        val after = _orders.value
        if (after.draft != before.draft || after.orders != before.orders) {
            lastPanelTap = tap?.let { now to it }
            val opened = before.draft?.chip == null && after.draft?.chip != null && after.step is Step.Pick
            pickOpenedBy = if (opened) tap?.let { now to it } else null
        }
    }

    /**
     * True when a map tap at [tap] is the second tap of a slow double tap on the fan button that
     * opened the current pick (Move, Retreat, Support, Convoy): the fan leaves the screen with the
     * pick, so that tap lands on the map where the button was, often on a target (Denmark under
     * A yor's Move). It is dropped when it lands within [radius] (the button's hit radius, root
     * pixels) of the button tap, less than [OLD_BUTTON_GUARD_MS] later; a map tap elsewhere keeps
     * the [pickGuardMs] rule. Off when [pickGuardMs] is 0 (tests that tap faster).
     */
    fun mapTapOnOldButton(tap: PanelTap, radius: Float): Boolean {
        val (at, button) = pickOpenedBy ?: return false
        if (locked || pickGuardMs <= 0 || _orders.value.draft?.chip == null) return false
        if (clockMs() - at >= maxOf(pickGuardMs, OLD_BUTTON_GUARD_MS)) return false
        return tap.near(PanelTap(button.x, button.y, radius))
    }

    private val _graph = MutableStateFlow<GraphDto?>(null)

    /**
     * The graph (GraphJSON) of the map of the game shown, for the moves of another power's unit
     * ([io.github.ray.greatpowers.shared.orders.EnemyReach]); null until loaded or when the core
     * call failed. One core call per map: a game on the same map keeps it.
     */
    val graph: StateFlow<GraphDto?> = _graph.asStateFlow()

    /** Loads [variant]'s graph unless it is loaded; a failure leaves it null until the next game opens. */
    private suspend fun loadGraph(variant: String) {
        if (_graph.value?.variant == variant) return
        _graph.value = null
        _graph.value = try {
            repository.graph(variant)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private val _sheetOpen = MutableStateFlow(false)

    /** True while the orders sheet (`sheet:orders`) is open. */
    val sheetOpen: StateFlow<Boolean> = _sheetOpen.asStateFlow()

    fun openSheet() {
        if (locked) return
        _missingFirst.value = false
        _sheetOpen.value = true
        _hudHidden.value = false
    }

    private val _hudHidden = MutableStateFlow(false)

    /**
     * True while the player has hidden the game HUD's frame (the hide button of the top bar).
     * Session state: it lives as long as this holder, through rotation and resume, and only the
     * player changes it (opening the orders sheet shows the frame again).
     */
    val hudHidden: StateFlow<Boolean> = _hudHidden.asStateFlow()

    fun setHudHidden(hidden: Boolean) {
        if (hidden) closeSheet()
        _hudHidden.value = hidden
    }

    fun closeSheet() {
        _sheetOpen.value = false
        _missingFirst.value = false
    }

    private val _missingFirst = MutableStateFlow(false)

    /** True while the orders sheet lists the units without an order first (opened by Show of the Ready card). */
    val missingFirst: StateFlow<Boolean> = _missingFirst.asStateFlow()

    private val _readyConfirm = MutableStateFlow<ReadyCheck?>(null)

    /** What the Ready confirmation card (`ready-confirm`) shows, or null while it is closed. */
    val readyConfirm: StateFlow<ReadyCheck?> = _readyConfirm.asStateFlow()

    /**
     * A tap on Ready (`btn:ready`): with complete orders and no army move left without its convoy
     * the turn starts at once ([ready]); with orders missing ([OrderSession.shortfall]) or such a
     * move ([ConvoyOnly.unconvoyed]) it closes the open entry and the sheet and opens the
     * confirmation card instead. Nothing is submitted until [confirmReady].
     */
    fun requestReady() {
        if (readOnly) return
        val shown = _board.value.state as? GameUiState.Ready ?: return
        if (_readyConfirm.value != null || locked) return
        val s = _orders.value
        if (s.busy) return
        val check = ReadyCheck(OrderSession.shortfall(s), ConvoyOnly.unconvoyed(_graph.value, shown.game, s.orders))
        if (check.gap == null && check.convoys.isEmpty()) {
            _missingFirst.value = false
            ready()
            return
        }
        closeSheet()
        if (s.draft != null || s.selected != null) cancelOrder()
        _readyConfirm.value = check
    }

    /** "End turn anyway" on the confirmation card: closes it and runs the unchanged [ready] once. */
    fun confirmReady() {
        if (_readyConfirm.value == null) return
        _readyConfirm.value = null
        _missingFirst.value = false
        ready()
    }

    /**
     * "Show" on the confirmation card: closes it and opens the orders sheet, with the missing
     * orders on top when some are missing (a convoy warning alone keeps the usual order).
     */
    fun showMissing() {
        val check = _readyConfirm.value ?: return
        if (locked) return
        _readyConfirm.value = null
        _missingFirst.value = check.gap != null
        _sheetOpen.value = true
    }

    /** Back or a tap outside the confirmation card: closes it; nothing else changes. */
    fun cancelReady() {
        _readyConfirm.value = null
    }

    /**
     * System back inside a game: closes the results panel first (as «Дальше» does), then the Ready
     * confirmation card, then the orders sheet, then the open order entry (arc or pick). False
     * otherwise, so back goes on to the app navigator: a plain province selection (no arc) does
     * not hold back the way Home.
     */
    fun back(): Boolean {
        if (locked) {
            dismissResults()
            return true
        }
        if (_readyConfirm.value != null) {
            cancelReady()
            return true
        }
        if (_sheetOpen.value) {
            closeSheet()
            return true
        }
        val s = _orders.value
        if (s.busy || s.draft == null) return false
        cancelOrder()
        return true
    }

    /**
     * A tap on a province of the map; during a target pick only offered provinces count. A tap on
     * the empty map (null) also closes the orders sheet. Ends any double-tap window.
     */
    fun select(province: String?) {
        if (locked || mapTapDropped() || nextJustTapped()) return
        lastPanelTap = null
        pickOpenedBy = null
        if (province == null) closeSheet()
        updateOrders { OrderSession.tapProvince(it, province) }
    }

    /** A tap on the dislodged unit of [province] (Retreat phase): opens its Retreat/Disband order. Ends any double-tap window. */
    fun selectDislodged(province: String) {
        if (locked || mapTapDropped() || nextJustTapped()) return
        lastPanelTap = null
        pickOpenedBy = null
        updateOrders { OrderSession.tapProvince(it, province, dislodged = true) }
    }

    /**
     * The fan's type buttons leave the screen when a target pick opens, so the second tap of a
     * double tap on one lands on the map: within [pickGuardMs] of the panel tap that opened the
     * pick, a map tap is dropped instead of picking the target under the old button.
     */
    private fun mapTapDropped(): Boolean {
        val prev = lastPanelTap ?: return false
        return clockMs() - prev.first < pickGuardMs && _orders.value.draft?.chip != null
    }

    /** A unit tile or a "no order" row: selects [province]'s unit and starts its own order (never a pick target). Ends any double-tap window. */
    fun selectUnit(province: String) {
        if (locked) return
        lastPanelTap = null
        pickOpenedBy = null
        updateOrders { OrderSession.selectUnit(it, province) }
    }

    fun chooseType(chip: String, tap: PanelTap? = null) = guarded(tap) { OrderSession.chooseType(it, chip) }

    fun backToTypes(tap: PanelTap? = null) = guarded(tap) { OrderSession.backToTypes(it) }

    fun setViaConvoy(on: Boolean, tap: PanelTap? = null) = guarded(tap) { OrderSession.setViaConvoy(it, on) }

    fun pick(token: String, tap: PanelTap? = null) = guarded(tap) { OrderSession.pick(it, token) }

    fun cancelOrder() = updateOrders { OrderSession.cancel(it) }

    /** The cancel chip of a source with an entered Adjustment order: removes that order ([OrderSession.cancelOrder]). */
    fun cancelEnteredOrder(tap: PanelTap? = null) = guarded(tap) { OrderSession.cancelOrder(it) }

    fun deleteOrder(source: String, tap: PanelTap? = null) = guarded(tap) { OrderSession.delete(it, source) }

    /** Starts a new game with its own save file (written on the first autosave). */
    fun newGame(config: NewGameConfig = DEFAULT_CONFIG) {
        saveId = store?.newSaveId()
        start { repository.newGame(config) }
    }

    /**
     * Opens the saved game [id] from the store and keeps writing to the same file. A read or
     * core error (a damaged file, a future version) shows as the Failed state with the message.
     */
    fun loadFromStore(id: String) {
        saveId = id
        start(restore = true) {
            val json = try {
                store?.read(id) ?: throw CoreException("save", "no save store")
            } catch (e: CoreException) {
                throw e
            } catch (e: Exception) {
                throw CoreException("save", "cannot read saved game: ${e.message}", e)
            }
            repository.load(json)
        }
    }

    /** Shows a save (e.g. a debug scenario) without ever writing it to the saved-games list. */
    fun loadTransient(saveJson: String) {
        saveId = null
        start { repository.load(saveJson) }
    }

    /** Loads a save (e.g. a scenario fixture) and shows it. */
    fun load(saveJson: String) = loadTransient(saveJson)

    private fun stopClock() {
        animJob?.cancel()
        animJob = null
        _animElapsed.value = 0
    }

    /** [restore]: a saved game whose turn results were open when it was left opens on them again. */
    private fun start(restore: Boolean = false, open: suspend () -> GameHandleDto) {
        job?.cancel()
        stopClock()
        historyJob?.cancel()
        historyJob = null
        val previous = (_board.value.state as? GameUiState.Ready)?.gameId
        // Nothing of the previous game's UI survives into the next one.
        updateBoard { BoardSnapshot(state = GameUiState.Loading) }
        updateOrders { OrdersUiState() }
        closeSheet()
        _readyConfirm.value = null
        resultsTappedAt = null
        lastPanelTap = null
        pickOpenedBy = null
        lastSubmit = null
        lastAdvance = null
        job = scope.launch {
            if (previous != null) runCatching { repository.deleteGame(previous) }
            try {
                val game = open()
                publish(game.gameId, game.state)
                autosave(game.gameId)
                val open = saveId?.let { settings.resultsOpenAt(it) }
                if (restore && turnResults && open != null && open == phaseKey(game.state)) {
                    (_board.value.state as? GameUiState.Ready)?.let { showTurn(it, -1, atEnd = false, keep = null) }
                }
                // After the game shows and is saved: the graph only adds the moves of other powers' units.
                loadGraph(game.state.variant)
            } catch (e: CoreException) {
                updateBoard { it.copy(state = GameUiState.Failed(e.message.orEmpty())) }
            }
        }
    }

    /**
     * Shows [state], then its order tree. The game state goes first: whoever sees the new tree
     * or [OrdersUiState.busy] cleared (the Ready button, tests) also sees the new phase.
     * [updateSnapshot] transforms the published [BoardSnapshot] atomically right before it shows,
     * with no core call in between.
     */
    private suspend fun publish(
        gameId: String,
        state: StateDto,
        updateSnapshot: (BoardSnapshot) -> BoardSnapshot = { it },
    ) {
        val entry = treeFor(gameId, state)
        val soloScs = soloScsOf(state.variant)
        val nextState = GameUiState.Ready(gameId, state, soloScs, variantTable?.get(state.variant)?.nations.orEmpty())
        updateBoard { cur -> updateSnapshot(cur.copy(state = nextState)) }
        updateOrders { OrderSession.withEntry(entry, state.pendingOrders[state.human].orEmpty()) }
    }

    private suspend fun treeFor(gameId: String, state: StateDto): OrderEntry? =
        if (state.human.isEmpty() || state.finished) null else OrderEntry(repository.legalOrders(gameId, state.human))

    /**
     * Ready: Submit the entered orders (units without an order get the core default), then
     * Advance. Runs in the background with [OrdersUiState.busy] set; a second Ready while busy
     * does nothing. When Submit rejects an order, its row shows the error and Advance is NOT
     * called, so the player can fix the order first.
     */
    fun ready() {
        if (locked || readOnly) return
        val ready = _board.value.state as? GameUiState.Ready ?: return
        var started = false
        updateOrders { s ->
            if (s.busy) s else s.copy(busy = true, draft = null, selected = null, error = null, lastEntered = null, limitFull = null).also { started = true }
        }
        if (!started) return
        _sheetOpen.value = false
        if (remote != null) {
            remote.submit(OrderSession.submitList(_orders.value))
            return
        }
        job = scope.launch {
            try {
                val human = ready.game.human
                if (human.isNotEmpty()) {
                    val res = repository.submit(ready.gameId, human, OrderSession.submitList(_orders.value))
                    lastSubmit = res
                    val errors = res.results.filter { !it.ok }.associate { baseOf(it.order.first()) to it.error.orEmpty() }
                    if (errors.isNotEmpty()) {
                        updateOrders { it.copy(busy = false, rowErrors = errors) }
                        // The errors are shown on the rows of the sheet.
                        _sheetOpen.value = true
                        return@launch
                    }
                    // On disk before the bots run, so a kill during the Advance restarts into
                    // this phase with the submitted orders in pendingOrders (architecture §9).
                    autosave(ready.gameId)
                }
                val adv = repository.advance(ready.gameId)
                lastAdvance = adv
                if (turnResults && adv.phases.isNotEmpty()) saveId?.let { settings.setResultsOpenAt(it, phaseKey(adv.state)) }
                val play = settings.animation.value && io.github.ray.greatpowers.shared.anim.TurnTimeline.hasWork(adv.phases)
                if (play) {
                    // Persist the resolved state before Skip appears or any animation is played.
                    autosave(ready.gameId)
                    // The board stays on the pre-Advance state until the animation ends. No
                    // State, LegalOrders or Save call runs in that gap (VAL-ANIM-018).
                    updateBoard { it.copy(playback = Playback(adv.phases, adv.state, ready.gameId, ready.game)) }
                    startClock(TurnTimeline.durationOf(adv.phases))
                } else {
                    // On disk before the panel opens. The panel opens together with the new
                    // phase (never over the old board) and before its order entry.
                    autosave(ready.gameId)
                    publish(ready.gameId, adv.state) { cur ->
                        val opened = buildResults(adv.phases, ready.game, adv.state)
                        cur.copy(
                            results = opened?.first ?: cur.results,
                            resultsView = opened?.second ?: cur.resultsView,
                            resultsFocus = if (opened != null) null else cur.resultsFocus,
                        )
                    }
                    if (adv.phases.isNotEmpty()) emitTurnCue(ready.gameId, adv.state, adv.phases)
                }
            } catch (e: CoreException) {
                updateOrders { it.copy(busy = false, error = e.message.orEmpty()) }
                _sheetOpen.value = true
            }
        }
    }

    /**
     * Runs the overlay clock from [clockMs] unless a test froze it with [manualAnimTime].
     * The clock lives here, not in a composition effect, so a recomposition cannot restart it.
     * A freeze while the clock is running pauses it. Time spent frozen is not part of the motion.
     */
    private fun startClock(durationMs: Int) {
        stopClock()
        if (manualAnimTimeVolatile != null) return
        val slow = animSlowdown
        animJob = scope.launch {
            var elapsedBase = 0
            var segmentStart = clockMs()
            fun since(start: Long) = ((clockMs() - start) / slow).toInt().coerceAtLeast(0)
            while (isActive && _board.value.playback != null) {
                if (manualAnimTimeVolatile != null) {
                    if (segmentStart >= 0L) {
                        elapsedBase += since(segmentStart)
                        segmentStart = -1L
                    }
                    delay(16)
                    continue
                }
                if (segmentStart < 0L) segmentStart = clockMs()
                val elapsed = elapsedBase + since(segmentStart)
                _animElapsed.value = elapsed
                if (elapsed >= durationMs) {
                    finishAnimation()
                    break
                }
                delay(16)
            }
        }
    }

    /**
     * Ends the animation on the Advance result. The new phase is visible immediately; the next
     * order tree arrives afterwards, and Ready stays busy until it does.
     */
    fun finishAnimation() {
        val play = _board.value.playback ?: return
        // From memory only: no core call runs between the Advance and the end of the animation (VAL-ANIM-018).
        val opened = buildResults(play.reports, play.before, play.after)
        // The game's first Ready state loaded the table; the variant does not change within a game.
        val variant = variantTable?.get(play.after.variant)
        val nextState = GameUiState.Ready(play.gameId, play.after, variant?.soloSCs, variant?.nations.orEmpty())
        var won = false
        updateBoard { cur ->
            if (cur.playback != play) {
                won = false
                cur
            } else {
                won = true
                cur.copy(
                    state = nextState,
                    playback = null,
                    results = opened?.first ?: cur.results,
                    resultsView = opened?.second ?: cur.resultsView,
                    resultsFocus = if (opened != null) null else cur.resultsFocus,
                )
            }
        }
        if (!won) return
        stopClock()
        updateOrders { it.copy(orders = emptyMap(), lastEntered = null, limitFull = null, rowErrors = emptyMap()) }
        emitTurnCue(play.gameId, play.after, play.reports)
        job = scope.launch {
            try {
                val entry = treeFor(play.gameId, play.after)
                updateOrders { OrderSession.withEntry(entry, play.after.pendingOrders[play.after.human].orEmpty()) }
            } catch (e: CoreException) {
                updateOrders { it.copy(busy = false, error = e.message.orEmpty()) }
            }
        }
    }

    private fun emitTurnCue(gameId: String, after: StateDto, reports: List<PhaseReportDto>) {
        _turnCues.tryEmit(CompletedTurn(gameId, TurnCue.of(after, reports)))
    }

    /**
     * Writes the current core state into the game's save file and refreshes the index. Runs
     * after every accepted Submit, after every completed Advance and after a game opened, so a
     * killed process restarts from the last completed state (architecture §9). No Save call
     * runs while a turn animation plays: the resolved save is written before playback. A failed write
     * (core error, disk error) never breaks the game; the next phase writes again.
     */
    private suspend fun autosave(gameId: String) {
        val id = saveId ?: return
        val store = store ?: return
        try {
            store.write(id, repository.save(gameId))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The save file keeps the last complete state; the game and the UI continue.
        }
    }

    private val paused = androidx.compose.runtime.mutableStateOf(false)

    fun setRemotePaused(value: Boolean) {
        if (remote != null) paused.value = value
    }

    val readOnly: Boolean get() = paused.value || remote?.editable == false

    fun remoteRejected() {
        if (remote != null) updateOrders { it.copy(busy = false) }
    }

    init {
        if (remote != null) {
            require(store == null)
            val remoteState = remote.state
            updateBoard { it.copy(state = GameUiState.Ready(remoteState.gameId, remoteState)) }
            _orders.value = OrderSession.withEntry(OrderEntry(remote.legal), remoteState.pendingOrders[remoteState.human].orEmpty())
                .copy(busy = remote.awaitingConfirmation)
            if (!remote.awaitingConfirmation) openHistory()
            scope.launch {
                val solo = soloScsOf(remoteState.variant)
                updateBoard { cur ->
                    cur.copy(state = GameUiState.Ready(remoteState.gameId, remoteState, solo, variantTable?.get(remoteState.variant)?.nations.orEmpty()))
                }
                loadGraph(remoteState.variant)
            }
        }
    }

    companion object {
        /** Double-tap window of panel taps: Android's double-tap timeout. */
        const val PICK_GUARD_MS = 300L

        /**
         * Window of [mapTapOnOldButton]: a slow phone can make the first tap seem to do nothing,
         * so the player taps the same button again well after [PICK_GUARD_MS].
         */
        const val OLD_BUTTON_GUARD_MS = 600L

        /** [showTurn]'s turn: the one before the last. */
        private const val BEFORE_LAST = -2

        /** The phase [state] is in, as [AppSettings.resultsOpenAt] keeps it ("Fall 1901 Movement"). */
        fun phaseKey(state: StateDto): String = "${state.phase.season} ${state.phase.year} ${state.phase.type}"

        val DEFAULT_CONFIG = NewGameConfig(variant = "classical", seed = 1, human = "England", botLevel = "random")
    }
}

/** Milliseconds of a monotonic clock (never the wall clock). */
fun monotonicMs(): () -> Long {
    val start = TimeSource.Monotonic.markNow()
    return { start.elapsedNow().inWholeMilliseconds }
}

/** Where a panel tap went down (panel pixels) and the touch slop in pixels. */
data class PanelTap(val x: Float, val y: Float, val slop: Float) {
    fun near(o: PanelTap): Boolean {
        val dx = x - o.x
        val dy = y - o.y
        val r = maxOf(slop, o.slop)
        return dx * dx + dy * dy <= r * r
    }
}
