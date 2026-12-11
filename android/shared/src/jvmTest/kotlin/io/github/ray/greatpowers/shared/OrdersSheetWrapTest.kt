package io.github.ray.greatpowers.shared

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import io.github.ray.greatpowers.shared.map.ShippedMap
import io.github.ray.greatpowers.shared.orders.Draft
import io.github.ray.greatpowers.shared.orders.OrderEntry
import io.github.ray.greatpowers.shared.orders.OrdersUiState
import io.github.ray.greatpowers.shared.testing.Scenarios
import io.github.ray.greatpowers.shared.testing.TestScreen
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GameScreen
import io.github.ray.greatpowers.shared.ui.GameUiState
import io.github.ray.greatpowers.shared.ui.HudText
import io.github.ray.greatpowers.shared.ui.OrderPanelActions
import io.github.ray.greatpowers.shared.ui.OrdersSheet
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Every row of the orders sheet shows its whole text (owner item 6): a long order, a unit
 * without an order and the missing builds wrap between words instead of ending in an ellipsis,
 * at system font scale 1.0, 1.3 and 2.0 on the small landscape phone, English and Russian.
 * A row's text box must be as tall as its full text needs at the box's width.
 */
@OptIn(ExperimentalTestApi::class)
class OrdersSheetWrapTest {
    // Long names and coasts: convoy, support-move and coast rows are the widest order texts.
    private val longOrders = linkedMapOf(
        "mao" to listOf("mao", "Support", "nao", "spa/nc"),
        "nao" to listOf("nao", "Convoy", "lvp", "spa"),
        "lvp" to listOf("lvp", "MoveViaConvoy", "spa"),
        "nwg" to listOf("nwg", "Move", "stp/nc"),
    )

    private fun ComposeUiTest.showSheet(state: OrdersUiState): () -> TextMeasurer {
        var measurer: TextMeasurer? = null
        setContent {
            measurer = rememberTextMeasurer()
            MaterialTheme {
                Surface {
                    GameScreen(GameUiState.Ready("g1", ShippedMap.start), Modifier.fillMaxSize(), sidePanel = {
                        OrdersSheet(state, OrderPanelActions(), onClose = {})
                    })
                }
            }
        }
        waitUntilAtLeastOneExists(hasTestTag("sheet:orders"), 10_000)
        waitForIdle()
        return { measurer!! }
    }

    private fun ComposeUiTest.rowTags(prefix: String): List<String> =
        onAllNodes(SemanticsMatcher("tag starts with $prefix") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(prefix) == true }, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.TestTag] }

    /** The child node of [row] that draws its text (the widest child, as the delete button is a square). */
    private fun textChild(row: SemanticsNode): SemanticsNode =
        row.children.filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("order-delete:") != true }.maxBy { it.size.width }

    /**
     * Row [tag]'s text box holds its full text: as tall as the text measured in [style] at the
     * box's width without a line limit. With [self] the tagged node is the text itself.
     */
    private fun ComposeUiTest.assertRowWhole(
        tag: String,
        measurer: TextMeasurer,
        failures: MutableList<String>,
        log: StringBuilder,
        style: TextStyle = HudText.body,
        self: Boolean = false,
    ) {
        runCatching { onNodeWithTag(tag, useUnmergedTree = true).performScrollTo() }
        waitForIdle()
        val row = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val text = row.config[SemanticsProperties.Text].first().text
        val box = if (self) row else textChild(row)
        val full = measurer.measure(text, style, constraints = Constraints(maxWidth = box.size.width))
        log.append("$tag '$text' box=${box.size} need=${full.size} lines=${full.lineCount}\n")
        if (box.size.height < full.size.height - 1) failures += "$tag '$text': box ${box.size.height} px tall, the full text needs ${full.size.height} px (${full.lineCount} lines)"
    }

    private fun rowsAreWhole(locale: String, font: Float) = runAt(TestScreen.SMALL, locale, fontScale = font) {
        val failures = mutableListOf<String>()
        val log = StringBuilder("SMALL $locale font $font\n")
        // Movement: four long orders, and the F-START units without an order.
        val measurer = showSheet(OrdersUiState(entry = OrderEntry(Scenarios.tree("f-start")), orders = LinkedHashMap(longOrders)))
        for (tag in rowTags("order-row:") + rowTags("order-missing:")) assertRowWhole(tag, measurer(), failures, log)
        println(log)
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    private fun buildsRowIsWhole(locale: String, font: Float) = runAt(TestScreen.SMALL, locale, fontScale = font) {
        val failures = mutableListOf<String>()
        val log = StringBuilder("SMALL $locale font $font builds\n")
        val measurer = showSheet(OrdersUiState(entry = OrderEntry(Scenarios.tree("f-build"))))
        val tags = rowTags("order-missing:")
        assertTrue("order-missing:builds" in tags, "no missing-builds row: $tags")
        for (tag in tags) assertRowWhole(tag, measurer(), failures, log)
        println(log)
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    /** A long Submit error under a row, and the target buttons of a pick with coasts (F-COAST mid Move). */
    private fun errorsAndTargetsAreWhole(locale: String, font: Float) = runAt(TestScreen.SMALL, locale, fontScale = font) {
        val failures = mutableListOf<String>()
        val log = StringBuilder("SMALL $locale font $font errors and targets\n")
        val error = "illegal_order: the core rejected this order because the destination cannot be reached from here this turn"
        val measurer = showSheet(
            OrdersUiState(
                entry = OrderEntry(Scenarios.tree("f-coast")),
                selected = "mid",
                draft = Draft("mid", chip = "Move"),
                orders = LinkedHashMap(mapOf("nao" to listOf("nao", "Hold"))),
                rowErrors = mapOf("nao" to error),
            ),
        )
        val targets = rowTags("target:")
        assertTrue(targets.size == 10, "targets: $targets")
        for (tag in targets) assertRowWhole(tag, measurer(), failures, log)
        assertRowWhole("order-error:nao", measurer(), failures, log, style = HudText.small, self = true)
        println(log)
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test fun errorsAndTargetsFont20Ru() = errorsAndTargetsAreWhole("ru", 2.0f)
    @Test fun errorsAndTargetsFont20En() = errorsAndTargetsAreWhole("en", 2.0f)

    @Test fun rowsFont10En() = rowsAreWhole("en", 1.0f)
    @Test fun rowsFont10Ru() = rowsAreWhole("ru", 1.0f)
    @Test fun rowsFont13En() = rowsAreWhole("en", 1.3f)
    @Test fun rowsFont13Ru() = rowsAreWhole("ru", 1.3f)
    @Test fun rowsFont20En() = rowsAreWhole("en", 2.0f)
    @Test fun rowsFont20Ru() = rowsAreWhole("ru", 2.0f)
    @Test fun buildsFont20Ru() = buildsRowIsWhole("ru", 2.0f)
    @Test fun buildsFont20En() = buildsRowIsWhole("en", 2.0f)
}
