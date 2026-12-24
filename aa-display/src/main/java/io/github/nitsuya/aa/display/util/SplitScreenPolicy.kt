package io.github.nitsuya.aa.display.util

enum class SplitPaneSide(val configValue: String) {
    LEFT("left"),
    RIGHT("right");

    companion object {
        fun fromConfig(raw: String?): SplitPaneSide = when (raw?.trim()?.lowercase()) {
            "right" -> RIGHT
            else -> LEFT
        }
    }
}

object SplitScreenPolicy {
    const val PRIMARY_SLOT = 0
    const val SECONDARY_SLOT = 1
    const val SECONDARY_WIDTH_PERCENT = 30
    const val TARGET_PHONE_WIDTH_DP = 360
    const val MIN_SECONDARY_DPI = 120

    fun computeSecondaryPaneWidthPx(containerWidthPx: Int, dividerWidthPx: Int): Int {
        val usable = (containerWidthPx - dividerWidthPx.coerceAtLeast(0)).coerceAtLeast(0)
        return (usable * SECONDARY_WIDTH_PERCENT) / 100
    }

    fun isSplitFeatureActive(pseudoSplitEnabled: Boolean, mediaBarEnabled: Boolean): Boolean {
        return pseudoSplitEnabled && mediaBarEnabled
    }

    fun computeSecondaryDpi(widthPx: Int, baseDpi: Int): Int {
        if (widthPx <= 0) return baseDpi.coerceAtLeast(MIN_SECONDARY_DPI)
        val scaled = (widthPx * 160) / TARGET_PHONE_WIDTH_DP
        return minOf(baseDpi, scaled).coerceAtLeast(MIN_SECONDARY_DPI)
    }

    fun resolveTargetMediaPackage(activePackageName: String?, lastKnownPackageName: String?): String? {
        return activePackageName?.takeIf { it.isNotBlank() }
            ?: lastKnownPackageName?.takeIf { it.isNotBlank() }
    }

    fun resolveBackKeySlot(splitEnabled: Boolean, activeSlot: Int, secondaryDisplayId: Int): Int {
        return if (splitEnabled && activeSlot == SECONDARY_SLOT && secondaryDisplayId > 0) {
            SECONDARY_SLOT
        } else {
            PRIMARY_SLOT
        }
    }
}
