package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceControlPolicyTest {

    @Test
    fun `resolveVoiceAssistTarget honors explicit target over legacy shell`() {
        assertEquals(
            VoiceAssistTarget.ANDROID_AUTO,
            VoiceControlPolicy.resolveVoiceAssistTarget("android_auto", "am start foo"),
        )
        assertEquals(
            VoiceAssistTarget.IN_APP,
            VoiceControlPolicy.resolveVoiceAssistTarget("in_app", "am start foo"),
        )
        assertEquals(
            VoiceAssistTarget.SHELL,
            VoiceControlPolicy.resolveVoiceAssistTarget("shell", null),
        )
    }

    @Test
    fun `resolveVoiceAssistTarget falls back to shell when legacy shell is set and target unset`() {
        assertEquals(
            VoiceAssistTarget.SHELL,
            VoiceControlPolicy.resolveVoiceAssistTarget(null, "input keyevent 84"),
        )
        assertEquals(
            VoiceAssistTarget.SHELL,
            VoiceControlPolicy.resolveVoiceAssistTarget("   ", "input keyevent 84"),
        )
    }

    @Test
    fun `resolveVoiceAssistTarget defaults to android auto when both unset`() {
        assertEquals(
            VoiceAssistTarget.ANDROID_AUTO,
            VoiceControlPolicy.resolveVoiceAssistTarget(null, null),
        )
        assertEquals(
            VoiceAssistTarget.ANDROID_AUTO,
            VoiceControlPolicy.resolveVoiceAssistTarget("unknown_value", ""),
        )
    }

    @Test
    fun `resolveFailureAction supports all actions and defaults to toast`() {
        assertEquals(VoiceInAppFailureAction.NONE, VoiceControlPolicy.resolveFailureAction("none"))
        assertEquals(VoiceInAppFailureAction.TOAST, VoiceControlPolicy.resolveFailureAction("toast"))
        assertEquals(VoiceInAppFailureAction.FALLBACK_AA, VoiceControlPolicy.resolveFailureAction("fallback_aa"))
        assertEquals(VoiceInAppFailureAction.TOAST, VoiceControlPolicy.resolveFailureAction(null))
        assertEquals(VoiceInAppFailureAction.TOAST, VoiceControlPolicy.resolveFailureAction("invalid"))
    }

    @Test
    fun `resolveCancelAction supports all actions and defaults to cancel only`() {
        assertEquals(VoiceAssistCancelAction.CANCEL_ONLY, VoiceControlPolicy.resolveCancelAction("cancel_only"))
        assertEquals(
            VoiceAssistCancelAction.RETURN_TO_CURRENT_LOCATION,
            VoiceControlPolicy.resolveCancelAction("return_to_current_location"),
        )
        assertEquals(VoiceAssistCancelAction.CANCEL_ONLY, VoiceControlPolicy.resolveCancelAction(null))
        assertEquals(VoiceAssistCancelAction.CANCEL_ONLY, VoiceControlPolicy.resolveCancelAction("unknown"))
    }

    @Test
    fun `resolveBlackoutMode forces black overlay when double tap voice enabled`() {
        assertEquals(
            BlackoutMode.FORCE_BLACK_OVERLAY,
            VoiceControlPolicy.resolveBlackoutMode(
                screenOffReplaceLockScreen = true,
                blackOverlayFallback = false,
                doubleTapVoiceEnabled = true,
            ),
        )
        assertEquals(
            BlackoutMode.FORCE_BLACK_OVERLAY,
            VoiceControlPolicy.resolveBlackoutMode(
                screenOffReplaceLockScreen = true,
                blackOverlayFallback = true,
                doubleTapVoiceEnabled = true,
            ),
        )
    }

    @Test
    fun `resolveBlackoutMode preserves normal behavior when double tap voice disabled`() {
        assertEquals(
            BlackoutMode.DISABLED,
            VoiceControlPolicy.resolveBlackoutMode(
                screenOffReplaceLockScreen = false,
                blackOverlayFallback = true,
                doubleTapVoiceEnabled = true,
            ),
        )
        assertEquals(
            BlackoutMode.SURFACE_CONTROL_WITH_OVERLAY_FALLBACK,
            VoiceControlPolicy.resolveBlackoutMode(
                screenOffReplaceLockScreen = true,
                blackOverlayFallback = true,
                doubleTapVoiceEnabled = false,
            ),
        )
        assertEquals(
            BlackoutMode.SURFACE_CONTROL_ONLY,
            VoiceControlPolicy.resolveBlackoutMode(
                screenOffReplaceLockScreen = true,
                blackOverlayFallback = false,
                doubleTapVoiceEnabled = false,
            ),
        )
    }

    @Test
    fun `clampAutoBlackoutDelayMs clamps bounds and converts to ms`() {
        assertEquals(0L, VoiceControlPolicy.clampAutoBlackoutDelayMs(-5))
        assertEquals(0L, VoiceControlPolicy.clampAutoBlackoutDelayMs(0))
        assertEquals(3_000L, VoiceControlPolicy.clampAutoBlackoutDelayMs(3))
        assertEquals(60_000L, VoiceControlPolicy.clampAutoBlackoutDelayMs(120))
    }

    @Test
    fun `shouldAllowCancelForSource honors single press setting and always allows long press or double tap`() {
        assertEquals(true, VoiceControlPolicy.shouldAllowCancelForSource("blackout_double_tap", false))
        assertEquals(true, VoiceControlPolicy.shouldAllowCancelForSource("blackout_double_tap", true))
        assertEquals(true, VoiceControlPolicy.shouldAllowCancelForSource("steering_long_click", false))
        assertEquals(true, VoiceControlPolicy.shouldAllowCancelForSource("steering_long_click", true))

        assertEquals(false, VoiceControlPolicy.shouldAllowCancelForSource("aa_dock_assistant", false))
        assertEquals(true, VoiceControlPolicy.shouldAllowCancelForSource("aa_dock_assistant", true))
        assertEquals(false, VoiceControlPolicy.shouldAllowCancelForSource("steering_click", false))
        assertEquals(true, VoiceControlPolicy.shouldAllowCancelForSource("steering_click", true))

        assertEquals(false, VoiceControlPolicy.shouldAllowCancelForSource("broadcast", true))
        assertEquals(false, VoiceControlPolicy.shouldAllowCancelForSource("unknown", true))
        assertEquals(false, VoiceControlPolicy.shouldAllowCancelForSource("", false))
    }
}
