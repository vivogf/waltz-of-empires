package io.github.ray.greatpowers.shared.tutorial

import io.github.ray.greatpowers.shared.model.PhaseDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TutorialLessonsTest {
    private val start = TutorialLessons.START_PHASE
    private val fall = PhaseDto(year = 1901, season = "Fall", type = "Movement")

    private fun adv(step: Int, lon: List<String>? = null, phase: PhaseDto? = start, playing: Boolean = false) =
        TutorialLessons.advance(step, if (lon == null) emptyMap() else mapOf("lon" to lon), phase, playing)

    @Test
    fun onlyIntroHasNext() {
        assertTrue(TutorialLessons.hasNext(TutorialLessons.INTRO))
        for (s in TutorialLessons.MOVE..TutorialLessons.RESULT) assertFalse(TutorialLessons.hasNext(s), "step $s")
        assertEquals(TutorialLessons.INTRO, adv(TutorialLessons.INTRO, TutorialLessons.MOVE_ORDER, fall))
    }

    @Test
    fun moveLessonNeedsTheNamedMove() {
        assertEquals(TutorialLessons.MOVE, adv(TutorialLessons.MOVE))
        assertEquals(TutorialLessons.MOVE, adv(TutorialLessons.MOVE, listOf("lon", "Move", "ber")))
        assertEquals(TutorialLessons.MOVE, adv(TutorialLessons.MOVE, TutorialLessons.HOLD_ORDER))
        assertEquals(TutorialLessons.HOLD, adv(TutorialLessons.MOVE, listOf("lon", "Move", "par")))
    }

    @Test
    fun holdThenSupport() {
        assertEquals(TutorialLessons.HOLD, adv(TutorialLessons.HOLD, TutorialLessons.MOVE_ORDER))
        assertEquals(TutorialLessons.SUPPORT, adv(TutorialLessons.HOLD, listOf("lon", "Hold")))
        assertEquals(TutorialLessons.SUPPORT, adv(TutorialLessons.SUPPORT, listOf("lon", "Support", "par", "par")))
        assertEquals(TutorialLessons.READY, adv(TutorialLessons.SUPPORT, listOf("lon", "Support", "par", "ber")))
    }

    @Test
    fun readyLessonWaitsForTheNewPhaseAfterTheAnimation() {
        val support = TutorialLessons.SUPPORT_ORDER
        assertEquals(TutorialLessons.READY, adv(TutorialLessons.READY, support, start))
        assertEquals(TutorialLessons.READY, adv(TutorialLessons.READY, support, null))
        assertEquals(TutorialLessons.READY, adv(TutorialLessons.READY, support, fall, playing = true))
        assertEquals(TutorialLessons.RESULT, adv(TutorialLessons.READY, null, fall))
        assertEquals(TutorialLessons.RESULT, adv(TutorialLessons.RESULT, null, fall))
    }

    private fun spot(step: Int, unit: String? = null, chip: String? = null, choosing: Boolean = false, picks: List<String> = emptyList(), busy: Boolean = false, playing: Boolean = false) =
        TutorialLessons.spotTag(step, unit, chip, choosing, picks, busy, playing)

    @Test
    fun textOnlyStepsHaveNoSpotlight() {
        assertEquals(null, spot(TutorialLessons.INTRO))
        assertEquals(null, spot(TutorialLessons.RESULT))
    }

    @Test
    fun moveLessonSpotlightsUnitThenChipThenTarget() {
        val s = TutorialLessons.MOVE
        assertEquals("unit:lon", spot(s))
        assertEquals("unit:lon", spot(s, unit = "par"))
        assertEquals("order-type:Move", spot(s, unit = "lon", choosing = true))
        assertEquals("target:par", spot(s, unit = "lon", chip = "Move"))
        // A wrong type: the spotlight goes to the chosen chip, whose tap returns to the types.
        assertEquals("order-type:Support", spot(s, unit = "lon", chip = "Support"))
    }

    @Test
    fun supportLessonSpotlightsBothPicksInTurn() {
        val s = TutorialLessons.SUPPORT
        assertEquals("order-type:Support", spot(s, unit = "lon", choosing = true))
        assertEquals("target:par", spot(s, unit = "lon", chip = "Support"))
        assertEquals("target:ber", spot(s, unit = "lon", chip = "Support", picks = listOf("par")))
        assertEquals("order-type:Support", spot(s, unit = "lon", chip = "Support", picks = listOf("ber")))
    }

    @Test
    fun holdAndReadyLessons() {
        assertEquals("order-type:Hold", spot(TutorialLessons.HOLD, unit = "lon", choosing = true))
        assertEquals("btn:ready", spot(TutorialLessons.READY))
        assertEquals("btn:ready", spot(TutorialLessons.READY, unit = "lon", choosing = true))
        assertEquals(null, spot(TutorialLessons.READY, busy = true))
        assertEquals(null, spot(TutorialLessons.READY, playing = true))
    }

    @Test
    fun readyIsOfferedOnlyInTheReadyLesson() {
        for (s in TutorialLessons.INTRO..TutorialLessons.RESULT) {
            assertEquals(s == TutorialLessons.READY, TutorialLessons.readyEnabled(s), "step $s")
        }
    }
}
