package io.github.ray.greatpowers.shared

import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.engine.CoreJson
import io.github.ray.greatpowers.shared.model.HoldStrengthDto
import io.github.ray.greatpowers.shared.model.MoveStrengthDto
import io.github.ray.greatpowers.shared.model.SupportOutcomeDto
import kotlinx.serialization.json.jsonObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The strength lists of the Advance report decode with the agreed names and defaults. */
class MoveStrengthDecodeTest {
    private fun advance(name: String): AdvanceDto {
        val raw = File(MoveStrengthDecodeTest::class.java.getResource("/scenarios/$name")!!.toURI()).readText()
        val o = CoreJson.parseToJsonElement(raw).jsonObject
        // `<name>.advance.json` is the Advance output; `<name>.advance-<key>.json` wraps it.
        return CoreJson.decodeFromJsonElement(AdvanceDto.serializer(), o["advance"] ?: o)
    }

    @Test
    fun cutSupportLeavesBelgiumOneToOne() {
        val p = advance("f-support-cut.advance.json").phases.first()
        assertEquals("Movement", p.phase.type)
        assertEquals(MoveStrengthDto("eng", "bel", "England", attack = 1, prevent = 1), p.strengths.single { it.from == "eng" })
        assertEquals(HoldStrengthDto("bel", "Germany", hold = 1), p.holds.single { it.province == "bel" })
        assertEquals(
            SupportOutcomeDto(at = "nth", nation = "England", unit = "eng", to = "bel", result = "cut", by = "hel"),
            p.supports.single { it.at == "nth" },
        )
        assertEquals(null, p.supports.single { it.at == "nap" }.to, "hold support has no to")
    }

    @Test
    fun listsAreEmptyOutsideMovement() {
        val p = advance("f-retreat.advance-retreat-bel.json").phases.filter { it.phase.type != "Movement" }
        assertTrue(p.isNotEmpty())
        for (r in p) {
            assertTrue(r.strengths.isEmpty() && r.holds.isEmpty() && r.supports.isEmpty(), "${r.phase}")
        }
    }
}
