package io.github.nitsuya.aa.display.xposed.hook.aa

import android.content.SharedPreferences
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.hook.AaHook
import io.github.nitsuya.aa.display.xposed.log
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Method
import java.lang.reflect.Modifier

object AaSignatureHook: AaHook() {
    override val tagName: String = "AAD_AaSignatureHook"

    private lateinit var method: Method

    private const val CACHE_KEY_CLASS = "sig.class"
    private const val CACHE_KEY_METHOD = "sig.method"

    override fun isSupportProcess(processName: String): Boolean {
        return processCar == processName
    }

    override fun needsDexKit(config: SharedPreferences): Boolean = true

    override fun tryLoadFromCache(
        cache: Map<String, String>,
        config: SharedPreferences,
        ctx: XposedRuntimeContext,
    ): Boolean {
        val className = cache[CACHE_KEY_CLASS] ?: return false
        val methodName = cache[CACHE_KEY_METHOD] ?: return false
        return runCatching {
            method = ctx.findMethod(className) {
                name == methodName
                    && parameterCount == 1
                    && parameterTypes[0] == String::class.java
            }
            true
        }.getOrDefault(false)
    }

    override fun loadDexClass(
        bridge: DexKitBridge,
        ctx: XposedRuntimeContext,
        cacheOut: MutableMap<String, String>,
    ) {
        val methodMatcher = MethodMatcher().apply{
            modifiers = Modifier.PUBLIC or Modifier.FINAL
            returnType = "boolean"
            paramTypes("java.lang.String")
        }
        val classes = bridge.findClass {
            matcher {
                usingStrings {
                    add(
                        "Package has more than one signature.",
                        StringMatchType.Equals,
                        false
                    )
                }
                methods {
                    add(methodMatcher)
                }
            }
        }
        if (classes.isEmpty() || classes.size > 1) {
            throw NoSuchMethodException("AaSignatureHook: not found SignatureVerifierUtil class：${classes.size}")
        }

        val methodDatas = classes[0].methods.findMethod(FindMethod().matcher(methodMatcher))
        if (methodDatas.isEmpty() || methodDatas.size > 1) {
            throw NoSuchMethodException("AaSignatureHook: not found Check method：${classes.size}")
        }
        val methodData = methodDatas[0]
        method = ctx.findMethod(methodData.className) {
            name == methodData.methodName
            && parameterCount == 1
            && parameterTypes[0] == String::class.java
        }
        cacheOut[CACHE_KEY_CLASS] = methodData.className
        cacheOut[CACHE_KEY_METHOD] = methodData.methodName
    }
    override fun hook(config: SharedPreferences, ctx: XposedRuntimeContext) {
        ctx.hookAfter(method) { param ->
            if((param.args[0] as String) == BuildConfig.APPLICATION_ID){
                param.result = true
            }
        }
    }
}
