package io.github.ray.greatpowers.bridge

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.model.NewGameConfig
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertFailsWith

/** The real Go core through GoCoreEngine and GameRepository. */
@RunWith(AndroidJUnit4::class)
class GoCoreEngineTest {
    private val repo = GameRepository(GoCoreEngine())
    private val england = NewGameConfig(variant = "classical", seed = 1, human = "England", botLevel = "random")

    @Test
    fun newClassicalGameHas22Units() = runBlocking {
        val game = repo.newGame(england)
        assertEquals(22, game.state.units.size)
        assertEquals(22, game.state.supplyCenters.size)
        assertEquals(1901, game.state.phase.year)
        assertEquals("Movement", game.state.phase.type)
        repo.deleteGame(game.gameId)
    }

    @Test
    fun versionAndVariants() = runBlocking {
        assertEquals("cd24442", repo.version().godip)
        assertTrue(repo.variants().any { it.id == "classical" && it.nations.size == 7 })
        assertEquals(75, repo.graph("classical").nodes.count { it.kind != "coast" })
    }

    @Test
    fun ordersAdvanceSaveLoad() = runBlocking {
        val id = repo.newGame(england).gameId
        val tree = repo.legalOrders(id, "England")
        assertTrue(listOf("lon", "Move", "nth") in tree.paths())
        val submitted = repo.submit(id, "England", listOf(listOf("lon", "Move", "nth"), listOf("par", "Hold")))
        assertEquals(1, submitted.accepted)
        assertEquals("illegal_order", CoreException.fromMessage(submitted.results[1].error).code)
        val adv = repo.advance(id)
        assertTrue(adv.phases.first().moves.any { it.from == "lon" && it.to == "nth" })
        assertEquals("Fall", adv.state.phase.season)
        val save = repo.save(id)
        val loaded = repo.load(save)
        assertEquals(adv.state.copy(gameId = loaded.gameId), loaded.state)
        repo.deleteGame(loaded.gameId)
        repo.deleteGame(id)
    }

    @Test
    fun goErrorsAreCatchableAndCoreKeepsWorking() = runBlocking {
        val unknown = assertFailsWith<CoreException> { repo.state("no-such-game") }
        assertEquals("unknown_game", unknown.code)
        assertTrue(unknown.message!!.contains("unknown_game: no-such-game"))
        val badJson = assertFailsWith<Exception> { GoCoreEngine().newGame("{") }
        assertTrue(badJson.message!!, badJson.message!!.startsWith("bad_json: "))
        assertEquals("cd24442", repo.version().godip)
    }
}

