package io.github.ray.greatpowers

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Benchmark-only fixture entry point. Release has neither this activity nor its save. */
class AnimationBenchmarkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as GreatPowersApplication
        check(app.settings.animation.value) { "Enable turn animation before running the benchmark" }
        app.loadGame(assets.open("scenarios/f-perf.json").bufferedReader().use { it.readText() })
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }
}
