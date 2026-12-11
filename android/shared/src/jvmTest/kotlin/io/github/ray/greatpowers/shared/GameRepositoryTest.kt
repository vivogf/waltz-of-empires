package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.SaveDto
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.Fixtures
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** GameRepository against the fixture-driven fake engine (the scripted game of TestExportFixtures). */
class GameRepositoryTest {
    private val engine = FakeCoreEngine()
    private val repo = GameRepository(engine)
    private val england = NewGameConfig(variant = "classical", seed = 1, human = "England", botLevel = "random")

    @Test
    fun versionAndVariants() = runTest {
        assertEquals("cd24442", repo.version().godip)
        assertEquals(1, repo.version().saveFormat)
        val classical = repo.variants().first { it.id == "classical" }
        assertEquals(7, classical.nations.size)
        assertEquals(18, classical.soloSCs)
        assertEquals(34, classical.totalSCs)
    }

    @Test
    fun newGameSendsConfigJson() = runTest {
        val g = repo.newGame(england)
        assertEquals("g1", g.gameId)
        assertEquals(22, g.state.units.size)
        assertEquals(
            """NewGame({"variant":"classical","seed":1,"human":"England","botLevel":"random"})""",
            engine.calls.single(),
        )
    }

    @Test
    fun scriptedGameToFallAdjustment() = runTest {
        val id = repo.newGame(england).gameId
        assertEquals("Spring", repo.state(id).phase.season)

        val spring = repo.legalOrders(id, "England")
        val springOrders = listOf(listOf("lon", "Move", "nth"), listOf("edi", "Move", "nrg"), listOf("lvp", "Move", "yor"))
        assertTrue(spring.paths().containsAll(springOrders))
        val submitted = repo.submit(id, "England", springOrders + listOf(listOf("par", "Hold")))
        assertEquals(3, submitted.accepted)
        assertFalse(submitted.results.last().ok)
        assertEquals("illegal_order", CoreException.fromMessage(submitted.results.last().error).code)
        assertEquals(
            """Submit(g1,England,{"orders":[["lon","Move","nth"],["edi","Move","nrg"],["lvp","Move","yor"],["par","Hold"]]})""",
            engine.calls.last(),
        )

        val a1 = repo.advance(id)
        // Spring Movement, then the empty Spring Retreat phase that the core resolves on its own.
        assertEquals(listOf("Movement", "Retreat"), a1.phases.map { it.phase.type })
        assertTrue(a1.phases.all { it.phase.season == "Spring" && it.phase.year == 1901 })
        assertTrue(a1.phases.first().moves.any { it.from == "lon" && it.to == "nth" && it.nation == "England" })
        assertEquals("Fall", a1.state.phase.season)
        assertEquals(a1.state, repo.state(id))

        val fall = repo.legalOrders(id, "England")
        assertEquals(3, fall.maxOrders)
        assertEquals(3, repo.submit(id, "England", listOf(listOf("nth", "Move", "nwy"), listOf("yor", "Hold"), listOf("nrg", "Hold"))).accepted)
        val a2 = repo.advance(id)
        assertEquals("Adjustment", a2.state.phase.type)
        assertEquals("England", a2.state.supplyCenters["nwy"])
        assertEquals(1, a2.state.adjustments["England"])
        assertEquals(a2.state, repo.state(id))

        val builds = repo.legalOrders(id, "England")
        assertEquals(1, builds.maxOrders)
        assertEquals(setOf("edi", "lon", "lvp"), builds.paths().map { it.first() }.toSet())
    }

    @Test
    fun saveAndLoad() = runTest {
        val id = repo.newGame(england).gameId
        repeat(2) { repo.advance(id) }
        val save = repo.save(id)
        assertEquals(Fixtures.read("save_classical_england_f1901a.json").trim(), save)
        val dto = CoreJson.decodeFromString(SaveDto.serializer(), save)
        assertEquals("England", dto.human)
        val loaded = repo.load(save)
        assertEquals("Adjustment", loaded.state.phase.type)
        assertEquals(repo.state(loaded.gameId), loaded.state)
        repo.deleteGame(loaded.gameId)
        assertEquals("unknown_game", assertFailsWith<CoreException> { repo.state(loaded.gameId) }.code)
    }

    @Test
    fun coreErrorsBecomeCoreExceptions() = runTest {
        val id = repo.newGame(england).gameId
        val unknownGame = assertFailsWith<CoreException> { repo.state("no-such-game") }
        assertEquals("unknown_game", unknownGame.code)
        assertEquals("no-such-game", unknownGame.detail)
        assertEquals("unknown_nation", assertFailsWith<CoreException> { repo.legalOrders(id, "Narnia") }.code)
        assertEquals(
            "unknown_variant",
            assertFailsWith<CoreException> { repo.newGame(NewGameConfig(variant = "nope", seed = 1)) }.code,
        )
        val badSave = assertFailsWith<CoreException> { repo.load("""{"version":2}""") }
        assertEquals("save", badSave.code)
        assertEquals("save: unsupported version 2", badSave.message)
    }
}
