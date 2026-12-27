package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.continue_game
import io.github.ray.greatpowers.shared.resources.choose_level
import io.github.ray.greatpowers.shared.resources.choose_map_count
import io.github.ray.greatpowers.shared.resources.choose_power_of
import io.github.ray.greatpowers.shared.resources.map_from_year
import io.github.ray.greatpowers.shared.resources.map_powers
import io.github.ray.greatpowers.shared.resources.new_game_start
import io.github.ray.greatpowers.shared.resources.power_centres
import io.github.ray.greatpowers.shared.resources.new_game_step_level
import io.github.ray.greatpowers.shared.resources.new_game_step_map
import io.github.ray.greatpowers.shared.resources.new_game_step_power
import io.github.ray.greatpowers.shared.resources.new_game_title
import io.github.ray.greatpowers.shared.resources.rules
import io.github.ray.greatpowers.shared.resources.step_current
import io.github.ray.greatpowers.shared.resources.step_done
import io.github.ray.greatpowers.shared.resources.step_todo
import io.github.ray.greatpowers.shared.resources.variants_failed
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.random.Random
import kotlinx.coroutines.CancellationException

/** Powers of the classical map. */
val CLASSICAL_POWERS = listOf("Austria", "England", "France", "Germany", "Italy", "Russia", "Turkey")

/** Bot levels offered by the New game sheet (`level:<level>`); the core default is normal. */
val BOT_LEVELS = listOf("easy", "normal", "hard")

/** Config of a new game on [variant] for [power] against bots of [level]; a fresh seed per game unless one is given. */
fun newGameConfig(
    power: String,
    level: String,
    seed: Long = Random.nextLong(1, Int.MAX_VALUE.toLong()),
    variant: String = "classical",
) = NewGameConfig(variant = variant, seed = seed, human = power, botLevel = level)

/**
 * The only maps a release build offers for a new game, until the others are fixed (2026-12-13).
 * Saves on any map still open, list and continue. To offer every map again, delete this list.
 */
val RELEASE_MAPS = listOf("classical", "classical-fva", "classical-gvi")

/**
 * What the map list of the New game sheet offers: the core's `inPicker` variants, in the core's
 * menu order. [allMaps] false (release builds) keeps only [RELEASE_MAPS].
 */
fun pickerVariants(variants: List<VariantDto>, allMaps: Boolean = true): List<VariantDto> =
    variants.filter { it.inPicker && (allMaps || it.id in RELEASE_MAPS) }

/** The map list of the New game sheet: [Loaded] or [Failed]; null in the sheet while loading. */
sealed interface VariantsLoad {
    data class Loaded(val variants: List<VariantDto>) : VariantsLoad
    data class Failed(val message: String) : VariantsLoad
}

/**
 * The New game sheet's content (architecture §13): a stepper Map → Power → Level under the
 * title. Step 1 is a vertical list of map rows (`variant:<id>`: picture, name, power count).
 * Step 2 shows the picked map with its Rules (`btn:rules`) beside the power chips
 * (`power:<nation>`, a shield in the power's map colour); a pick previews its provinces. Continue opens step 3. Step 3 has the
 * bot level as a segmented control (`level:<level>`, normal preselected), a summary and Start
 * (`btn:start`). The back arrow (`btn:back`) calls [onBack], which goes back one step. [seed]
 * fixes the seed (debug test flows), else each game gets a new one. [includeRandom] offers the
 * random bot level only in the debug app. [allMaps] false (release builds) offers only [RELEASE_MAPS].
 */
@Composable
fun NewGameScreen(
    variants: VariantsLoad?,
    draft: NewGameDraft,
    onDraft: (NewGameDraft) -> Unit,
    modifier: Modifier = Modifier,
    seed: Long? = null,
    onStart: (NewGameConfig) -> Unit,
    onBack: (() -> Unit)? = null,
    onRules: ((String) -> Unit)? = null,
    includeRandom: Boolean = false,
    allMaps: Boolean = true,
) {
    val list = (variants as? VariantsLoad.Loaded)?.variants?.let { pickerVariants(it, allMaps) }
    val chosen = list?.firstOrNull { it.id == draft.variant }
    // A pick the list does not offer (yet) shows the map list.
    val step = if (chosen == null) NewGameStep.Map else draft.step
    // The whole sheet scrolls, header too: with large text on a short screen the header alone
    // takes most of the height, and a pinned one would leave the step no room at all.
    BoxWithConstraints(modifier) {
        val portrait = maxHeight > maxWidth
        val density = LocalDensity.current
        var headerHeight by remember { mutableStateOf(0.dp) }
        // Height a step has on screen under the header (paddings and gap taken off).
        val room = (maxHeight - 24.dp - 8.dp - headerHeight).coerceAtLeast(0.dp)
        // Each step opens at its top.
        val scroll = remember(step) { ScrollState(0) }
        Column(
            Modifier.fillMaxSize().bottomScrollCue(scroll).verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 12.dp).testTag("new-game-scroll"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SheetHeader(
                stringResource(Res.string.new_game_title),
                onBack,
                Modifier.onSizeChanged { headerHeight = with(density) { it.height.toDp() } },
                titleTag = "new-game-title",
            ) {
                Stepper(step)
            }
            NewGameStepBody(list, variants, chosen, step, draft, onDraft, room, portrait, seed, onStart, onRules, includeRandom)
        }
    }
}

@Composable
private fun NewGameStepBody(
    list: List<VariantDto>?,
    variants: VariantsLoad?,
    chosen: VariantDto?,
    step: NewGameStep,
    draft: NewGameDraft,
    onDraft: (NewGameDraft) -> Unit,
    room: Dp,
    portrait: Boolean,
    seed: Long?,
    onStart: (NewGameConfig) -> Unit,
    onRules: ((String) -> Unit)?,
    includeRandom: Boolean,
) {
    when {
        chosen == null -> MapStep(list, (variants as? VariantsLoad.Failed)?.message) { onDraft(NewGameDraft(variant = it)) }
        step == NewGameStep.Power -> PowerStep(chosen, room, portrait, onRules) { onDraft(draft.copy(power = it)) }
        else -> LevelStep(
            chosen,
            power = draft.power.orEmpty(),
            level = draft.level,
            levels = if (includeRandom) BOT_LEVELS + "random" else BOT_LEVELS,
            onLevel = { onDraft(draft.copy(level = it)) },
            onRules = onRules,
            onStart = {
                val power = draft.power ?: return@LevelStep
                onStart(if (seed != null) newGameConfig(power, draft.level, seed, chosen.id) else newGameConfig(power, draft.level, variant = chosen.id))
            },
        )
    }
}

/**
 * The New game sheet keeping its own picks, starting with [picked] (null: the map list): for
 * tests and previews. [onPick] hears every map pick; back on the Map step calls [onBack].
 */
@Composable
fun NewGameScreen(
    variants: VariantsLoad?,
    picked: String?,
    onPick: (String?) -> Unit,
    modifier: Modifier = Modifier,
    seed: Long? = null,
    onStart: (NewGameConfig) -> Unit,
    onBack: (() -> Unit)? = null,
    onRules: ((String) -> Unit)? = null,
    includeRandom: Boolean = false,
    allMaps: Boolean = true,
) {
    var draft by remember(picked) { mutableStateOf(NewGameDraft(variant = picked)) }
    NewGameScreen(
        variants,
        draft = draft,
        onDraft = { d ->
            if (d.variant != draft.variant) onPick(d.variant)
            draft = d
        },
        modifier = modifier,
        seed = seed,
        onStart = onStart,
        onBack = { draft.back()?.let { draft = it; if (it.variant == null) onPick(null) } ?: onBack?.invoke() },
        onRules = onRules,
        includeRandom = includeRandom,
        allMaps = allMaps,
    )
}

/** The three steps; connected on one horizontal row when room permits, otherwise wrapped with no connector bars. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Stepper(step: NewGameStep) {
    val labels = listOf(Res.string.new_game_step_map, Res.string.new_game_step_power, Res.string.new_game_step_level)
    val labelTexts = labels.map { stringResource(it) }
    val labelStyle = MaterialTheme.typography.titleSmall
    val dotLineHeight = MaterialTheme.typography.labelLarge.lineHeight
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val dot = maxOf(30.dp, with(density) { dotLineHeight.toDp() } + 6.dp)
    val dotGap = 6.dp
    val rowGap = 4.dp
    // No fillMaxWidth() here so SheetHeader measures the stepper's true width for single-row landscape layout.
    BoxWithConstraints {
        val useSingleRow = maxWidth >= 290.dp && density.fontScale <= 1.25f
        val connectorWidth: Dp? = if (useSingleRow) {
            remember(labelTexts, labelStyle, dot, maxWidth, density) {
                val dotsWidth = with(density) {
                    labelTexts.sumOf { text ->
                        measurer.measure(text, labelStyle, softWrap = false, maxLines = 1).size.width
                    }.toDp()
                } + (dot + dotGap) * labelTexts.size
                val remaining = maxWidth - dotsWidth - rowGap * 4 - 3.dp
                if (remaining >= 16.dp) (remaining / 2f).coerceAtMost(28.dp) else null
            }
        } else {
            null
        }
        if (connectorWidth != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(rowGap),
            ) {
                NewGameStep.entries.forEachIndexed { i, s ->
                    if (i > 0) Box(
                        Modifier
                            .width(connectorWidth)
                            .height(1.5.dp)
                            .background(if (s.ordinal <= step.ordinal) Palette.Gold.copy(alpha = 0.75f) else Palette.Line.copy(alpha = 0.45f), CircleShape),
                    )
                    StepDot(i + 1, labels[i], done = s.ordinal < step.ordinal, current = s == step)
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                NewGameStep.entries.forEachIndexed { i, s ->
                    StepDot(i + 1, labels[i], done = s.ordinal < step.ordinal, current = s == step)
                }
            }
        }
    }
}

@Composable
private fun StepDot(n: Int, label: StringResource, done: Boolean, current: Boolean) {
    val state = stringResource(if (done) Res.string.step_done else if (current) Res.string.step_current else Res.string.step_todo)
    Row(
        Modifier.semantics(mergeDescendants = true) { stateDescription = state }.testTag("step:$n"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // The circle grows with large text, so its digit is never clipped.
        val dot = maxOf(30.dp, with(LocalDensity.current) { MaterialTheme.typography.labelLarge.lineHeight.toDp() } + 6.dp)
        Box(
            Modifier
                .size(dot)
                .background(
                    when {
                        current -> Palette.Gold
                        done -> Palette.Gold.copy(alpha = 0.14f)
                        else -> Color.Transparent
                    },
                    CircleShape,
                )
                .border(
                    BorderStroke(
                        if (current) 1.5.dp else 1.dp,
                        when {
                            current -> Palette.Gold.copy(alpha = 0.9f)
                            done -> Palette.Gold.copy(alpha = 0.55f)
                            else -> Palette.Line.copy(alpha = 0.5f)
                        },
                    ),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (done) {
                AppIconView(AppIcon.Check, Palette.Gold, Modifier.size(16.dp))
            } else {
                Text("$n", style = MaterialTheme.typography.labelLarge, color = if (current) Palette.GoldInk else Palette.Text2)
            }
        }
        Text(
            stringResource(label),
            style = MaterialTheme.typography.titleSmall,
            color = if (current) Palette.Text else Palette.Text2,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun Subtitle(text: String, tag: String? = null, modifier: Modifier = Modifier) {
    WordWrapText(
        text,
        MaterialTheme.typography.bodyLarge,
        Palette.Text2,
        modifier.fillMaxWidth(),
        textModifier = if (tag != null) Modifier.testTag(tag) else Modifier,
    )
}

@Composable
private fun MapStep(list: List<VariantDto>?, failed: String?, onPick: (String) -> Unit) {
    when {
        failed != null -> Text(stringResource(Res.string.variants_failed, failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("variants-error"))
        list == null -> CircularProgressIndicator(Modifier.testTag("variants-loading"))
        else -> {
            Subtitle(stringResource(Res.string.choose_map_count, list.size), tag = "choose-map")
            // The rows scroll with the whole sheet (one vertical scroll); every row stays composed
            // (no lazy list), so all `variant:<id>` nodes exist.
            Column(Modifier.fillMaxWidth().testTag("map-cards"), verticalArrangement = Arrangement.spacedBy(MAP_ROW_GAP)) {
                list.forEach { v -> MapRow(v, onPick) }
            }
        }
    }
}

/** One map of the list: its picture on the left; name, powers, start year and power dots on the right. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MapRow(v: VariantDto, onPick: (String) -> Unit) {
    SheetTile(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button) { onPick(v.id) }
            .testTag("variant:${v.id}"),
    ) {
        Row(
            Modifier.padding(MAP_ROW_PAD),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // With large text the picture gets smaller, so the longest name keeps to two lines.
            val large = LocalDensity.current.fontScale > LARGE_TEXT_SCALE
            MapThumbnail(
                v.id,
                Modifier
                    .size(if (large) MAP_THUMB_WIDTH_LARGE else MAP_THUMB_WIDTH, if (large) MAP_THUMB_HEIGHT_LARGE else MAP_THUMB_HEIGHT)
                    .clip(RoundedCornerShape(12.dp))
                    .border(BorderStroke(1.dp, Palette.Gold.copy(alpha = 0.25f)), RoundedCornerShape(12.dp))
                    .testTag("variant-thumb:${v.id}"),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                MapName(variantName(v), "variant-name:${v.id}")
                // "7 powers · from 1901" wraps as whole parts with large text.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(Res.string.map_powers, v.nations.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Text2,
                        modifier = Modifier.testTag("variant-powers:${v.id}"),
                    )
                    Text("·", style = MaterialTheme.typography.bodyMedium, color = Palette.Text2)
                    Text(
                        stringResource(Res.string.map_from_year, v.startPhase.year),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Palette.Text2,
                        modifier = Modifier.testTag("variant-year:${v.id}"),
                    )
                }
                PowerDots(v, Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** A map's name in at most two lines: a name too long for two lines at large text gets a smaller font, not an ellipsis. */
@Composable
private fun MapName(name: String, tag: String) {
    val measurer = rememberTextMeasurer()
    val base = MaterialTheme.typography.titleMedium
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val style = remember(name, base, width) { twoLineStyle(measurer, name, wordFitStyle(measurer, name, base, width), width) }
        Text(name, style = style, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag(tag))
    }
}

/** [style], or a smaller one (in 5 % steps, down to 60 %) with which [text] takes at most two lines of [maxWidth]. */
private fun twoLineStyle(measurer: TextMeasurer, text: String, style: TextStyle, maxWidth: Int): TextStyle {
    if (maxWidth <= 0 || maxWidth == Constraints.Infinity) return style
    fun fits(s: TextStyle) = !measurer.measure(text, s, maxLines = 2, constraints = Constraints(maxWidth = maxWidth)).didOverflowHeight
    var k = 1f
    var fitted = style
    while (!fits(fitted) && k > 0.6f) {
        k -= 0.05f
        fitted = style.copy(
            fontSize = if (style.fontSize.isSp) style.fontSize * k else style.fontSize,
            lineHeight = if (style.lineHeight.isSp) style.lineHeight * k else style.lineHeight,
        )
    }
    return fitted
}

/** Picture of a map row, the row's inner padding and the gap between rows. */
private val MAP_THUMB_WIDTH = 132.dp
private val MAP_THUMB_HEIGHT = 76.dp
private val MAP_THUMB_WIDTH_LARGE = 84.dp
private val MAP_THUMB_HEIGHT_LARGE = 48.dp
private val MAP_ROW_PAD = 10.dp
private val MAP_ROW_GAP = 8.dp

/** A strip of dots in the map colours of [v]'s powers (`variant-dots:<id>`), in the core's power order. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerDots(v: VariantDto, modifier: Modifier = Modifier) {
    val colours by produceState<Map<String, Color>>(emptyMap(), v.id) {
        value = try {
            MapPowerColours.get(v.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyMap()
        }
    }
    FlowRow(
        modifier.testTag("variant-dots:${v.id}"),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        v.nations.forEach { nation ->
            val c = colours[nation] ?: Palette.Line
            Box(Modifier.size(12.dp).background(c, CircleShape).border(BorderStroke(1.dp, Palette.Ink), CircleShape))
        }
    }
}

/**
 * The picked map on the left of step 2: picture, name, the start of its rules and Rules. With
 * [height] set (normal text) the card keeps within it: the picture shrinks, then the rules
 * line goes, then the picture, so the step needs no scroll on a short screen.
 */
@Composable
private fun PickedMapCard(v: VariantDto, onRules: ((String) -> Unit)?, modifier: Modifier, width: Dp, height: Dp?) {
    val name = variantName(v)
    val lead = rulesLead(variantRules(v))
    val nameStyle = MaterialTheme.typography.titleMedium
    val leadStyle = MaterialTheme.typography.bodySmall
    val buttonStyle = MaterialTheme.typography.titleMedium
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val (showLead, thumb) = remember(name, lead, nameStyle, leadStyle, buttonStyle, width, height, onRules != null, density) {
        if (height == null) return@remember true to PICKED_THUMB
        with(density) {
            val textWidth = (width - PICKED_PAD_X * 2 - 2.dp).roundToPx()
            fun h(text: String, style: TextStyle, lines: Int) =
                measurer.measure(text, style, maxLines = lines, constraints = Constraints(maxWidth = textWidth)).size.height.toDp()
            val button = if (onRules != null) maxOf(52.dp, h("Ag", buttonStyle, 1) + 16.dp) + PICKED_GAP else 0.dp
            val short = PICKED_PAD_Y * 2 + h(name, nameStyle, Int.MAX_VALUE) + button + 2.dp
            val full = short + PICKED_GAP + h(lead, leadStyle, 3)
            when {
                full + PICKED_THUMB_MIN <= height -> true to minOf(PICKED_THUMB, height - full)
                short + PICKED_THUMB_MIN <= height -> false to minOf(PICKED_THUMB, height - short)
                else -> false to 0.dp
            }
        }
    }
    SheetTile(modifier.width(width)) {
        if (thumb > 0.dp) MapThumbnail(v.id, Modifier.fillMaxWidth().height(thumb))
        Column(Modifier.padding(horizontal = PICKED_PAD_X, vertical = PICKED_PAD_Y), verticalArrangement = Arrangement.spacedBy(PICKED_GAP)) {
            WordWrapText(name, nameStyle, Palette.Text, textModifier = Modifier.testTag("picked-map"))
            if (showLead) WordWrapText(lead, leadStyle, Palette.Text2, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (onRules != null) {
                GlassButton(stringResource(Res.string.rules), { onRules(v.id) }, Modifier.fillMaxWidth().testTag("btn:rules"), icon = AppIcon.Book)
            }
        }
    }
}

private val PICKED_THUMB = 96.dp
private val PICKED_THUMB_MIN = 40.dp
private val PICKED_PAD_X = 14.dp
private val PICKED_PAD_Y = 10.dp
private val PICKED_GAP = 6.dp

/** The first sentence of a rules text, for the map card. */
private fun rulesLead(rules: String): String {
    val end = rules.indexOfAny(charArrayOf('.', '\n'))
    return if (end in 1..200) rules.substring(0, end + 1).trim() else rules.take(160).trim()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerStep(v: VariantDto, room: Dp, portrait: Boolean, onRules: ((String) -> Unit)?, onPower: (String) -> Unit) {
    var selectedPower by remember(v.id) { mutableStateOf(v.nations.first()) }
    val model = (rememberMapLoad(v.id) as? MapLoad.Ready)?.model
    val large = LocalDensity.current.fontScale > LARGE_TEXT_SCALE
    val mapHeight = if (portrait) (room * 0.36f).coerceIn(140.dp, 260.dp) else (room - 105.dp).coerceIn(94.dp, 252.dp)
    val continueButton: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val label = stringResource(Res.string.continue_game)
            val style = wordFitStyle(rememberTextMeasurer(), label, MaterialTheme.typography.titleMedium,
                (constraints.maxWidth - with(LocalDensity.current) { 42.dp.roundToPx() }).coerceAtLeast(1))
            GoldButton(label, { onPower(selectedPower) },
                Modifier.fillMaxWidth().testTag("btn:power-continue"), textStyle = style)
        }
    }
    val powerChips: @Composable () -> Unit = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // As many chips a row (up to four) as fit the widest word of a power name or of
            // its centre count, so no chip breaks a word; the rows are as even as they can be.
            val measurer = rememberTextMeasurer()
            val nameStyle = MaterialTheme.typography.titleSmall
            val countStyle = MaterialTheme.typography.bodySmall
            val counts = v.nations.mapNotNull { model?.homeCentres?.get(it) }.distinct().map { stringResource(Res.string.power_centres, it) }
            val names = v.nations.map { powerName(it) }
            val density = LocalDensity.current
            val maxWidth = constraints.maxWidth
            val (perRow, nameFit, countFit) = remember(names, counts, nameStyle, countStyle, maxWidth, density) {
                val widest = maxOf(
                    names.maxOfOrNull { widestWord(measurer, it, nameStyle) } ?: 0f,
                    counts.maxOfOrNull { widestWord(measurer, it, countStyle) } ?: 0f,
                )
                val gap = with(density) { CHIP_SPACING.toPx() }
                val chip = widest + with(density) { (CHIP_PAD * 2 + CHIP_SHIELD + CHIP_GAP + 2.dp).toPx() }
                val most = ((maxWidth + gap) / (chip + gap)).toInt().coerceIn(1, 4)
                val rows = (names.size + most - 1) / most
                val perRow = if (rows == 0) most else (names.size + rows - 1) / rows
                // One column narrower than a word: the chip text shrinks to fit (FlowRow measures
                // its children's intrinsics, so the chips cannot fit their words themselves).
                val textRoom = ((maxWidth - gap * (perRow - 1)) / perRow - (chip - widest)).toInt()
                Triple(
                    perRow,
                    wordFitStyle(measurer, names.joinToString(" "), nameStyle, textRoom),
                    wordFitStyle(measurer, counts.joinToString(" "), countStyle, textRoom),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(CHIP_SPACING),
                verticalArrangement = Arrangement.spacedBy(CHIP_SPACING),
                maxItemsInEachRow = perRow,
            ) {
                v.nations.forEach { nation ->
                    PowerChip(nation, model?.powerColors?.get(nation), model?.homeCentres?.get(nation), nameFit, countFit, Modifier.weight(1f), selectedPower == nation) { selectedPower = nation }
                }
                // Keeps the chips of a short last row at their share of the width.
                repeat((perRow - v.nations.size % perRow) % perRow) { Box(Modifier.weight(1f)) }
            }
        }
    }
    if (portrait) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PowerPreview(v, selectedPower, mapHeight, fixedHeight = true)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Subtitle(stringResource(Res.string.choose_power_of, variantName(v)), "choose-power", Modifier.weight(1f))
                if (onRules != null) GlassButton(stringResource(Res.string.rules), { onRules(v.id) }, Modifier.testTag("btn:rules"), icon = AppIcon.Book)
            }
            powerChips()
            continueButton()
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.fillMaxWidth(if (large) .39f else .34f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PowerPreview(v, selectedPower, mapHeight)
                continueButton()
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Subtitle(stringResource(Res.string.choose_power_of, variantName(v)), "choose-power", Modifier.weight(1f))
                    if (onRules != null) GlassButton(stringResource(Res.string.rules), { onRules(v.id) }, Modifier.testTag("btn:rules"), icon = AppIcon.Book)
                }
                powerChips()
            }
        }
    }
}

private val CHIP_PAD = 10.dp
private val CHIP_SHIELD = 22.dp
private val CHIP_GAP = 8.dp
private val CHIP_SPACING = 8.dp

@Composable
private fun PowerChip(nation: String, color: Color?, centres: Int?, nameStyle: TextStyle, countStyle: TextStyle, modifier: Modifier, active: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (active) Palette.Gold.copy(alpha = 0.18f) else Palette.Text.copy(alpha = 0.05f), shape)
            .semantics { selected = active }
            .border(if (active) BorderStroke(1.5.dp, Palette.Gold) else BorderStroke(1.dp, Palette.Line.copy(alpha = 0.35f)), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("power:$nation")
            .padding(horizontal = CHIP_PAD, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(CHIP_GAP),
    ) {
        Shield(color ?: Palette.Line, Modifier.size(CHIP_SHIELD))
        Column {
            Text(powerName(nation), style = nameStyle, color = Palette.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (centres != null) {
                Text(stringResource(Res.string.power_centres, centres), style = countStyle, color = Palette.Text2)
            }
        }
    }
}

/** A power's shield in its map colour with a light rim. */
@Composable
fun Shield(color: Color, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        AppIconView(AppIcon.Shield, Palette.Text2, Modifier.matchParentSize())
        AppIconView(AppIcon.Shield, color, Modifier.matchParentSize().padding(2.dp))
    }
}

@Composable
private fun LevelStep(
    v: VariantDto,
    power: String,
    level: String,
    levels: List<String>,
    onLevel: (String) -> Unit,
    onRules: ((String) -> Unit)?,
    onStart: () -> Unit,
) {
    val all = Res.allStringResources
    @Composable
    fun res(key: String, fallback: String) = all[key]?.let { stringResource(it) } ?: fallback
    val largeText = LocalDensity.current.fontScale > LARGE_TEXT_SCALE
    val difficulty: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Subtitle(stringResource(Res.string.choose_level))
            GlassSegmented(
                levels.map { Segment(it, res("level_$it", it), all["level_${it}_hint"]?.let { k -> stringResource(k) }, "level:$it") },
                level,
                onLevel,
                Modifier.fillMaxWidth().testTag("levels"),
            )
            WordWrapText(res("level_${level}_about", ""), MaterialTheme.typography.bodyLarge, Palette.Text, Modifier.fillMaxWidth(), textModifier = Modifier.testTag("level-about"))
        }
    }
    val summary: @Composable (Modifier) -> Unit = { modifier ->
        SheetTile(modifier.testTag("new-game-summary")) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SummaryRow(stringResource(Res.string.new_game_step_map), variantName(v), "summary-map")
                SummaryRow(stringResource(Res.string.new_game_step_power), powerName(power), "summary-power")
                SummaryRow(stringResource(Res.string.new_game_step_level), res("level_$level", level), "summary-level")
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val start = stringResource(Res.string.new_game_start)
                    // Room for the label: the button's side paddings, the icon and its gap taken off.
                    val room = constraints.maxWidth - with(LocalDensity.current) { (20.dp * 2 + 20.dp + 10.dp).roundToPx() }
                    val style = wordFitStyle(rememberTextMeasurer(), start, MaterialTheme.typography.titleMedium, room)
                    GoldButton(start, onStart, Modifier.fillMaxWidth().testTag("btn:start"), icon = AppIcon.Play, textStyle = style)
                }
                if (onRules != null) {
                    GlassButton(stringResource(Res.string.rules), { onRules(v.id) }, Modifier.fillMaxWidth().testTag("btn:rules"), icon = AppIcon.Book)
                }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Make room for the difficulty controls before reserving the summary's width.
        if (maxWidth < 560.dp) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                difficulty(Modifier.fillMaxWidth())
                summary(Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                difficulty(Modifier.weight(1f))
                summary(if (largeText) Modifier.weight(1f) else Modifier.width(280.dp))
            }
        }
    }
}

/** A label and its value on one row, or the value under the label when both do not fit. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SummaryRow(label: String, value: String, tag: String) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        WordWrapText(label, MaterialTheme.typography.bodyMedium, Palette.Text2, Modifier.padding(end = 12.dp).align(Alignment.CenterVertically))
        WordWrapText(value, MaterialTheme.typography.titleSmall, Palette.Text, Modifier.align(Alignment.CenterVertically), textModifier = Modifier.testTag(tag))
    }
}
