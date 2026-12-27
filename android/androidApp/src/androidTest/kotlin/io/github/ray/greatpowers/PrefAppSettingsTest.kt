package io.github.ray.greatpowers

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import io.github.ray.greatpowers.shared.ui.TextSize
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Text size, colour-blind mode and animation are written at once and read back by a new instance (VAL-CROSS-018). */
@RunWith(AndroidJUnit4::class)
class PrefAppSettingsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var saved: Triple<Boolean, Boolean, TextSize>

    @Before
    fun remember() {
        val s = PrefAppSettings(context)
        saved = Triple(s.animation.value, s.colorBlind.value, s.textSize.value)
    }

    @After
    fun restore() {
        PrefAppSettings(context).apply {
            setAnimation(saved.first)
            setColorBlind(saved.second)
            setTextSize(saved.third)
        }
    }

    @Test
    fun settingsSurviveANewInstance() {
        PrefAppSettings(context).apply {
            setAnimation(false)
            setColorBlind(true)
            setTextSize(TextSize.Largest)
        }
        val again = PrefAppSettings(context)
        assertEquals(false, again.animation.value)
        assertEquals(true, again.colorBlind.value)
        assertEquals(TextSize.Largest, again.textSize.value)
        again.apply {
            setColorBlind(false)
            setTextSize(TextSize.Large)
        }
        assertEquals(false, PrefAppSettings(context).colorBlind.value)
        assertEquals(TextSize.Large, PrefAppSettings(context).textSize.value)
    }

    @Test
    fun musicAndSoundEffectsPersistIndependently() {
        val original = PrefAppSettings(context)
        try {
            PrefAppSettings(context).apply {
                setMusic(false)
                setSoundEffects(true)
            }
            PrefAppSettings(context).apply {
                assertEquals(false, music.value)
                assertEquals(true, soundEffects.value)
                setMusic(true)
                setSoundEffects(false)
            }
            assertEquals(true, PrefAppSettings(context).music.value)
            assertEquals(false, PrefAppSettings(context).soundEffects.value)
        } finally {
            original.setMusic(original.music.value)
            original.setSoundEffects(original.soundEffects.value)
        }
    }

    @Test
    fun mapLabelLanguageDefaultsToAutoAndSurvivesANewInstance() {
        val prefs = context.getSharedPreferences("greatpowers", 0)
        val key = "map_label_language"
        val before = prefs.getString(key, null)
        try {
            prefs.edit().remove(key).commit()
            val settings = PrefAppSettings(context)
            assertEquals(MapLabelLanguage.Auto, settings.mapLabelLanguage.value)
            for (language in listOf(MapLabelLanguage.Russian, MapLabelLanguage.English, MapLabelLanguage.Auto)) {
                settings.setMapLabelLanguage(language)
                assertEquals(language, settings.mapLabelLanguage.value)
                assertEquals(language, PrefAppSettings(context).mapLabelLanguage.value)
            }
            prefs.edit().putString(key, "invalid").commit()
            assertEquals(MapLabelLanguage.Auto, PrefAppSettings(context).mapLabelLanguage.value)
        } finally {
            prefs.edit().putString(key, before).commit()
        }
    }

    @Test
    fun reliefNearIsOffByDefaultAndSurvivesANewInstance() {
        val before = PrefAppSettings(context).reliefNear.value
        try {
            context.getSharedPreferences("greatpowers", 0).edit().remove("relief_near").commit()
            assertEquals(false, PrefAppSettings(context).reliefNear.value)
            PrefAppSettings(context).setReliefNear(true)
            assertEquals(true, PrefAppSettings(context).reliefNear.value)
            PrefAppSettings(context).setReliefNear(false)
            assertEquals(false, PrefAppSettings(context).reliefNear.value)
        } finally {
            PrefAppSettings(context).setReliefNear(before)
        }
    }
}
