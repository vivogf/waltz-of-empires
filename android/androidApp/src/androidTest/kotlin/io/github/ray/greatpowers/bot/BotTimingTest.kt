package io.github.ray.greatpowers.bot

import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Bundle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.bridge.GoCoreEngine
import io.github.ray.greatpowers.MainActivity
import io.github.ray.greatpowers.map.TestOutput
import io.github.ray.greatpowers.map.backToHome
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.model.NewGameConfig
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.ceil

/** Opt in with `-e botTiming true`; uses the shipped AAR, not a host benchmark or a mock. */
@RunWith(AndroidJUnit4::class)
class BotTimingTest {
    @Test
    fun hardClassical1901Through1905() {
        assumeTrue("long device measurement requires -e botTiming true",
            InstrumentationRegistry.getArguments().getString("botTiming") == "true")
        // A headless test is background work on ColorOS and can be frozen for minutes.
        // Keep our own activity resumed without changing device settings or exemptions.
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            try {
                measure()
            } finally {
                scenario.backToHome()
            }
        }
    }

    private fun measure() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        // Build type is the variant that compiled this test. Serial and mirroring are arguments.
        val label = timingRunLabel(
            configuredBuildType = CONFIGURED_BUILD_TYPE,
            deviceSerialArg = args.getString("deviceSerial"),
            deviceMirroringArg = args.getString("deviceMirroring"),
        )
        val debuggable = (instrumentation.targetContext.applicationInfo.flags and
            ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (label.buildType == "benchmark") {
            assertTrue("benchmark variant is debuggable; refusing this label", !debuggable)
        }
        if (label.buildType == "debug") {
            assertTrue("debug variant is not debuggable", debuggable)
        }
        instrumentation.sendStatus(0, Bundle().apply {
            putString(
                "stream",
                "buildType ${label.buildType} serial ${label.deviceSerial} " +
                    "mirroring ${label.deviceMirroring} debuggable $debuggable\n",
            )
        })
        val repository = GameRepository(GoCoreEngine())
        val game = repository.newGame(NewGameConfig("classical", 1, "", "hard"))
        val samples = JSONArray()
        val values = mutableListOf<Long>()
        val phases = mutableSetOf<String>()
        var state = game.state
        var advances = 0
        try {
            // Retreats and builds also use hard bots, but only Movement decisions are measured.
            while (!state.finished && state.phase.year <= 1905) {
                check(++advances <= 50) { "did not leave 1905 in 50 advances" }
                val advance = repository.advance(game.gameId)
                for (report in advance.phases.filter { it.phase.type == "Movement" && it.phase.year in 1901..1905 }) {
                    val phase = "${report.phase.year}-${report.phase.season}"
                    assertTrue("duplicate Movement phase $phase", phases.add(phase))
                    assertEquals("each Movement must report all seven nations", 7, report.botThinkMs.size)
                    for ((nation, ms) in report.botThinkMs.toSortedMap()) {
                        assertTrue("negative botThinkMs", ms >= 0)
                        values += ms
                        samples.put(JSONObject().put("year", report.phase.year).put("season", report.phase.season)
                            .put("phaseType", report.phase.type).put("nation", nation).put("botThinkMs", ms))
                        instrumentation.sendStatus(0, Bundle().apply {
                            putString("stream", "botThinkMs $phase $nation $ms\n")
                        })
                    }
                    // Retain partial results if a later assertion/advance fails.
                    TestOutput.write("bot-timing-partial.json", samples.toString(2))
                }
                state = advance.state
            }
            assertEquals("all ten Movement phases from 1901–1905", 10, phases.size)
            assertTrue("at least 60 nation decisions", values.size >= 60)
            val sorted = values.sorted()
            fun percentile(p: Double) = sorted[(ceil(p * sorted.size).toInt() - 1).coerceAtLeast(0)]
            val median = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0
            val result = JSONObject()
                .put("schemaVersion", 1).put("device", Build.MODEL).put("sdk", Build.VERSION.SDK_INT)
                .put("variant", "classical").put("seed", 1).put("level", "hard")
                .put("source", "PhaseReport.botThinkMs from shipped Go AAR via GoCoreEngine")
                .put("compilationMode", "Ignore (no compilation or profile reset)")
                .put("buildType", label.buildType)
                .put("deviceSerial", label.deviceSerial)
                .put("targetDebuggable", debuggable)
                .put("deviceMirroring", label.deviceMirroring)
                .put("percentileMethod", "nearest rank; median is mean of two middle samples")
                .put("movementPhases", phases.size).put("sampleCount", sorted.size)
                .put("medianMs", median).put("p50Ms", percentile(0.50)).put("p90Ms", percentile(0.90))
                .put("p99Ms", percentile(0.99)).put("maxMs", sorted.last())
                .put("medianLimitMs", 2000).put("medianPass", median <= 2000).put("samples", samples)
            TestOutput.write("bot-timing-oppo.json", result.toString(2))
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", result.toString() + "\n") })
            assertTrue("hard bot median $median ms exceeds 2000 ms (results retained)", median <= 2000)
        } finally {
            repository.deleteGame(game.gameId)
        }
    }
}
