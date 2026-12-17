package io.github.nitsuya.aa.display.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.nav.NavCaptureSource
import io.github.nitsuya.aa.display.nav.NavExcludedPackages
import io.github.nitsuya.aa.display.nav.NavIconHasher
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NavNotificationSnapshot
import io.github.nitsuya.aa.display.nav.NavProfileStore
import java.util.concurrent.ConcurrentHashMap

class MediaNotificationListenerService : NotificationListenerService() {
    companion object {
        private const val AA_PACKAGE = "com.google.android.projection.gearhead"

        fun componentName(context: Context): ComponentName {
            return ComponentName(context, MediaNotificationListenerService::class.java)
        }

        fun isEnabled(context: Context): Boolean {
            val enabledListeners = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            ) ?: return false
            val component = componentName(context)
            val fullName = component.flattenToString()
            val shortName = component.flattenToShortString()
            return enabledListeners.split(":").any { entry ->
                val trimmed = entry.trim()
                trimmed == fullName || trimmed == shortName
            }
        }
    }

    private data class VersionInfo(val code: Long?, val name: String?)
    private val versionCache = ConcurrentHashMap<String, VersionInfo>()

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!NavNotificationBus.isActive() || sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == BuildConfig.APPLICATION_ID || pkg == AA_PACKAGE || NavExcludedPackages.isExcluded(pkg)) return

        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        if (title.isNullOrBlank() && text.isNullOrBlank() && subText.isNullOrBlank() && bigText.isNullOrBlank()) {
            return
        }

        val knownOrOngoing = sbn.isOngoing || NavProfileStore.hasProfileForPackage(this, pkg)
        val iconBitmap: Bitmap? = if (knownOrOngoing) {
            runCatching {
                val icon = notification.getLargeIcon() ?: notification.smallIcon
                NavIconHasher.drawableToBitmap(icon?.loadDrawable(this))
            }.getOrNull()
        } else {
            null
        }
        val iconHash = NavIconHasher.computeDHash(iconBitmap)
        val previewBase64 = if (NavNotificationBus.captureEnabled && iconBitmap != null) {
            NavIconHasher.encodePreviewPngBase64(iconBitmap)
        } else {
            null
        }
        val ver = resolvePackageVersion(pkg)

        val snapshot = NavNotificationSnapshot(
            packageName = pkg,
            appVersionCode = ver.code,
            appVersionName = ver.name,
            notificationKey = sbn.key ?: pkg,
            title = title,
            text = text,
            subText = subText,
            bigText = bigText,
            isOngoing = sbn.isOngoing,
            iconHash = iconHash,
            hasIcon = iconBitmap != null,
            postedAtMs = System.currentTimeMillis(),
            captureSource = NavCaptureSource.NOTIFICATION,
            iconPreviewPngBase64 = previewBase64,
        )
        NavNotificationBus.dispatchPosted(snapshot, iconBitmap)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (!NavNotificationBus.isActive() || sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == BuildConfig.APPLICATION_ID || pkg == AA_PACKAGE || NavExcludedPackages.isExcluded(pkg)) return
        NavNotificationBus.dispatchRemoved(pkg, sbn.key ?: pkg)
    }

    private fun resolvePackageVersion(packageName: String): VersionInfo {
        versionCache[packageName]?.let { return it }
        val info = runCatching {
            val pi = packageManager.getPackageInfo(packageName, 0)
            VersionInfo(pi.longVersionCode, pi.versionName)
        }.getOrDefault(VersionInfo(null, null))
        versionCache[packageName] = info
        return info
    }
}
