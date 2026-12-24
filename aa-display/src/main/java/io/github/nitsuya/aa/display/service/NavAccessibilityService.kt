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
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.nav.NavCapturedSample
import io.github.nitsuya.aa.display.nav.NavExcludedPackages
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NavProfileStore
import io.github.nitsuya.aa.display.nav.NavUiNodeExtractor
import io.github.nitsuya.aa.display.nav.NavVisualBannerDetector
import io.github.nitsuya.aa.display.nav.UiClickableNode
import io.github.nitsuya.aa.display.nav.UiTextNode
import java.lang.ref.WeakReference
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap

class NavAccessibilityService : AccessibilityService() {

    companion object {
        private const val THROTTLE_MS = 400L
        private const val POLL_INTERVAL_MS = 1_000L
        private const val MAX_NODES = 150
        private const val MAX_DEPTH = 16
        private const val MAX_INTERACTIVE_DEPTH = 40
        private const val MAX_INTERACTIVE_VISITED = 2000

        @Volatile
        private var instanceRef: WeakReference<NavAccessibilityService>? = null

        fun captureInteractiveNodes(displayId: Int): Pair<String?, List<UiClickableNode>> {
            val service = instanceRef?.get() ?: return null to emptyList()
            return service.collectInteractiveNodesForDisplay(displayId)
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
    private val versionCache = ConcurrentHashMap<String, Pair<Long?, String?>>()
    private val ignoredPackages = setOf(
        BuildConfig.APPLICATION_ID,
        "com.google.android.projection.gearhead",
        "com.android.systemui",
    ) + NavExcludedPackages.PACKAGES

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!pollRunning) return
            if (NavNotificationBus.isActive()) {
                scanDisplay(null)
            }
            mainHandler.postDelayed(this, POLL_INTERVAL_MS)
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        NavNotificationBus.accessibilityServiceConnected = true
        NavNotificationBus.lastAccessibilityDiag = "CONNECTED"
        startPoll()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopPoll()
        instanceRef = null
        NavNotificationBus.accessibilityServiceConnected = false
        NavNotificationBus.lastAccessibilityDiag = "STOPPED"
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        stopPoll()
        instanceRef = null
        NavNotificationBus.accessibilityServiceConnected = false
        NavNotificationBus.lastAccessibilityDiag = "STOPPED"
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!NavNotificationBus.isActive()) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastScanElapsedMs < THROTTLE_MS) return
        lastScanElapsedMs = now
        scanDisplay(event)
    }

    override fun onInterrupt() {}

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
