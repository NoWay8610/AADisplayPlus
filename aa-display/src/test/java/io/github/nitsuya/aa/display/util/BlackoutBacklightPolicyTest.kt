package io.github.nitsuya.aa.display.util

import io.github.nitsuya.aa.display.nav.NavNotificationBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackoutBacklightPolicyTest {

    @Test
    fun `resolveBacklightTarget returns MIN_BACKLIGHT only when blackout is visible alone`() {
        assertEquals(
            BacklightTarget.MIN_BACKLIGHT,
            BlackoutBacklightPolicy.resolveBacklightTarget(
                blackoutOverlayVisible = true,
                imeActive = false,
                navSubDisplayVisible = false,
            ),
        )
        assertEquals(
            BacklightTarget.NORMAL,
            BlackoutBacklightPolicy.resolveBacklightTarget(
                blackoutOverlayVisible = true,
                imeActive = true,
                navSubDisplayVisible = false,
            ),
        )
        assertEquals(
            BacklightTarget.NORMAL,
            BlackoutBacklightPolicy.resolveBacklightTarget(
                blackoutOverlayVisible = true,
                imeActive = false,
                navSubDisplayVisible = true,
            ),
        )
        assertEquals(
            BacklightTarget.NORMAL,
            BlackoutBacklightPolicy.resolveBacklightTarget(
                blackoutOverlayVisible = false,
                imeActive = false,
                navSubDisplayVisible = false,
            ),
        )
    }

    @Test
    fun `resolveTemporaryBrightnessUpdate is idempotent`() {
        assertEquals(
            BlackoutBacklightPolicy.MIN_BACKLIGHT_BRIGHTNESS,
            BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(false, BacklightTarget.MIN_BACKLIGHT),
        )
        assertNull(
            BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(true, BacklightTarget.MIN_BACKLIGHT),
        )

        val restore = BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(true, BacklightTarget.NORMAL)
        assertTrue(restore != null && restore.isNaN())
        assertNull(
            BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(false, BacklightTarget.NORMAL),
        )
    }

    @Test
    fun `full lifecycle sequence toggles temporary backlight cleanly`() {
        var applied = false

        fun step(blackout: Boolean, ime: Boolean, navSub: Boolean): Float? {
            val target = BlackoutBacklightPolicy.resolveBacklightTarget(blackout, ime, navSub)
            val update = BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(applied, target)
            if (update != null) {
                applied = !update.isNaN()
            }
            return update
        }

        // Enter blackout
        assertEquals(0.0f, step(blackout = true, ime = false, navSub = false))
        assertTrue(applied)

        // Repeated blackout check does nothing
        assertNull(step(blackout = true, ime = false, navSub = false))

        // IME opens on phone -> restore normal backlight
        val imeOpen = step(blackout = false, ime = true, navSub = false)
        assertTrue(imeOpen != null && imeOpen.isNaN())
        assertEquals(false, applied)

        // IME closes -> blackout restored -> min backlight re-applied
        assertEquals(0.0f, step(blackout = true, ime = false, navSub = false))
        assertTrue(applied)

        // Nav sub-display opens -> restore normal backlight
        val navOpen = step(blackout = false, ime = false, navSub = true)
        assertTrue(navOpen != null && navOpen.isNaN())
        assertEquals(false, applied)

        // Nav sub-display closes -> blackout restored -> min backlight re-applied
        assertEquals(0.0f, step(blackout = true, ime = false, navSub = false))
        assertTrue(applied)

        // Power ON / destroy -> restore normal backlight
        val powerOn = step(blackout = false, ime = false, navSub = false)
        assertTrue(powerOn != null && powerOn.isNaN())
        assertEquals(false, applied)
    }

    @Test
    fun `backlight re-syncs only after IME backdrop is removed`() {
        var applied = false

        // While showBlackoutOverlay runs before removeImeBackdropOverlay(), imeActive is still true
        val duringBackdrop = BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(
            currentlyApplied = applied,
            target = BlackoutBacklightPolicy.resolveBacklightTarget(
                blackoutOverlayVisible = true,
                imeActive = true,
                navSubDisplayVisible = false,
            ),
        )
        assertNull(duringBackdrop)
        assertFalse(applied)

        // Immediately after removeImeBackdropOverlay(), imeActive is false -> 0.0f applied
        val afterBackdropRemoved = BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(
            currentlyApplied = applied,
            target = BlackoutBacklightPolicy.resolveBacklightTarget(
                blackoutOverlayVisible = true,
                imeActive = false,
                navSubDisplayVisible = false,
            ),
        )
        assertEquals(0.0f, afterBackdropRemoved)
        applied = true
        assertTrue(applied)
    }

    @Test
    fun `NavNotificationBus phone IME overlay suppression window behaves as expected`() {
        try {
            NavNotificationBus.clearPhoneImeOverlaySuppression()
            assertFalse(NavNotificationBus.isPhoneImeOverlaySuppressed(1_000L))

            NavNotificationBus.extendPhoneImeOverlaySuppression(1_000L, 4_000L)
            assertTrue(NavNotificationBus.isPhoneImeOverlaySuppressed(1_000L))
            assertTrue(NavNotificationBus.isPhoneImeOverlaySuppressed(4_999L))
            assertFalse(NavNotificationBus.isPhoneImeOverlaySuppressed(5_000L))

            // Shorter extend does not shrink existing window
            NavNotificationBus.extendPhoneImeOverlaySuppression(2_000L, 1_000L)
            assertTrue(NavNotificationBus.isPhoneImeOverlaySuppressed(4_999L))

            // set replaces window (e.g., settle window in finally block)
            NavNotificationBus.setPhoneImeOverlaySuppression(2_000L, 1_500L)
            assertTrue(NavNotificationBus.isPhoneImeOverlaySuppressed(3_499L))
            assertFalse(NavNotificationBus.isPhoneImeOverlaySuppressed(3_500L))

            NavNotificationBus.clearPhoneImeOverlaySuppression()
            assertFalse(NavNotificationBus.isPhoneImeOverlaySuppressed(2_000L))
        } finally {
            NavNotificationBus.clearPhoneImeOverlaySuppression()
        }
    }

    @Test
    fun `isRecentsBlockingPhoneIme detects recents activity type and class names`() {
        assertTrue(
            BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(
                topActivityType = BlackoutBacklightPolicy.ACTIVITY_TYPE_RECENTS,
                topActivityClassName = "com.some.launcher.CustomOverview",
            ),
        )
        assertTrue(
            BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(
                topActivityType = 0,
                topActivityClassName = "com.android.launcher3.quickstep.RecentsActivity",
            ),
        )
        assertTrue(
            BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(
                topActivityType = 0,
                topActivityClassName = "com.example.ui.Recents",
            ),
        )
        assertFalse(
            BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(
                topActivityType = 2,
                topActivityClassName = "com.teslacoilsw.launcher.NovaLauncher",
            ),
        )
        assertFalse(
            BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(
                topActivityType = 1,
                topActivityClassName = "jp.co.toyotaconnected.tlbsapp.activity.MainActivity",
            ),
        )
        assertFalse(
            BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(
                topActivityType = 0,
                topActivityClassName = null,
            ),
        )
    }
}
