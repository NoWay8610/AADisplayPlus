package io.github.nitsuya.aa.display.ui.aa

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.support.car.Car
import android.support.car.CarAppFocusManager
import android.support.car.CarInfoManager
import android.support.car.navigation.CarNavigationInstrumentCluster
import android.support.car.navigation.CarNavigationStatusManager
import android.util.Log
import io.github.nitsuya.aa.display.nav.NavClusterCommandPolicy
import io.github.nitsuya.aa.display.nav.NavClusterEffectiveProtocol
import io.github.nitsuya.aa.display.nav.NavClusterProtocolMode
import io.github.nitsuya.aa.display.nav.NavCustomIconAtlas
import io.github.nitsuya.aa.display.nav.NavCustomIconStore
import io.github.nitsuya.aa.display.nav.NavExcludedPackages
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NavNotificationParser
import io.github.nitsuya.aa.display.nav.NavNotificationSnapshot
import io.github.nitsuya.aa.display.nav.NavParsedGuidance
import io.github.nitsuya.aa.display.nav.NavProfile
import io.github.nitsuya.aa.display.nav.NavProfileStore
import io.github.nitsuya.aa.display.nav.NavRoadNameStabilizer
import io.github.nitsuya.aa.display.service.MediaNotificationListenerService
import io.github.nitsuya.aa.display.service.NavAccessibilityService

data class NavClusterDebugSnapshot(
    val relayEnabled: Boolean,
    val captureEnabled: Boolean,
    val hasNotificationPermission: Boolean,
    val hasAccessibilityPermission: Boolean,
    val accessibilityConnected: Boolean,
    val accessibilityDiag: String,
    val visualDiag: String,
    val carConnected: Boolean,
    val clusterStarted: Boolean,
    val clusterType: Int = -1,
    val clusterSupportsImages: Boolean,
    val hasNavFocus: Boolean,
    val navActiveOnCluster: Boolean = false,
    val txCount: Int = 0,
    val protocolTag: String = "",
    val activePackage: String?,
    val profileId: String?,
    val guidance: NavParsedGuidance?,
    val lastError: String?,
)

class CarNavigationBridge(
    private val context: Context,
    private val onStateChanged: (NavClusterDebugSnapshot) -> Unit,
) : NavNotificationBus.Listener {

    companion object {
        private const val TAG = "AADisplay_CarNavBridge"
        private const val MIN_INTERVAL_FLOOR_MS = NavClusterCommandPolicy.DEFAULT_POLL_INTERVAL_MS
        private const val DEBUG_TICK_INTERVAL_MS = 1_000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var debugTickScheduled = false
    private var pendingSendScheduled = false

    private val debugTickRunnable = object : Runnable {
        override fun run() {
            if (!debugTickScheduled) return
            emitSnapshot()
            mainHandler.postDelayed(this, DEBUG_TICK_INTERVAL_MS)
        }
    }

    private val pendingSendRunnable = Runnable {
        pendingSendScheduled = false
        if (carConnected && relayEnabled && clusterStarted && hasNavFocus) {
            lastGuidance?.let { sendGuidanceToCluster(it, lastProfile, lastIconBitmap, force = true) }
        }
    }

    private var appFocusManager: CarAppFocusManager? = null
    private var navStatusManager: CarNavigationStatusManager? = null
    private var navStatusBinder: IBinder? = null
    private var isEmulatorConnection: Boolean = false
    private var headunitInfoText: String? = null
    private var headunitProtocolVersion: Pair<Int, Int>? = null
    private var protocolMode: NavClusterProtocolMode = NavClusterProtocolMode.AUTO
    private var lastProtocolTag: String = ""
    private var loggedV2Fallback = false
    private var carConnected = false

    private var clusterStarted = false
    private var clusterType = -1
    private var clusterSupportsImages = false
    private var minIntervalFloorMs = MIN_INTERVAL_FLOOR_MS
    private var clusterReportedMinIntervalMs = 0L
    private var clusterMinIntervalMs = MIN_INTERVAL_FLOOR_MS
    private var clusterImageW = 64
    private var clusterImageH = 64
    private var hasNavFocus = false
    private var txCount = 0

    private var relayEnabled = false
    private var captureEnabled = false
    private var debugEnabled = false
    private var customBitmapEnabled = false
    private var busRegistered = false

    private var navActiveOnCluster = false
    private var activePackage: String? = null
    private var activeNotificationKey: String? = null
    private var activeProfileId: String? = null
    private var lastProfile: NavProfile? = null
    private var lastIconBitmap: Bitmap? = null
    private var lastGuidance: NavParsedGuidance? = null
    private var lastSendElapsedMs = 0L
    private var lastError: String? = null
    private val roadNameStabilizer = NavRoadNameStabilizer()

    private val focusOwnershipCallback = object : CarAppFocusManager.OnAppFocusOwnershipCallback {
        override fun onAppFocusOwnershipGranted(manager: CarAppFocusManager, appType: Int) {
            mainHandler.post {
                if (appType == CarAppFocusManager.APP_FOCUS_TYPE_NAVIGATION) {
                    hasNavFocus = true
                    navActiveOnCluster = false
                    val pending = lastGuidance
                    if (carConnected && relayEnabled && clusterStarted && pending != null) {
                        sendGuidanceToCluster(pending, lastProfile, lastIconBitmap, force = true)
                    }
                    emitSnapshot()
                }
            }
        }

        override fun onAppFocusOwnershipLost(manager: CarAppFocusManager, appType: Int) {
            mainHandler.post {
                if (appType == CarAppFocusManager.APP_FOCUS_TYPE_NAVIGATION) {
                    hasNavFocus = false
                    navActiveOnCluster = false
                    emitSnapshot()
                }
            }
        }
    }

    private val navigationCallback = object : CarNavigationStatusManager.CarNavigationCallback {
        override fun onInstrumentClusterStarted(
            manager: CarNavigationStatusManager,
            instrumentCluster: CarNavigationInstrumentCluster,
        ) {
            mainHandler.post {
                clusterStarted = true
                clusterType = instrumentCluster.type
                navActiveOnCluster = false
                clusterSupportsImages = instrumentCluster.supportsCustomImages()
                clusterReportedMinIntervalMs = instrumentCluster.minIntervalMillis.toLong().coerceAtLeast(0L)
                clusterMinIntervalMs = maxOf(minIntervalFloorMs, clusterReportedMinIntervalMs)
                if (instrumentCluster.imageWidth > 0 && instrumentCluster.imageHeight > 0) {
                    clusterImageW = instrumentCluster.imageWidth
                    clusterImageH = instrumentCluster.imageHeight
                }
                Log.i(
                    TAG,
                    "cluster started: type=${instrumentCluster.type}, imgs=$clusterSupportsImages, " +
                        "size=${clusterImageW}x${clusterImageH}, minInterval=${clusterMinIntervalMs}ms",
                )
                val pending = lastGuidance
                if (carConnected && relayEnabled && pending != null) {
                    sendGuidanceToCluster(pending, lastProfile, lastIconBitmap, force = true)
                }
                emitSnapshot()
            }
        }

        override fun onInstrumentClusterStopped(manager: CarNavigationStatusManager) {
            mainHandler.post {
                clusterStarted = false
                clusterType = -1
                navActiveOnCluster = false
                Log.i(TAG, "cluster stopped")
                emitSnapshot()
            }
        }
    }

    fun attachCar(car: Car) {
        detachCar()
        carConnected = true
        lastError = null

        appFocusManager = runCatching {
            car.getCarManager(Car.APP_FOCUS_SERVICE) as? CarAppFocusManager
        }.onFailure { e ->
            Log.w(TAG, "getCarManager(APP_FOCUS_SERVICE) failed", e)
            lastError = "FOCUS:${e.javaClass.simpleName}"
        }.getOrNull()

        val navMgr = runCatching {
            car.getCarManager(Car.CAR_NAVIGATION_SERVICE) as? CarNavigationStatusManager
        }.onFailure { e ->
            Log.w(TAG, "getCarManager(CAR_NAVIGATION_SERVICE) failed", e)
            lastError = "NAV_MGR:${e.javaClass.simpleName}"
        }.getOrNull()

        val connType = runCatching { car.carConnectionType }.getOrDefault(Car.CONNECTION_TYPE_UNKNOWN)
        isEmulatorConnection = connType == Car.CONNECTION_TYPE_ADB_EMULATOR ||
            connType == Car.CONNECTION_TYPE_EMULATOR ||
            connType == Car.CONNECTION_TYPE_ON_DEVICE_EMULATOR

        val infoMgr = runCatching {
            car.getCarManager(Car.INFO_SERVICE) as? CarInfoManager
        }.getOrNull()
        headunitInfoText = infoMgr?.let { mgr ->
            listOfNotNull(
                runCatching { mgr.manufacturer }.getOrNull(),
                runCatching { mgr.model }.getOrNull(),
                runCatching { mgr.headunitManufacturer }.getOrNull(),
                runCatching { mgr.headunitModel }.getOrNull(),
            ).filter { it.isNotBlank() }.joinToString(" ").ifBlank { null }
        }
        headunitProtocolVersion = infoMgr?.let { CarNavigationV2Transporter.extractHeadunitProtocolVersion(it) }

        navStatusManager = navMgr
        if (navMgr != null) {
            navStatusBinder = CarNavigationV2Transporter.extractNavigationStatusBinder(navMgr)
            loggedV2Fallback = false
            val resolvedProto = NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
                mode = protocolMode,
                v2BinderAvailable = navStatusBinder != null,
                isEmulatorConnection = isEmulatorConnection,
                headunitInfo = headunitInfoText,
                protocolMajor = headunitProtocolVersion?.first,
                protocolMinor = headunitProtocolVersion?.second,
            )
            Log.i(
                TAG,
                "cluster attach: connType=$connType, emu=$isEmulatorConnection, " +
                    "hu='$headunitInfoText', proto=$headunitProtocolVersion, " +
                    "v2Binder=${navStatusBinder != null}, mode=$protocolMode -> $resolvedProto",
            )
            runCatching {
                navMgr.addListener(navigationCallback)
            }.onFailure { e ->
                Log.w(TAG, "navStatusManager.addListener failed", e)
                lastError = "ADD_CB:${e.javaClass.simpleName}"
            }
        } else if (lastError == null) {
            lastError = "NO_NAV_MGR"
        }
        emitSnapshot()
    }

    fun detachCar() {
        cancelPendingSend()
        roadNameStabilizer.reset()
        sendNavigationInactiveIfNeeded()
        runCatching { navStatusManager?.removeListener() }
        abandonNavFocusIfNeeded()

        navStatusManager = null
        navStatusBinder = null
        isEmulatorConnection = false
        headunitInfoText = null
        headunitProtocolVersion = null
        lastProtocolTag = ""
        loggedV2Fallback = false
        appFocusManager = null
        carConnected = false
        clusterStarted = false
        clusterType = -1
        clusterSupportsImages = false
        hasNavFocus = false
        navActiveOnCluster = false
        txCount = 0
        activePackage = null
        activeNotificationKey = null
        activeProfileId = null
        lastProfile = null
        lastIconBitmap = null
        lastGuidance = null
        lastError = null
        emitSnapshot()
    }

    fun updateConfig(
        relayEnabled: Boolean,
        captureEnabled: Boolean,
        debugEnabled: Boolean,
        minIntervalFloorMs: Long = MIN_INTERVAL_FLOOR_MS,
        customBitmapEnabled: Boolean = false,
        protocolMode: NavClusterProtocolMode = NavClusterProtocolMode.AUTO,
    ) {
        val prevCustomBitmapEnabled = this.customBitmapEnabled
        val prevProtocolMode = this.protocolMode
        this.relayEnabled = relayEnabled
        this.captureEnabled = captureEnabled
        this.debugEnabled = debugEnabled
        this.customBitmapEnabled = customBitmapEnabled
        this.protocolMode = protocolMode
        this.minIntervalFloorMs = minIntervalFloorMs.coerceIn(
            NavClusterCommandPolicy.MIN_POLL_INTERVAL_MS,
            NavClusterCommandPolicy.MAX_POLL_INTERVAL_MS,
        )
        this.clusterMinIntervalMs = maxOf(this.minIntervalFloorMs, clusterReportedMinIntervalMs)

        NavNotificationBus.relayEnabled = relayEnabled
        NavNotificationBus.captureEnabled = captureEnabled

        val needBus = relayEnabled || captureEnabled
        if (needBus && !busRegistered) {
            NavNotificationBus.register(this)
            busRegistered = true
        } else if (!needBus && busRegistered) {
            NavNotificationBus.unregister(this)
            busRegistered = false
        }

        if (!relayEnabled) {
            cancelPendingSend()
            roadNameStabilizer.reset()
            sendNavigationInactiveIfNeeded()
            abandonNavFocusIfNeeded()
            activePackage = null
            activeNotificationKey = null
            activeProfileId = null
            lastProfile = null
            lastIconBitmap = null
            lastGuidance = null
            txCount = 0
        }
        if (debugEnabled && !debugTickScheduled) {
            debugTickScheduled = true
            mainHandler.postDelayed(debugTickRunnable, DEBUG_TICK_INTERVAL_MS)
        } else if (!debugEnabled && debugTickScheduled) {
            debugTickScheduled = false
            mainHandler.removeCallbacks(debugTickRunnable)
        }
        if (relayEnabled && carConnected && clusterStarted && hasNavFocus &&
            (prevCustomBitmapEnabled != customBitmapEnabled || prevProtocolMode != protocolMode)
        ) {
            lastGuidance?.let { sendGuidanceToCluster(it, lastProfile, lastIconBitmap, force = true) }
        }
        emitSnapshot()
    }

    fun stop() {
        updateConfig(relayEnabled = false, captureEnabled = false, debugEnabled = false)
        detachCar()
    }

    override fun onNavNotificationPosted(snapshot: NavNotificationSnapshot, iconBitmap: Bitmap?) {
        mainHandler.post {
            handlePostedNotification(snapshot, iconBitmap)
        }
    }

    override fun onNavNotificationRemoved(packageName: String, notificationKey: String) {
        mainHandler.post {
            if (activePackage == packageName && (activeNotificationKey == notificationKey || activeNotificationKey == null)) {
                cancelPendingSend()
                roadNameStabilizer.reset()
                sendNavigationInactiveIfNeeded()
                abandonNavFocusIfNeeded()
                activePackage = null
                activeNotificationKey = null
                activeProfileId = null
                lastProfile = null
                lastIconBitmap = null
                lastGuidance = null
                emitSnapshot()
            }
        }
    }

    private fun handlePostedNotification(snapshot: NavNotificationSnapshot, iconBitmap: Bitmap?) {
        if (!relayEnabled && !captureEnabled) return
        if (NavExcludedPackages.isExcluded(snapshot.packageName)) return

        val profile = NavProfileStore.resolveProfile(
            context = context,
            packageName = snapshot.packageName,
            versionCode = snapshot.appVersionCode,
            versionName = snapshot.appVersionName,
        )
        val parsed = NavNotificationParser.parse(snapshot, profile)

        if (captureEnabled && (profile != null || parsed != null || NavNotificationParser.looksLikeNavigationNotification(snapshot))) {
            NavNotificationBus.recordSampleFromSnapshot(context, snapshot, parsed)
        }

        val allowRelay = parsed != null && NavClusterCommandPolicy.shouldRelayNotificationToCluster(
            captureSource = snapshot.captureSource,
            hasProfile = profile != null,
            isOngoing = snapshot.isOngoing,
            distanceMeters = parsed.distanceMeters,
        )
        if (!relayEnabled || parsed == null || !allowRelay) {
            if (debugEnabled && allowRelay) {
                activePackage = snapshot.packageName
                activeProfileId = profile?.id
                lastGuidance = parsed
                emitSnapshot()
            }
            return
        }

        val stabilizedRoad = roadNameStabilizer.stabilize(parsed)
        val effectiveGuidance = if (stabilizedRoad != parsed.roadName) {
            parsed.copy(roadName = stabilizedRoad)
        } else {
            parsed
        }

        activePackage = snapshot.packageName
        activeNotificationKey = snapshot.notificationKey
        activeProfileId = profile?.id
        lastProfile = profile
        lastIconBitmap = iconBitmap
        lastGuidance = effectiveGuidance

        if (carConnected) {
            sendGuidanceToCluster(effectiveGuidance, profile, iconBitmap)
        }
        emitSnapshot()
    }

    private fun sendGuidanceToCluster(
        guidance: NavParsedGuidance,
        profile: NavProfile?,
        iconBitmap: Bitmap?,
        force: Boolean = false,
    ) {
        val navMgr = navStatusManager ?: return

        val focusMgr = appFocusManager
        if (!hasNavFocus && focusMgr != null) {
            val focusRes = runCatching {
                focusMgr.requestAppFocus(CarAppFocusManager.APP_FOCUS_TYPE_NAVIGATION, focusOwnershipCallback)
            }.onFailure { e ->
                Log.w(TAG, "requestAppFocus failed", e)
                lastError = "REQ_FOCUS:${e.javaClass.simpleName}"
            }.getOrDefault(CarAppFocusManager.APP_FOCUS_REQUEST_FAILED)
            hasNavFocus = focusRes == CarAppFocusManager.APP_FOCUS_REQUEST_SUCCEEDED
        }

        if (!clusterStarted || !hasNavFocus) {
            return
        }

        val now = SystemClock.elapsedRealtime()
        if (!force && navActiveOnCluster && (now - lastSendElapsedMs) < clusterMinIntervalMs) {
            if (!pendingSendScheduled) {
                val delayMs = (clusterMinIntervalMs - (now - lastSendElapsedMs)).coerceAtLeast(1L)
                pendingSendScheduled = true
                mainHandler.postDelayed(pendingSendRunnable, delayMs)
            }
            return
        }
        cancelPendingSend()

        if (!navActiveOnCluster) {
            runCatching {
                navMgr.sendNavigationStatus(CarNavigationStatusManager.STATUS_ACTIVE)
                navActiveOnCluster = true
            }.onFailure { e ->
                Log.w(TAG, "sendNavigationStatus(ACTIVE) failed", e)
                lastError = "STATUS:${e.javaClass.simpleName}"
                return
            }
        }

        val road = NavClusterCommandPolicy.resolveRoadName(guidance)
        val wireTurn = NavClusterCommandPolicy.resolveClusterTurnWire(guidance.turnType, guidance.turnSide)
        val turnCode = wireTurn.turnCode
        val sideCode = wireTurn.sideCode
        val turnNumber = NavClusterCommandPolicy.resolveTurnNumber(guidance.turnType)
        val effectiveCustomBitmap = NavCustomIconAtlas.effectiveCustomBitmapEnabled(
            settingEnabled = customBitmapEnabled,
            hasRegisteredAtlas = NavCustomIconStore.hasCustomAtlas(context),
        )
        val customIcon = if (clusterSupportsImages && effectiveCustomBitmap && (profile?.forwardCustomImage != false)) {
            NavCustomIconStore.resolveTurnIcon(context, guidance.turnType, guidance.turnSide, clusterImageW, clusterImageH)
        } else {
            null
        }

        val v2Binder = navStatusBinder
        val effectiveProtocol = NavClusterCommandPolicy.resolveEffectiveClusterProtocol(
            mode = protocolMode,
            v2BinderAvailable = v2Binder != null,
            isEmulatorConnection = isEmulatorConnection,
            headunitInfo = headunitInfoText,
            protocolMajor = headunitProtocolVersion?.first,
            protocolMinor = headunitProtocolVersion?.second,
        )
        if (effectiveProtocol == NavClusterEffectiveProtocol.V2 && v2Binder != null) {
            val maneuverType = NavClusterCommandPolicy.resolveV2ManeuverType(guidance.turnType, guidance.turnSide)
            val iconPng = customIcon?.let { CarNavigationV2Transporter.encodeBitmapPng(it) }
            val stateOk = CarNavigationV2Transporter.sendNavigationState(
                binder = v2Binder,
                maneuverType = maneuverType,
                roundaboutExitNumber = turnNumber,
                roundaboutExitAngle = -1,
                road = road,
                iconPng = iconPng,
            )
            val distOk = if (stateOk && (guidance.distanceMeters >= 0 || guidance.timeSeconds >= 0)) {
                val displayValue = NavClusterCommandPolicy.formatDisplayDistance(
                    displayDistanceE3 = guidance.displayDistanceE3,
                    distanceMeters = guidance.distanceMeters,
                    unit = guidance.displayDistanceUnit,
                )
                CarNavigationV2Transporter.sendNavigationCurrentPosition(
                    binder = v2Binder,
                    distanceMeters = guidance.distanceMeters,
                    displayValue = displayValue,
                    displayUnits = guidance.displayDistanceUnit.aaCode,
                    displayDistanceE3 = guidance.displayDistanceE3.toLong(),
                    timeSeconds = guidance.timeSeconds.toLong(),
                )
            } else {
                stateOk
            }
            if (stateOk && distOk) {
                lastProtocolTag = "v2"
                txCount++
                lastSendElapsedMs = now
                lastError = null
                return
            }
            if (!loggedV2Fallback) {
                loggedV2Fallback = true
                Log.w(TAG, "v2 cluster send failed (stateOk=$stateOk, distOk=$distOk); falling back to v1")
            }
        }

        runCatching {
            if (customIcon != null) {
                navMgr.sendNavigationTurnEvent(turnCode, road, -1, turnNumber, customIcon, sideCode)
            } else {
                navMgr.sendNavigationTurnEvent(turnCode, road, -1, turnNumber, sideCode)
            }
            if (guidance.distanceMeters >= 0 || guidance.timeSeconds >= 0) {
                navMgr.sendNavigationTurnDistanceEvent(
                    guidance.distanceMeters,
                    guidance.timeSeconds,
                    guidance.displayDistanceE3,
                    guidance.displayDistanceUnit.aaCode,
                )
            }
            lastProtocolTag = "v1"
            txCount++
            lastSendElapsedMs = now
            lastError = null
        }.onFailure { e ->
            Log.w(TAG, "sendNavigationTurnEvent/Distance failed", e)
            lastError = "SEND:${e.javaClass.simpleName}"
        }
    }

    private fun cancelPendingSend() {
        if (pendingSendScheduled) {
            pendingSendScheduled = false
            mainHandler.removeCallbacks(pendingSendRunnable)
        }
    }

    private fun scaleBitmapForCluster(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        if (src.width == targetW && src.height == targetH) return src
        return Bitmap.createScaledBitmap(src, targetW.coerceAtLeast(16), targetH.coerceAtLeast(16), true)
    }

    private fun sendNavigationInactiveIfNeeded() {
        if (!navActiveOnCluster) return
        navActiveOnCluster = false
        runCatching {
            navStatusManager?.sendNavigationStatus(CarNavigationStatusManager.STATUS_INACTIVE)
        }.onFailure { e ->
            Log.w(TAG, "sendNavigationStatus(INACTIVE) failed", e)
        }
    }

    private fun abandonNavFocusIfNeeded() {
        if (!hasNavFocus) return
        hasNavFocus = false
        runCatching {
            appFocusManager?.abandonAppFocus(focusOwnershipCallback, CarAppFocusManager.APP_FOCUS_TYPE_NAVIGATION)
        }.onFailure { e ->
            Log.w(TAG, "abandonAppFocus failed", e)
        }
    }

    private fun emitSnapshot() {
        onStateChanged(
            NavClusterDebugSnapshot(
                relayEnabled = relayEnabled,
                captureEnabled = captureEnabled,
                hasNotificationPermission = MediaNotificationListenerService.isEnabled(context),
                hasAccessibilityPermission = NavAccessibilityService.isEnabled(context),
                accessibilityConnected = NavNotificationBus.accessibilityServiceConnected,
                accessibilityDiag = NavNotificationBus.lastAccessibilityDiag,
                visualDiag = NavNotificationBus.lastVisualDiag,
                carConnected = carConnected,
                clusterStarted = clusterStarted,
                clusterType = clusterType,
                clusterSupportsImages = clusterSupportsImages,
                hasNavFocus = hasNavFocus,
                navActiveOnCluster = navActiveOnCluster,
                txCount = txCount,
                protocolTag = lastProtocolTag,
                activePackage = activePackage,
                profileId = activeProfileId,
                guidance = lastGuidance,
                lastError = lastError,
            )
        )
    }
}
