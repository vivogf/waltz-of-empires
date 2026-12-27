package io.github.ray.greatpowers

import android.content.Context
import io.github.ray.greatpowers.shared.ui.AppSettings
import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import io.github.ray.greatpowers.shared.ui.TextSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Settings stored in the `greatpowers` preferences. Every setter uses [commit], which writes
 * before the call returns, so a force-stop right after a change keeps the value.
 */
class PrefAppSettings(context: Context) : AppSettings {
    private val prefs = context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    private val _animation = MutableStateFlow(prefs.getBoolean(KEY_ANIMATION, true))
    override val animation: StateFlow<Boolean> = _animation.asStateFlow()

    override fun setAnimation(on: Boolean) {
        prefs.edit().putBoolean(KEY_ANIMATION, on).commit()
        _animation.value = on
    }

    private val _music = MutableStateFlow(prefs.getBoolean(KEY_MUSIC, true))
    override val music: StateFlow<Boolean> = _music.asStateFlow()

    override fun setMusic(on: Boolean) {
        prefs.edit().putBoolean(KEY_MUSIC, on).commit()
        _music.value = on
    }

    private val _soundEffects = MutableStateFlow(prefs.getBoolean(KEY_SOUND_EFFECTS, true))
    override val soundEffects: StateFlow<Boolean> = _soundEffects.asStateFlow()

    override fun setSoundEffects(on: Boolean) {
        prefs.edit().putBoolean(KEY_SOUND_EFFECTS, on).commit()
        _soundEffects.value = on
    }

    private val _colorBlind = MutableStateFlow(prefs.getBoolean(KEY_COLOR_BLIND, false))
    override val colorBlind: StateFlow<Boolean> = _colorBlind.asStateFlow()

    override fun setColorBlind(on: Boolean) {
        prefs.edit().putBoolean(KEY_COLOR_BLIND, on).commit()
        _colorBlind.value = on
    }

    private val _textSize = MutableStateFlow(TextSize.fromId(prefs.getString(KEY_TEXT_SIZE, null)))
    override val textSize: StateFlow<TextSize> = _textSize.asStateFlow()

    override fun setTextSize(size: TextSize) {
        prefs.edit().putString(KEY_TEXT_SIZE, size.id).commit()
        _textSize.value = size
    }

    private val _mapLabelLanguage = MutableStateFlow(MapLabelLanguage.fromId(prefs.getString(KEY_MAP_LABEL_LANGUAGE, null)))
    override val mapLabelLanguage: StateFlow<MapLabelLanguage> = _mapLabelLanguage.asStateFlow()

    override fun setMapLabelLanguage(language: MapLabelLanguage) {
        prefs.edit().putString(KEY_MAP_LABEL_LANGUAGE, language.id).commit()
        _mapLabelLanguage.value = language
    }

    private val _orderLabels = MutableStateFlow(prefs.getBoolean(KEY_ORDER_LABELS, true))
    override val orderLabels: StateFlow<Boolean> = _orderLabels.asStateFlow()

    override fun setOrderLabels(on: Boolean) {
        prefs.edit().putBoolean(KEY_ORDER_LABELS, on).commit()
        _orderLabels.value = on
    }

    private val _leftHanded = MutableStateFlow(prefs.getBoolean(KEY_LEFT_HANDED, false))
    override val leftHanded: StateFlow<Boolean> = _leftHanded.asStateFlow()

    override fun setLeftHanded(on: Boolean) {
        prefs.edit().putBoolean(KEY_LEFT_HANDED, on).commit()
        _leftHanded.value = on
    }

    override fun resultsOpenAt(saveId: String): String? = prefs.getString(KEY_RESULTS_OPEN + saveId, null)

    override fun setResultsOpenAt(saveId: String, phase: String?) {
        val edit = prefs.edit()
        if (phase == null) edit.remove(KEY_RESULTS_OPEN + saveId) else edit.putString(KEY_RESULTS_OPEN + saveId, phase)
        edit.commit()
    }

    private val _reliefNear = MutableStateFlow(prefs.getBoolean(KEY_RELIEF_NEAR, false))
    override val reliefNear: StateFlow<Boolean> = _reliefNear.asStateFlow()

    override fun setReliefNear(on: Boolean) {
        prefs.edit().putBoolean(KEY_RELIEF_NEAR, on).commit()
        _reliefNear.value = on
    }

    private companion object {
        const val NAME = "greatpowers"
        const val KEY_ANIMATION = "animation"
        const val KEY_MUSIC = "music"
        const val KEY_SOUND_EFFECTS = "sound_effects"
        const val KEY_COLOR_BLIND = "colour_blind"
        const val KEY_TEXT_SIZE = "text_size"
        const val KEY_MAP_LABEL_LANGUAGE = "map_label_language"
        const val KEY_ORDER_LABELS = "order_labels"
        const val KEY_LEFT_HANDED = "left_handed"
        const val KEY_RESULTS_OPEN = "results_open:"
        const val KEY_RELIEF_NEAR = "relief_near"
    }
}
