package io.github.ray.greatpowers.benchmark

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMacrobenchmarkApi
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

/**
 * Turn animation frame timing.
 *
 * - Default (benchmark build): F-PERF, 18 moves, Galicia bounce, Sevastopol dislodgement, five SC
 *   changes, loaded through the benchmark-only `AnimationBenchmarkActivity`.
 * - `-e release true` (any build, for the release-signed APK): the position is reached through the
 *   real UI. MainActivity starts with the launch extra `seed` ([RELEASE_SEED]); New game →
 *   classical → England → easy → Start; the human enters no orders (all hold) and Readies three
 *   times (Spring 1901, Fall 1901, Spring 1902; the animations are skipped). With no orders each
 *   Ready opens the confirmation card, and the driver taps End turn anyway (`btn:ready-confirm`);
 *   the fixture enters every order, so its Ready starts at once. The measured Ready
 *   resolves Fall 1902: `corecli` replays the same seed and hold orders with 16 moves, 2 bounces,
 *   1 dislodgement and 6 SC changes (docs/perf/README.md). Always the gfxinfo method.
 */
@RunWith(AndroidJUnit4::class)
class TurnAnimationBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    private val args get() = InstrumentationRegistry.getArguments()

    @OptIn(ExperimentalMacrobenchmarkApi::class)
    @Test
    fun turnAnimation() {
        val release = args.getString("release") == "true"
        if (release || args.getString("gfxinfo") == "true") {
            val scope = MacrobenchmarkScope(PACKAGE, true)
            val dir = checkNotNull(BenchmarkUi.outputDir())
            val name = if (release) "release-animation" else "animation"
            val iterations = args.getString("iterations")?.toIntOrNull() ?: 10
            val log = JSONArray()
            repeat(iterations) { iteration ->
                val setup = if (release) scope.prepareRelease() else scope.prepareFixture().let { JSONObject() }
                File(dir, "$name-gfxinfo-reset-$iteration.txt").writeText(
                    scope.device.executeShellCommand("dumpsys gfxinfo $PACKAGE reset"))
                val result = scope.playAnimation(
                    finalYear = if (release) "1903" else "1902",
                    screenshot = if (release && iteration == 0) File(dir, "$name-mid.png") else null,
                )
                if (release) result.put("unitsAfter", scope.unitsAt1x())
                // Keep the full histogram: framestats alone contains only the last 120 frames.
                File(dir, "$name-gfxinfo-$iteration.txt").writeText(
                    scope.device.executeShellCommand("dumpsys gfxinfo $PACKAGE framestats"))
                log.put(setup.put("iteration", iteration).put("measured", result))
                File(dir, "$name-iterations.json").writeText(log.toString(1))
            }
            return
        }
        rule.measureRepeated(
            packageName = PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Ignore(),
            iterations = 10,
            startupMode = null,
            setupBlock = { prepareFixture() },
            measureBlock = { playAnimation(finalYear = "1902") },
        )
    }

    private fun MacrobenchmarkScope.prepareFixture() {
        // ColorOS can omit RenderThread slices if tracing starts during initial tile work.
        killProcess()
        startActivityAndWait(Intent().setClassName(PACKAGE, "${BenchmarkUi.NAMESPACE}.AnimationBenchmarkActivity"))
        await("fixture Ready") { device.findObject(By.res("btn:ready"))?.isEnabled == true }
        check(device.findObject(By.res("order-row:edi")) != null)
        check(device.findObject(By.res("order-row:lon")) != null)
        check(device.findObject(By.res("order-row:lvp")) != null)
        Thread.sleep(2_000)
        device.waitForIdle()
    }

    /** Fresh process, New game with the fixed seed, three hold-all turns; returns the phases passed. */
    private fun MacrobenchmarkScope.prepareRelease(): JSONObject {
        killProcess()
        startActivityAndWait(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(PACKAGE, "${BenchmarkUi.NAMESPACE}.MainActivity")
                .putExtra("seed", RELEASE_SEED),
        )
        BenchmarkUi.dismissImmersiveNotice(device)
        BenchmarkUi.startNewGame(device, "classical", "England", "easy")
        BenchmarkUi.waitGame(device)
        val phases = JSONArray().put(phase())
        check(phases.getString(0).contains("1901")) { "new game is not in 1901: ${phases.getString(0)}" }
        repeat(SETUP_TURNS) {
            val before = phase()
            tapReady()
            // Skip the setup animations; Skip may already be gone when the tap lands.
            await("setup turn after $before") {
                runCatching { device.findObject(By.res("btn:skip-anim"))?.click() }
                device.findObject(By.res("btn:ready"))?.isEnabled == true && phase() != before &&
                    !device.hasObject(By.res("btn:skip-anim"))
            }
            phases.put(phase())
        }
        val start = phase()
        check(start.contains("1902") && (start.contains("Fall") || start.contains("Осень"))) { "measured turn starts at $start, not Fall 1902" }
        check(BenchmarkUi.hudVisible(device, arc = false) == null) { "HUD not shown: ${BenchmarkUi.hudVisible(device, false)}" }
        val units = unitsAt1x()
        Thread.sleep(2_000)
        device.waitForIdle()
        return JSONObject().put("seed", RELEASE_SEED).put("phases", phases).put("unitsBefore", units)
    }

    /**
     * The `unit:` tags on screen at zoom 1, sorted, to compare the reached position with corecli.
     * A unit under a HUD control is missing: Compose leaves covered nodes out of the tree.
     */
    private fun MacrobenchmarkScope.unitsAt1x(): JSONArray {
        BenchmarkUi.fitWhole(device)
        Thread.sleep(1_000)
        device.waitForIdle()
        val tags = device.findObjects(By.res(Pattern.compile("unit:.*")))
            .mapNotNull { runCatching { it.resourceName }.getOrNull() }
            .sorted()
        return JSONArray(tags)
    }

    private fun MacrobenchmarkScope.phase(): String {
        repeat(5) { runCatching { return device.findObject(By.res("phase-label"))?.text.orEmpty() } }
        return ""
    }

    /**
     * Taps Ready and, when it asks (orders missing), End turn anyway; returns the uptime of the
     * tap that started the turn.
     */
    private fun MacrobenchmarkScope.tapReady(): Long {
        tap(checkNotNull(device.findObject(By.res("btn:ready"))).visibleBounds)
        val started = SystemClock.uptimeMillis()
        // The card shows within 100 ms of the tap (VAL-UI-042); a turn that started shows no card
        // but a disabled Ready (progress) or Skip, so the fixture's measured turn is not delayed.
        while (SystemClock.uptimeMillis() - started < 3_000) {
            val confirm = runCatching { device.findObject(By.res("btn:ready-confirm")) }.getOrNull()
            if (confirm != null) {
                val at = SystemClock.uptimeMillis()
                tap(confirm.visibleBounds)
                return at
            }
            val busy = runCatching { device.findObject(By.res("btn:ready"))?.isEnabled == false }.getOrDefault(false)
            if (busy || device.hasObject(By.res("btn:skip-anim"))) return started
            Thread.sleep(20)
        }
        return started
    }

    private fun tap(bounds: android.graphics.Rect) {
        // Use fresh, synchronous MotionEvents rather than UiAutomator's gesture queue:
        // ColorOS Hans can freeze the test process and leave queued events stale.
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(
                down, SystemClock.uptimeMillis(), action,
                bounds.exactCenterX(), bounds.exactCenterY(), 0,
            ).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try {
                check(automation.injectInputEvent(event, true)) { "tap injection failed" }
            } finally {
                event.recycle()
            }
        }
    }

    /** Ready, then the animation through Skip's disappearance; returns the phase labels and times. */
    private fun MacrobenchmarkScope.playAnimation(finalYear: String, screenshot: File? = null): JSONObject {
        val before = phase()
        val t0 = tapReady()
        await("animation start") { device.hasObject(By.res("btn:skip-anim")) }
        val t1 = SystemClock.uptimeMillis()
        if (screenshot != null) {
            Thread.sleep(1_500)
            device.takeScreenshot(screenshot)
            if (BenchmarkUi.hudVisible(device, arc = false) != null) Log.w(TAG, "mid-animation HUD: ${BenchmarkUi.hudVisible(device, false)}")
        }
        await("animation completion") { !device.hasObject(By.res("btn:skip-anim")) }
        val t2 = SystemClock.uptimeMillis()
        await("final Ready") { device.findObject(By.res("btn:ready"))?.isEnabled == true }
        val after = phase()
        check(after.contains(finalYear)) { "the turn did not finish: $after" }
        return JSONObject().put("from", before).put("to", after)
            .put("readyToSkipMs", t1 - t0).put("skipShownMs", t2 - t1)
    }

    private fun await(description: String, condition: () -> Boolean) =
        // ColorOS OplusHansManager can freeze the test or app process for 30s+ mid-run
        // (two 10-iteration runs died on the 30s deadline at healthy animation spans).
        // The deadline is wait headroom only: FrameTimingMetric counts trace frames,
        // so a surviving freeze costs no samples.
        BenchmarkUi.await(description, 120_000, condition)

    private companion object {
        const val PACKAGE = BenchmarkUi.PACKAGE
        const val TAG = "TurnAnimationBenchmark"

        /** classical, England, easy bots; found with corecli (docs/perf/README.md). */
        const val RELEASE_SEED = 20L

        /** Hold-all Readies before the measured one: Spring 1901, Fall 1901, Spring 1902. */
        const val SETUP_TURNS = 3
    }
}
