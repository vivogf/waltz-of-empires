package io.github.ray.greatpowers.shared.map

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import io.github.ray.greatpowers.shared.testing.runAt
import io.github.ray.greatpowers.shared.ui.LocalMapLabelLanguage
import io.github.ray.greatpowers.shared.ui.MapLabelLanguage
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class BoardLabelLanguageTest {
    @Test
    fun switchesBoardNamesInEitherUiLanguage() {
        val classic = ShippedMap.modelOf("classical")
        val london = classic.json.provinces.single { it.id == "lon" }
        val japan = ShippedMap.modelOf("sengoku8")
        val settsu = japan.json.provinces.single { it.id == "set" }
        val printedSpellings = mapOf(
            "set" to "Set",
            "toj" to "Tojama Bay",
            "tus" to "Tushima Strait",
            "yas" to "Yamash",
        )
        val japanProvinces = japan.json.provinces
        assertEquals(81, japanProvinces.size)
        val civilWar = ShippedMap.modelOf("civilwar")

        for ((locale, uiLondon, uiSettsu, uiShort) in listOf(
            listOf("en", "London", "Settsu", "NJ"),
            listOf("ru", "Лондон", "Сэтцу", "НДж"),
        )) {
            runAt(locale = locale) {
                val choice = mutableStateOf(MapLabelLanguage.Auto)
                var actual = emptyList<String>()
                var drawnJapan = emptyMap<String, String>()
                setContent {
                    CompositionLocalProvider(LocalMapLabelLanguage provides choice.value) {
                        val classicUi = rememberMapLabels(classic)
                        val japanUi = rememberMapLabels(japan)
                        val classicBoard = rememberBoardLabels(classic, classicUi)
                        val japanBoard = rememberBoardLabels(japan, japanUi).forDrawing(japan.mapId, japan.json.provinces)
                        val civilWarBoard = rememberBoardLabels(civilWar, rememberMapLabels(civilWar))
                        SideEffect {
                            drawnJapan = japanProvinces.associate { it.id to japanBoard.drawnProvince(it) }
                            actual = listOf(
                                classicUi.provinces.getValue(london.id),
                                japanUi.provinces.getValue(settsu.id),
                                classicBoard.drawnProvince(london),
                                civilWarBoard.shortProvinces.getValue("nje"),
                            )
                        }
                    }
                }
                fun verify(language: MapLabelLanguage, paintedLondon: String, paintedShort: String) {
                    runOnIdle { choice.value = language }
                    runOnIdle {
                        assertEquals(
                            listOf(uiLondon, uiSettsu, paintedLondon, paintedShort),
                            actual,
                            "$locale UI with $language map names",
                        )
                        for (province in japanProvinces) {
                            assertEquals(
                                printedSpellings[province.id] ?: province.name,
                                drawnJapan.getValue(province.id),
                                "$locale UI with $language map names for ${province.id}",
                            )
                        }
                    }
                }
                verify(MapLabelLanguage.Auto, uiLondon, uiShort)
                verify(MapLabelLanguage.Russian, "Лондон", "НДж")
                verify(MapLabelLanguage.English, "London", "NJ")
                verify(MapLabelLanguage.Auto, uiLondon, uiShort)
            }
        }
    }
}
