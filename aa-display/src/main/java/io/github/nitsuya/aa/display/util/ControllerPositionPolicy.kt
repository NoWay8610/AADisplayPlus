package io.github.nitsuya.aa.display.util

data class ControllerPosition(
    val snapRight: Boolean,
    val y: Int,
    val viewWidth: Int = 0,
)

data class ControllerPanelState(
    val displayActive: Boolean,
    val connected: Boolean,
    val disconnectType: Int,
    val remainingDestroySec: Int,
    val screenOffEnabled: Boolean,
    val delayDestroyEnabled: Boolean,
    val mirrorVisible: Boolean,
) {
    companion object {
        val INACTIVE = ControllerPanelState(
            displayActive = false,
            connected = false,
            disconnectType = ControllerPositionPolicy.DISCONNECT_DELAY_EXIT,
            remainingDestroySec = -1,
            screenOffEnabled = false,
            delayDestroyEnabled = false,
            mirrorVisible = false,
        )
    }
}

object ControllerPositionPolicy {
    const val DISCONNECT_DELAY_EXIT = 1
    const val DISCONNECT_SUSPEND = 2

    const val ACTION_EXTINGUISH = 1
    const val ACTION_TOGGLE_DISCONNECT_TYPE = 2
    const val ACTION_CANCEL_DESTROY_TIMER = 3
    const val ACTION_EXIT_DISPLAY = 4
    const val ACTION_SHOW_MIRROR = 5

    private const val FLAG_SCREEN_OFF = 1 shl 0
    private const val FLAG_DELAY_DESTROY = 1 shl 1
    private const val FLAG_MIRROR_VISIBLE = 1 shl 2

    fun encodeControllerState(state: ControllerPanelState): IntArray {
        var flags = 0
        if (state.screenOffEnabled) flags = flags or FLAG_SCREEN_OFF
        if (state.delayDestroyEnabled) flags = flags or FLAG_DELAY_DESTROY
        if (state.mirrorVisible) flags = flags or FLAG_MIRROR_VISIBLE
        return intArrayOf(
            if (state.displayActive) 1 else 0,
            if (state.connected) 1 else 0,
            state.disconnectType,
            state.remainingDestroySec,
            flags,
        )
    }

    fun decodeControllerState(raw: IntArray?): ControllerPanelState {
        if (raw == null || raw.size < 5) return ControllerPanelState.INACTIVE
        val flags = raw[4]
        return ControllerPanelState(
            displayActive = raw[0] != 0,
            connected = raw[1] != 0,
            disconnectType = raw[2],
            remainingDestroySec = raw[3],
            screenOffEnabled = (flags and FLAG_SCREEN_OFF) != 0,
            delayDestroyEnabled = (flags and FLAG_DELAY_DESTROY) != 0,
            mirrorVisible = (flags and FLAG_MIRROR_VISIBLE) != 0,
        )
    }

    fun serialize(pos: ControllerPosition): String =
        "${if (pos.snapRight) "R" else "L"},${pos.y.coerceAtLeast(0)},${pos.viewWidth.coerceAtLeast(0)}"

    fun parse(raw: String?): ControllerPosition? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val parts = text.split(',')
        if (parts.size != 2 && parts.size != 3) return null
        val snapRight = when (parts[0]) {
            "R" -> true
            "L" -> false
            else -> return null
        }
        val y = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        val viewWidth = if (parts.size == 3) {
            parts[2].toIntOrNull()?.takeIf { it >= 0 } ?: return null
        } else {
            0
        }
        return ControllerPosition(
            snapRight = snapRight,
            y = y,
            viewWidth = viewWidth,
        )
    }

    fun computeSnappedPosition(
        rawX: Float,
        currentY: Int,
        viewWidth: Int,
        viewHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): ControllerPosition {
        val snapRight = rawX > (displayWidth / 2f)
        val maxY = (displayHeight - viewHeight.coerceAtLeast(0)).coerceAtLeast(0)
        val clampedY = currentY.coerceIn(0, maxY)
        return ControllerPosition(
            snapRight = snapRight,
            y = clampedY,
            viewWidth = viewWidth.coerceAtLeast(0),
        )
    }

    fun resolveLayoutXY(
        pos: ControllerPosition?,
        viewWidth: Int,
        viewHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
    ): Pair<Int, Int> {
        if (pos == null) return 0 to 0
        val effectiveWidth = if (viewWidth > 0) viewWidth else pos.viewWidth
        val x = if (pos.snapRight) (displayWidth - effectiveWidth).coerceAtLeast(0) else 0
        val maxY = (displayHeight - viewHeight.coerceAtLeast(0)).coerceAtLeast(0)
        val y = pos.y.coerceIn(0, maxY)
        return x to y
    }

    fun shouldSwitchLauncherOnReconnect(
        isSecondary: Boolean,
        previousLauncher: String?,
        updatedLauncher: String?,
    ): Boolean = !isSecondary && previousLauncher != updatedLauncher
}
