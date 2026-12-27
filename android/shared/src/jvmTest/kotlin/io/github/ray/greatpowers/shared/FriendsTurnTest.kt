package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.ReplayDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.RemoteTurn
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FriendsTurnTest {
    private val state = CoreJson.decodeFromString<StateDto>(Fixtures.read("state_classical_england_s1901m.json"))
    private val legal = CoreJson.decodeFromString<OrderTreeDto>(Fixtures.read("legal_orders_classical_england_s1901m.json"))

    @Test
    fun confirmedOrdersGoOnlyToServerAndAcceptedOrdersAreLocked() = runTest {
        val core = FakeCoreEngine()
        val sent = mutableListOf<List<List<String>>>()
        val repo = GameRepository(core)
        val order = listOf("lon", "Move", "nth")
        val game = GameStateHolder(repo, this, remote = RemoteTurn(state, legal, null, true) { sent.add(it) })
        game.selectUnit("lon")
        game.chooseType("Move")
        game.pick("nth")
        game.requestReady()
        assertNotNull(game.readyConfirm.value)
        assertTrue(sent.isEmpty())
        game.confirmReady()
        game.ready()
        assertEquals(listOf(listOf(order)), sent)
        val accepted = state.copy(pendingOrders = mapOf(state.human to listOf(order)))
        val waiting = GameStateHolder(repo, this, remote = RemoteTurn(accepted, legal, null, false) { error("locked") })
        waiting.selectUnit("lon")
        waiting.deleteOrder("lon")
        waiting.ready()
        assertEquals(order, waiting.orders.value.orders["lon"])
        assertNull(waiting.orders.value.draft)
        assertNull(waiting.saveId)
        testScheduler.runCurrent()
        assertTrue(core.calls.all { it.startsWith("Variants(") || it.startsWith("GraphJSON(") })
    }

    @Test
    fun reopeningUnconfirmedOrdersKeepsThemLockedUntilRejectedWithoutAutoSubmitting() = runTest {
        val order = listOf("lon", "Move", "nth")
        val local = state.copy(pendingOrders = mapOf(state.human to listOf(order)))
        val remote = RemoteTurn(local, legal, null, editable = true, awaitingConfirmation = true) {
            error("only the explicit retry action can resubmit")
        }
        val game = GameStateHolder(GameRepository(FakeCoreEngine()), this, remote = remote)
        game.deleteOrder("lon")
        game.ready()
        assertEquals(order, game.orders.value.orders["lon"])
        assertTrue(game.orders.value.busy)
        assertNull(game.resultsView.value)
        assertNull(game.saveId)
        game.remoteRejected()
        game.deleteOrder("lon")
        assertTrue(game.orders.value.orders.isEmpty())
    }

    @Test
    fun newPhaseShowsLastResultWithoutUsingLocalHistoryOrPreviousOrders() = runTest {
        val core = FakeCoreEngine()
        val advance = CoreJson.decodeFromString<AdvanceDto>(Fixtures.read("advance_classical_england_s1901m.json"))
        val tree = CoreJson.decodeFromString<OrderTreeDto>(Fixtures.read("legal_orders_classical_england_f1901m.json"))
        val replay = ReplayDto(4, 5, advance.phases, state)
        val game = GameStateHolder(GameRepository(core), this, remote = RemoteTurn(advance.state, tree, replay, true) {})
        assertEquals(advance.phases, game.resultsView.value?.reports)
        assertTrue(game.orders.value.orders.isEmpty())
        game.dismissResults()
        game.openHistory()
        assertEquals(false, game.resultsView.value?.hasPrevious)
        testScheduler.runCurrent()
        assertTrue(core.calls.none { it.startsWith("Replay(") })
    }
}
