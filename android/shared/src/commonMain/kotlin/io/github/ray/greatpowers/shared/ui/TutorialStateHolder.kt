package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.tutorial.AttemptOutcome
import io.github.ray.greatpowers.shared.tutorial.TutorialScenario
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Interactive real-Europe tutorial: runs deterministic `classical` scenarios via
 * [GameStateHolder.loadTransient] (never written to the saved games list), tracks the active
 * lesson, lets the player apply Plan A / Plan B (or tap their own orders on the map),
 * records each turn's [AttemptOutcome] per lesson for side-by-side comparison, and reloads the
 * scenario on [retry].
 */
class TutorialStateHolder(
    repository: GameRepository,
    private val scope: CoroutineScope,
    settings: AppSettings = MemoryAppSettings(),
) {
    /** The lessons explain outcomes directly: no turn-results drawer covers the board. */
    val game = GameStateHolder(repository, scope, settings = settings, turnResults = false)

    private val _step = MutableStateFlow(TutorialScenarios.LESSON_MOVE_HOLD)

    /** Active lesson number (1..[TutorialScenarios.TOTAL]). */
    val step: StateFlow<Int> = _step.asStateFlow()

    private val _selectedPlan = MutableStateFlow<String?>(null)

    /** Currently matched/selected plan id (`plan-1`, `plan-2`), or null for custom/empty orders. */
    val selectedPlan: StateFlow<String?> = _selectedPlan.asStateFlow()

    private val _resolved = MutableStateFlow(false)

    /** True once the current scenario's turn has finished resolving (Retry & outcome shown). */
    val resolved: StateFlow<Boolean> = _resolved.asStateFlow()

    private val _attempts = MutableStateFlow<Map<Int, List<AttemptOutcome>>>(emptyMap())

    /** Recorded outcomes keyed by lesson number, one latest entry per plan id. */
    val attempts: StateFlow<Map<Int, List<AttemptOutcome>>> = _attempts.asStateFlow()

    val currentScenario: TutorialScenario
        get() = TutorialScenarios.forLesson(_step.value)

    private var watch: Job? = null
    private var submittedOrders: Map<String, List<String>> = emptyMap()

    /** Starts the interactive tutorial at [lesson] (defaults to Move and Hold). */
    fun start(lesson: Int = TutorialScenarios.LESSON_MOVE_HOLD) {
        val target = lesson.coerceIn(TutorialScenarios.LESSON_MOVE_HOLD, TutorialScenarios.TOTAL)
        _step.value = target
        _attempts.value = emptyMap()
        loadLesson(target)
    }

    /** Reloads the current lesson's scenario while keeping recorded attempts for comparison. */
    fun retry() {
        loadLesson(_step.value)
    }

    /** Advances to the next interactive lesson. */
    fun next() {
        val cur = _step.value
        if (!TutorialScenarios.hasNext(cur)) return
        val nextLesson = cur + 1
        _step.value = nextLesson
        loadLesson(nextLesson)
    }

    /** Shows the plan instructions or fills in the orders of an advanced plan. */
    fun applyPlan(index: Int) {
        val scenario = currentScenario
        val plan = scenario.planByIndex(index) ?: return
        val ready = game.state.value as? GameUiState.Ready ?: return
        if (ready.game.phase != scenario.startPhase || game.orders.value.busy || _resolved.value) return
        if (scenario.teachesOrderEntry) {
            if (!scenario.canRun(game.orders.value.orders)) _selectedPlan.value = plan.id
            return
        }
        val existing = game.orders.value.orders.keys.toList()
        for (src in existing) game.deleteOrder(src)
        for (order in plan.orders) {
            if (order.size < 2) continue
            game.selectUnit(order[0])
            game.chooseType(order[1])
            for (tok in order.drop(2)) game.pick(tok)
        }
        _selectedPlan.value = plan.id
    }

    /** Runs the current turn directly (skipping the missing-order confirmation card). */
    fun runTurn() {
        val scenario = currentScenario
        val ready = game.state.value as? GameUiState.Ready ?: return
        if (ready.game.phase != scenario.startPhase || game.orders.value.busy || _resolved.value) return
        if (!scenario.canRun(game.orders.value.orders)) return
        submittedOrders = game.orders.value.orders
        game.ready()
    }

    private fun loadLesson(lesson: Int) {
        watch?.cancel()
        val scenario = TutorialScenarios.forLesson(lesson)
        _selectedPlan.value = scenario.plan2.id.takeIf { scenario.teachesOrderEntry }
        _resolved.value = false
        submittedOrders = emptyMap()
        game.loadTransient(scenario.saveJson)
        var sawStart = false
        watch = scope.launch {
            combine(game.state, game.orders, game.playback) { s, o, p ->
                Triple((s as? GameUiState.Ready)?.game?.phase, o.orders, p != null)
            }.collect { (phase, orders, playing) ->
                if (phase == null || playing) return@collect
                if (phase == scenario.startPhase) {
                    sawStart = true
                    val ordersChanged = orders != submittedOrders
                    if (orders.isNotEmpty()) submittedOrders = orders
                    if (!scenario.teachesOrderEntry || (ordersChanged && scenario.canRun(orders))) {
                        _selectedPlan.value = TutorialScenarios.matchPlanId(scenario, orders)
                    }
                } else if (sawStart && !_resolved.value) {
                    val outcome = TutorialScenarios.evaluate(scenario, submittedOrders, game.lastAdvance)
                    if (scenario.teachesOrderEntry) {
                        _selectedPlan.value = scenario.plan(outcome.planId)?.id
                    }
                    _attempts.update { all ->
                        val prev = all[lesson].orEmpty().filterNot { it.planId == outcome.planId }
                        all + (lesson to (prev + outcome))
                    }
                    _resolved.value = true
                }
            }
        }
    }

    /** Stops following the game when the tutorial is left. */
    fun stop() {
        watch?.cancel()
        watch = null
    }
}
