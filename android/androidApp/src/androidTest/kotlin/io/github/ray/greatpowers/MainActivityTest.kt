package io.github.ray.greatpowers

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    @get:Rule
    val rule = createAndroidComposeRule<MainActivity>()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun homeShowsTitleAndRealCoreVersion() {
        rule.onNodeWithTag("home-title").assertExists()
        rule.waitUntilAtLeastOneExists(hasTestTag("core-status") and hasText("cd24442", substring = true), 10_000)
    }
}
