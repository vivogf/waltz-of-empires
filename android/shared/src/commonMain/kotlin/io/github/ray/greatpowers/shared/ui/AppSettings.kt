package io.github.ray.greatpowers.shared.ui

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-app text size. [scale] multiplies the system font scale for all UI text (the map labels
 * keep their size). [id] is the stored value and the `setting:text-size:<id>` test tag.
 */
enum class TextSize(val id: String, val scale: Float) {
    Normal("normal", 1f),
    Large("large", 1.15f),
    Largest("largest", 1.3f);

    companion object {
        fun fromId(id: String?): TextSize = entries.firstOrNull { it.id == id } ?: Normal
    }
}

/** The language of labels drawn on the map, with stable IDs for persistence. */
enum class MapLabelLanguage(val id: String) {
    Auto("auto"),
    Russian("ru"),
    English("en");

    companion object {
        fun fromId(id: String?): MapLabelLanguage = entries.firstOrNull { it.id == id } ?: Auto
    }
}

val LocalMapLabelLanguage = staticCompositionLocalOf { MapLabelLanguage.Auto }

/**
 * Player preferences the UI reads. [animation] is on unless the player turns it off;
 * [colorBlind] draws territory patterns and power letters on units; [textSize] scales UI text.
 */
interface AppSettings {
    /** Language for labels drawn on the map. */
    val mapLabelLanguage: StateFlow<MapLabelLanguage>
    fun setMapLabelLanguage(language: MapLabelLanguage)

    val animation: StateFlow<Boolean>
    fun setAnimation(on: Boolean)

    val audioAvailable: Boolean get() = true

    val music: StateFlow<Boolean>
    fun setMusic(on: Boolean)

    val soundEffects: StateFlow<Boolean>
    fun setSoundEffects(on: Boolean)

    val colorBlind: StateFlow<Boolean>
    fun setColorBlind(on: Boolean)

    val textSize: StateFlow<TextSize>
    fun setTextSize(size: TextSize)

    /** Labels next to the order buttons at the selected unit; off shows icons only. */
    val orderLabels: StateFlow<Boolean>
    fun setOrderLabels(on: Boolean)

    /** Mirrors the game HUD: order buttons left of the unit, unit list and Ready on the left edge. */
    val leftHanded: StateFlow<Boolean>
    fun setLeftHanded(on: Boolean)

    /**
     * The phase (canonical English label, "Fall 1901 Movement") at which the turn results of the
     * saved game [saveId] were open and not yet closed by the player, or null. It survives a
     * restart, so a game closed on its results opens on them again.
     */
    fun resultsOpenAt(saveId: String): String?
    fun setResultsOpenAt(saveId: String, phase: String?)

    /** Relief (style A) near the closest zoom; off keeps the paper map at every zoom. */
    val reliefNear: StateFlow<Boolean>
    fun setReliefNear(on: Boolean)
}

/** In-memory settings for tests and for a screen that was not given a store. */
class MemoryAppSettings(
    start: Boolean = true,
    colorBlind: Boolean = false,
    textSize: TextSize = TextSize.Normal,
    orderLabels: Boolean = true,
    leftHanded: Boolean = false,
    reliefNear: Boolean = false,
    mapLabelLanguage: MapLabelLanguage = MapLabelLanguage.Auto,
) : AppSettings {
    private val _animation = MutableStateFlow(start)
    override val animation: StateFlow<Boolean> = _animation.asStateFlow()
    override fun setAnimation(on: Boolean) {
        _animation.value = on
    }

    private val _mapLabelLanguage = MutableStateFlow(mapLabelLanguage)
    override val mapLabelLanguage: StateFlow<MapLabelLanguage> = _mapLabelLanguage.asStateFlow()
    override fun setMapLabelLanguage(language: MapLabelLanguage) {
        _mapLabelLanguage.value = language
    }

    private val _music = MutableStateFlow(true)
    override val music: StateFlow<Boolean> = _music.asStateFlow()
    override fun setMusic(on: Boolean) {
        _music.value = on
    }

    private val _soundEffects = MutableStateFlow(true)
    override val soundEffects: StateFlow<Boolean> = _soundEffects.asStateFlow()
    override fun setSoundEffects(on: Boolean) {
        _soundEffects.value = on
    }

    private val _colorBlind = MutableStateFlow(colorBlind)
    override val colorBlind: StateFlow<Boolean> = _colorBlind.asStateFlow()
    override fun setColorBlind(on: Boolean) {
        _colorBlind.value = on
    }

    private val _textSize = MutableStateFlow(textSize)
    override val textSize: StateFlow<TextSize> = _textSize.asStateFlow()
    override fun setTextSize(size: TextSize) {
        _textSize.value = size
    }

    private val _orderLabels = MutableStateFlow(orderLabels)
    override val orderLabels: StateFlow<Boolean> = _orderLabels.asStateFlow()
    override fun setOrderLabels(on: Boolean) {
        _orderLabels.value = on
    }

    private val _leftHanded = MutableStateFlow(leftHanded)
    override val leftHanded: StateFlow<Boolean> = _leftHanded.asStateFlow()
    override fun setLeftHanded(on: Boolean) {
        _leftHanded.value = on
    }

    private val resultsOpen = HashMap<String, String>()
    override fun resultsOpenAt(saveId: String): String? = synchronized(resultsOpen) { resultsOpen[saveId] }
    override fun setResultsOpenAt(saveId: String, phase: String?) {
        synchronized(resultsOpen) { if (phase == null) resultsOpen.remove(saveId) else resultsOpen[saveId] = phase }
    }

    private val _reliefNear = MutableStateFlow(reliefNear)
    override val reliefNear: StateFlow<Boolean> = _reliefNear.asStateFlow()
    override fun setReliefNear(on: Boolean) {
        _reliefNear.value = on
    }
}

/** How the game HUD lays out its order controls, from [AppSettings]. */
data class HudPrefs(val orderLabels: Boolean = true, val leftHanded: Boolean = false)

val LocalHudPrefs = staticCompositionLocalOf { HudPrefs() }
