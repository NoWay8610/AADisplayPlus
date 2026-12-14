package io.github.nitsuya.aa.display.nav

data class AtlasCell(
    val index: Int,
    val col: Int,
    val row: Int,
)

object NavCustomIconAtlas {
    const val GRID_COLS = 4
    const val GRID_ROWS = 4
    const val CELL_COUNT = GRID_COLS * GRID_ROWS
    const val CELL_SIZE_PX = 100
    const val ATLAS_SIZE_PX = GRID_COLS * CELL_SIZE_PX

    fun cellForTurn(turnType: NavTurnType, turnSide: NavTurnSide): AtlasCell {
        val index = when (turnType) {
            NavTurnType.STRAIGHT,
            NavTurnType.DEPART,
            NavTurnType.NAME_CHANGE,
            NavTurnType.UNKNOWN -> 0
            NavTurnType.TURN -> if (turnSide == NavTurnSide.LEFT) 1 else 2
            NavTurnType.U_TURN -> 3
            NavTurnType.SLIGHT_TURN -> if (turnSide == NavTurnSide.LEFT) 4 else 5
            NavTurnType.SHARP_TURN -> if (turnSide == NavTurnSide.LEFT) 6 else 7
            NavTurnType.FORK -> when (turnSide) {
                NavTurnSide.LEFT -> 8
                NavTurnSide.RIGHT -> 9
                NavTurnSide.UNSPECIFIED -> 10
            }
            NavTurnType.MERGE -> 11
            NavTurnType.OFF_RAMP -> if (turnSide == NavTurnSide.RIGHT) 13 else 12
            NavTurnType.ON_RAMP -> 13
            NavTurnType.ROUNDABOUT_ENTER,
            NavTurnType.ROUNDABOUT_EXIT,
            NavTurnType.ROUNDABOUT_ENTER_AND_EXIT -> 14
            NavTurnType.DESTINATION -> 15
        }
        return AtlasCell(
            index = index,
            col = index % GRID_COLS,
            row = index / GRID_COLS,
        )
    }

    fun effectiveCustomBitmapEnabled(settingEnabled: Boolean, hasRegisteredAtlas: Boolean): Boolean {
        return settingEnabled && hasRegisteredAtlas
    }
}
