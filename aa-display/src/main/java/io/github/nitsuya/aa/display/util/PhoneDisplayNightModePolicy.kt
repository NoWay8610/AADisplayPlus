package io.github.nitsuya.aa.display.util

enum class PhoneDisplayNightMode(val configValue: String) {
    DEFAULT("default"),
    FOLLOW_PHONE("follow_phone"),
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun fromConfig(value: String?): PhoneDisplayNightMode {
            val normalized = value?.trim()?.lowercase()
            return values().firstOrNull { it.configValue == normalized } ?: DEFAULT
        }
    }
}

/**
 * Pure policy for decoupling Display 0 (phone screen) light/dark uiMode bits
 * from Android Auto's Car Mode override.
 */
object PhoneDisplayNightModePolicy {
    const val UI_MODE_TYPE_MASK = 0x0f
    const val UI_MODE_TYPE_CAR = 0x03

    const val UI_MODE_NIGHT_MASK = 0x30
    const val UI_MODE_NIGHT_UNDEFINED = 0x00
    const val UI_MODE_NIGHT_NO = 0x10
    const val UI_MODE_NIGHT_YES = 0x20

    const val SETTINGS_NIGHT_NO = 1
    const val SETTINGS_NIGHT_YES = 2

    const val APPCOMPAT_NIGHT_UNSPECIFIED = -100
    const val APPCOMPAT_NIGHT_FOLLOW_SYSTEM = -1
    const val APPCOMPAT_NIGHT_NO = 1
    const val APPCOMPAT_NIGHT_YES = 2

    fun isCarMode(uiMode: Int): Boolean = (uiMode and UI_MODE_TYPE_MASK) == UI_MODE_TYPE_CAR

    fun shouldInterceptDisplayZeroNightMode(
        uiMode: Int,
        hasActiveProjectionDisplay: Boolean,
    ): Boolean = isCarMode(uiMode) || hasActiveProjectionDisplay

    fun resolveAppCompatLocalNightMode(
        mode: PhoneDisplayNightMode,
        systemUiNightMode: Int?,
    ): Int {
        return when (mode) {
            PhoneDisplayNightMode.DEFAULT -> APPCOMPAT_NIGHT_UNSPECIFIED
            PhoneDisplayNightMode.LIGHT -> APPCOMPAT_NIGHT_NO
            PhoneDisplayNightMode.DARK -> APPCOMPAT_NIGHT_YES
            PhoneDisplayNightMode.FOLLOW_PHONE -> when (systemUiNightMode) {
                SETTINGS_NIGHT_YES -> APPCOMPAT_NIGHT_YES
                SETTINGS_NIGHT_NO -> APPCOMPAT_NIGHT_NO
                else -> APPCOMPAT_NIGHT_FOLLOW_SYSTEM
            }
        }
    }

    fun extractValidNightBits(uiMode: Int): Int? {
        return when (uiMode and UI_MODE_NIGHT_MASK) {
            UI_MODE_NIGHT_NO -> UI_MODE_NIGHT_NO
            UI_MODE_NIGHT_YES -> UI_MODE_NIGHT_YES
            else -> null
        }
    }

    fun mapSettingsNightModeToBits(settingsUiNightMode: Int): Int? {
        return when (settingsUiNightMode) {
            SETTINGS_NIGHT_NO -> UI_MODE_NIGHT_NO
            SETTINGS_NIGHT_YES -> UI_MODE_NIGHT_YES
            else -> null
        }
    }

    fun resolveTargetNightBits(
        mode: PhoneDisplayNightMode,
        lastNonCarNightBits: Int?,
        settingsUiNightMode: Int?,
    ): Int? {
        return when (mode) {
            PhoneDisplayNightMode.DEFAULT -> null
            PhoneDisplayNightMode.LIGHT -> UI_MODE_NIGHT_NO
            PhoneDisplayNightMode.DARK -> UI_MODE_NIGHT_YES
            PhoneDisplayNightMode.FOLLOW_PHONE ->
                lastNonCarNightBits ?: settingsUiNightMode?.let(::mapSettingsNightModeToBits)
        }
    }

    /**
     * Returns updated uiMode with target night bits applied, or null if no change is needed.
     */
    fun applyNightBitsIfChanged(currentUiMode: Int, targetNightBits: Int?): Int? {
        if (targetNightBits == null) return null
        if ((currentUiMode and UI_MODE_NIGHT_MASK) == targetNightBits) return null
        return (currentUiMode and UI_MODE_NIGHT_MASK.inv()) or targetNightBits
    }
}
