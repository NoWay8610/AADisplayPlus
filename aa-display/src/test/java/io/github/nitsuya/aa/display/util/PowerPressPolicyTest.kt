package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerPressPolicyTest {

    @Test
    fun `parsePowerPressArgs handles Android 12-14 (long, int, boolean)`() {
        var fallbackCalled = false
        val interactive = PowerPressPolicy.parsePowerPressArgs(arrayOf(1000L, 1, false)) {
            fallbackCalled = true
            true
        }
        assertFalse(fallbackCalled)
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = false), interactive)
        assertEquals(PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED, PowerPressPolicy.decideAction(interactive))

        val nonInteractive = PowerPressPolicy.parsePowerPressArgs(arrayOf(1000L, 1, true)) {
            fallbackCalled = true
            false
        }
        assertFalse(fallbackCalled)
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = true), nonInteractive)
        assertEquals(PowerPressAction.ENSURE_DISPLAY_ON_AND_PASS_THROUGH, PowerPressPolicy.decideAction(nonInteractive))
    }

    @Test
    fun `parsePowerPressArgs handles Android 15-16 (long, int, int)`() {
        val interactive = PowerPressPolicy.parsePowerPressArgs(arrayOf(2000L, 1, 0)) { false }
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = false), interactive)
        assertEquals(PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED, PowerPressPolicy.decideAction(interactive))

        val waking = PowerPressPolicy.parsePowerPressArgs(arrayOf(2000L, 1, 0)) { true }
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = true), waking)
        assertEquals(PowerPressAction.ENSURE_DISPLAY_ON_AND_PASS_THROUGH, PowerPressPolicy.decideAction(waking))

        val secondaryDisplay = PowerPressPolicy.parsePowerPressArgs(arrayOf(2000L, 1, 2)) { false }
        assertEquals(PowerPressEvent(count = 1, displayId = 2, beganFromNonInteractive = false), secondaryDisplay)
        assertEquals(PowerPressAction.PASS_THROUGH, PowerPressPolicy.decideAction(secondaryDisplay))

        val invalidDisplay = PowerPressPolicy.parsePowerPressArgs(arrayOf(2000L, 1, -1)) { false }
        assertEquals(PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED, PowerPressPolicy.decideAction(invalidDisplay))
    }

    @Test
    fun `parsePowerPressArgs handles legacy (long, boolean, int) and multi-press`() {
        val legacySingleInteractive = PowerPressPolicy.parsePowerPressArgs(arrayOf(3000L, true, 1)) { true }
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = false), legacySingleInteractive)
        assertEquals(PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED, PowerPressPolicy.decideAction(legacySingleInteractive))

        val legacySingleNonInteractive = PowerPressPolicy.parsePowerPressArgs(arrayOf(3000L, false, 1)) { false }
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = true), legacySingleNonInteractive)
        assertEquals(PowerPressAction.ENSURE_DISPLAY_ON_AND_PASS_THROUGH, PowerPressPolicy.decideAction(legacySingleNonInteractive))

        val doublePress = PowerPressPolicy.parsePowerPressArgs(arrayOf(3000L, 2, 0)) { false }
        assertEquals(PowerPressAction.PASS_THROUGH, PowerPressPolicy.decideAction(doublePress))

        val triplePress = PowerPressPolicy.parsePowerPressArgs(arrayOf(3000L, 3, false)) { false }
        assertEquals(PowerPressAction.PASS_THROUGH, PowerPressPolicy.decideAction(triplePress))
    }

    @Test
    fun `parsePowerPressArgs handles 2-arg signature`() {
        val event = PowerPressPolicy.parsePowerPressArgs(arrayOf(4000L, 1)) { false }
        assertEquals(PowerPressEvent(count = 1, displayId = 0, beganFromNonInteractive = false), event)
        assertEquals(PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED, PowerPressPolicy.decideAction(event))
    }

    @Test
    fun `orderPhysicalDisplayIds prioritizes default physical display`() {
        assertArrayEquals(
            longArrayOf(20L, 10L, 30L),
            PowerPressPolicy.orderPhysicalDisplayIds(longArrayOf(10L, 20L, 30L), 20L),
        )
        assertArrayEquals(
            longArrayOf(10L, 20L, 30L),
            PowerPressPolicy.orderPhysicalDisplayIds(longArrayOf(10L, 20L, 30L), 99L),
        )
        assertArrayEquals(
            longArrayOf(10L, 20L),
            PowerPressPolicy.orderPhysicalDisplayIds(longArrayOf(10L, 20L), null),
        )
        assertTrue(PowerPressPolicy.orderPhysicalDisplayIds(longArrayOf(), 10L).isEmpty())
    }
}
