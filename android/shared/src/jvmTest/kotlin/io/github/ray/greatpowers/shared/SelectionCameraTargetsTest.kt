package io.github.ray.greatpowers.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.map.MAP_TAG
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.PhaseDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.UnitDto
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.HUD_TAGS
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GamePlayScreen
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.LocalMapOpensAtFit
import io.github.ray.greatpowers.shared.ui.MemoryAppSettings
import io.github.ray.greatpowers.shared.ui.newGameConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * After the selection camera frames a selected unit with Move chosen, every Move target dot is
 * on screen in the map and clear of the HUD (top bar, the right rail with the orders handle and
 * Ready, the order line at the bottom), so a player can tap it. Every map in the picker, at its
 * first board with units (civilwar starts in a build phase without units, so its first Movement
 * board), every unit in one game per map, one after another as a player goes through them, at the
 * whole-map view (debug `mapFit`) and at the default view a game opens at, on the emulator's
 * 2400 × 1080 screen (the phone sizes are not run here: SelectionFramingTest covers the OPPO
 * map area with the rule alone). The targets the rule cannot free without showing the table past
 * a map edge are listed below by view; a target not on the list, or a listed one now tappable,
 * fails the test.
 */
@OptIn(ExperimentalTestApi::class)
class SelectionCameraTargetsTest {
    @Test fun everyMoveTargetIsClearOfTheHudAtTheWholeMapView() = check(atFit = true)

    @Test fun everyMoveTargetIsClearOfTheHudAtTheDefaultView() = check(atFit = false)

    private fun check(atFit: Boolean) {
        val misses = linkedMapOf<String, String>()
        var units = 0
        for (variant in VARIANTS) {
            val board = Board.of(variant)
            val nation = board.units.first().nation
            run {
                runAt(TestScreen.LARGE) {
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                    try {
                        val game = GameStateHolder(GameRepository(BoardEngine(board, nation)), scope, { 0L }, settings = MemoryAppSettings(false))
                            .apply { pickGuardMs = 0 }
                        game.newGame(newGameConfig(nation, "normal", seed = 1, variant = variant))
                        setContent {
                            CompositionLocalProvider(LocalMapOpensAtFit provides atFit) {
                                MaterialTheme { Surface { GamePlayScreen(game, Modifier.fillMaxSize(), onHome = {}) } }
                            }
                        }
                        waitUntilAtLeastOneExists(hasTestTag(MAP_TAG), 20_000)
                        waitUntil(timeoutMillis = 10_000) { game.state.value is GameUiState.Ready && game.orders.value.entry != null }
                        waitForIdle()
                        for (u in board.units) {
                            val moves = board.moves.getValue(u.province)
                            if (moves.isEmpty()) continue
                            units++
                            runOnUiThread { game.select(baseOf(u.province)) }
                            waitForIdle()
                            runOnUiThread { game.chooseType("Move") }
                            waitForIdle()
                            val map = onNodeWithTag(MAP_TAG).fetchSemanticsNode().boundsInRoot
                            val hud = hudRects()
                            for (t in moves) {
                                val key = "$variant ${u.province}->$t"
                                val nodes = onAllNodes(hasTestTag("target:$t"), useUnmergedTree = true).fetchSemanticsNodes()
                                if (nodes.isEmpty()) {
                                    misses[key] = "no target node"
                                    continue
                                }
                                val c = centre(nodes.first())
                                val under = hud.filter { it.second.contains(c) }.map { it.first }
                                if (!map.contains(c) || under.isNotEmpty()) {
                                    misses[key] = "at $c: ${if (under.isEmpty()) "off the map" else "under $under"}"
                                }
                            }
                            runOnUiThread { game.select(null) }
                            waitForIdle()
                        }
                    } finally {
                        scope.cancel()
                    }
                }
            }
        }
        val allowed = if (atFit) FIT_ALLOWED else DEFAULT_ALLOWED
        println("${if (atFit) "fit" else "default"} view: $units units checked, ${misses.size} targets missed, ${allowed.size} allowed")
        misses.forEach { (k, v) -> println("$k $v${if (k in allowed) "" else "  NEW"}") }
        val freed = allowed - misses.keys
        freed.forEach { println("$it now tappable: drop it from the list") }
        assertTrue(units > 150, "too few units checked: $units")
        assertTrue(freed.isEmpty(), "listed targets now tappable, drop them from the list: $freed")
        val new = misses.filterKeys { it !in allowed }
        assertTrue(new.isEmpty(), "${new.size} Move targets not tappable after the camera:\n" + new.entries.joinToString("\n") { "${it.key} ${it.value}" })
    }

    /** The HUD parts over the map, by tag, in root pixels. */
    private fun ComposeUiTest.hudRects(): List<Pair<String, Rect>> =
        onAllNodes(hudNode, useUnmergedTree = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] to it.boundsInRoot }

    /** The node's own centre: boundsInRoot is clipped to the map, so its centre moves at the edges. */
    private fun centre(n: SemanticsNode): Offset = n.layoutInfo.coordinates.localToRoot(Offset(n.size.width / 2f, n.size.height / 2f))

    private val hudNode = SemanticsMatcher("HUD part") { n ->
        val tag = n.config.getOrNull(SemanticsProperties.TestTag) ?: return@SemanticsMatcher false
        tag in HUD_TAGS || tag in BANDS
    }

    @Serializable
    private class ReachUnit(val province: String, val nation: String, val type: String, val moves: List<String>)

    @Serializable
    private class ReachPosition(val phase: String, val units: List<ReachUnit>)

    @Serializable
    private class Reach(val variant: String, val positions: List<ReachPosition>)

    /** A board of [units] with the direct [moves] of each (by its province) from the core's reach fixture. */
    private class Board(val variant: String, val phase: PhaseDto, val units: List<UnitDto>, val moves: Map<String, List<String>>) {
        companion object {
            private val json = Json { ignoreUnknownKeys = true }

            fun of(variant: String): Board {
                val text = Board::class.java.getResource("/reach/reach_$variant.json")!!.readText()
                val reach = json.decodeFromString<Reach>(text)
                val p = reach.positions.first { it.phase != "every node" && it.units.isNotEmpty() }
                val phase = if (p.phase == "start") PhaseDto(1, "Spring", "Movement") else p.phase.split(' ').let { PhaseDto(it[1].toInt(), it[0], it[2]) }
                return Board(variant, phase, p.units.map { UnitDto(it.province, it.nation, it.type) }, p.units.associate { it.province to it.moves })
            }
        }
    }

    /** The board as a new game of [human], with Hold and the direct moves as its legal orders. */
    private class BoardEngine(private val board: Board, private val human: String) : CoreEngine by FakeCoreEngine() {
        private val state = StateDto(
            gameId = "g1", variant = board.variant, seed = 1, human = human, phase = board.phase,
            units = board.units, dislodged = emptyList(), supplyCenters = emptyMap(), control = emptyMap(),
            scCounts = emptyMap(), adjustments = emptyMap(), pendingOrders = emptyMap(), winner = "", finished = false, draw = false,
        )

        override suspend fun newGame(config: String) = CoreJson.encodeToString(GameHandleDto.serializer(), GameHandleDto("g1", state))

        override suspend fun state(gameId: String) = CoreJson.encodeToString(StateDto.serializer(), state)

        override suspend fun legalOrders(gameId: String, nation: String): String {
            // Every unit on the board, not only the human's: one game per map selects them all.
            val own = board.units
            return buildJsonObject {
                put("nation", human)
                put("phase", CoreJson.encodeToJsonElement(PhaseDto.serializer(), board.phase))
                put("maxOrders", own.size)
                put("mustDisband", 0)
                putJsonObject("tree") {
                    for (u in own) putJsonObject(u.province) {
                        putJsonObject("Hold") {}
                        val moves = board.moves.getValue(u.province)
                        if (moves.isNotEmpty()) putJsonObject("Move") { for (m in moves) putJsonObject(m) {} }
                    }
                }
            }.toString()
        }
    }

    private companion object {
        val VARIANTS = listOf(
            "ancientmediterranean", "atlanticcolonies", "civilwar", "classical", "coldwar", "hundred",
            "northseawars", "pure", "southamerica4", "treatyofverdun", "wwii",
        )

        /** Glass bands of the HUD that [HUD_TAGS] does not list: the rail's parts and the order line. */
        val BANDS = setOf("menu-glass", "ready-glass", "order-line-glass")

        // The targets the camera cannot bring clear of the HUD without showing the table past a
        // map edge (architecture §6.1): the pan bounds stop the map, and a map with a table never
        // zooms out past the view the player has. Each group names where the target ends.
        // Under the right rail: the target lies near the map's right edge.
        private val FIT_RAIL = setOf(
            "ancientmediterranean dam->ara", "ancientmediterranean dam->arm", "classical sev->arm", "classical smy->arm",
            "classical smy->syr", "wwii sta->cau",
        )
        // Under the top bar or the hide-interface button: near the map's top edge.
        private val FIT_TOP = setOf(
            "atlanticcolonies mfo->nwe", "pure con->ber", "pure lon->ber", "pure mos->ber", "pure par->ber", "pure rom->ber",
            "pure vie->ber", "southamerica4 con->spa",
        )
        // Under the prompt or the order line: near the map's bottom edge.
        private val FIT_BOTTOM = setOf("northseawars men->wbe", "northseawars sbr->cha", "southamerica4 con->sse")
        // Off the view: the set is taller or wider than the free area at the zoom floor.
        private val FIT_OFF = setOf("classical mos->stp", "northseawars sbr->wns", "southamerica4 bel->bse", "southamerica4 con->tfu")
        val FIT_ALLOWED = FIT_RAIL + FIT_TOP + FIT_BOTTOM + FIT_OFF

        private val DEFAULT_RAIL = setOf(
            "ancientmediterranean dam->ara", "ancientmediterranean dam->arm", "classical ank->arm", "classical sev->arm",
            "classical smy->arm", "classical smy->syr", "northseawars ams->mag", "wwii ale->rse", "wwii geo->cau", "wwii sta->cau",
        )
        private val DEFAULT_TOP = setOf("atlanticcolonies mfo->nwe", "hundred guy->poi", "southamerica4 con->san")
        private val DEFAULT_BOTTOM = setOf(
            "northseawars men->wbe", "northseawars sbr->cha", "pure ber->par", "pure con->rom", "pure lon->par", "pure mos->par",
            "pure par->rom", "southamerica4 san->con",
        )
        // The default view opens at the cover-width zoom, the floor on a map with a table: pure
        // (every unit borders every province) and the far targets of large maps do not fit.
        private val DEFAULT_OFF = setOf(
            "classical mos->stp", "hundred dau->dij", "hundred dij->dau", "hundred guy->brt", "northseawars ams->jut",
            "northseawars fri->ens", "northseawars sbr->wns", "pure ber->rom", "pure ber->vie", "pure con->ber", "pure con->lon",
            "pure con->mos", "pure lon->rom", "pure lon->vie", "pure mos->rom", "pure mos->vie", "pure par->ber", "pure par->lon",
            "pure par->mos", "pure rom->ber", "pure rom->lon", "pure rom->mos", "pure vie->ber", "pure vie->lon", "pure vie->mos",
            "southamerica4 bel->bse", "southamerica4 bra->bel", "southamerica4 con->spa", "southamerica4 con->sse",
            "southamerica4 con->tfu", "southamerica4 san->pat",
        )
        val DEFAULT_ALLOWED = DEFAULT_RAIL + DEFAULT_TOP + DEFAULT_BOTTOM + DEFAULT_OFF
    }
}
