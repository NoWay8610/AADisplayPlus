package io.github.nitsuya.aa.display.xposed.hook

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.IPackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Display
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.IsSystemEnv
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.PhoneDisplayNightMode
import io.github.nitsuya.aa.display.util.PhoneDisplayNightModePolicy
import io.github.nitsuya.aa.display.util.PowerPressAction
import io.github.nitsuya.aa.display.util.PowerPressPolicy
import io.github.nitsuya.aa.display.util.ProjectionCompatibility
import io.github.nitsuya.aa.display.util.DisplayCreationNames
import io.github.nitsuya.aa.display.xposed.BridgeService
import io.github.nitsuya.aa.display.xposed.CoreManagerService
import io.github.nitsuya.aa.display.xposed.ManagedHookHandle
import io.github.nitsuya.aa.display.xposed.RemoteConfigProvider
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.getObject
import io.github.nitsuya.aa.display.xposed.getObjectAs
import io.github.nitsuya.aa.display.xposed.invokeMethod
import io.github.nitsuya.aa.display.xposed.log
import io.github.nitsuya.aa.display.xposed.util.Instances
import io.github.qauxv.util.Initiator
import java.util.Collections
import java.lang.reflect.Method
import java.lang.reflect.Field
import java.lang.reflect.Modifier

object AndroidHook : BaseHook() {
    override val tagName: String = "AAD_AndroidHook"

    private var runtimeContext: XposedRuntimeContext? = null

    fun loadSystemClass(className: String): Class<*>? =
        runtimeContext?.let { runCatching { it.loadClass(className) }.getOrNull() }
            ?: runCatching { Initiator.getHostClassLoader()?.loadClass(className) }.getOrNull()

    override fun init(ctx: XposedRuntimeContext) {
        runtimeContext = ctx
        Initiator.init(ctx.classLoader)
        CoreManagerService.setConfigProvider(RemoteConfigProvider(ctx, AADisplayConfig.ConfigName, CoreManagerService.TAG))
        log(tagName, "xposed init")

        hookPackageService(ctx)
        hookActivityManagerService(ctx)
        hookDisplayLaunchPermission(ctx)
        hookDisplayGroupIsolation(ctx)
        hookPhoneDisplayNightMode(ctx)
        Power.install(ctx)
        CarLocationHook.init(ctx)
    }

    private fun hookPackageService(ctx: XposedRuntimeContext) {
        runCatching {
            var serviceManagerHooks: List<ManagedHookHandle> = emptyList()
            val addServiceMethods = ctx.findAllMethods("android.os.ServiceManager") {
                name == "addService"
                    && parameterCount >= 2
                    && parameterTypes[0] == String::class.java
                    && IBinder::class.java.isAssignableFrom(parameterTypes[1])
            }
            serviceManagerHooks = addServiceMethods.map { method ->
                ctx.hookBefore(method) { param ->
                    if (param.args.getOrNull(0) == "package") {
                        val binder = param.args.getOrNull(1) as? IBinder ?: return@hookBefore
                        val pms = (binder as? IPackageManager)
                            ?: IPackageManager.Stub.asInterface(binder)
                            ?: return@hookBefore
                        log(tagName, "Got pms: $pms")
                        runCatching {
                            BridgeService.register(ctx, pms)
                            serviceManagerHooks.forEach { it.unhook() }
                            log(tagName, "Bridge service injected")
                        }.onFailure {
                            log(tagName, "System service crashed", it)
                        }
                    }
                }
            }
            if (serviceManagerHooks.isEmpty()) {
                log(tagName, "no ServiceManager.addService overload found")
            }
        }.onFailure {
            log(tagName, "ServiceManager.addService", it)
        }
    }

    private fun hookActivityManagerService(ctx: XposedRuntimeContext) {
        runCatching {
            var constructorHooks: List<ManagedHookHandle> = emptyList()
            val constructors = ctx.findAllConstructors("com.android.server.am.ActivityManagerService") {
                parameterTypes.isNotEmpty() && parameterTypes[0] == Context::class.java
            }
            constructorHooks = constructors.map { constructor ->
                ctx.hookAfter(constructor) { param ->
                    constructorHooks.forEach { it.unhook() }
                    CoreManagerService.systemContext = param.thisObject!!.getObjectAs("mUiContext")
                    log(tagName, "get systemUiContext")
                }
            }
            if (constructorHooks.isEmpty()) {
                log(tagName, "no constructor with parameterTypes[0] == Context found")
            }
        }.onFailure {
            log(tagName, "ActivityManagerService constructor", it)
        }

        runCatching {
            var systemReadyHooks: List<ManagedHookHandle> = emptyList()
            val methods = ctx.findAllMethods("com.android.server.am.ActivityManagerService") {
                name == "systemReady"
            }
            systemReadyHooks = methods.map { method ->
                ctx.hookAfter(method) {
                    systemReadyHooks.forEach { it.unhook() }
                    runCatching {
                        CoreManagerService.systemReady()
                        log(tagName, "system ready")
                    }.onFailure { error ->
                        log(tagName, "systemReady callback", error)
                    }
                }
            }
            if (systemReadyHooks.isEmpty()) {
                log(tagName, "no ActivityManagerService.systemReady overload found")
            }
        }.onFailure {
            log(tagName, "ActivityManagerService.systemReady", it)
        }
    }

    private fun hookDisplayLaunchPermission(ctx: XposedRuntimeContext) {
        val className = "com.android.server.wm.ActivityTaskSupervisor"
        runCatching {
            val methods = ctx.loadClass(className).declaredMethods.asIterable()
            val intType = Integer.TYPE
            val selected = ProjectionCompatibility.selectLaunchPermission(methods, ActivityInfo::class.java) {
                ctx.loadClass("com.android.server.wm.TaskDisplayArea")
            } ?: error("missing or ambiguous launch permission signature")
            var taskAreaDisplayId: Method? = null
            if (selected.name == "isCallerAllowedToLaunchOnTaskDisplayArea") {
                val taskArea = ctx.loadClass("com.android.server.wm.TaskDisplayArea")
                taskAreaDisplayId = ProjectionCompatibility.select(taskArea.methods.asIterable(),
                    "getDisplayId", intType).method ?: error("missing or ambiguous TaskDisplayArea.getDisplayId")
            }
            ctx.hookAfter(selected) { param ->
                if (param.result != false) return@hookAfter
                val requestedDisplay = if (taskAreaDisplayId == null) param.args.getOrNull(2) as? Int else {
                    runCatching { taskAreaDisplayId.invoke(param.args.getOrNull(2)) as? Int }.getOrNull()
                }
                if (ProjectionCompatibility.allowProjectionLaunch(param.result, CoreManagerService.getDisplayIds(), requestedDisplay)) {
                    param.result = true
                }
            }
            log(tagName, "display launch permission hook installed: ${selected.name}")
        }.onFailure {
            log(tagName, "display launch permission feature disabled", it)
        }
    }

    private fun hookDisplayGroupIsolation(ctx: XposedRuntimeContext) {
        val getterName = ProjectionCompatibility.groupGetter(Build.VERSION.SDK_INT) ?: return
        runCatching {
            val logical = ctx.loadClass("com.android.server.display.LogicalDisplay")
            val device = ctx.loadClass("com.android.server.display.DisplayDevice")
            val info = ctx.loadClass("com.android.server.display.DisplayDeviceInfo")
            fun required(type: Class<*>, name: String, result: Class<*>, vararg params: Class<*>): Method =
                ProjectionCompatibility.select(type.declaredMethods.asIterable(), name, result, *params).method
                    ?: error("missing or ambiguous ${type.simpleName}.$name")
            val getter = required(logical, getterName, String::class.java)
            val setter = required(logical, "setDisplayGroupNameLocked", Void.TYPE, String::class.java)
            val primary = required(logical, "getPrimaryDisplayDeviceLocked", device)
            val deviceInfo = required(device, "getDisplayDeviceInfoLocked", info)
            val name = info.getDeclaredField("name").also {
                check(it.type == String::class.java && !Modifier.isStatic(it.modifiers))
                it.isAccessible = true
            }
            val method = required(ctx.loadClass("com.android.server.display.LogicalDisplayMapper"),
                "assignDisplayGroupLocked", Void.TYPE, logical)
            val members = DisplayGroupIsolation.Members(getter, setter, primary, deviceInfo, name)
            ctx.hookBefore(method) { param ->
                DisplayGroupIsolation.claimIfExpected(param.args.getOrNull(0), members)
            }
            log(tagName, "auxiliary display group naming installed: sdk=${Build.VERSION.SDK_INT}, getter=$getterName")
        }.onFailure {
            log(tagName, "display group isolation hook failed", it)
        }
    }

    private fun hookPhoneDisplayNightMode(ctx: XposedRuntimeContext) {
        val displayContentClassName = "com.android.server.wm.DisplayContent"
        runCatching {
            val displayContentClass = ctx.loadClass(displayContentClassName)
            val getDisplayId = ctx.findMethod(displayContentClass, findSuper = true) {
                name == "getDisplayId" && parameterCount == 0 && returnType == Integer.TYPE
            }
            val method = ctx.findAllMethods(displayContentClass, findSuper = false) {
                name == "onConfigurationChanged" &&
                    parameterCount == 1 &&
                    parameterTypes[0] == Configuration::class.java
            }.firstOrNull() ?: ctx.findAllMethods(displayContentClass, findSuper = true) {
                name == "onConfigurationChanged" &&
                    parameterCount == 1 &&
                    parameterTypes[0] == Configuration::class.java
            }.firstOrNull()
                ?: error("missing DisplayContent.onConfigurationChanged(Configuration)")

            var lastNonCarNightBits: Int? = null
            ctx.hookBefore(method) { param ->
                val displayContent = param.thisObject ?: return@hookBefore
                if (displayContent.javaClass.name != displayContentClassName) return@hookBefore
                val displayId = runCatching { getDisplayId.invoke(displayContent) as? Int }.getOrNull()
                    ?: return@hookBefore
                if (displayId != Display.DEFAULT_DISPLAY) return@hookBefore
                val incoming = param.args.getOrNull(0) as? Configuration ?: return@hookBefore

                val projectionActive = PhoneDisplayNightModePolicy.shouldInterceptDisplayZeroNightMode(
                    uiMode = incoming.uiMode,
                    hasActiveProjectionDisplay = CoreManagerService.getDisplayIds().isNotEmpty(),
                )
                if (!projectionActive) {
                    PhoneDisplayNightModePolicy.extractValidNightBits(incoming.uiMode)?.let {
                        lastNonCarNightBits = it
                    }
                    return@hookBefore
                }

                val mode = PhoneDisplayNightMode.fromConfig(
                    AADisplayConfig.PhoneDisplayNightMode.get(CoreManagerService.config),
                )
                if (mode == PhoneDisplayNightMode.DEFAULT) return@hookBefore

                val settingsNightMode = if (mode == PhoneDisplayNightMode.FOLLOW_PHONE && lastNonCarNightBits == null) {
                    runCatching {
                        Settings.Secure.getInt(CoreManagerService.systemContext.contentResolver, "ui_night_mode", -1)
                    }.getOrNull()
                } else {
                    null
                }
                val targetBits = PhoneDisplayNightModePolicy.resolveTargetNightBits(
                    mode = mode,
                    lastNonCarNightBits = lastNonCarNightBits,
                    settingsUiNightMode = settingsNightMode,
                )
                val newUiMode = PhoneDisplayNightModePolicy.applyNightBitsIfChanged(incoming.uiMode, targetBits)
                    ?: return@hookBefore

                val adjusted = Configuration(incoming)
                adjusted.uiMode = newUiMode
                param.args[0] = adjusted
                log(
                    tagName,
                    "phoneDisplayNightMode: Display 0 uiMode 0x${incoming.uiMode.toString(16)} -> 0x${newUiMode.toString(16)} (mode=${mode.configValue})",
                )
            }
            log(tagName, "phone display night mode hook installed: ${method.declaringClass.simpleName}.${method.name}")
        }.onFailure {
            log(tagName, "phone display night mode hook disabled", it)
        }
    }

    object Power {
        private val hookLock = Any()

        @Volatile
        private var hookPower: ManagedHookHandle? = null

        @Volatile
        private var active: Boolean = false

        fun isHooked(): Boolean = hookPower != null

        fun isActive(): Boolean = active

        private fun resolveBeganFromNonInteractive(pwm: Any?): Boolean {
            val fromDetector = runCatching {
                pwm?.getObject("mSingleKeyGestureDetector")
                    ?.invokeMethod("beganFromNonInteractive") as? Boolean
            }.getOrNull()
            return fromDetector ?: !runCatching { Instances.powerManager.isInteractive }.getOrDefault(true)
        }

        fun install(ctx: XposedRuntimeContext? = runtimeContext): Boolean {
            synchronized(hookLock) {
                if (hookPower != null) return true
                if (!IsSystemEnv || ctx == null) {
                    log(tagName, "Power.install skipped: isSystemEnv=$IsSystemEnv, ctxPresent=${ctx != null}")
                    return false
                }
                hookPower = runCatching {
                    val methods = ctx.findAllMethods("com.android.server.policy.PhoneWindowManager") {
                        name == "powerPress" && parameterCount >= 2
                    }
                    log(tagName, "Found ${methods.size} powerPress methods")
                    val method = methods.firstOrNull { it.parameterCount == 3 }
                        ?: methods.firstOrNull()
                        ?: throw NoSuchMethodException("No powerPress method found in PhoneWindowManager")
                    log(tagName, "Hooking powerPress permanently: params=${method.parameterTypes.map { it.simpleName }}")
                    ctx.hookBefore(method) { param ->
                        if (!active) return@hookBefore
                        val event = PowerPressPolicy.parsePowerPressArgs(param.args.toTypedArray()) {
                            resolveBeganFromNonInteractive(param.thisObject)
                        }
                        log(tagName, "powerPress intercepted: count=${event.count}, displayId=${event.displayId}, beganFromNonInteractive=${event.beganFromNonInteractive}")
                        when (PowerPressPolicy.decideAction(event)) {
                            PowerPressAction.PASS_THROUGH -> Unit
                            PowerPressAction.ENSURE_DISPLAY_ON_AND_PASS_THROUGH -> {
                                CoreManagerService.setDisplayPowerSync(true)
                            }
                            PowerPressAction.TOGGLE_AND_CONSUME_IF_SUCCEEDED -> {
                                val success = CoreManagerService.toggleDisplayPowerSync()
                                if (success) {
                                    param.returnEarly(null)
                                } else {
                                    log(tagName, "Display power off failed, falling through to system default")
                                }
                            }
                        }
                    }
                }.onFailure {
                    log(tagName, "Power PhoneWindowManager.powerPress install failed", it)
                }.getOrNull()
                return hookPower != null
            }
        }

        fun ensureHooked(): Boolean = install(runtimeContext)

        fun setActive(enabled: Boolean): Boolean {
            active = enabled
            if (enabled && !isHooked()) {
                val recovered = ensureHooked()
                log(tagName, "Power.setActive(true): recovery attempted, hooked=$recovered")
                return recovered
            }
            return isHooked()
        }

        fun hook(): Boolean = setActive(true)

        fun unHook() {
            setActive(false)
        }
    }

    object DisplayGroupIsolation {
        private const val DISPLAY_NAME_PREFIX = "AADisplay-"
        private const val GROUP_NAME_PREFIX = "io.github.nitsuya.aadisplay.projection."

        private val displayNames = DisplayCreationNames()

        fun <T> duringCreation(displayName: String, create: () -> T): T =
            displayNames.duringCreation(displayName, create)

        data class Members(val getter: Method, val setter: Method, val primary: Method, val info: Method, val name: Field)

        fun claimIfExpected(logicalDisplay: Any?, members: Members) {
            if (logicalDisplay == null) return
            runCatching {
                val groupName = members.getter.invoke(logicalDisplay) as? String
                if (!groupName.isNullOrEmpty()) return
                val displayDevice = members.primary.invoke(logicalDisplay) ?: return
                val displayDeviceInfo = members.info.invoke(displayDevice) ?: return
                val displayName = members.name.get(displayDeviceInfo) as? String ?: return
                if (!displayNames.canName(groupName, displayName)) return

                val newGroupName = GROUP_NAME_PREFIX + displayName.removePrefix(DISPLAY_NAME_PREFIX)
                members.setter.invoke(logicalDisplay, newGroupName)
                log(tagName, "auxiliary display group name requested: $displayName -> $newGroupName")
            }.onFailure {
                log(tagName, "display group isolation failed", it)
            }
        }
    }

    object FuckAppUseApplicationContext {
        private val appInitUseDisplay = Collections.synchronizedMap(HashMap<String, Int>())
        private var activityTaskManagerServiceStartProcessAsyncHook: ManagedHookHandle? = null
        private var applicationThreadBindApplicationHook: ManagedHookHandle? = null

        fun hook() {
            unHook()
            val ctx = runtimeContext
            if (!IsSystemEnv || ctx == null) return

            activityTaskManagerServiceStartProcessAsyncHook = runCatching {
                ctx.hookBefore(ctx.findMethod("com.android.server.wm.ActivityTaskManagerService") {
                    name == "startProcessAsync"
                }) { param ->
                    try {
                        val activityRecord = param.args[0] ?: return@hookBefore
                        val displayId = activityRecord.invokeMethod("getDisplayId") as Int
                        val packageName = activityRecord.getObject("packageName") as String
                        if (displayId == 0) {
                            appInitUseDisplay.remove(packageName)
                            return@hookBefore
                        }
                        appInitUseDisplay[packageName] = displayId
                    } catch (e: Exception) {
                        log(tagName, "activityTaskManagerService_startProcessAsync Hook Exception", e)
                    }
                }
            }.onFailure {
                log(tagName, "FuckAppUseAppContext ActivityTaskManagerService.startProcessAsync method", it)
            }.getOrNull()

            applicationThreadBindApplicationHook = runCatching {
                ctx.hookBefore(ctx.findMethod("android.app.IApplicationThread\$Stub\$Proxy") {
                    name == "bindApplication"
                }) { param ->
                    try {
                        val configuration = param.args.getOrNull(15)
                        if (configuration !is Configuration) {
                            return@hookBefore
                        }
                        val packageName = (param.args[0] as String).substringBeforeLast(":")
                        if (appInitUseDisplay.containsKey(packageName)) {
                            val densityDpi = appInitUseDisplay[packageName]?.let {
                                CoreManagerService.getDensityDpiForDisplay(it)
                            } ?: CoreManagerService.getDensityDpi()
                            if (densityDpi != 0) {
                                configuration.densityDpi = densityDpi
                            }
                        }
                    } catch (e: Exception) {
                        log(tagName, "applicationThread_bindApplication Hook Exception", e)
                    }
                }
            }.onFailure {
                log(tagName, "FuckAppUseAppContext IApplicationThread.bindApplication method", it)
            }.getOrNull()
        }

        fun unHook() {
            appInitUseDisplay.clear()
            activityTaskManagerServiceStartProcessAsyncHook?.unhook()
            activityTaskManagerServiceStartProcessAsyncHook = null

            applicationThreadBindApplicationHook?.unhook()
            applicationThreadBindApplicationHook = null
        }
    }
}
