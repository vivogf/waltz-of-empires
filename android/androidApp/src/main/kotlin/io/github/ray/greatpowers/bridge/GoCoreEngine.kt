package io.github.ray.greatpowers.bridge

import io.github.ray.greatpowers.engine.core.Core
import io.github.ray.greatpowers.shared.engine.CoreEngine
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The one thread that runs every Go call. godip state is not thread-safe, and a Go call can take
 * seconds (bot moves), so it must never run on the main thread or on several threads at once.
 */
val CoreDispatcher: ExecutorCoroutineDispatcher =
    Executors.newSingleThreadExecutor { r -> Thread(r, CORE_THREAD_NAME).apply { isDaemon = true } }
        .asCoroutineDispatcher()

const val CORE_THREAD_NAME = "go-core"

/** The gomobile functions, one per contract function. Tests wrap it to observe the calling thread. */
internal interface CoreBinding {
    fun version(): String
    fun variants(): String
    fun newGame(config: String): String
    fun state(gameId: String): String
    fun legalOrders(gameId: String, nation: String): String
    fun submit(gameId: String, nation: String, orders: String): String
    fun advance(gameId: String): String
    fun replay(gameId: String, turn: Int): String
    fun save(gameId: String): String
    fun load(saveJson: String): String
    fun deleteGame(gameId: String): String
    fun graphJson(variant: String): String
}

/** Direct calls into the Go AAR. Only [GoCoreEngine] calls these, always on [CoreDispatcher]. */
internal object GoBinding : CoreBinding {
    override fun version(): String = Core.version()
    override fun variants(): String = Core.variants()
    override fun newGame(config: String): String = Core.newGame(config)
    override fun state(gameId: String): String = Core.state(gameId)
    override fun legalOrders(gameId: String, nation: String): String = Core.legalOrders(gameId, nation)
    override fun submit(gameId: String, nation: String, orders: String): String = Core.submit(gameId, nation, orders)
    override fun advance(gameId: String): String = Core.advance(gameId)
    override fun replay(gameId: String, turn: Int): String = Core.replay(gameId, turn.toLong())
    override fun save(gameId: String): String = Core.save(gameId)
    override fun load(saveJson: String): String = Core.load(saveJson)
    override fun deleteGame(gameId: String): String = Core.deleteGame(gameId)
    override fun graphJson(variant: String): String = Core.graphJSON(variant)
}

/**
 * [CoreEngine] backed by the Go core. Every call switches to [CoreDispatcher]. A Go error arrives
 * as an exception whose message is the core error text. Cancelling the caller does not stop a
 * running Go call; its result is dropped.
 */
class GoCoreEngine internal constructor(
    private val binding: CoreBinding,
    private val dispatcher: CoroutineDispatcher,
) : CoreEngine {
    constructor() : this(GoBinding, CoreDispatcher)

    private suspend fun <T> onCore(block: CoreBinding.() -> T): T = withContext(dispatcher) { binding.block() }

    override suspend fun version(): String = onCore { version() }
    override suspend fun variants(): String = onCore { variants() }
    override suspend fun newGame(config: String): String = onCore { newGame(config) }
    override suspend fun state(gameId: String): String = onCore { state(gameId) }
    override suspend fun legalOrders(gameId: String, nation: String): String = onCore { legalOrders(gameId, nation) }
    override suspend fun submit(gameId: String, nation: String, orders: String): String =
        onCore { submit(gameId, nation, orders) }
    override suspend fun advance(gameId: String): String = onCore { advance(gameId) }
    override suspend fun replay(gameId: String, turn: Int): String = onCore { replay(gameId, turn) }
    override suspend fun save(gameId: String): String = onCore { save(gameId) }
    override suspend fun load(saveJson: String): String = onCore { load(saveJson) }
    override suspend fun deleteGame(gameId: String): String = onCore { deleteGame(gameId) }
    override suspend fun graphJson(variant: String): String = onCore { graphJson(variant) }
}
