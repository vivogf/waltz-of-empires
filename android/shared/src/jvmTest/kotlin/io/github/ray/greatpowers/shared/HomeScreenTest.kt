package io.github.ray.greatpowers.shared

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.engine.CoreEngine
import io.github.ray.greatpowers.shared.testing.FakeCoreEngine
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class HomeScreenTest {
    @Test
    fun showsTitleAndCoreVersion() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val holder = HomeStateHolder(GameRepository(FakeCoreEngine()), scope)
        setContent { GreatPowersApp(holder) }
        holder.load()
        onNodeWithTag("home-title").assertExists()
        waitUntilAtLeastOneExists(hasTestTag("core-status") and hasText("0.1.0", substring = true), 5_000)
        scope.cancel()
    }

    /** The app's name (owner's choice, 2026-12-11) is the same in every language. */
    @Test
    fun titleIsTheAppNameInEnglishAndRussian() {
        for (locale in listOf("en", "ru")) runAt(locale = locale) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val holder = HomeStateHolder(GameRepository(FakeCoreEngine()), scope)
            setContent { GreatPowersApp(holder) }
            holder.load()
            waitUntilAtLeastOneExists(hasTestTag("home-title"), 5_000)
            onNodeWithTag("home-title").assertTextEquals("Waltz of Empires")
            // The title reads the same in both languages, so the subtitle proves which language loaded.
            val subtitle = if (locale == "ru") "Стратегия о семи великих державах" else "A strategy game of seven great powers"
            onNodeWithText(subtitle, substring = true).assertExists()
            scope.cancel()
        }
    }

    @Test
    fun showsCoreErrorAsText() = runComposeUiTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val failing = object : CoreEngine by FakeCoreEngine() {
            override suspend fun version(): String = throw Exception("internal: boom")
        }
        val holder = HomeStateHolder(GameRepository(failing), scope)
        setContent { GreatPowersApp(holder) }
        holder.load()
        waitUntilAtLeastOneExists(hasTestTag("core-status") and hasText("internal: boom", substring = true), 5_000)
        scope.cancel()
    }
}
