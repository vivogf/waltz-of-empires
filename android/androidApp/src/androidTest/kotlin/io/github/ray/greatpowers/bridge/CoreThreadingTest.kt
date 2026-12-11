package io.github.ray.greatpowers.bridge

import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** Wraps the real Go binding and records the thread of every Go call. */
private class RecordingBinding(private val real: CoreBinding) : CoreBinding {
    val calls = mutableListOf<Pair<String, Thread>>()

    private fun <T> rec(name: String, call: () -> T): T {
        synchronized(calls) { calls += name to Thread.currentThread() }
        return call()
    }

    override fun version() = rec("Version") { real.version() }
    override fun variants() = rec("Variants") { real.variants() }
    override fun newGame(config: String) = rec("NewGame") { real.newGame(config) }
    override fun state(gameId: String) = rec("State") { real.state(gameId) }
    override fun legalOrders(gameId: String, nation: String) = rec("LegalOrders") { real.legalOrders(gameId, nation) }
    override fun submit(gameId: String, nation: String, orders: String) = rec("Submit") { real.submit(gameId, nation, orders) }
    override fun advance(gameId: String) = rec("Advance") { real.advance(gameId) }
    override fun replay(gameId: String, turn: Int) = rec("Replay") { real.replay(gameId, turn) }
    override fun save(gameId: String) = rec("Save") { real.save(gameId) }
    override fun load(saveJson: String) = rec("Load") { real.load(saveJson) }
    override fun deleteGame(gameId: String) = rec("DeleteGame") { real.deleteGame(gameId) }
    override fun graphJson(variant: String) = rec("GraphJSON") { real.graphJson(variant) }
}

@RunWith(AndroidJUnit4::class)
class CoreThreadingTest {
    private fun gameIdOf(json: String) = Json.parseToJsonElement(json).jsonObject.getValue("gameId").jsonPrimitive.content

    @Test
    fun allTwelveCoreCallsFromMainThreadRunOnTheOneCoreThread() {
        val recorder = RecordingBinding(GoBinding)
        val engine = GoCoreEngine(recorder, CoreDispatcher)
        val main = Looper.getMainLooper().thread

        runBlocking(Dispatchers.Main) {
            assertSame("calls must start on the main thread", main, Thread.currentThread())
            engine.version()
            engine.variants()
            val id = gameIdOf(engine.newGame("""{"variant":"classical","seed":5,"human":"England","botLevel":"random"}"""))
            engine.state(id)
            engine.legalOrders(id, "England")
            engine.submit(id, "England", """{"orders":[["lon","Move","nth"]]}""")
            engine.advance(id)
            engine.replay(id, -1)
            val save = engine.save(id)
            val loadedId = gameIdOf(engine.load(save))
            engine.deleteGame(loadedId)
            engine.deleteGame(id)
            engine.graphJson("classical")
            assertSame(main, Thread.currentThread())
        }

        val names = recorder.calls.map { it.first }.toSet()
        assertEquals(
            setOf("Version", "Variants", "NewGame", "State", "LegalOrders", "Submit", "Advance", "Replay", "Save", "Load", "DeleteGame", "GraphJSON"),
            names,
        )
        val threads = recorder.calls.map { it.second }.toSet()
        assertEquals("all Go calls on one thread, got $threads", 1, threads.size)
        val core = threads.single()
        assertNotSame("a Go call ran on the main thread", main, core)
        assertEquals(CORE_THREAD_NAME, core.name)
    }

    @Test
    fun defaultEngineUsesTheSharedCoreThread() {
        runBlocking(Dispatchers.Main) { GoCoreEngine().version() }
        val seen = runBlocking(CoreDispatcher) { Thread.currentThread() }
        assertEquals(CORE_THREAD_NAME, seen.name)
    }
}
