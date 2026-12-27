package io.github.ray.greatpowers.shared

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.testing.fixtureVariants
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.NewGameScreen
import io.github.ray.greatpowers.shared.ui.VariantsLoad
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NewGameRandomBotTest {
    private val variants = VariantsLoad.Loaded(fixtureVariants())

    private fun productLevel(level: String) = runAt {
        var started: NewGameConfig? = null
        setContent { NewGameScreen(variants, "classical", onPick = {}, seed = 1, onStart = { started = it }) }
        onNodeWithTag("power:Italy").performClick()
        onNodeWithTag("btn:power-continue").performClick()
        listOf("easy", "normal", "hard").forEach { onNodeWithTag("level:$it").assertExists() }
        onNodeWithTag("level:$level").performClick()
        assertEquals(null, started)
        onNodeWithTag("btn:start").performClick()
        assertEquals(NewGameConfig("classical", 1, "Italy", level), started)
    }

    @Test fun easyPickerMapsToProductEasy() = productLevel("easy")
    @Test fun normalPickerMapsToProductNormal() = productLevel("normal")
    @Test fun hardPickerMapsToProductHard() = productLevel("hard")

    @Test
    fun productionPickerDoesNotOfferRandom() = runAt {
        setContent { NewGameScreen(variants, "classical", onPick = {}, onStart = {}) }
        onNodeWithTag("power:England").performClick()
        onNodeWithTag("btn:power-continue").performClick()
        onNodeWithTag("level:easy").assertExists()
        onNodeWithTag("level:random").assertDoesNotExist()
    }

    @Test
    fun debugPickerStartsSeededHumanGameAgainstRandomBots() = runAt {
        var started: NewGameConfig? = null
        setContent { NewGameScreen(variants, "classical", onPick = {}, seed = 1, includeRandom = true, onStart = { started = it }) }
        onNodeWithTag("power:England").performClick()
        onNodeWithTag("btn:power-continue").performClick()
        onNodeWithTag("level:random").performClick()
        onNodeWithTag("btn:start").performClick()
        assertEquals(NewGameConfig("classical", 1, "England", "random"), started)
    }
}
