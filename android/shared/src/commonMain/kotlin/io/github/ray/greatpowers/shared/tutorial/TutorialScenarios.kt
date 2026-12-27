package io.github.ray.greatpowers.shared.tutorial

import io.github.ray.greatpowers.shared.model.AdvanceDto
import io.github.ray.greatpowers.shared.model.PhaseDto

/** One selectable order plan inside an interactive tutorial scenario. */
data class TutorialPlan(
    val id: String,
    val orders: List<List<String>>,
    val labelKey: String,
    val resultKey: String,
    val instructionsKey: String? = null,
)

/** A recorded result for one attempt in a tutorial lesson (used by the side-by-side comparison). */
data class AttemptOutcome(
    val planId: String,
    val labelKey: String,
    val succeeded: Boolean,
    val summaryKey: String,
)

/**
 * One deterministic `classical` Europe scenario (never saved to the save store). France's orders
 * are pinned in `pendingOrders` inside [saveJson], so the real Go/godip engine resolves every
 * alternative deterministically without bot randomness.
 */
data class TutorialScenario(
    val lesson: Int,
    val variant: String,
    val saveJson: String,
    val startPhase: PhaseDto,
    val focusProvinces: List<String>,
    val keyProvince: String,
    val titleKey: String,
    val bodyKey: String,
    val plan1: TutorialPlan,
    val plan2: TutorialPlan,
) {
    val teachesOrderEntry: Boolean get() = plan1.instructionsKey != null

    fun canRun(orders: Map<String, List<String>>): Boolean =
        !teachesOrderEntry || plan1.orders.all { it.first() in orders }

    fun plan(id: String): TutorialPlan? = when (id) {
        plan1.id -> plan1
        plan2.id -> plan2
        else -> null
    }

    fun planByIndex(index: Int): TutorialPlan? = when (index) {
        1 -> plan1
        2 -> plan2
        else -> null
    }
}

/** Five deterministic lessons on the classical Europe map. */
object TutorialScenarios {
    const val LESSON_MOVE_HOLD = 1
    const val LESSON_SUPPORT_HOLD = 2
    const val LESSON_LANDING = 3
    const val LESSON_CUT_SUPPORT = 4
    const val LESSON_BUILD = 5
    const val TOTAL = 5

    const val PLAN_1 = "plan-1"
    const val PLAN_2 = "plan-2"
    const val PLAN_CUSTOM = "custom"

    val SPRING_1901 = PhaseDto(year = 1901, season = "Spring", type = "Movement")
    val FALL_1901_ADJ = PhaseDto(year = 1901, season = "Fall", type = "Adjustment")

    private const val SAVE_MOVE_HOLD =
        """{"botLevels":{},"bounces":{},"control":{"wal":"England","yor":"England"},"dislodgeds":{},"dislodgers":{},"draw":false,"finished":false,"history":[],"human":"England","pendingOrders":{},"phase":{"season":"Spring","type":"Movement","year":1901},"seed":1,"supplyCenters":{"lon":"England"},"units":{"lon":{"nation":"England","type":"Army"}},"variant":"classical","version":1,"winner":""}"""

    private const val SAVE_SUPPORT_HOLD =
        """{"botLevels":{"France":"easy"},"bounces":{},"control":{"pic":"France","bur":"France"},"dislodgeds":{},"dislodgers":{},"draw":false,"finished":false,"history":[],"human":"England","pendingOrders":{"France":[["pic","Move","bel"],["bur","Support","pic","bel"]]},"phase":{"season":"Spring","type":"Movement","year":1901},"seed":1,"supplyCenters":{"bel":"England","lon":"England","par":"France"},"units":{"bel":{"nation":"England","type":"Army"},"eng":{"nation":"England","type":"Fleet"},"pic":{"nation":"France","type":"Army"},"bur":{"nation":"France","type":"Army"}},"variant":"classical","version":1,"winner":""}"""

    private const val SAVE_LANDING_BREST =
        """{"botLevels":{"Austria":"easy","France":"easy","Germany":"easy","Italy":"easy","Russia":"easy","Turkey":"easy"},"bounces":{},"control":{"cly":"England","gas":"France","pic":"France","wal":"England","yor":"England"},"dislodgeds":{},"dislodgers":{},"draw":false,"finished":false,"history":[],"human":"England","pendingOrders":{"France":[["bre","Hold"]]},"phase":{"season":"Spring","type":"Movement","year":1901},"seed":1,"supplyCenters":{"bre":"France","edi":"England","lon":"England","lvp":"England","mar":"France","par":"France"},"units":{"bre":{"nation":"France","type":"Army"},"eng":{"nation":"England","type":"Fleet"},"lon":{"nation":"England","type":"Army"},"mid":{"nation":"England","type":"Fleet"}},"variant":"classical","version":1,"winner":""}"""

    private const val SAVE_CUT_SUPPORT =
        """{"botLevels":{"Austria":"easy","France":"easy","Germany":"easy","Italy":"easy","Russia":"easy","Turkey":"easy"},"bounces":{},"control":{"cly":"England","gas":"France","pic":"France","wal":"England","yor":"England"},"dislodgeds":{},"dislodgers":{},"draw":false,"finished":false,"history":[],"human":"England","pendingOrders":{"France":[["par","Support","pic","pic"],["pic","Hold"]]},"phase":{"season":"Spring","type":"Movement","year":1901},"seed":1,"supplyCenters":{"bel":"England","bre":"England","edi":"England","lon":"England","lvp":"England","mar":"France","par":"France"},"units":{"bel":{"nation":"England","type":"Army"},"bre":{"nation":"England","type":"Army"},"eng":{"nation":"England","type":"Fleet"},"par":{"nation":"France","type":"Army"},"pic":{"nation":"France","type":"Army"}},"variant":"classical","version":1,"winner":""}"""

    private const val SAVE_WINTER_BUILD =
        """{"botLevels":{"Austria":"easy","France":"easy","Germany":"easy","Italy":"easy","Russia":"easy","Turkey":"easy"},"bounces":{},"control":{"cly":"England","gas":"France","pic":"France","wal":"England","yor":"England"},"dislodgeds":{},"dislodgers":{},"draw":false,"finished":false,"history":[],"human":"England","pendingOrders":{},"phase":{"season":"Fall","type":"Adjustment","year":1901},"seed":1,"supplyCenters":{"bre":"England","edi":"England","lon":"England","lvp":"England","mar":"France","par":"France"},"units":{"bre":{"nation":"England","type":"Army"},"eng":{"nation":"England","type":"Fleet"},"mar":{"nation":"France","type":"Army"},"mid":{"nation":"England","type":"Fleet"},"par":{"nation":"France","type":"Army"}},"variant":"classical","version":1,"winner":""}"""

    val moveHold = TutorialScenario(
        lesson = LESSON_MOVE_HOLD,
        variant = "classical",
        saveJson = SAVE_MOVE_HOLD,
        startPhase = SPRING_1901,
        focusProvinces = listOf("lon", "wal"),
        keyProvince = "wal",
        titleKey = "tutorial_lesson_head_1",
        bodyKey = "tutorial_lesson_body_1",
        plan1 = TutorialPlan(
            id = PLAN_1,
            orders = listOf(listOf("lon", "Hold")),
            labelKey = "tutorial_move_hold_plan_1",
            resultKey = "tutorial_move_hold_stayed",
            instructionsKey = "tutorial_move_hold_steps_1",
        ),
        plan2 = TutorialPlan(
            id = PLAN_2,
            orders = listOf(listOf("lon", "Move", "wal")),
            labelKey = "tutorial_move_hold_plan_2",
            resultKey = "tutorial_move_hold_arrived",
            instructionsKey = "tutorial_move_hold_steps_2",
        ),
    )

    val supportHold = TutorialScenario(
        lesson = LESSON_SUPPORT_HOLD,
        variant = "classical",
        saveJson = SAVE_SUPPORT_HOLD,
        startPhase = SPRING_1901,
        focusProvinces = listOf("bel", "eng", "pic", "bur"),
        keyProvince = "bel",
        titleKey = "tutorial_lesson_head_2",
        bodyKey = "tutorial_lesson_body_2",
        plan1 = TutorialPlan(
            id = PLAN_1,
            orders = listOf(listOf("bel", "Hold"), listOf("eng", "Hold")),
            labelKey = "tutorial_support_hold_plan_1",
            resultKey = "tutorial_support_hold_lost",
            instructionsKey = "tutorial_support_hold_steps_1",
        ),
        plan2 = TutorialPlan(
            id = PLAN_2,
            orders = listOf(listOf("bel", "Hold"), listOf("eng", "Support", "bel", "bel")),
            labelKey = "tutorial_support_hold_plan_2",
            resultKey = "tutorial_support_hold_defended",
            instructionsKey = "tutorial_support_hold_steps_2",
        ),
    )

    val landing = TutorialScenario(
        lesson = LESSON_LANDING,
        variant = "classical",
        saveJson = SAVE_LANDING_BREST,
        startPhase = SPRING_1901,
        focusProvinces = listOf("lon", "eng", "mid", "bre"),
        keyProvince = "bre",
        titleKey = "tutorial_lesson_head_3",
        bodyKey = "tutorial_lesson_body_3",
        plan1 = TutorialPlan(
            id = PLAN_1,
            orders = listOf(listOf("eng", "Move", "bre")),
            labelKey = "tutorial_l1_plan_1",
            resultKey = "tutorial_l1_res_1_fail",
        ),
        plan2 = TutorialPlan(
            id = PLAN_2,
            orders = listOf(
                listOf("lon", "Move", "bre"),
                listOf("eng", "Convoy", "lon", "bre"),
                listOf("mid", "Support", "lon", "bre"),
            ),
            labelKey = "tutorial_l1_plan_2",
            resultKey = "tutorial_l1_res_2_ok",
        ),
    )

    val cutSupport = TutorialScenario(
        lesson = LESSON_CUT_SUPPORT,
        variant = "classical",
        saveJson = SAVE_CUT_SUPPORT,
        startPhase = SPRING_1901,
        focusProvinces = listOf("bel", "bre", "eng", "pic", "par"),
        keyProvince = "pic",
        titleKey = "tutorial_lesson_head_4",
        bodyKey = "tutorial_lesson_body_4",
        plan1 = TutorialPlan(
            id = PLAN_1,
            orders = listOf(
                listOf("bel", "Move", "pic"),
                listOf("eng", "Support", "bel", "pic"),
                listOf("bre", "Hold"),
            ),
            labelKey = "tutorial_l2_plan_1",
            resultKey = "tutorial_l2_res_1_fail",
        ),
        plan2 = TutorialPlan(
            id = PLAN_2,
            orders = listOf(
                listOf("bre", "Move", "par"),
                listOf("bel", "Move", "pic"),
                listOf("eng", "Support", "bel", "pic"),
            ),
            labelKey = "tutorial_l2_plan_2",
            resultKey = "tutorial_l2_res_2_ok",
        ),
    )

    val build = TutorialScenario(
        lesson = LESSON_BUILD,
        variant = "classical",
        saveJson = SAVE_WINTER_BUILD,
        startPhase = FALL_1901_ADJ,
        focusProvinces = listOf("lon", "eng", "mid", "bre"),
        keyProvince = "lon",
        titleKey = "tutorial_lesson_head_5",
        bodyKey = "tutorial_lesson_body_5",
        plan1 = TutorialPlan(
            id = PLAN_1,
            orders = listOf(listOf("lon", "Build", "Fleet")),
            labelKey = "tutorial_l3_plan_1",
            resultKey = "tutorial_l3_res_1_ok",
        ),
        plan2 = TutorialPlan(
            id = PLAN_2,
            orders = listOf(listOf("lon", "Build", "Army")),
            labelKey = "tutorial_l3_plan_2",
            resultKey = "tutorial_l3_res_2_ok",
        ),
    )

    val all: List<TutorialScenario> = listOf(moveHold, supportHold, landing, cutSupport, build)

    fun forLesson(lesson: Int): TutorialScenario =
        all[lesson.coerceIn(LESSON_MOVE_HOLD, TOTAL) - 1]

    fun hasNext(lesson: Int): Boolean = lesson in LESSON_MOVE_HOLD until TOTAL

    /**
     * Identifies which plan matches [orders] (ignoring omitted Hold defaults on units not listed
     * in a plan that leaves them holding).
     */
    fun matchPlanId(scenario: TutorialScenario, orders: Map<String, List<String>>): String? {
        fun effective(list: List<List<String>>): Map<String, List<String>> =
            list.filterNot { it.getOrNull(1) == "Hold" }.associateBy { it.first() }
        if (scenario.teachesOrderEntry) {
            return listOf(scenario.plan1, scenario.plan2)
                .firstOrNull { plan -> plan.orders.associateBy { it.first() } == orders }
                ?.id
        }
        val submitted = orders.filterValues { it.getOrNull(1) != "Hold" }
        return when {
            submitted == effective(scenario.plan1.orders) -> scenario.plan1.id
            submitted == effective(scenario.plan2.orders) -> scenario.plan2.id
            else -> null
        }
    }

    /** Evaluates the outcome of [orders] after [adv] resolved [scenario]'s turn. */
    fun evaluate(
        scenario: TutorialScenario,
        orders: Map<String, List<String>>,
        adv: AdvanceDto?,
    ): AttemptOutcome {
        val matchedId = matchPlanId(scenario, orders)
        val matched = matchedId?.let { scenario.plan(it) }
        val firstPhase = adv?.phases?.firstOrNull()
        fun englandAt(province: String): Boolean =
            adv?.state?.units?.any { it.province == province && it.nation == "England" } == true
        val succeeded = when (scenario.lesson) {
            LESSON_MOVE_HOLD ->
                if (matchedId == PLAN_1) englandAt("lon") else englandAt(scenario.keyProvince)
            LESSON_SUPPORT_HOLD -> englandAt(scenario.keyProvince) &&
                firstPhase?.moves?.none { it.from == scenario.keyProvince && it.nation == "England" } == true
            LESSON_BUILD ->
                firstPhase?.built?.any { it.province == scenario.keyProvince && it.nation == "England" } == true ||
                    adv?.state?.units?.any { it.province == scenario.keyProvince && it.nation == "England" } == true
            else ->
                firstPhase?.moves?.any { it.to == scenario.keyProvince && it.nation == "England" } == true ||
                    adv?.state?.units?.any { it.province == scenario.keyProvince && it.nation == "England" } == true
        }
        val summaryKey = when {
            scenario.lesson == LESSON_MOVE_HOLD -> when {
                englandAt(scenario.keyProvince) -> scenario.plan2.resultKey
                englandAt("lon") -> scenario.plan1.resultKey
                else -> "tutorial_move_hold_other"
            }
            scenario.lesson == LESSON_SUPPORT_HOLD -> when {
                matchedId == PLAN_1 && !succeeded -> scenario.plan1.resultKey
                matchedId == PLAN_2 && succeeded -> scenario.plan2.resultKey
                succeeded -> "tutorial_support_hold_stayed"
                else -> "tutorial_support_hold_other"
            }
            matched != null && scenario.lesson == LESSON_BUILD && succeeded -> matched.resultKey
            matched != null && matched.id == PLAN_2 && succeeded -> matched.resultKey
            matched != null && matched.id == PLAN_1 && !succeeded -> matched.resultKey
            succeeded -> "tutorial_custom_ok"
            else -> "tutorial_custom_fail"
        }
        return AttemptOutcome(
            planId = matchedId ?: PLAN_CUSTOM,
            labelKey = matched?.labelKey ?: "tutorial_custom_plan",
            succeeded = succeeded,
            summaryKey = summaryKey,
        )
    }
}
