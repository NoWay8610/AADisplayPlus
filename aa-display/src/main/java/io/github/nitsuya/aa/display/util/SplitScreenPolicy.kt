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

enum class SysbarButton {
    SPLIT,
    BACK,
    RECENT,
    HOME,
}

enum class SysbarButtonOrder(
    val configValue: String,
    private val topToBottom: List<SysbarButton>,
) {
    SPLIT_BACK_RECENT_HOME(
        configValue = "split_back_recent_home",
        topToBottom = listOf(SysbarButton.SPLIT, SysbarButton.BACK, SysbarButton.RECENT, SysbarButton.HOME),
    ),
    SPLIT_BACK_HOME_RECENT(
        configValue = "split_back_home_recent",
        topToBottom = listOf(SysbarButton.SPLIT, SysbarButton.BACK, SysbarButton.HOME, SysbarButton.RECENT),
    ),
    SPLIT_RECENT_HOME_BACK(
        configValue = "split_recent_home_back",
        topToBottom = listOf(SysbarButton.SPLIT, SysbarButton.RECENT, SysbarButton.HOME, SysbarButton.BACK),
    );

    fun topToBottomButtons(splitFeatureActive: Boolean): List<SysbarButton> {
        return if (splitFeatureActive) topToBottom else topToBottom.filter { it != SysbarButton.SPLIT }
    }

    fun bottomToTopButtons(splitFeatureActive: Boolean): List<SysbarButton> {
        return topToBottomButtons(splitFeatureActive).asReversed()
    }

    companion object {
        fun fromConfig(raw: String?): SysbarButtonOrder {
            val normalized = raw?.trim()
            return entries.firstOrNull { it.configValue.equals(normalized, ignoreCase = true) }
                ?: SPLIT_BACK_RECENT_HOME
        }
    }
}

data class SecondaryOpenResolution(
    val canOpen: Boolean,
    val packageToLaunch: String?,
    val locksUserControl: Boolean,
)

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

    fun isSplitFeatureActive(pseudoSplitEnabled: Boolean, mediaBarEnabled: Boolean = false): Boolean {
        return pseudoSplitEnabled
    }

    fun shouldRestoreSplitOnStart(
        pseudoSplitFeatureActive: Boolean,
        rememberSplitState: Boolean,
        lastSplitEnabled: Boolean,
    ): Boolean {
        return pseudoSplitFeatureActive && rememberSplitState && lastSplitEnabled
    }

    fun resolveMainPaneDisplayId(
        splitEnabled: Boolean,
        splitSwapped: Boolean,
        primaryDisplayId: Int,
        secondaryDisplayId: Int,
    ): Int {
        return if (splitEnabled && splitSwapped && secondaryDisplayId > 0) {
            secondaryDisplayId
        } else {
            primaryDisplayId
        }
    }

    fun shouldAutoSyncMediaToSecondary(
        pseudoSplitFeatureActive: Boolean,
        secondaryDisplayId: Int,
        secondaryUserControlled: Boolean,
    ): Boolean {
        return pseudoSplitFeatureActive && secondaryDisplayId > 0 && !secondaryUserControlled
    }

    fun resolveSecondaryOpenTarget(
        secondaryUserControlled: Boolean,
        activeMediaPackage: String?,
        lastKnownMediaPackage: String?,
        homePackage: String?,
    ): SecondaryOpenResolution {
        if (secondaryUserControlled) {
            return SecondaryOpenResolution(canOpen = true, packageToLaunch = null, locksUserControl = true)
        }
        val mediaPkg = resolveTargetMediaPackage(activeMediaPackage, lastKnownMediaPackage)
        if (mediaPkg != null) {
            return SecondaryOpenResolution(canOpen = true, packageToLaunch = mediaPkg, locksUserControl = false)
        }
        val fallbackHome = homePackage?.trim()?.takeIf { it.isNotEmpty() }
        if (fallbackHome != null) {
            return SecondaryOpenResolution(canOpen = true, packageToLaunch = fallbackHome, locksUserControl = true)
        }
        return SecondaryOpenResolution(canOpen = false, packageToLaunch = null, locksUserControl = false)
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

    fun canSwapMainAndSub(
        pseudoSplitFeatureActive: Boolean,
        splitEnabled: Boolean,
        secondaryDisplayId: Int,
    ): Boolean {
        return pseudoSplitFeatureActive && splitEnabled && secondaryDisplayId > 0
    }

    fun isPrimaryInSubSlot(splitEnabled: Boolean, splitSwapped: Boolean): Boolean {
        return splitEnabled && splitSwapped
    }

    fun isSecondaryInSubSlot(splitEnabled: Boolean, splitSwapped: Boolean): Boolean {
        return !splitEnabled || !splitSwapped
    }

    fun computePaneDpi(widthPx: Int, baseDpi: Int, isSubPane: Boolean): Int {
        return if (isSubPane) computeSecondaryDpi(widthPx, baseDpi) else baseDpi
    }

    fun activeSlotAfterSwap(splitSwapped: Boolean): Int {
        return if (splitSwapped) SECONDARY_SLOT else PRIMARY_SLOT
    }
}
