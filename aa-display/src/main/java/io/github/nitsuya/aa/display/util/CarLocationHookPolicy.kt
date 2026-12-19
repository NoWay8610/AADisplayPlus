package io.github.nitsuya.aa.display.util

import java.lang.reflect.Method
import java.lang.reflect.Modifier

enum class LocationResultFactoryKind {
    ARRAY,
    LIST,
}

data class LocationResultFactory(
    val method: Method,
    val kind: LocationResultFactoryKind,
)

data class ResolvedLocationTimestamps(
    val timeMs: Long,
    val elapsedRealtimeNanos: Long,
)

object CarLocationHookPolicy {
    val TARGET_PROVIDERS = setOf("gps", "fused")
    const val DEFAULT_HORIZONTAL_ACCURACY_METERS = 5.0f
    const val DEFAULT_VERTICAL_ACCURACY_METERS = 5.0f
    const val DEFAULT_SPEED_ACCURACY_MPS = 1.0f
    const val DEFAULT_BEARING_ACCURACY_DEGREES = 10.0f

    fun isTargetProvider(name: String?): Boolean = name != null && name in TARGET_PROVIDERS

    fun resolveInjectedTimestamps(
        sourceElapsedNanos: Long,
        nowMs: Long,
        nowElapsedNanos: Long,
        lastInjectedElapsedNanos: Long,
        maxPastSkewNanos: Long = CarGpsPolicy.MAX_EVENT_TIMESTAMP_SKEW_NANOS,
    ): ResolvedLocationTimestamps {
        val baseElapsed = CarGpsPolicy.resolveEventElapsedNanos(
            eventTimestampNanos = sourceElapsedNanos,
            nowElapsedNanos = nowElapsedNanos,
            maxPastSkewNanos = maxPastSkewNanos,
        )
        val resolvedElapsed = if (lastInjectedElapsedNanos > 0L && baseElapsed <= lastInjectedElapsedNanos) {
            val bumped = maxOf(baseElapsed, minOf(nowElapsedNanos, lastInjectedElapsedNanos + 1_000_000L))
            if (bumped <= lastInjectedElapsedNanos) lastInjectedElapsedNanos + 1L else bumped
        } else {
            baseElapsed
        }
        val wallTimeMs = CarGpsPolicy.resolveWallTimeMs(nowMs, nowElapsedNanos, resolvedElapsed)
        return ResolvedLocationTimestamps(timeMs = wallTimeMs, elapsedRealtimeNanos = resolvedElapsed)
    }

    fun isValidCoordinates(lat: Double, lon: Double): Boolean {
        return lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0
    }

    fun selectOnReportLocation(methods: Iterable<Method>, locationResultClass: Class<*>): Method? {
        return methods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                m.name == "onReportLocation" &&
                m.returnType == Void.TYPE &&
                m.parameterCount == 1 &&
                m.parameterTypes[0] == locationResultClass
        }.singleOrNull()
    }

    fun selectGetName(methods: Iterable<Method>): Method? {
        return methods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                m.name == "getName" &&
                m.returnType == String::class.java &&
                m.parameterCount == 0
        }.singleOrNull()
    }

    fun selectLocationResultFactory(
        methods: Iterable<Method>,
        locationResultClass: Class<*>,
        locationArrayClass: Class<*>,
    ): LocationResultFactory? {
        val candidates = listOf(
            Triple("wrap", locationArrayClass, LocationResultFactoryKind.ARRAY),
            Triple("create", locationArrayClass, LocationResultFactoryKind.ARRAY),
            Triple("wrap", List::class.java, LocationResultFactoryKind.LIST),
            Triple("create", List::class.java, LocationResultFactoryKind.LIST),
        )
        for ((name, paramType, kind) in candidates) {
            val matched = methods.filter { m ->
                Modifier.isStatic(m.modifiers) &&
                    m.returnType == locationResultClass &&
                    m.name == name &&
                    m.parameterCount == 1 &&
                    m.parameterTypes[0] == paramType
            }.singleOrNull()
            if (matched != null) {
                return LocationResultFactory(matched, kind)
            }
        }
        return null
    }
}
