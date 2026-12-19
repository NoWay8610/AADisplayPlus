package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarLocationHookPolicyTest {

    private class FakeLocationResult

    private class FakeLocation

    private class WrapArrayResult {
        companion object {
            @JvmStatic
            fun wrap(vararg locations: FakeLocation): WrapArrayResult = WrapArrayResult()
        }
    }

    private class CreateArrayResult {
        companion object {
            @JvmStatic
            fun create(locations: Array<FakeLocation>): CreateArrayResult = CreateArrayResult()
        }
    }

    private class WrapListResult {
        companion object {
            @JvmStatic
            fun wrap(locations: List<FakeLocation>): WrapListResult = WrapListResult()
        }
    }

    private class CreateListResult {
        companion object {
            @JvmStatic
            fun create(locations: List<FakeLocation>): CreateListResult = CreateListResult()
        }
    }

    private class FakeProviderManager {
        fun getName(): String = "gps"
        fun onReportLocation(result: FakeLocationResult) {}
    }

    private class AmbiguousProviderManager {
        fun onReportLocation(result: FakeLocationResult) {}
        fun onReportLocation(result: FakeLocationResult, extra: Boolean) {}
    }

    @Test
    fun matchesExpectedTargetProviders() {
        assertTrue(CarLocationHookPolicy.isTargetProvider("gps"))
        assertTrue(CarLocationHookPolicy.isTargetProvider("fused"))
        assertFalse(CarLocationHookPolicy.isTargetProvider("network"))
        assertFalse(CarLocationHookPolicy.isTargetProvider("passive"))
        assertFalse(CarLocationHookPolicy.isTargetProvider(null))
    }

    @Test
    fun validatesCoordinatesWithinWorldBounds() {
        assertTrue(CarLocationHookPolicy.isValidCoordinates(35.807, 139.928))
        assertTrue(CarLocationHookPolicy.isValidCoordinates(-90.0, -180.0))
        assertTrue(CarLocationHookPolicy.isValidCoordinates(90.0, 180.0))
        assertFalse(CarLocationHookPolicy.isValidCoordinates(Double.NaN, 139.0))
        assertFalse(CarLocationHookPolicy.isValidCoordinates(35.0, Double.POSITIVE_INFINITY))
        assertFalse(CarLocationHookPolicy.isValidCoordinates(90.1, 139.0))
        assertFalse(CarLocationHookPolicy.isValidCoordinates(35.0, -180.1))
    }

    @Test
    fun selectsOnReportLocationAndGetNameMethods() {
        val onReport = CarLocationHookPolicy.selectOnReportLocation(
            FakeProviderManager::class.java.declaredMethods.asIterable(),
            FakeLocationResult::class.java,
        )
        assertNotNull(onReport)
        assertEquals("onReportLocation", onReport?.name)

        val getName = CarLocationHookPolicy.selectGetName(
            FakeProviderManager::class.java.methods.asIterable(),
        )
        assertNotNull(getName)
        assertEquals("getName", getName?.name)

        val ambiguousSingleMatch = CarLocationHookPolicy.selectOnReportLocation(
            AmbiguousProviderManager::class.java.declaredMethods.asIterable(),
            FakeLocationResult::class.java,
        )
        assertNotNull(ambiguousSingleMatch)
        assertEquals(1, ambiguousSingleMatch?.parameterCount)

        assertNull(
            CarLocationHookPolicy.selectOnReportLocation(
                FakeProviderManager::class.java.declaredMethods.asIterable(),
                FakeLocation::class.java,
            )
        )
    }

    @Test
    fun selectsLocationResultFactoriesInPriorityOrder() {
        val arrayClass = Array<FakeLocation>::class.java

        val wrapArray = CarLocationHookPolicy.selectLocationResultFactory(
            WrapArrayResult::class.java.declaredMethods.asIterable(),
            WrapArrayResult::class.java,
            arrayClass,
        )
        assertEquals("wrap", wrapArray?.method?.name)
        assertEquals(LocationResultFactoryKind.ARRAY, wrapArray?.kind)

        val createArray = CarLocationHookPolicy.selectLocationResultFactory(
            CreateArrayResult::class.java.declaredMethods.asIterable(),
            CreateArrayResult::class.java,
            arrayClass,
        )
        assertEquals("create", createArray?.method?.name)
        assertEquals(LocationResultFactoryKind.ARRAY, createArray?.kind)

        val wrapList = CarLocationHookPolicy.selectLocationResultFactory(
            WrapListResult::class.java.declaredMethods.asIterable(),
            WrapListResult::class.java,
            arrayClass,
        )
        assertEquals("wrap", wrapList?.method?.name)
        assertEquals(LocationResultFactoryKind.LIST, wrapList?.kind)

        val createList = CarLocationHookPolicy.selectLocationResultFactory(
            CreateListResult::class.java.declaredMethods.asIterable(),
            CreateListResult::class.java,
            arrayClass,
        )
        assertEquals("create", createList?.method?.name)
        assertEquals(LocationResultFactoryKind.LIST, createList?.kind)

        assertNull(
            CarLocationHookPolicy.selectLocationResultFactory(
                FakeProviderManager::class.java.declaredMethods.asIterable(),
                FakeLocationResult::class.java,
                arrayClass,
            )
        )
    }

    @Test
    fun resolvesInjectedTimestampsPreservingRecentPastAndMonotonicity() {
        val nowMs = 1_700_000_000_000L
        val nowElapsed = 50_000_000_000L

        // Recent past timestamp is preserved and wall clock adjusted accordingly
        val recentSource = nowElapsed - 250_000_000L
        val first = CarLocationHookPolicy.resolveInjectedTimestamps(
            sourceElapsedNanos = recentSource,
            nowMs = nowMs,
            nowElapsedNanos = nowElapsed,
            lastInjectedElapsedNanos = 0L,
        )
        assertEquals(recentSource, first.elapsedRealtimeNanos)
        assertEquals(nowMs - 250L, first.timeMs)

        // Duplicate / non-increasing timestamp bumps strictly forward within nowElapsed
        val duplicate = CarLocationHookPolicy.resolveInjectedTimestamps(
            sourceElapsedNanos = recentSource,
            nowMs = nowMs,
            nowElapsedNanos = nowElapsed,
            lastInjectedElapsedNanos = recentSource,
        )
        assertEquals(recentSource + 1_000_000L, duplicate.elapsedRealtimeNanos)
        assertEquals(nowMs - 249L, duplicate.timeMs)

        // When lastInjected == nowElapsed, monotonicity still advances by +1ns
        val atNow = CarLocationHookPolicy.resolveInjectedTimestamps(
            sourceElapsedNanos = nowElapsed,
            nowMs = nowMs,
            nowElapsedNanos = nowElapsed,
            lastInjectedElapsedNanos = nowElapsed,
        )
        assertEquals(nowElapsed + 1L, atNow.elapsedRealtimeNanos)
        assertEquals(nowMs, atNow.timeMs)

        // Out-of-range (future or stale > 2s) clamps to nowElapsed when > lastInjected
        val stale = CarLocationHookPolicy.resolveInjectedTimestamps(
            sourceElapsedNanos = nowElapsed - 5_000_000_000L,
            nowMs = nowMs,
            nowElapsedNanos = nowElapsed,
            lastInjectedElapsedNanos = recentSource,
        )
        assertEquals(nowElapsed, stale.elapsedRealtimeNanos)
        assertEquals(nowMs, stale.timeMs)
    }
}
