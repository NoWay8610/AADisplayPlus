package io.github.nitsuya.aa.display.xposed.hook.aa

import java.lang.reflect.Constructor

object ProjectionWindowDecorationResolver {
    const val CORNER_RADIUS_ARG_INDEX = 5
    private const val MIN_PARAM_COUNT = 9

    fun matchesConstructor(parameterTypes: Array<Class<*>>): Boolean {
        if (parameterTypes.size < MIN_PARAM_COUNT) {
            return false
        }
        val intType = Int::class.javaPrimitiveType
        val booleanType = Boolean::class.javaPrimitiveType
        for (index in 0..6) {
            if (parameterTypes[index] != intType) {
                return false
            }
        }
        return parameterTypes[7] == booleanType && parameterTypes[8] == booleanType
    }

    fun selectConstructor(constructors: Iterable<Constructor<*>>): Constructor<*>? {
        val matching = constructors.filter { matchesConstructor(it.parameterTypes) }
        return when (matching.size) {
            0 -> null
            1 -> matching[0]
            else -> matching.maxByOrNull { it.parameterCount }
        }
    }
}
