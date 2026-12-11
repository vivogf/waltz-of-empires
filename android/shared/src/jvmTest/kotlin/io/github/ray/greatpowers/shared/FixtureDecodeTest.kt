package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.engine.CoreException
import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.GraphDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.SaveDto
import io.github.ray.greatpowers.shared.model.StateDto
import io.github.ray.greatpowers.shared.model.SubmitResultDto
import io.github.ray.greatpowers.shared.model.VariantsDto
import io.github.ray.greatpowers.shared.model.VersionDto
import io.github.ray.greatpowers.shared.testing.FixtureError
import io.github.ray.greatpowers.shared.testing.Fixtures
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every Go fixture decodes into its DTO with unknown keys forbidden, and encoding the DTO gives
 * the same JSON back. So the DTOs mirror the core output field by field (architecture §3.1).
 */
class FixtureDecodeTest {
    private val strict = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        encodeDefaults = true
    }

    private val dtoOf: Map<String, KSerializer<*>> = mapOf(
        "version.json" to VersionDto.serializer(),
        "variants.json" to VariantsDto.serializer(),
        "new_game_classical_england.json" to GameHandleDto.serializer(),
        "state_classical_england_s1901m.json" to StateDto.serializer(),
        "state_classical_england_f1901a.json" to StateDto.serializer(),
        "legal_orders_classical_england_s1901m.json" to OrderTreeDto.serializer(),
        "legal_orders_classical_england_f1901m.json" to OrderTreeDto.serializer(),
        "legal_orders_classical_england_f1901a.json" to OrderTreeDto.serializer(),
        "submit_classical_england_s1901m.json" to SubmitResultDto.serializer(),
        "submit_classical_england_f1901m.json" to SubmitResultDto.serializer(),
        "advance_classical_england_s1901m.json" to AdvanceDto.serializer(),
        "advance_classical_england_f1901m.json" to AdvanceDto.serializer(),
        "save_classical_england_s1901m.json" to SaveDto.serializer(),
        "save_submitted_classical_england_s1901m.json" to SaveDto.serializer(),
        "save_classical_england_f1901m.json" to SaveDto.serializer(),
        "save_submitted_classical_england_f1901m.json" to SaveDto.serializer(),
        "save_classical_england_f1901a.json" to SaveDto.serializer(),
        "save_classical_seed42_1905.json" to SaveDto.serializer(),
        "load_classical_england_f1901a.json" to GameHandleDto.serializer(),
        "errors.json" to ListSerializer(FixtureError.serializer()),
        "graph_classical.json" to GraphDto.serializer(),
    )

    @Test
    fun everyFixtureHasADto() {
        assertEquals(dtoOf.keys.sorted(), Fixtures.fileNames(), "fixture files and DTO table differ")
    }

    @Test
    fun everyFixtureRoundTripsThroughItsDto() {
        for ((name, serializer) in dtoOf) {
            val raw = Fixtures.read(name)
            @Suppress("UNCHECKED_CAST")
            val s = serializer as KSerializer<Any?>
            val decoded = runCatching { strict.decodeFromString(s, raw) }
                .getOrElse { throw AssertionError("$name does not decode: ${it.message}", it) }
            assertEquals(strict.parseToJsonElement(raw), strict.encodeToJsonElement(s, decoded), "$name round trip")
        }
    }

    @Test
    fun newGameDecodesClassicalStart() {
        val g = strict.decodeFromString(GameHandleDto.serializer(), Fixtures.read("new_game_classical_england.json"))
        assertEquals(22, g.state.units.size)
        assertEquals("classical", g.state.variant)
        assertEquals("England", g.state.human)
        assertEquals(1901, g.state.phase.year)
        assertEquals("Spring", g.state.phase.season)
        assertEquals("Movement", g.state.phase.type)
        assertEquals(22, g.state.supplyCenters.size)
        assertTrue(g.state.units.any { it.province == "stp/sc" && it.type == "Fleet" })
    }

    @Test
    fun orderTreeLeavesAreOrders() {
        val t = strict.decodeFromString(OrderTreeDto.serializer(), Fixtures.read("legal_orders_classical_england_s1901m.json"))
        val paths = t.paths()
        assertTrue(listOf("lon", "Move", "nth") in paths)
        assertTrue(listOf("lon", "Hold") in paths)
        assertTrue(listOf("edi", "Support", "lon", "nth") in paths)
        assertEquals(setOf("edi", "lon", "lvp"), paths.map { it.first() }.toSet())
        val adj = strict.decodeFromString(OrderTreeDto.serializer(), Fixtures.read("legal_orders_classical_england_f1901a.json"))
        assertEquals(1, adj.maxOrders)
        assertTrue(adj.paths().all { it[1] == "Build" && it.size == 3 })
    }

    @Test
    fun botOnlySaveReaches1905() {
        val s = strict.decodeFromString(SaveDto.serializer(), Fixtures.read("save_classical_seed42_1905.json"))
        assertEquals(1, s.version)
        assertEquals("", s.human)
        assertTrue(s.phase.year >= 1905, "phase ${s.phase}")
        assertTrue(s.history.isNotEmpty())
    }

    @Test
    fun errorTextsSplitIntoCodes() {
        val errs = strict.decodeFromString(ListSerializer(FixtureError.serializer()), Fixtures.read("errors.json"))
        val codes = errs.associate { it.call to CoreException.fromMessage(it.error).code }
        assertEquals(
            mapOf(
                "State" to "unknown_game",
                "LegalOrders" to "unknown_nation",
                "Submit" to "bad_json",
                "NewGame" to "unknown_variant",
                "Load" to "save",
            ),
            codes,
        )
    }
}
