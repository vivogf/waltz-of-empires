package io.github.ray.greatpowers.shared.ui

import io.github.ray.greatpowers.shared.data.GameRepository
import io.github.ray.greatpowers.shared.data.SavedGame
import io.github.ray.greatpowers.shared.data.SaveStore
import io.github.ray.greatpowers.shared.engine.CoreException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface HomeUiState {
    data object Loading : HomeUiState
    data class Ready(val coreVersion: String, val engineVersion: String) : HomeUiState
    data class Failed(val message: String) : HomeUiState
}

/**
 * Home screen state: asks the core for its version, which also starts the Go runtime early, and
 * reads the saved games ([saves]) for the Continue button and the Saved games screen.
 */
class HomeStateHolder(
    private val repository: GameRepository,
    private val scope: CoroutineScope,
    private val store: SaveStore? = null,
    private val settings: AppSettings? = null,
) {
    private val _state = MutableStateFlow<HomeUiState>(HomeUiState.Loading)
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    private val _variants = MutableStateFlow<VariantsLoad?>(null)

    /** `Variants()` of the core for the map picker, Rules and Authors screens; null while loading. */
    val variants: StateFlow<VariantsLoad?> = _variants.asStateFlow()

    private var variantsRequested = false

    private val _saves = MutableStateFlow<List<SavedGame>>(emptyList())

    /** Rows of the Saved games screen, most recent first; empty before the first [refreshSaves]. */
    val saves: StateFlow<List<SavedGame>> = _saves.asStateFlow()

    fun load() {
        scope.launch {
            _state.value = try {
                val v = repository.version()
                HomeUiState.Ready(coreVersion = v.core, engineVersion = v.godip)
            } catch (e: CoreException) {
                HomeUiState.Failed(e.message.orEmpty())
            }
        }
        loadVariants()
    }

    /** Reads `Variants()` once (again after a failure). */
    fun loadVariants() {
        if (variantsRequested && _variants.value !is VariantsLoad.Failed) return
        variantsRequested = true
        scope.launch {
            _variants.value = try {
                VariantsLoad.Loaded(repository.variants())
            } catch (e: CoreException) {
                VariantsLoad.Failed(e.message.orEmpty())
            }
        }
    }

    /** Rereads the saves directory. Called every time the Home screen is shown. */
    fun refreshSaves() {
        val store = store ?: return
        scope.launch {
            _saves.value = runCatching { store.list() }.getOrDefault(emptyList())
        }
    }

    /** The game Continue opens: the most recently updated save that is not damaged, or null. */
    val mostRecentSaveId: String?
        get() = _saves.value
            .filter { !it.damaged }
            .maxByOrNull { it.entry.updatedAt }
            ?.entry
            ?.saveId

    /** Deletes a saved game (file and index entry) and its "results open" marker, and refreshes the list. */
    fun deleteSave(saveId: String) {
        val store = store ?: return
        scope.launch {
            runCatching { store.delete(saveId) }.onSuccess { settings?.setResultsOpenAt(saveId, null) }
            refreshSaves()
        }
    }
}
