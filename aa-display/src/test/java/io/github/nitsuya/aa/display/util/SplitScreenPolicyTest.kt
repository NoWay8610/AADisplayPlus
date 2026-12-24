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
    fun isSplitFeatureActiveRequiresBothPseudoSplitAndMediaBar() {
        assertTrue(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = true, mediaBarEnabled = true))
        assertFalse(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = true, mediaBarEnabled = false))
        assertFalse(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = false, mediaBarEnabled = true))
        assertFalse(SplitScreenPolicy.isSplitFeatureActive(pseudoSplitEnabled = false, mediaBarEnabled = false))
    }
}
