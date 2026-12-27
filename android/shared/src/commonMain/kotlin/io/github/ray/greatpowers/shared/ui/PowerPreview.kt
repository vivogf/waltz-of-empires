package io.github.ray.greatpowers.shared.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.ray.greatpowers.shared.map.MapModel
import io.github.ray.greatpowers.shared.map.rememberMapLabels
import io.github.ray.greatpowers.shared.model.VariantDto
import io.github.ray.greatpowers.shared.resources.Res
import io.github.ray.greatpowers.shared.resources.preview_all
import io.github.ray.greatpowers.shared.resources.preview_focus
import org.jetbrains.compose.resources.stringResource

/** No game is created here. Older engines supply only the home list in the map art. */
internal fun startingProvinces(variant: VariantDto, nation: String, model: MapModel): List<String> {
    val owned = if (variant.startControl.isEmpty()) model.json.powers[nation]?.home.orEmpty()
        else variant.startControl.filterValues { it == nation }.keys
    return owned.filter { it in model.provincePaths }.sortedWith(
        compareByDescending<String> { it in model.scAnchors() }.thenBy { it },
    )
}

@Composable
fun PowerPreview(
    variant: VariantDto,
    power: String,
    height: Dp,
    modifier: Modifier = Modifier,
    fixedHeight: Boolean = false,
) {
    key(variant.id) {
        val model = (rememberMapLoad(variant.id) as? MapLoad.Ready)?.model
        if (model == null) {
            MapThumbnail(variant.id, modifier.fillMaxWidth().height(height))
        } else PreviewMap(variant, power, height, modifier, model, fixedHeight)
    }
}

@Composable
private fun PreviewMap(
    variant: VariantDto,
    power: String,
    height: Dp,
    modifier: Modifier,
    model: MapModel,
    fixedHeight: Boolean,
) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
        value = MapThumbnails.get(variant.id)
    }
    val labels = rememberMapLabels(model).provinces
    val owned = remember(variant, power, model) { startingProvinces(variant, power, model) }
    val names = owned.joinToString(" · ") { labels[it] ?: it }
    val color = model.powerColors[power] ?: Palette.Gold
    var full by remember(power) { mutableStateOf(false) }
    val bounds = remember(model, owned) {
        val paths = owned.mapNotNull { model.provincePaths[it]?.getBounds() }
        if (paths.isEmpty()) null else Rect(paths.minOf { it.left }, paths.minOf { it.top },
            paths.maxOf { it.right }, paths.maxOf { it.bottom })
    }
    val label = powerName(power)
    val frame = if (fixedHeight) modifier.height(height) else modifier
    Column(frame.testTag("preview:$power")) {
        val mapHeight = if (fixedHeight) Modifier.weight(1f) else Modifier.height(height)
        Box(Modifier.fillMaxWidth().then(mapHeight).clip(RoundedCornerShape(12.dp))
            .background(Palette.Paper.copy(alpha = .16f))
            .clickable(role = Role.Button) { full = !full }
            .semantics { contentDescription = "$label · $names" }.testTag("preview-map")) {
            Canvas(Modifier.matchParentSize()) {
                val w = model.width.toFloat()
                val h = model.height.toFloat()
                val fit = minOf(size.width / w, size.height / h)
                val focus = bounds?.takeUnless { full }
                val zoom = if (focus == null) fit else maxOf(fit, minOf(
                    size.width / maxOf(w * .26f, focus.width * 1.38f),
                    size.height / maxOf(h * .26f, focus.height * 1.38f),
                ))
                fun origin(at: Float, span: Float, extent: Float) =
                    if (span * zoom <= extent) (extent - span * zoom) / 2f
                    else (extent / 2f - at * zoom).coerceIn(extent - span * zoom, 0f)
                val x = origin(focus?.center?.x ?: w/2, w, size.width)
                val y = origin(focus?.center?.y ?: h/2, h, size.height)
                withTransform({ translate(x,y); scale(zoom, zoom, Offset.Zero) }) {
                    image?.let { drawImage(it, dstSize = IntSize(model.width, model.height)) }
                    val pixel = 1.dp.toPx() / zoom
                    for ((id,path) in model.provincePaths) {
                        if (id !in owned) drawPath(path, Color.Black.copy(alpha = .34f), style = Stroke(.55f * pixel))
                    }
                    for (id in owned) {
                        val path = model.provincePaths.getValue(id)
                        drawPath(path, color.copy(alpha = .85f))
                        drawPath(path, Color.Black.copy(alpha = .85f), style = Stroke(2.4f * pixel))
                        drawPath(path, Color.White, style = Stroke(1f * pixel))
                    }
                    for (id in owned) model.scAnchors()[id]?.let { point ->
                        drawCircle(Color.Black, 3.4f * pixel, point)
                        drawCircle(Palette.Gold, 2.3f * pixel, point)
                    }
                }
            }
            Text(stringResource(if (full) Res.string.preview_focus else Res.string.preview_all),
                Modifier.align(Alignment.BottomEnd).background(Color.Black.copy(alpha = .76f), RoundedCornerShape(7.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                style = MaterialTheme.typography.labelSmall, color = Palette.Text)
        }
        if (names.isNotBlank()) {
            // Keep the map visible while allowing larger captions to scroll within the frame.
            val caption = if (fixedHeight) {
                Modifier.heightIn(max = (height - 96.dp).coerceAtLeast(0.dp))
                    .verticalScroll(rememberScrollState())
            } else Modifier
            Text(
                names, caption.padding(top = 4.dp).testTag("preview-provinces"),
                style = MaterialTheme.typography.bodySmall, color = Palette.Text2,
                maxLines = if (full) Int.MAX_VALUE else 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}
