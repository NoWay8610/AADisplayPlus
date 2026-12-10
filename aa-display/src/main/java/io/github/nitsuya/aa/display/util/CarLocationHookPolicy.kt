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

object CarLocationHookPolicy {
    val TARGET_PROVIDERS = setOf("gps", "fused")

    fun isTargetProvider(name: String?): Boolean = name != null && name in TARGET_PROVIDERS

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
