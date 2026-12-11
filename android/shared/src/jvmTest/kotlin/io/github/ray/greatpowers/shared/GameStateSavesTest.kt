package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.parseSaveJson
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.FakeSaveStore
import io.github.ray.greatpowers.shared.testing.Fixtures
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The autosave lifecycle (architecture §9) against the fixture-driven fake engine: a save file
 * after opening, after every accepted Submit (durable before the Advance runs) and after every
 * completed Advance; Continue keeps the same file; a transient load writes nothing.
 */
class GameStateSavesTest {
    private val engine = FakeCoreEngine()
    private val store = FakeSaveStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * The fake engine's Submit replays the scripted 4-order result (one order illegal), which
     * would send every Ready into the error path. These tests need an accepted Submit, so the
     * wrapper marks every order of the request ok.
     */
    private val cleanSubmit = object : CoreEngine by engine {
        override suspend fun submit(gameId: String, nation: String, orders: String): String {
            // Keep the fake's internal state tracking in sync (submittedThisStep).
            engine.submit(gameId, nation, orders)
            val n = Json.parseToJsonElement(orders).jsonObject.getValue("orders").jsonArray.size
            val results = (0 until n).joinToString(",") { """{"order":["x"],"ok":true}""" }
            return """{"accepted":$n,"results":[$results]}"""
        }
    }

    private fun holder(): GameStateHolder {
        val h = GameStateHolder(GameRepository(cleanSubmit), scope, store = store)
        h.newGame()
        await { (h.state.value as? GameUiState.Ready) != null }
        return h
    }

    private fun await(timeoutMs: Long = 5_000, cond: () -> Boolean) {
        val start = System.nanoTime()
        while (!cond()) {
            if ((System.nanoTime() - start) / 1_000_000 > timeoutMs) throw AssertionError("condition not met in ${timeoutMs}ms")
            Thread.sleep(10)
        }
    }

    @Test
    fun initialSaveAfterNewGame() = runBlocking {
        val h = holder()
        assertEquals(listOf("s1"), store.writes)
        val save = parseSaveJson(store.files.getValue("s1"))!!
        assertEquals("Spring", save.phase.season)
        assertEquals("England", save.human)
        val row = store.list().single()
        assertEquals("Spring 1901 Movement", row.entry.phaseLabel)
        assertEquals("classical", row.entry.variant)
        scope.cancel()
    }

    @Test
    fun submitSaveKeepsOrdersBeforeAdvanceThenAdvanceSaveReplacesIt() {
        // Advance waits on a gate, so the test observes the file exactly as a kill mid-turn would.
        val gate = CompletableDeferred<Unit>()
        val gated = object : CoreEngine by cleanSubmit {
            override suspend fun advance(gameId: String): String {
                gate.await()
                return engine.advance(gameId)
            }
        }
        val h = GameStateHolder(GameRepository(gated), scope, store = store)
        h.newGame()
        await { (h.state.value as? GameUiState.Ready) != null }
        h.select("lon")
        h.chooseType("Move")
        h.pick("nth")
        h.select("edi")
        h.chooseType("Move")
        h.pick("nrg")
        h.select("lvp")
        h.chooseType("Move")
        h.pick("yor")
        h.ready()
        await { parseSaveJson(store.files.getValue("s1"))!!.pendingOrders.get("England") != null }
        val submitted = parseSaveJson(store.files.getValue("s1"))!!
        assertEquals(1901, submitted.phase.year)
        assertEquals("Spring", submitted.phase.season)
        assertEquals(
            listOf(listOf("edi", "Move", "nrg"), listOf("lon", "Move", "nth"), listOf("lvp", "Move", "yor")),
            submitted.pendingOrders["England"],
        )
        // The UI is still in the same phase while the bots run: a restart resumes exactly here.
        assertEquals("Spring", (h.state.value as GameUiState.Ready).game.phase.season)

        gate.complete(Unit)
        await { !h.orders.value.busy }
        await { (h.state.value as GameUiState.Ready).game.phase.year == 1901 && (h.state.value as GameUiState.Ready).game.phase.season == "Fall" }
        val advanced = parseSaveJson(store.files.getValue("s1"))!!
        assertEquals("Fall", advanced.phase.season)
        assertEquals(emptyList(), advanced.pendingOrders["England"].orEmpty())
        assertEquals(listOf("s1", "s1", "s1"), store.writes)
        scope.cancel()
    }

    @Test
    fun advanceSaveIsDurableBeforeAnimationStarts() {
        val h = holder()
        h.select("lon")
        h.chooseType("Move")
        h.pick("nth")
        h.ready()
        await { h.playback.value != null }
        // A process killed as soon as Skip appears must resume the resolved state.
        assertEquals("Fall", parseSaveJson(store.files.getValue("s1"))!!.phase.season)
        assertEquals(listOf("s1", "s1", "s1"), store.writes)
        h.finishAnimation()
        assertEquals(listOf("s1", "s1", "s1"), store.writes)
        scope.cancel()
    }

    @Test
    fun animationOffSavesRightAfterAdvance() {
        val h = GameStateHolder(GameRepository(cleanSubmit), scope, settings = MemorySettingsOff, store = store)
        h.newGame()
        await { (h.state.value as? GameUiState.Ready) != null }
        h.select("lon")
        h.chooseType("Move")
        h.pick("nth")
        h.ready()
        await { !h.orders.value.busy }
        await { parseSaveJson(store.files.getValue("s1"))!!.phase.season == "Fall" }
        scope.cancel()
    }

    @Test
    fun continueKeepsWritingToTheSameSave() {
        val h = holder()
        // Load the f1901a fixture (the only save the fake engine accepts) and continue it.
        val json = Fixtures.read("save_classical_england_f1901a.json")
        store.files["s1"] = json
        h.loadFromStore("s1")
        await { (h.state.value as? GameUiState.Ready) != null }
        assertEquals("s1", h.saveId)
        val save = parseSaveJson(store.files.getValue("s1"))!!
        assertEquals("Adjustment", save.phase.type)
        assertEquals("s1", store.writes.last())
        // Continue writes no new file: the same save file is rewritten in place.
        assertEquals(setOf("s1"), store.files.keys)
        scope.cancel()
    }

    @Test
    fun transientLoadWritesNothing() {
        val h = GameStateHolder(GameRepository(engine), scope, store = store)
        h.loadTransient(Fixtures.read("save_classical_england_f1901a.json"))
        await { (h.state.value as? GameUiState.Ready) != null }
        assertNull(h.saveId)
        assertTrue(store.files.isEmpty())
        scope.cancel()
    }

    @Test
    fun damagedSaveShowsError() {
        val h = GameStateHolder(GameRepository(engine), scope, store = store)
        store.files["bad"] = "{truncated"
        h.loadFromStore("bad")
        await { h.state.value is GameUiState.Failed }
        assertTrue((h.state.value as GameUiState.Failed).message.contains("save"))
        scope.cancel()
    }

    @Test
    fun futureVersionSaveShowsTheVersion() {
        val failing = object : CoreEngine by engine {
            override suspend fun load(saveJson: String): String = throw Exception("save: unsupported version 999")
        }
        val h = GameStateHolder(GameRepository(failing), scope, store = store)
        store.files["future"] = "{}"
        h.loadFromStore("future")
        await { h.state.value is GameUiState.Failed }
        assertEquals("save: unsupported version 999", (h.state.value as GameUiState.Failed).message)
        scope.cancel()
    }

    @Test
    fun failedSaveWriteDoesNotBreakTheGame() {
        store.failWith = "save: cannot write s1.json"
        val h = holder()
        h.select("lon")
        h.chooseType("Move")
        h.pick("nth")
        h.ready()
        await { !h.orders.value.busy }
        assertTrue(h.state.value is GameUiState.Ready)
        assertEquals("Fall", (h.state.value as GameUiState.Ready).game.phase.season)
        scope.cancel()
    }

    private val MemorySettingsOff = io.github.ray.greatpowers.shared.ui.MemoryAppSettings(start = false)
}
