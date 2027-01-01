package io.github.nitsuya.aa.display.xposed.hook

import android.app.Application
import android.app.Instrumentation
import android.content.SharedPreferences
import io.github.nitsuya.aa.display.xposed.ManagedHookHandle
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.xposed.RemoteConfigProvider
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.hook.aa.AaBasicsHook
import io.github.nitsuya.aa.display.xposed.hook.aa.AaBtnEventHook
import io.github.nitsuya.aa.display.xposed.hook.aa.AaDexKitCachePolicy
import io.github.nitsuya.aa.display.xposed.hook.aa.AaDpiHook
import io.github.nitsuya.aa.display.xposed.hook.aa.AaNavAllowlistHook
import io.github.nitsuya.aa.display.xposed.hook.aa.AaPropsHook
import io.github.nitsuya.aa.display.xposed.hook.aa.AaSignatureHook
import io.github.nitsuya.aa.display.xposed.hook.aa.AaUiHook
import io.github.nitsuya.aa.display.xposed.hook.aa.CacheFingerprint
import io.github.nitsuya.aa.display.xposed.log
import org.luckypray.dexkit.DexKitBridge
import java.io.File
import java.util.Properties
import kotlin.system.measureTimeMillis


abstract class AaHook {
    companion object {
        const val processMain =       "com.google.android.projection.gearhead"
        const val processProjection = "com.google.android.projection.gearhead:projection"
        const val processCar =        "com.google.android.projection.gearhead:car"
    }
    abstract val tagName: String
    abstract fun isSupportProcess(processName: String) : Boolean
    open fun needsDexKit(config: SharedPreferences): Boolean = false
    open fun tryLoadFromCache(cache: Map<String, String>, config: SharedPreferences, ctx: XposedRuntimeContext): Boolean = false
    open fun loadDexClass(bridge: DexKitBridge, ctx: XposedRuntimeContext, cacheOut: MutableMap<String, String>) {
        loadDexClass(bridge, ctx)
    }
    open fun loadDexClass(bridge: DexKitBridge, ctx: XposedRuntimeContext) {}
    abstract fun hook(config: SharedPreferences, ctx: XposedRuntimeContext)
}

object AndroidAuoHook : BaseHook() {
    override val tagName: String = "AAD_AndroidAuoHook"

    private fun readCache(cacheFile: File, fingerprint: CacheFingerprint?): Map<String, String> {
        if (fingerprint == null || !cacheFile.isFile) return emptyMap()
        return runCatching {
            val props = Properties()
            cacheFile.inputStream().use { props.load(it) }
            val map = LinkedHashMap<String, String>(props.size)
            for (name in props.stringPropertyNames()) {
                val value = props.getProperty(name)
                if (value != null) map[name] = value
            }
            if (AaDexKitCachePolicy.isValidCache(map, fingerprint)) map else emptyMap()
        }.onFailure { e ->
            log(tagName, "DexKit cache read failed: ${cacheFile.name}", e)
        }.getOrDefault(emptyMap())
    }

    private fun writeCacheAtomically(
        cacheFile: File,
        fingerprint: CacheFingerprint,
        symbols: Map<String, String>,
    ) {
        runCatching {
            val entries = AaDexKitCachePolicy.buildCacheEntries(fingerprint, symbols)
            val props = Properties()
            entries.forEach { (k, v) -> props.setProperty(k, v) }
            val tmpFile = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmpFile.outputStream().use { props.store(it, "AADisplayPlus DexKit cache") }
            if (!tmpFile.renameTo(cacheFile)) {
                tmpFile.copyTo(cacheFile, overwrite = true)
                tmpFile.delete()
            }
        }.onFailure { e ->
            log(tagName, "DexKit cache write failed: ${cacheFile.name}", e)
        }
    }

    override fun init(ctx: XposedRuntimeContext) {
        val processName = ctx.processName
        val hooks = listOf(AaBasicsHook, AaSignatureHook, AaDpiHook, AaBtnEventHook, AaUiHook, AaPropsHook, AaNavAllowlistHook).filter { i -> i.isSupportProcess(processName) }
        if(hooks.isEmpty()) return

        val configProvider = RemoteConfigProvider(ctx, AADisplayConfig.ConfigName, tagName)
        var onCreateApplication: ManagedHookHandle? = null
        onCreateApplication = ctx.hookBefore(ctx.findMethod(Instrumentation::class.java) {
            name == "callApplicationOnCreate"
                && parameterCount == 1
                && parameterTypes[0] == Application::class.java
        }) { param ->
            onCreateApplication?.unhook()
            val application = param.args[0] as? Application
            if (application == null) {
                log(tagName, "callApplicationOnCreate arg0 is not Application")
                return@hookBefore
            }
            runCatching {
                val appCtx = ctx.withAppContext(application)

                configProvider.reload()
                val configPreferences = configProvider.getPreferences()

                val dexHooks = hooks.filter { it.needsDexKit(configPreferences) }
                if (dexHooks.isEmpty()) {
                    log(tagName, "$processName: no hook needs DexKit, skipping")
                } else {
                    val fingerprint = runCatching {
                        val pkgInfo = application.packageManager.getPackageInfo(application.packageName, 0)
                        CacheFingerprint(
                            aaVersionCode = pkgInfo.longVersionCode,
                            aaLastUpdateTime = pkgInfo.lastUpdateTime,
                        )
                    }.onFailure { e ->
                        log(tagName, "$processName: failed to read package fingerprint for DexKit cache", e)
                    }.getOrNull()

                    val cacheFile = File(application.cacheDir, AaDexKitCachePolicy.cacheFileName(processName))
                    val cachedEntries = readCache(cacheFile, fingerprint)
                    val missedHooks = dexHooks.filter { h ->
                        val hit = cachedEntries.isNotEmpty() && runCatching {
                            h.tryLoadFromCache(cachedEntries, configPreferences, appCtx)
                        }.onFailure { e ->
                            log(tagName, "${h.tagName} tryLoadFromCache failed", e)
                        }.getOrDefault(false)
                        !hit
                    }

                    if (missedHooks.isEmpty()) {
                        log(tagName, "$processName: all ${dexHooks.size} DexKit hooks resolved from cache (0ms DexKit)")
                    } else {
                        val bridge = runCatching {
                            System.loadLibrary("dexkit")
                            DexKitBridge.create(application.applicationInfo.sourceDir)
                        }.onFailure { e ->
                            log(tagName, "DexKitBridge.create() failed", e)
                        }.getOrNull()

                        if (bridge != null) {
                            val updatedEntries = LinkedHashMap<String, String>()
                            bridge.use {
                                val elapsed = measureTimeMillis {
                                    missedHooks.forEach { h ->
                                        runCatching { h.loadDexClass(it, appCtx, updatedEntries) }
                                            .onFailure { e -> log(tagName, "${h.tagName} loadDexClass failed", e) }
                                    }
                                }
                                log(tagName, "$processName: DexKit scanned ${missedHooks.size}/${dexHooks.size} hooks in ${elapsed}ms")
                            }
                            if (fingerprint != null && updatedEntries.isNotEmpty()) {
                                val merged = LinkedHashMap<String, String>()
                                cachedEntries.forEach { (k, v) ->
                                    if (!k.startsWith("meta.")) merged[k] = v
                                }
                                merged.putAll(updatedEntries)
                                writeCacheAtomically(cacheFile, fingerprint, merged)
                            }
                        }
                    }
                }

                hooks.forEach { h ->
                    runCatching { h.hook(configPreferences, appCtx) }
                        .onFailure { e -> log(tagName, "${h.tagName} hook failed", e) }
                }
            }.onFailure { e ->
                log(tagName, "callApplicationOnCreate hook failed", e)
            }
        }
    }
}


