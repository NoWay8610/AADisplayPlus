package io.github.nitsuya.aa.display.util

interface AABroadcastConst {
    companion object {
        val ACTION_SCREEN_CONTROL = "aa.display.action.SCREEN_CONTROL"
        val ACTION_STEERING_WHEEL_CONTROL = "aa.display.action.STEERING_WHEEL_CONTROL"
        val ACTION_TRIGGER_AA_VOICE_ASSIST = "aa.display.action.TRIGGER_AA_VOICE_ASSIST"
        val ACTION_SYNC_SPLIT_UI = "aa.display.action.SYNC_SPLIT_UI"
        val EXTRA_ACTION = "aa.display.extra.ACTION"
        val EXTRA_TYPE = "aa.display.extra.TYPE"
        val EXTRA_SOURCE = "aa.display.extra.SOURCE"
        val EXTRA_SPLIT_FEATURE_ACTIVE = "aa.display.extra.SPLIT_FEATURE_ACTIVE"
        val EXTRA_SPLIT_ENABLED = "aa.display.extra.SPLIT_ENABLED"
        val EXTRA_SYSBAR_ORDER = "aa.display.extra.SYSBAR_ORDER"
        val EXTRA_GPS_INDICATOR_ENABLED = "aa.display.extra.GPS_INDICATOR_ENABLED"
        val EXTRA_GPS_CAR_ACTIVE = "aa.display.extra.GPS_CAR_ACTIVE"
        const val SCREEN_ACTION_SPLIT_TOGGLE = -1001
        const val SCREEN_ACTION_SPLIT_SWAP = -1002
    }
}