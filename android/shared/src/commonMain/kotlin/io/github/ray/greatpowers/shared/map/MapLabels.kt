package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.board_names_en
import io.github.ray.greatpowers.shared.resources.board_names_ru
import io.github.ray.greatpowers.shared.resources.ebgaramond_regular
import io.github.ray.greatpowers.shared.resources.ebgaramond_semibold
import io.github.ray.greatpowers.shared.ui.LocalMapLabelLanguage
import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.StringArrayResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource

/**
 * Map label texts. [provinces] holds the full names (order panel, target
 * list, selection, accessibility); [shortProvinces] the localized short names, drawn for flagged
 * labels and first among the shorter forms of the others ([shorterProvince]).
 */
@Immutable
data class MapLabelTexts(
    val provinces: Map<String, String>,
    val powers: Map<String, String>,
    val shortProvinces: Map<String, String> = emptyMap(),
    private val fixedBoardNames: Map<String, String> = emptyMap(),
) {
    /** The text the map draws for province [p] ([drawnProvinceLabel]). */
    fun drawnProvince(p: MapProvinceJson): String =
        fixedBoardNames[p.id] ?: drawnProvinceLabel(p, provinces[p.id] ?: p.id, shortProvinces)

    /** The shorter forms of [drawnProvince] for a province too small for it ([shorterProvinceNames]). */
    fun shorterProvince(p: MapProvinceJson): List<String> =
        if (p.id in fixedBoardNames) emptyList() else shorterProvinceNames(drawnProvince(p), shortProvinces[p.id])
}

// Spellings on the large vDiplomacy Sengoku board (variant 27) that differ from the manifest.
private val SENGOKU8_PRINTED_NAMES = mapOf(
    "set" to "Set",
    "toj" to "Tojama Bay",
    "tus" to "Tushima Strait",
    "yas" to "Yamash",
)

/** Always draw Japan's original printed names. */
internal fun MapLabelTexts.forDrawing(mapId: String, mapProvinces: List<MapProvinceJson>): MapLabelTexts =
    if (mapId == "sengoku8") copy(
        fixedBoardNames = mapProvinces.associate { it.id to (SENGOKU8_PRINTED_NAMES[it.id] ?: it.name) },
    ) else this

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
 * - a local abbreviation when the resources give none ([RUSSIAN_NAME_FALLBACKS]).
 */
fun shorterProvinceNames(name: String, short: String?): List<String> {
    val words = abbreviateWords(name)
    val cut = cutWords(words)
    val compact = short ?: RUSSIAN_NAME_FALLBACKS[name]
    return listOfNotNull(compact, words, cut).distinct().filter { it.length < name.length && it.isNotBlank() }.sortedByDescending { it.length }
        .fold(emptyList()) { kept, s -> if (kept.isEmpty() || s.length < kept.last().length) kept + s else kept }
}

/** The usual abbreviations of compass and common map words ([shorterProvinceNames]). */
private val WORD_ABBREVIATIONS = mapOf(
    "North" to "N.", "South" to "S.", "East" to "E.", "West" to "W.",
    "Northern" to "N.", "Southern" to "S.", "Eastern" to "E.", "Western" to "W.",
    "Central" to "C.", "Upper" to "U.", "Lower" to "L.",
    "Gulf" to "G.", "Ocean" to "Oc.", "Saint" to "St.", "Mount" to "Mt.", "Island" to "I.", "Islands" to "Is.",
)

// Dropping the generic word would make lakes Ontario and Michigan indistinguishable
// from the provinces of the same names. Only use unambiguous short forms.
private val RUSSIAN_NAME_FALLBACKS = mapOf(
    "Озеро Эри" to "Эри", "Озеро Гурон" to "Гурон", "Залив Фонсека" to "Фонсека",
    "Залив Святого Лаврентия" to "Св. Лавр.", "Лос-Анджелес" to "ЛА",
)

private val WORD = Regex("[\\p{L}]+")

private fun abbreviateWords(name: String): String = WORD.replace(name) { WORD_ABBREVIATIONS[it.value] ?: it.value }

/** Every word of [name] longer than 4 letters cut to its first 3 and a full stop; no double stops. */
private fun cutWords(name: String): String =
    WORD.replace(name) { if (it.value.length > 4) it.value.take(3) + "." else it.value }.replace("..", ".")

/** Resource key of a province name (`prov_lon`). */
fun provinceNameKey(id: String) = "prov_$id"

/**
 * Maps whose province ids name the places the `prov_<id>` string resources name: classical, and
 * the tutorial map `pure`, whose seven capitals carry the classical ids and names.
 */
val PROVINCE_NAMES_MAPS = setOf("classical", "pure")

/**
 * Resource key of a province name on [mapId]: the classical `prov_<id>` on
 * [PROVINCE_NAMES_MAPS], else `region_<mapId>_<id>`, because the same id can name another place
 * on another board. [mapId] is the actual map, not the variant code.
 */
fun provinceNameKey(mapId: String, id: String) =
    if (mapId in PROVINCE_NAMES_MAPS) provinceNameKey(id) else "region_${mapId}_$id"

/** Resource key of a power name (`power_england`, `power_soviet_russia`). */
fun powerNameKey(nation: String) = "power_" + nation.lowercase().replace(Regex("[^a-z0-9]"), "_")

/**
 * Province and power names from string resources (en + ru, with the English resource as the
 * fallback in ru); a province whose board has no such resource keeps its map.json name.
 */
@Composable
fun rememberMapLabels(model: MapModel): MapLabelTexts {
    val all = Res.allStringResources
    val provinces = model.json.provinces.associate { p ->
        p.id to (all[provinceNameKey(model.mapId, p.id)]?.let { stringResource(it) } ?: p.name)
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

/** Names painted on the board. The UI and accessibility use [rememberMapLabels]. */
@Composable
internal fun rememberBoardLabels(model: MapModel, uiLabels: MapLabelTexts): MapLabelTexts {
    if (model.mapId == "sengoku8") {
        return remember(model) { MapLabelTexts(emptyMap(), emptyMap()) }
    }
    val language = LocalMapLabelLanguage.current
    if (language == MapLabelLanguage.Auto) {
        return remember(uiLabels) { uiLabels.copy(powers = emptyMap()) }
    }

    val english = boardNameStrings(Res.array.board_names_en)
    val russian = if (language == MapLabelLanguage.Russian) boardNameStrings(Res.array.board_names_ru) else emptyMap()
    return remember(model, english, russian, language) {
        val provinces = model.json.provinces.associate { p ->
            val key = provinceNameKey(model.mapId, p.id)
            p.id to (russian[key] ?: english[key] ?: p.name)
        }
        val short = model.json.provinces.mapNotNull { p ->
            val key = provinceShortKey(model.mapId, p.id)
            (russian[key] ?: english[key])?.let { p.id to it }
        }.toMap()
        MapLabelTexts(provinces, emptyMap(), short)
    }
}

@Composable
private fun boardNameStrings(resource: StringArrayResource): Map<String, String> {
    val entries = stringArrayResource(resource)
    return remember(entries) { entries.chunked(2).associate { (key, value) -> key to value } }
}

/** EB Garamond (SIL OFL 1.1): serif with Latin and Cyrillic, used for all map labels. */
@Composable
fun mapFontFamily(): FontFamily = FontFamily(
    Font(Res.font.ebgaramond_regular, FontWeight.Normal),
    Font(Res.font.ebgaramond_semibold, FontWeight.SemiBold),
)
