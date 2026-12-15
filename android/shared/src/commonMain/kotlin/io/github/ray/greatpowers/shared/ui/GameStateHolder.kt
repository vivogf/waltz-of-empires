package io.github.ray.greatpowers.shared.ui
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.map.resultOrderAt
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.NewGameConfig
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.TimeSource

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
) {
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

    private val _state = MutableStateFlow<GameUiState>(GameUiState.Idle)
    val state: StateFlow<GameUiState> = _state.asStateFlow()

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

    private val _playback = MutableStateFlow<Playback?>(null)

    /** The PhaseReports currently playing, or null when the map shows [state]. */
    val playback: StateFlow<Playback?> = _playback.asStateFlow()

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

    private val _results = MutableStateFlow<TurnResultsModel?>(null)

    /**
     * The results panel's content after a resolved turn (architecture §4.6), or null while it is
     * closed. Set when the turn animation ends or is skipped, or right after the Advance with the
     * animation off; [dismissResults] clears it. While it is set no order entry starts, Ready
     * does nothing and the orders sheet stays closed. A saved game remembers that they were open
     * ([AppSettings.resultsOpenAt]) until they are closed, so a restart opens them again.
     */
    val results: StateFlow<TurnResultsModel?> = _results.asStateFlow()

    private val _resultsView = MutableStateFlow<ResultsView?>(null)

    /**
     * What the map draws while the results are open (the chosen phase, filter and conflict), or
     * null while they are closed; set and cleared together with [results].
     */
    val resultsView: StateFlow<ResultsView?> = _resultsView.asStateFlow()

    private val _resultsFocus = MutableStateFlow<List<String>?>(null)

    /**
     * The provinces the camera frames after the player chose a phase, a filter or a conflict, or
     * null (the results opened and nothing was chosen yet: the camera stays where it is).
     */
    val resultsFocus: StateFlow<List<String>?> = _resultsFocus.asStateFlow()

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
        if (_resultsView.value?.before == true) return
        changeSelection { it.tap(index) }
    }

    /** A province of the results map chosen by its accessible node: the order of the unit shown there. */
    fun tapResultProvince(province: String?) {
        val v = _resultsView.value ?: return
        tapResult(province?.let { resultOrderAt(v.marks, it) })
    }

    /** ‹ ([step] -1) / › (1) on the results panel: the previous or next order, framed ([ResultsView.stepOrder]). */
    fun stepResultOrder(step: Int) = changeSelection { it.stepOrder(step) }

    /**
     * «До хода» on the results panel: the map shows the board before the part and back. The camera
     * stays and so does the picked order, shown again with the results.
     */
    fun toggleResultsBefore() {
        if (historyJob?.isActive == true) return
        val v = _resultsView.value ?: return
        _resultsView.value = v.copy(before = !v.before)
    }

    /** Changes the picked order; the camera frames a new pick and stays where it is when the pick is dropped. */
    private fun changeSelection(change: (ResultsView) -> ResultsView) {
        if (historyJob?.isActive == true) return
        val v = _resultsView.value ?: return
        val next = change(v)
        _resultsView.value = next
        if (next.selected != null && next.selected != v.selected) {
            _resultsPicks.value++
            _resultsFocus.value = next.selectedFocus.ifEmpty { null }
        }
    }

    private fun changeResults(change: (ResultsView) -> ResultsView) {
        // A change made now would be undone when the turn being loaded lands.
        if (historyJob?.isActive == true) return
        val v = _resultsView.value ?: return
        val next = change(v)
        _resultsView.value = next
        // A pick kept through the change stays framed.
        _resultsFocus.value = (if (next.selected != null) next.selectedFocus else next.focus).ifEmpty { null }
    }

    /** When «Дальше» was tapped last: the second tap of a double tap must not reach the map under it. */
    private var resultsTappedAt: Long? = null

    /**
     * «Дальше» / «Сейчас ▸» (or system Back) on the results panel: closes it, clears its highlight
     * and forgets that it was open, so a restart opens the game without it.
     * [tapped]: a tap on the button, so a map tap within [pickGuardMs] after it is dropped.
     */
    fun dismissResults(tapped: Boolean = false) {
        if (tapped && _results.value != null) resultsTappedAt = clockMs()
        saveId?.let { settings.setResultsOpenAt(it, null) }
        closeResults()
    }

    private fun closeResults() {
        historyJob?.cancel()
        historyJob = null
        _results.value = null
        _resultsView.value = null
        _resultsFocus.value = null
    }

    private var historyJob: Job? = null

    /**
     * Opens the game's history at its last turn: the results of the last Advance, rebuilt by the
     * core ([GameRepository.replay]). Only between turns: not while results are open, a turn
     * runs or plays, nor in the tutorial; a game with no turn yet opens nothing.
     */
    fun openHistory() {
        val ready = _state.value as? GameUiState.Ready ?: return
        if (!turnResults || locked || _orders.value.busy || _playback.value != null || historyJob?.isActive == true) return
        showTurn(ready, -1, atEnd = false, keep = null)
    }

    /**
     * ◀ ([step] -1) / ▶ (1) on the results strip: the previous or next part of the shown turn,
     * past its ends the last part of the previous turn or the first part of the next one.
     */
    fun stepResults(step: Int) {
        val v = _resultsView.value ?: return
        val ready = _state.value as? GameUiState.Ready ?: return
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
                if (_state.value !== ready || (!opening && !locked) || (opening && (locked || _orders.value.busy))) return@launch
                if (opening) {
                    updateOrders { OrderSession.cancel(it) }
                    closeSheet()
                    _readyConfirm.value = null
                }
                _resultsFocus.value = view.focus.ifEmpty { null }
                _resultsView.value = view
                _results.value = view.model
            } catch (e: CoreException) {
                // The history stays as it was; nothing to show for this turn.
            }
        }
    }

    private fun nextJustTapped(): Boolean = resultsTappedAt?.let { clockMs() - it < pickGuardMs } == true

    private val locked: Boolean get() = _results.value != null

    /**
     * Opens the turn results for [phases], played from [before] into [after]; the tutorial and an
     * empty Advance open none.
     */
    private fun openResults(phases: List<io.github.ray.greatpowers.shared.model.PhaseReportDto>, before: StateDto, after: StateDto) {
        if (!turnResults || phases.isEmpty()) return
        val model = TurnResultsModel.from(phases, after.human, powerOrder(after.variant, phases))
        _resultsFocus.value = null
        _resultsView.value = ResultsView.of(model, phases, before, after.human, earlier = hasHistory(before))
        _results.value = model
    }

    /**
     * [state] comes after at least one turn: it is not its variant's start phase. True while the
     * variants are not known (the history then opens nothing when there is none).
     */
    fun hasHistory(state: StateDto): Boolean =
        variantTable?.get(state.variant)?.startPhase?.let { it != state.phase } ?: true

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
        val shown = _state.value as? GameUiState.Ready ?: return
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
        _playback.value = null
        // Nothing of the previous game's UI survives into the next one.
        updateOrders { OrdersUiState() }
        closeSheet()
        _readyConfirm.value = null
        closeResults()
        resultsTappedAt = null
        lastPanelTap = null
        pickOpenedBy = null
        lastSubmit = null
        lastAdvance = null
        val previous = (_state.value as? GameUiState.Ready)?.gameId
        _state.value = GameUiState.Loading
        job = scope.launch {
            if (previous != null) runCatching { repository.deleteGame(previous) }
            try {
                val game = open()
                publish(game.gameId, game.state)
                autosave(game.gameId)
                val open = saveId?.let { settings.resultsOpenAt(it) }
                if (restore && turnResults && open != null && open == phaseKey(game.state)) {
                    (_state.value as? GameUiState.Ready)?.let { showTurn(it, -1, atEnd = false, keep = null) }
                }
                // After the game shows and is saved: the graph only adds the moves of other powers' units.
                loadGraph(game.state.variant)
            } catch (e: CoreException) {
                _state.value = GameUiState.Failed(e.message.orEmpty())
            }
        }
    }

    /**
     * Shows [state], then its order tree. The game state goes first: whoever sees the new tree
     * or [OrdersUiState.busy] cleared (the Ready button, tests) also sees the new phase.
     * [beforeShow] runs right before the new state shows, with no core call in between.
     */
    private suspend fun publish(gameId: String, state: StateDto, beforeShow: () -> Unit = {}) {
        val entry = treeFor(gameId, state)
        val soloScs = soloScsOf(state.variant)
        beforeShow()
        _state.value = GameUiState.Ready(gameId, state, soloScs, variantTable?.get(state.variant)?.nations.orEmpty())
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
        if (locked) return
        val ready = _state.value as? GameUiState.Ready ?: return
        var started = false
        updateOrders { s ->
            if (s.busy) s else s.copy(busy = true, draft = null, selected = null, error = null, lastEntered = null, limitFull = null).also { started = true }
        }
        if (!started) return
        _sheetOpen.value = false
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
                    _playback.value = Playback(adv.phases, adv.state, ready.gameId, ready.game)
                    startClock(TurnTimeline.durationOf(adv.phases))
                } else {
                    // On disk before the panel opens. The panel opens together with the new
                    // phase (never over the old board) and before its order entry.
                    autosave(ready.gameId)
                    publish(ready.gameId, adv.state) { openResults(adv.phases, ready.game, adv.state) }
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
            while (isActive && _playback.value != null) {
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
        val play = _playback.value ?: return
        _playback.value = null
        stopClock()
        // From memory only: no core call runs between the Advance and the end of the animation (VAL-ANIM-018).
        openResults(play.reports, play.before, play.after)
        // The game's first Ready state loaded the table; the variant does not change within a game.
        val variant = variantTable?.get(play.after.variant)
        _state.value = GameUiState.Ready(play.gameId, play.after, variant?.soloSCs, variant?.nations.orEmpty())
        job = scope.launch {
            try {
                val entry = treeFor(play.gameId, play.after)
                updateOrders { OrderSession.withEntry(entry, play.after.pendingOrders[play.after.human].orEmpty()) }
            } catch (e: CoreException) {
                updateOrders { it.copy(busy = false, error = e.message.orEmpty()) }
            }
        }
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
