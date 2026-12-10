package io.github.nitsuya.aa.display.service

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService

class MediaNotificationListenerService : NotificationListenerService() {
    companion object {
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
}
