package io.github.ray.greatpowers.orders

import android.util.Log
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.shared.map.MapAssets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * VAL-ORD-023: for each order-entry scenario the test walks the Game screen of the real app:
 * every province node and every dislodged unit node is clicked to find the orderable
 * units/provinces (in a Retreat phase only the dislodged unit opens an order), then for each one every
 * shown order type (and the convoy switch), and at every pick step every `province:<id>` node
 * and every listed target/choice. The set of orders that reach the order list must equal the
 * set of root-to-leaf paths of the core's tree. Counts go to `val-ord-023.txt`.
 *
 * Province nodes are clicked through their accessibility action (the same call as a map tap)
 * so the walk takes minutes, not hours, of touch injection.
 */
@RunWith(AndroidJUnit4::class)
class OrderTreeWalkTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private data class Prefix(val src: String, val chip: String, val via: Boolean, val picks: List<String>, val dislodged: Boolean)

    private fun OrderTestDriver.openSource(src: String, dislodged: Boolean) = if (dislodged) clickDislodged(src) else clickProvince(src)

    private fun OrderTestDriver.enterPrefix(p: Prefix) {
        if (game.orders.value.draft != null) click("btn:cancel-order")
        openSource(p.src, p.dislodged)
        click("order-type:${p.chip}")
        if (p.via) click("toggle:via-convoy")
        p.picks.forEach { t -> click(if (t.first().isLowerCase()) "target:$t" else "choice:$t") }
    }

    /**
     * Orders in the list now; each found order is deleted again, so every walk starts empty.
     * Only called with no draft open: during a pick the panel hides the rows and their delete
     * buttons, and canceling the draft here would silently skip the rest of its walk.
     */
    private fun OrderTestDriver.harvest(into: MutableSet<List<String>>): Boolean {
        val orders = game.orders.value.orders
        if (orders.isEmpty()) return false
        into += orders.values
        orders.keys.toList().forEach { click("order-delete:$it") }
        return true
    }

    private fun OrderTestDriver.walk(p: Prefix, provinces: List<String>, found: MutableSet<List<String>>, stats: IntArray) {
        enterPrefix(p)
        if (harvest(found)) return
        val draft = game.orders.value.draft ?: return
        val options = (tags("target:") + tags("choice:").toList()).toList()
        // Every province node at this pick step: a target adds an order (or asks for a coast), the rest add nothing.
        for (id in provinces) {
            clickProvince(id)
            stats[0]++
            if (harvest(found) || game.orders.value.draft != draft) enterPrefix(p)
        }
        for (o in options) walk(p.copy(picks = p.picks + o), provinces, found, stats)
    }

    @Test
    fun exactlyTheTreePathsCanBeEnteredInEveryScenario() {
        val report = StringBuilder()
        val provinces = runBlocking { MapAssets.load("classical") }.json.provinces.map { it.id }
        val matched = StringBuilder()
        var failures = 0
        for (name in listOf("f-start", "f-convoy", "f-coast", "f-retreat", "f-build", "f-disband")) {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val d = OrderTestDriver(rule, scenario)
                try {
                    d.open(name)
                    val paths = d.coreTree().paths().toSet()
                    val found = mutableSetOf<List<String>>()
                    val stats = IntArray(1)
                    val sources = mutableListOf<String>()
                    for (id in provinces) {
                        d.clickProvince(id)
                        if (d.tags("order-type:").isNotEmpty()) sources += id
                    }
                    val dislodged = d.tags("unit-dislodged:").sorted()
                    val viaDislodged = mutableSetOf<String>()
                    for (id in dislodged) {
                        d.clickDislodged(id)
                        if (d.tags("order-type:").isNotEmpty() && id !in sources) {
                            sources += id
                            viaDislodged += id
                        }
                    }
                    for (src in sources) {
                        val dis = src in viaDislodged
                        if (d.game.orders.value.draft != null) d.click("btn:cancel-order")
                        d.openSource(src, dis)
                        val chips = d.tags("order-type:")
                        for (chip in chips) {
                            val direct = Prefix(src, chip, false, emptyList(), dis)
                            d.walk(direct, provinces, found, stats)
                            // Probe for the convoy switch. A leaf chip (Hold, Disband) commits its order
                            // at once: remove that row now, while the list is shown.
                            d.enterPrefix(direct)
                            if (d.game.orders.value.draft == null) {
                                d.harvest(found)
                            } else if (d.tags("toggle:").contains("via-convoy")) {
                                d.walk(direct.copy(via = true), provinces, found, stats)
                            }
                            if (d.game.orders.value.draft != null) d.click("btn:cancel-order")
                        }
                    }
                    val missing = paths - found
                    val extra = found - paths
                    if (missing.isNotEmpty() || extra.isNotEmpty()) failures++
                    matched.append("$name matched=${found.intersect(paths).map { it.joinToString(" ") }.sorted()}\n")
                    report.append("$name paths=${paths.size} enterable=${found.size} difference=${missing.size + extra.size} sources=$sources dislodgedSources=${viaDislodged.sorted()} provinceClicks=${stats[0]} missing=$missing extra=$extra\n")
                } finally {
                    d.close()
                }
            }
        }
        TestOutput.write("val-ord-023.txt", report.toString())
        TestOutput.write("val-ord-023-matched.txt", matched.toString())
        Log.i("OrderTreeWalkTest", report.toString())
        assertEquals(report.toString(), 0, failures)
    }
}
