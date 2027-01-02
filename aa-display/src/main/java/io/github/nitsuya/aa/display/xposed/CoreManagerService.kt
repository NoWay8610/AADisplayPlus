package io.github.nitsuya.aa.display.xposed

import android.annotation.SuppressLint
import android.app.*
import android.content.*
import android.location.Location
import android.os.*
import android.view.*
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.model.RecentTask
import io.github.nitsuya.aa.display.ui.aa.AaVirtualDisplayAdapter
import io.github.nitsuya.aa.display.ui.window.DisplayWindow
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.ControllerPanelState
import io.github.nitsuya.aa.display.util.ControllerPositionPolicy
import io.github.nitsuya.aa.display.util.AADisplayLogger
import io.github.nitsuya.aa.display.util.ProjectionOwner
import io.github.nitsuya.aa.display.xposed.hook.AndroidHook
import io.github.nitsuya.aa.display.xposed.hook.CarLocationHook
import io.github.nitsuya.aa.display.xposed.util.Instances
import io.github.nitsuya.template.bases.runIO
import io.github.nitsuya.template.bases.runMain
import io.github.qauxv.ui.CommonContextWrapper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

class CoreManagerService private constructor(): ICoreManager.Stub() {
    companion object {
        const val TAG = "CoreManagerService"

        val instance: CoreManagerService by lazy {
            CoreManagerService().apply {
                log(TAG, "AADisplay service initialized")
            }
        }

        @SuppressLint("StaticFieldLeak")
        private lateinit var systemContextHost: Context
        var systemContext: Context
            get() = systemContextHost
            set(value) {
                log(TAG, "SystemContext.params is null: ${value.params}")
                systemContextHost = value.createContext(value.params ?: ContextParams.Builder().build())
            }

        @Volatile
        private var configProvider: ConfigProvider = EmptyConfigProvider(TAG)

        @Volatile
        private var cachedConfig: SharedPreferences? = null

        fun setConfigProvider(provider: ConfigProvider) {
            configProvider = provider
            cachedConfig = null
        }

        val config: SharedPreferences?
            get() = cachedConfig ?: configProvider.getPreferences().also {
                cachedConfig = it
            }

        fun reloadConfig(): SharedPreferences? {
            configProvider.reload()
            cachedConfig = null
            return config
        }

        @Volatile
        private var syncedLauncherPackageSet: Boolean = false
        @Volatile
        private var syncedLauncherPackage: String? = null
        @Volatile
        private var syncedHomePackageSet: Boolean = false
        @Volatile
        private var syncedHomePackage: String? = null

        fun resolveLauncherPackage(prefs: SharedPreferences? = config): String? {
            return if (syncedLauncherPackageSet) {
                syncedLauncherPackage
            } else {
                AADisplayConfig.LauncherPackage.get(prefs)
            }
        }

        fun resolveHomePackage(prefs: SharedPreferences? = config): String? {
            return if (syncedHomePackageSet) {
                syncedHomePackage
            } else {
                AADisplayConfig.HomePackage.get(prefs)
            }
        }

        @Volatile
        private var syncedShowFloatingControllerSet: Boolean = false
        @Volatile
        private var syncedShowFloatingController: Boolean = true

        fun resolveShowFloatingController(prefs: SharedPreferences? = config): Boolean {
            return if (syncedShowFloatingControllerSet) {
                syncedShowFloatingController
            } else {
                AADisplayConfig.ShowFloatingController.get(prefs)
            }
        }

        private var mDisplayWindow: DisplayWindow? = null
        private val projectionOwner = ProjectionOwner<AaVirtualDisplayAdapter>()
        private var mAaVirtualDisplayAdapter: AaVirtualDisplayAdapter?
            get() = projectionOwner.current
            set(value) { projectionOwner.current = value }
        private val secondaryProjectionOwner = ProjectionOwner<AaVirtualDisplayAdapter>()
        private var mSecondaryVirtualDisplayAdapter: AaVirtualDisplayAdapter?
            get() = secondaryProjectionOwner.current
            set(value) { secondaryProjectionOwner.current = value }

        /**
         * Synchronous display power toggle for use from power button hook.
         * Returns true if display power off/on succeeded, false if it failed.
         */
        fun toggleDisplayPowerSync(): Boolean {
            return mDisplayWindow?.toggleDisplayPower() ?: false
        }

        fun setDisplayPowerSync(displayPower: Boolean): Boolean {
            return mDisplayWindow?.toggleDisplayPower(displayPower) ?: false
        }

        @SuppressLint("UnspecifiedRegisterReceiverFlag")
        fun systemReady() {
            AADisplayLogger.enabled = AADisplayConfig.DebugInputInjectionLog.get(config)
            log(TAG, "AADisplayLogger.enabled=${AADisplayLogger.enabled}")
//            systemContext.registerReceiver(CoreBroadcastReceiver, IntentFilter().apply {
//                addAction("com.google.android.gearhead.ASSISTANT_STATE_CHANGED")
//                addAction("com.google.android.apps.auto.carservice.service.impl.NEARBY_ACTION_STOP_PROJECTION")
//                addAction("com.google.android.gms.car.STARTUP_LATENCY_MEASUREMENT_EVENT")
//                addAction("com.google.android.gms.car.FRX")
//                addAction("com.google.android.gms.car.DISCONNECTED")
//                addAction("com.google.android.gms.car.BIND_CAR_INPUT")
//                addAction("com.google.android.gms.car.PROJECTION_STARTED")
//                addAction("com.google.android.gms.car.PROJECTION_ENDED")
//                addAction("com.google.android.gms.car.FIRST_ACTIVITY")
//            })

            TipUtil.init(systemContext, "[AADisplay] ")
            Instances.init(systemContext)
            if (!AndroidHook.Power.isHooked()) {
                val recovered = AndroidHook.Power.ensureHooked()
                log(TAG, "systemReady: power hook recovery result=$recovered")
            }

//            runIO {
//                try{
//                    com.google.android.gms.car.a::class.java.invokeStaticMethod("b", args(systemContext), argTypes(Context::class.java))
//                    val classDynamicApiFactory = com.google.android.gms.car.a::class.java.field("a", true, Class::class.java).get(null)
//                    val instance = PathClassLoader(
//                        "/data/local/car_sdk_impl/sdk_impl.jar",
//                        CarSdkClassLoader(this.javaClass.classLoader)
//                    )
//                    instance.loadClass("com.google.android.gms.car.internal.GmsVersionChecker").invokeStaticMethod("disableGmsVersionChecks")
//                    instance.loadClass("com.google.android.gms.car.CarVersionUtils").invokeStaticMethod("versionCheck")
//                    classDynamicApiFactory.field("instance", true, ClassLoader::class.java).set(null, instance)
//                    val car = Car.createCar(systemContext, object: CarConnectionCallback(){
//                        override fun onConnected(car: Car) {
//                            log(TAG, "AA已连接")
//                            val carManager = car.getCarManager("car_1p")
//                            Companion.instance?.showToast("AA carManager: ${carManager!=null} -> ${carManager?.javaClass?.name}")
//                            log(TAG, "AA carManager: ${carManager!=null} -> ${carManager?.javaClass?.name}") //CarFirstPartyManager
//                            Companion.instance?.showToast("AA已连接")
//                        }
//                        override fun onDisconnected(car: Car) {
//                            log(TAG, "AA已断开")
//                            Companion.instance?.showToast("AA 已断开")
//                        }
//                    }).apply {
//                        connect()
//                        log(TAG, "AA初始化完成")
//                        Companion.instance?.showToast("AA初始化完成")
//                    }
//                    if(car == null){
//                        Companion.instance?.showToast("AA初始化失败")
//                        log(TAG, "AA初始化失败")
//                    }
//                } catch (e: Throwable){
//                    Companion.instance?.showToast("AA初始化异常:" + e.message)
//                    log(TAG, "AA初始化异常", e)
//                }
//            }
        }

        fun getDisplayId(): Int{
            return mAaVirtualDisplayAdapter?.mDisplayId ?: Display.INVALID_DISPLAY
        }

        fun getDisplayIds(): Set<Int> {
            val ids = LinkedHashSet<Int>(2)
            val primary = mAaVirtualDisplayAdapter?.mDisplayId ?: Display.INVALID_DISPLAY
            val secondary = mSecondaryVirtualDisplayAdapter?.mDisplayId ?: Display.INVALID_DISPLAY
            if (primary > Display.DEFAULT_DISPLAY) ids.add(primary)
            if (secondary > Display.DEFAULT_DISPLAY) ids.add(secondary)
            return ids
        }

        fun getDensityDpi(): Int{
            return mAaVirtualDisplayAdapter?.mDensityDpi ?: 0
        }

        fun getDensityDpiForDisplay(displayId: Int): Int {
            return adapterForDisplayId(displayId)?.mDensityDpi ?: getDensityDpi()
        }

        private fun adapterForDisplayId(displayId: Int): AaVirtualDisplayAdapter? {
            if (displayId <= Display.DEFAULT_DISPLAY) return null
            val primary = mAaVirtualDisplayAdapter
            if (primary != null && primary.mDisplayId == displayId) return primary
            val secondary = mSecondaryVirtualDisplayAdapter
            if (secondary != null && secondary.mDisplayId == displayId) return secondary
            return null
        }
    }

    override fun getVersionName(): String {
        return BuildConfig.VERSION_NAME
    }

    override fun getVersionCode(): Int {
        return BuildConfig.VERSION_CODE
    }

    override fun getUid(): Int {
        return Process.myUid()
    }

    override fun getBuildTime(): Long {
        return BuildConfig.BUILD_TIME
    }

    override fun onCreateDisplay(width: Int, height: Int, densityDpi: Int, listener: IVirtualDisplayCreatedListener){
        runMain {
            mAaVirtualDisplayAdapter?.takeIf { it.isReady }?.apply {
                configProvider.reload()
                cachedConfig = null
                onReconnected(width, height, densityDpi)
                runCatching {
                    val window = mDisplayWindow
                    if (window == null) {
                        log(TAG, "onCreateDisplay(reconnect): mDisplayWindow is null; recreating")
                        mDisplayWindow = DisplayWindow(CommonContextWrapper.createAppCompatContext(systemContext), this, width, height, densityDpi)
                    } else {
                        window.onResume(width, height)
                    }
                }
                    .onFailure { log(TAG, "auxiliary reconnect failed; core display remains usable", it) }
                if (projectionOwner.current === this && isReady) runCatching {
                    listener.onAvailableDisplay(this.mDisplayId, false)
                }.onFailure { log(TAG, "display reconnect listener unavailable", it) }
                return@runMain
            }
            // A pending bind belongs to a session too. Retire it before accepting a newer request.
            mAaVirtualDisplayAdapter?.let { pending ->
                if (projectionOwner.clear(pending)) pending.onDestroy()
            }
            configProvider.reload()
            cachedConfig = null
            config?.apply {
                log(TAG, "config: ${this.all.map { "${it.key}=${it.value}[${it.value?.javaClass?.name}]" }.joinToString() }")
            }
            val adapter = AaVirtualDisplayAdapter(systemContext, config, onReady = {
                if (projectionOwner.current !== this) {
                    onDestroy()
                    return@AaVirtualDisplayAdapter
                }
                onConnected(width, height, densityDpi) { displayId ->
                    if (projectionOwner.current === this && isReady) runCatching {
                        listener.onAvailableDisplay(displayId, true)
                    }.onFailure { log(TAG, "display ready listener unavailable", it) }
                }
                if (projectionOwner.current === this && isReady) {
                    runCatching {
                        mDisplayWindow?.onDestroyPromptly()
                        if (projectionOwner.current === this && isReady) {
                            mDisplayWindow = DisplayWindow(CommonContextWrapper.createAppCompatContext(systemContext), this, width, height, densityDpi)
                        }
                    }.onFailure { log(TAG, "auxiliary display controls unavailable; core display remains usable", it) }
                }
            }, onFailure = { failed ->
                // A late failure from a retired bind must not clear a newer adapter.
                projectionOwner.clear(failed)
            })
            mAaVirtualDisplayAdapter = adapter
            adapter.initialize()
        }
    }

    override fun setDisplaySurface(surface: Surface?){
        runMain {
            mAaVirtualDisplayAdapter?.setSurface(surface)
        }
    }

    override fun onDestroyDisplay(){
        runMain {
            val secondary = mSecondaryVirtualDisplayAdapter
            if (secondary != null && secondaryProjectionOwner.clear(secondary)) {
                runCatching { secondary.onDestroy() }
                    .onFailure { log(TAG, "secondary teardown failed", it) }
            }
            val adapter = mAaVirtualDisplayAdapter ?: return@runMain
            val window = mDisplayWindow
            val cleanup = {
                if (projectionOwner.clear(adapter)) {
                    adapter.onDestroy()
                    if (mDisplayWindow === window) mDisplayWindow = null
                }
            }
            if (window == null) cleanup() else runCatching {
                window.onDestroy(cleanup)
            }.onFailure {
                log(TAG, "auxiliary teardown failed; releasing core session", it)
                cleanup()
            }
        }
    }

    override fun startLauncher() {
        startLauncherOnDisplay(getDisplayId())
    }

    override fun startActivity(packageName: String, userId: Int) {
        runIO {
            mAaVirtualDisplayAdapter?.run {
                startActivity(packageName, userId)
            }
        }
    }

    override fun startTaskId(taskId: Int, packageName: String, userId: Int) {
        runIO {
            mAaVirtualDisplayAdapter?.startTaskId(taskId, packageName, userId)
        }
    }

    override fun moveTaskId(taskId: Int, isVirtualDisplay: Boolean) {
        runIO {
            mAaVirtualDisplayAdapter?.moveTaskId(taskId, isVirtualDisplay)
        }
    }

    override fun moveTaskToFront(taskId: Int) {
        runIO {
            mAaVirtualDisplayAdapter?.moveTaskToFront(taskId)
        }
    }

    override fun moveSecondTaskToFront() {
        runIO {
            mAaVirtualDisplayAdapter?.moveSecondTaskToFront()
        }
    }

    @SuppressLint("MissingPermission")
    override fun removeTask(taskId: Int){
        runIO {
            mAaVirtualDisplayAdapter?.removeTask(taskId)
        }
    }

    override fun pressKey(action: Int) {
        val adapter = mAaVirtualDisplayAdapter
        runIO {
            adapter?.onPressKey(action)
        }
    }

    override fun touch(event: MotionEvent) {
        val ident = Binder.clearCallingIdentity()
        try {
            mAaVirtualDisplayAdapter?.onTouch(event)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

//    private var repairDownTime: Long = Long.MIN_VALUE
//    fun touch2(event: MotionEvent, ratio: Float, repairDownTime: Long) {
//        mAaVirtualDisplayAdapter?.run {
//            val pointerCoords: Array<MotionEvent.PointerCoords?> = arrayOfNulls(event.pointerCount)
//            val pointerProperties: Array<MotionEvent.PointerProperties?> = arrayOfNulls(event.pointerCount)
//            val oldCoords = MotionEvent.PointerCoords()
//            for (i in 0 until event.pointerCount) {
//                val pointerProperty = MotionEvent.PointerProperties()
//                event.getPointerCoords(i, oldCoords)
//                event.getPointerProperties(i, pointerProperty)
//                pointerCoords[i] = MotionEvent.PointerCoords()
//                pointerCoords[i]!!.apply {
//                    x = if(ratio == 1f) oldCoords.x else oldCoords.x / ratio
//                    y = if(ratio == 1f) oldCoords.y else oldCoords.y / ratio
//                }
//                pointerProperties[i] = pointerProperty
//            }
//
//            val newEvent = MotionEvent.obtain(
//                if(repairDownTime == Long.MIN_VALUE) event.downTime else repairDownTime,
//                if(repairDownTime == Long.MIN_VALUE) event.eventTime else SystemClock.uptimeMillis(),
//                event.action,
//                event.pointerCount,
//                pointerProperties,
//                pointerCoords,
//                event.metaState,
//                event.buttonState,
//                event.xPrecision,
//                event.yPrecision,
//                event.deviceId,
//                event.edgeFlags,
//                event.source,
//                event.flags
//            )
//            onTouch(event)
//            newEvent.recycle()
//        }
//    }

    override fun toggleDisplayPower() {
        runIO {
            mDisplayWindow?.toggleDisplayPower()
        }
    }

    override fun displayPower(displayPower: Boolean) {
        runIO {
            mDisplayWindow?.toggleDisplayPower(displayPower)
        }
    }

    override fun addMirror(surfaceControl: SurfaceControl) {
        runIO {
            mAaVirtualDisplayAdapter?.addMirror(surfaceControl)
        }
    }

    override fun removeMirror(surfaceControl: SurfaceControl){
        runIO {
            mAaVirtualDisplayAdapter?.removeMirror(surfaceControl)
        }
    }

    override fun getRecentTask(): RecentTask {
        return runBlocking(Dispatchers.IO){
            mAaVirtualDisplayAdapter?.getRecentTask() ?: RecentTask(emptyList(), emptyList())
        }
    }

    @SuppressLint("RestrictedApi")
    override fun testCode(action: String){
//        runMain {
//            try {
//                when (action) {
//                    "displayPowerMode" -> {
//                        try{
//                            val internalDisplayToken = SurfaceControlHidden.getInternalDisplayToken()
//                            SurfaceControlHidden.setDisplayPowerMode(internalDisplayToken, 0) // POWER_MODE_OFF-0  POWER_MODE_NORMAL-2
//                        } catch (e: Throwable){
//                            log(TAG, "DisplayToken", e)
//                        }
//                    }
//                    "aaSdk" -> {
//                        try{
//                            com.google.android.gms.car.a::class.java.invokeStaticMethod("b", args(systemContext), argTypes(Context::class.java))
//                            val classDynamicApiFactory = com.google.android.gms.car.a::class.java.field("a", true, Class::class.java).get(null)
//                            val instance = PathClassLoader(
//                                "/data/local/car_sdk_impl/sdk_impl.jar",
//                                CarSdkClassLoader(this.javaClass.classLoader)
//                            )
//                            classDynamicApiFactory.field("instance", true, ClassLoader::class.java).set(null, instance)
//                            instance.loadClass("com.google.android.gms.car.internal.GmsVersionChecker").invokeStaticMethod("disableGmsVersionChecks")
//                            instance.loadClass("com.google.android.gms.car.CarVersionUtils").invokeStaticMethod("versionCheck")
//                            val car = Car.createCar(systemContext, object: CarConnectionCallback(){
//                                override fun onConnected(car: Car) {
//                                    log(TAG, "AA已连接")
//                                    TipUtil.showToast("AA已连接")
////                                    val carManager = car.getCarManager("car_1p")
////                                    showToast("AA carManager: ${carManager!=null} -> ${carManager?.javaClass?.name}")
////                                    log(TAG, "AA carManager: ${carManager!=null} -> ${carManager?.javaClass?.name}") //CarFirstPartyManager
//                                }
//                                override fun onDisconnected(car: Car) {
//                                    log(TAG, "AA已断开")
//                                    TipUtil.showToast("AA 已断开")
//                                }
//                            }).apply {
//                                connect()
//                                log(TAG, "AA初始化完成")
//                                TipUtil.showToast("AA初始化完成")
//                            }
//                            if(car == null){
//                                TipUtil.showToast("AA初始化失败")
//                                log(TAG, "AA初始化失败")
//                            }
//                        } catch (e: Throwable){
//                            TipUtil.showToast("AA初始化异常:" + e.message)
//                            log(TAG, "AA初始化异常", e)
//                        }
//                    }
//                }
//            }catch (e: Throwable){
//                TipUtil.showToast("TestCode[$action]: ${e.message}")
//                log(TAG, "TestCode[$action]:", e)
//            }
//        }
    }

    override fun toast(msg: String){
        runMain {
            TipUtil.showToast(msg)
        }
    }

    override fun printLog(tag: String, msg: String){
        runIO {
            log(tag, msg)
        }
    }

    override fun updateCarLocation(location: Location?, staleTimeoutMs: Long): Boolean {
        if (!BridgeService.isAuthorizedCaller()) return false
        return CarLocationHook.updateCarLocation(location, staleTimeoutMs)
    }

    override fun clearCarLocation() {
        if (!BridgeService.isAuthorizedCaller()) return
        CarLocationHook.clearCarLocation()
    }

    override fun setDisplayImePolicy(imePolicy: Int): Boolean {
        if (!BridgeService.isAuthorizedCaller()) return false
        if (imePolicy !in 0..2) return false
        configProvider.reload()
        cachedConfig = null
        return mAaVirtualDisplayAdapter?.updateImePolicy(imePolicy) ?: false
    }

    override fun onCreateSecondaryDisplay(width: Int, height: Int, densityDpi: Int, listener: IVirtualDisplayCreatedListener) {
        runMain {
            mSecondaryVirtualDisplayAdapter?.takeIf { it.isReady }?.apply {
                configProvider.reload()
                cachedConfig = null
                onReconnected(width, height, densityDpi)
                if (secondaryProjectionOwner.current === this && isReady) runCatching {
                    listener.onAvailableDisplay(this.mDisplayId, false)
                }.onFailure { log(TAG, "secondary display reconnect listener unavailable", it) }
                return@runMain
            }
            mSecondaryVirtualDisplayAdapter?.let { pending ->
                if (secondaryProjectionOwner.clear(pending)) pending.onDestroy()
            }
            configProvider.reload()
            cachedConfig = null
            val adapter = AaVirtualDisplayAdapter(
                context = systemContext,
                config = config,
                onReady = {
                    if (secondaryProjectionOwner.current !== this) {
                        onDestroy()
                        return@AaVirtualDisplayAdapter
                    }
                    onConnected(width, height, densityDpi) { displayId ->
                        if (secondaryProjectionOwner.current === this && isReady) runCatching {
                            listener.onAvailableDisplay(displayId, true)
                        }.onFailure { log(TAG, "secondary display ready listener unavailable", it) }
                    }
                },
                onFailure = { failed ->
                    secondaryProjectionOwner.clear(failed)
                },
                isSecondary = true,
            )
            mSecondaryVirtualDisplayAdapter = adapter
            adapter.initialize()
        }
    }

    override fun setSecondaryDisplaySurface(surface: Surface?) {
        runMain {
            mSecondaryVirtualDisplayAdapter?.setSurface(surface)
        }
    }

    override fun onDestroySecondaryDisplay() {
        runMain {
            mSecondaryVirtualDisplayAdapter?.let {
                if (secondaryProjectionOwner.clear(it)) it.onDestroy()
            }
        }
    }

    override fun touchOnDisplay(displayId: Int, event: MotionEvent) {
        val ident = Binder.clearCallingIdentity()
        try {
            adapterForDisplayId(displayId)?.onTouch(event)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    override fun pressKeyOnDisplay(displayId: Int, action: Int) {
        val adapter = adapterForDisplayId(displayId)
        runIO {
            adapter?.onPressKey(action)
        }
    }

    override fun startActivityOnDisplay(displayId: Int, packageName: String, userId: Int) {
        val adapter = adapterForDisplayId(displayId)
        runIO {
            adapter?.startActivity(packageName, userId)
        }
    }

    override fun moveOrStartPackageOnDisplay(displayId: Int, packageName: String, userId: Int) {
        val adapter = adapterForDisplayId(displayId)
        val searchIds = getDisplayIds()
        runIO {
            adapter?.moveOrStartPackage(packageName, userId, searchIds)
        }
    }

    override fun startLauncherOnDisplay(displayId: Int) {
        val adapter = adapterForDisplayId(displayId) ?: mAaVirtualDisplayAdapter ?: return
        val latestConfig = reloadConfig()
        val homePkg = resolveHomePackage(latestConfig)?.takeIf { it.isNotBlank() } ?: return
        val searchIds = getDisplayIds()
        runIO {
            adapter.moveOrStartPackage(homePkg, 0, searchIds)
        }
    }

    override fun getRecentTaskForDisplay(displayId: Int): RecentTask {
        val adapter = adapterForDisplayId(displayId) ?: mAaVirtualDisplayAdapter
        return runBlocking(Dispatchers.IO) {
            adapter?.getRecentTask() ?: RecentTask(emptyList(), emptyList())
        }
    }

    override fun moveTaskIdToDisplay(taskId: Int, targetDisplayId: Int) {
        runIO {
            if (targetDisplayId <= Display.DEFAULT_DISPLAY) {
                (mAaVirtualDisplayAdapter ?: mSecondaryVirtualDisplayAdapter)?.moveTaskId(taskId, false)
            } else {
                adapterForDisplayId(targetDisplayId)?.moveTaskId(taskId, true)
            }
        }
    }

    override fun moveSecondTaskToFrontOnDisplay(displayId: Int) {
        val adapter = adapterForDisplayId(displayId) ?: mAaVirtualDisplayAdapter
        runIO {
            adapter?.moveSecondTaskToFront()
        }
    }

    override fun updatePhoneNavSubDisplay(imageBytes: ByteArray?, fitMode: String?) {
        mDisplayWindow?.updatePhoneNavSubDisplay(imageBytes, fitMode)
    }

    override fun clearPhoneNavSubDisplay() {
        mDisplayWindow?.clearPhoneNavSubDisplay()
    }

    override fun setPhoneImeActive(active: Boolean, imeTopPx: Int) {
        if (!BridgeService.isAuthorizedCaller()) {
            log(TAG, "setPhoneImeActive($active, $imeTopPx): rejected unauthorized caller")
            return
        }
        val window = mDisplayWindow
        if (window == null) {
            log(TAG, "setPhoneImeActive($active, $imeTopPx): mDisplayWindow is null")
            return
        }
        window.setPhoneImeActive(active, imeTopPx)
    }

    override fun syncLauncherConfig(launcherPackage: String?, homePackage: String?) {
        syncedLauncherPackage = launcherPackage?.trim()?.ifBlank { null }
        syncedLauncherPackageSet = true
        syncedHomePackage = homePackage?.trim()?.ifBlank { null }
        syncedHomePackageSet = true
        log(TAG, "syncLauncherConfig: launcher=$syncedLauncherPackage home=$syncedHomePackage")
    }

    override fun setShowFloatingController(show: Boolean) {
        if (!BridgeService.isAuthorizedCaller()) {
            log(TAG, "setShowFloatingController($show): rejected unauthorized caller")
            return
        }
        syncedShowFloatingController = show
        syncedShowFloatingControllerSet = true
        mDisplayWindow?.setShowFloatingController(show)
    }

    override fun getControllerState(): IntArray {
        val window = mDisplayWindow
        return if (window != null && mAaVirtualDisplayAdapter?.isReady == true) {
            window.getControllerState()
        } else {
            ControllerPositionPolicy.encodeControllerState(ControllerPanelState.INACTIVE)
        }
    }

    override fun performControllerAction(action: Int): Boolean {
        if (!BridgeService.isAuthorizedCaller()) {
            log(TAG, "performControllerAction($action): rejected unauthorized caller")
            return false
        }
        return mDisplayWindow?.performControllerAction(action) ?: false
    }
}
