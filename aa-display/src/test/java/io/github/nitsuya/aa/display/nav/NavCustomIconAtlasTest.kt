package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavCustomIconAtlasTest {

    @Test
    fun cellForTurnMapsAllEntriesInsideGridWithExpectedCoordinates() {
        for (type in NavTurnType.entries) {
            for (side in NavTurnSide.entries) {
                val cell = NavCustomIconAtlas.cellForTurn(type, side)
                assertTrue("Index out of range for $type/$side", cell.index in 0 until NavCustomIconAtlas.CELL_COUNT)
                assertEquals(cell.index % NavCustomIconAtlas.GRID_COLS, cell.col)
                assertEquals(cell.index / NavCustomIconAtlas.GRID_COLS, cell.row)
            }
        }

        assertEquals(0, NavCustomIconAtlas.cellForTurn(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED).index)
        assertEquals(1, NavCustomIconAtlas.cellForTurn(NavTurnType.TURN, NavTurnSide.LEFT).index)
        assertEquals(2, NavCustomIconAtlas.cellForTurn(NavTurnType.TURN, NavTurnSide.RIGHT).index)
        assertEquals(3, NavCustomIconAtlas.cellForTurn(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED).index)
        assertEquals(4, NavCustomIconAtlas.cellForTurn(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT).index)
        assertEquals(5, NavCustomIconAtlas.cellForTurn(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT).index)
        assertEquals(6, NavCustomIconAtlas.cellForTurn(NavTurnType.SHARP_TURN, NavTurnSide.LEFT).index)
        assertEquals(7, NavCustomIconAtlas.cellForTurn(NavTurnType.SHARP_TURN, NavTurnSide.RIGHT).index)
        assertEquals(8, NavCustomIconAtlas.cellForTurn(NavTurnType.FORK, NavTurnSide.LEFT).index)
        assertEquals(9, NavCustomIconAtlas.cellForTurn(NavTurnType.FORK, NavTurnSide.RIGHT).index)
        assertEquals(10, NavCustomIconAtlas.cellForTurn(NavTurnType.FORK, NavTurnSide.UNSPECIFIED).index)
        assertEquals(11, NavCustomIconAtlas.cellForTurn(NavTurnType.MERGE, NavTurnSide.UNSPECIFIED).index)
        assertEquals(12, NavCustomIconAtlas.cellForTurn(NavTurnType.OFF_RAMP, NavTurnSide.LEFT).index)
        assertEquals(13, NavCustomIconAtlas.cellForTurn(NavTurnType.OFF_RAMP, NavTurnSide.RIGHT).index)
        assertEquals(13, NavCustomIconAtlas.cellForTurn(NavTurnType.ON_RAMP, NavTurnSide.UNSPECIFIED).index)
        assertEquals(14, NavCustomIconAtlas.cellForTurn(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT, NavTurnSide.UNSPECIFIED).index)
        assertEquals(15, NavCustomIconAtlas.cellForTurn(NavTurnType.DESTINATION, NavTurnSide.UNSPECIFIED).index)
    }

    @Test
    fun effectiveCustomBitmapEnabledForcesOffWhenNoAtlasRegistered() {
        assertFalse(NavCustomIconAtlas.effectiveCustomBitmapEnabled(settingEnabled = false, hasRegisteredAtlas = false))
        assertFalse(NavCustomIconAtlas.effectiveCustomBitmapEnabled(settingEnabled = true, hasRegisteredAtlas = false))
        assertFalse(NavCustomIconAtlas.effectiveCustomBitmapEnabled(settingEnabled = false, hasRegisteredAtlas = true))
        assertTrue(NavCustomIconAtlas.effectiveCustomBitmapEnabled(settingEnabled = true, hasRegisteredAtlas = true))
    }
}
