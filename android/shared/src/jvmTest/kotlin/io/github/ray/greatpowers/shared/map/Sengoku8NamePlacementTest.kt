package io.github.ray.greatpowers.shared.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Sengoku8NamePlacementTest {
    @Test
    fun openingKeepsAllEnglishNamesLevelAndClearThroughThePinch() {
        val model = ShippedMap.modelOf("sengoku8")
        val units = model.json.powers.values.flatMap { it.home } +
            listOf("biz", "bug", "hiz", "izm", "min", "mus", "yas")
        assertEquals(23, units.size)

        // Landscape, S21 Ultra portrait, and a narrow phone with enlarged UI text.
        val screens = listOf(NameInk.fitDp(model) to 1f, 384f / model.width to 1.15f, 360f / model.width to 1.3f)
        for ((fit, fontScale) in screens) for (language in listOf("en", "ru")) {
            val profile = "$language fit=$fit fontScale=$fontScale"
            val resources = if (language == "en") NameInk.en else NameInk.ru
            val labels = MapLabelTexts(
                model.json.provinces.associate { it.id to resources.getValue(provinceNameKey(model.mapId, it.id)) },
                emptyMap(),
            ).forDrawing(model.mapId, model.json.provinces)
            val printed = mapOf("set" to "Set", "toj" to "Tojama Bay", "tus" to "Tushima Strait", "yas" to "Yamash")
            for (province in model.json.provinces) {
                assertEquals(printed[province.id] ?: province.name, labels.drawnProvince(province), "$profile ${province.id}")
            }
            val requests = provinceLabelRequests(model, labels::drawnProvince, { t, sea -> NameInk.widthEm(t, sea, model.mapId) }, labels::shorterProvince)
            val placed = ProvinceLabelLayout.place(
                requests, provinceLabelObstacles(model), model.width.toFloat(), model.height.toFloat(), fit, fontScale,
            )
            val board = BoardInk.rest(BoardInk.Layout(model, language, requests, placed, labels, fit), units, emptyList())
            assertEquals(model.json.provinces.map { it.id }, board.names.map { it.id }, profile)
            assertEquals(81, board.names.size, profile)
            val centred = board.names.filter { it.center == it.request?.centre }
            assertTrue(centred.size >= 40, "$profile: only ${centred.size} labels exactly at their visual centre")
            assertEquals(1, board.names.map { it.size }.distinct().size, "$profile: one type size")
            assertTrue(board.names.all { it.form == 0 }, "$profile: use the full board forms")

            for (name in board.names) {
                val request = name.request!!
                val context = "$profile ${name.id} at ${name.center}"
                assertEquals(name.id, model.provinceAt(name.center), context)
                val share = ProvinceLabelLayout.bodyShareIn(request, request.widthEm, name.center, name.size, name.angleDeg)
                assertTrue(share >= 0.9f, "$context: $share of the letter body inside the visible outline")
                val sizeDp = name.size * board.layout.fitDp * 3f
                assertTrue(sizeDp >= 7f - 0.001f, "$context: font size ${sizeDp}dp at 3×")
            }

            val tilted = board.names.filter { it.angleDeg != 0f }.map { it.id }
            assertTrue(tilted.isEmpty(), "$profile: names must read horizontally at opening: $tilted")
            val covered = board.names.filter { it.place == NamePlace.Covered }.map { it.id }
            assertTrue(covered.isEmpty(), "$profile: under symbols $covered")

            val mapSizeDp = board.names.first().size * board.layout.fitDp
            val normalDp = mapSizeDp * 4f
            val capDp = mapSizeDp * 5.6f
            assertTrue(normalDp >= 9.35f, "$profile: small names at 4×: $normalDp")
            assertEquals(normalDp * 1.4f, capDp, 0.001f)
            assertTrue(capDp in 13f..15f, "$profile: manual zoom type size: $capDp")

            // The envelopes are largest before the cap. Every later envelope is contained in one of these.
            val ink = board.names.map { board.ink(it) }
            for (i in ink.indices) for (j in i + 1 until ink.size) {
                assertTrue(!ink[i].overlaps(ink[j]), "$profile: ${board.names[i].id} and ${board.names[j].id} overlap")
            }

            val steps = (340..800).toList()
            var lastDp = mapSizeDp * 3.4f
            for (step in steps + steps.asReversed()) {
                val zoom = step / 100f
                val scale = ProvinceLabelLayout.labelScale(zoom)
                val sizeDp = mapSizeDp * zoom * scale
                assertEquals(mapSizeDp * minOf(zoom, 5.6f), sizeDp, 0.001f, "$profile: type size at ${zoom}×")
                assertTrue(kotlin.math.abs(sizeDp - lastDp) <= 0.03f, "$profile: $lastDp to $sizeDp at $zoom")
                lastDp = sizeDp
                val visible = BoardInk.Rest(board.layout, units, emptyList(), board.names.map { it.copy(size = it.size * scale) })
                val touching = visible.touching(zoom)
                assertTrue(touching.isEmpty(), "$profile ${zoom}×: $touching")
            }
        }
    }
}
