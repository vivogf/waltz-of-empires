package io.github.ray.greatpowers.benchmark

import android.app.UiAutomation
import androidx.test.runner.AndroidJUnitRunner

/** Denies shell automation even if a test dependency tries to acquire it. */
class PaperRunner : AndroidJUnitRunner() {
    override fun getUiAutomation(): UiAutomation = error("PAPER_TARGET: shell automation is forbidden")
    override fun getUiAutomation(flags: Int): UiAutomation = getUiAutomation()
}
