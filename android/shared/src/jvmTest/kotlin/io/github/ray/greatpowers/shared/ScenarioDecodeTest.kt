package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.GameHandleDto
import io.github.ray.greatpowers.shared.model.OrderTreeDto
import io.github.ray.greatpowers.shared.model.SaveDto
import io.github.ray.greatpowers.shared.testing.Scenarios
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every scenario file the Go test `TestScenarioFixtures` writes decodes into its DTO with
 * unknown keys forbidden and encodes back to the same JSON, and the turn-animation outcomes the
 * S3 playback relies on are in the Advance files (VAL-ANIM-001).
 */
class ScenarioDecodeTest {
    private val strict = Json {
        ignoreUnknownKeys = false
        explicitNulls = false
        encodeDefaults = true
    }

    private val dir: File by lazy {
        File(ScenarioDecodeTest::class.java.getResource("/scenarios/f-start.legal.json")!!.toURI()).parentFile
    }

    private fun <T> decode(serializer: KSerializer<T>, name: String): T = decodeElement(serializer, strict.parseToJsonElement(File(dir, name).readText()), name)

    private fun <T> decodeElement(serializer: KSerializer<T>, raw: JsonElement, name: String): T {
        val value = runCatching { strict.decodeFromJsonElement(serializer, raw) }
            .getOrElse { throw AssertionError("$name does not decode: ${it.message}", it) }
        assertEquals(raw, strict.encodeToJsonElement(serializer, value), "$name round trip")
        return value
    }

    /**
     * A scripted Ready of the human, `<name>.advance-<key>.json`: exactly the keys `orders`
     * (order token lists), `advance` (AdvanceDto) and `legal` (OrderTreeDto, null when the game
     * is finished), each decoded strictly.
     */
    private fun decodeMove(name: String) {
        val o = strict.parseToJsonElement(File(dir, name).readText()).jsonObject
        assertEquals(setOf("orders", "advance", "legal"), o.keys, "$name keys")
        decodeElement(ListSerializer(ListSerializer(String.serializer())), o.getValue("orders"), "$name orders")
        val adv = decodeElement(AdvanceDto.serializer(), o.getValue("advance"), "$name advance")
        val legal = o.getValue("legal")
        if (legal is JsonNull) {
            assertTrue(adv.state.finished, "$name: legal is null but the game goes on")
        } else {
            decodeElement(OrderTreeDto.serializer(), legal, "$name legal")
            assertTrue(!adv.state.finished, "$name: a finished game has a next tree")
        }
    }

    @Test
    fun everyScenarioFileRoundTripsThroughItsDto() {
        val files = dir.list().orEmpty().sorted()
        for (name in files) {
            when {
                name.endsWith(".save.json") -> decode(SaveDto.serializer(), name)
                name.endsWith(".load.json") -> decode(GameHandleDto.serializer(), name)
                name.endsWith(".legal.json") -> decode(OrderTreeDto.serializer(), name)
                name.endsWith(".advance.json") -> decode(AdvanceDto.serializer(), name)
                MOVE_FILE.matches(name) -> decodeMove(name)
                else -> throw AssertionError("unknown scenario file $name")
            }
        }
        assertEquals(Scenarios.withAdvance.toSet(), files.filter { it.endsWith(".advance.json") }.map { it.removeSuffix(".advance.json") }.toSet())
        assertEquals(Scenarios.withMoves.toSet(), files.mapNotNull { MOVE_FILE.matchEntire(it)?.groupValues?.get(1) }.toSet())
        // One file per Ready: a scenario has either its Advance or scripted moves, never both.
        assertTrue(Scenarios.withAdvance.intersect(Scenarios.withMoves.toSet()).isEmpty())
        for (name in Scenarios.animationNames) {
            assertTrue("$name.save.json" in files && "$name.load.json" in files, name)
        }
    }

    /** A unit dislodged with no retreat is in `dislodged` (with its attacker) and in `disbanded` of the same report. */
    @Test
    fun dislodgedWithNoRetreatNamesTheAttacker() {
        val adv = decode(AdvanceDto.serializer(), "f-dislodge.advance.json")
        val movement = adv.phases.first()
        val den = movement.dislodged.single { it.province == "den" }
        assertEquals(listOf("Germany", "Army", "swe"), listOf(den.nation, den.type, den.by))
        assertTrue(movement.disbanded.any { it.province == "den" && it.nation == "Germany" })
        assertTrue(adv.state.dislodged.isEmpty())
    }

    @Test
    fun convoyAndScChangeAreInTheirReports() {
        val adv = decode(AdvanceDto.serializer(), "f-convoy-sc.advance.json")
        assertEquals(listOf("Movement", "Retreat"), adv.phases.map { it.phase.type })
        assertEquals(listOf("eng", "nth"), adv.phases[0].moves.single { it.from == "wal" }.via)
        assertTrue(adv.phases[1].scChanges.any { it.province == "nwy" && it.from == "" && it.to == "England" })
        assertEquals("Adjustment", adv.state.phase.type)
    }

    /**
     * A continuation save (F-OWN-RETREAT) holds exactly the state its first scenario's Advance
     * reached, so the fake engine may go on with it after that Advance.
     */
    @Test
    fun continuationSavesHoldTheStateTheAdvanceReached() {
        assertEquals(mapOf("f-own-dislodge" to "f-own-retreat"), Scenarios.continuations)
        for ((first, next) in Scenarios.continuations) {
            val reached = Json.parseToJsonElement(Scenarios.advance(first)).jsonObject.getValue("state")
            val loaded = Json.parseToJsonElement(Scenarios.read("$next.load.json")).jsonObject.getValue("state")
            assertEquals(reached, loaded, "$first → $next")
        }
    }

    private companion object {
        /** `<name>.advance-<key>.json`; group 1 is the scenario name. */
        val MOVE_FILE = Regex("""(f-[a-z0-9-]+?)\.advance-[a-z0-9-]+\.json""")
    }
}
