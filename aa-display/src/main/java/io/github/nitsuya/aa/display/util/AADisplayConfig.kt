package io.github.nitsuya.aa.display.util

import android.content.SharedPreferences
import io.github.nitsuya.aa.display.nav.NavClusterCommandPolicy
import io.github.nitsuya.aa.display.nav.NavClusterProtocolMode
import java.io.StringReader
import java.util.*
import kotlin.streams.toList

sealed class AADisplayConfig<T>(val key: String) {
    companion object {
        const val ConfigName = "aadisplay_config"
    }

    abstract fun get(config: SharedPreferences?): T

    object LauncherPackage: StringConfig("LauncherPackage", "com.autonavi.amapauto")
    object HomePackage: StringConfig("HomePackage", "com.ss.squarehome2")
    object BuiltinLauncherApps: ArrayStringConfig("BuiltinLauncherApps")
    object AutoOpen: BooleanConfig("AutoOpen", true)
    object VirtualDisplayDpi: IntConfig("VirtualDisplayDpi", 0)
    object VirtualDisplayWidth: IntConfig("VirtualDisplayWidth", 0)
    object VirtualDisplayHeight: IntConfig("VirtualDisplayHeight", 0)
    object AndroidAutoDpi: IntConfig("AndroidAutoDpi", 0)
    object DelayDestroyTime: IntConfig("DelayDestroyTime", 180)
    object ScreenOffReplaceLockScreen: BooleanConfig("ScreenOffReplaceLockScreen", true)
    object ScreenOffBlackOverlayFallback: BooleanConfig("ScreenOffBlackOverlayFallback", true)
    object AutoBlackoutOnConnect: BooleanConfig("AutoBlackoutOnConnect", false)
    object AutoBlackoutDelaySec: IntConfig("AutoBlackoutDelaySec", VoiceControlPolicy.DEFAULT_AUTO_BLACKOUT_DELAY_SEC)
    object BlackoutDoubleTapVoiceEnabled: BooleanConfig("BlackoutDoubleTapVoiceEnabled", false)
    object VoiceAssistTarget: StringConfig("VoiceAssistTarget", null)
    object VoiceAssistInAppFailureAction: StringConfig("VoiceAssistInAppFailureAction", VoiceInAppFailureAction.TOAST.configValue)
    object VoiceAssistCancelAction: StringConfig("VoiceAssistCancelAction", io.github.nitsuya.aa.display.util.VoiceAssistCancelAction.CANCEL_ONLY.configValue)
    object VoiceAssistSinglePressCancelEnabled: BooleanConfig("VoiceAssistSinglePressCancelEnabled", true)
    object DebugInputInjectionLog: BooleanConfig("DebugInputInjectionLog", false)
    object CloseLauncherDashboard: BooleanConfig("CloseLauncherDashboard", true)
    object ExperimentalExcludeOemCategory: BooleanConfig("ExperimentalExcludeOemCategory", false)
    object ExperimentalAllowlistNavPackage: BooleanConfig("ExperimentalAllowlistNavPackage", false)
    object ForceRightAngle: BooleanConfig("ForceRightAngle", true)
    object DisplayImePolicy: IntConfig("DisplayImePolicy", 0) //WindowManager.DISPLAY_IME_POLICY_LOCAL:0, WindowManager.DISPLAY_IME_POLICY_FALLBACK_DISPLAY:1
    object PhoneDisplayNightMode: StringConfig("PhoneDisplayNightMode", io.github.nitsuya.aa.display.util.PhoneDisplayNightMode.FOLLOW_PHONE.configValue)
    object ShowFloatingController: BooleanConfig("ShowFloatingController", true)
    object MediaBarEnabled: BooleanConfig("MediaBarEnabled", false)
    object MediaBarPosition: StringConfig("MediaBarPosition", "bottom")
    object MediaBarRestorePlaybackModes: BooleanConfig("MediaBarRestorePlaybackModes", true)
    object PseudoSplitScreenEnabled: BooleanConfig("PseudoSplitScreenEnabled", false)
    object PseudoSplitScreenRememberState: BooleanConfig("PseudoSplitScreenRememberState", false)
    object PseudoSplitScreenSide: StringConfig("PseudoSplitScreenSide", SplitPaneSide.LEFT.configValue)
    object SysbarButtonOrder: StringConfig("SysbarButtonOrder", io.github.nitsuya.aa.display.util.SysbarButtonOrder.SPLIT_BACK_RECENT_HOME.configValue)
    object PhoneNavSubDisplayEnabled: BooleanConfig("PhoneNavSubDisplayEnabled", false)
    object PhoneNavSubDisplayFitMode: StringConfig("PhoneNavSubDisplayFitMode", io.github.nitsuya.aa.display.util.PhoneNavSubDisplayFitMode.FIT_VERTICAL.configValue)
    object PhoneNavSubDisplayMaskBg: BooleanConfig("PhoneNavSubDisplayMaskBg", false)
    object CarGpsOverrideEnabled: BooleanConfig("CarGpsOverrideEnabled", false)
    object CarGpsOverrideMode: StringConfig("CarGpsOverrideMode", "system")
    object CarGpsStaleTimeoutSec: IntConfig("CarGpsStaleTimeoutSec", CarGpsPolicy.DEFAULT_STALE_TIMEOUT_SEC)
    object SysbarGpsIndicatorEnabled: BooleanConfig("SysbarGpsIndicatorEnabled", false)
    object GpsDebugBarEnabled: BooleanConfig("GpsDebugBarEnabled", false)
    object GpsDebugBarPosition: StringConfig("GpsDebugBarPosition", "top")
    object CarNavClusterEnabled: BooleanConfig("CarNavClusterEnabled", false)
    object CarNavProtocolMode: StringConfig("CarNavProtocolMode", NavClusterProtocolMode.AUTO.configValue)
    object CarNavCaptureEnabled: BooleanConfig("CarNavCaptureEnabled", false)
    object CarNavDebugEnabled: BooleanConfig("CarNavDebugEnabled", false)
    object CarNavPollIntervalMs: IntConfig("CarNavPollIntervalMs", NavClusterCommandPolicy.DEFAULT_POLL_INTERVAL_MS.toInt())
    object CarNavCustomBitmapEnabled: BooleanConfig("CarNavCustomBitmapEnabled", false)
    object VoiceAssistShell: StringConfig("VoiceAssistShell", null)
    object CreateVirtualDisplayBefore: ArrayStringConfig("CreateVirtualDisplayBefore")
    object DestroyVirtualDisplayAfter: ArrayStringConfig("DestroyVirtualDisplayAfter")
    object ComGoogleAndroidGmsCarProps: PropertiesConfig("ComGoogleAndroidGmsCarProps")
    object ComGoogleAndroidProjectionGearheadProps: PropertiesConfig("ComGoogleAndroidProjectionGearheadProps")


    abstract class StringConfig(key: String, private val defValue: String? = null): AADisplayConfig<String?>(key){
        override fun get(config: SharedPreferences?): String? = config?.getString(key, defValue)?.trim()?.let {
            it.ifBlank { defValue }
        } ?: null
    }
    abstract class BooleanConfig(key: String, private val defValue: Boolean = false): AADisplayConfig<Boolean>(key){
        override fun get(config: SharedPreferences?): Boolean = config?.getBoolean(key, defValue) ?: defValue
    }
    abstract class IntConfig(key: String, private val defValue: Int = 0): AADisplayConfig<Int>(key){
        private val defValueStr = defValue.toString()
        override fun get(config: SharedPreferences?): Int = tryOrNull { config?.getString(key, defValueStr)?.toInt() } ?: defValue
    }
    abstract class ArrayStringConfig(key: String): AADisplayConfig<Array<String>>(key){
        override fun get(config: SharedPreferences?): Array<String>{
            return config?.getString(key, null)?.let {
                it.split("\n").stream().map(String::trim).filter(String::isNotBlank).toList().toTypedArray()
            } ?: emptyArray()
        }
    }
    abstract class PropertiesConfig(key: String): AADisplayConfig<Properties?>(key){
        override fun get(config: SharedPreferences?): Properties?{
            return config?.getString(key, null)?.let {
                Properties().apply {
                    load(StringReader(it))
                }
            } ?: null
        }
    }

}
