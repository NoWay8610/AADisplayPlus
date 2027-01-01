package io.github.nitsuya.aa.display.xposed.hook.aa

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ResolveInfo
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.hook.AaHook
import io.github.nitsuya.aa.display.xposed.log
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.enums.StringMatchType
import java.lang.reflect.Method
import java.lang.reflect.Modifier

object AaNavAllowlistHook : AaHook() {
    override val tagName: String = "AAD_AaNavAllowlistHook"
    private const val CATEGORY_PROJECTION_OEM = "com.google.android.gms.car.category.CATEGORY_PROJECTION_OEM"

    private var getterMethods: List<Method> = emptyList()
    @Volatile private var loggedApplied = false
    @Volatile private var loggedOemExcluded = false

    private const val CACHE_KEY_CLASS = "navAllowlist.class"

    override fun isSupportProcess(processName: String): Boolean = true

    override fun needsDexKit(config: SharedPreferences): Boolean {
        return AADisplayConfig.ExperimentalAllowlistNavPackage.get(config)
    }

    private fun resolveGetterMethods(clazz: Class<*>): List<Method> {
        val candidates = clazz.declaredMethods
            .filter { m ->
                !m.isSynthetic &&
                    !m.isBridge &&
                    !Modifier.isStatic(m.modifiers) &&
                    m.parameterCount == 0 &&
                    m.returnType == String::class.java
            }
            .sortedBy { it.name }
        candidates.forEach { it.isAccessible = true }
        return candidates
    }

    override fun tryLoadFromCache(
        cache: Map<String, String>,
        config: SharedPreferences,
        ctx: XposedRuntimeContext,
    ): Boolean {
        val className = cache[CACHE_KEY_CLASS] ?: return false
        return runCatching {
            val clazz = ctx.loadClass(className)
            val candidates = resolveGetterMethods(clazz)
            if (candidates.isEmpty()) return@runCatching false
            getterMethods = candidates
            log(
                tagName,
                "AaNavAllowlistHook: cached class=$className, methods=${candidates.joinToString { it.name }} in process=${ctx.processName}"
            )
            true
        }.getOrDefault(false)
    }

    override fun loadDexClass(
        bridge: DexKitBridge,
        ctx: XposedRuntimeContext,
        cacheOut: MutableMap<String, String>,
    ) {
        runCatching {
            val classes = bridge.findClass {
                matcher {
                    usingStrings {
                        add("ControlSupportedNavApps__allowlisted_nav_packages", StringMatchType.Equals, false)
                    }
                }
            }
            if (classes.size != 1) {
                getterMethods = emptyList()
                log(tagName, "AaNavAllowlistHook: allowlist class count=${classes.size}, skip")
            } else {
                val clazz = ctx.loadClass(classes[0].name)
                val candidates = resolveGetterMethods(clazz)
                getterMethods = candidates
                if (candidates.isNotEmpty()) {
                    cacheOut[CACHE_KEY_CLASS] = classes[0].name
                }
                log(
                    tagName,
                    "AaNavAllowlistHook: resolved class=${classes[0].name}, methods=${candidates.joinToString { it.name }} in process=${ctx.processName}"
                )
            }
        }.onFailure { e ->
            getterMethods = emptyList()
            log(tagName, "AaNavAllowlistHook: allowlist discovery failed", e)
        }
    }

    override fun hook(config: SharedPreferences, ctx: XposedRuntimeContext) {
        val allowlistNavEnabled = AADisplayConfig.ExperimentalAllowlistNavPackage.get(config)
        val excludeOemEnabled = AADisplayConfig.ExperimentalExcludeOemCategory.get(config)
        log(
            tagName,
            "AaNavAllowlistHook: config allowlistNav=$allowlistNavEnabled, excludeOem=$excludeOemEnabled in process=${ctx.processName}"
        )

        if (allowlistNavEnabled) {
            getterMethods.forEach { method ->
                runCatching {
                    ctx.hookAfter(method) { param ->
                        val updated = NavAllowlistPolicy.appendPackageIfAllowlist(
                            rawValue = param.result as? String,
                            packageName = BuildConfig.APPLICATION_ID,
                        )
                        if (updated != null) {
                            param.result = updated
                            if (!loggedApplied) {
                                loggedApplied = true
                                log(
                                    tagName,
                                    "AaNavAllowlistHook: appended ${BuildConfig.APPLICATION_ID} via ${method.declaringClass.name}.${method.name} in process=${ctx.processName}"
                                )
                            }
                        }
                    }
                }.onFailure { e ->
                    log(tagName, "AaNavAllowlistHook: hookAfter failed for ${method.declaringClass.name}.${method.name}", e)
                }
            }
        }

        if (excludeOemEnabled) {
            hookOemCategoryExclusion(ctx)
        }
    }

    private fun hookOemCategoryExclusion(ctx: XposedRuntimeContext) {
        runCatching {
            val methods = ctx.findAllMethods("android.app.ApplicationPackageManager") {
                name == "queryIntentServices" &&
                    parameterCount >= 1 &&
                    parameterTypes[0] == Intent::class.java
            }
            if (methods.isEmpty()) {
                log(tagName, "AaNavAllowlistHook: queryIntentServices not found on ApplicationPackageManager")
                return
            }
            methods.forEach { method ->
                ctx.hookAfter(method) { param ->
                    val intent = param.args.getOrNull(0) as? Intent ?: return@hookAfter
                    if (!intent.hasCategory(CATEGORY_PROJECTION_OEM)) return@hookAfter
                    val results = param.result as? List<*> ?: return@hookAfter
                    val filtered = results.filterNot { item ->
                        (item as? ResolveInfo)?.serviceInfo?.packageName == BuildConfig.APPLICATION_ID
                    }
                    if (filtered.size != results.size) {
                        param.result = filtered
                        if (!loggedOemExcluded) {
                            loggedOemExcluded = true
                            log(
                                tagName,
                                "AaNavAllowlistHook: excluded ${BuildConfig.APPLICATION_ID} from CATEGORY_PROJECTION_OEM query in process=${ctx.processName}"
                            )
                        }
                    }
                }
            }
        }.onFailure { e ->
            log(tagName, "AaNavAllowlistHook: hookOemCategoryExclusion failed", e)
        }
    }
}
