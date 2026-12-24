package io.github.nitsuya.aa.display.xposed.hook.aa

import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import io.github.nitsuya.aa.display.util.AABroadcastConst
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.VoiceAssistTarget
import io.github.nitsuya.aa.display.util.VoiceControlPolicy
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.getObject
import io.github.nitsuya.aa.display.xposed.hook.AaHook
import io.github.nitsuya.aa.display.xposed.log
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.HashMap
import java.util.HashSet
import java.util.concurrent.atomic.AtomicBoolean

object AaBtnEventHook: AaHook() {
    override val tagName: String = "AAD_AaBtnEventHook"
    private const val ACTION_PROJECTED_KEY_EVENT = "android.intent.action.projected.KEY_EVENT"
    private const val ACTION_MEDIA_BUTTON = "android.intent.action.MEDIA_BUTTON"

    private val triggerReceiverRegistered = AtomicBoolean(false)
    private val bypassSyntheticSearchKey = ThreadLocal<Boolean>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var projectedKeyEventReceiverRef: WeakReference<Any>? = null
    @Volatile
    private var projectedKeyEventOnReceiveRef: Method? = null
    @Volatile
    private var appContextRef: WeakReference<Context>? = null

    override fun isSupportProcess(processName: String): Boolean {
        return processProjection == processName
    }

    override fun hook(config: SharedPreferences, ctx: XposedRuntimeContext) {
        val appContext = ctx.appContext
        if (appContext != null) {
            appContextRef = WeakReference(appContext)
            registerVoiceTriggerReceiver(appContext)
        }
        val isLoadHookReceive = Collections.synchronizedSet(HashSet<String>())
        val isDisposeHookReceive = Collections.synchronizedMap(HashMap<String, Any>())
        val longPressStatusHookReceive = Collections.synchronizedMap(HashMap<Int, AtomicBoolean>())
        ctx.findAllMethods(ContextWrapper::class.java) {
            name == "registerReceiver"
        }.forEach { registerReceiver ->
            ctx.hookBefore(registerReceiver) { param ->
                runCatching {
                    if (param.args[0] == null) return@hookBefore
                    val intentFilter = param.args[1] as IntentFilter
                    val mActions = intentFilter.getObject("mActions") as Collection<String>
                    log(tagName,"registerReceiver->${param.args[0]!!.javaClass.name}:${mActions.joinToString()}")
                    if (mActions.size != 1) {
                        return@hookBefore
                    }
                    val needAction = mActions.first()
                    if (!(needAction == ACTION_MEDIA_BUTTON || needAction == ACTION_PROJECTED_KEY_EVENT)) {
                        return@hookBefore
                    }
                    val receiverObj = param.args[0]!!
                    val clazz = receiverObj.javaClass
                    val clazzName = clazz.name
                    if (needAction == ACTION_PROJECTED_KEY_EVENT) {
                        projectedKeyEventReceiverRef = WeakReference(receiverObj)
                    }
                    if (!isLoadHookReceive.add(clazzName)) {
                        return@hookBefore
                    }
                    isDisposeHookReceive.putIfAbsent(needAction, receiverObj)
                    try {
                        val onReceiveMethod = ctx.findMethod(clazz, findSuper = true) {
                            name == "onReceive"
                            && parameterCount == 2
                            && parameterTypes[0] == Context::class.java
                            && parameterTypes[1] == Intent::class.java
                        }
                        if (needAction == ACTION_PROJECTED_KEY_EVENT) {
                            projectedKeyEventOnReceiveRef = onReceiveMethod
                        }
                        ctx.hookBefore(onReceiveMethod) { param ->
                            try{
                                val intent = param.args[1] as Intent
                                val eventAction = intent.action
                                val keyEvent = IntentCompat.getParcelableExtra(intent,"android.intent.extra.KEY_EVENT",  KeyEvent::class.java) ?: return@hookBefore
                                val keyCode = keyEvent.keyCode
                                if (keyCode == KeyEvent.KEYCODE_SEARCH) {
                                    if (bypassSyntheticSearchKey.get() == true) {
                                        return@hookBefore
                                    }
                                    val target = VoiceControlPolicy.resolveVoiceAssistTarget(
                                        targetConfig = AADisplayConfig.VoiceAssistTarget.get(config),
                                        legacyShell = AADisplayConfig.VoiceAssistShell.get(config),
                                    )
                                    if (target == VoiceAssistTarget.ANDROID_AUTO) {
                                        log(tagName, "relaying KEYCODE_SEARCH to Android Auto (target=android_auto)")
                                        return@hookBefore
                                    }
                                }
                                if (needAction != eventAction || isDisposeHookReceive[eventAction] != param.thisObject) {
                                    return@hookBefore
                                }
                                param.returnEarly(null)
                                log(tagName, "BroadcastReceiver onReceive $clazzName, action:$eventAction, keyCode:$keyCode, keyEvent:$keyEvent")
                                val longPress = longPressStatusHookReceive.computeIfAbsent(keyCode) { AtomicBoolean(false) }
                                if (keyEvent.action != KeyEvent.ACTION_DOWN) {
                                    if (longPress.get()) {
                                        longPress.set(false)
                                        return@hookBefore
                                    }
                                    log(tagName, "send click $keyCode")
                                    (param.args[0] as Context).sendBroadcast(Intent().apply {
                                        action = AABroadcastConst.ACTION_STEERING_WHEEL_CONTROL
                                        putExtra(AABroadcastConst.EXTRA_ACTION, keyCode)
                                    })
                                } else if (keyEvent.isLongPress) {
                                    longPress.set(true)
                                    log(tagName, "send long click $keyCode")
                                    (param.args[0] as Context).sendBroadcast(Intent().apply {
                                        action = AABroadcastConst.ACTION_STEERING_WHEEL_CONTROL
                                        putExtra(AABroadcastConst.EXTRA_ACTION, keyCode)
                                        putExtra(AABroadcastConst.EXTRA_TYPE, 1)
                                    })
                                } else {
                                    if (longPress.get()) {
                                        return@hookBefore
                                    }
                                    keyEvent.startTracking();
                                }
                            } catch (e: Throwable){
                                log(tagName, "onReceive [$clazz] throwable", e)
                            }
                        }
                    } catch (e: Throwable) {
                        log(tagName, "btnEvent registerReceiver onReceive $clazzName", e)
                    }
                }.onFailure { e ->
                    log(tagName, "btnEvent registerReceiver", e)
                }
            }
        }
    }

    private fun registerVoiceTriggerReceiver(context: Context) {
        if (!triggerReceiverRegistered.compareAndSet(false, true)) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != AABroadcastConst.ACTION_TRIGGER_AA_VOICE_ASSIST) return
                val source = intent.getStringExtra(AABroadcastConst.EXTRA_SOURCE) ?: "unknown"
                log(tagName, "received ACTION_TRIGGER_AA_VOICE_ASSIST source=$source")
                val iconTriggered = runCatching { AaUiHook.triggerAssistantIconClick() }.getOrDefault(false)
                if (iconTriggered) {
                    log(tagName, "triggered AA assistant via dock icon click")
                    return
                }
                val fallbackOk = dispatchSyntheticProjectedSearchKey(ctx ?: appContextRef?.get())
                log(tagName, "triggered AA assistant via synthetic KEYCODE_SEARCH fallback ok=$fallbackOk")
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(AABroadcastConst.ACTION_TRIGGER_AA_VOICE_ASSIST),
                ContextCompat.RECEIVER_EXPORTED,
            )
            log(tagName, "registered ACTION_TRIGGER_AA_VOICE_ASSIST receiver")
        }.onFailure { e ->
            triggerReceiverRegistered.set(false)
            log(tagName, "failed to register ACTION_TRIGGER_AA_VOICE_ASSIST receiver", e)
        }
    }

    private fun dispatchSyntheticProjectedSearchKey(context: Context?): Boolean {
        val receiver = projectedKeyEventReceiverRef?.get() ?: return false
        val method = projectedKeyEventOnReceiveRef ?: return false
        val targetCtx = context ?: return false
        return mainHandler.post {
            bypassSyntheticSearchKey.set(true)
            try {
                val now = SystemClock.uptimeMillis()
                val downIntent = Intent(ACTION_PROJECTED_KEY_EVENT).apply {
                    putExtra(
                        "android.intent.extra.KEY_EVENT",
                        KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_SEARCH, 0),
                    )
                }
                val upIntent = Intent(ACTION_PROJECTED_KEY_EVENT).apply {
                    putExtra(
                        "android.intent.extra.KEY_EVENT",
                        KeyEvent(now, now + 20L, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SEARCH, 0),
                    )
                }
                method.invoke(receiver, targetCtx, downIntent)
                method.invoke(receiver, targetCtx, upIntent)
            } catch (e: Throwable) {
                log(tagName, "dispatchSyntheticProjectedSearchKey failed", e)
            } finally {
                bypassSyntheticSearchKey.set(false)
            }
        }
    }
}
