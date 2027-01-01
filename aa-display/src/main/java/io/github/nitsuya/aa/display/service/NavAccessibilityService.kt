package io.github.nitsuya.aa.display.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.nav.NavCapturedSample
import io.github.nitsuya.aa.display.nav.NavExcludedPackages
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NavProfileStore
import io.github.nitsuya.aa.display.nav.NavUiNodeExtractor
import io.github.nitsuya.aa.display.nav.NavVisualBannerDetector
import io.github.nitsuya.aa.display.nav.UiClickableNode
import io.github.nitsuya.aa.display.nav.UiTextNode
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.UiPanelNode
import java.lang.ref.WeakReference
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

class NavAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "AADisplay_NavAcc"
        private const val THROTTLE_MS = 400L
        private const val IME_CHECK_THROTTLE_MS = 250L
        private const val POLL_INTERVAL_MS = 1_000L
        private const val MAX_NODES = 150
        private const val MAX_DEPTH = 16
        private const val MAX_INTERACTIVE_DEPTH = 40
        private const val MAX_INTERACTIVE_VISITED = 2000
        private const val MAX_PANEL_DEPTH = 20
        private const val MAX_PANEL_VISITED = 400
        private const val PKG_MOVILINK = "jp.co.toyotaconnected.tlbsapp"
        private const val MOVILINK_ETA_FALLBACK_ID = "jp.co.toyotaconnected.tlbsapp:id/nav_hmi_expandable_eta"
        private val MOVILINK_PANEL_VIEW_IDS = arrayOf(
            "jp.co.toyotaconnected.tlbsapp:id/forward_route_info_frame",
            "jp.co.toyotaconnected.tlbsapp:id/nav_hmi_lane_list_info_1st",
            "jp.co.toyotaconnected.tlbsapp:id/nav_hmi_lane_list_info_2nd",
            "jp.co.toyotaconnected.tlbsapp:id/nav_hmi_lane_list_info_3rd",
            "jp.co.toyotaconnected.tlbsapp:id/turn_list",
            "jp.co.toyotaconnected.tlbsapp:id/zoom_in_guidance_frame",
            "jp.co.toyotaconnected.tlbsapp:id/eta_frame",
            "jp.co.toyotaconnected.tlbsapp:id/demo_speed_select_card",
        )

        @Volatile
        private var instanceRef: WeakReference<NavAccessibilityService>? = null

        internal fun shouldKeepPolling(targetDisplayId: Int, busActive: Boolean): Boolean {
            return (targetDisplayId != Display.INVALID_DISPLAY) || busActive
        }

        fun wakePollingIfNeeded() {
            val service = instanceRef?.get() ?: return
            service.mainHandler.post { service.ensurePollState() }
        }

        fun captureInteractiveNodes(displayId: Int): Pair<String?, List<UiClickableNode>> {
            val service = instanceRef?.get() ?: return null to emptyList()
            return service.collectInteractiveNodesForDisplay(displayId)
        }

        fun captureLeftColumnPanelNodes(displayId: Int): Pair<Rect, List<UiPanelNode>>? {
            val service = instanceRef?.get() ?: return null
            return service.collectLeftColumnPanelNodesForDisplay(displayId)
        }

        fun isImeVisible(displayId: Int): Boolean {
            val service = instanceRef?.get() ?: return false
            val allDisplays = runCatching { service.windowsOnAllDisplays }.getOrNull() ?: return false
            for (i in 0 until allDisplays.size()) {
                val windows = allDisplays.valueAt(i) ?: continue
                if (windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }) {
                    return true
                }
            }
            return false
        }

        fun hasEditableInput(displayId: Int, requireFocused: Boolean = false): Boolean {
            val service = instanceRef?.get() ?: return false
            return service.hasEditableInputForDisplay(displayId, requireFocused)
        }

        fun componentName(context: Context): ComponentName {
            return ComponentName(context, NavAccessibilityService::class.java)
        }

        fun isEnabled(context: Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val component = componentName(context)
            val fullName = component.flattenToString()
            val shortName = component.flattenToShortString()
            return enabledServices.split(":").any { entry ->
                val trimmed = entry.trim()
                trimmed.equals(fullName, ignoreCase = false) || trimmed.equals(shortName, ignoreCase = false)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pollRunning = false
    private var lastScanElapsedMs = 0L
    private var lastDispatchedPkg: String? = null
    private var lastFingerprint: String? = null
    private var lastEmptyDiagPkg: String? = null
    private var lastDefaultDisplayImeVisible: Boolean = false
    private var lastDefaultDisplayImeTopPx: Int = 0
    private var lastImeCheckElapsedMs: Long = 0L
    private val versionCache = ConcurrentHashMap<String, Pair<Long?, String?>>()
    private val ignoredPackages = setOf(
        BuildConfig.APPLICATION_ID,
        "com.google.android.projection.gearhead",
        "com.android.systemui",
    ) + NavExcludedPackages.PACKAGES

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!pollRunning) return
            if (!shouldKeepPolling(NavNotificationBus.targetDisplayId, NavNotificationBus.isActive())) {
                if (lastDefaultDisplayImeVisible) {
                    syncDefaultDisplayImeOverlay(null)
                }
                pollRunning = false
                return
            }
            syncDefaultDisplayImeOverlay(null)
            if (NavNotificationBus.isActive()) {
                scanDisplay(null)
            }
            mainHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    private fun syncDefaultDisplayImeOverlay(event: AccessibilityEvent?) {
        val vdId = NavNotificationBus.targetDisplayId
        val eventType = event?.eventType
        val isUrgentEvent = event == null ||
            eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED ||
            eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        val now = SystemClock.elapsedRealtime()
        if (!isUrgentEvent && (now - lastImeCheckElapsedMs) < IME_CHECK_THROTTLE_MS) {
            return
        }
        lastImeCheckElapsedMs = now

        var imeOnDefault = false
        var imeTopPx = 0
        var focusedEditable = false
        val voiceImeSuppressed = NavNotificationBus.isPhoneImeOverlaySuppressed(now)
        val visible = if (vdId == Display.INVALID_DISPLAY || voiceImeSuppressed) {
            false
        } else {
            val prefs = getSharedPreferences(AADisplayConfig.ConfigName, Context.MODE_PRIVATE)
            if (AADisplayConfig.DisplayImePolicy.get(prefs) != 1) {
                false
            } else {
                val allDisplays = runCatching { windowsOnAllDisplays }.getOrNull()
                val imeWindow = allDisplays?.get(Display.DEFAULT_DISPLAY)
                    ?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                if (imeWindow != null) {
                    imeOnDefault = true
                    val rect = Rect()
                    imeWindow.getBoundsInScreen(rect)
                    if (rect.top > 0) {
                        imeTopPx = rect.top
                    }
                } else {
                    focusedEditable = hasEditableInputForDisplay(vdId, requireFocused = true)
                }
                imeOnDefault || focusedEditable
            }
        }
        val shouldNotify = visible != lastDefaultDisplayImeVisible ||
            (visible && imeTopPx > 0 && imeTopPx != lastDefaultDisplayImeTopPx)
        if (shouldNotify) {
            lastDefaultDisplayImeVisible = visible
            lastDefaultDisplayImeTopPx = if (visible) imeTopPx else 0
            Log.i(
                TAG,
                "syncDefaultDisplayImeOverlay: visible=$visible imeOnDefault=$imeOnDefault imeTopPx=$imeTopPx focusedEditable=$focusedEditable voiceImeSuppressed=$voiceImeSuppressed vdId=$vdId",
            )
            runCatching { CoreApi.setPhoneImeActive(visible, imeTopPx) }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        NavNotificationBus.accessibilityServiceConnected = true
        NavNotificationBus.lastAccessibilityDiag = "CONNECTED"
        ensurePollState()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (lastDefaultDisplayImeVisible) {
            lastDefaultDisplayImeVisible = false
            lastDefaultDisplayImeTopPx = 0
            runCatching { CoreApi.setPhoneImeActive(false, 0) }
        }
        stopPoll()
        instanceRef = null
        NavNotificationBus.accessibilityServiceConnected = false
        NavNotificationBus.lastAccessibilityDiag = "STOPPED"
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (lastDefaultDisplayImeVisible) {
            lastDefaultDisplayImeVisible = false
            lastDefaultDisplayImeTopPx = 0
            runCatching { CoreApi.setPhoneImeActive(false, 0) }
        }
        stopPoll()
        instanceRef = null
        NavNotificationBus.accessibilityServiceConnected = false
        NavNotificationBus.lastAccessibilityDiag = "STOPPED"
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (shouldKeepPolling(NavNotificationBus.targetDisplayId, NavNotificationBus.isActive()) && !pollRunning) {
            startPoll()
        }
        syncDefaultDisplayImeOverlay(event)
        if (!NavNotificationBus.isActive()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastScanElapsedMs < THROTTLE_MS) return
        lastScanElapsedMs = now
        scanDisplay(event)
    }

    override fun onInterrupt() {}

    private fun ensurePollState() {
        if (shouldKeepPolling(NavNotificationBus.targetDisplayId, NavNotificationBus.isActive())) {
            startPoll()
        } else {
            if (lastDefaultDisplayImeVisible) {
                syncDefaultDisplayImeOverlay(null)
            }
            stopPoll()
        }
    }

    private fun startPoll() {
        if (pollRunning) return
        pollRunning = true
        mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS)
    }

    private fun stopPoll() {
        pollRunning = false
        mainHandler.removeCallbacks(pollRunnable)
    }

    private fun scanDisplay(triggerEvent: AccessibilityEvent?) {
        val vdId = NavNotificationBus.targetDisplayId
        val isStandalonePhoneScan = vdId == Display.INVALID_DISPLAY
        val scanDisplayId = when {
            vdId != Display.INVALID_DISPLAY -> vdId
            NavNotificationBus.captureEnabled -> Display.DEFAULT_DISPLAY
            else -> {
                NavNotificationBus.lastAccessibilityDiag = "IDLE"
                return
            }
        }

        val allDisplays = runCatching { windowsOnAllDisplays }.getOrNull()
        val dispIds = if (allDisplays != null) {
            (0 until allDisplays.size()).map { allDisplays.keyAt(it) }
        } else {
            emptyList()
        }

        val windowRoots = allDisplays?.get(scanDisplayId)
            ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null }
            ?.mapNotNull { it.root }
            .orEmpty()

        val candidateRoots = ArrayList<AccessibilityNodeInfo>(windowRoots.size + 2)
        candidateRoots.addAll(windowRoots)

        if (candidateRoots.isEmpty() && triggerEvent?.source != null) {
            var cur = triggerEvent.source
            var hops = 0
            while (cur != null && hops < 20) {
                val p = cur.parent ?: break
                cur = p
                hops++
            }
            if (cur != null) {
                candidateRoots.add(cur)
            }
        }

        if (candidateRoots.isEmpty() && scanDisplayId == Display.DEFAULT_DISPLAY) {
            runCatching { rootInActiveWindow }.getOrNull()?.let { candidateRoots.add(it) }
        }

        if (candidateRoots.isEmpty()) {
            NavNotificationBus.lastAccessibilityDiag = "VD:$vdId DISP:$dispIds NO_WIN"
            return
        }

        var activeRoot: AccessibilityNodeInfo? = null
        var pkg: String? = null
        var nodes: List<UiTextNode> = emptyList()
        var totalVisited = 0
        var lastNonIgnoredRoot: AccessibilityNodeInfo? = null
        var lastNonIgnoredPkg: String? = null
        var lastNonIgnoredTotal = 0

        for (candidate in candidateRoots) {
            val candidatePkg = candidate.packageName?.toString()?.takeIf { it.isNotBlank() }
            if (candidatePkg == null || candidatePkg in ignoredPackages) continue
            val (collected, visited) = collectNodes(candidate)
            lastNonIgnoredRoot = candidate
            lastNonIgnoredPkg = candidatePkg
            lastNonIgnoredTotal = visited
            if (collected.isNotEmpty()) {
                activeRoot = candidate
                pkg = candidatePkg
                nodes = collected
                totalVisited = visited
                break
            }
        }

        if (activeRoot == null) {
            activeRoot = lastNonIgnoredRoot
            pkg = lastNonIgnoredPkg
            totalVisited = lastNonIgnoredTotal
        }

        if (activeRoot == null || pkg == null) {
            val firstPkg = candidateRoots.firstOrNull()?.packageName?.toString()
            if (NavExcludedPackages.isExcluded(firstPkg)) {
                NavNotificationBus.lastForegroundPackage = firstPkg
            }
            NavNotificationBus.lastAccessibilityDiag =
                "VD:$vdId DISP:$dispIds IGN:${firstPkg?.substringAfterLast('.') ?: "-"}"
            notifyRemovedIfNeeded(firstPkg ?: "")
            return
        }
        NavNotificationBus.lastForegroundPackage = pkg
        if (!isStandalonePhoneScan && NavVisualBannerDetector.prefersVisualTopBanner(pkg)) {
            if (lastDispatchedPkg != null) {
                val prev = lastDispatchedPkg!!
                lastDispatchedPkg = null
                lastFingerprint = null
                NavNotificationBus.dispatchRemoved(prev, "vd:$prev")
            }
            NavNotificationBus.lastAccessibilityDiag = "VD:$vdId VIS_PREF:$pkg"
            return
        }
        if (isStandalonePhoneScan && !NavProfileStore.hasProfileForPackage(this, pkg)) {
            NavNotificationBus.lastAccessibilityDiag = "PHONE:${pkg.substringAfterLast('.')}"
            return
        }

        val rootBounds = Rect()
        activeRoot.getBoundsInScreen(rootBounds)
        val displayHeight = rootBounds.height()
        NavNotificationBus.lastAccessibilityDiag =
            "VD:$vdId DISP:$dispIds WIN:$pkg N:${nodes.size}/$totalVisited"

        val (verCode, verName) = resolvePackageVersion(pkg)
        if (nodes.isEmpty()) {
            if (NavProfileStore.hasProfileForPackage(this, pkg) &&
                NavNotificationBus.captureEnabled &&
                lastEmptyDiagPkg != pkg
            ) {
                lastEmptyDiagPkg = pkg
                NavProfileStore.recordSample(
                    this,
                    NavCapturedSample(
                        timestampMs = System.currentTimeMillis(),
                        packageName = pkg,
                        versionCode = verCode,
                        versionName = verName,
                        title = "[VD読み取り: テキストノード0件]",
                        text = NavNotificationBus.lastAccessibilityDiag,
                        subText = null,
                        bigText = null,
                        iconHash = null,
                        parsedSummary = "0 nodes (SurfaceView描画の可能性)",
                    ),
                )
            }
            return
        }

        NavNotificationBus.lastVisualDiag = "ACC_OK"
        val snapshot = NavUiNodeExtractor.buildSnapshotFromNodes(
            packageName = pkg,
            versionCode = verCode,
            versionName = verName,
            displayHeight = displayHeight,
            nodes = nodes,
            postedAtMs = System.currentTimeMillis(),
        ) ?: return

        val fingerprint = "${snapshot.packageName}|${snapshot.title}|${snapshot.text}|${snapshot.subText}|${snapshot.bigText}"
        if (fingerprint == lastFingerprint) return

        val prev = lastDispatchedPkg
        if (prev != null && prev != pkg) {
            NavNotificationBus.dispatchRemoved(prev, "vd:$prev")
        }
        lastDispatchedPkg = pkg
        lastFingerprint = fingerprint
        NavNotificationBus.lastAccessibilityDispatchElapsedMs = SystemClock.elapsedRealtime()
        if (NavNotificationBus.hasListeners()) {
            NavNotificationBus.dispatchPosted(snapshot, null)
        } else {
            NavNotificationBus.recordStandaloneSampleIfNeeded(this, snapshot)
        }
    }

    private fun notifyRemovedIfNeeded(currentPkg: String) {
        val prev = lastDispatchedPkg ?: return
        if (prev != currentPkg) {
            lastDispatchedPkg = null
            lastFingerprint = null
            NavNotificationBus.dispatchRemoved(prev, "vd:$prev")
        }
    }

    private fun collectNodes(root: AccessibilityNodeInfo): Pair<List<UiTextNode>, Int> {
        val result = ArrayList<UiTextNode>(32)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        val rect = Rect()
        var totalVisited = 0

        while (queue.isNotEmpty() && result.size < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            totalVisited++
            val text = node.text?.toString()
            val desc = node.contentDescription?.toString()
            if (!text.isNullOrBlank() || !desc.isNullOrBlank()) {
                node.getBoundsInScreen(rect)
                result.add(
                    UiTextNode(
                        viewId = node.viewIdResourceName,
                        text = text,
                        contentDescription = desc,
                        top = rect.top,
                        bottom = rect.bottom,
                        left = rect.left,
                        right = rect.right,
                    )
                )
            }
            if (depth < MAX_DEPTH) {
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i) ?: continue
                    queue.add(child to (depth + 1))
                }
            }
        }
        return result to totalVisited
    }

    private fun collectInteractiveNodesForDisplay(displayId: Int): Pair<String?, List<UiClickableNode>> {
        if (displayId == Display.INVALID_DISPLAY) return null to emptyList()
        val allDisplays = runCatching { windowsOnAllDisplays }.getOrNull() ?: return null to emptyList()
        val windowRoots = allDisplays.get(displayId)
            ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null }
            ?.mapNotNull { it.root }
            ?: return null to emptyList()
        val targetRoot = windowRoots.firstOrNull { root ->
            val p = root.packageName?.toString()
            !p.isNullOrBlank() && p !in ignoredPackages
        } ?: return null to emptyList()
        val pkg = targetRoot.packageName?.toString()

        val result = ArrayList<UiClickableNode>(64)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(targetRoot to 0)
        val rect = Rect()
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_INTERACTIVE_VISITED) {
            val (node, depth) = queue.removeFirst()
            visited++
            val isVisible = node.isVisibleToUser
            if (isVisible) {
                val viewId = node.viewIdResourceName
                val text = node.text?.toString()
                val desc = node.contentDescription?.toString()
                if (!viewId.isNullOrBlank() || !text.isNullOrBlank() || !desc.isNullOrBlank()) {
                    node.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) {
                        result.add(
                            UiClickableNode(
                                viewId = viewId,
                                text = text,
                                contentDescription = desc,
                                left = rect.left,
                                top = rect.top,
                                right = rect.right,
                                bottom = rect.bottom,
                                clickable = node.isClickable,
                            )
                        )
                    }
                }
            }
            if (depth < MAX_INTERACTIVE_DEPTH) {
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i) ?: continue
                    queue.add(child to (depth + 1))
                }
            }
        }
        return pkg to result
    }

    private fun collectLeftColumnPanelNodesForDisplay(displayId: Int): Pair<Rect, List<UiPanelNode>>? {
        if (displayId == Display.INVALID_DISPLAY) return null
        val allDisplays = runCatching { windowsOnAllDisplays }.getOrNull() ?: return null
        val windowRoots = allDisplays.get(displayId)
            ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null }
            ?.mapNotNull { it.root }
            ?: return null
        val targetRoot = windowRoots.firstOrNull { root ->
            val p = root.packageName?.toString()
            !p.isNullOrBlank() && p !in ignoredPackages
        } ?: return null

        val rootBounds = Rect()
        targetRoot.getBoundsInScreen(rootBounds)
        if (rootBounds.width() <= 0 || rootBounds.height() <= 0) return null

        val pkg = targetRoot.packageName?.toString()
        if (pkg == PKG_MOVILINK) {
            val result = ArrayList<UiPanelNode>(MOVILINK_PANEL_VIEW_IDS.size)
            val rect = Rect()
            var hasVisibleEtaFrame = false
            fun queryAndAppend(viewId: String): Boolean {
                val found = runCatching { targetRoot.findAccessibilityNodeInfosByViewId(viewId) }
                    .getOrNull()
                    .orEmpty()
                var added = false
                for (node in found) {
                    if (!node.isVisibleToUser) continue
                    node.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) {
                        result.add(
                            UiPanelNode(
                                viewId = viewId,
                                className = node.className?.toString(),
                                text = node.text?.toString() ?: node.contentDescription?.toString(),
                                left = rect.left,
                                top = rect.top,
                                right = rect.right,
                                bottom = rect.bottom,
                                depth = 1,
                            ),
                        )
                        added = true
                    }
                }
                return added
            }
            for (viewId in MOVILINK_PANEL_VIEW_IDS) {
                val added = queryAndAppend(viewId)
                if (added && viewId == "jp.co.toyotaconnected.tlbsapp:id/eta_frame") {
                    hasVisibleEtaFrame = true
                }
            }
            if (!hasVisibleEtaFrame) {
                queryAndAppend(MOVILINK_ETA_FALLBACK_ID)
            }
            return rootBounds to result
        }

        val result = ArrayList<UiPanelNode>(128)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(targetRoot to 0)
        val rect = Rect()
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_PANEL_VISITED) {
            val (node, depth) = queue.removeFirst()
            visited++
            if (node.isVisibleToUser) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    result.add(
                        UiPanelNode(
                            viewId = node.viewIdResourceName,
                            className = node.className?.toString(),
                            text = node.text?.toString() ?: node.contentDescription?.toString(),
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                            depth = depth,
                        ),
                    )
                }
            }
            if (depth < MAX_PANEL_DEPTH) {
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i) ?: continue
                    queue.add(child to (depth + 1))
                }
            }
        }
        return rootBounds to result
    }

    private fun hasEditableInputForDisplay(displayId: Int, requireFocused: Boolean): Boolean {
        if (displayId == Display.INVALID_DISPLAY) return false
        val allDisplays = runCatching { windowsOnAllDisplays }.getOrNull() ?: return false
        val windowRoots = allDisplays.get(displayId)
            ?.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null }
            ?.mapNotNull { it.root }
            ?: return false
        val targetRoot = windowRoots.firstOrNull { root ->
            val p = root.packageName?.toString()
            !p.isNullOrBlank() && p !in ignoredPackages
        } ?: return false

        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(targetRoot to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_INTERACTIVE_VISITED) {
            val (node, depth) = queue.removeFirst()
            visited++
            if (node.isVisibleToUser) {
                val isEditable = node.isEditable ||
                    node.className?.toString()?.contains("EditText", ignoreCase = true) == true
                if (isEditable && (!requireFocused || node.isFocused)) {
                    return true
                }
            }
            if (depth < MAX_INTERACTIVE_DEPTH) {
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    val child = node.getChild(i) ?: continue
                    queue.add(child to (depth + 1))
                }
            }
        }
        return false
    }

    private fun resolvePackageVersion(packageName: String): Pair<Long?, String?> {
        versionCache[packageName]?.let { return it }
        val info = runCatching {
            val pi = packageManager.getPackageInfo(packageName, 0)
            pi.longVersionCode to pi.versionName
        }.getOrDefault(null to null)
        versionCache[packageName] = info
        return info
    }
}
