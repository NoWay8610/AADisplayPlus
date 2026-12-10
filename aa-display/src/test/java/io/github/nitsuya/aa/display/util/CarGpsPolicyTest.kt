package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarGpsPolicyTest {

    @Test
    fun checksFreshnessWithinTimeout() {
        assertFalse(CarGpsPolicy.isFresh(null, 10_000L))
        assertTrue(CarGpsPolicy.isFresh(5_000L, 10_000L))
        assertTrue(CarGpsPolicy.isFresh(10_000L, 10_000L))
        assertFalse(CarGpsPolicy.isFresh(4_999L, 10_000L))
        assertFalse(CarGpsPolicy.isFresh(10_001L, 10_000L))
    }

    @Test
    fun prefersLocationBearingAndFallsBackToCompassWithNormalization() {
        assertEquals(90f, CarGpsPolicy.effectiveBearing(90f, true, 180f))
        assertEquals(270f, CarGpsPolicy.effectiveBearing(-90f, true, 180f))
        assertEquals(45f, CarGpsPolicy.effectiveBearing(0f, false, 45f))
        assertEquals(15f, CarGpsPolicy.effectiveBearing(Float.NaN, true, 375f))
        assertNull(CarGpsPolicy.effectiveBearing(0f, false, Float.NaN))
    }

    @Test
    fun prefersLocationSpeedAndFallsBackToCarSpeed() {
        assertEquals(12.5f, CarGpsPolicy.effectiveSpeedMps(12.5f, true, 10f))
        assertEquals(10f, CarGpsPolicy.effectiveSpeedMps(0f, false, 10f))
        assertEquals(8f, CarGpsPolicy.effectiveSpeedMps(-1f, true, 8f))
        assertNull(CarGpsPolicy.effectiveSpeedMps(0f, false, -5f))
        assertNull(CarGpsPolicy.effectiveSpeedMps(Float.NaN, true, null))
    }

    @Test
    fun convertsMpsToKmh() {
        assertEquals(36f, CarGpsPolicy.mpsToKmh(10f), 0.001f)
        assertEquals(0f, CarGpsPolicy.mpsToKmh(0f), 0.001f)
    }
}
