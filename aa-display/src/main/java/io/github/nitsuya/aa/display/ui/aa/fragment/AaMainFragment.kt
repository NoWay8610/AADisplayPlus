package io.github.nitsuya.aa.display.ui.aa.fragment

import android.annotation.SuppressLint
import android.content.*
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.support.car.Car
import android.support.car.CarConnectionCallback
import android.view.*
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import androidx.core.content.ContextCompat
import androidx.core.view.InputDeviceCompat
import com.google.android.gms.car.CarFirstPartyManager
import com.topjohnwu.superuser.Shell
import io.github.duzhaokun123.template.bases.BaseFragment
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.databinding.FragmentAaMainBinding
import io.github.nitsuya.aa.display.nav.NavClusterCommandPolicy
import io.github.nitsuya.aa.display.nav.NavClusterProtocolMode
import io.github.nitsuya.aa.display.nav.NavCustomIconAtlas
import io.github.nitsuya.aa.display.nav.NavCustomIconStore
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.ui.aa.AaDisplayActivityKt
import io.github.nitsuya.aa.display.ui.aa.CarGpsBridge
import io.github.nitsuya.aa.display.ui.aa.CarNavigationBridge
import io.github.nitsuya.aa.display.ui.aa.GpsDebugSnapshot
import io.github.nitsuya.aa.display.ui.aa.GpsOverrideStatus
import io.github.nitsuya.aa.display.ui.aa.MediaSessionBridge
import io.github.nitsuya.aa.display.ui.aa.MediaUiState
import io.github.nitsuya.aa.display.ui.aa.NavClusterDebugSnapshot
import io.github.nitsuya.aa.display.ui.aa.NavVisualScreenAnalyzer
import io.github.nitsuya.aa.display.ui.aa.VoiceMicTapController
import io.github.nitsuya.aa.display.util.AABroadcastConst
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.CarGpsOverrideMode
import io.github.nitsuya.aa.display.util.CarGpsPolicy
import io.github.nitsuya.aa.display.util.MediaBarPolicy
import io.github.nitsuya.aa.display.util.MediaBarPosition
import io.github.nitsuya.aa.display.util.SplitPaneSide
import io.github.nitsuya.aa.display.util.SplitScreenPolicy
import io.github.nitsuya.aa.display.util.VoiceAssistTarget
import io.github.nitsuya.aa.display.util.VoiceControlPolicy
import io.github.nitsuya.aa.display.util.VoiceInAppFailureAction
import java.util.Locale
import io.github.nitsuya.aa.display.util.tryOrNull
import io.github.nitsuya.aa.display.util.getGmsCarFirstPartyManager
import io.github.nitsuya.aa.display.util.startCarAaDisplay
import io.github.nitsuya.aa.display.util.startCarTelecom
import io.github.nitsuya.aa.display.xposed.IVirtualDisplayCreatedListener
import io.github.nitsuya.template.bases.runMain


class AaMainFragment : BaseFragment<FragmentAaMainBinding>(FragmentAaMainBinding::class.java), TextureView.SurfaceTextureListener {

    private var displayId: Int = Display.INVALID_DISPLAY
    private var repairDownTime = Long.MIN_VALUE
    private var isForeground = false

    // VD 尺寸单一权威源 = surface 回调。lastApplied* = 最近一次**真的 resize 过**的尺寸
    // （初始 0，不从 post() 采样预设——避免与 system_server 持久 VD 真实尺寸脱钩误判）。
    private var lastAppliedW = 0
    private var lastAppliedH = 0

    // Custom 30:70 split screen state (secondary = 30% media player, primary = 70% nav)
    private var pseudoSplitFeatureActive = false
    private var splitPaneSide = SplitPaneSide.LEFT
    private var splitEnabled = false
    private var secondaryDisplayId: Int = Display.INVALID_DISPLAY
    private var lastSecondaryAppliedW = 0
    private var lastSecondaryAppliedH = 0
    private var secondaryRepairDownTime = Long.MIN_VALUE
    private var activeSlot = SplitScreenPolicy.PRIMARY_SLOT
    private var currentMediaPackage: String? = null
    private var lastMediaPackage: String? = null
    private var pendingSecondaryPackage: String? = null
    private var prewarmedSecondaryPackage: String? = null
    private var secondaryTouchRegistered = false
    private var pendingSecondaryLaunchRunnable: Runnable? = null

    private var attachedPrimaryTexture: SurfaceTexture? = null
    private var attachedPrimarySurface: Surface? = null
    private var attachedSecondaryTexture: SurfaceTexture? = null
    private var attachedSecondarySurface: Surface? = null

    private fun cancelPendingSecondaryLaunch() {
        pendingSecondaryLaunchRunnable?.let { hudToastHandler.removeCallbacks(it) }
        pendingSecondaryLaunchRunnable = null
    }

    private fun schedulePendingSecondaryPackage(dispId: Int, delayMs: Long = 150L) {
        cancelPendingSecondaryLaunch()
        if (delayMs <= 0L) {
            dispatchPendingSecondaryPackage(dispId)
            return
        }
        val runnable = Runnable {
            pendingSecondaryLaunchRunnable = null
            dispatchPendingSecondaryPackage(dispId)
        }
        pendingSecondaryLaunchRunnable = runnable
        hudToastHandler.postDelayed(runnable, delayMs)
    }

    private fun attachPrimarySurfaceIfNeeded(surfaceTexture: SurfaceTexture) {
        if (attachedPrimaryTexture === surfaceTexture && attachedPrimarySurface?.isValid == true) {
            return
        }
        attachedPrimarySurface?.let { runCatching { it.release() } }
        val newSurface = Surface(surfaceTexture)
        attachedPrimaryTexture = surfaceTexture
        attachedPrimarySurface = newSurface
        CoreApi.setDisplaySurface(newSurface)
    }

    private fun releasePrimarySurface(detachFromDisplay: Boolean) {
        if (detachFromDisplay) {
            CoreApi.setDisplaySurface(null)
        }
        attachedPrimarySurface?.let { runCatching { it.release() } }
        attachedPrimarySurface = null
        attachedPrimaryTexture = null
    }

    private fun attachSecondarySurfaceIfNeeded(surfaceTexture: SurfaceTexture): Boolean {
        if (attachedSecondaryTexture === surfaceTexture && attachedSecondarySurface?.isValid == true) {
            return false
        }
        attachedSecondarySurface?.let { runCatching { it.release() } }
        val newSurface = Surface(surfaceTexture)
        attachedSecondaryTexture = surfaceTexture
        attachedSecondarySurface = newSurface
        CoreApi.setSecondaryDisplaySurface(newSurface)
        Log.i(TAG, "attachSecondarySurfaceIfNeeded: attached new Surface for secondary displayId=$secondaryDisplayId")
        return true
    }

    private fun detachSecondarySurface() {
        CoreApi.setSecondaryDisplaySurface(null)
        attachedSecondarySurface?.let { runCatching { it.release() } }
        attachedSecondarySurface = null
        attachedSecondaryTexture = null
    }

    private val secondarySurfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            Log.i(TAG, "secondarySurface onAvailable: ${width}x${height} displayId=$secondaryDisplayId")
            syncSecondaryVd(surface, width, height)
        }
        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
            Log.i(TAG, "secondarySurface onSizeChanged: ${width}x${height} displayId=$secondaryDisplayId")
            syncSecondaryVd(surface, width, height)
        }
        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            Log.i(TAG, "secondarySurface onDestroyed: displayId=$secondaryDisplayId")
            cancelPendingSecondaryLaunch()
            detachSecondarySurface()
            return true
        }
        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
    }

    private fun displayDpi(): Int = AADisplayConfig.VirtualDisplayDpi.get(config).let {
        if (it <= 50) resources.displayMetrics.densityDpi else it
    }

    private fun resolvedDisplayWidth(surfaceWidth: Int): Int {
        val custom = AADisplayConfig.VirtualDisplayWidth.get(config)
        return if (custom > 0) custom else surfaceWidth
    }

    private fun resolvedDisplayHeight(surfaceHeight: Int): Int {
        val custom = AADisplayConfig.VirtualDisplayHeight.get(config)
        return if (custom > 0) custom else surfaceHeight
    }

    companion object {
        private const val TAG = "AADisplay_AaMainFragment"
    }
    private lateinit var config: SharedPreferences
    private var mediaSessionBridge: MediaSessionBridge? = null
    private var lastMediaBarEnabled: Boolean? = null
    private var lastMediaBarPosition: MediaBarPosition? = null
    private var carGpsBridge: CarGpsBridge? = null
    private var lastGpsDebugEnabled: Boolean? = null
    private var lastGpsDebugPosition: MediaBarPosition? = null
    private var carNavigationBridge: CarNavigationBridge? = null
    private var navVisualAnalyzer: NavVisualScreenAnalyzer? = null
    private var voiceMicTapController: VoiceMicTapController? = null
    private var lastNavDebugEnabled: Boolean? = null
    private val hudToastHandler = Handler(Looper.getMainLooper())
    private val hideHudToastRunnable = Runnable {
        if (isAdded) {
            baseBinding.tvHudToast.visibility = View.GONE
        }
    }

    private fun showHudToast(message: String, durationMs: Long = 2_500L) {
        runMain {
            if (!isAdded) return@runMain
            val tv = baseBinding.tvHudToast
            if (tv.background == null) {
                val density = resources.displayMetrics.density
                tv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 20f * density
                    setColor(0xDD1A1A1A.toInt())
                    setStroke((1f * density).toInt().coerceAtLeast(1), 0x44FFFFFF)
                }
            }
            tv.text = message
            tv.visibility = View.VISIBLE
            hudToastHandler.removeCallbacks(hideHudToastRunnable)
            hudToastHandler.postDelayed(hideHudToastRunnable, durationMs)
        }
    }
    private val navPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key.startsWith("CarNav")) {
            runMain {
                if (isAdded) refreshNavConfig()
            }
        }
        if (key == null || key.startsWith("MediaBar")) {
            runMain {
                if (isAdded) refreshMediaBarConfig()
            }
        }
        if (key == null || key.startsWith("PseudoSplitScreen")) {
            runMain {
                if (isAdded) refreshPseudoSplitConfig()
            }
        }
    }

    private var car:Car? = null
    private var carManager: CarFirstPartyManager? = null
    private val carConnectionCallback = object: CarConnectionCallback(){
        override fun onConnected(car: Car) {
            if(carManager == null) {
                carManager = car.getGmsCarFirstPartyManager()
            }
            carGpsBridge?.attachCar(car)
            carNavigationBridge?.attachCar(car)
            mediaSessionBridge?.onCarConnected()
        }
        override fun onDisconnected(car: Car) {
            carManager = null
            carGpsBridge?.detachCar()
            carNavigationBridge?.detachCar()
            mediaSessionBridge?.onCarDisconnected()
        }
    }

    fun startActivity(){
        carManager.startCarAaDisplay()
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        fun triggerAaVoiceAssist(source: String) {
            runCatching {
                requireContext().sendBroadcast(Intent(AABroadcastConst.ACTION_TRIGGER_AA_VOICE_ASSIST).apply {
                    putExtra(AABroadcastConst.EXTRA_SOURCE, source)
                })
            }.onFailure {
                Log.w(TAG, "triggerAaVoiceAssist broadcast failed", it)
            }
        }
        fun startVoiceAssist(source: String = "unknown") {
            val shellCmd = AADisplayConfig.VoiceAssistShell.get(config)
            val target = VoiceControlPolicy.resolveVoiceAssistTarget(
                targetConfig = AADisplayConfig.VoiceAssistTarget.get(config),
                legacyShell = shellCmd,
            )
            Log.i(TAG, "startVoiceAssist: target=$target source=$source")
            when (target) {
                VoiceAssistTarget.ANDROID_AUTO -> {
                    triggerAaVoiceAssist(source)
                }
                VoiceAssistTarget.SHELL -> {
                    shellCmd?.let {
                        CoreApi.displayPower(true)
                        tryOrNull {
                            Shell.cmd(
                                it.replace(
                                    "\${DisplayId}",
                                    (if (displayId == Display.INVALID_DISPLAY) Display.DEFAULT_DISPLAY else displayId).toString(),
                                )
                            ).exec()
                        }
                    }
                }
                VoiceAssistTarget.IN_APP -> {
                    val controller = voiceMicTapController ?: return
                    // Keep phone blackout active while tapping mic inside the mirrored app
                    controller.triggerAsync(source) { ok ->
                        if (ok) return@triggerAsync
                        val failureAction = VoiceControlPolicy.resolveFailureAction(
                            AADisplayConfig.VoiceAssistInAppFailureAction.get(config),
                        )
                        Log.w(TAG, "startVoiceAssist IN_APP failed: action=$failureAction source=$source")
                        when (failureAction) {
                            VoiceInAppFailureAction.NONE -> Unit
                            VoiceInAppFailureAction.TOAST -> {
                                runMain {
                                    if (isAdded) {
                                        showHudToast(getString(R.string.toast_voice_in_app_not_found))
                                    }
                                }
                            }
                            VoiceInAppFailureAction.FALLBACK_AA -> {
                                triggerAaVoiceAssist("in_app_fallback")
                            }
                        }
                    }
                }
            }
        }
        override fun onReceive(context: Context?, intent: Intent) {
            val source = intent.getStringExtra(AABroadcastConst.EXTRA_SOURCE) ?: "broadcast"
            when(intent.action){
                AABroadcastConst.ACTION_SCREEN_CONTROL -> {
                    when(val action = intent.getIntExtra(AABroadcastConst.EXTRA_ACTION, 0)){
                        KeyEvent.KEYCODE_FEATURED_APP_1 -> carManager.startCarTelecom()
                        KeyEvent.KEYCODE_SEARCH -> startVoiceAssist(source)
                        KeyEvent.KEYCODE_POWER -> CoreApi.toggleDisplayPower()
                        else -> {
                            if(!isForeground){
                                carManager.startCarAaDisplay()
                                return
                            }
                            when(action){
                                KeyEvent.KEYCODE_DEMO_APP_1 -> CoreApi.moveSecondTaskToFront()
                                KeyEvent.KEYCODE_BACK -> {
                                    // 最近任务浮层在显示时，BACK 先关浮层（否则 BACK 被注入
                                    // 镜像 VirtualDisplay 的 app，浮层关不掉——用户实测 bug）。
                                    val fm = this@AaMainFragment.parentFragmentManager
                                    if (fm.findFragmentByTag("RecentTask") != null) {
                                        runMain { AaDisplayActivityKt.hideRecentTask(fm) }
                                    } else {
                                        val targetSlot = SplitScreenPolicy.resolveBackKeySlot(
                                            splitEnabled = splitEnabled,
                                            activeSlot = activeSlot,
                                            secondaryDisplayId = secondaryDisplayId,
                                        )
                                        if (targetSlot == SplitScreenPolicy.SECONDARY_SLOT) {
                                            CoreApi.pressKeyOnDisplay(secondaryDisplayId, action)
                                        } else {
                                            CoreApi.pressKey(action)
                                        }
                                    }
                                }
                                KeyEvent.KEYCODE_HOME -> CoreApi.startLauncher()
                                KeyEvent.KEYCODE_APP_SWITCH -> runMain {
                                    AaDisplayActivityKt.showRecentTask(this@AaMainFragment.parentFragmentManager)
                                }
                            }
                        }
                    }
                }
                AABroadcastConst.ACTION_STEERING_WHEEL_CONTROL -> {
                    val action = intent.getIntExtra(AABroadcastConst.EXTRA_ACTION, 0)
                    when (intent.getIntExtra(AABroadcastConst.EXTRA_TYPE, 0)) {
                        0 -> {
                            when(action){
                                KeyEvent.KEYCODE_SEARCH                /* 84*/ -> startVoiceAssist("steering_click")
                                KeyEvent.KEYCODE_MEDIA_NEXT            /* 87*/,
                                KeyEvent.KEYCODE_MEDIA_PREVIOUS        /* 88*/,
                                KeyEvent.KEYCODE_HEADSETHOOK           /* 79*/,
                                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE      /* 85*/,
                                KeyEvent.KEYCODE_MEDIA_STOP            /* 86*/,
                                KeyEvent.KEYCODE_MEDIA_REWIND          /* 89*/,
                                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD    /* 90*/,
                                KeyEvent.KEYCODE_MUTE                  /* 91*/,
                                KeyEvent.KEYCODE_MEDIA_PLAY            /*126*/,
                                KeyEvent.KEYCODE_MEDIA_PAUSE           /*127*/,
                                KeyEvent.KEYCODE_MEDIA_RECORD          /*130*/-> CoreApi.pressKey(action)
                                else -> showHudToast(getString(R.string.toast_steering_not_set, action))
                            }
                        }
                        1 -> {
                            when(action){
                                KeyEvent.KEYCODE_SEARCH              /* 84*/ -> startVoiceAssist("steering_long_click")
                                KeyEvent.KEYCODE_MEDIA_REWIND         /* 89*/ -> CoreApi.startLauncher()
                                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD   /* 90*/ -> CoreApi.moveSecondTaskToFront()
                                else -> showHudToast(getString(R.string.toast_steering_long_press_not_set, action))
                            }
                        }
                        2 -> {
                            showHudToast(getString(R.string.toast_steering_double_click_not_set, action))
                        }
                    }
                }
            }
        }
    }

    override fun initViews() {
        config = this.requireContext().getSharedPreferences(AADisplayConfig.ConfigName, Context.MODE_PRIVATE)
        config.registerOnSharedPreferenceChangeListener(navPrefListener)
        setupMediaBar()
        setupCarGpsBridge()
        setupCarNavigationBridge()
        refreshMediaBarConfig()
        refreshPseudoSplitConfig()
        refreshGpsConfig()
        refreshNavConfig()
        baseBinding.splitDisplayRow.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val newW = right - left
            val newH = bottom - top
            val oldW = oldRight - oldLeft
            val oldH = oldBottom - oldTop
            if ((newW != oldW || newH != oldH) && pseudoSplitFeatureActive) {
                applySplitPaneLayout()
            }
        }
        baseBinding.tvDisplay.post  {
            // 仅这里建 adapter + 全套 setup（触摸/接收器/Car）。**不**预设 lastApplied，
            // 把 VD 尺寸的权威来源交给 surface 回调（syncVd）—— post() 采样可能过早/过时，
            // 不可信。lastApplied 留 0 → 首个 Available 必定把 VD resize 到 surface 真实尺寸，
            // 纠正持久 VD（system_server 跨重启残留）与 post() 误采样。
            val initW = resolvedDisplayWidth(baseBinding.tvDisplay.width)
            val initH = resolvedDisplayHeight(baseBinding.tvDisplay.height)
            Log.i(TAG, "onCreateDisplay(init): tvDisplay ${baseBinding.tvDisplay.width}x${baseBinding.tvDisplay.height} -> virtual ${initW}x${initH} dpi=${displayDpi()}")
            CoreApi.onCreateDisplay(
                initW,
                initH,
                displayDpi(),
                object : IVirtualDisplayCreatedListener.Stub() {
                    @SuppressLint("ClickableViewAccessibility")
                    override fun onAvailableDisplay(displayId: Int, create: Boolean) {
                        this@AaMainFragment.displayId = displayId
                        NavNotificationBus.targetDisplayId = displayId
                        runMain {
                            if (baseBinding.tvDisplay.isAvailable) {
                                baseBinding.tvDisplay.surfaceTexture?.let { attachPrimarySurfaceIfNeeded(it) }
                            }
                            baseBinding.tvDisplay.surfaceTextureListener = this@AaMainFragment
                            baseBinding.tvDisplay.isClickable = true
                            baseBinding.tvDisplay.isFocusable = true
                            baseBinding.tvDisplay.isFocusableInTouchMode = true
                            baseBinding.tvDisplay.requestFocus()

                            baseBinding.tvDisplay.setOnTouchListener { _, e ->
                                Log.i(TAG, "tvDisplay touch: action=${e.action}, x=${e.x}, y=${e.y}, " +
                                    "rawX=${e.rawX}, rawY=${e.rawY}, pointerCount=${e.pointerCount}, " +
                                    "displayId=$displayId, isForeground=$isForeground, " +
                                    "viewAttached=${baseBinding.tvDisplay.isAttachedToWindow}, " +
                                    "viewShown=${baseBinding.tvDisplay.isShown}, " +
                                    "viewEnabled=${baseBinding.tvDisplay.isEnabled}")
                                val uptimeMillis = SystemClock.uptimeMillis()
                                if (e.action === MotionEvent.ACTION_DOWN) {
                                    repairDownTime = uptimeMillis
                                    if (activeSlot != SplitScreenPolicy.PRIMARY_SLOT) {
                                        activeSlot = SplitScreenPolicy.PRIMARY_SLOT
                                        updateActivePaneIndicators()
                                    }
                                }
                                val pointerCoords: Array<MotionEvent.PointerCoords?> = arrayOfNulls(e.pointerCount)
                                val pointerProperties: Array<MotionEvent.PointerProperties?> = arrayOfNulls(e.pointerCount)
                                for (i in 0 until e.pointerCount) {
                                    pointerCoords[i] = MotionEvent.PointerCoords().apply {
                                        e.getPointerCoords(i, this)
                                    }
                                    pointerProperties[i] = MotionEvent.PointerProperties().apply {
                                        e.getPointerProperties(i, this)
                                    }
                                }
                                //val newEvent = MotionEvent.obtain(repairDownTime, uptimeMillis, e.action, e.pointerCount, pointerProperties, pointerCoords, e.metaState, e.buttonState, e.xPrecision, e.yPrecision, e.deviceId, e.edgeFlags, e.source, e.flags)
                                val newEvent = MotionEvent.obtain(repairDownTime, uptimeMillis, e.action, e.pointerCount, pointerProperties, pointerCoords,0,0,1.0f,1.0f,0,0,0,0)
                                newEvent.source = InputDeviceCompat.SOURCE_TOUCHSCREEN
                                CoreApi.touch(newEvent)
                                newEvent.recycle()
                                true
                            }

                            ContextCompat.registerReceiver(this@AaMainFragment.requireContext(), broadcastReceiver, IntentFilter().apply {
                                addAction(AABroadcastConst.ACTION_SCREEN_CONTROL)
                                addAction(AABroadcastConst.ACTION_STEERING_WHEEL_CONTROL)
                            }, ContextCompat.RECEIVER_EXPORTED)

                            applySplitPaneLayout()
                        }
                    }
                }
            )
        }

        car?.disconnect()
        car = Car.createCar(this.requireContext(), carConnectionCallback).apply {
            connect()
        }
    }

    override fun onResume() {
        super.onResume()
        isForeground = true
        refreshMediaBarConfig()
        refreshPseudoSplitConfig()
        refreshGpsConfig()
        refreshNavConfig()
        Log.i(TAG, "AaMainFragment.onResume: displayId=$displayId")
    }

    override fun onPause() {
        super.onPause()
        isForeground = false
        Log.i(TAG, "AaMainFragment.onPause: displayId=$displayId")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::config.isInitialized) {
            config.unregisterOnSharedPreferenceChangeListener(navPrefListener)
        }
        mediaSessionBridge?.stop()
        mediaSessionBridge = null
        carGpsBridge?.stop()
        carGpsBridge = null
        carNavigationBridge?.stop()
        carNavigationBridge = null
        hudToastHandler.removeCallbacks(hideHudToastRunnable)
        cancelPendingSecondaryLaunch()
        navVisualAnalyzer?.stop()
        navVisualAnalyzer = null
        voiceMicTapController?.shutdown()
        voiceMicTapController = null
        NavNotificationBus.targetDisplayId = Display.INVALID_DISPLAY
        splitEnabled = false
        secondaryDisplayId = Display.INVALID_DISPLAY
        pendingSecondaryPackage = null
        prewarmedSecondaryPackage = null
        releasePrimarySurface(detachFromDisplay = false)
        detachSecondarySurface()
        CoreApi.onDestroyDisplay()
        tryOrNull {
            this@AaMainFragment.requireContext().unregisterReceiver(broadcastReceiver)
        }
        car?.disconnect()
        car = null
    }

    private fun setupMediaBar() {
        mediaSessionBridge = MediaSessionBridge(requireContext()) { state ->
            renderMediaState(state)
        }
        baseBinding.btnMediaSplitToggle.setOnClickListener {
            toggleSplitScreen()
        }
        updateSplitToggleUi()
        baseBinding.btnMediaShuffle.setOnClickListener {
            mediaSessionBridge?.toggleShuffle()
        }
        baseBinding.btnMediaPrev.setOnClickListener {
            mediaSessionBridge?.skipToPrevious()
        }
        baseBinding.btnMediaPlayPause.setOnClickListener {
            mediaSessionBridge?.togglePlayPause()
        }
        baseBinding.btnMediaNext.setOnClickListener {
            mediaSessionBridge?.skipToNext()
        }
        baseBinding.btnMediaRepeat.setOnClickListener {
            mediaSessionBridge?.toggleRepeat()
        }
    }

    private fun setupCarGpsBridge() {
        carGpsBridge = CarGpsBridge(requireContext()) { snapshot ->
            renderGpsSnapshot(snapshot)
        }
        baseBinding.btnGpsOverrideToggle.setOnClickListener {
            val nextEnabled = !AADisplayConfig.CarGpsOverrideEnabled.get(config)
            config.edit().putBoolean(AADisplayConfig.CarGpsOverrideEnabled.key, nextEnabled).apply()
            refreshGpsConfig()
        }
    }

    private fun setupCarNavigationBridge() {
        carNavigationBridge = CarNavigationBridge(requireContext()) { snapshot ->
            renderNavSnapshot(snapshot)
        }
        navVisualAnalyzer = NavVisualScreenAnalyzer(
            context = requireContext(),
            windowProvider = { AaDisplayActivityKt.currentWindow() },
            targetViewProvider = { if (isForeground && baseBinding.tvDisplay.isAvailable) baseBinding.tvDisplay else null },
        )
        voiceMicTapController = VoiceMicTapController(
            displayIdProvider = { displayId },
            virtualDisplaySizeProvider = {
                resolvedDisplayWidth(baseBinding.tvDisplay.width) to resolvedDisplayHeight(baseBinding.tvDisplay.height)
            },
            visualAnalyzerProvider = { navVisualAnalyzer },
        )
    }

    private fun refreshMediaBarConfig() {
        val enabled = AADisplayConfig.MediaBarEnabled.get(config)
        val position = MediaBarPosition.fromConfig(AADisplayConfig.MediaBarPosition.get(config))
        val restorePlaybackModes = AADisplayConfig.MediaBarRestorePlaybackModes.get(config)
        if (lastMediaBarEnabled != enabled || lastMediaBarPosition != position) {
            lastMediaBarEnabled = enabled
            lastMediaBarPosition = position
            applyMediaBarLayout(enabled, position)
        }
        mediaSessionBridge?.setRestorePlaybackModes(restorePlaybackModes)
        if (enabled) {
            mediaSessionBridge?.start()
        } else {
            mediaSessionBridge?.stop()
        }
        refreshPseudoSplitConfig()
    }

    private fun refreshGpsConfig() {
        val overrideEnabled = AADisplayConfig.CarGpsOverrideEnabled.get(config)
        val overrideMode = CarGpsOverrideMode.fromConfig(AADisplayConfig.CarGpsOverrideMode.get(config))
        val staleTimeoutSec = AADisplayConfig.CarGpsStaleTimeoutSec.get(config)
        val staleTimeoutMs = CarGpsPolicy.staleTimeoutSecondsToMs(staleTimeoutSec)
        val debugEnabled = AADisplayConfig.GpsDebugBarEnabled.get(config)
        val position = MediaBarPosition.fromConfig(AADisplayConfig.GpsDebugBarPosition.get(config))
        if (lastGpsDebugEnabled != debugEnabled || lastGpsDebugPosition != position) {
            lastGpsDebugEnabled = debugEnabled
            lastGpsDebugPosition = position
            applyGpsDebugBarLayout(debugEnabled, position)
        }
        carGpsBridge?.updateConfig(
            overrideEnabled = overrideEnabled,
            overrideMode = overrideMode,
            staleTimeoutMs = staleTimeoutMs,
            debugEnabled = debugEnabled,
        )
    }

    private fun refreshNavConfig() {
        val relayEnabled = AADisplayConfig.CarNavClusterEnabled.get(config)
        val captureEnabled = AADisplayConfig.CarNavCaptureEnabled.get(config)
        val debugEnabled = AADisplayConfig.CarNavDebugEnabled.get(config)
        val pollIntervalMs = NavClusterCommandPolicy.normalizePollIntervalMs(
            AADisplayConfig.CarNavPollIntervalMs.get(config),
        )
        val customBitmapEnabled = NavCustomIconAtlas.effectiveCustomBitmapEnabled(
            settingEnabled = AADisplayConfig.CarNavCustomBitmapEnabled.get(config),
            hasRegisteredAtlas = NavCustomIconStore.hasCustomAtlas(requireContext()),
        )
        val protocolMode = NavClusterProtocolMode.fromConfig(AADisplayConfig.CarNavProtocolMode.get(config))
        if (lastNavDebugEnabled != debugEnabled) {
            lastNavDebugEnabled = debugEnabled
            baseBinding.tvNavDebug.visibility = if (debugEnabled) View.VISIBLE else View.GONE
        }
        navVisualAnalyzer?.setPollIntervalMs(pollIntervalMs)
        carNavigationBridge?.updateConfig(
            relayEnabled = relayEnabled,
            captureEnabled = captureEnabled,
            debugEnabled = debugEnabled,
            minIntervalFloorMs = pollIntervalMs,
            customBitmapEnabled = customBitmapEnabled,
            protocolMode = protocolMode,
        )
        if (relayEnabled || captureEnabled) {
            navVisualAnalyzer?.start()
        } else {
            hudToastHandler.removeCallbacks(hideHudToastRunnable)
        navVisualAnalyzer?.stop()
        }
    }

    private fun dockContainerFor(position: MediaBarPosition): LinearLayout {
        return when (position) {
            MediaBarPosition.TOP -> baseBinding.dockTop
            MediaBarPosition.BOTTOM -> baseBinding.dockBottom
            MediaBarPosition.LEFT -> baseBinding.dockLeft
            MediaBarPosition.RIGHT -> baseBinding.dockRight
        }
    }

    private fun moveToDock(view: View, targetDock: LinearLayout) {
        val currentParent = view.parent as? ViewGroup
        if (currentParent != targetDock) {
            currentParent?.removeView(view)
            targetDock.addView(view)
        }
    }

    private fun detachFromParent(view: View) {
        (view.parent as? ViewGroup)?.removeView(view)
    }

    private fun applyMediaBarLayout(enabled: Boolean, position: MediaBarPosition) {
        val bar = baseBinding.mediaBar
        val art = baseBinding.ivMediaArt
        val textBox = baseBinding.mediaTextContainer
        val controls = baseBinding.mediaControlsContainer
        val mainControls = baseBinding.mediaMainControlsContainer
        val secondaryControls = baseBinding.mediaSecondaryControlsContainer
        val btnShuffle = baseBinding.btnMediaShuffle
        val btnRepeat = baseBinding.btnMediaRepeat
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()
        val halfButtonGap = dp(20)

        if (!enabled) {
            if (splitEnabled) {
                setSplitEnabled(false)
            }
            bar.visibility = View.GONE
            return
        }

        moveToDock(bar, dockContainerFor(position))

        secondaryControls.removeAllViews()
        detachFromParent(btnShuffle)
        detachFromParent(mainControls)
        detachFromParent(btnRepeat)
        detachFromParent(secondaryControls)
        controls.removeAllViews()

        val splitBtn = baseBinding.btnMediaSplitToggle
        if (position.isHorizontalBar) {
            splitBtn.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginEnd = dp(4)
                bottomMargin = 0
            }
            bar.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(60),
            )
            bar.orientation = LinearLayout.HORIZONTAL
            bar.gravity = Gravity.CENTER_VERTICAL
            bar.setPadding(dp(12), dp(6), dp(12), dp(6))

            art.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            textBox.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(10)
                marginEnd = dp(8)
            }
            baseBinding.tvMediaTitle.gravity = Gravity.START
            baseBinding.tvMediaArtist.gravity = Gravity.START

            controls.orientation = LinearLayout.HORIZONTAL
            controls.gravity = Gravity.CENTER
            controls.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            btnShuffle.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginStart = 0
                marginEnd = halfButtonGap
            }
            mainControls.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            btnRepeat.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply {
                marginStart = halfButtonGap
                marginEnd = 0
            }
            secondaryControls.visibility = View.GONE
            controls.addView(btnShuffle)
            controls.addView(mainControls)
            controls.addView(btnRepeat)
            controls.addView(secondaryControls)
        } else {
            splitBtn.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginEnd = 0
                bottomMargin = dp(6)
            }
            bar.layoutParams = LinearLayout.LayoutParams(
                dp(188),
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
            bar.orientation = LinearLayout.VERTICAL
            bar.gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            bar.setPadding(dp(10), dp(12), dp(10), dp(12))

            art.layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
            textBox.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(10)
            }
            baseBinding.tvMediaTitle.gravity = Gravity.CENTER_HORIZONTAL
            baseBinding.tvMediaArtist.gravity = Gravity.CENTER_HORIZONTAL

            controls.orientation = LinearLayout.VERTICAL
            controls.gravity = Gravity.CENTER_HORIZONTAL
            controls.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            mainControls.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            secondaryControls.layoutParams = LinearLayout.LayoutParams(
                dp(144),
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = halfButtonGap
            }
            secondaryControls.visibility = View.VISIBLE
            btnShuffle.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            btnRepeat.layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            secondaryControls.addView(btnShuffle)
            secondaryControls.addView(Space(requireContext()), LinearLayout.LayoutParams(0, 0, 1f))
            secondaryControls.addView(btnRepeat)
            controls.addView(mainControls)
            controls.addView(secondaryControls)
        }

        bar.visibility = View.VISIBLE
        baseBinding.tvMediaTitle.isSelected = true
    }

    private fun applyGpsDebugBarLayout(enabled: Boolean, position: MediaBarPosition) {
        val bar = baseBinding.gpsDebugBar
        val density = resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density).toInt()

        if (!enabled) {
            bar.visibility = View.GONE
            return
        }

        moveToDock(bar, dockContainerFor(position))
        if (position.isHorizontalBar) {
            bar.orientation = LinearLayout.HORIZONTAL
            bar.gravity = Gravity.CENTER_VERTICAL
            bar.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
            bar.setPadding(dp(10), dp(4), dp(10), dp(4))
            baseBinding.gpsDebugTextContainer.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f,
            )
            baseBinding.btnGpsOverrideToggle.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(8)
                topMargin = 0
            }
        } else {
            bar.orientation = LinearLayout.VERTICAL
            bar.gravity = Gravity.START
            bar.layoutParams = LinearLayout.LayoutParams(
                dp(210),
                LinearLayout.LayoutParams.MATCH_PARENT,
            )
            bar.setPadding(dp(8), dp(10), dp(8), dp(10))
            baseBinding.gpsDebugTextContainer.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                0f,
            )
            baseBinding.btnGpsOverrideToggle.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = 0
                topMargin = dp(8)
            }
        }
        bar.visibility = View.VISIBLE
    }

    private fun renderGpsSnapshot(snapshot: GpsDebugSnapshot) {
        if (lastGpsDebugEnabled != true) return
        val modeTag = if (snapshot.overrideMode == CarGpsOverrideMode.SYSTEM) "SYS" else "MOCK"
        val statusText = when (snapshot.overrideStatus) {
            GpsOverrideStatus.OFF -> "OFF"
            GpsOverrideStatus.WAITING -> "WAIT($modeTag)"
            GpsOverrideStatus.ACTIVE -> "ACTIVE($modeTag)"
            GpsOverrideStatus.NO_PERMISSION -> "NO_MOCK_PERM"
            GpsOverrideStatus.SYSTEM_UNAVAILABLE -> "SYS_UNAVAIL"
        }
        val toText = if (snapshot.staleTimeoutMs <= 0L) "OFF" else "${snapshot.staleTimeoutMs / 1000L}s"
        val sensorsText = if (snapshot.supportedSensors.isEmpty()) {
            "none"
        } else {
            snapshot.supportedSensors.joinToString(",")
        }
        val regText = if (snapshot.registeredSensors.isEmpty()) {
            "none"
        } else {
            snapshot.registeredSensors.joinToString(",")
        }
        val errSuffix = snapshot.carSensorDiagnostic?.let { " ERR:$it" } ?: ""
        val sideMode = lastGpsDebugPosition?.isHorizontalBar == false
        baseBinding.tvGpsHeader.text = if (sideMode) {
            "OVR:$statusText TO:$toText\nSENS:$sensorsText REG:$regText${snapshot.carSensorDiagnostic?.let { "\nERR:$it" } ?: ""}"
        } else {
            "OVR:$statusText  TO:$toText  CAR:${if (snapshot.carConnected) "Y" else "N"}  SENS:$sensorsText  REG:$regText$errSuffix"
        }
        baseBinding.btnGpsOverrideToggle.apply {
            if (snapshot.overrideEnabled) {
                text = "OVR: ON"
                setBackgroundColor(Color.parseColor("#FF2E7D32"))
                setTextColor(Color.WHITE)
            } else {
                text = "OVR: OFF"
                setBackgroundColor(Color.parseColor("#FF37474F"))
                setTextColor(Color.parseColor("#CCFFFFFF"))
            }
        }

        val carLoc = snapshot.carLocation
        val carBearing = CarGpsPolicy.effectiveBearing(
            locationBearing = carLoc?.takeIf { it.hasBearing() }?.bearing,
            hasLocationBearing = carLoc?.hasBearing() == true,
            compassBearing = snapshot.compassBearing,
        )
        val carSpeed = CarGpsPolicy.effectiveSpeedMps(
            locationSpeed = carLoc?.takeIf { it.hasSpeed() }?.speed,
            hasLocationSpeed = carLoc?.hasSpeed() == true,
            carSpeedMps = snapshot.carSpeedMps,
        )
        val ageText = snapshot.carUpdateElapsedMs?.let { updated ->
            "${((snapshot.nowElapsedMs - updated).coerceAtLeast(0L) / 1000L)}s"
        } ?: "-"
        val carBearingStr = carBearing?.let { String.format(Locale.US, "%.0f°", it) }
            ?: snapshot.compassBearing?.let { String.format(Locale.US, "C:%.0f°", it) }
            ?: "-"
        val carSpeedStr = carSpeed?.let { String.format(Locale.US, "%.1fkm/h", CarGpsPolicy.mpsToKmh(it)) } ?: "-"

        baseBinding.tvGpsCar.text = if (carLoc != null) {
            val accStr = if (carLoc.hasAccuracy()) String.format(Locale.US, "%.0fm", carLoc.accuracy) else "-"
            if (sideMode) {
                String.format(
                    Locale.US,
                    "CAR (%s)\n%.6f\n%.6f\nhdg:%s spd:%s\nacc:%s",
                    ageText, carLoc.latitude, carLoc.longitude, carBearingStr, carSpeedStr, accStr
                )
            } else {
                String.format(
                    Locale.US,
                    "CAR: %.6f,%.6f hdg:%s spd:%s acc:%s (%s)",
                    carLoc.latitude, carLoc.longitude, carBearingStr, carSpeedStr, accStr, ageText
                )
            }
        } else {
            if (sideMode) {
                "CAR: no data\nhdg:$carBearingStr\nspd:$carSpeedStr"
            } else {
                "CAR: no data (hdg:$carBearingStr spd:$carSpeedStr)"
            }
        }

        val devLoc = snapshot.deviceLocation
        baseBinding.tvGpsDevice.text = when {
            !snapshot.hasDeviceLocationPermission -> "DEV: no location perm"
            devLoc == null -> "DEV: waiting..."
            else -> {
                val hdg = if (devLoc.hasBearing()) String.format(Locale.US, "%.0f°", devLoc.bearing) else "-"
                val spd = if (devLoc.hasSpeed()) String.format(Locale.US, "%.1fkm/h", CarGpsPolicy.mpsToKmh(devLoc.speed)) else "-"
                val acc = if (devLoc.hasAccuracy()) String.format(Locale.US, "%.0fm", devLoc.accuracy) else "-"
                val srcBase = if (snapshot.deviceIsMock) "MOCK" else (devLoc.provider ?: "dev")
                val src = if (snapshot.hasDeviceLocationPermission && !snapshot.hasFineLocationPermission) {
                    "$srcBase (COARSE)"
                } else {
                    srcBase
                }
                if (sideMode) {
                    String.format(
                        Locale.US,
                        "DEV [%s]\n%.6f\n%.6f\nhdg:%s spd:%s\nacc:%s",
                        src, devLoc.latitude, devLoc.longitude, hdg, spd, acc
                    )
                } else {
                    String.format(
                        Locale.US,
                        "DEV: %.6f,%.6f hdg:%s spd:%s acc:%s [%s]",
                        devLoc.latitude, devLoc.longitude, hdg, spd, acc, src
                    )
                }
            }
        }
    }

    private fun renderNavSnapshot(snapshot: NavClusterDebugSnapshot) {
        if (lastNavDebugEnabled != true) return
        if (!snapshot.hasAccessibilityPermission && !snapshot.hasNotificationPermission) {
            baseBinding.tvNavDebug.text = "NAV: ユーザー補助または通知アクセス権限が必要です"
            return
        }
        val permTag = "ACC:${if (snapshot.hasAccessibilityPermission) "Y" else "N"}/SVC:${if (snapshot.accessibilityConnected) "Y" else "N"}/NTF:${if (snapshot.hasNotificationPermission) "Y" else "N"}"
        val stateTag = when {
            snapshot.lastError != null -> "ERR:${snapshot.lastError}"
            !snapshot.relayEnabled && snapshot.captureEnabled -> "CAPTURE"
            !snapshot.relayEnabled -> "OFF"
            snapshot.clusterStarted -> "CLUS:Y(t${snapshot.clusterType}${if (snapshot.clusterSupportsImages) ",IMG" else ""})"
            else -> "CLUS:N"
        }
        val focTag = if (snapshot.hasNavFocus) "FOC:Y" else "FOC:N"
        val txTag = if (snapshot.protocolTag.isNotEmpty()) "TX:${snapshot.txCount}(${snapshot.protocolTag})" else "TX:${snapshot.txCount}"
        val guidance = snapshot.guidance
        baseBinding.tvNavDebug.text = if (guidance != null) {
            val dist = if (guidance.distanceMeters >= 0) "${guidance.distanceMeters}m" else "-"
            val prof = guidance.profileId ?: "auto"
            "NAV: $stateTag $focTag $txTag ${guidance.turnDebugLabel()} $dist ${guidance.roadName} [$prof] ($permTag)"
        } else {
            "NAV: $stateTag $focTag $txTag $permTag [${snapshot.accessibilityDiag}] VIS:${snapshot.visualDiag}"
        }
    }

    private fun renderMediaState(state: MediaUiState) {
        val art = baseBinding.ivMediaArt
        if (state.artwork != null) {
            art.setPadding(0, 0, 0, 0)
            art.scaleType = ImageView.ScaleType.CENTER_CROP
            art.setImageBitmap(state.artwork)
        } else {
            val pad = (6 * resources.displayMetrics.density).toInt()
            art.setPadding(pad, pad, pad, pad)
            art.scaleType = ImageView.ScaleType.CENTER_INSIDE
            art.setImageResource(R.drawable.ic_media_music_note_24)
        }

        when {
            !state.hasPermission -> {
                baseBinding.tvMediaTitle.setText(R.string.media_bar_need_permission)
                baseBinding.tvMediaArtist.text = ""
                baseBinding.tvMediaArtist.visibility = View.GONE
            }
            !state.hasSession -> {
                baseBinding.tvMediaTitle.setText(R.string.media_bar_no_media)
                baseBinding.tvMediaArtist.text = ""
                baseBinding.tvMediaArtist.visibility = View.GONE
            }
            else -> {
                baseBinding.tvMediaTitle.text = state.title ?: getString(R.string.media_bar_no_media)
                if (!state.artist.isNullOrBlank()) {
                    baseBinding.tvMediaArtist.text = state.artist
                    baseBinding.tvMediaArtist.visibility = View.VISIBLE
                } else {
                    baseBinding.tvMediaArtist.text = ""
                    baseBinding.tvMediaArtist.visibility = View.GONE
                }
            }
        }
        baseBinding.tvMediaTitle.isSelected = true

        baseBinding.btnMediaPlayPause.setImageResource(
            if (state.isPlaying) R.drawable.ic_media_pause_24 else R.drawable.ic_media_play_24
        )
        baseBinding.btnMediaPlayPause.isEnabled = state.hasSession
        baseBinding.btnMediaPlayPause.alpha = if (state.hasSession) 1.0f else 0.35f

        val prevEnabled = state.hasSession && state.canSkipPrevious
        baseBinding.btnMediaPrev.isEnabled = prevEnabled
        baseBinding.btnMediaPrev.alpha = if (prevEnabled) 1.0f else 0.35f

        val nextEnabled = state.hasSession && state.canSkipNext
        baseBinding.btnMediaNext.isEnabled = nextEnabled
        baseBinding.btnMediaNext.alpha = if (nextEnabled) 1.0f else 0.35f

        val shuffleSupported = state.hasSession && state.shuffleSupported
        baseBinding.btnMediaShuffle.isEnabled = shuffleSupported
        baseBinding.btnMediaShuffle.alpha = when {
            !shuffleSupported -> 0.2f
            state.shuffleEnabled -> 1.0f
            else -> 0.4f
        }
        baseBinding.btnMediaShuffle.imageTintList = ColorStateList.valueOf(Color.WHITE)

        val repeatSupported = state.hasSession && state.repeatSupported
        baseBinding.btnMediaRepeat.setImageResource(
            if (MediaBarPolicy.isRepeatOne(state.repeatMode)) R.drawable.ic_media_repeat_one_24
            else R.drawable.ic_media_repeat_24
        )
        baseBinding.btnMediaRepeat.isEnabled = repeatSupported
        baseBinding.btnMediaRepeat.alpha = when {
            !repeatSupported -> 0.2f
            MediaBarPolicy.isRepeatEnabled(state.repeatMode) -> 1.0f
            else -> 0.4f
        }
        baseBinding.btnMediaRepeat.imageTintList = ColorStateList.valueOf(Color.WHITE)

        currentMediaPackage = state.packageName
        if (!state.packageName.isNullOrBlank()) {
            lastMediaPackage = state.packageName
        }
        if (pseudoSplitFeatureActive && secondaryDisplayId > Display.DEFAULT_DISPLAY) {
            val targetPkg = SplitScreenPolicy.resolveTargetMediaPackage(currentMediaPackage, lastMediaPackage)
            if (targetPkg != null && targetPkg != prewarmedSecondaryPackage) {
                pendingSecondaryPackage = targetPkg
                schedulePendingSecondaryPackage(secondaryDisplayId, delayMs = 150L)
            }
        }
        updateSplitToggleUi()
    }

    private fun refreshPseudoSplitConfig() {
        if (!isAdded || !::config.isInitialized) return
        val pseudoEnabled = AADisplayConfig.PseudoSplitScreenEnabled.get(config)
        val mediaBarEnabled = AADisplayConfig.MediaBarEnabled.get(config)
        val side = SplitPaneSide.fromConfig(AADisplayConfig.PseudoSplitScreenSide.get(config))
        val nextActive = SplitScreenPolicy.isSplitFeatureActive(pseudoEnabled, mediaBarEnabled)
        pseudoSplitFeatureActive = nextActive
        splitPaneSide = side
        if (!nextActive) {
            teardownSecondaryPrewarmAndSplit()
        } else {
            applySplitPaneLayout()
        }
        updateSplitToggleUi()
        updateActivePaneIndicators()
    }

    private fun teardownSecondaryPrewarmAndSplit() {
        splitEnabled = false
        activeSlot = SplitScreenPolicy.PRIMARY_SLOT
        pendingSecondaryPackage = null
        prewarmedSecondaryPackage = null
        cancelPendingSecondaryLaunch()
        if (isAdded) {
            baseBinding.secondaryPaneContainer.visibility = View.GONE
            baseBinding.splitDivider.visibility = View.GONE
            val primaryLp = baseBinding.primaryPaneContainer.layoutParams as? FrameLayout.LayoutParams
            if (primaryLp != null && (primaryLp.marginStart != 0 || primaryLp.marginEnd != 0)) {
                primaryLp.marginStart = 0
                primaryLp.marginEnd = 0
                baseBinding.primaryPaneContainer.layoutParams = primaryLp
            }
        }
        if (secondaryDisplayId != Display.INVALID_DISPLAY) {
            detachSecondarySurface()
            CoreApi.onDestroySecondaryDisplay()
            secondaryDisplayId = Display.INVALID_DISPLAY
            lastSecondaryAppliedW = 0
            lastSecondaryAppliedH = 0
        }
    }

    private fun applySplitPaneLayout() {
        if (!isAdded) return
        if (!pseudoSplitFeatureActive) {
            baseBinding.secondaryPaneContainer.visibility = View.GONE
            baseBinding.splitDivider.visibility = View.GONE
            val primaryLp = baseBinding.primaryPaneContainer.layoutParams as? FrameLayout.LayoutParams
            if (primaryLp != null && (primaryLp.marginStart != 0 || primaryLp.marginEnd != 0)) {
                primaryLp.marginStart = 0
                primaryLp.marginEnd = 0
                baseBinding.primaryPaneContainer.layoutParams = primaryLp
            }
            return
        }
        val containerW = baseBinding.splitDisplayRow.width
        if (containerW <= 0) return
        val dividerW = (2 * resources.displayMetrics.density).toInt().coerceAtLeast(1)
        val secW = SplitScreenPolicy.computeSecondaryPaneWidthPx(containerW, dividerW)
        if (secW <= 0) return

        val secGravity = if (splitPaneSide == SplitPaneSide.LEFT) Gravity.START else Gravity.END

        val secViewContainer = baseBinding.secondaryPaneContainer
        val secLp = secViewContainer.layoutParams as? FrameLayout.LayoutParams
        if (secLp != null && (secLp.width != secW || secLp.gravity != secGravity)) {
            secLp.width = secW
            secLp.height = FrameLayout.LayoutParams.MATCH_PARENT
            secLp.gravity = secGravity
            secViewContainer.layoutParams = secLp
        }
        val targetSecVis = View.VISIBLE
        if (secViewContainer.visibility != targetSecVis) {
            secViewContainer.visibility = targetSecVis
            Log.i(TAG, "applySplitPaneLayout: pre-warm/show secondaryPaneContainer ${secW}px side=$splitPaneSide splitEnabled=$splitEnabled")
        }

        val divider = baseBinding.splitDivider
        val divLp = divider.layoutParams as? FrameLayout.LayoutParams
        val targetDivStart = if (splitPaneSide == SplitPaneSide.LEFT) secW else 0
        val targetDivEnd = if (splitPaneSide == SplitPaneSide.RIGHT) secW else 0
        if (divLp != null && (divLp.gravity != secGravity || divLp.marginStart != targetDivStart || divLp.marginEnd != targetDivEnd)) {
            divLp.gravity = secGravity
            divLp.marginStart = targetDivStart
            divLp.marginEnd = targetDivEnd
            divider.layoutParams = divLp
        }
        val targetDivVis = if (splitEnabled) View.VISIBLE else View.GONE
        if (divider.visibility != targetDivVis) {
            divider.visibility = targetDivVis
        }

        val primaryContainer = baseBinding.primaryPaneContainer
        val priLp = primaryContainer.layoutParams as? FrameLayout.LayoutParams
        val offset = if (splitEnabled) secW + dividerW else 0
        val targetPriStart = if (splitPaneSide == SplitPaneSide.LEFT) offset else 0
        val targetPriEnd = if (splitPaneSide == SplitPaneSide.RIGHT) offset else 0
        if (priLp != null && (priLp.marginStart != targetPriStart || priLp.marginEnd != targetPriEnd)) {
            priLp.marginStart = targetPriStart
            priLp.marginEnd = targetPriEnd
            primaryContainer.layoutParams = priLp
        }

        val secTextureView = baseBinding.tvDisplaySecondary
        secTextureView.isClickable = splitEnabled
        secTextureView.isFocusable = splitEnabled
        secTextureView.isFocusableInTouchMode = splitEnabled
        secTextureView.surfaceTextureListener = secondarySurfaceListener
        ensureSecondaryTouchListener()
        if (displayId != Display.INVALID_DISPLAY &&
            secTextureView.isAvailable &&
            secTextureView.surfaceTexture != null &&
            secTextureView.width > 0 &&
            secTextureView.height > 0
        ) {
            syncSecondaryVd(secTextureView.surfaceTexture!!, secTextureView.width, secTextureView.height)
        }
    }

    private fun updateSplitToggleUi() {
        if (!isAdded) return
        val btn = baseBinding.btnMediaSplitToggle
        if (!pseudoSplitFeatureActive) {
            btn.visibility = View.GONE
            return
        }
        btn.visibility = View.VISIBLE
        val targetPkg = SplitScreenPolicy.resolveTargetMediaPackage(currentMediaPackage, lastMediaPackage)
        val canToggle = splitEnabled || targetPkg != null
        btn.setImageResource(
            if (splitEnabled) R.drawable.ic_fullscreen_24 else R.drawable.ic_split_screen_24
        )
        btn.isEnabled = canToggle
        btn.alpha = if (canToggle) 1.0f else 0.35f
        btn.imageTintList = ColorStateList.valueOf(Color.WHITE)
    }

    private fun updateActivePaneIndicators() {
        if (!isAdded) return
        if (!splitEnabled) {
            baseBinding.secondaryActiveIndicator.visibility = View.GONE
            baseBinding.primaryActiveIndicator.visibility = View.GONE
            return
        }
        baseBinding.secondaryActiveIndicator.visibility =
            if (activeSlot == SplitScreenPolicy.SECONDARY_SLOT) View.VISIBLE else View.GONE
        baseBinding.primaryActiveIndicator.visibility =
            if (activeSlot == SplitScreenPolicy.PRIMARY_SLOT) View.VISIBLE else View.GONE
    }

    private fun toggleSplitScreen() {
        Log.i(TAG, "btnMediaSplitToggle clicked: splitEnabled=$splitEnabled currentPkg=$currentMediaPackage lastPkg=$lastMediaPackage")
        setSplitEnabled(!splitEnabled)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureSecondaryTouchListener() {
        if (secondaryTouchRegistered) return
        secondaryTouchRegistered = true
        val view = baseBinding.tvDisplaySecondary
        view.setOnTouchListener { _, e ->
            val targetDisplayId = secondaryDisplayId
            if (!splitEnabled || targetDisplayId == Display.INVALID_DISPLAY) {
                return@setOnTouchListener false
            }
            val uptimeMillis = SystemClock.uptimeMillis()
            if (e.action == MotionEvent.ACTION_DOWN) {
                secondaryRepairDownTime = uptimeMillis
                if (activeSlot != SplitScreenPolicy.SECONDARY_SLOT) {
                    activeSlot = SplitScreenPolicy.SECONDARY_SLOT
                    updateActivePaneIndicators()
                }
            }
            val pointerCoords = arrayOfNulls<MotionEvent.PointerCoords>(e.pointerCount)
            val pointerProperties = arrayOfNulls<MotionEvent.PointerProperties>(e.pointerCount)
            for (i in 0 until e.pointerCount) {
                pointerCoords[i] = MotionEvent.PointerCoords().apply { e.getPointerCoords(i, this) }
                pointerProperties[i] = MotionEvent.PointerProperties().apply { e.getPointerProperties(i, this) }
            }
            val newEvent = MotionEvent.obtain(
                secondaryRepairDownTime,
                uptimeMillis,
                e.action,
                e.pointerCount,
                pointerProperties,
                pointerCoords,
                0, 0, 1.0f, 1.0f, 0, 0, 0, 0,
            )
            newEvent.source = InputDeviceCompat.SOURCE_TOUCHSCREEN
            CoreApi.touchOnDisplay(targetDisplayId, newEvent)
            newEvent.recycle()
            true
        }
    }

    private fun setSplitEnabled(enable: Boolean) {
        if (enable == splitEnabled) return
        if (enable) {
            if (!pseudoSplitFeatureActive) return
            val targetPkg = SplitScreenPolicy.resolveTargetMediaPackage(currentMediaPackage, lastMediaPackage)
                ?: return
            splitEnabled = true
            activeSlot = SplitScreenPolicy.SECONDARY_SLOT
            if (targetPkg != prewarmedSecondaryPackage) {
                pendingSecondaryPackage = targetPkg
            }
            applySplitPaneLayout()
            updateActivePaneIndicators()
            updateSplitToggleUi()
            if (secondaryDisplayId > Display.DEFAULT_DISPLAY && pendingSecondaryPackage != null) {
                schedulePendingSecondaryPackage(secondaryDisplayId, delayMs = 0L)
            }
        } else {
            splitEnabled = false
            activeSlot = SplitScreenPolicy.PRIMARY_SLOT
            // Keep secondary Surface & VirtualDisplay warm (VISIBLE behind opaque primaryPaneContainer,
            // state=ON) while hidden to avoid SurfaceFlinger/TextureView black screen on re-attach and keep instant toggle.
            applySplitPaneLayout()
            updateActivePaneIndicators()
            updateSplitToggleUi()
        }
    }

    private fun dispatchPendingSecondaryPackage(dispId: Int) {
        val pkg = pendingSecondaryPackage ?: return
        if (dispId <= Display.DEFAULT_DISPLAY || !pseudoSplitFeatureActive) return
        pendingSecondaryPackage = null
        prewarmedSecondaryPackage = pkg
        Log.i(TAG, "dispatchPendingSecondaryPackage: displayId=$dispId pkg=$pkg splitEnabled=$splitEnabled")
        CoreApi.moveOrStartPackageOnDisplay(dispId, pkg, 0)
    }

    private fun syncSecondaryVd(surface: SurfaceTexture, width: Int, height: Int) {
        if (!pseudoSplitFeatureActive || displayId == Display.INVALID_DISPLAY || width <= 0 || height <= 0) return
        val secDpi = SplitScreenPolicy.computeSecondaryDpi(width, displayDpi())
        if (secondaryDisplayId != Display.INVALID_DISPLAY && width == lastSecondaryAppliedW && height == lastSecondaryAppliedH) {
            val attachedNew = attachSecondarySurfaceIfNeeded(surface)
            if (pendingSecondaryPackage == null) {
                val targetPkg = SplitScreenPolicy.resolveTargetMediaPackage(currentMediaPackage, lastMediaPackage)
                if (targetPkg != null && targetPkg != prewarmedSecondaryPackage) {
                    pendingSecondaryPackage = targetPkg
                }
            }
            schedulePendingSecondaryPackage(secondaryDisplayId, delayMs = if (attachedNew) 150L else 0L)
            return
        }
        Log.i(TAG, "syncSecondaryVd resize secondary VD -> ${width}x${height} dpi=$secDpi (was ${lastSecondaryAppliedW}x${lastSecondaryAppliedH})")
        lastSecondaryAppliedW = width
        lastSecondaryAppliedH = height
        CoreApi.onCreateSecondaryDisplay(width, height, secDpi, object : IVirtualDisplayCreatedListener.Stub() {
            override fun onAvailableDisplay(displayId: Int, create: Boolean) {
                this@AaMainFragment.secondaryDisplayId = displayId
                runMain {
                    if (!isAdded || !pseudoSplitFeatureActive) {
                        cancelPendingSecondaryLaunch()
                        return@runMain
                    }
                    val secView = baseBinding.tvDisplaySecondary
                    val attachedNew = if (secView.isAvailable) {
                        secView.surfaceTexture?.let { attachSecondarySurfaceIfNeeded(it) } ?: false
                    } else {
                        false
                    }
                    if (pendingSecondaryPackage == null) {
                        val targetPkg = SplitScreenPolicy.resolveTargetMediaPackage(currentMediaPackage, lastMediaPackage)
                        if (targetPkg != null && targetPkg != prewarmedSecondaryPackage) {
                            pendingSecondaryPackage = targetPkg
                        }
                    }
                    schedulePendingSecondaryPackage(displayId, delayMs = if (attachedNew || create) 150L else 0L)
                }
            }
        })
    }

    // VD 尺寸单一权威源 = surface 回调（覆盖 Available 重建 + SizeChanged 两条路径）。
    // - displayId 未就绪（initViews 全套 onCreateDisplay 还没回调）→ 只 setSurface，不抢着
    //   建/resize（否则可能用 slim listener 抢先建 VD 导致触摸/接收器没注册）。
    // - 尺寸 == lastApplied（上次真 resize 过的值）→ 只 setSurface（无冗余 resize）。
    // - 否则（含首个有效回调 lastApplied=0）→ **必定** resize VD 到 surface 权威尺寸，
    //   纠正 system_server 持久 VD 残留 / post() 误采样。竖屏：surface 恒为竖向尺寸，
    //   首回调把 VD 收敛到竖向后即稳定，结果 == 验收的竖屏（VD==竖向 surface，无黑边）。
    private fun syncVd(surface: SurfaceTexture, width: Int, height: Int) {
        if (width <= 0 || height <= 0 || displayId == Display.INVALID_DISPLAY) {
            attachPrimarySurfaceIfNeeded(surface); return
        }
        val vdW = resolvedDisplayWidth(width)
        val vdH = resolvedDisplayHeight(height)
        if (vdW == lastAppliedW && vdH == lastAppliedH) {
            attachPrimarySurfaceIfNeeded(surface); return
        }
        Log.i(TAG, "syncVd resize VD -> ${vdW}x${vdH} (was ${lastAppliedW}x${lastAppliedH})")
        lastAppliedW = vdW
        lastAppliedH = vdH
        // adapter 已存在 → CoreManagerService.onCreateDisplay 走 onReconnected(resize VD)
        // + DisplayWindow.onResume；slim listener 只重设 surface，不重注册触摸/接收器/Car。
        CoreApi.onCreateDisplay(vdW, vdH, displayDpi(), object : IVirtualDisplayCreatedListener.Stub() {
            override fun onAvailableDisplay(displayId: Int, create: Boolean) {
                this@AaMainFragment.displayId = displayId
                runMain {
                    if (isAdded) {
                        attachPrimarySurfaceIfNeeded(surface)
                    }
                }
            }
        })
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) = syncVd(surface, width, height)
    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = syncVd(surface, width, height)
    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        releasePrimarySurface(detachFromDisplay = false)
        return false
    }
    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
}
