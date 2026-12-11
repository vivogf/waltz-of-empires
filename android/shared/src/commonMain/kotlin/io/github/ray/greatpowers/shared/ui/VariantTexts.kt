package io.github.ray.greatpowers.shared.ui

import androidx.compose.runtime.Composable
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.ui_lang
import org.jetbrains.compose.resources.stringResource

/** True when the UI language is Russian (the `ui_lang` resource of the current locale). */
@Composable
fun uiIsRussian(): Boolean = stringResource(Res.string.ui_lang) == "ru"

/** The map name of [v] in the UI language (`Variants().name` / `nameRu`). */
@Composable
fun variantName(v: VariantDto): String = if (uiIsRussian() && v.nameRu.isNotEmpty()) v.nameRu else v.name

/** The rules text of [v] in the UI language (`Variants().rules` / `rulesRu`). */
@Composable
fun variantRules(v: VariantDto): String = if (uiIsRussian() && v.rulesRu.isNotEmpty()) v.rulesRu else v.rules

/** Map names by variant id in the UI language. */
@Composable
fun variantNames(variants: List<VariantDto>): Map<String, String> = variants.associate { it.id to variantName(it) }

/** A map whose graph the converter generated from vDiplomacy data (AGPL-3.0), not a godip variant. */
fun VariantDto.derivedFromVdiplomacy(): Boolean = "Map data: vDiplomacy" in attribution
