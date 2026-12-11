package io.github.ray.greatpowers

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import java.lang.ref.WeakReference

/**
 * Benchmark-only: [MainActivity] under the font scale that [MapFontScaleActivity] set, through a
 * configuration override instead of the system setting. Release has neither activity.
 */
class MapFontMainActivity : MainActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        val scale = MapFontScale.value ?: return
        applyOverrideConfiguration(Configuration(newBase.resources.configuration).apply { fontScale = scale })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapFontScale.running = WeakReference(this)
    }
}

/**
 * Benchmark-only: sets the font scale (launch extra "fontScale", default 1) and recreates the
 * running [MapFontMainActivity] as a system font change does, or starts one with the other extras.
 */
class MapFontScaleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        MapFontScale.value = intent.getStringExtra("fontScale")?.toFloatOrNull() ?: 1f
        val running = MapFontScale.running?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
        if (running != null) {
            running.recreate()
        } else {
            startActivity(Intent(this, MapFontMainActivity::class.java).putExtras(intent).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
        finish()
    }
}

private object MapFontScale {
    var value: Float? = null
    var running: WeakReference<Activity>? = null
}
