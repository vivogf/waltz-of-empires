package io.github.ray.greatpowers.shared.testing

import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.PhaseReportDto
import io.github.ray.greatpowers.shared.model.StateDto

/**
 * A bots-only game for the debug screen: each `Advance` resolves one phase of the cycle
 * Spring Movement → Fall Movement → Fall Adjustment. The start state comes from the Go fixture
 * `new_game_classical_england.json` with the human removed. [soloAfter] ends the game with a
 * winner after that many advances; [failAt] makes that advance (1-based) of the first game fail
 * with [error], so a second run succeeds.
 */
class BotGameFakeEngine(
    private val soloAfter: Int? = null,
    private val failAt: Int? = null,
    private val error: String = "internal: boom",
) : CoreEngine by FakeCoreEngine() {
    private val start: StateDto =
        CoreJson.decodeFromString<GameHandleDto>(Fixtures.read("new_game_classical_england.json")).state.copy(human = "")
    private var state: StateDto = start
    private var failed = false

    var advances = 0
        private set
    val deleted = mutableListOf<String>()

    override suspend fun newGame(config: String): String {
        state = start
        advances = 0
        return CoreJson.encodeToString(GameHandleDto.serializer(), GameHandleDto(start.gameId, start))
    }

    override suspend fun advance(gameId: String): String {
        advances++
        if (advances == failAt && !failed) {
            failed = true
            throw Exception(error)
        }
        val played = state.phase
        val solo = advances == soloAfter
        state = state.copy(
            phase = next(played),
            finished = solo,
            winner = if (solo) "Russia" else "",
        )
        val report = PhaseReportDto(played, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(),
            emptyList(), emptyList(), emptyList(), emptyMap())
        return CoreJson.encodeToString(AdvanceDto.serializer(), AdvanceDto(listOf(report), state))
    }

    override suspend fun deleteGame(gameId: String): String {
        deleted += gameId
        return "{}"
    }

    private fun next(p: PhaseDto): PhaseDto = when {
        p.season == "Spring" -> PhaseDto(p.year, "Fall", "Movement")
        p.type == "Movement" -> PhaseDto(p.year, "Fall", "Adjustment")
        else -> PhaseDto(p.year + 1, "Spring", "Movement")
    }
}
