package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.ray.greatpowers.shared.map.CONVOY_ICON_RADIUS
import io.github.ray.greatpowers.shared.map.MapInk
import io.github.ray.greatpowers.shared.map.MapPaper
import io.github.ray.greatpowers.shared.map.RESULT_LINE_WIDTH
import io.github.ray.greatpowers.shared.map.ResultColors
import io.github.ray.greatpowers.shared.map.convoyMoveEffect
import io.github.ray.greatpowers.shared.map.drawConvoyAnchor
import io.github.ray.greatpowers.shared.map.drawDislodgedToken
import io.github.ray.greatpowers.shared.map.drawNewlyBuiltBadge
import io.github.ray.greatpowers.shared.map.drawScMark
import io.github.ray.greatpowers.shared.map.drawUnitToken
import io.github.ray.greatpowers.shared.map.markDot
import io.github.ray.greatpowers.shared.map.markLine
import io.github.ray.greatpowers.shared.map.markRing
import io.github.ray.greatpowers.shared.map.supportDashEffect
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.tutorial.TutorialScenarios
import io.github.ray.greatpowers.shared.resources.ui_lang
import org.jetbrains.compose.resources.stringResource
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

private val HandbookBlue = Color(0xFF33559B)
private val HandbookRed = Color(0xFFB43D41)
private val HandbookSea = Color(0xFFBFD4DF)
private val HandbookLand = Color(0xFFE7D8B6)
private val HandbookLandEdge = Color(0xFF8C7E63)
private val HandbookNewlyBuiltColor = Color(0xFF4ADE80)
private val HandbookNewlyBuiltHalo = Color(0xFF121A27)
private val HandbookTwoColumnMin = 680.dp

private enum class RuleCategory(val id: String, val labelEn: String, val labelRu: String) {
    ALL("all", "All", "Все"),
    ORDERS("orders", "Orders", "Приказы"),
    COMBAT("combat", "Combat", "Бой"),
    FLEET("fleet", "Fleet", "Флот"),
    PHASE("phase", "Phases", "Фазы"),
}

private enum class RuleCardId(
    val id: String,
    val category: RuleCategory,
    val lesson: Int,
    val titleEn: String,
    val titleRu: String,
    val beforeEn: String,
    val beforeRu: String,
    val afterEn: String,
    val afterRu: String,
    val footnoteEn: String? = null,
    val footnoteRu: String? = null,
) {
    MOVE(
        id = "move",
        category = RuleCategory.ORDERS,
        lesson = TutorialScenarios.LESSON_MOVE_HOLD,
        titleEn = "Move",
        titleRu = "Ход",
        beforeEn = "The army is ordered to march into an empty neighbouring province.",
        beforeRu = "Армия получает приказ войти в пустую соседнюю провинцию.",
        afterEn = "With no opposition, the army occupies the province and claims its centre.",
        afterRu = "Без сопротивления армия занимает провинцию и её центр.",
        footnoteEn = "On the map, tap your army, choose Move, then tap the destination. Choose Hold to stay in place.",
        footnoteRu = "На карте нажмите на армию, выберите «Ход», затем нажмите на цель. Чтобы остаться на месте, выберите «Стоять».",
    ),
    SUPPORT(
        id = "support",
        category = RuleCategory.COMBAT,
        lesson = TutorialScenarios.LESSON_SUPPORT_HOLD,
        titleEn = "Support (2:1)",
        titleRu = "Поддержка (2:1)",
        beforeEn = "A second army adds +1 strength to the attack against a single defender.",
        beforeRu = "Вторая армия добавляет +1 к силе атаки против одного защитника.",
        afterEn = "At 2 vs 1, the attack breaks through and dislodges the defender.",
        afterRu = "При счёте 2 против 1 атака прорывается и выбивает защитника.",
        footnoteEn = "Support adds 1 to defence. Tap the supporting unit, choose Support, then tap the defending province twice.",
        footnoteRu = "Поддержка добавляет 1 к обороне. Нажмите на отряд поддержки, выберите «Поддержка», затем дважды нажмите на провинцию защитника.",
    ),
    CONVOY(
        id = "convoy",
        category = RuleCategory.FLEET,
        lesson = TutorialScenarios.LESSON_LANDING,
        titleEn = "Convoy",
        titleRu = "Конвой",
        beforeEn = "A fleet at sea ferries an army across the channel to a distant coast.",
        beforeRu = "Флот в море переправляет армию через пролив на дальний берег.",
        afterEn = "The army lands on the far shore while the fleet keeps holding the sea.",
        afterRu = "Армия высаживается на противоположном берегу, а флот остаётся в море.",
    ),
    BOUNCE(
        id = "bounce",
        category = RuleCategory.COMBAT,
        lesson = TutorialScenarios.LESSON_LANDING,
        titleEn = "Bounce (1:1)",
        titleRu = "Отскок (1:1)",
        beforeEn = "Two equal armies try to enter the same province on the same turn.",
        beforeRu = "Две равные армии одновременно идут в одну и ту же провинцию.",
        afterEn = "At 1 vs 1, both attacks bounce (×) and both armies stay put.",
        afterRu = "При равенстве 1 против 1 оба хода отскакивают (×) — отряды остаются на местах.",
    ),
    CUT(
        id = "cut",
        category = RuleCategory.ORDERS,
        lesson = TutorialScenarios.LESSON_CUT_SUPPORT,
        titleEn = "Cut support",
        titleRu = "Срез поддержки",
        beforeEn = "An enemy army attacks the supporting unit directly from the flank.",
        beforeRu = "Вражеская армия атакует поддерживающий отряд прямо с фланга.",
        afterEn = "The attack cuts the support (×), turning the main assault into a 1:1 bounce.",
        afterRu = "Атака срывает поддержку (×), и главный удар оборачивается отскоком 1:1.",
    ),
    BUILD(
        id = "build",
        category = RuleCategory.PHASE,
        lesson = TutorialScenarios.LESSON_BUILD,
        titleEn = "Winter build",
        titleRu = "Зимняя постройка",
        beforeEn = "In Winter, an open home supply centre lets you raise a new unit.",
        beforeRu = "Зимой свободный домашний центр снабжения позволяет построить новый отряд.",
        afterEn = "In the winter results and turn history, each new unit has a green + badge.",
        afterRu = "В итогах зимы и истории хода новые отряды отмечены зелёным значком +.",
        footnoteEn = "Online missed-turn limits: 1/5 min → 3 · 1/12/24 h → 2",
        footnoteRu = "Лимит пропусков онлайн: 1/5 мин → 3 · 1/12/24 ч → 2",
    ),
}

@Composable
private fun isRussian(): Boolean = stringResource(Res.string.ui_lang) == "ru"

/** Interactive visual handbook below the map's core rules text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RulesHandbookSection(
    onOpenLesson: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ru = isRussian()
    val twoColumnMin = HandbookTwoColumnMin * LocalDensity.current.fontScale.coerceAtLeast(1f)
    var filter by remember { mutableStateOf(RuleCategory.ALL) }
    val shownAfter = remember { mutableStateMapOf<RuleCardId, Boolean>() }
    val cards = remember(filter) {
        if (filter == RuleCategory.ALL) RuleCardId.entries
        else RuleCardId.entries.filter { it.category == filter }
    }

    Column(
        modifier.fillMaxWidth().padding(top = 12.dp, bottom = 16.dp).testTag("rules-handbook"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.Gold.copy(alpha = 0.25f)))
        Text(
            if (ru) "Интерактивный справочник" else "Interactive handbook",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Palette.Paper,
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RuleCategory.entries.forEach { cat ->
                HandbookFilterChip(
                    label = if (ru) cat.labelRu else cat.labelEn,
                    active = filter == cat,
                    tag = "rules-filter:${cat.id}",
                    onClick = { filter = cat },
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= twoColumnMin) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cards.chunked(2).forEach { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { card ->
                                HandbookCard(
                                    card = card,
                                    ru = ru,
                                    after = shownAfter[card] == true,
                                    onAfterChange = { shownAfter[card] = it },
                                    onOpenLesson = onOpenLesson,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                    equalHeight = true,
                                )
                            }
                            if (row.size == 1) Box(Modifier.weight(1f))
                        }
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    cards.forEach { card ->
                        HandbookCard(
                            card = card,
                            ru = ru,
                            after = shownAfter[card] == true,
                            onAfterChange = { shownAfter[card] = it },
                            onOpenLesson = onOpenLesson,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HandbookFilterChip(
    label: String,
    active: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val shape = CircleShape
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (active) Palette.Gold else Palette.Text.copy(alpha = 0.05f), shape)
            .border(
                if (active) BorderStroke(1.dp, Palette.Gold2.copy(alpha = 0.7f))
                else BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.30f)),
                shape,
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = active }
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) Palette.GoldInk else Palette.Text,
            maxLines = 1,
        )
    }
}

@Composable
private fun HandbookCard(
    card: RuleCardId,
    ru: Boolean,
    after: Boolean,
    onAfterChange: (Boolean) -> Unit,
    onOpenLesson: ((Int) -> Unit)?,
    modifier: Modifier = Modifier,
    equalHeight: Boolean = false,
) {
    val measurer = rememberTextMeasurer()
    SheetTile(
        modifier.testTag("rules-card:${card.id}"),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (equalHeight) Modifier.weight(1f) else Modifier)
                .padding(14.dp),
        ) {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (ru) card.titleRu else card.titleEn,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Palette.Paper,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .background(Palette.Gold.copy(alpha = 0.14f), CircleShape)
                            .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.34f)), CircleShape)
                            .padding(horizontal = 10.dp, vertical = 3.dp),
                    ) {
                        Text(
                            if (ru) card.category.labelRu else card.category.labelEn,
                            style = MaterialTheme.typography.labelSmall,
                            color = Palette.Gold,
                            maxLines = 1,
                        )
                    }
                }

                // Tactical diagram on MapPaper matching ResultLegend.kt
                Canvas(
                    Modifier
                        .fillMaxWidth()
                        .height(118.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MapPaper, RoundedCornerShape(10.dp))
                        .border(BorderStroke(1.dp, MapInk.copy(alpha = 0.25f)), RoundedCornerShape(10.dp)),
                ) {
                    drawRuleDiagram(card, after, measurer)
                }

                // Before / After toggle pills
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HandbookStateButton(
                        label = if (ru) "До хода" else "Before",
                        active = !after,
                        tag = "rules-toggle:${card.id}:before",
                        onClick = { onAfterChange(false) },
                        modifier = Modifier.weight(1f),
                    )
                    HandbookStateButton(
                        label = if (ru) "После хода" else "After",
                        active = after,
                        tag = "rules-toggle:${card.id}:after",
                        onClick = { onAfterChange(true) },
                        modifier = Modifier.weight(1f),
                    )
                }

                Text(
                    when {
                        after && ru -> card.afterRu
                        after -> card.afterEn
                        ru -> card.beforeRu
                        else -> card.beforeEn
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = Palette.Text,
                    modifier = Modifier.testTag("rules-caption:${card.id}"),
                )
            }

            if (equalHeight) Spacer(Modifier.weight(1f))

            val footnote = if (ru) card.footnoteRu else card.footnoteEn
            if (footnote != null || onOpenLesson != null) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (footnote != null) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .background(Palette.Text.copy(alpha = 0.05f), RoundedCornerShape(10.dp))
                                .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.24f)), RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(
                                footnote,
                                style = MaterialTheme.typography.bodySmall,
                                color = Palette.Text2,
                            )
                        }
                    }

                    if (onOpenLesson != null) {
                        val shape = CircleShape
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(shape)
                                .background(Palette.Gold.copy(alpha = 0.14f), shape)
                                .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.55f)), shape)
                                .clickable(role = Role.Button) { onOpenLesson(card.lesson) }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                                .testTag("rules-try:${card.id}"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (ru) "Попробовать в обучении →" else "Try in tutorial →",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = Palette.Gold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HandbookStateButton(
    label: String,
    active: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (active) Palette.Gold else Palette.Text.copy(alpha = 0.05f), shape)
            .border(
                if (active) BorderStroke(1.dp, Palette.Gold2.copy(alpha = 0.7f))
                else BorderStroke(1.dp, Palette.Line.copy(alpha = 0.45f)),
                shape,
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = active }
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = if (active) Palette.GoldInk else Palette.Text2,
            maxLines = 1,
        )
    }
}

private fun DrawScope.drawRuleDiagram(card: RuleCardId, after: Boolean, measurer: TextMeasurer) {
    fun pt(fx: Float, fy: Float) = Offset(size.width * fx, size.height * fy)
    val lineW = RESULT_LINE_WIDTH.toPx()
    val edge = 0.7.dp.toPx()
    val token = minOf(size.height * 0.28f, 30.dp.toPx())
    val scRadius = 4.6.dp.toPx()

    // Subtle paper border divider
    when (card) {
        RuleCardId.MOVE -> {
            drawProvinceSplit(0.50f)
            val from = pt(0.26f, 0.52f)
            val to = pt(0.74f, 0.52f)
            if (!after) {
                drawScMark(to, scRadius, null)
                drawUnitToken("Army", from, token, HandbookBlue)
                drawHandbookArrow(
                    from + Offset(token * 0.62f, 0f),
                    to - Offset(scRadius + 5.dp.toPx(), 0f),
                    HandbookBlue,
                    lineW,
                    edge,
                )
            } else {
                drawRect(
                    HandbookBlue.copy(alpha = 0.14f),
                    topLeft = Offset(size.width * 0.50f, 0f),
                    size = Size(size.width * 0.50f, size.height),
                )
                markRing(to, token * 0.66f, HandbookBlue, 1.6.dp.toPx(), edge, MapInk)
                drawUnitToken("Army", to, token, HandbookBlue)
                drawBadgePill(measurer, "SC", pt(0.74f, 0.18f), HandbookBlue, Palette.Paper)
            }
        }

        RuleCardId.SUPPORT -> {
            drawProvinceSplit(0.54f)
            val attacker = pt(0.24f, 0.34f)
            val helper = pt(0.24f, 0.74f)
            val target = pt(0.76f, 0.50f)
            val arrowStart = attacker + Offset(token * 0.58f, token * 0.14f)
            val arrowTip = target - Offset(token * 0.62f, token * 0.10f)
            val join = Offset((arrowStart.x + arrowTip.x) * 0.52f, (arrowStart.y + arrowTip.y) * 0.52f)
            if (!after) {
                drawUnitToken("Army", attacker, token, HandbookBlue)
                drawUnitToken("Army", helper, token, HandbookBlue)
                drawUnitToken("Army", target, token, HandbookRed)
                drawHandbookArrow(arrowStart, arrowTip, HandbookBlue, lineW, edge)
                markLine(
                    helper + Offset(token * 0.52f, -token * 0.28f),
                    join,
                    0f,
                    0f,
                    HandbookBlue,
                    lineW,
                    edge,
                    supportDashEffect(lineW),
                    MapInk,
                )
                markDot(join, 2.8.dp.toPx(), HandbookBlue, edge, MapInk)
                drawBadgePill(measurer, "2", pt(0.46f, 0.22f), HandbookBlue, Palette.Paper)
                drawBadgePill(measurer, "1", pt(0.76f, 0.20f), HandbookRed, Palette.Paper)
            } else {
                drawRect(
                    HandbookBlue.copy(alpha = 0.14f),
                    topLeft = Offset(size.width * 0.54f, 0f),
                    size = Size(size.width * 0.46f, size.height),
                )
                drawUnitToken("Army", helper, token, HandbookBlue)
                drawUnitToken("Army", target - Offset(token * 0.36f, 0f), token, HandbookBlue)
                drawDislodgedToken(
                    "Army",
                    target + Offset(token * 0.68f, token * 0.30f),
                    token * 0.90f,
                    HandbookRed,
                    disc = ResultColors.Retreat,
                )
                drawBadgePill(measurer, "2:1", pt(0.74f, 0.17f), HandbookBlue, Palette.Paper)
            }
        }

        RuleCardId.CONVOY -> {
            // Left land, middle sea channel, right land
            drawRect(HandbookLand, Offset.Zero, Size(size.width * 0.29f, size.height))
            drawRect(HandbookSea, Offset(size.width * 0.29f, 0f), Size(size.width * 0.42f, size.height))
            drawRect(HandbookLand, Offset(size.width * 0.71f, 0f), Size(size.width * 0.29f, size.height))
            drawLine(HandbookLandEdge, pt(0.29f, 0f), pt(0.29f, 1f), strokeWidth = 1.4.dp.toPx())
            drawLine(HandbookLandEdge, pt(0.71f, 0f), pt(0.71f, 1f), strokeWidth = 1.4.dp.toPx())

            val leftArmy = pt(0.15f, 0.38f)
            val seaFleet = pt(0.50f, 0.68f)
            val rightLand = pt(0.85f, 0.38f)
            val join = pt(0.50f, 0.38f)
            val dotR = 1.5.dp.toPx()

            if (!after) {
                drawHandbookArrow(
                    leftArmy + Offset(token * 0.56f, 0f),
                    rightLand - Offset(token * 0.35f, 0f),
                    HandbookBlue,
                    lineW,
                    edge,
                    effect = convoyMoveEffect(lineW),
                )
                for (i in 1..4) {
                    val f = i / 5f
                    val p = seaFleet + (join - seaFleet) * f
                    markDot(p, dotR, HandbookBlue, edge, MapInk)
                }
                drawConvoyAnchor(seaFleet, lineW * CONVOY_ICON_RADIUS * 0.85f, HandbookBlue, MapInk)
                drawUnitToken("Army", leftArmy, token, HandbookBlue)
            } else {
                drawConvoyAnchor(seaFleet, lineW * CONVOY_ICON_RADIUS * 0.85f, HandbookBlue.copy(alpha = 0.75f), MapInk.copy(alpha = 0.75f))
                markRing(rightLand, token * 0.66f, HandbookBlue, 1.6.dp.toPx(), edge, MapInk)
                drawUnitToken("Army", rightLand, token, HandbookBlue)
            }
        }

        RuleCardId.BOUNCE -> {
            drawProvinceSplit(0.35f)
            drawProvinceSplit(0.65f)
            val left = pt(0.18f, 0.52f)
            val mid = pt(0.50f, 0.52f)
            val right = pt(0.82f, 0.52f)
            drawUnitToken("Army", left, token, HandbookBlue)
            drawUnitToken("Army", right, token, HandbookRed)
            if (!after) {
                drawHandbookArrow(left + Offset(token * 0.58f, 0f), mid - Offset(4.dp.toPx(), 0f), HandbookBlue, lineW, edge)
                drawHandbookArrow(right - Offset(token * 0.58f, 0f), mid + Offset(4.dp.toPx(), 0f), HandbookRed, lineW, edge)
                drawBadgePill(measurer, "1", pt(0.18f, 0.18f), HandbookBlue, Palette.Paper)
                drawBadgePill(measurer, "1", pt(0.82f, 0.18f), HandbookRed, Palette.Paper)
            } else {
                drawHandbookArrow(
                    left + Offset(token * 0.58f, 0f),
                    mid - Offset(9.dp.toPx(), 0f),
                    HandbookBlue.copy(alpha = 0.6f),
                    lineW,
                    edge,
                    open = true,
                )
                drawHandbookArrow(
                    right - Offset(token * 0.58f, 0f),
                    mid + Offset(9.dp.toPx(), 0f),
                    HandbookRed.copy(alpha = 0.6f),
                    lineW,
                    edge,
                    open = true,
                )
                drawCross(mid, 6.5.dp.toPx(), lineW, edge)
                drawBadgePill(measurer, "1:1", pt(0.50f, 0.20f), ResultColors.Cross, Palette.Paper)
            }
        }

        RuleCardId.CUT -> {
            drawProvinceSplit(0.58f)
            val attacker = pt(0.24f, 0.30f)
            val support = pt(0.32f, 0.74f)
            val target = pt(0.79f, 0.42f)
            val flankRed = pt(0.79f, 0.78f)
            val mainStart = attacker + Offset(token * 0.56f, token * 0.12f)
            val mainTip = target - Offset(token * 0.58f, token * 0.08f)
            val join = Offset((mainStart.x + mainTip.x) * 0.52f, (mainStart.y + mainTip.y) * 0.52f)
            val supStart = support + Offset(token * 0.45f, -token * 0.32f)

            drawUnitToken("Army", attacker, token * 0.94f, HandbookBlue)
            drawUnitToken("Army", support, token * 0.94f, HandbookBlue)
            drawUnitToken("Army", target, token * 0.94f, HandbookRed)
            drawUnitToken("Army", flankRed, token * 0.94f, HandbookRed)

            if (!after) {
                drawHandbookArrow(mainStart, mainTip, HandbookBlue, lineW, edge)
                markLine(supStart, join, 0f, 0f, HandbookBlue, lineW, edge, supportDashEffect(lineW), MapInk)
                markDot(join, 2.6.dp.toPx(), HandbookBlue, edge, MapInk)
                drawHandbookArrow(
                    flankRed - Offset(token * 0.56f, 0f),
                    support + Offset(token * 0.60f, token * 0.04f),
                    HandbookRed,
                    lineW,
                    edge,
                )
            } else {
                drawHandbookArrow(mainStart, mainTip, HandbookBlue.copy(alpha = 0.6f), lineW, edge, open = true)
                drawCross(Offset((mainStart.x + mainTip.x) * 0.5f, (mainStart.y + mainTip.y) * 0.5f), 5.5.dp.toPx(), lineW, edge)
                markLine(supStart, join, 0f, 0f, HandbookBlue.copy(alpha = 0.55f), lineW, edge, supportDashEffect(lineW), MapInk.copy(alpha = 0.55f))
                val cutMid = Offset((supStart.x + join.x) * 0.52f, (supStart.y + join.y) * 0.52f)
                drawCross(cutMid, 5.5.dp.toPx(), lineW, edge)
                drawHandbookArrow(
                    flankRed - Offset(token * 0.56f, 0f),
                    support + Offset(token * 0.62f, token * 0.04f),
                    HandbookRed.copy(alpha = 0.6f),
                    lineW,
                    edge,
                    open = true,
                )
                drawBadgePill(measurer, "1:1", pt(0.79f, 0.14f), ResultColors.Cross, Palette.Paper)
            }
        }

        RuleCardId.BUILD -> {
            // Home supply centre box on map paper
            val center = pt(0.50f, 0.54f)
            drawRoundRect(
                HandbookBlue.copy(alpha = 0.12f),
                topLeft = pt(0.24f, 0.14f),
                size = Size(size.width * 0.52f, size.height * 0.74f),
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
            )
            drawRoundRect(
                HandbookBlue.copy(alpha = 0.42f),
                topLeft = pt(0.24f, 0.14f),
                size = Size(size.width * 0.52f, size.height * 0.74f),
                cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                style = Stroke(1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f))),
            )
            if (!after) {
                markRing(center, scRadius * 1.9f, HandbookBlue, 1.6.dp.toPx(), edge, MapInk)
                drawScMark(center, scRadius, HandbookBlue)
                drawBadgePill(measurer, "+", pt(0.60f, 0.30f), HandbookNewlyBuiltColor, HandbookNewlyBuiltHalo)
            } else {
                drawUnitToken("Army", center, token * 1.1f, HandbookBlue)
                drawNewlyBuiltBadge(center, token * 1.1f)
            }
        }
    }
}

private fun DrawScope.drawProvinceSplit(fx: Float) {
    val x = size.width * fx
    drawLine(
        HandbookLandEdge.copy(alpha = 0.5f),
        Offset(x, 0f),
        Offset(x, size.height),
        strokeWidth = 1.2.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
    )
}

private fun DrawScope.drawHandbookArrow(
    start: Offset,
    tip: Offset,
    colour: Color,
    width: Float,
    edge: Float,
    open: Boolean = false,
    effect: PathEffect? = null,
) {
    val vec = tip - start
    val dist = vec.getDistance()
    if (dist <= 1f) return
    val angle = atan2(vec.y, vec.x)
    val dir = Offset(cos(angle), sin(angle))
    val perp = Offset(-sin(angle), cos(angle))
    val headLen = minOf(9.dp.toPx(), dist * 0.45f)
    val side = headLen * 0.48f
    val end = tip - dir * headLen
    val outline = MapInk.copy(alpha = colour.alpha)

    markLine(start, end, 0f, 0f, colour, width, edge, effect, outline)

    val head = Path().apply {
        moveTo(end.x + perp.x * side, end.y + perp.y * side)
        lineTo(tip.x, tip.y)
        lineTo(end.x - perp.x * side, end.y - perp.y * side)
        if (!open) close()
    }
    if (open) {
        drawPath(head, outline, style = Stroke(width + edge * 2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(head, colour, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
    } else {
        drawPath(head, outline, style = Stroke(edge * 2f, join = StrokeJoin.Round))
        drawPath(head, colour)
    }
}

private fun DrawScope.drawCross(center: Offset, arm: Float, width: Float, edge: Float) {
    val pairs = listOf(
        Offset(center.x - arm, center.y - arm) to Offset(center.x + arm, center.y + arm),
        Offset(center.x - arm, center.y + arm) to Offset(center.x + arm, center.y - arm),
    )
    for ((a, b) in pairs) {
        markLine(a, b, 0f, 0f, ResultColors.Cross, width, edge, null, MapPaper)
    }
}

private fun DrawScope.drawBadgePill(
    measurer: TextMeasurer,
    label: String,
    center: Offset,
    bg: Color,
    fg: Color,
) {
    val layout = measurer.measure(
        text = label,
        style = TextStyle(color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold),
    )
    val padH = 5.dp.toPx()
    val padV = 2.dp.toPx()
    val pillW = maxOf(layout.size.width + padH * 2f, 18.dp.toPx())
    val pillH = layout.size.height + padV * 2f
    val topLeft = Offset(center.x - pillW / 2f, center.y - pillH / 2f)
    drawRoundRect(MapInk.copy(alpha = 0.25f), topLeft + Offset(0f, 1.dp.toPx()), Size(pillW, pillH), CornerRadius(pillH / 2f, pillH / 2f))
    drawRoundRect(bg, topLeft, Size(pillW, pillH), CornerRadius(pillH / 2f, pillH / 2f))
    drawText(
        layout,
        topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f),
    )
}
