package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerPositionPolicyTest {
    @Test
    fun serializeAndParseRoundTripLeftAndRight() {
        val left = ControllerPosition(snapRight = false, y = 240, viewWidth = 112)
        val right = ControllerPosition(snapRight = true, y = 800, viewWidth = 96)

        assertEquals("L,240,112", ControllerPositionPolicy.serialize(left))
        assertEquals(left, ControllerPositionPolicy.parse(ControllerPositionPolicy.serialize(left)))

        assertEquals("R,800,96", ControllerPositionPolicy.serialize(right))
        assertEquals(right, ControllerPositionPolicy.parse(ControllerPositionPolicy.serialize(right)))
    }

    @Test
    fun parseAcceptsTwoPartMinimalFormat() {
        assertEquals(
            ControllerPosition(snapRight = true, y = 512, viewWidth = 0),
            ControllerPositionPolicy.parse("R,512"),
        )
        assertEquals(
            ControllerPosition(snapRight = false, y = 0, viewWidth = 0),
            ControllerPositionPolicy.parse(" L,0 "),
        )
    }

    @Test
    fun parseRejectsInvalidInputs() {
        assertNull(ControllerPositionPolicy.parse(null))
        assertNull(ControllerPositionPolicy.parse(""))
        assertNull(ControllerPositionPolicy.parse("   "))
        assertNull(ControllerPositionPolicy.parse("C,100,50"))
        assertNull(ControllerPositionPolicy.parse("L,-1,50"))
        assertNull(ControllerPositionPolicy.parse("R,100,-10"))
        assertNull(ControllerPositionPolicy.parse("R,abc,10"))
        assertNull(ControllerPositionPolicy.parse("R"))
        assertNull(ControllerPositionPolicy.parse("R,10,20,30"))
    }

    @Test
    fun computeSnappedPositionSnapsLeftOrRightAndClampsY() {
        val right = ControllerPositionPolicy.computeSnappedPosition(
            rawX = 600f,
            currentY = 2500,
            viewWidth = 100,
            viewHeight = 120,
            displayWidth = 1080,
            displayHeight = 2340,
        )
        assertEquals(ControllerPosition(snapRight = true, y = 2220, viewWidth = 100), right)

        val left = ControllerPositionPolicy.computeSnappedPosition(
            rawX = 540f,
            currentY = -50,
            viewWidth = 100,
            viewHeight = 120,
            displayWidth = 1080,
            displayHeight = 2340,
        )
        assertEquals(ControllerPosition(snapRight = false, y = 0, viewWidth = 100), left)
    }

    @Test
    fun resolveLayoutXYHandlesNullRightEdgeRealignmentAndClamping() {
        assertEquals(
            0 to 0,
            ControllerPositionPolicy.resolveLayoutXY(
                pos = null,
                viewWidth = 100,
                viewHeight = 100,
                displayWidth = 1080,
                displayHeight = 2340,
            ),
        )

        val rightSaved = ControllerPosition(snapRight = true, y = 2300, viewWidth = 90)
        assertEquals(
            990 to 2300,
            ControllerPositionPolicy.resolveLayoutXY(
                pos = rightSaved,
                viewWidth = 0,
                viewHeight = 0,
                displayWidth = 1080,
                displayHeight = 2340,
            ),
        )
        assertEquals(
            960 to 2220,
            ControllerPositionPolicy.resolveLayoutXY(
                pos = rightSaved,
                viewWidth = 120,
                viewHeight = 120,
                displayWidth = 1080,
                displayHeight = 2340,
            ),
        )
    }

    @Test
    fun shouldSwitchLauncherOnReconnectChecksPrimaryAndDiff() {
        assertTrue(ControllerPositionPolicy.shouldSwitchLauncherOnReconnect(false, "pkg.a", "pkg.b"))
        assertTrue(ControllerPositionPolicy.shouldSwitchLauncherOnReconnect(false, "pkg.a", null))
        assertTrue(ControllerPositionPolicy.shouldSwitchLauncherOnReconnect(false, null, "pkg.b"))
        assertFalse(ControllerPositionPolicy.shouldSwitchLauncherOnReconnect(false, "pkg.a", "pkg.a"))
        assertFalse(ControllerPositionPolicy.shouldSwitchLauncherOnReconnect(false, null, null))
        assertFalse(ControllerPositionPolicy.shouldSwitchLauncherOnReconnect(true, "pkg.a", "pkg.b"))
    }

    @Test
    fun encodeAndDecodeControllerStateRoundTrip() {
        val connected = ControllerPanelState(
            displayActive = true,
            connected = true,
            disconnectType = ControllerPositionPolicy.DISCONNECT_SUSPEND,
            remainingDestroySec = -1,
            screenOffEnabled = true,
            delayDestroyEnabled = true,
            mirrorVisible = false,
        )
        assertEquals(
            connected,
            ControllerPositionPolicy.decodeControllerState(
                ControllerPositionPolicy.encodeControllerState(connected),
            ),
        )

        val countdown = ControllerPanelState(
            displayActive = true,
            connected = false,
            disconnectType = ControllerPositionPolicy.DISCONNECT_DELAY_EXIT,
            remainingDestroySec = 123,
            screenOffEnabled = false,
            delayDestroyEnabled = true,
            mirrorVisible = true,
        )
        assertEquals(
            countdown,
            ControllerPositionPolicy.decodeControllerState(
                ControllerPositionPolicy.encodeControllerState(countdown),
            ),
        )

        assertEquals(ControllerPanelState.INACTIVE, ControllerPositionPolicy.decodeControllerState(null))
        assertEquals(ControllerPanelState.INACTIVE, ControllerPositionPolicy.decodeControllerState(intArrayOf(1, 1, 1)))
    }
}
