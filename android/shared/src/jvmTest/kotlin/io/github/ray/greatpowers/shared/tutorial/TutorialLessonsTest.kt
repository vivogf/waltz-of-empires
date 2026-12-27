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

    @Test
    fun classicalScenariosMatchPlansAndEvaluateOutcomes() {
        assertEquals(5, TutorialScenarios.all.size)
        assertTrue(TutorialScenarios.hasNext(TutorialScenarios.LESSON_LANDING))
        assertTrue(TutorialScenarios.hasNext(TutorialScenarios.LESSON_CUT_SUPPORT))
        assertFalse(TutorialScenarios.hasNext(TutorialScenarios.LESSON_BUILD))

        for (scenario in listOf(TutorialScenarios.moveHold, TutorialScenarios.supportHold)) {
            assertTrue(TutorialScenarios.hasNext(scenario.lesson))
            assertFalse(scenario.canRun(emptyMap()))
            assertEquals(null, TutorialScenarios.matchPlanId(scenario, emptyMap()))
            for (plan in listOf(scenario.plan1, scenario.plan2)) {
                val explicit = plan.orders.associateBy { it.first() }
                assertTrue(scenario.canRun(explicit))
                assertEquals(plan.id, TutorialScenarios.matchPlanId(scenario, explicit))
            }
        }

        // Landing plan matching ignores explicit Hold defaults.
        assertEquals(
            TutorialScenarios.PLAN_1,
            TutorialScenarios.matchPlanId(TutorialScenarios.landing, mapOf("eng" to listOf("eng", "Move", "bre"), "lon" to listOf("lon", "Hold"))),
        )
        assertEquals(
            TutorialScenarios.PLAN_2,
            TutorialScenarios.matchPlanId(
                TutorialScenarios.landing,
                mapOf(
                    "lon" to listOf("lon", "Move", "bre"),
                    "eng" to listOf("eng", "Convoy", "lon", "bre"),
                    "mid" to listOf("mid", "Support", "lon", "bre"),
                ),
            ),
        )
        // Cut Support plan matching ignores bre Hold in Plan 1.
        assertEquals(
            TutorialScenarios.PLAN_1,
            TutorialScenarios.matchPlanId(
                TutorialScenarios.cutSupport,
                mapOf(
                    "bel" to listOf("bel", "Move", "pic"),
                    "eng" to listOf("eng", "Support", "bel", "pic"),
                ),
            ),
        )
        assertEquals(
            TutorialScenarios.PLAN_2,
            TutorialScenarios.matchPlanId(
                TutorialScenarios.cutSupport,
                mapOf(
                    "bre" to listOf("bre", "Move", "par"),
                    "bel" to listOf("bel", "Move", "pic"),
                    "eng" to listOf("eng", "Support", "bel", "pic"),
                ),
            ),
        )
        // All five scenarios are classical Europe with valid pinned saves.
        for (s in TutorialScenarios.all) {
            assertEquals("classical", s.variant)
            assertTrue(s.saveJson.contains("\"variant\":\"classical\""), "lesson ${s.lesson}")
            assertTrue(s.saveJson.contains("\"human\":\"England\""), "lesson ${s.lesson}")
        }
    }
}
