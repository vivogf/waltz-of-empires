package io.github.ray.greatpowers.shared.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.powerNameKey
import io.github.ray.greatpowers.shared.map.rememberMapLabels
import io.github.ray.greatpowers.shared.map.provinceNameKey
import io.github.ray.greatpowers.shared.orders.Chips
import io.github.ray.greatpowers.shared.orders.MOVE_VIA_CONVOY
import io.github.ray.greatpowers.shared.orders.baseOf
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.allStringResources
import io.github.ray.greatpowers.shared.resources.node_coast
import io.github.ray.greatpowers.shared.resources.row_build
import io.github.ray.greatpowers.shared.resources.row_convoy
import io.github.ray.greatpowers.shared.resources.row_disband
import io.github.ray.greatpowers.shared.resources.row_hold
import io.github.ray.greatpowers.shared.resources.row_move
import io.github.ray.greatpowers.shared.resources.row_move_convoy
import io.github.ray.greatpowers.shared.resources.row_other
import io.github.ray.greatpowers.shared.resources.row_retreat
import io.github.ray.greatpowers.shared.resources.row_support_hold
import io.github.ray.greatpowers.shared.resources.row_support_move
import org.jetbrains.compose.resources.stringResource

/** A string resource by key, or [fallback] when the key does not exist. */
@Composable
private fun stringOr(key: String, fallback: String): String =
    Res.allStringResources[key]?.let { stringResource(it) } ?: fallback

/**
 * Full province names of the map in play by province id ([rememberMapLabels]). Null outside a
 * game; the names then come from the classical string resources.
 */
val LocalProvinceNames = staticCompositionLocalOf<Map<String, String>?> { null }

/**
 * Gives [content] the province names of [model] for the order texts. The same id can name
 * another place on another map (`dor` is Dorset on wwii), so the classical resources must not
 * name provinces of other maps. Without a model (still loading) [content] keeps the names it has;
 * the provider stays in place either way, so [content] keeps its state when the map arrives.
 */
@Composable
fun ProvideProvinceNames(model: MapModel?, content: @Composable () -> Unit) {
    val names = if (model != null) rememberMapLabels(model).provinces else LocalProvinceNames.current
    CompositionLocalProvider(LocalProvinceNames provides names, content = content)
}

/** Full name of province [base] on the map in play. */
@Composable
private fun provinceName(base: String): String =
    LocalProvinceNames.current?.let { it[base] ?: base } ?: stringOr(provinceNameKey(base), base)

/** Display name of a graph node: "Spain (north coast)" for `spa/nc`, the province name otherwise. */
@Composable
fun nodeName(node: String): String {
    val base = baseOf(node)
    val name = provinceName(base)
    if (base == node) return name
    val coast = node.substringAfter('/')
    return stringResource(Res.string.node_coast, name, stringOr("coast_$coast", coast))
}

/** Compact name for the target buttons: "Spain (north)" for `spa/nc`. */
@Composable
fun shortNodeName(node: String): String {
    val base = baseOf(node)
    val name = provinceName(base)
    if (base == node) return name
    val coast = node.substringAfter('/')
    return stringResource(Res.string.node_coast, name, stringOr("coastshort_$coast", coast))
}

@Composable
fun powerName(nation: String): String = stringOr(powerNameKey(nation), nation)

/** Label of an order-type chip. */
@Composable
fun chipLabel(chip: String): String = stringOr("order_${chip.lowercase()}", chip)

/** Label of a non-node choice token (unit types of a build). */
@Composable
fun choiceLabel(token: String): String = stringOr("choice_${token.lowercase()}", token)

/**
 * One line describing an order, e.g. "London: Move to North Sea". With [convoyOnly] (the army
 * reaches the destination of its plain Move only by convoy, [io.github.ray.greatpowers.shared.orders.ConvoyOnly])
 * a Move reads like a MoveViaConvoy: "Yorkshire: Move to Norway via convoy".
 */
@Composable
fun orderText(order: List<String>, phaseType: String, convoyOnly: Boolean = false): String {
    val src = nodeName(order[0])
    val type = order.getOrNull(1)
    return when {
        type == "Hold" && order.size == 2 -> stringResource(Res.string.row_hold, src)
        type == "Move" && order.size == 3 && phaseType == "Retreat" -> stringResource(Res.string.row_retreat, src, nodeName(order[2]))
        type == "Move" && order.size == 3 && !convoyOnly -> stringResource(Res.string.row_move, src, nodeName(order[2]))
        (type == MOVE_VIA_CONVOY || type == "Move") && order.size == 3 -> stringResource(Res.string.row_move_convoy, src, nodeName(order[2]))
        type == "Support" && order.size == 4 && order[2] == order[3] -> stringResource(Res.string.row_support_hold, src, nodeName(order[2]))
        type == "Support" && order.size == 4 -> stringResource(Res.string.row_support_move, src, nodeName(order[2]), nodeName(order[3]))
        type == "Convoy" && order.size == 4 -> stringResource(Res.string.row_convoy, src, nodeName(order[2]), nodeName(order[3]))
        type == Chips.BUILD && order.size == 3 -> stringResource(Res.string.row_build, src, choiceLabel(order[2]))
        type == Chips.DISBAND && order.size == 2 -> stringResource(Res.string.row_disband, src)
        else -> stringResource(Res.string.row_other, src, order.drop(1).joinToString(" "))
    }
}

