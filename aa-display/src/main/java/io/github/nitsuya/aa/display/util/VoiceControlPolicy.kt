package io.github.nitsuya.aa.display.util

enum class VoiceAssistTarget(val configValue: String) {
    ANDROID_AUTO("android_auto"),
    IN_APP("in_app"),
    SHELL("shell"),
    ;

    companion object {
        fun fromConfigValue(value: String?): VoiceAssistTarget? {
            val normalized = value?.trim()?.lowercase()
            return values().firstOrNull { it.configValue == normalized }
        }
    }
}

enum class VoiceInAppFailureAction(val configValue: String) {
    NONE("none"),
    TOAST("toast"),
    FALLBACK_AA("fallback_aa"),
    ;

    companion object {
        fun fromConfigValue(value: String?): VoiceInAppFailureAction? {
            val normalized = value?.trim()?.lowercase()
            return values().firstOrNull { it.configValue == normalized }
        }
    }
}

enum class VoiceAssistCancelAction(val configValue: String) {
    CANCEL_ONLY("cancel_only"),
    RETURN_TO_CURRENT_LOCATION("return_to_current_location"),
    ;

    companion object {
        fun fromConfigValue(value: String?): VoiceAssistCancelAction? {
            val normalized = value?.trim()?.lowercase()
            return values().firstOrNull { it.configValue == normalized }
        }
    }
}

enum class BlackoutMode {
    DISABLED,
    FORCE_BLACK_OVERLAY,
    SURFACE_CONTROL_WITH_OVERLAY_FALLBACK,
    SURFACE_CONTROL_ONLY,
}

object VoiceControlPolicy {
    const val DEFAULT_AUTO_BLACKOUT_DELAY_SEC = 3
    const val MIN_AUTO_BLACKOUT_DELAY_SEC = 0
    const val MAX_AUTO_BLACKOUT_DELAY_SEC = 60

    fun resolveVoiceAssistTarget(
        targetConfig: String?,
        legacyShell: String?,
    ): VoiceAssistTarget {
        val explicit = VoiceAssistTarget.fromConfigValue(targetConfig)
        if (explicit != null) {
            return explicit
        }
        return if (!legacyShell.isNullOrBlank()) {
            VoiceAssistTarget.SHELL
        } else {
            VoiceAssistTarget.ANDROID_AUTO
        }
    }

    fun resolveFailureAction(configValue: String?): VoiceInAppFailureAction {
        return VoiceInAppFailureAction.fromConfigValue(configValue) ?: VoiceInAppFailureAction.TOAST
    }

    fun resolveCancelAction(configValue: String?): VoiceAssistCancelAction {
        return VoiceAssistCancelAction.fromConfigValue(configValue) ?: VoiceAssistCancelAction.CANCEL_ONLY
    }

    fun resolveBlackoutMode(
        screenOffReplaceLockScreen: Boolean,
        blackOverlayFallback: Boolean,
        doubleTapVoiceEnabled: Boolean,
    ): BlackoutMode {
        if (!screenOffReplaceLockScreen) {
            return BlackoutMode.DISABLED
        }
        if (doubleTapVoiceEnabled) {
            return BlackoutMode.FORCE_BLACK_OVERLAY
        }
        return if (blackOverlayFallback) {
            BlackoutMode.SURFACE_CONTROL_WITH_OVERLAY_FALLBACK
        } else {
            BlackoutMode.SURFACE_CONTROL_ONLY
        }
    }

    fun clampAutoBlackoutDelayMs(delaySec: Int): Long {
        return delaySec.coerceIn(MIN_AUTO_BLACKOUT_DELAY_SEC, MAX_AUTO_BLACKOUT_DELAY_SEC) * 1_000L
    }

    fun shouldAllowCancelForSource(
        source: String,
        singlePressCancelEnabled: Boolean,
    ): Boolean {
        return when (source) {
            "blackout_double_tap", "steering_long_click" -> true
            "aa_dock_assistant", "steering_click" -> singlePressCancelEnabled
            else -> false
        }
    }
}
