package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.ebgaramond_regular
import io.github.ray.greatpowers.shared.resources.ebgaramond_semibold
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.stringResource

/**
 * Map label texts in the current UI language. [provinces] holds the full names (order panel, target
 * list, selection, accessibility); [shortProvinces] the localized short names, drawn for flagged
 * labels and first among the shorter forms of the others ([shorterProvince]).
 */
@Immutable
data class MapLabelTexts(
    val provinces: Map<String, String>,
    val powers: Map<String, String>,
    val shortProvinces: Map<String, String> = emptyMap(),
) {
    /** The text the map draws for province [p] ([drawnProvinceLabel]). */
    fun drawnProvince(p: MapProvinceJson): String = drawnProvinceLabel(p, provinces[p.id] ?: p.id, shortProvinces)

    /** The shorter forms of [drawnProvince] for a province too small for it ([shorterProvinceNames]). */
    fun shorterProvince(p: MapProvinceJson): List<String> = shorterProvinceNames(drawnProvince(p), shortProvinces[p.id])
}

/** Resource key of a province's short map label (`prov_short_civilwar_nje`). */
fun provinceShortKey(mapId: String, id: String) = "prov_short_${mapId}_$id"

/**
 * The text the map draws for province [p]: [fullName], or for a label flagged `short` in map.json
 * (architecture §5.2) its short name from [shortNames], else the base province id in capitals.
 */
fun drawnProvinceLabel(p: MapProvinceJson, fullName: String, shortNames: Map<String, String>): String =
    if (!p.label.short) fullName else shortNames[p.id] ?: p.id.substringBefore('/').uppercase()

/**
 * Shorter forms of the drawn name [name] of a province too small for it, longest first, each
 * shorter than the one before; empty when none is shorter than [name]. The layout draws the first
 * that fits ([ProvinceLabelLayout.place]); the full name stays in the panels and the selection.
 *
 * - [short]: the province's short name from the string resources, if any (`prov_short_<map>_<id>`).
 * - the compass and common map words cut to their usual abbreviation: "West Germany" → "W. Germany".
 * - then every word longer than 4 letters cut to its first 3 and a full stop, as the classic
 *   Diplomacy abbreviations: "Albania" → "Alb.", "East Mediterranean" → "E. Med.". In any script.
 */
fun shorterProvinceNames(name: String, short: String?): List<String> {
    val words = abbreviateWords(name)
    val cut = cutWords(words)
    return listOfNotNull(short, words, cut).distinct().filter { it.length < name.length && it.isNotBlank() }.sortedByDescending { it.length }
        .fold(emptyList()) { kept, s -> if (kept.isEmpty() || s.length < kept.last().length) kept + s else kept }
}

/** The usual abbreviations of compass and common map words ([shorterProvinceNames]). */
private val WORD_ABBREVIATIONS = mapOf(
    "North" to "N.", "South" to "S.", "East" to "E.", "West" to "W.",
    "Northern" to "N.", "Southern" to "S.", "Eastern" to "E.", "Western" to "W.",
    "Central" to "C.", "Upper" to "U.", "Lower" to "L.",
    "Gulf" to "G.", "Ocean" to "Oc.", "Saint" to "St.", "Mount" to "Mt.", "Island" to "I.", "Islands" to "Is.",
)

private val WORD = Regex("[\\p{L}]+")

private fun abbreviateWords(name: String): String = WORD.replace(name) { WORD_ABBREVIATIONS[it.value] ?: it.value }

/** Every word of [name] longer than 4 letters cut to its first 3 and a full stop; no double stops. */
private fun cutWords(name: String): String =
    WORD.replace(name) { if (it.value.length > 4) it.value.take(3) + "." else it.value }.replace("..", ".")

/** Resource key of a province name (`prov_lon`). */
fun provinceNameKey(id: String) = "prov_$id"

/** Resource key of a power name (`power_england`, `power_soviet_russia`). */
fun powerNameKey(nation: String) = "power_" + nation.lowercase().replace(Regex("[^a-z0-9]"), "_")

/**
 * Maps whose province ids name the places the `prov_<id>` string resources name: classical, and
 * the tutorial map `pure`, whose seven capitals carry the classical ids and names.
 */
val PROVINCE_NAMES_MAPS = setOf("classical", "pure")

/**
 * Province and power names. Province names of [PROVINCE_NAMES_MAPS] come from string resources
 * (en + ru); other maps use the names in their map.json, because the same id can name another
 * place there (no Russian names exist for them yet).
 */
@Composable
fun rememberMapLabels(model: MapModel): MapLabelTexts {
    val all = Res.allStringResources
    val translated = model.mapId in PROVINCE_NAMES_MAPS
    val provinces = model.json.provinces.associate { p ->
        p.id to ((if (translated) all[provinceNameKey(p.id)] else null)?.let { stringResource(it) } ?: p.name)
    }
    val powers = model.json.powers.keys.associateWith { nation ->
        all[powerNameKey(nation)]?.let { stringResource(it) } ?: nation
    }
    // Every province's short name, if the resources have one: a flagged label draws it, any other name
    // takes it first when its province is too small for the full name ([shorterProvinceNames]).
    val short = model.json.provinces.mapNotNull { p ->
        all[provinceShortKey(model.mapId, p.id)]?.let { p.id to stringResource(it) }
    }.toMap()
    return MapLabelTexts(provinces, powers, short)
}

/** EB Garamond (SIL OFL 1.1): serif with Latin and Cyrillic, used for all map labels. */
@Composable
fun mapFontFamily(): FontFamily = FontFamily(
    Font(Res.font.ebgaramond_regular, FontWeight.Normal),
    Font(Res.font.ebgaramond_semibold, FontWeight.SemiBold),
)
