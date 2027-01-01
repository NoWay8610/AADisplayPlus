package io.github.nitsuya.aa.display.util

internal enum class BacklightTarget {
    NORMAL,
    MIN_BACKLIGHT,
}

/**
 * Pure policy for temporary LCD backlight override while the blackout overlay is active.
 * Keeps DisplayPowerController in state=ON so touch double-tap continues to work on LCD panels.
 */
internal object BlackoutBacklightPolicy {
    const val MIN_BACKLIGHT_BRIGHTNESS = 0.0f
    const val RESTORE_BACKLIGHT_BRIGHTNESS = Float.NaN
    const val ACTIVITY_TYPE_RECENTS = 3

    fun isRecentsBlockingPhoneIme(
        topActivityType: Int,
        topActivityClassName: String?,
    ): Boolean {
        if (topActivityType == ACTIVITY_TYPE_RECENTS) return true
        val cls = topActivityClassName ?: return false
        return cls.contains("RecentsActivity", ignoreCase = true) ||
            cls.endsWith(".Recents", ignoreCase = true)
    }

    fun resolveBacklightTarget(
        blackoutOverlayVisible: Boolean,
        imeActive: Boolean,
        navSubDisplayVisible: Boolean,
    ): BacklightTarget {
        return if (blackoutOverlayVisible && !imeActive && !navSubDisplayVisible) {
            BacklightTarget.MIN_BACKLIGHT
        } else {
            BacklightTarget.NORMAL
        }
    }

    /**
     * Returns the value to pass to DisplayManager.setTemporaryBrightness,
     * or null when no update is needed (already in the desired state).
     */
    fun resolveTemporaryBrightnessUpdate(
        currentlyApplied: Boolean,
        target: BacklightTarget,
    ): Float? {
        return when {
            target == BacklightTarget.MIN_BACKLIGHT && !currentlyApplied -> MIN_BACKLIGHT_BRIGHTNESS
            target == BacklightTarget.NORMAL && currentlyApplied -> RESTORE_BACKLIGHT_BRIGHTNESS
            else -> null
        }
    }
}
