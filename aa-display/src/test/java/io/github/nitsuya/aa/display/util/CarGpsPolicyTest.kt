package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarGpsPolicyTest {

    @Test
    fun checksCarGpsSourceActive() {
        assertTrue(CarGpsPolicy.isCarGpsSourceActive(overrideEnabled = true, statusActive = true))
        assertFalse(CarGpsPolicy.isCarGpsSourceActive(overrideEnabled = true, statusActive = false))
        assertFalse(CarGpsPolicy.isCarGpsSourceActive(overrideEnabled = false, statusActive = true))
        assertFalse(CarGpsPolicy.isCarGpsSourceActive(overrideEnabled = false, statusActive = false))
    }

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
    fun prefersCarSpeedOverLocationSpeedAndFallsBack() {
        assertEquals(10f, CarGpsPolicy.effectiveSpeedMps(12.5f, true, 10f))
        assertEquals(10f, CarGpsPolicy.effectiveSpeedMps(0f, true, 10f))
        assertEquals(10f, CarGpsPolicy.effectiveSpeedMps(0f, false, 10f))
        assertEquals(12.5f, CarGpsPolicy.effectiveSpeedMps(12.5f, true, null))
        assertEquals(12.5f, CarGpsPolicy.effectiveSpeedMps(12.5f, true, -1f))
        assertEquals(12.5f, CarGpsPolicy.effectiveSpeedMps(12.5f, true, Float.NaN))
        assertNull(CarGpsPolicy.effectiveSpeedMps(-1f, true, null))
        assertNull(CarGpsPolicy.effectiveSpeedMps(0f, false, -5f))
        assertNull(CarGpsPolicy.effectiveSpeedMps(Float.NaN, true, null))
    }

    @Test
    fun resolvesEventElapsedNanosAndWallTimeMs() {
        val nowElapsed = 10_000_000_000L
        val nowMs = 1_700_000_000_000L
        // Valid recent past (350ms ago) is preserved
        assertEquals(
            nowElapsed - 350_000_000L,
            CarGpsPolicy.resolveEventElapsedNanos(nowElapsed - 350_000_000L, nowElapsed),
        )
        assertEquals(
            nowMs - 350L,
            CarGpsPolicy.resolveWallTimeMs(nowMs, nowElapsed, nowElapsed - 350_000_000L),
        )
        // Zero, future, or stale (> 2s) falls back to nowElapsed
        assertEquals(nowElapsed, CarGpsPolicy.resolveEventElapsedNanos(0L, nowElapsed))
        assertEquals(nowElapsed, CarGpsPolicy.resolveEventElapsedNanos(nowElapsed + 1_000_000L, nowElapsed))
        assertEquals(nowElapsed, CarGpsPolicy.resolveEventElapsedNanos(nowElapsed - 2_000_000_001L, nowElapsed))
        // Exact boundary (2s ago) is preserved
        assertEquals(
            nowElapsed - 2_000_000_000L,
            CarGpsPolicy.resolveEventElapsedNanos(nowElapsed - 2_000_000_000L, nowElapsed),
        )
        assertEquals(nowMs, CarGpsPolicy.resolveWallTimeMs(nowMs, nowElapsed, nowElapsed))
    }

    @Test
    fun convertsMpsToKmh() {
        assertEquals(36f, CarGpsPolicy.mpsToKmh(10f), 0.001f)
        assertEquals(0f, CarGpsPolicy.mpsToKmh(0f), 0.001f)
    }

    @Test
    fun preferredCarSensorRatesExcludeUiRate() {
        assertEquals(listOf(0, 1, 3), CarGpsPolicy.PREFERRED_CAR_SENSOR_RATES)
        assertFalse(CarGpsPolicy.PREFERRED_CAR_SENSOR_RATES.contains(2))
    }

    @Test
    fun summarizesSensorErrors() {
        assertNull(CarGpsPolicy.summarizeSensorError(null))
        assertEquals(
            "NO_FINE_PERM",
            CarGpsPolicy.summarizeSensorError(
                SecurityException("client does not have permission:android.permission.ACCESS_FINE_LOCATION")
            )
        )
        assertEquals(
            "NO_SPD_PERM",
            CarGpsPolicy.summarizeSensorError(SecurityException("CAR_SPEED"))
        )
        assertEquals("SEC", CarGpsPolicy.summarizeSensorError(SecurityException()))
        assertEquals(
            "BAD_RATE",
            CarGpsPolicy.summarizeSensorError(IllegalArgumentException("Illegal sensor rate 2"))
        )
        assertEquals("BAD_ARG", CarGpsPolicy.summarizeSensorError(IllegalArgumentException("bad")))
        assertEquals("NOT_CONN", CarGpsPolicy.summarizeSensorError(IllegalStateException("not connected")))
        assertEquals("RuntimeException", CarGpsPolicy.summarizeSensorError(RuntimeException("boom")))
    }

    private fun packLeInt32SignedBytes(value: Int): List<Int> {
        return listOf(
            (value and 0xFF).toByte().toInt(),
            ((value shr 8) and 0xFF).toByte().toInt(),
            ((value shr 16) and 0xFF).toByte().toInt(),
            ((value shr 24) and 0xFF).toByte().toInt(),
        )
    }

    @Test
    fun decodesGmsNineBytePackedLocationInJapan() {
        val latE7 = 358267598 // 0x155ABACE -> LSB is -50 signed
        val lonE7 = 1399212345
        val flags = 0x01 or 0x02 or 0x04 or 0x08 or 0x10 or 0x20
        val intValues = (listOf(flags) + packLeInt32SignedBytes(latE7) + packLeInt32SignedBytes(lonE7)).toIntArray()
        val floatValues = floatArrayOf(0f, 0f, 12.5f, 45.0f, 8.5f, 362.0f)

        val decoded = CarGpsPolicy.decodeCarLocation(intValues, floatValues)!!
        assertEquals(35.8267598, decoded.latitude, 1e-7)
        assertEquals(139.9212345, decoded.longitude, 1e-7)
        assertEquals(12.5f, decoded.accuracy!!, 0.001f)
        assertEquals(45.0, decoded.altitude!!, 0.001)
        assertEquals(8.5f, decoded.speed!!, 0.001f)
        assertEquals(2.0f, decoded.bearing!!, 0.001f)
    }

    @Test
    fun decodesGmsNineBytePackedNegativeCoordinates() {
        val latE7 = -338688197
        val lonE7 = -1224194155
        val flags = 0x01 or 0x02
        val intValues = (listOf(flags) + packLeInt32SignedBytes(latE7) + packLeInt32SignedBytes(lonE7)).toIntArray()

        val decoded = CarGpsPolicy.decodeCarLocation(intValues, floatArrayOf())!!
        assertEquals(-33.8688197, decoded.latitude, 1e-7)
        assertEquals(-122.4194155, decoded.longitude, 1e-7)
        assertNull(decoded.accuracy)
        assertNull(decoded.altitude)
        assertNull(decoded.speed)
        assertNull(decoded.bearing)
    }

    @Test
    fun decodesEmbeddedThreeIntLocation() {
        val intValues = intArrayOf(0x03, 358267598, 1399212345)
        val decoded = CarGpsPolicy.decodeCarLocation(intValues, null)!!
        assertEquals(35.8267598, decoded.latitude, 1e-7)
        assertEquals(139.9212345, decoded.longitude, 1e-7)
    }

    @Test
    fun rejectsInvalidOrIncompleteLocationEvents() {
        assertNull(CarGpsPolicy.decodeCarLocation(null, null))
        assertNull(CarGpsPolicy.decodeCarLocation(intArrayOf(), null))
        // Missing longitude bit
        assertNull(CarGpsPolicy.decodeCarLocation(intArrayOf(0x01, 358267598, 1399212345), null))
        // Out-of-range latitude (> 90 deg)
        assertNull(CarGpsPolicy.decodeCarLocation(intArrayOf(0x03, 950000000, 1399212345), null))
    }

    @Test
    fun parsesOverrideModeFromConfig() {
        assertEquals(CarGpsOverrideMode.SYSTEM, CarGpsOverrideMode.fromConfig(null))
        assertEquals(CarGpsOverrideMode.SYSTEM, CarGpsOverrideMode.fromConfig("system"))
        assertEquals(CarGpsOverrideMode.SYSTEM, CarGpsOverrideMode.fromConfig("unknown"))
        assertEquals(CarGpsOverrideMode.MOCK, CarGpsOverrideMode.fromConfig("mock"))
        assertEquals(CarGpsOverrideMode.MOCK, CarGpsOverrideMode.fromConfig("MOCK"))
    }

    @Test
    fun convertsAndAppliesConfigurableStaleTimeout() {
        assertEquals(0L, CarGpsPolicy.staleTimeoutSecondsToMs(0))
        assertEquals(0L, CarGpsPolicy.staleTimeoutSecondsToMs(-5))
        assertEquals(5_000L, CarGpsPolicy.staleTimeoutSecondsToMs(5))
        assertEquals(3_600_000L, CarGpsPolicy.staleTimeoutSecondsToMs(99_999))

        assertFalse(CarGpsPolicy.isFresh(null, 100_000L, staleTimeoutMs = 0L))
        assertTrue(CarGpsPolicy.isFresh(1_000L, 100_000L, staleTimeoutMs = 0L))
    }
}
