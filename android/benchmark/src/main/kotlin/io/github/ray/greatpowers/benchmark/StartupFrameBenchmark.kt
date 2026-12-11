package io.github.ray.greatpowers.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StartupFrameBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    // ColorOS 12 (CPH2477) rejects `cmd package compile`, and the profile reset of None/Partial
    // reinstalls the app from the device shell, which opens a Play Protect dialog. Ignore() skips both.
    @OptIn(ExperimentalMacrobenchmarkApi::class)
    @Test
    fun startupIgnore() = rule.measureRepeated(
        packageName = TARGET_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 3,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.Ignore(),
    ) {
        pressHome()
        startActivityAndWait()
    }

    companion object {
        const val TARGET_PACKAGE = "com.waltzofempires"
    }
}
