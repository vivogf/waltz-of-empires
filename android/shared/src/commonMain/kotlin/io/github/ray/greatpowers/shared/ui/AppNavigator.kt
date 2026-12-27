package io.github.ray.greatpowers.shared.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What lies on the full-screen map (architecture §13): the Home card, a game, the tutorial or the debug bots. */
enum class AppMode { Home, Game, Tutorial, DebugBots, Friends }

/**
 * Sheets and cards drawn over the mode, in a stack; system back closes the top one first.
 * A [dismissable] overlay also closes on a tap on the map outside it (android/maestro/README.md).
 */
enum class Overlay(val tag: String, val dismissable: Boolean) {
    NewGame("sheet:newgame", dismissable = false),
    SavedGames("sheet:saves", dismissable = true),
    Settings("sheet:settings", dismissable = true),
    Rules("sheet:rules", dismissable = true),
    Authors("sheet:authors", dismissable = true),
    Menu("sheet:menu", dismissable = true),
    Scores("scores-card", dismissable = true),
}

/** The three steps of the New game sheet. */
enum class NewGameStep { Map, Power, Level }

/** Bot level preselected on the Level step (the core default). */
const val DEFAULT_LEVEL = "normal"

/** The picks on the New game sheet so far: the [step] shown follows from them. */
data class NewGameDraft(val variant: String? = null, val power: String? = null, val level: String = DEFAULT_LEVEL) {
    val step: NewGameStep
        get() = when {
            variant == null -> NewGameStep.Map
            power == null -> NewGameStep.Power
            else -> NewGameStep.Level
        }

    /** One step back (Level → Power → Map); null on the Map step, where back closes the sheet. */
    fun back(): NewGameDraft? = when (step) {
        NewGameStep.Map -> null
        NewGameStep.Power -> NewGameDraft()
        NewGameStep.Level -> copy(power = null, level = DEFAULT_LEVEL)
    }
}

/** The whole navigation state: a [mode] and the overlays over it, bottom first. */
data class UiNav(val mode: AppMode, val overlays: List<Overlay> = emptyList()) {
    val top: Overlay? get() = overlays.lastOrNull()
}

/**
 * The UI state that replaces separate screens: a [mode] plus a stack of [overlays]. Back pops
 * the top overlay (on the New game sheet it first goes back one step); with no overlay it
 * leaves Game, Tutorial or DebugBots for the Home card; on the Home card it is not handled, so
 * the app goes to the background.
 */
class AppNavigator(start: AppMode = AppMode.Home, overlays: List<Overlay> = emptyList()) {
    private val _nav = MutableStateFlow(UiNav(start, overlays))
    val nav: StateFlow<UiNav> = _nav.asStateFlow()

    val mode: AppMode get() = _nav.value.mode
    val top: Overlay? get() = _nav.value.top

    /** What the user sees on top: the top overlay, else the mode. */
    val shown: Any get() = top ?: mode

    private val _newGame = MutableStateFlow(NewGameDraft())

    /** The picks on the New game sheet; its step follows from them. */
    val newGame: StateFlow<NewGameDraft> = _newGame.asStateFlow()

    private val _rulesVariant = MutableStateFlow<String?>(null)

    /** The variant whose rules the Rules sheet shows. */
    val rulesVariant: StateFlow<String?> = _rulesVariant.asStateFlow()

    /** Switches to [mode] and closes every overlay. */
    fun setMode(mode: AppMode) {
        _nav.value = UiNav(mode)
    }

    /**
     * Opens [overlay] on top. An overlay already in the stack moves to the top instead of
     * appearing twice; the New game sheet always starts on the Map step.
     */
    fun push(overlay: Overlay) {
        if (overlay == Overlay.NewGame) _newGame.value = NewGameDraft()
        val cur = _nav.value
        _nav.value = cur.copy(overlays = cur.overlays.filter { it != overlay } + overlay)
    }

    /** Closes [overlay] wherever it is in the stack. */
    fun close(overlay: Overlay) {
        val cur = _nav.value
        if (overlay in cur.overlays) _nav.value = cur.copy(overlays = cur.overlays - overlay)
    }

    /** Sets the picks of the New game sheet (the sheet's own controls call this). */
    fun setNewGame(draft: NewGameDraft) {
        _newGame.value = draft
    }

    /** Chooses a map on the New game sheet and goes to the Power step (null goes back to the maps). */
    fun pickVariant(id: String?) {
        _newGame.value = NewGameDraft(variant = id)
    }

    /** Shows the rules of [variant] on top of whatever is open; back returns to it. */
    fun openRules(variant: String) {
        _rulesVariant.value = variant
        push(Overlay.Rules)
    }

    /**
     * Back inside the game or tutorial with no overlay open: closes the game's own layers (the
     * orders sheet, the order arc) one by one; returns false when none is open.
     */
    var gameBack: (() -> Boolean)? = null

    /** Returns false on the bare Home card, so the platform handles back (the app goes to the background). */
    fun back(): Boolean {
        val cur = _nav.value
        val top = cur.top
        if (top != null) {
            val previous = if (top == Overlay.NewGame) _newGame.value.back() else null
            if (previous != null) {
                _newGame.value = previous
            } else {
                _nav.value = cur.copy(overlays = cur.overlays.dropLast(1))
            }
            return true
        }
        if (cur.mode == AppMode.Home) return false
        if (gameBack?.invoke() == true) return true
        _nav.value = UiNav(AppMode.Home)
        return true
    }
}
