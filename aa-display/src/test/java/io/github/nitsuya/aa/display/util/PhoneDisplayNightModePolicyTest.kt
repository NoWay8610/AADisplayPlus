package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDisplayNightModePolicyTest {

    @Test
    fun `fromConfig parses valid values and falls back to DEFAULT`() {
        assertEquals(PhoneDisplayNightMode.DEFAULT, PhoneDisplayNightMode.fromConfig(null))
        assertEquals(PhoneDisplayNightMode.DEFAULT, PhoneDisplayNightMode.fromConfig(""))
        assertEquals(PhoneDisplayNightMode.DEFAULT, PhoneDisplayNightMode.fromConfig("unknown"))
        assertEquals(PhoneDisplayNightMode.DEFAULT, PhoneDisplayNightMode.fromConfig("default"))
        assertEquals(PhoneDisplayNightMode.FOLLOW_PHONE, PhoneDisplayNightMode.fromConfig("follow_phone"))
        assertEquals(PhoneDisplayNightMode.LIGHT, PhoneDisplayNightMode.fromConfig("LIGHT"))
        assertEquals(PhoneDisplayNightMode.DARK, PhoneDisplayNightMode.fromConfig(" dark "))
    }

    @Test
    fun `isCarMode and extractValidNightBits inspect uiMode masks accurately`() {
        assertTrue(PhoneDisplayNightModePolicy.isCarMode(PhoneDisplayNightModePolicy.UI_MODE_TYPE_CAR or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES))
        assertFalse(PhoneDisplayNightModePolicy.isCarMode(0x01 or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO))

        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO,
            PhoneDisplayNightModePolicy.extractValidNightBits(0x01 or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
            PhoneDisplayNightModePolicy.extractValidNightBits(0x03 or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES),
        )
        assertNull(
            PhoneDisplayNightModePolicy.extractValidNightBits(0x01 or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_UNDEFINED),
        )
    }

    @Test
    fun `resolveTargetNightBits follows mode priority and falls back cleanly`() {
        assertNull(
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.DEFAULT,
                lastNonCarNightBits = PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
                settingsUiNightMode = PhoneDisplayNightModePolicy.SETTINGS_NIGHT_NO,
            ),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO,
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.LIGHT,
                lastNonCarNightBits = PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
                settingsUiNightMode = PhoneDisplayNightModePolicy.SETTINGS_NIGHT_YES,
            ),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.DARK,
                lastNonCarNightBits = PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO,
                settingsUiNightMode = PhoneDisplayNightModePolicy.SETTINGS_NIGHT_NO,
            ),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.FOLLOW_PHONE,
                lastNonCarNightBits = PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
                settingsUiNightMode = PhoneDisplayNightModePolicy.SETTINGS_NIGHT_NO,
            ),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO,
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.FOLLOW_PHONE,
                lastNonCarNightBits = null,
                settingsUiNightMode = PhoneDisplayNightModePolicy.SETTINGS_NIGHT_NO,
            ),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES,
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.FOLLOW_PHONE,
                lastNonCarNightBits = null,
                settingsUiNightMode = PhoneDisplayNightModePolicy.SETTINGS_NIGHT_YES,
            ),
        )
        assertNull(
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.FOLLOW_PHONE,
                lastNonCarNightBits = null,
                settingsUiNightMode = 0,
            ),
        )
        assertNull(
            PhoneDisplayNightModePolicy.resolveTargetNightBits(
                mode = PhoneDisplayNightMode.FOLLOW_PHONE,
                lastNonCarNightBits = null,
                settingsUiNightMode = 3,
            ),
        )
    }

    @Test
    fun `applyNightBitsIfChanged preserves other uiMode bits and returns null when unchanged`() {
        val carLight = PhoneDisplayNightModePolicy.UI_MODE_TYPE_CAR or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO
        val carDark = PhoneDisplayNightModePolicy.UI_MODE_TYPE_CAR or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES

        assertEquals(
            carDark,
            PhoneDisplayNightModePolicy.applyNightBitsIfChanged(carLight, PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES),
        )
        assertEquals(
            carLight,
            PhoneDisplayNightModePolicy.applyNightBitsIfChanged(carDark, PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO),
        )
        assertNull(
            PhoneDisplayNightModePolicy.applyNightBitsIfChanged(carDark, PhoneDisplayNightModePolicy.UI_MODE_NIGHT_YES),
        )
        assertNull(
            PhoneDisplayNightModePolicy.applyNightBitsIfChanged(carDark, null),
        )
    }

    @Test
    fun `resolveAppCompatLocalNightMode and shouldInterceptDisplayZeroNightMode work as expected`() {
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_UNSPECIFIED,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.DEFAULT, PhoneDisplayNightModePolicy.SETTINGS_NIGHT_YES),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_NO,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.LIGHT, PhoneDisplayNightModePolicy.SETTINGS_NIGHT_YES),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_YES,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.DARK, PhoneDisplayNightModePolicy.SETTINGS_NIGHT_NO),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_YES,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.FOLLOW_PHONE, PhoneDisplayNightModePolicy.SETTINGS_NIGHT_YES),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_NO,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.FOLLOW_PHONE, PhoneDisplayNightModePolicy.SETTINGS_NIGHT_NO),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_FOLLOW_SYSTEM,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.FOLLOW_PHONE, 0),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_FOLLOW_SYSTEM,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.FOLLOW_PHONE, 3),
        )
        assertEquals(
            PhoneDisplayNightModePolicy.APPCOMPAT_NIGHT_FOLLOW_SYSTEM,
            PhoneDisplayNightModePolicy.resolveAppCompatLocalNightMode(PhoneDisplayNightMode.FOLLOW_PHONE, null),
        )

        val nonCarMode = 0x01 or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO
        val carMode = PhoneDisplayNightModePolicy.UI_MODE_TYPE_CAR or PhoneDisplayNightModePolicy.UI_MODE_NIGHT_NO
        assertFalse(PhoneDisplayNightModePolicy.shouldInterceptDisplayZeroNightMode(nonCarMode, hasActiveProjectionDisplay = false))
        assertTrue(PhoneDisplayNightModePolicy.shouldInterceptDisplayZeroNightMode(nonCarMode, hasActiveProjectionDisplay = true))
        assertTrue(PhoneDisplayNightModePolicy.shouldInterceptDisplayZeroNightMode(carMode, hasActiveProjectionDisplay = false))
    }
}
