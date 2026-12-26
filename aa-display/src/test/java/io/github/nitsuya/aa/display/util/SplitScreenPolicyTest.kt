package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SplitScreenPolicyTest {

    @Test
    fun computeSecondaryDpiScalesToTargetPhoneWidthAndClamps() {
        // 1280x720 -> ~354px left pane: 354 * 160 / 360 = 157
        assertEquals(157, SplitScreenPolicy.computeSecondaryDpi(widthPx = 354, baseDpi = 240))
        // When baseDpi is already lower than scaled value, keep baseDpi
        assertEquals(140, SplitScreenPolicy.computeSecondaryDpi(widthPx = 354, baseDpi = 140))
        // 1920x720 -> ~546px left pane: 546 * 160 / 360 = 242 -> capped by baseDpi 200
        assertEquals(200, SplitScreenPolicy.computeSecondaryDpi(widthPx = 546, baseDpi = 200))
        // Very narrow pane clamps to MIN_SECONDARY_DPI
        assertEquals(SplitScreenPolicy.MIN_SECONDARY_DPI, SplitScreenPolicy.computeSecondaryDpi(widthPx = 180, baseDpi = 240))
        // Non-positive width falls back to baseDpi (clamped to min)
        assertEquals(213, SplitScreenPolicy.computeSecondaryDpi(widthPx = 0, baseDpi = 213))
        assertEquals(SplitScreenPolicy.MIN_SECONDARY_DPI, SplitScreenPolicy.computeSecondaryDpi(widthPx = -10, baseDpi = 100))
    }

    @Test
    fun resolveTargetMediaPackagePrefersActiveThenLastKnown() {
        assertEquals(
            "com.google.android.apps.youtube.music",
            SplitScreenPolicy.resolveTargetMediaPackage(
                activePackageName = "com.google.android.apps.youtube.music",
                lastKnownPackageName = "com.spotify.music",
            ),
        )
        assertEquals(
            "com.spotify.music",
            SplitScreenPolicy.resolveTargetMediaPackage(
                activePackageName = null,
                lastKnownPackageName = "com.spotify.music",
            ),
        )
        assertEquals(
            "com.spotify.music",
            SplitScreenPolicy.resolveTargetMediaPackage(
                activePackageName = "   ",
                lastKnownPackageName = "com.spotify.music",
            ),
        )
        assertNull(SplitScreenPolicy.resolveTargetMediaPackage(activePackageName = "", lastKnownPackageName = null))
    }

    @Test
    fun resolveBackKeySlotRoutesOnlyWhenSplitAndSecondaryActiveWithValidDisplay() {
        assertEquals(
            SplitScreenPolicy.PRIMARY_SLOT,
            SplitScreenPolicy.resolveBackKeySlot(splitEnabled = false, activeSlot = SplitScreenPolicy.SECONDARY_SLOT, secondaryDisplayId = 9),
        )
        assertEquals(
            SplitScreenPolicy.PRIMARY_SLOT,
            SplitScreenPolicy.resolveBackKeySlot(splitEnabled = true, activeSlot = SplitScreenPolicy.PRIMARY_SLOT, secondaryDisplayId = 9),
        )
        assertEquals(
            SplitScreenPolicy.PRIMARY_SLOT,
            SplitScreenPolicy.resolveBackKeySlot(splitEnabled = true, activeSlot = SplitScreenPolicy.SECONDARY_SLOT, secondaryDisplayId = 0),
        )
        assertEquals(
            SplitScreenPolicy.PRIMARY_SLOT,
            SplitScreenPolicy.resolveBackKeySlot(splitEnabled = true, activeSlot = SplitScreenPolicy.SECONDARY_SLOT, secondaryDisplayId = -1),
        )
        assertEquals(
            SplitScreenPolicy.SECONDARY_SLOT,
            SplitScreenPolicy.resolveBackKeySlot(splitEnabled = true, activeSlot = SplitScreenPolicy.SECONDARY_SLOT, secondaryDisplayId = 9),
        )
    }

    @Test
    fun splitPaneSideParsesConfigWithLeftDefault() {
        assertEquals(SplitPaneSide.LEFT, SplitPaneSide.fromConfig("left"))
        assertEquals(SplitPaneSide.RIGHT, SplitPaneSide.fromConfig("right"))
        assertEquals(SplitPaneSide.RIGHT, SplitPaneSide.fromConfig("RIGHT"))
        assertEquals(SplitPaneSide.RIGHT, SplitPaneSide.fromConfig("  right  "))
        assertEquals(SplitPaneSide.LEFT, SplitPaneSide.fromConfig(null))
        assertEquals(SplitPaneSide.LEFT, SplitPaneSide.fromConfig(""))
        assertEquals(SplitPaneSide.LEFT, SplitPaneSide.fromConfig("center"))
    }

    @Test
    fun computeSecondaryPaneWidthPxUsesThirtyPercentOfUsableWidth() {
        assertEquals(383, SplitScreenPolicy.computeSecondaryPaneWidthPx(containerWidthPx = 1280, dividerWidthPx = 2))
        assertEquals(384, SplitScreenPolicy.computeSecondaryPaneWidthPx(containerWidthPx = 1280, dividerWidthPx = 0))
        assertEquals(384, SplitScreenPolicy.computeSecondaryPaneWidthPx(containerWidthPx = 1280, dividerWidthPx = -5))
        assertEquals(0, SplitScreenPolicy.computeSecondaryPaneWidthPx(containerWidthPx = 0, dividerWidthPx = 2))
        assertEquals(0, SplitScreenPolicy.computeSecondaryPaneWidthPx(containerWidthPx = 2, dividerWidthPx = 10))
    }

    @Test
    fun isSplitFeatureActiveDependsOnlyOnPseudoSplitEnabled() {
        assertTrue(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = true, mediaBarEnabled = true))
        assertTrue(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = true, mediaBarEnabled = false))
        assertTrue(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = true))
        assertFalse(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = false, mediaBarEnabled = true))
        assertFalse(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = false, mediaBarEnabled = false))
    }

    @Test
    fun canSwapMainAndSubRequiresActiveFeatureSplitEnabledAndValidSecondaryDisplay() {
        assertTrue(
            SplitScreenPolicy.canSwapMainAndSub(
                pseudoSplitFeatureActive = true,
                splitEnabled = true,
                secondaryDisplayId = 9,
            ),
        )
        assertFalse(
            SplitScreenPolicy.canSwapMainAndSub(
                pseudoSplitFeatureActive = false,
                splitEnabled = true,
                secondaryDisplayId = 9,
            ),
        )
        assertFalse(
            SplitScreenPolicy.canSwapMainAndSub(
                pseudoSplitFeatureActive = true,
                splitEnabled = false,
                secondaryDisplayId = 9,
            ),
        )
        assertFalse(
            SplitScreenPolicy.canSwapMainAndSub(
                pseudoSplitFeatureActive = true,
                splitEnabled = true,
                secondaryDisplayId = 0,
            ),
        )
        assertFalse(
            SplitScreenPolicy.canSwapMainAndSub(
                pseudoSplitFeatureActive = true,
                splitEnabled = true,
                secondaryDisplayId = -1,
            ),
        )
    }

    @Test
    fun paneSlotPlacementReflectsSplitEnabledAndSwappedState() {
        assertFalse(SplitScreenPolicy.isPrimaryInSubSlot(splitEnabled = false, splitSwapped = false))
        assertFalse(SplitScreenPolicy.isPrimaryInSubSlot(splitEnabled = false, splitSwapped = true))
        assertFalse(SplitScreenPolicy.isPrimaryInSubSlot(splitEnabled = true, splitSwapped = false))
        assertTrue(SplitScreenPolicy.isPrimaryInSubSlot(splitEnabled = true, splitSwapped = true))

        assertTrue(SplitScreenPolicy.isSecondaryInSubSlot(splitEnabled = false, splitSwapped = false))
        assertTrue(SplitScreenPolicy.isSecondaryInSubSlot(splitEnabled = false, splitSwapped = true))
        assertTrue(SplitScreenPolicy.isSecondaryInSubSlot(splitEnabled = true, splitSwapped = false))
        assertFalse(SplitScreenPolicy.isSecondaryInSubSlot(splitEnabled = true, splitSwapped = true))
    }

    @Test
    fun computePaneDpiScalesOnlyForSubPane() {
        assertEquals(157, SplitScreenPolicy.computePaneDpi(widthPx = 354, baseDpi = 240, isSubPane = true))
        assertEquals(240, SplitScreenPolicy.computePaneDpi(widthPx = 354, baseDpi = 240, isSubPane = false))
        assertEquals(200, SplitScreenPolicy.computePaneDpi(widthPx = 924, baseDpi = 200, isSubPane = false))
    }

    @Test
    fun activeSlotAfterSwapFocusesMainPane() {
        assertEquals(SplitScreenPolicy.SECONDARY_SLOT, SplitScreenPolicy.activeSlotAfterSwap(splitSwapped = true))
        assertEquals(SplitScreenPolicy.PRIMARY_SLOT, SplitScreenPolicy.activeSlotAfterSwap(splitSwapped = false))
    }

    @Test
    fun sysbarButtonOrderParsesAndOrdersTopAndBottomProperly() {
        assertEquals(
            SysbarButtonOrder.SPLIT_BACK_RECENT_HOME,
            SysbarButtonOrder.fromConfig(null),
        )
        assertEquals(
            SysbarButtonOrder.SPLIT_BACK_RECENT_HOME,
            SysbarButtonOrder.fromConfig("unknown"),
        )
        assertEquals(
            SysbarButtonOrder.SPLIT_BACK_HOME_RECENT,
            SysbarButtonOrder.fromConfig("SPLIT_BACK_HOME_RECENT"),
        )
        assertEquals(
            SysbarButtonOrder.SPLIT_RECENT_HOME_BACK,
            SysbarButtonOrder.fromConfig("  split_recent_home_back  "),
        )

        assertEquals(
            listOf(SysbarButton.SPLIT, SysbarButton.BACK, SysbarButton.RECENT, SysbarButton.HOME),
            SysbarButtonOrder.SPLIT_BACK_RECENT_HOME.topToBottomButtons(splitFeatureActive = true),
        )
        assertEquals(
            listOf(SysbarButton.HOME, SysbarButton.RECENT, SysbarButton.BACK, SysbarButton.SPLIT),
            SysbarButtonOrder.SPLIT_BACK_RECENT_HOME.bottomToTopButtons(splitFeatureActive = true),
        )
        assertEquals(
            listOf(SysbarButton.BACK, SysbarButton.RECENT, SysbarButton.HOME),
            SysbarButtonOrder.SPLIT_BACK_RECENT_HOME.topToBottomButtons(splitFeatureActive = false),
        )
        assertEquals(
            listOf(SysbarButton.HOME, SysbarButton.RECENT, SysbarButton.BACK),
            SysbarButtonOrder.SPLIT_BACK_RECENT_HOME.bottomToTopButtons(splitFeatureActive = false),
        )

        assertEquals(
            listOf(SysbarButton.SPLIT, SysbarButton.BACK, SysbarButton.HOME, SysbarButton.RECENT),
            SysbarButtonOrder.SPLIT_BACK_HOME_RECENT.topToBottomButtons(splitFeatureActive = true),
        )
        assertEquals(
            listOf(SysbarButton.RECENT, SysbarButton.HOME, SysbarButton.BACK),
            SysbarButtonOrder.SPLIT_BACK_HOME_RECENT.bottomToTopButtons(splitFeatureActive = false),
        )

        assertEquals(
            listOf(SysbarButton.SPLIT, SysbarButton.RECENT, SysbarButton.HOME, SysbarButton.BACK),
            SysbarButtonOrder.SPLIT_RECENT_HOME_BACK.topToBottomButtons(splitFeatureActive = true),
        )
        assertEquals(
            listOf(SysbarButton.BACK, SysbarButton.HOME, SysbarButton.RECENT),
            SysbarButtonOrder.SPLIT_RECENT_HOME_BACK.bottomToTopButtons(splitFeatureActive = false),
        )
    }

    @Test
    fun resolveMainPaneDisplayIdSwitchesToSecondaryOnlyWhenSplitAndSwapped() {
        assertEquals(8, SplitScreenPolicy.resolveMainPaneDisplayId(splitEnabled = false, splitSwapped = false, primaryDisplayId = 8, secondaryDisplayId = 9))
        assertEquals(8, SplitScreenPolicy.resolveMainPaneDisplayId(splitEnabled = false, splitSwapped = true, primaryDisplayId = 8, secondaryDisplayId = 9))
        assertEquals(8, SplitScreenPolicy.resolveMainPaneDisplayId(splitEnabled = true, splitSwapped = false, primaryDisplayId = 8, secondaryDisplayId = 9))
        assertEquals(8, SplitScreenPolicy.resolveMainPaneDisplayId(splitEnabled = true, splitSwapped = true, primaryDisplayId = 8, secondaryDisplayId = 0))
        assertEquals(9, SplitScreenPolicy.resolveMainPaneDisplayId(splitEnabled = true, splitSwapped = true, primaryDisplayId = 8, secondaryDisplayId = 9))
    }

    @Test
    fun shouldAutoSyncMediaToSecondaryRespectsUserControlLock() {
        assertTrue(SplitScreenPolicy.shouldAutoSyncMediaToSecondary(pseudoSplitFeatureActive = true, secondaryDisplayId = 9, secondaryUserControlled = false))
        assertFalse(SplitScreenPolicy.shouldAutoSyncMediaToSecondary(pseudoSplitFeatureActive = true, secondaryDisplayId = 9, secondaryUserControlled = true))
        assertFalse(SplitScreenPolicy.shouldAutoSyncMediaToSecondary(pseudoSplitFeatureActive = true, secondaryDisplayId = 0, secondaryUserControlled = false))
        assertFalse(SplitScreenPolicy.shouldAutoSyncMediaToSecondary(pseudoSplitFeatureActive = false, secondaryDisplayId = 9, secondaryUserControlled = false))
    }

    @Test
    fun resolveSecondaryOpenTargetHandlesStickyUserAppMediaAndHomeFallback() {
        // Already user-controlled: keep current secondary app without overwriting
        val locked = SplitScreenPolicy.resolveSecondaryOpenTarget(
            secondaryUserControlled = true,
            activeMediaPackage = "com.spotify.music",
            lastKnownMediaPackage = null,
            homePackage = "com.example.home",
        )
        assertEquals(SecondaryOpenResolution(canOpen = true, packageToLaunch = null, locksUserControl = true), locked)

        // Not locked and media available: open media without locking user control
        val media = SplitScreenPolicy.resolveSecondaryOpenTarget(
            secondaryUserControlled = false,
            activeMediaPackage = "com.spotify.music",
            lastKnownMediaPackage = null,
            homePackage = "com.example.home",
        )
        assertEquals(SecondaryOpenResolution(canOpen = true, packageToLaunch = "com.spotify.music", locksUserControl = false), media)

        // Not locked and no media: fall back to home package and lock user control
        val homeFallback = SplitScreenPolicy.resolveSecondaryOpenTarget(
            secondaryUserControlled = false,
            activeMediaPackage = null,
            lastKnownMediaPackage = "   ",
            homePackage = "com.example.home",
        )
        assertEquals(SecondaryOpenResolution(canOpen = true, packageToLaunch = "com.example.home", locksUserControl = true), homeFallback)

        // Neither media nor home configured
        val empty = SplitScreenPolicy.resolveSecondaryOpenTarget(
            secondaryUserControlled = false,
            activeMediaPackage = null,
            lastKnownMediaPackage = null,
            homePackage = " ",
        )
        assertEquals(SecondaryOpenResolution(canOpen = false, packageToLaunch = null, locksUserControl = false), empty)
    }

    @Test
    fun shouldRestoreSplitOnStartRequiresFeatureRememberSettingAndSavedState() {
        assertTrue(
            SplitScreenPolicy.shouldRestoreSplitOnStart(
                pseudoSplitFeatureActive = true,
                rememberSplitState = true,
                lastSplitEnabled = true,
            ),
        )
        assertFalse(
            SplitScreenPolicy.shouldRestoreSplitOnStart(
                pseudoSplitFeatureActive = false,
                rememberSplitState = true,
                lastSplitEnabled = true,
            ),
        )
        assertFalse(
            SplitScreenPolicy.shouldRestoreSplitOnStart(
                pseudoSplitFeatureActive = true,
                rememberSplitState = false,
                lastSplitEnabled = true,
            ),
        )
        assertFalse(
            SplitScreenPolicy.shouldRestoreSplitOnStart(
                pseudoSplitFeatureActive = true,
                rememberSplitState = true,
                lastSplitEnabled = false,
            ),
        )
        assertFalse(
            SplitScreenPolicy.shouldRestoreSplitOnStart(
                pseudoSplitFeatureActive = false,
                rememberSplitState = false,
                lastSplitEnabled = false,
            ),
        )
    }
}
