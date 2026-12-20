package io.github.nitsuya.aa.display.util

internal enum class PowerPressAction {
    PASS_THROUGH,
    ENSURE_DISPLAY_ON_AND_PASS_THROUGH,
    TOGGLE_AND_CONSUME_IF_SUCCEEDED,
}

internal data class PowerPressEvent(
    val count: Int,
    val displayId: Int,
    val beganFromNonInteractive: Boolean,
)

internal object PowerPressPolicy {

    private const val DEFAULT_DISPLAY_ID = 0
    private const val INVALID_DISPLAY_ID = -1

    fun parsePowerPressArgs(
        args: Array<Any?>,
        nonInteractiveFallback: () -> Boolean,
    ): PowerPressEvent {
        return when {
            // Android 12-14: powerPress(long eventTime, int count, boolean beganFromNonInteractive)
            args.size >= 3 && args[1] is Int && args[2] is Boolean -> PowerPressEvent(
                count = args[1] as Int,
                displayId = DEFAULT_DISPLAY_ID,
                beganFromNonInteractive = args[2] as Boolean,
            )
            // Android 15-16: powerPress(long eventTime, int count, int displayId)
            args.size >= 3 && args[1] is Int && args[2] is Int -> PowerPressEvent(
                count = args[1] as Int,
                displayId = args[2] as Int,
                beganFromNonInteractive = nonInteractiveFallback(),
            )
            // Legacy interactive-first: powerPress(long eventTime, boolean interactive, int count)
            args.size >= 3 && args[1] is Boolean && args[2] is Int -> PowerPressEvent(
                count = args[2] as Int,
                displayId = DEFAULT_DISPLAY_ID,
                beganFromNonInteractive = !(args[1] as Boolean),
            )
            // 2-arg: powerPress(long eventTime, int count)
            args.size >= 2 && args[1] is Int -> PowerPressEvent(
                count = args[1] as Int,
                displayId = DEFAULT_DISPLAY_ID,
                beganFromNonInteractive = nonInteractiveFallback(),
            )
            else -> PowerPressEvent(
                count = (args.getOrNull(1) as? Int) ?: 1,
                displayId = DEFAULT_DISPLAY_ID,
                beganFromNonInteractive = nonInteractiveFallback(),
            )
        }
    }

    fun decideAction(event: PowerPressEvent): PowerPressAction {
        if (event.count != 1) return PowerPressAction.PASS_THROUGH
        if (event.displayId != DEFAULT_DISPLAY_ID && event.displayId != INVALID_DISPLAY_ID) {
            return PowerPressAction.PASS_THROUGH
        }
        return if (event.beganFromNonInteractive) {
            PowerPressAction.ENSURE_DISPLAY_ON_AND_PASS_THROUGH
        } else {
            PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED
        }
    }

    fun orderPhysicalDisplayIds(ids: LongArray, defaultPhysicalId: Long?): LongArray {
        return if (defaultPhysicalId != null && ids.contains(defaultPhysicalId)) {
            longArrayOf(defaultPhysicalId) + ids.filter { it != defaultPhysicalId }
        } else {
            ids
        }
    }
}
