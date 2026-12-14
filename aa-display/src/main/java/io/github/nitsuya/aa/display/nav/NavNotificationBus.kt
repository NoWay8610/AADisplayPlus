package io.github.nitsuya.aa.display.nav

import android.content.Context
import android.graphics.Bitmap
import android.view.Display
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

    private val listeners = CopyOnWriteArraySet<Listener>()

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
        val profile = NavProfileStore.resolveProfile(
            context = context,
            packageName = snapshot.packageName,
            versionCode = snapshot.appVersionCode,
            versionName = snapshot.appVersionName,
        )
        val parsed = NavNotificationParser.parse(snapshot, profile)
        if (profile != null || parsed != null || NavNotificationParser.looksLikeNavigationNotification(snapshot)) {
            val summary = parsed?.let {
                "${it.turnDebugLabel()} (${it.turnType.name}/${it.turnSide.name}) ${it.distanceMeters}m ${it.roadName}"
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
                ),
            )
        }
    }
}
