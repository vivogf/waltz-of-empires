package io.github.ray.greatpowers

import android.app.ActivityManager
import android.content.pm.ApplicationInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import io.github.ray.greatpowers.shared.ui.PopupTestTags
import io.github.ray.greatpowers.shared.ui.GreatPowersApp
import io.github.ray.greatpowers.shared.ui.HomeStateHolder
import io.github.ray.greatpowers.shared.ui.AppMode
import kotlinx.coroutines.launch

/** Names of the debug scenario saves (`f-build`, `f-retreat`, …); nothing else is opened from the assets. */
private val SCENARIO_NAME = Regex("[a-z0-9-]{1,64}")

// Open for the benchmark-only MapFontMainActivity, which runs it under another font scale.
open class MainActivity : ComponentActivity() {
    internal lateinit var gameAudio: GameAudio
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // The map runs under the camera cutout on the short edges (architecture §13); overlays
        // keep to the cutout and the bar insets (overlaySafe). The theme already asks for short
        // edges before the first layout; enableEdgeToEdge resets the mode, so ask again here.
        // On API 35+ the platform treats SHORT_EDGES as ALWAYS for apps targeting SDK 35+, so
        // dumpsys shows `always` there and `shortEdges` on API 28-34.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        setTaskLabel()
        hideSystemBars()
        val app = application as GreatPowersApplication
        volumeControlStream = AudioManager.STREAM_MUSIC
        gameAudio = GameAudio(app)
        lifecycle.addObserver(gameAudio)
        val navigator = app.navigator
        val home = HomeStateHolder(app.repository, lifecycleScope, app.saveStore, app.settings)
        home.load()
        // The bots-only screen is a debug tool: release and benchmark builds are not debuggable.
        val debuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
        val debugBots = if (debuggable) app.debugBots else null
        val buildType = BuildConfig.BUILD_TYPE
        val playBuild = buildType == "playFriends" || buildType == "playQa"
        // Only the benchmark reads the "allMaps" extra. Play always offers the full offline catalog.
        @Suppress("DEPRECATION")
        val allMapsExtra = if (buildType == "benchmark") intent?.extras?.get("allMaps")?.toString() else null
        val allMaps = allMapsFor(debuggable, buildType, allMapsExtra)
        // A launch extra "seed" (e.g. Maestro `launchApp: arguments: {seed: 1}`) fixes the seed of
        // games started from the New game screen, so test flows are repeatable. The local release
        // accepts it for the OPPO frame gate, which replays a fixed position on the release-signed APK
        // (TurnAnimationBenchmark). It changes only which legal game the bots play.
        @Suppress("DEPRECATION")
        val fixedSeed = if (playBuild) null else intent?.extras?.get("seed")?.toString()?.toLongOrNull()
        // Debug builds: a launch extra "animSlowdown" (e.g. 4) plays the turn animation that many
        // times slower, so UI flows on a slow emulator can see it.
        @Suppress("DEPRECATION")
        val slowdown = if (debuggable) intent?.extras?.get("animSlowdown")?.toString()?.toIntOrNull() else null
        if (slowdown != null) app.game.animSlowdown = slowdown
        // Debug builds: a launch extra "mapFit" (true) opens games at zoom 1, the whole map,
        // instead of the default cover-width view, for flows that tap provinces anywhere.
        @Suppress("DEPRECATION")
        val mapFit = debuggable && intent?.extras?.get("mapFit")?.toString() == "true"
        // Debug builds: a launch extra "selectionCamera" (false) keeps the map still when a unit
        // is selected, for flows that tap fixed coordinates. Release builds always move it.
        @Suppress("DEPRECATION")
        val selectionCamera = !(debuggable && intent?.extras?.get("selectionCamera")?.toString() == "false")
        // Debug builds: a launch extra "scenario" (e.g. `launchApp: arguments: {scenario: f-build}`)
        // opens that crafted save from the debug assets (scenarios/<name>.json, the androidTest
        // scenario files) in the Game screen. Only on a fresh start, not on a recreation.
        @Suppress("DEPRECATION")
        val scenario = if (debuggable && savedInstanceState == null) intent?.extras?.get("scenario")?.toString() else null
        if (scenario != null && SCENARIO_NAME.matches(scenario)) {
            val save = runCatching { assets.open("scenarios/$scenario.json").bufferedReader().use { it.readText() } }.getOrNull()
            if (save != null) app.loadGame(save)
        }

        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                navigator.back()
            }
        }
        onBackPressedDispatcher.addCallback(this, back)
        // Back is the app's while an overlay is open or a mode other than the bare Home card shows.
        lifecycleScope.launch { navigator.nav.collect { back.isEnabled = it.mode != AppMode.Home || it.overlays.isNotEmpty() } }

        PopupTestTags.modifier = Modifier.semantics { testTagsAsResourceId = true }
        val friends = friendsScreen(app)
        setContent {
            // Maestro and UiAutomator see Compose test tags as resource ids only with this flag.
            Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                GreatPowersApp(home, navigator, debugBots, app.game, fixedSeed = fixedSeed, settings = app.settings, tutorial = app.tutorial, mapOpensAtFit = mapFit, selectionCamera = selectionCamera, allMaps = allMaps, friends = friends)
            }
        }
        // The app pads its own panels by the insets (overlaySafe), so the framework's content root
        // must not. A relaunch that keeps the window (a new app language while the process lives)
        // brings a new content root that pads itself by the cutout inset despite enableEdgeToEdge:
        // the map then stops at the cutout and every overlay is laid out shifted.
        (findViewById<View>(android.R.id.content).parent as? View)?.fitsSystemWindows = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** Recents shows the app name; without a task description the platform reports no label. */
    private fun setTaskLabel() {
        val label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setTaskDescription(ActivityManager.TaskDescription.Builder().setLabel(label).build())
        } else {
            @Suppress("DEPRECATION")
            setTaskDescription(ActivityManager.TaskDescription(label))
        }
    }

    /** Immersive: the bars are hidden and come back only for a moment after an edge swipe. */
    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
