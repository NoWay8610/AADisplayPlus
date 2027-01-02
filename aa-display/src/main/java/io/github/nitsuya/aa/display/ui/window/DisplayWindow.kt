package io.github.nitsuya.aa.display.ui.window

import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.PixelFormat
import android.widget.FrameLayout
import android.widget.ImageView
import android.os.Binder
import android.os.CountDownTimer
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.ServiceManager
import android.os.SystemClock
import android.provider.Settings
import android.view.*
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import androidx.core.view.ViewCompat
import androidx.core.view.allViews
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.WindowControllerBinding
import io.github.nitsuya.aa.display.databinding.WindowMirrorBinding
import io.github.nitsuya.aa.display.ui.aa.AaVirtualDisplayAdapter
import io.github.nitsuya.aa.display.util.AABroadcastConst
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.AADisplayLogger
import io.github.nitsuya.aa.display.util.AcquiredResource
import io.github.nitsuya.aa.display.util.BlackoutBacklightPolicy
import io.github.nitsuya.aa.display.util.BlackoutMode
import io.github.nitsuya.aa.display.util.ControllerPanelState
import io.github.nitsuya.aa.display.util.ControllerPosition
import io.github.nitsuya.aa.display.util.ControllerPositionPolicy
import io.github.nitsuya.aa.display.util.PhoneDisplayPriorState
import io.github.nitsuya.aa.display.util.PhoneNavSubDisplayFitMode
import io.github.nitsuya.aa.display.util.PhoneNavSubDisplayPolicy
import io.github.nitsuya.aa.display.util.PowerPressPolicy
import io.github.nitsuya.aa.display.util.VoiceControlPolicy
import io.github.nitsuya.aa.display.util.tryOrNull
import io.github.nitsuya.aa.display.xposed.CoreManagerService
import io.github.nitsuya.aa.display.xposed.TipUtil
import io.github.nitsuya.aa.display.xposed.hook.AndroidHook
import io.github.nitsuya.aa.display.xposed.log
import io.github.nitsuya.aa.display.xposed.util.Instances
import io.github.nitsuya.aa.display.xposed.util.RomUtil
import io.github.nitsuya.template.bases.runIO
import io.github.nitsuya.template.bases.runMain
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt


class DisplayWindow(
      private val mContext: Context
    , private val displayAdapter: AaVirtualDisplayAdapter
    , private var mDisplayWidth: Int
    , private var mDisplayHeight: Int
    , private var mDensityDpi: Int
): View.OnTouchListener {
    companion object {
        private const val TAG = "AADisplay_DisplayWindow"
        private const val DOUBLE_TAP_COOLDOWN_MS = 1_000L
        private const val SETTINGS_KEY_CONTROLLER_POS = "aadisplayplus_controller_pos"
        @Volatile
        private var sSavedControllerPos: ControllerPosition? = null
        @Volatile
        private var sControllerPosLoaded: Boolean = false
        const val AA_DISCONNECT_DELAY_EXIT_TYPE = 1
        const val AA_DISCONNECT_SUSPEND_TYPE = 2
    }

    private var mControllerBinding: WindowControllerBinding? = null
    private lateinit var mControllerLayoutParams: WindowManager.LayoutParams

    private var mMirrorBinding: WindowMirrorBinding? = null
    private lateinit var mMirrorLayoutParams: WindowManager.LayoutParams

    private var mControllerStatus = false
    private var mMirrorStatus = false

    private var mAaDisconnectType = AA_DISCONNECT_DELAY_EXIT_TYPE

    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayPowerLock = Any()
    private val mOverlayWindowManager: WindowManager by lazy {
        resolveDefaultDisplayWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY).second
    }

    private var mDisplayRatio = 1f
    @Volatile
    private var mDisplayPower = true
    @Volatile
    private var mIsDestroyed = false
    @Volatile
    private var lastDoubleTapElapsedMs = 0L

    private val autoBlackoutRunnable = Runnable {
        if (mIsDestroyed) return@Runnable
        val latestConfig = CoreManagerService.reloadConfig()
        if (!AADisplayConfig.AutoBlackoutOnConnect.get(latestConfig)) return@Runnable
        if (!mScreenOffReplaceLockScreen || !mDisplayPower) return@Runnable
        if (mNavSubDisplayView != null) {
            val doubleTapVoiceEnabled = AADisplayConfig.BlackoutDoubleTapVoiceEnabled.get(latestConfig)
            val mode = VoiceControlPolicy.resolveBlackoutMode(
                screenOffReplaceLockScreen = mScreenOffReplaceLockScreen,
                blackOverlayFallback = mBlackOverlayFallback,
                doubleTapVoiceEnabled = doubleTapVoiceEnabled,
            )
            mNavSubDisplayPriorState = if (mode == BlackoutMode.FORCE_BLACK_OVERLAY) {
                PhoneDisplayPriorState.BLACKOUT_OVERLAY
            } else {
                PhoneDisplayPriorState.PHYSICAL_POWER_OFF
            }
            log(TAG, "autoBlackoutRunnable: deferred until nav sub-display closes (prior=$mNavSubDisplayPriorState)")
            return@Runnable
        }
        log(TAG, "autoBlackoutRunnable: triggering blackout")
        toggleDisplayPower(false)
    }

    private fun scheduleAutoBlackoutIfEnabled() {
        cancelAutoBlackout()
        val latestConfig = CoreManagerService.reloadConfig()
        if (!mScreenOffReplaceLockScreen || !AADisplayConfig.AutoBlackoutOnConnect.get(latestConfig)) {
            return
        }
        val delayMs = VoiceControlPolicy.clampAutoBlackoutDelayMs(
            AADisplayConfig.AutoBlackoutDelaySec.get(latestConfig),
        )
        log(TAG, "scheduleAutoBlackoutIfEnabled: delayMs=$delayMs")
        mainHandler.postDelayed(autoBlackoutRunnable, delayMs)
    }

    private fun cancelAutoBlackout() {
        mainHandler.removeCallbacks(autoBlackoutRunnable)
    }

    private var mDestroyJob: Job? = null
    private var mChangeAlphaCountDownTimer = object : CountDownTimer(5000,5000){
        override fun onFinish() {
            mControllerBinding?.apply {
                ViewCompat.animate(root).setDuration(500).alpha(0.5F).start()
            }
        }
        override fun onTick(millisUntilFinished: Long) {}
    }

    private var mScreenOffReplaceLockScreen = AADisplayConfig.ScreenOffReplaceLockScreen.get(CoreManagerService.config)
    private var mBlackOverlayFallback = AADisplayConfig.ScreenOffBlackOverlayFallback.get(CoreManagerService.config)
    private var mShowFloatingController = CoreManagerService.resolveShowFloatingController(CoreManagerService.config)
    @Volatile
    private var mRemainingDestroySec: Int = -1
    private var mPendingDestroySucceed: (() -> Unit)? = null
    private val mDelayDestroyTime = AADisplayConfig.DelayDestroyTime.get(CoreManagerService.config).let { value ->
        if (value < 0) 0 else value
    }

    private val isSupportInteractive = RomUtil.isMiui()
    private var interactiveMonitor = object: BroadcastReceiver(){
        private var monitor: PowerManager.WakeLock? = null
        private val wakeLock = AcquiredResource()
        private val receiver = AcquiredResource()
        private val powerHook = AcquiredResource()
        private val contextHooks = AcquiredResource()
        fun addAction(intentFilter: IntentFilter): IntentFilter {
            return intentFilter.apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
        }
        override fun onReceive(context: Context, intent: Intent) {
            intent.action?.let { action ->
                onReceive(context, action)
            }
        }
        fun onReceive(context: Context, action: String){
            if(!isSupportInteractive) return
            try {
                when(action){
                    Intent.ACTION_SCREEN_ON -> Settings.Secure.putInt(context.contentResolver, "synergy_mode", 0)
                    Intent.ACTION_SCREEN_OFF -> Settings.Secure.putInt(context.contentResolver, "synergy_mode", 1)
                    //miui
                    //Settings.Global.putInt(contentResolver, "ucar_casting_state", 1);
                    //Settings.Secure.putInt(contentResolver, "screen_project_in_screening", 1);
                    //Settings.Secure.putInt(context.contentResolver, "synergy_mode", 1);
                }
            } catch (e : Throwable){}
        }
        fun init(){
            try {
                if(mScreenOffReplaceLockScreen){
                    val hooked = AndroidHook.Power.setActive(true)
                    if (hooked) {
                        powerHook.acquire({ }, { AndroidHook.Power.setActive(false) })
                    } else {
                        log(TAG, "interactiveMonitor.init: power hook not yet installed; will retry on resume")
                    }
                } else {
                    AndroidHook.Power.setActive(false)
                    powerHook.release { AndroidHook.Power.setActive(false) }
                    if(isSupportInteractive){
                        receiver.acquire({ mContext.registerReceiver(this, addAction(IntentFilter())) }, {
                            mContext.unregisterReceiver(this)
                        })
                        onReceive(mContext, if(Instances.powerManager.isInteractive) Intent.ACTION_SCREEN_ON else Intent.ACTION_SCREEN_OFF)
                    } else {
                        wakeLock.acquire({
                            val acquiredMonitor = monitor ?: Instances.powerManagerHidden.newWakeLock(
                                PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                                "${BuildConfig.APPLICATION_ID}:Monitor", displayAdapter.mDisplayId
                            ).apply { setReferenceCounted(false) }.also { monitor = it }
                            if (!acquiredMonitor.isHeld) acquiredMonitor.acquire()
                        }, { monitor?.takeIf { it.isHeld }?.release() })
                    }
                }
                contextHooks.acquire({ AndroidHook.FuckAppUseApplicationContext.hook() }, {
                    AndroidHook.FuckAppUseApplicationContext.unHook()
                })
            } catch (error: Throwable) {
                release()
                throw error
            }
        }
        fun release(){
            fun report(name: String, error: Throwable?) {
                if (error != null) log(TAG, "auxiliary $name cleanup failed", error)
            }
            powerHook.release { AndroidHook.Power.setActive(false) }
            report("power hook", runCatching { AndroidHook.Power.setActive(false) }.exceptionOrNull())
            report("receiver", receiver.release {
                mContext.unregisterReceiver(this)
                onReceive(mContext, Intent.ACTION_SCREEN_ON)
            })
            report("wake lock", wakeLock.release { monitor?.takeIf { it.isHeld }?.release() })
            report("context hooks", contextHooks.release { AndroidHook.FuckAppUseApplicationContext.unHook() })
        }
    }



    init {
        runCatching {
            with(ContextThemeWrapper(mContext, R.style.Theme_AADisplay_Window)){
                mControllerBinding = WindowControllerBinding.inflate(LayoutInflater.from(this))
                mMirrorBinding = WindowMirrorBinding.inflate(LayoutInflater.from(this)).apply {
                    llRecentTask.setPadding(0, getStatusBarHeight(), 0, 0)
                }
            }
            doInit()
            interactiveMonitor.init()
            scheduleAutoBlackoutIfEnabled()
            log(TAG, "DisplayWindow init: ScreenOffReplaceLockScreen=$mScreenOffReplaceLockScreen, " +
                "interactive=${Instances.powerManager.isInteractive}, displayId=${displayAdapter.mDisplayId}")
        }.onFailure {
            interactiveMonitor.release()
            close()
            mControllerBinding = null
            mMirrorBinding = null
            log(TAG, "init: new window failed may you forget reboot", it)
            TipUtil.showToast("new window failed\nmay you forget reboot")
        }
    }

    fun doInit() {
        initLayoutParams()
        mControllerBinding?.apply {
            root.allViews.forEach {
                it.setOnTouchListener(this@DisplayWindow)
            }
            if(mScreenOffReplaceLockScreen){
                ibExtinguish.visibility = View.VISIBLE
                ibExtinguish.setOnClickListener {
                    toggleDisplayPower(false)
                }
            }
            if(mDelayDestroyTime > 0){
                ibDisconnectType.visibility = View.VISIBLE
                ibDisconnectType.setOnClickListener {
                    mAaDisconnectType = if(mAaDisconnectType == AA_DISCONNECT_DELAY_EXIT_TYPE) {
                        ibDisconnectType.setImageResource(R.drawable.ic_motion_photos_pause_24)
                        AA_DISCONNECT_SUSPEND_TYPE
                    } else {
                        ibDisconnectType.setImageResource(R.drawable.ic_motion_photos_auto_24)
                        AA_DISCONNECT_DELAY_EXIT_TYPE
                    }
                }
            }
            tvDestroyTime.setOnClickListener {
                mDestroyJob?.cancel()
                mRemainingDestroySec = -1
                tvDestroyTime.visibility = View.GONE
                ibExitDisplay.visibility = View.VISIBLE
            }
            ibMirrorDisplay.setOnClickListener {
                hideController()
                showMirror()
            }
            ibMirrorDisplay.setOnLongClickListener {
                collapseController()
                true
            }
            ibExpand.setOnClickListener {
                expandController()
            }
            // 默认折叠：投屏时手机上只留一个小展开按钮，减少悬浮窗对手机屏的占用；
            // 用户需要时点 ibExpand 展开。与长按 mirror 折叠走同一机制。
            collapseController()
        }
        mMirrorBinding?.apply {
            arrayOf(vHeightUmbrella1, vHeightUmbrella2).forEach {
                it.setOnClickListener {
                    hideMirror()
                    showController()
                }
            }
            ibBack.setOnClickListener {
                displayAdapter.onPressKey(KeyEvent.KEYCODE_BACK)
            }
            ibHome.setOnClickListener {
                displayAdapter.startLauncher()
            }
            ibRecentTask.setOnClickListener { v ->
                val tapCount = v.getTag(R.id.tap_count) as? Int ?: 0
                v.setTag(R.id.tap_count,   tapCount + 1)
                if(tapCount > 0) return@setOnClickListener
                runIO {
                    delay(300)
                    runMain {
                        when(v.getTag(R.id.tap_count) as? Int ?: 0){
                            1 -> toggleRecentTask()
                            2 -> displayAdapter.moveSecondTaskToFront()
                        }
                        v.setTag(R.id.tap_count,  0)
                    }
                }
            }
            tvVirtualDisplayInfo.text = "$mDisplayWidth*$mDisplayHeight,$mDensityDpi"
            rvRecentTaskLeft.apply {
                layoutManager = LinearLayoutManager(context)
                adapter = DisplayRecyclerViewAdapter(this) {
                    hideRecentTask()
                }
            }
            rvRecentTaskRight.apply {
                layoutManager = LinearLayoutManager(context)
                adapter = DisplayRecyclerViewAdapter(this){
                    hideRecentTask()
                }.apply {
                    otherAdapter = (rvRecentTaskLeft.adapter as DisplayRecyclerViewAdapter).also {
                        it.otherAdapter = this@apply
                    }
                }
            }
            arrayOf(rvRecentTaskLeft, rvRecentTaskRight).forEach {
                it.setOnTouchListener { v, event ->
                    when(event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            v.setTag(R.id.drag_last_x, event.x)
                            v.setTag(R.id.drag_last_y, event.y)
                        }
                        MotionEvent.ACTION_UP -> {
                            if (v.id != 0
                                && abs((v.getTag(R.id.drag_last_x) as? Float ?: 0f) - event.x) <= 5
                                && abs((v.getTag(R.id.drag_last_y) as? Float ?: 0f) - event.y) <= 5) {
                                hideRecentTask()
                            }
                        }
                    }
                    return@setOnTouchListener false
                }
            }
        }
        updateDipslaySize()
        mMirrorBinding?.apply {
            svMirror.setOnTouchListener { _, event ->
                val pointerCoords: Array<MotionEvent.PointerCoords?> = arrayOfNulls(event.pointerCount)
                val pointerProperties: Array<MotionEvent.PointerProperties?> = arrayOfNulls(event.pointerCount)
                val oldCoords = MotionEvent.PointerCoords()
                for (i in 0 until event.pointerCount) {
                    val pointerProperty = MotionEvent.PointerProperties()
                    event.getPointerCoords(i, oldCoords)
                    event.getPointerProperties(i, pointerProperty)
                    pointerCoords[i] = MotionEvent.PointerCoords()
                    pointerCoords[i]!!.apply {
                        x = oldCoords.x / mDisplayRatio
                        y = oldCoords.y / mDisplayRatio
                    }
                    pointerProperties[i] = pointerProperty
                }
                val newEvent = MotionEvent.obtain(event.downTime, event.eventTime, event.action, event.pointerCount, pointerProperties, pointerCoords, event.metaState, event.buttonState, event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source, event.flags)
                displayAdapter.onTouch(newEvent)
                newEvent.recycle()
                true
            }
            svMirror.holder.addCallback(object: SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    val mirrorHostDisplayId = svMirror.display?.displayId
                    if (mirrorHostDisplayId == null || mirrorHostDisplayId != Display.DEFAULT_DISPLAY || mirrorHostDisplayId == displayAdapter.mDisplayId) {
                        log(TAG, "skipping addMirror: unsafe host displayId=$mirrorHostDisplayId targetDisplayId=${displayAdapter.mDisplayId}")
                        return
                    }
                    runCatching {
                        displayAdapter.addMirror(svMirror.surfaceControl)
                    }.onFailure {
                        log(TAG, "addMirror failed for displayId=${displayAdapter.mDisplayId}", it)
                    }
                }
                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}
                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    displayAdapter.removeMirror(svMirror.surfaceControl)
                }
            })
        }
        showController()
    }

    private fun loadSavedControllerPosition(): ControllerPosition? {
        if (!sControllerPosLoaded) {
            val raw = runCatching {
                Settings.Secure.getString(mContext.contentResolver, SETTINGS_KEY_CONTROLLER_POS)
            }.getOrNull()
            sSavedControllerPos = ControllerPositionPolicy.parse(raw)
            sControllerPosLoaded = true
        }
        return sSavedControllerPos
    }

    private fun saveControllerPosition(pos: ControllerPosition) {
        if (sSavedControllerPos == pos) return
        sSavedControllerPos = pos
        sControllerPosLoaded = true
        runIO {
            runCatching {
                Settings.Secure.putString(
                    mContext.contentResolver,
                    SETTINGS_KEY_CONTROLLER_POS,
                    ControllerPositionPolicy.serialize(pos),
                )
            }.onFailure { log(TAG, "failed to persist controller position", it) }
        }
    }

    private fun initLayoutParams() {
        val savedPos = loadSavedControllerPosition()
        val dm = mContext.resources.displayMetrics
        val (initX, initY) = ControllerPositionPolicy.resolveLayoutXY(
            pos = savedPos,
            viewWidth = 0,
            viewHeight = 0,
            displayWidth = dm.widthPixels,
            displayHeight = dm.heightPixels,
        )
        mControllerLayoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
             WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or (if(mScreenOffReplaceLockScreen) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            x = initX
            y = initY
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        mMirrorLayoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
             WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                or (if(mScreenOffReplaceLockScreen) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0)
                or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
                or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            ,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.START or Gravity.TOP
            screenOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    private fun updateDipslaySize(){
        mControllerBinding?.apply {
            ibMirrorDisplay.visibility = View.VISIBLE
        }
        mDisplayRatio = mOverlayWindowManager.currentWindowMetrics.bounds.let {
            (it.width().toFloat() / mDisplayWidth).coerceAtMost(it.height().toFloat() / mDisplayHeight)
        }
        mMirrorBinding?.apply {
            svMirror.holder.setFixedSize(mDisplayWidth, mDisplayHeight)
            svMirror.updateLayoutParams{
                width = (mDisplayWidth * mDisplayRatio).toInt()
                height = (mDisplayHeight * mDisplayRatio).toInt()
            }
        }
    }

    private fun refreshScreenOffConfig() {
        val latestConfig = CoreManagerService.reloadConfig()
        mScreenOffReplaceLockScreen = AADisplayConfig.ScreenOffReplaceLockScreen.get(latestConfig)
        mBlackOverlayFallback = AADisplayConfig.ScreenOffBlackOverlayFallback.get(latestConfig)
        mShowFloatingController = CoreManagerService.resolveShowFloatingController(latestConfig)
    }

    suspend fun onResume(width: Int, height: Int){
        mDisplayWidth = width
        mDisplayHeight = height
        mIsDestroyed = false
        mRemainingDestroySec = -1
        mPendingDestroySucceed = null
        refreshScreenOffConfig()
        if (!mShowFloatingController) {
            hideController()
        }
        interactiveMonitor.init()
        mDestroyJob?.cancelAndJoin()
        updateDipslaySize()
        mAaDisconnectType = AA_DISCONNECT_DELAY_EXIT_TYPE
        mControllerBinding?.apply {
            tvDestroyTime.visibility = View.GONE
            ibExitDisplay.visibility = View.GONE
            ibDisconnectType.visibility = View.VISIBLE
        }
        showController()
        scheduleAutoBlackoutIfEnabled()
    }

    suspend fun onDestroyPromptly() {
        mIsDestroyed = true
        cancelAutoBlackout()
        interactiveMonitor.release()
        toggleDisplayPower(true)
        mDestroyJob?.cancelAndJoin()
        close()
    }
    suspend fun onDestroy(onDestroySucceed: () -> Unit) {
        mIsDestroyed = true
        cancelAutoBlackout()
        interactiveMonitor.release()
        toggleDisplayPower(true)
        mDestroyJob?.cancelAndJoin()

        if(mDelayDestroyTime == 0 || mControllerBinding == null){
            close()
            onDestroySucceed()
            return
        }
        mPendingDestroySucceed = onDestroySucceed
        mControllerBinding?.apply {
            ibDisconnectType.visibility = View.GONE
            ibExitDisplay.setOnClickListener {
                val callback = mPendingDestroySucceed
                mPendingDestroySucceed = null
                mRemainingDestroySec = -1
                close()
                callback?.invoke()
            }
            if(mAaDisconnectType == AA_DISCONNECT_SUSPEND_TYPE){
                mRemainingDestroySec = -1
                tvDestroyTime.visibility = View.GONE
                ibExitDisplay.visibility = View.VISIBLE
            } else {
                mDestroyJob = flow {
                    for (i in mDelayDestroyTime downTo 0) {
                        emit(i)
                        delay(1000)
                    }
                }.onStart {
                    mRemainingDestroySec = mDelayDestroyTime
                    ibExitDisplay.visibility = View.GONE
                    tvDestroyTime.visibility = View.VISIBLE
                }.onEach {
                    mRemainingDestroySec = it
                    if(mControllerStatus){
                        tvDestroyTime.text = "${it}S"
                    }
                }.onCompletion {
                    if(it == null){
                        val callback = mPendingDestroySucceed
                        mPendingDestroySucceed = null
                        mRemainingDestroySec = -1
                        close()
                        callback?.invoke()
                    }
                }.launchIn(CoroutineScope(Dispatchers.Main))
            }
        }
    }

    // --- Display Token Resolution (Android 12-17 compatible) ---

    private fun resolvePhysicalDisplayTokenFromClass(
        targetClass: Class<*>,
        sourceLabel: String,
    ): android.os.IBinder? {
        return runCatching {
            val getPhysicalDisplayIds = targetClass.declaredMethods.firstOrNull {
                it.name == "getPhysicalDisplayIds" &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 0 &&
                    it.returnType == LongArray::class.java
            }?.also { it.isAccessible = true }
            val getPhysicalDisplayToken = targetClass.declaredMethods.firstOrNull {
                it.name == "getPhysicalDisplayToken" &&
                    Modifier.isStatic(it.modifiers) &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == java.lang.Long.TYPE &&
                    android.os.IBinder::class.java.isAssignableFrom(it.returnType)
            }?.also { it.isAccessible = true }

            if (getPhysicalDisplayIds == null || getPhysicalDisplayToken == null) {
                log(TAG, "$sourceLabel: physical display token methods not found")
                return null
            }

            val ids = getPhysicalDisplayIds.invoke(null) as? LongArray ?: return null
            if (ids.isEmpty()) {
                log(TAG, "$sourceLabel: physicalDisplayIds is empty")
                return null
            }
            val defaultPhysicalId = resolveDefaultPhysicalDisplayId()
            val orderedIds = PowerPressPolicy.orderPhysicalDisplayIds(ids, defaultPhysicalId)
            log(TAG, "$sourceLabel: physicalDisplayIds=${ids.joinToString()}, default=$defaultPhysicalId")

            for (id in orderedIds) {
                val token = getPhysicalDisplayToken.invoke(null, id) as? android.os.IBinder
                if (token != null) {
                    log(TAG, "$sourceLabel: token resolved for physicalId=$id")
                    return token
                }
            }
            null
        }.onFailure {
            log(TAG, "$sourceLabel token resolution failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull()
    }

    private fun resolveDisplayTokenViaDisplayControl(): android.os.IBinder? {
        val displayControlClass = AndroidHook.loadSystemClass("com.android.server.display.DisplayControl")
        if (displayControlClass == null) {
            log(TAG, "DisplayControl class not found in system_server classloader")
            return null
        }
        return resolvePhysicalDisplayTokenFromClass(displayControlClass, "DisplayControl")
    }

    private fun resolveDisplayTokenViaSurfaceControlPhysical(): android.os.IBinder? {
        return resolvePhysicalDisplayTokenFromClass(SurfaceControl::class.java, "SurfaceControl")
    }

    private fun resolveLegacySurfaceControlToken(): android.os.IBinder? {
        return runCatching {
            val sc = SurfaceControl::class.java
            sc.methods.firstOrNull {
                it.name == "getInternalDisplayToken" &&
                    it.parameterCount == 0 &&
                    android.os.IBinder::class.java.isAssignableFrom(it.returnType)
            }?.invoke(null) as? android.os.IBinder
        }.onFailure {
            log(TAG, "resolveLegacySurfaceControlToken failed: ${it.message}")
        }.getOrNull()
    }

    private fun resolveDisplayTokenViaISurfaceComposer(): android.os.IBinder? {
        return runCatching {
            val sfBinder = android.os.ServiceManager.getService("SurfaceFlinger")
                ?: return null

            val stubClass = Class.forName("android.gui.ISurfaceComposer\$Stub")
            val asInterface = stubClass.getDeclaredMethod("asInterface", android.os.IBinder::class.java)
            val composer = asInterface.invoke(null, sfBinder)

            if (AADisplayLogger.enabled) {
                val methods = composer.javaClass.methods.joinToString("\n") { m ->
                    "  ${m.name}(${m.parameterTypes.joinToString { it.simpleName }}) -> ${m.returnType.simpleName}"
                }
                log(TAG, "ISurfaceComposer methods:\n$methods")
                AADisplayLogger.log(TAG, "ISurfaceComposer methods:\n$methods")
            }

            val getPhysicalDisplayIds = composer.javaClass.methods.firstOrNull {
                it.name == "getPhysicalDisplayIds" &&
                    it.parameterCount == 0 &&
                    it.returnType == LongArray::class.java
            }
            log(TAG, "ISurfaceComposer.getPhysicalDisplayIds=${getPhysicalDisplayIds != null}")

            val getPhysicalDisplayToken = composer.javaClass.methods.firstOrNull {
                it.name == "getPhysicalDisplayToken" &&
                    it.parameterCount == 1 &&
                    it.parameterTypes[0] == java.lang.Long.TYPE &&
                    android.os.IBinder::class.java.isAssignableFrom(it.returnType)
            }
            log(TAG, "ISurfaceComposer.getPhysicalDisplayToken=${getPhysicalDisplayToken != null}")

            if (getPhysicalDisplayIds == null || getPhysicalDisplayToken == null) {
                log(TAG, "ISurfaceComposer: required methods not found")
                return null
            }

            val ids = getPhysicalDisplayIds.invoke(composer) as LongArray
            log(TAG, "ISurfaceComposer physicalDisplayIds=${ids.joinToString()}")
            AADisplayLogger.log(TAG, "physicalDisplayIds=${ids.joinToString()}")

            val defaultPhysicalId = resolveDefaultPhysicalDisplayId()
            log(TAG, "defaultPhysicalId=$defaultPhysicalId")

            val orderedIds = PowerPressPolicy.orderPhysicalDisplayIds(ids, defaultPhysicalId)

            for (id in orderedIds) {
                val token = getPhysicalDisplayToken.invoke(composer, id) as? android.os.IBinder
                log(TAG, "ISurfaceComposer token for physicalId=$id = $token")
                AADisplayLogger.log(TAG, "token for physicalId=$id = $token")
                if (token != null) return token
            }
            null
        }.onFailure {
            log(TAG, "resolveDisplayTokenViaISurfaceComposer failed: ${it.javaClass.simpleName}: ${it.message}")
            AADisplayLogger.log(TAG, "ISurfaceComposer failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrNull()
    }

    private fun resolveDefaultPhysicalDisplayId(): Long? {
        return runCatching {
            val dmgClass = Class.forName("android.hardware.display.DisplayManagerGlobal")
            val getInstance = dmgClass.getDeclaredMethod("getInstance")
            val dmg = getInstance.invoke(null)

            val getDisplayInfo = dmgClass.getDeclaredMethod("getDisplayInfo", Int::class.javaPrimitiveType)
            val info = getDisplayInfo.invoke(dmg, Display.DEFAULT_DISPLAY)

            val uniqueIdField = info.javaClass.getDeclaredField("uniqueId").apply { isAccessible = true }
            val uniqueId = uniqueIdField.get(info) as? String
            log(TAG, "default display uniqueId=$uniqueId")

            uniqueId
                ?.substringAfter("local:", missingDelimiterValue = "")
                ?.takeIf { it.isNotBlank() }
                ?.toULongOrNull()
                ?.toLong()
        }.onFailure {
            log(TAG, "resolveDefaultPhysicalDisplayId failed: ${it.message}")
        }.getOrNull()
    }

    private fun resolveInternalDisplayToken(): android.os.IBinder? {
        return resolveDisplayTokenViaDisplayControl()
            ?: resolveDisplayTokenViaSurfaceControlPhysical()
            ?: resolveLegacySurfaceControlToken()
            ?: resolveDisplayTokenViaISurfaceComposer()
    }

    @Volatile
    private var mCachedDisplayToken: android.os.IBinder? = null

    private fun getDisplayToken(): android.os.IBinder? {
        mCachedDisplayToken?.let { return it }
        val token = resolveInternalDisplayToken()
        if (token != null) {
            mCachedDisplayToken = token
            log(TAG, "getDisplayToken resolved: $token")
        } else {
            log(TAG, "getDisplayToken: all methods failed")
        }
        return token
    }

    // --- Phone Nav Sub-Display Overlay ---

    @Volatile
    private var mNavSubDisplayView: FrameLayout? = null
    private var mNavSubDisplayImageView: ImageView? = null
    private var mNavSubDisplayWindowManager: WindowManager? = null
    private var mNavSubDisplayBitmap: Bitmap? = null
    private var mNavSubDisplayFitMode: PhoneNavSubDisplayFitMode = PhoneNavSubDisplayFitMode.FIT_VERTICAL
    private var mNavSubDisplayPriorState: PhoneDisplayPriorState? = null

    fun updatePhoneNavSubDisplay(imageBytes: ByteArray?, fitModeRaw: String?) {
        if (mIsDestroyed || imageBytes == null || imageBytes.isEmpty()) return
        val decodeOpts = BitmapFactory.Options().apply { inScaled = false }
        val displayBmp = runCatching {
            BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size, decodeOpts)
        }.getOrNull() ?: return
        val fitMode = PhoneNavSubDisplayFitMode.fromConfig(fitModeRaw)
        val posted = mainHandler.post {
            if (mIsDestroyed) {
                if (!displayBmp.isRecycled) displayBmp.recycle()
                return@post
            }
            mNavSubDisplayFitMode = fitMode
            if (mNavSubDisplayView == null && !ensureNavSubDisplayOverlayAdded()) {
                if (!displayBmp.isRecycled) displayBmp.recycle()
                return@post
            }
            val prevBmp = mNavSubDisplayBitmap
            mNavSubDisplayBitmap = displayBmp
            mNavSubDisplayImageView?.let { iv ->
                displayBmp.density = iv.resources.displayMetrics.densityDpi
                iv.setImageBitmap(displayBmp)
                applyNavSubDisplayMatrix()
                iv.invalidate()
            }
            if (prevBmp != null && prevBmp !== displayBmp && !prevBmp.isRecycled) {
                prevBmp.recycle()
            }
        }
        if (!posted && !displayBmp.isRecycled) {
            displayBmp.recycle()
        }
    }

    private fun ensureNavSubDisplayOverlayAdded(): Boolean {
        if (mNavSubDisplayView != null) {
            restoreNormalBacklight()
            return true
        }
        // Save and exit prior blackout/power-off state so guidance is visible.
        when {
            mBlackoutView != null -> {
                mNavSubDisplayPriorState = PhoneDisplayPriorState.BLACKOUT_OVERLAY
                hideBlackoutOverlay()
            }
            !mDisplayPower -> {
                mNavSubDisplayPriorState = PhoneDisplayPriorState.PHYSICAL_POWER_OFF
                synchronized(displayPowerLock) {
                    val token = getDisplayToken()
                    if (token != null) {
                        runCatching {
                            setSurfaceControlPowerMode(token, SurfaceControlHidden.POWER_MODE_NORMAL)
                        }.onFailure {
                            log(TAG, "ensureNavSubDisplayOverlayAdded: POWER_MODE_NORMAL failed", it)
                        }
                    }
                    mDisplayPower = true
                }
            }
            else -> {
                mNavSubDisplayPriorState = PhoneDisplayPriorState.NORMAL_ON
            }
        }
        restoreNormalBacklight()

        val buildParams: (Int) -> WindowManager.LayoutParams = { windowType ->
            WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.OPAQUE,
            ).apply {
                gravity = Gravity.START or Gravity.TOP
                screenOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
        }

        val tryAddWithType: (Int, String) -> Boolean = { windowType, label ->
            runCatching {
                val (targetContext, targetWm) = resolveDefaultDisplayWindowContext(windowType)
                val gestureDetector = GestureDetector(
                    targetContext,
                    object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDown(e: MotionEvent): Boolean = true
                        override fun onDoubleTap(e: MotionEvent): Boolean {
                            onBlackoutDoubleTap()
                            return true
                        }
                    },
                )
                val imageView = ImageView(targetContext).apply {
                    scaleType = ImageView.ScaleType.MATRIX
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT,
                    )
                    addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                        if ((right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)) {
                            applyNavSubDisplayMatrix()
                        }
                    }
                }
                val container = FrameLayout(targetContext).apply {
                    setBackgroundColor(Color.BLACK)
                    isClickable = true
                    isFocusable = false
                    addView(imageView)
                    setOnTouchListener { v, event ->
                        val handled = gestureDetector.onTouchEvent(event)
                        if (handled) {
                            runCatching { v.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
                        }
                        true
                    }
                }
                targetWm.addView(container, buildParams(windowType))
                mNavSubDisplayView = container
                mNavSubDisplayImageView = imageView
                mNavSubDisplayWindowManager = targetWm
                log(TAG, "showNavSubDisplayOverlay: active via $label")
                true
            }.onFailure {
                log(TAG, "showNavSubDisplayOverlay failed via $label", it)
            }.getOrDefault(false)
        }

        @Suppress("DEPRECATION")
        val primaryType = WindowManager.LayoutParams.TYPE_SYSTEM_ERROR
        val added = tryAddWithType(primaryType, "TYPE_SYSTEM_ERROR") ||
            tryAddWithType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, "TYPE_APPLICATION_OVERLAY")
        if (!added) {
            val prior = mNavSubDisplayPriorState
            mNavSubDisplayPriorState = null
            if (!mIsDestroyed) {
                restorePriorStateAfterNavSubDisplay(prior)
            }
        }
        return added
    }

    private fun applyNavSubDisplayMatrix() {
        val iv = mNavSubDisplayImageView ?: return
        val bmp = mNavSubDisplayBitmap ?: return
        if (bmp.isRecycled || iv.width <= 0 || iv.height <= 0) return
        val transform = PhoneNavSubDisplayPolicy.computeImageFitTransform(
            bitmapWidth = bmp.width,
            bitmapHeight = bmp.height,
            viewWidth = iv.width,
            viewHeight = iv.height,
            fitMode = mNavSubDisplayFitMode,
        )
        iv.imageMatrix = Matrix().apply {
            setScale(transform.scale, transform.scale)
            postTranslate(transform.dx, transform.dy)
        }
    }

    private fun removeNavSubDisplayOverlayView() {
        val view = mNavSubDisplayView
        val wm = mNavSubDisplayWindowManager ?: Instances.windowManager
        if (view != null) {
            runCatching { wm.removeView(view) }.onFailure {
                log(TAG, "removeNavSubDisplayOverlayView failed", it)
            }
        }
        mNavSubDisplayImageView?.setImageDrawable(null)
        mNavSubDisplayBitmap?.takeIf { !it.isRecycled }?.recycle()
        mNavSubDisplayBitmap = null
        mNavSubDisplayImageView = null
        mNavSubDisplayWindowManager = null
        mNavSubDisplayView = null
    }

    private fun restorePriorStateAfterNavSubDisplay(prior: PhoneDisplayPriorState?) {
        when (prior) {
            PhoneDisplayPriorState.BLACKOUT_OVERLAY -> showBlackoutOverlay()
            PhoneDisplayPriorState.PHYSICAL_POWER_OFF -> toggleDisplayPower(false)
            PhoneDisplayPriorState.NORMAL_ON, null -> Unit
        }
    }

    fun clearPhoneNavSubDisplay() {
        mainHandler.post {
            val hadOverlay = mNavSubDisplayView != null
            removeNavSubDisplayOverlayView()
            val prior = mNavSubDisplayPriorState
            mNavSubDisplayPriorState = null
            if (hadOverlay && !mIsDestroyed) {
                log(TAG, "clearPhoneNavSubDisplay: restoring prior=$prior")
                restorePriorStateAfterNavSubDisplay(prior)
            }
        }
    }

    // --- Black Overlay Fallback ---

    @Volatile
    private var mBlackoutView: View? = null
    private var mBlackoutWindowManager: WindowManager? = null
    @Volatile
    private var mTemporaryBacklightApplied: Boolean = false
    private val setTemporaryBrightnessMethod: Pair<Method, Boolean>? by lazy {
        val dmClass = Instances.displayManager.javaClass
        val withDisplayId = runCatching {
            dmClass.getMethod("setTemporaryBrightness", Int::class.javaPrimitiveType, Float::class.javaPrimitiveType)
        }.getOrNull()
        if (withDisplayId != null) {
            log(TAG, "DisplayManager.setTemporaryBrightness(int, float) resolved")
            withDisplayId to true
        } else {
            val singleArg = runCatching {
                dmClass.getMethod("setTemporaryBrightness", Float::class.javaPrimitiveType)
            }.getOrNull()
            if (singleArg != null) {
                log(TAG, "DisplayManager.setTemporaryBrightness(float) resolved")
                singleArg to false
            } else {
                log(TAG, "DisplayManager.setTemporaryBrightness not found")
                null
            }
        }
    }

    private fun setTemporaryDisplayBrightness(brightness: Float): Boolean {
        val resolved = setTemporaryBrightnessMethod ?: return false
        val (method, takesDisplayId) = resolved
        val ident = Binder.clearCallingIdentity()
        return try {
            runCatching {
                if (takesDisplayId) {
                    method.invoke(Instances.displayManager, Display.DEFAULT_DISPLAY, brightness)
                } else {
                    method.invoke(Instances.displayManager, brightness)
                }
                true
            }.onFailure {
                log(TAG, "setTemporaryDisplayBrightness($brightness) failed", it)
            }.getOrDefault(false)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun syncBacklightOverride() {
        val target = BlackoutBacklightPolicy.resolveBacklightTarget(
            blackoutOverlayVisible = mBlackoutView != null,
            imeActive = mImeBackdropView != null || mImePriorState != null || mImeHidNavSubDisplay,
            navSubDisplayVisible = mNavSubDisplayView != null && mNavSubDisplayView?.visibility == View.VISIBLE,
        )
        val update = BlackoutBacklightPolicy.resolveTemporaryBrightnessUpdate(
            currentlyApplied = mTemporaryBacklightApplied,
            target = target,
        ) ?: return
        val success = setTemporaryDisplayBrightness(update)
        if (update.isNaN()) {
            mTemporaryBacklightApplied = false
            log(TAG, "syncBacklightOverride: restored normal backlight (success=$success)")
        } else if (success) {
            mTemporaryBacklightApplied = true
            log(TAG, "syncBacklightOverride: applied min backlight=$update")
        }
    }

    private fun restoreNormalBacklight() {
        if (!mTemporaryBacklightApplied) return
        val success = setTemporaryDisplayBrightness(BlackoutBacklightPolicy.RESTORE_BACKLIGHT_BRIGHTNESS)
        mTemporaryBacklightApplied = false
        log(TAG, "restoreNormalBacklight: restored normal backlight (success=$success)")
    }

    @Volatile
    private var mImeBackdropView: View? = null
    private var mImeBackdropWindowManager: WindowManager? = null
    private var mImeBackdropParams: WindowManager.LayoutParams? = null
    private var mLastImeBackdropHeight: Int = 0
    private var mImePriorState: PhoneDisplayPriorState? = null
    private var mImeHidNavSubDisplay: Boolean = false

    private fun resolveImeBackdropHeightPx(targetContext: Context, imeTopPx: Int): Int {
        val displayH = targetContext.resources.displayMetrics.heightPixels.coerceAtLeast(400)
        return if (imeTopPx in 100 until displayH) {
            imeTopPx
        } else {
            (displayH * 0.45f).toInt()
        }
    }

    private fun showImeBackdropOverlay(imeTopPx: Int): Boolean {
        if (mImeBackdropView != null) {
            updateImeBackdropHeight(imeTopPx)
            return true
        }
        val windowType = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        return runCatching {
            val (targetContext, targetWm) = resolveDefaultDisplayWindowContext(windowType)
            val heightPx = resolveImeBackdropHeightPx(targetContext, imeTopPx)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                heightPx,
                windowType,
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                PixelFormat.OPAQUE,
            ).apply {
                gravity = Gravity.START or Gravity.TOP
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            }
            val view = View(targetContext).apply {
                setBackgroundColor(Color.BLACK)
                isClickable = true
                isFocusable = false
            }
            targetWm.addView(view, params)
            mImeBackdropView = view
            mImeBackdropWindowManager = targetWm
            mImeBackdropParams = params
            mLastImeBackdropHeight = heightPx
            log(TAG, "showImeBackdropOverlay: active height=$heightPx (imeTopPx=$imeTopPx)")
            true
        }.onFailure {
            log(TAG, "showImeBackdropOverlay failed", it)
        }.getOrDefault(false)
    }

    private fun updateImeBackdropHeight(imeTopPx: Int) {
        val view = mImeBackdropView ?: return
        val params = mImeBackdropParams ?: return
        if (imeTopPx <= 0) return
        val targetWm = mImeBackdropWindowManager ?: Instances.windowManager
        val newH = resolveImeBackdropHeightPx(view.context, imeTopPx)
        if (newH != mLastImeBackdropHeight) {
            params.height = newH
            runCatching {
                targetWm.updateViewLayout(view, params)
                mLastImeBackdropHeight = newH
                log(TAG, "updateImeBackdropHeight: height=$newH")
            }.onFailure {
                log(TAG, "updateImeBackdropHeight failed", it)
            }
        }
    }

    private fun removeImeBackdropOverlay() {
        val view = mImeBackdropView ?: return
        val targetWm = mImeBackdropWindowManager ?: Instances.windowManager
        runCatching {
            targetWm.removeView(view)
        }.onFailure {
            log(TAG, "removeImeBackdropOverlay failed", it)
        }
        mImeBackdropWindowManager = null
        mImeBackdropView = null
        mImeBackdropParams = null
        mLastImeBackdropHeight = 0
    }

    private fun dismissRecentsOnDefaultDisplayIfNeeded() {
        runIO {
            val ident = Binder.clearCallingIdentity()
            try {
                runCatching {
                    val tasks = Instances.iActivityTaskManager.getAllRootTaskInfosOnDisplay(Display.DEFAULT_DISPLAY)
                    if (tasks.isEmpty()) return@runCatching
                    val topTask = tasks.firstOrNull { task ->
                        runCatching { task.javaClass.getField("visible").getBoolean(task) }.getOrDefault(false)
                    } ?: tasks.firstOrNull() ?: return@runCatching
                    val topActivityType = runCatching {
                        topTask.javaClass.getField("topActivityType").getInt(topTask)
                    }.getOrDefault(0)
                    val topClassName = topTask.topActivity?.className
                    if (!BlackoutBacklightPolicy.isRecentsBlockingPhoneIme(topActivityType, topClassName)) {
                        return@runCatching
                    }
                    val homeIntent = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val options = ActivityOptions.makeBasic().apply {
                        launchDisplayId = Display.DEFAULT_DISPLAY
                    }.toBundle()
                    val started = runCatching {
                        val ctx = CoreManagerService.systemContext
                        ctx.startActivity(homeIntent, options)
                        true
                    }.getOrElse {
                        runCatching {
                            mContext.startActivity(homeIntent, options)
                            true
                        }.getOrDefault(false)
                    }
                    if (started) {
                        log(TAG, "dismissRecentsOnDefaultDisplayIfNeeded: dismissed recents ($topClassName, type=$topActivityType) on Display 0")
                    } else {
                        log(TAG, "dismissRecentsOnDefaultDisplayIfNeeded: failed to launch home to dismiss recents ($topClassName)")
                    }
                }.onFailure {
                    log(TAG, "dismissRecentsOnDefaultDisplayIfNeeded failed", it)
                }
            } finally {
                Binder.restoreCallingIdentity(ident)
            }
        }
    }

    fun setPhoneImeActive(active: Boolean, imeTopPx: Int = 0) {
        mainHandler.post {
            if (active) {
                if (mIsDestroyed) return@post
                dismissRecentsOnDefaultDisplayIfNeeded()
                if (mImeBackdropView != null) {
                    updateImeBackdropHeight(imeTopPx)
                    return@post
                }
                if (mImeHidNavSubDisplay || mImePriorState != null) return@post
                when {
                    mNavSubDisplayView != null -> {
                        val backdropShown = showImeBackdropOverlay(imeTopPx)
                        mImeHidNavSubDisplay = true
                        mImePriorState = null
                        mNavSubDisplayView?.visibility = View.GONE
                        restoreNormalBacklight()
                        log(TAG, "setPhoneImeActive(true): hid nav sub-display backdrop=$backdropShown imeTopPx=$imeTopPx")
                    }
                    mBlackoutView != null -> {
                        val backdropShown = showImeBackdropOverlay(imeTopPx)
                        mImePriorState = PhoneDisplayPriorState.BLACKOUT_OVERLAY
                        mImeHidNavSubDisplay = false
                        hideBlackoutOverlay()
                        restoreNormalBacklight()
                        log(TAG, "setPhoneImeActive(true): released blackout overlay backdrop=$backdropShown imeTopPx=$imeTopPx")
                    }
                    !mDisplayPower -> {
                        val backdropShown = showImeBackdropOverlay(imeTopPx)
                        mImePriorState = PhoneDisplayPriorState.PHYSICAL_POWER_OFF
                        mImeHidNavSubDisplay = false
                        synchronized(displayPowerLock) {
                            val token = getDisplayToken()
                            if (token != null) {
                                runCatching {
                                    setSurfaceControlPowerMode(token, SurfaceControlHidden.POWER_MODE_NORMAL)
                                }.onFailure {
                                    log(TAG, "setPhoneImeActive(true): POWER_MODE_NORMAL failed", it)
                                }
                            }
                            mDisplayPower = true
                        }
                        restoreNormalBacklight()
                        log(TAG, "setPhoneImeActive(true): woke physical display backdrop=$backdropShown imeTopPx=$imeTopPx")
                    }
                }
            } else {
                if (mImeBackdropView == null && !mImeHidNavSubDisplay && mImePriorState == null) return@post
                val prior = mImePriorState
                val restoreSubDisplay = mImeHidNavSubDisplay
                mImePriorState = null
                mImeHidNavSubDisplay = false
                if (!mIsDestroyed) {
                    when {
                        restoreSubDisplay -> {
                            mNavSubDisplayView?.visibility = View.VISIBLE
                            removeImeBackdropOverlay()
                            log(TAG, "setPhoneImeActive(false): restored nav sub-display")
                        }
                        prior == PhoneDisplayPriorState.BLACKOUT_OVERLAY -> {
                            showBlackoutOverlay()
                            removeImeBackdropOverlay()
                            syncBacklightOverride()
                            log(TAG, "setPhoneImeActive(false): restored blackout overlay")
                        }
                        prior == PhoneDisplayPriorState.PHYSICAL_POWER_OFF -> {
                            removeImeBackdropOverlay()
                            toggleDisplayPower(false)
                            log(TAG, "setPhoneImeActive(false): restored physical power off")
                        }
                        else -> {
                            removeImeBackdropOverlay()
                        }
                    }
                } else {
                    removeImeBackdropOverlay()
                }
            }
        }
    }

    private fun resolveDefaultDisplayWindowContext(windowType: Int): Pair<Context, WindowManager> {
        val defaultDisplay = runCatching {
            Instances.displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        }.getOrNull()
        if (defaultDisplay != null) {
            val displayContext = mContext.createDisplayContext(defaultDisplay)
            val windowContext = runCatching {
                displayContext.createWindowContext(defaultDisplay, windowType, null)
            }.getOrNull()
            val windowContextWm = windowContext?.getSystemService(WindowManager::class.java)
            if (windowContext != null && windowContextWm != null) {
                return windowContext to windowContextWm
            }
            val displayWm = displayContext.getSystemService(WindowManager::class.java)
            if (displayWm != null) {
                return displayContext to displayWm
            }
        }
        return mContext to Instances.windowManager
    }

    private fun runOnMainSync(timeoutMs: Long = 1000L, action: () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action()
            return true
        }
        val cancelled = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        val posted = mainHandler.post {
            try {
                if (cancelled.get()) return@post
                action()
            } finally {
                latch.countDown()
            }
        }
        if (!posted) return false
        val completed = runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!completed) {
            cancelled.set(true)
        }
        return completed
    }

    private fun showBlackoutOverlay(): Boolean {
        var added = false
        val completed = runOnMainSync {
            if (mBlackoutView != null) {
                added = true
                return@runOnMainSync
            }
            val buildParams: (Int) -> WindowManager.LayoutParams = { windowType ->
                WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    windowType,
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.OPAQUE
                ).apply {
                    gravity = Gravity.START or Gravity.TOP
                    layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
                    buttonBrightness = 0f
                }
            }
            val tryAddWithType: (Int, String) -> Boolean = { windowType, label ->
                runCatching {
                    val (targetContext, targetWm) = resolveDefaultDisplayWindowContext(windowType)
                    val gestureDetector = GestureDetector(
                        targetContext,
                        object : GestureDetector.SimpleOnGestureListener() {
                            override fun onDown(e: MotionEvent): Boolean = true
                            override fun onDoubleTap(e: MotionEvent): Boolean {
                                onBlackoutDoubleTap()
                                return true
                            }
                        },
                    )
                    val view = View(targetContext).apply {
                        setBackgroundColor(android.graphics.Color.BLACK)
                        isClickable = true
                        isFocusable = false
                        setOnTouchListener { v, event ->
                            val handled = gestureDetector.onTouchEvent(event)
                            if (handled) {
                                runCatching { v.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
                            }
                            true
                        }
                    }
                    targetWm.addView(view, buildParams(windowType))
                    mBlackoutView = view
                    mBlackoutWindowManager = targetWm
                    mDisplayPower = false
                    syncBacklightOverride()
                    dismissRecentsOnDefaultDisplayIfNeeded()
                    added = true
                    val targetDisplayId = runCatching { targetContext.display?.displayId }.getOrNull() ?: Display.DEFAULT_DISPLAY
                    log(TAG, "showBlackoutOverlay: active via $label displayId=$targetDisplayId")
                    true
                }.onFailure {
                    log(TAG, "showBlackoutOverlay failed via $label", it)
                }.getOrDefault(false)
            }
            @Suppress("DEPRECATION")
            val primaryType = WindowManager.LayoutParams.TYPE_SYSTEM_ERROR
            if (!tryAddWithType(primaryType, "TYPE_SYSTEM_ERROR")) {
                tryAddWithType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, "TYPE_APPLICATION_OVERLAY")
            }
        }
        if (!completed) {
            log(TAG, "showBlackoutOverlay: main thread dispatch timed out")
        }
        return added
    }

    private fun hideBlackoutOverlay() {
        val completed = runOnMainSync {
            val view = mBlackoutView ?: return@runOnMainSync
            val targetWm = mBlackoutWindowManager ?: Instances.windowManager
            runCatching {
                targetWm.removeView(view)
            }.onFailure {
                log(TAG, "hideBlackoutOverlay failed", it)
            }
            mBlackoutWindowManager = null
            mBlackoutView = null
            mDisplayPower = true
            syncBacklightOverride()
        }
        if (!completed) {
            log(TAG, "hideBlackoutOverlay: main thread dispatch timed out")
        }
    }

    private fun setSurfaceControlPowerMode(token: android.os.IBinder, mode: Int) {
        val ident = Binder.clearCallingIdentity()
        try {
            SurfaceControlHidden.setDisplayPowerMode(token, mode)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    private fun onBlackoutDoubleTap() {
        val latestConfig = CoreManagerService.reloadConfig()
        if (!AADisplayConfig.BlackoutDoubleTapVoiceEnabled.get(latestConfig)) {
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastDoubleTapElapsedMs < DOUBLE_TAP_COOLDOWN_MS) {
            return
        }
        lastDoubleTapElapsedMs = now
        val intent = Intent(AABroadcastConst.ACTION_SCREEN_CONTROL).apply {
            putExtra(AABroadcastConst.EXTRA_ACTION, KeyEvent.KEYCODE_SEARCH)
            putExtra(AABroadcastConst.EXTRA_SOURCE, "blackout_double_tap")
        }
        log(TAG, "onBlackoutDoubleTap: forwarding KEYCODE_SEARCH to AaMainFragment")
        val ident = Binder.clearCallingIdentity()
        try {
            mContext.sendBroadcast(intent)
        } catch (e: Throwable) {
            log(TAG, "onBlackoutDoubleTap: broadcast failed", e)
        } finally {
            Binder.restoreCallingIdentity(ident)
        }
    }

    // --- toggleDisplayPower ---

    fun toggleDisplayPower(displayPower: Boolean = !mDisplayPower): Boolean {
        val latestConfig = CoreManagerService.reloadConfig()
        mScreenOffReplaceLockScreen = AADisplayConfig.ScreenOffReplaceLockScreen.get(latestConfig)
        mBlackOverlayFallback = AADisplayConfig.ScreenOffBlackOverlayFallback.get(latestConfig)
        val doubleTapVoiceEnabled = AADisplayConfig.BlackoutDoubleTapVoiceEnabled.get(latestConfig)
        val blackoutMode = VoiceControlPolicy.resolveBlackoutMode(
            screenOffReplaceLockScreen = mScreenOffReplaceLockScreen,
            blackOverlayFallback = mBlackOverlayFallback,
            doubleTapVoiceEnabled = doubleTapVoiceEnabled,
        )
        if (blackoutMode == BlackoutMode.DISABLED) {
            runCatching {
                Instances.powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "${BuildConfig.APPLICATION_ID}:wakeup"
                ).apply { acquire(); release() }
            }
            return true
        }

        // Turning ON: always succeed
        if (displayPower) {
            cancelAutoBlackout()
            mImePriorState = null
            mImeHidNavSubDisplay = false
            runOnMainSync { removeImeBackdropOverlay() }
            if (mNavSubDisplayView != null) {
                mNavSubDisplayPriorState = PhoneDisplayPriorState.NORMAL_ON
            }
            hideBlackoutOverlay()
            restoreNormalBacklight()
            synchronized(displayPowerLock) {
                val token = getDisplayToken()
                if (token != null) {
                    runCatching {
                        setSurfaceControlPowerMode(token, SurfaceControlHidden.POWER_MODE_NORMAL)
                        log(TAG, "toggleDisplayPower: NORMAL success")
                        AADisplayLogger.log(TAG, "toggleDisplayPower: NORMAL success")
                    }.onFailure {
                        log(TAG, "toggleDisplayPower: setDisplayPowerMode NORMAL failed", it)
                        AADisplayLogger.log(TAG, "toggleDisplayPower: NORMAL failed: ${it.message}")
                    }
                }
                mDisplayPower = true
            }
            return true
        }

        // Turning OFF: remove active IME backdrop / nav sub-display overlay first
        mImePriorState = null
        mImeHidNavSubDisplay = false
        runOnMainSync { removeImeBackdropOverlay() }
        if (mNavSubDisplayView != null) {
            mNavSubDisplayPriorState = null
            runOnMainSync { removeNavSubDisplayOverlayView() }
        }

        // Turning OFF: force black overlay when double-tap voice trigger is enabled
        if (blackoutMode == BlackoutMode.FORCE_BLACK_OVERLAY) {
            log(TAG, "toggleDisplayPower: OFF forced black overlay for double-tap voice")
            return showBlackoutOverlay()
        }

        // Turning OFF: try SurfaceControl first
        synchronized(displayPowerLock) {
            val token = getDisplayToken()
            if (token != null) {
                runCatching {
                    setSurfaceControlPowerMode(token, SurfaceControlHidden.POWER_MODE_OFF)
                    mDisplayPower = false
                    log(TAG, "toggleDisplayPower: OFF success via SurfaceControl")
                    AADisplayLogger.log(TAG, "toggleDisplayPower: OFF success via SurfaceControl")
                    return true
                }.onFailure {
                    log(TAG, "toggleDisplayPower: setDisplayPowerMode OFF failed", it)
                    AADisplayLogger.log(TAG, "toggleDisplayPower: OFF failed: ${it.message}")
                }
            }
        }

        // Fallback: black overlay (only if enabled in settings), marshaled to main thread
        if (blackoutMode == BlackoutMode.SURFACE_CONTROL_WITH_OVERLAY_FALLBACK) {
            return showBlackoutOverlay()
        }

        log(TAG, "toggleDisplayPower: all methods failed, black overlay disabled")
        AADisplayLogger.log(TAG, "toggleDisplayPower: all methods failed, overlay disabled")
        return false
    }

    fun setShowFloatingController(show: Boolean) {
        runMain {
            mShowFloatingController = show
            if (!show) {
                hideController()
            } else if (!mMirrorStatus && !mControllerStatus) {
                showController()
            }
        }
    }

    fun getControllerState(): IntArray {
        return ControllerPositionPolicy.encodeControllerState(
            ControllerPanelState(
                displayActive = true,
                connected = !mIsDestroyed,
                disconnectType = mAaDisconnectType,
                remainingDestroySec = mRemainingDestroySec,
                screenOffEnabled = mScreenOffReplaceLockScreen,
                delayDestroyEnabled = mDelayDestroyTime > 0,
                mirrorVisible = mMirrorStatus,
            )
        )
    }

    fun performControllerAction(action: Int): Boolean {
        return when (action) {
            ControllerPositionPolicy.ACTION_EXTINGUISH -> {
                runIO { toggleDisplayPower(false) }
                true
            }
            ControllerPositionPolicy.ACTION_TOGGLE_DISCONNECT_TYPE -> {
                runMain {
                    if (mDelayDestroyTime > 0) {
                        mAaDisconnectType = if (mAaDisconnectType == AA_DISCONNECT_DELAY_EXIT_TYPE) {
                            mControllerBinding?.ibDisconnectType?.setImageResource(R.drawable.ic_motion_photos_pause_24)
                            AA_DISCONNECT_SUSPEND_TYPE
                        } else {
                            mControllerBinding?.ibDisconnectType?.setImageResource(R.drawable.ic_motion_photos_auto_24)
                            AA_DISCONNECT_DELAY_EXIT_TYPE
                        }
                    }
                }
                true
            }
            ControllerPositionPolicy.ACTION_CANCEL_DESTROY_TIMER -> {
                runMain {
                    mDestroyJob?.cancel()
                    mRemainingDestroySec = -1
                    mControllerBinding?.apply {
                        tvDestroyTime.visibility = View.GONE
                        ibExitDisplay.visibility = View.VISIBLE
                    }
                }
                true
            }
            ControllerPositionPolicy.ACTION_EXIT_DISPLAY -> {
                runMain {
                    mDestroyJob?.cancel()
                    mRemainingDestroySec = -1
                    val callback = mPendingDestroySucceed
                    mPendingDestroySucceed = null
                    close()
                    callback?.invoke()
                }
                true
            }
            ControllerPositionPolicy.ACTION_SHOW_MIRROR -> {
                runMain {
                    hideController()
                    showMirror()
                }
                true
            }
            else -> false
        }
    }

    private fun showController(){
        if (!mShowFloatingController) {
            hideController()
            return
        }
        if(mMirrorStatus){
            hideMirror()
        }
        if(mControllerStatus) return
        mControllerBinding?.apply {
            runCatching {
                mOverlayWindowManager.addView(root, mControllerLayoutParams)
                mControllerStatus = true
                root.post {
                    val savedPos = sSavedControllerPos ?: return@post
                    if (!mControllerStatus || root.width <= 0 || root.height <= 0) return@post
                    val dm = mContext.resources.displayMetrics
                    val (resolvedX, resolvedY) = ControllerPositionPolicy.resolveLayoutXY(
                        pos = savedPos,
                        viewWidth = root.width,
                        viewHeight = root.height,
                        displayWidth = dm.widthPixels,
                        displayHeight = dm.heightPixels,
                    )
                    if (mControllerLayoutParams.x != resolvedX || mControllerLayoutParams.y != resolvedY) {
                        mControllerLayoutParams.x = resolvedX
                        mControllerLayoutParams.y = resolvedY
                        runCatching {
                            mOverlayWindowManager.updateViewLayout(root, mControllerLayoutParams)
                        }.onFailure { log(TAG, "failed to realign controller position", it) }
                    }
                }
            }.onFailure { log(TAG, "auxiliary controller view unavailable", it) }
            mChangeAlphaCountDownTimer.start()
        }
    }
    private fun hideController(){
        if(!mControllerStatus) return
        mControllerBinding?.apply {
            tryOrNull { mOverlayWindowManager.removeView(root) }
            mControllerStatus = false
        }
    }

    private fun showMirror(){
        if(mMirrorStatus) return
        hideRecentTask()
        mMirrorBinding?.apply {
            runCatching {
                mOverlayWindowManager.addView(root, mMirrorLayoutParams)
                mMirrorStatus = true
            }.onFailure { log(TAG, "auxiliary mirror view unavailable", it) }
        }
    }
    private fun hideMirror(){
        if(!mMirrorStatus) return
        mMirrorBinding?.apply {
            tryOrNull { mOverlayWindowManager.removeView(root) }
            mMirrorStatus = false
        }
    }

    private fun toggleRecentTask(){
        mMirrorBinding?.apply {
            if(llRecentTask.visibility == View.VISIBLE){
                hideRecentTask()
                return
            }
            llRecentTask.visibility = View.VISIBLE
            vHeightUmbrella1.visibility = View.GONE
            runIO {
                displayAdapter.getRecentTask().also {recentTask ->
                    runMain {
                        (rvRecentTaskLeft.adapter as DisplayRecyclerViewAdapter)?.setItems(recentTask.virtualDisplay)
                        (rvRecentTaskRight.adapter as DisplayRecyclerViewAdapter)?.setItems(recentTask.mainDisplay)
                    }
                }
            }
        }
    }
    private fun hideRecentTask(){
        mMirrorBinding?.apply {
            llRecentTask.visibility = View.GONE
            vHeightUmbrella1.visibility = View.VISIBLE
            (rvRecentTaskLeft.adapter as DisplayRecyclerViewAdapter)?.clearItem()
            (rvRecentTaskRight.adapter as DisplayRecyclerViewAdapter)?.clearItem()
        }
    }

    private fun expandController(){
        mControllerBinding?.apply {
            llPanel.visibility = View.VISIBLE
            ibExpand.visibility = View.GONE
        }
    }
    private fun collapseController(){
        mControllerBinding?.apply {
            llPanel.visibility = View.GONE
            ibExpand.visibility = View.VISIBLE
        }
    }

    private fun close() {
        mChangeAlphaCountDownTimer.cancel()
        mRemainingDestroySec = -1
        mPendingDestroySucceed = null
        mImePriorState = null
        mImeHidNavSubDisplay = false
        removeImeBackdropOverlay()
        mNavSubDisplayPriorState = null
        removeNavSubDisplayOverlayView()
        hideBlackoutOverlay()
        restoreNormalBacklight()
        hideMirror()
        hideController()
    }

    private fun getStatusBarHeight(): Int {
        var result = 0
        val resourceId: Int = mContext.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (resourceId > 0) {
            result = mContext.resources.getDimensionPixelSize(resourceId)
        }
        return result
    }

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        return mControllerBinding?.run {
            var isDrag = false
            when(event.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.apply {
                        setTag(R.id.is_drag, false)
                        setTag(R.id.drag_last_x, event.rawX)
                        setTag(R.id.drag_last_y, event.rawY)
                        setTag(R.id.drag_distance, 0f)
                    }
                    mChangeAlphaCountDownTimer.cancel()
                    ViewCompat.animate(root).setDuration(200).alpha(0.9f).start()
                }
                MotionEvent.ACTION_MOVE -> {
                    isDrag = v.getTag(R.id.is_drag) as Boolean
                    val dragMoveX = event.rawX
                    val dragMoveY = event.rawY
                    val dragLastX = (v.getTag(R.id.drag_last_x) as? Float ?: 0f)
                    val dragLastY = (v.getTag(R.id.drag_last_y) as? Float ?: 0f)
                    if(!isDrag){
                        val dragSumDistance = abs(sqrt((dragMoveX - dragLastX).pow(2) + (dragMoveY - dragLastY).pow(2))) + (v.getTag(R.id.drag_distance) as? Float ?: 0f)
                        if(dragSumDistance > 5f){
                            isDrag = true
                            v.apply {
                                setTag(R.id.is_drag, true)
                                onTouchEvent(MotionEvent.obtain(event).apply {
                                    action = MotionEvent.ACTION_CANCEL
                                })
                            }
                        } else {
                            v.setTag(R.id.drag_distance, dragSumDistance)
                        }
                    }
                    mOverlayWindowManager.updateViewLayout(root, mControllerLayoutParams.apply {
                        x = (dragMoveX - dragLastX + x).toInt()
                        y = (dragMoveY - dragLastY + y).toInt()
                    })
                    v.apply {
                        setTag(R.id.drag_last_x, dragMoveX)
                        setTag(R.id.drag_last_y, dragMoveY)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    isDrag = v.getTag(R.id.is_drag) as Boolean
                    val dm = mContext.resources.displayMetrics
                    val snapped = ControllerPositionPolicy.computeSnappedPosition(
                        rawX = event.rawX,
                        currentY = mControllerLayoutParams.y,
                        viewWidth = root.measuredWidth,
                        viewHeight = root.measuredHeight,
                        displayWidth = dm.widthPixels,
                        displayHeight = dm.heightPixels,
                    )
                    val (snappedX, snappedY) = ControllerPositionPolicy.resolveLayoutXY(
                        pos = snapped,
                        viewWidth = root.measuredWidth,
                        viewHeight = root.measuredHeight,
                        displayWidth = dm.widthPixels,
                        displayHeight = dm.heightPixels,
                    )
                    mOverlayWindowManager.updateViewLayout(root, mControllerLayoutParams.apply {
                        x = snappedX
                        y = snappedY
                    })
                    if (isDrag) {
                        saveControllerPosition(snapped)
                    }
                    mChangeAlphaCountDownTimer.start()
                }
            }
            return if(isDrag) true else v.onTouchEvent(event)
        } ?: false
    }



}
