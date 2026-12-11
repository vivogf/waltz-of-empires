package io.github.ray.greatpowers.shared.map

import kotlin.test.Test
import kotlin.test.assertEquals

/** The table around the game map: its wood-grain tile costs one build per process, not one per game open. */
class MapTableTest {
    @Test
    fun theGrainTileIsBuiltOncePerProcess() {
        // Each game open makes a new MapTable; only the first one in the process may build the tile.
        repeat(3) { MapTable() }
        val after = MapTable.grainBuilds
        repeat(3) { MapTable() }
        assertEquals(1, after, "grain tile builds for three tables")
        assertEquals(1, MapTable.grainBuilds, "grain tile builds for six tables")
    }
}
