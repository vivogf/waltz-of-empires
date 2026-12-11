package io.github.ray.greatpowers

import android.app.Application
import io.github.ray.greatpowers.bridge.GoCoreEngine
import io.github.ray.greatpowers.saves.FileSaveStore
import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.map.ImageRelease
import io.github.ray.greatpowers.shared.map.ImageUpload
import io.github.ray.greatpowers.shared.model.NewGameConfig
import io.github.ray.greatpowers.shared.ui.AppMode
import io.github.ray.greatpowers.shared.ui.AppNavigator
import io.github.ray.greatpowers.shared.ui.DebugBotsStateHolder
import io.github.ray.greatpowers.shared.ui.GameStateHolder
import io.github.ray.greatpowers.shared.ui.TutorialStateHolder
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GreatPowersApplication : Application() {
    val appScope = CoroutineScope(SupervisorJob())
    val repository: GameRepository by lazy { GameRepository(GoCoreEngine()) }

    /** Lives in the application scope so a running debug game survives activity recreation. */
    val debugBots: DebugBotsStateHolder by lazy { DebugBotsStateHolder(repository, appScope) }

    /** The current game and screen live here, so they survive activity recreation (e.g. a locale change). */
    val settings: PrefAppSettings by lazy { PrefAppSettings(this) }
    val saveStore: SaveStore by lazy { FileSaveStore(File(filesDir, "saves")) }
    val game: GameStateHolder by lazy { GameStateHolder(repository, appScope, settings = settings, store = saveStore) }
    val navigator = AppNavigator()

    /** The tutorial's own game (never saved) and lesson step; it survives activity recreation too. */
    val tutorial: TutorialStateHolder by lazy { TutorialStateHolder(repository, appScope, settings) }

    /** Starts a new game and shows it in Game mode. Call on the main thread. */
    fun startGame(config: NewGameConfig = GameStateHolder.DEFAULT_CONFIG) {
        game.newGame(config)
        navigator.setMode(AppMode.Game)
    }

    /** Shows a save (a debug scenario) without writing it to the saved games, in Game mode. Call on the main thread. */
    fun loadGame(saveJson: String) {
        game.loadTransient(saveJson)
        navigator.setMode(AppMode.Game)
    }

    override fun onCreate() {
        super.onCreate()
        ImageRelease.release = BitmapRelease::release
        ImageUpload.upload = BitmapUpload::upload
        // The first Go call loads libgojni.so and starts the Go runtime; do it before the UI needs it.
        appScope.launch { runCatching { repository.version() } }
    }
}
