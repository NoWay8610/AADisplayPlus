package io.github.nitsuya.aa.display.xposed.hook.aa

import android.content.Intent
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Selects the static Intent-launching method on Android Auto's CarSystemUiControllerService
 * without relying solely on an obfuscated method name.
 */
object AutoOpenMethodResolver {

    data class Selection(
        val method: Method?,
        val reason: String,
        val candidates: List<String>,
    )

    data class ProjectionContextSelection(
        val singletonGetter: Method?,
        val startMethod: Method?,
        val reason: String,
        val singletonCandidates: List<String>,
        val startCandidates: List<String>,
    )

    fun select(
        methods: Iterable<Method>,
        intentClass: Class<*> = Intent::class.java,
    ): Selection {
        val visibleMethods = methods
            .filter { !it.isSynthetic && !it.isBridge }
            .sortedWith(compareBy({ it.name }, { it.parameterCount }))

        val candidates = visibleMethods
            .filter { m -> m.parameterTypes.any { it == intentClass } }
            .map { m ->
                val kind = if (Modifier.isStatic(m.modifiers)) "static" else "instance"
                val params = m.parameterTypes.joinToString(",") { it.simpleName }
                "$kind ${m.returnType.simpleName} ${m.name}($params)"
            }

        val strictCandidates = visibleMethods.filter { m ->
            Modifier.isStatic(m.modifiers) &&
                m.parameterCount == 1 &&
                m.parameterTypes[0] == intentClass
        }

        val exactA = strictCandidates.firstOrNull { it.name == "a" }
        if (exactA != null) {
            exactA.isAccessible = true
            return Selection(exactA, "exact:a", candidates)
        }

        if (strictCandidates.size == 1) {
            val selected = strictCandidates[0].apply { isAccessible = true }
            return Selection(selected, "unique-static-intent", candidates)
        }

        val voidCandidates = strictCandidates.filter { it.returnType == Void.TYPE }
        if (voidCandidates.size == 1) {
            val selected = voidCandidates[0].apply { isAccessible = true }
            return Selection(selected, "unique-static-void-intent", candidates)
        }

        val reason = if (strictCandidates.isEmpty()) {
            "no-static-intent-method"
        } else {
            "ambiguous-static-intent-methods"
        }
        return Selection(null, reason, candidates)
    }

    fun selectProjectionContext(
        projectionContextClass: Class<*>,
        methods: Iterable<Method> = projectionContextClass.declaredMethods.asIterable(),
        preferredStartMethodName: String? = null,
        intentClass: Class<*> = Intent::class.java,
    ): ProjectionContextSelection {
        val visibleMethods = methods
            .filter { !it.isSynthetic && !it.isBridge }
            .sortedWith(compareBy({ it.name }, { it.parameterCount }))

        val singletonStrict = visibleMethods.filter { m ->
            Modifier.isStatic(m.modifiers) &&
                m.parameterCount == 0 &&
                m.returnType == projectionContextClass
        }
        val singletonCandidates = singletonStrict.map { m ->
            "static ${m.returnType.simpleName} ${m.name}()"
        }

        val startCandidates = visibleMethods
            .filter { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.parameterTypes.any { it == intentClass }
            }
            .map { m ->
                val params = m.parameterTypes.joinToString(",") { it.simpleName }
                "instance ${m.returnType.simpleName} ${m.name}($params)"
            }

        val startStrict = visibleMethods.filter { m ->
            !Modifier.isStatic(m.modifiers) &&
                m.parameterCount == 1 &&
                m.parameterTypes[0] == intentClass &&
                m.returnType == Void.TYPE
        }

        if (singletonStrict.size != 1) {
            val reason = if (singletonStrict.isEmpty()) {
                "no-singleton-getter"
            } else {
                "ambiguous-singleton-getter"
            }
            return ProjectionContextSelection(
                singletonGetter = null,
                startMethod = null,
                reason = reason,
                singletonCandidates = singletonCandidates,
                startCandidates = startCandidates,
            )
        }

        val singletonGetter = singletonStrict[0]

        val (startMethod, reason) = when {
            preferredStartMethodName != null -> {
                val preferred = startStrict.firstOrNull { it.name == preferredStartMethodName }
                if (preferred != null) {
                    preferred to "dexkit-lifetime-start"
                } else {
                    null to "preferred-start-method-not-found"
                }
            }
            startStrict.size == 1 -> startStrict[0] to "unique-instance-void-intent"
            startStrict.isEmpty() -> null to "no-instance-void-intent"
            else -> null to "ambiguous-instance-void-intent"
        }

        if (startMethod == null) {
            return ProjectionContextSelection(
                singletonGetter = null,
                startMethod = null,
                reason = reason,
                singletonCandidates = singletonCandidates,
                startCandidates = startCandidates,
            )
        }

        singletonGetter.isAccessible = true
        startMethod.isAccessible = true
        return ProjectionContextSelection(
            singletonGetter = singletonGetter,
            startMethod = startMethod,
            reason = reason,
            singletonCandidates = singletonCandidates,
            startCandidates = startCandidates,
        )
    }
}
