package io.github.nitsuya.aa.display.nav

import android.content.Context
import android.graphics.Bitmap
import android.view.Display
import java.util.Locale
import java.util.concurrent.CopyOnWriteArraySet

object NavNotificationBus {

    interface Listener {
        fun onNavNotificationPosted(snapshot: NavNotificationSnapshot, iconBitmap: Bitmap?)
        fun onNavNotificationRemoved(packageName: String, notificationKey: String)
    }

    @Volatile
    var relayEnabled: Boolean = false

    @Volatile
    var captureEnabled: Boolean = false

    @Volatile
    var targetDisplayId: Int = Display.INVALID_DISPLAY

    @Volatile
    var accessibilityServiceConnected: Boolean = false

    @Volatile
    var lastAccessibilityDiag: String = "-"

    @Volatile
    var lastForegroundPackage: String? = null

    @Volatile
    var lastAccessibilityDispatchElapsedMs: Long = 0L

    @Volatile
    var lastVisualDiag: String = "-"

    @Volatile
    var suppressPhoneImeOverlayUntilElapsedMs: Long = 0L

    private val listeners = CopyOnWriteArraySet<Listener>()

    fun extendPhoneImeOverlaySuppression(nowElapsedMs: Long, durationMs: Long) {
        val target = nowElapsedMs + durationMs.coerceAtLeast(0L)
        if (target > suppressPhoneImeOverlayUntilElapsedMs) {
            suppressPhoneImeOverlayUntilElapsedMs = target
        }
    }

    fun setPhoneImeOverlaySuppression(nowElapsedMs: Long, durationMs: Long) {
        suppressPhoneImeOverlayUntilElapsedMs = nowElapsedMs + durationMs.coerceAtLeast(0L)
    }

    fun clearPhoneImeOverlaySuppression() {
        suppressPhoneImeOverlayUntilElapsedMs = 0L
    }

    fun isPhoneImeOverlaySuppressed(nowElapsedMs: Long): Boolean {
        return nowElapsedMs < suppressPhoneImeOverlayUntilElapsedMs
    }

    fun isActive(): Boolean = relayEnabled || captureEnabled

    fun hasListeners(): Boolean = listeners.isNotEmpty()

    fun register(listener: Listener) {
        listeners.add(listener)
    }

    fun unregister(listener: Listener) {
        listeners.remove(listener)
    }

    fun dispatchPosted(snapshot: NavNotificationSnapshot, iconBitmap: Bitmap?) {
        for (listener in listeners) {
            runCatching {
                listener.onNavNotificationPosted(snapshot, iconBitmap)
            }
        }
    }

    fun dispatchRemoved(packageName: String, notificationKey: String) {
        for (listener in listeners) {
            runCatching {
                listener.onNavNotificationRemoved(packageName, notificationKey)
            }
        }
    }

    fun recordStandaloneSampleIfNeeded(context: Context, snapshot: NavNotificationSnapshot) {
        if (!captureEnabled || listeners.isNotEmpty()) return
        if (NavExcludedPackages.isExcluded(snapshot.packageName)) return
        val profile = NavProfileStore.resolveProfile(
            context = context,
            packageName = snapshot.packageName,
            versionCode = snapshot.appVersionCode,
            versionName = snapshot.appVersionName,
        )
        val parsed = NavNotificationParser.parse(snapshot, profile)
        if (profile != null || parsed != null || NavNotificationParser.looksLikeNavigationNotification(snapshot)) {
            recordSampleFromSnapshot(context, snapshot, parsed)
        }
    }

    fun recordSampleFromSnapshot(
        context: Context,
        snapshot: NavNotificationSnapshot,
        parsed: NavParsedGuidance?,
    ) {
        if (NavExcludedPackages.isExcluded(snapshot.packageName)) return
        val summary = parsed?.let {
            "${it.turnDebugLabel()} (${it.turnType.name}/${it.turnSide.name}) ${it.distanceMeters}m ${it.roadName}"
        }
        val boundsText = snapshot.visualBannerBounds?.let { b ->
            String.format(Locale.US, "%.3f,%.3f,%.3f,%.3f", b.left, b.top, b.right, b.bottom)
        }
        NavProfileStore.recordSample(
            context,
            NavCapturedSample(
                timestampMs = snapshot.postedAtMs,
                packageName = snapshot.packageName,
                versionCode = snapshot.appVersionCode,
                versionName = snapshot.appVersionName,
                title = snapshot.title,
                text = snapshot.text,
                subText = snapshot.subText,
                bigText = snapshot.bigText,
                iconHash = snapshot.iconHash,
                parsedSummary = summary,
                source = snapshot.captureSource,
                visualTurnType = snapshot.visualTurnHint?.type?.name,
                visualTurnSide = snapshot.visualTurnHint?.side?.name,
                matchedBy = parsed?.matchedBy,
                parsedTurnType = parsed?.turnType?.name,
                parsedTurnSide = parsed?.turnSide?.name,
                parsedDistanceMeters = parsed?.distanceMeters,
                parsedRoadName = parsed?.roadName,
                bannerBounds = boundsText,
                arrowSplitRatio = snapshot.visualSplitRatio,
            ),
        )
        val iconHash = snapshot.iconHash
        val previewBase64 = snapshot.iconPreviewPngBase64
        if (!iconHash.isNullOrBlank() && !previewBase64.isNullOrBlank()) {
            NavProfileStore.recordIconPreview(context, iconHash, previewBase64)
        }
    }
}
