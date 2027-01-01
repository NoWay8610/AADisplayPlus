package io.github.nitsuya.aa.display.xposed.hook.aa

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import androidx.core.content.ContextCompat
import io.github.libxposed.api.XposedInterface
import io.github.nitsuya.aa.display.BuildConfig
import io.github.nitsuya.aa.display.R
import io.github.nitsuya.aa.display.service.AaActivityService
import io.github.nitsuya.aa.display.util.AABroadcastConst
import io.github.nitsuya.aa.display.util.AADisplayConfig
import io.github.nitsuya.aa.display.util.SysbarButton
import io.github.nitsuya.aa.display.util.SysbarButtonOrder
import io.github.nitsuya.aa.display.util.VoiceAssistTarget
import io.github.nitsuya.aa.display.util.VoiceControlPolicy
import io.github.nitsuya.aa.display.xposed.XposedRuntimeContext
import io.github.nitsuya.aa.display.xposed.getIdByName
import io.github.nitsuya.aa.display.xposed.getObjectOrNull
import io.github.nitsuya.aa.display.xposed.hook.AaHook
import io.github.nitsuya.aa.display.xposed.log
import io.github.nitsuya.template.bases.runMain
import io.github.qauxv.ui.CommonContextWrapper
import kotlinx.coroutines.delay
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

object AaUiHook: AaHook() {
    override val tagName: String = "AAD_AaUiHook"

    private lateinit var runtimeCtx: XposedRuntimeContext
    private lateinit var targetContext: Context

    private var layoutInfoConstructor: Constructor<*>? = null
    private var autoOpenLauncher: AutoOpenLauncher? = null
    private val autoOpenGeneration = AtomicInteger(0)
    @Volatile
    private var assistantIconRef: WeakReference<View>? = null
    private val bypassAssistantHook = AtomicBoolean(false)
    private val splitUiReceiverRegistered = AtomicBoolean(false)
    @Volatile
    private var latestSplitFeatureActive: Boolean? = null
    @Volatile
    private var latestSplitEnabled: Boolean = false
    @Volatile
    private var latestSysbarOrder: SysbarButtonOrder? = null
    @Volatile
    private var latestGpsIndicatorEnabled: Boolean? = null
    @Volatile
    private var latestGpsCarActive: Boolean = false

    private class FacetBarRefs(
        val aaFacetBar: WeakReference<ConstraintLayout>,
        val hiddenOriginalBar: WeakReference<View>,
        val splitBtn: WeakReference<ImageView>,
        val gpsIndicatorView: WeakReference<ImageView>,
        val buttonIds: Map<SysbarButton, Int>,
        val isBottomBar: Boolean,
        val density: Float,
    )

    @Volatile
    private var facetBarRefs: FacetBarRefs? = null

    fun triggerAssistantIconClick(): Boolean {
        val view = assistantIconRef?.get() ?: return false
        if (!view.isAttachedToWindow) {
            log(tagName, "AaUiHook: assistantIcon detached, cannot trigger click")
            return false
        }
        return view.post {
            bypassAssistantHook.set(true)
            try {
                val oriListener = view.getTag(R.id.ori_click_listener) as? View.OnClickListener
                if (oriListener != null) {
                    oriListener.onClick(view)
                    log(tagName, "AaUiHook: triggerAssistantIconClick invoked ori_click_listener")
                } else {
                    val clicked = view.performClick()
                    log(tagName, "AaUiHook: triggerAssistantIconClick invoked performClick=$clicked")
                }
            } catch (e: Throwable) {
                log(tagName, "AaUiHook: triggerAssistantIconClick failed", e)
            } finally {
                bypassAssistantHook.set(false)
            }
        }
    }

    private sealed interface AutoOpenLauncher {
        val description: String
        fun launch(intent: Intent)

        class StaticMethod(private val method: Method) : AutoOpenLauncher {
            override val description: String = "CarSystemUiControllerService.${method.name}"
            override fun launch(intent: Intent) {
                method.invoke(null, intent)
            }
        }

        class ProjectionContextMethod(
            className: String,
            private val singletonGetter: Method,
            private val startMethod: Method,
        ) : AutoOpenLauncher {
            override val description: String = "$className.${singletonGetter.name}().${startMethod.name}"
            override fun launch(intent: Intent) {
                val instance = singletonGetter.invoke(null)
                    ?: throw IllegalStateException("ProjectionContext singleton returned null")
                startMethod.invoke(instance, intent)
            }
        }
    }

    private var resLayoutLeftResourceId: Int = 0
    private var resLayoutRightResourceId: Int = 0

    // AA 16.7 引入 cielo 布局体系：竖排栏运行时改走 sys_ui_cielo_layout_canonical_vertical_rail_*，
    // 旧 sys_ui_layout_canonical_vertical_rail_* 资源保留但不再被运行时选用。
    // 同时 LayoutInfo 构造器 layoutType 参数由 int 变成混淆枚举（16.7=Lyoi;）。
    // 该枚举 toString() 被重写为返回 ordinal 数字串（所以 logcat 里 "layoutType=10" 是数字，
    // 真实身份是 ordinal/q==10 的常量 PORTRAIT_STANDARD），但 Enum.name() 反射仍返回
    // 可读常量名（构造时 Enum.<init>(String,int) 传的就是 "PORTRAIT_STANDARD" 等）。
    // 因此按 Enum.name() 反查比按 ordinal/混淆类名稳。
    private const val ENUM_VERTICAL_RAIL_LHD = "STANDARD_VERTICAL_RAIL"
    private const val ENUM_VERTICAL_RAIL_RHD = "STANDARD_VERTICAL_RAIL_RTL"
    // 竖屏底栏走 single-pane 的 PORTRAIT_SHORT（对应 sys_ui_layout_short_portrait）。
    // 不用 PORTRAIT_STANDARD：那是双拼布局（上半地图 widget + 下半 app），
    // 会让镜像内容只占下半屏、上半被 AA 默认 Google Maps 占（实机已证）。
    private const val ENUM_PORTRAIT_SHORT = "PORTRAIT_SHORT"

    // 不改写的 layoutType（按 Enum.name() 前缀/全名判断，跨版本稳定）：
    // CLUSTER_* = 仪表盘独立物理屏，AUXILIARY_* = 副屏，UNKNOWN_LAYOUT = 未定，
    // 这些不是我们要投的主内容屏，强行塞竖排栏会错位。其余（STANDARD* / WIDESCREEN* /
    // PORTRAIT_* / SEMI_WIDESCREEN* / SHORT_CANONICAL* 等内容屏）一律改成竖排栏。
    // 这复刻了 16.1 旧 int 逻辑"除 cluster/auxiliary 外都转竖排栏"的设计意图。
    private fun shouldKeepLayoutTypeByName(name: String): Boolean {
        return name == "UNKNOWN_LAYOUT" ||
            name.startsWith("CLUSTER") ||
            name.startsWith("AUXILIARY")
    }

    // 16.7 的 cielo 竖排栏资源，仅作兜底：resolveVerticalRailResId 是 legacy 优先，
    // 只有 legacy 资源不存在（更老/未来版本）才回退到这两个 cielo 资源。
    // 注意：覆写成 cielo 会让 content 不让位被遮挡（实证），别反过来 cielo 优先。
    private var resLayoutLeftCieloResourceId: Int = 0
    private var resLayoutRightCieloResourceId: Int = 0

    // 竖屏车机：操作栏放底部。AA 自带 portrait 布局（sys_ui_layout_portrait /
    // sys_ui_layout_short_portrait）天然把 facet bar slot 放在底边满宽矮横条、
    // content 容器 Bottom_toTopOf 黑底栏 → content 向上让位、不被遮挡（实证 res/j5H.xml）。
    // 与竖排栏同样 legacy 优先（cielo portrait 仅作 legacy 不存在时的兜底；沿用 16.7
    // 已证根因原则：cielo content 不让位）。portrait 布局无 lhd/rhd 之分（单资源）。
    private var resLayoutPortraitResourceId: Int = 0
    private var resLayoutShortPortraitResourceId: Int = 0
    private var resLayoutPortraitCieloResourceId: Int = 0
    private var resLayoutShortPortraitCieloResourceId: Int = 0

    // hookLayout 决策出的"本次是否底栏模式"（竖屏 portrait=true / 横屏竖排栏=false）。
    // hookFacetBar 据此选横向(底栏)/竖向(左栏)排布。默认 false=维持现状竖排栏，
    // 万一 facet bar 先于任何 LayoutInfo 构造 inflate 也不会 regression。
    // 已评估的弱一致性取舍：写在 LayoutInfo 构造 hookBefore、读在 LayoutInflater.inflate
    // hookAfter，跨帧共享单例可变状态。@Volatile 只保证可见性，不保证 inflate 读到的是
    // "本轮布局那次"写入——横竖屏切换瞬间极端交错可能让 facet bar 方向错一帧，但下次
    // inflate 即自愈、全程在 try/catch 内不崩、车机横竖切换低频，故接受不另加锁/配对。
    @Volatile private var bottomBarMode = false

    // 16.1 旧竖排栏 inflate gh_coolwalk_vertical_facet_bar；16.7 cielo 竖排栏运行时
    // inflate 横版 gh_coolwalk_facet_bar(LHD)/gh_coolwalk_facet_bar_rhd(RHD)。三者任一
    // 被 inflate 都注入自定义 facet bar；旧版只命中 vertical 那个，自然兼容。
    private val resLayoutFacetBarIds = LinkedHashSet<Int>()
    private var resIdStatusBarId: Int = 0
    private var resIdAssistantIconContainerId: Int = 0
    private var resIdAssistantIconId: Int = 0
    private var resIdLauncherAndDashboardIconContainerId: Int = 0
    private var resIdLauncherAndDashboardIconId: Int = 0

    private const val CACHE_KEY_LAYOUT_INFO_CLASS = "ui.layoutInfo.class"
    private const val CACHE_KEY_PROJECTION_CLASS = "ui.autoOpen.projectionClass"
    private const val CACHE_KEY_PREFERRED_START_METHOD = "ui.autoOpen.preferredStartMethod"

    @Volatile
    private var resourcesInitialized = false

    private var lastAutoOpenProjectionClass: String? = null
    private var lastAutoOpenPreferredStartMethod: String? = null

    override fun isSupportProcess(processName: String): Boolean {
        return processProjection == processName
    }

    override fun needsDexKit(config: SharedPreferences): Boolean = true

    private fun initResources(ctx: XposedRuntimeContext) {
        runtimeCtx = ctx
        targetContext = ctx.appContext ?: throw IllegalStateException("AaUiHook requires target app context")
        if (resourcesInitialized) return
        resLayoutFacetBarIds.clear()
        for (fbn in arrayOf("gh_coolwalk_vertical_facet_bar", "gh_coolwalk_facet_bar", "gh_coolwalk_facet_bar_rhd")) {
            val fbid = targetContext.resources.getIdentifier(fbn, "layout", targetContext.packageName)
            if (fbid != 0) resLayoutFacetBarIds.add(fbid) else log(tagName, "AaUiHook: facet bar layout '$fbn' not found, skip")
        }
        log(tagName, "AaUiHook: facet bar layout ids resolved=$resLayoutFacetBarIds")
        resIdStatusBarId = targetContext.getIdByName("status_bar")//android.support.p001v4.app.FragmentContainerView
        resIdAssistantIconContainerId = targetContext.getIdByName("assistant_icon_container")//com.google.android.apps.auto.components.coolwalk.focusring.FocusInterceptor
        resIdAssistantIconId = targetContext.getIdByName("assistant_icon")//com.google.android.apps.auto.components.coolwalk.button.CoolwalkButton
        resIdLauncherAndDashboardIconContainerId = targetContext.getIdByName("launcher_and_dashboard_icon_container")//com.google.android.apps.auto.components.coolwalk.focusring.FocusInterceptor
        resIdLauncherAndDashboardIconId = targetContext.getIdByName("launcher_and_dashboard_icon")//com.google.android.apps.auto.components.coolwalk.button.CoolwalkButton

        resLayoutLeftResourceId = targetContext.resources.getIdentifier("sys_ui_layout_canonical_vertical_rail_lhd", "layout", targetContext.packageName)
        resLayoutRightResourceId = targetContext.resources.getIdentifier("sys_ui_layout_canonical_vertical_rail_rhd", "layout", targetContext.packageName)

        // AA 16.7+ cielo 竖排栏资源（旧版本 getIdentifier 返回 0，自然回退到旧资源）
        resLayoutLeftCieloResourceId = targetContext.resources.getIdentifier("sys_ui_cielo_layout_canonical_vertical_rail_lhd", "layout", targetContext.packageName)
        resLayoutRightCieloResourceId = targetContext.resources.getIdentifier("sys_ui_cielo_layout_canonical_vertical_rail_rhd", "layout", targetContext.packageName)

        // 竖屏底栏：AA 自带 portrait 布局（legacy 优先，cielo 兜底；无 lhd/rhd）
        resLayoutPortraitResourceId = targetContext.resources.getIdentifier("sys_ui_layout_portrait", "layout", targetContext.packageName)
        resLayoutShortPortraitResourceId = targetContext.resources.getIdentifier("sys_ui_layout_short_portrait", "layout", targetContext.packageName)
        resLayoutPortraitCieloResourceId = targetContext.resources.getIdentifier("sys_ui_cielo_layout_portrait", "layout", targetContext.packageName)
        resLayoutShortPortraitCieloResourceId = targetContext.resources.getIdentifier("sys_ui_cielo_layout_short_portrait", "layout", targetContext.packageName)
        log(tagName, "AaUiHook: portrait res legacy(std=$resLayoutPortraitResourceId,short=$resLayoutShortPortraitResourceId) cielo(std=$resLayoutPortraitCieloResourceId,short=$resLayoutShortPortraitCieloResourceId)")

        assert(resLayoutFacetBarIds.isNotEmpty()) { "no facet bar layout id resolved" }
        assert(resIdStatusBarId != 0) { "resIdStatusBarId not fund" }
        assert(resIdAssistantIconContainerId != 0) { "resIdAssistantIconContainerId not fund" }
        assert(resIdAssistantIconId != 0) { "resIdAssistantIconId not fund" }
        assert(resIdLauncherAndDashboardIconContainerId != 0) { "resIdLauncherAndDashboardIconContainerId not fund" }
        assert(resIdLauncherAndDashboardIconId != 0) { "resIdLauncherAndDashboardIconId not fund" }

        // 至少要有一套竖排栏资源可用（cielo 新版 或 legacy 旧版），全 0 才是真异常
        assert(resLayoutLeftResourceId != 0 || resLayoutLeftCieloResourceId != 0) { "vertical rail (lhd) resource not fund" }
        assert(resLayoutRightResourceId != 0 || resLayoutRightCieloResourceId != 0) { "vertical rail (rhd) resource not fund" }
        log(tagName, "AaUiHook: rail res legacy(l=$resLayoutLeftResourceId,r=$resLayoutRightResourceId) cielo(l=$resLayoutLeftCieloResourceId,r=$resLayoutRightCieloResourceId)")
        resourcesInitialized = true
    }

    override fun tryLoadFromCache(
        cache: Map<String, String>,
        config: SharedPreferences,
        ctx: XposedRuntimeContext,
    ): Boolean {
        initResources(ctx)
        val layoutInfoClass = cache[CACHE_KEY_LAYOUT_INFO_CLASS] ?: return false
        val ctor = runCatching { resolveLayoutInfoConstructor(ctx, layoutInfoClass) }.getOrNull() ?: return false
        layoutInfoConstructor = ctor
        if (AADisplayConfig.AutoOpen.get(config)) {
            val fromService = runCatching {
                val serviceClass = ctx.loadClass("com.google.android.projection.gearhead.service.CarSystemUiControllerService")
                val selection = AutoOpenMethodResolver.select(serviceClass.declaredMethods.asIterable())
                selection.method?.let { AutoOpenLauncher.StaticMethod(it) }
            }.getOrNull()
            if (fromService != null) {
                autoOpenLauncher = fromService
            } else {
                val projClass = cache[CACHE_KEY_PROJECTION_CLASS] ?: return false
                val preferredStart = cache[CACHE_KEY_PREFERRED_START_METHOD]
                val projectionLauncher = runCatching {
                    val clazz = ctx.loadClass(projClass)
                    val selection = AutoOpenMethodResolver.selectProjectionContext(
                        projectionContextClass = clazz,
                        preferredStartMethodName = preferredStart,
                    )
                    if (selection.singletonGetter != null && selection.startMethod != null) {
                        AutoOpenLauncher.ProjectionContextMethod(projClass, selection.singletonGetter, selection.startMethod)
                    } else {
                        null
                    }
                }.getOrNull() ?: return false
                autoOpenLauncher = projectionLauncher
            }
        }
        return true
    }

    override fun loadDexClass(
        bridge: DexKitBridge,
        ctx: XposedRuntimeContext,
        cacheOut: MutableMap<String, String>,
    ) {
        initResources(ctx)
        val classes = bridge.findClass {
            matcher {
                usingStrings {
                    add(
                        "LayoutInfo{layoutResourceId=",
                        StringMatchType.StartsWith,
                        false
                    )
                }
            }
        }
        if (classes.isEmpty() || classes.size > 1) {
            // dexkit 字符串特征命中异常：只记录，不抛——抛出会中断 AndroidAuoHook 的
            // hooks.forEach{loadDexClass}，连带 hook() 全不执行（竖排栏/自动打开全失效）。
            log(tagName, "AaUiHook: not found LayoutInfo class：${classes.size}")
            return
        }
        // 构造器签名解析失败也只记录不抛，理由同上；后续 hookLayout 会因 ctor==null 自动跳过。
        layoutInfoConstructor = runCatching {
            resolveLayoutInfoConstructor(ctx, classes[0].name)
        }.onFailure { e ->
            log(tagName, "AaUiHook: resolveLayoutInfoConstructor failed for ${classes[0].name}", e)
        }.getOrNull()
        if (layoutInfoConstructor != null) {
            cacheOut[CACHE_KEY_LAYOUT_INFO_CLASS] = classes[0].name
        }

        lastAutoOpenProjectionClass = null
        lastAutoOpenPreferredStartMethod = null
        autoOpenLauncher = resolveAutoOpenLauncher(bridge, ctx)
        lastAutoOpenProjectionClass?.let { cacheOut[CACHE_KEY_PROJECTION_CLASS] = it }
        lastAutoOpenPreferredStartMethod?.let { cacheOut[CACHE_KEY_PREFERRED_START_METHOD] = it }
    }

    override fun hook(config: SharedPreferences, ctx: XposedRuntimeContext) {
        initResources(ctx)
        log(tagName,  "AaUiHook: ~~~~~~~~~~~~~~~~~~~~~~~~~~~")
        registerSplitUiReceiver(targetContext)
        hookBaseClick()
        hookLayout(config)
        hookFacetBar(config)
        hookRadius(config)
    }

    private fun registerSplitUiReceiver(context: Context) {
        if (!splitUiReceiverRegistered.compareAndSet(false, true)) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action != AABroadcastConst.ACTION_SYNC_SPLIT_UI) return
                if (intent.hasExtra(AABroadcastConst.EXTRA_SPLIT_FEATURE_ACTIVE)) {
                    latestSplitFeatureActive = intent.getBooleanExtra(AABroadcastConst.EXTRA_SPLIT_FEATURE_ACTIVE, false)
                }
                if (intent.hasExtra(AABroadcastConst.EXTRA_SPLIT_ENABLED)) {
                    latestSplitEnabled = intent.getBooleanExtra(AABroadcastConst.EXTRA_SPLIT_ENABLED, false)
                }
                if (intent.hasExtra(AABroadcastConst.EXTRA_SYSBAR_ORDER)) {
                    latestSysbarOrder = SysbarButtonOrder.fromConfig(intent.getStringExtra(AABroadcastConst.EXTRA_SYSBAR_ORDER))
                }
                if (intent.hasExtra(AABroadcastConst.EXTRA_GPS_INDICATOR_ENABLED)) {
                    latestGpsIndicatorEnabled = intent.getBooleanExtra(AABroadcastConst.EXTRA_GPS_INDICATOR_ENABLED, false)
                }
                if (intent.hasExtra(AABroadcastConst.EXTRA_GPS_CAR_ACTIVE)) {
                    latestGpsCarActive = intent.getBooleanExtra(AABroadcastConst.EXTRA_GPS_CAR_ACTIVE, false)
                }
                val refs = facetBarRefs ?: return
                val bar = refs.aaFacetBar.get() ?: return
                val hiddenBar = refs.hiddenOriginalBar.get() ?: return
                val splitBtn = refs.splitBtn.get() ?: return
                val gpsIndicatorView = refs.gpsIndicatorView.get() ?: return
                val active = latestSplitFeatureActive ?: false
                val enabled = latestSplitEnabled
                val order = latestSysbarOrder ?: SysbarButtonOrder.SPLIT_BACK_RECENT_HOME
                val gpsEnabled = latestGpsIndicatorEnabled ?: false
                val gpsCarActive = latestGpsCarActive
                bar.post {
                    runCatching {
                        applySysbarButtonsConstraint(
                            aaFacetBar = bar,
                            hiddenOriginalBar = hiddenBar,
                            buttonIds = refs.buttonIds,
                            splitBtn = splitBtn,
                            gpsIndicatorView = gpsIndicatorView,
                            isBottomBar = refs.isBottomBar,
                            density = refs.density,
                            splitFeatureActive = active,
                            splitEnabled = enabled,
                            order = order,
                            gpsIndicatorEnabled = gpsEnabled,
                            gpsCarActive = gpsCarActive,
                        )
                    }.onFailure { e ->
                        log(tagName, "AaUiHook: live split UI sync failed", e)
                    }
                }
            }
        }
        runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(AABroadcastConst.ACTION_SYNC_SPLIT_UI),
                ContextCompat.RECEIVER_EXPORTED,
            )
            log(tagName, "AaUiHook: registered ACTION_SYNC_SPLIT_UI receiver")
        }.onFailure { e ->
            splitUiReceiverRegistered.set(false)
            log(tagName, "AaUiHook: failed to register ACTION_SYNC_SPLIT_UI receiver", e)
        }
    }

    private fun applySysbarButtonsConstraint(
        aaFacetBar: ConstraintLayout,
        hiddenOriginalBar: View,
        buttonIds: Map<SysbarButton, Int>,
        splitBtn: ImageView,
        gpsIndicatorView: ImageView,
        isBottomBar: Boolean,
        density: Float,
        splitFeatureActive: Boolean,
        splitEnabled: Boolean,
        order: SysbarButtonOrder,
        gpsIndicatorEnabled: Boolean,
        gpsCarActive: Boolean,
    ) {
        splitBtn.setImageResource(
            if (splitEnabled) R.drawable.ic_sysbar_fullscreen else R.drawable.ic_sysbar_split
        )
        gpsIndicatorView.setImageResource(
            if (gpsCarActive) R.drawable.ic_sysbar_gps_car else R.drawable.ic_sysbar_gps_phone
        )
        val orderedButtons = order.bottomToTopButtons(splitFeatureActive)
        val orderedIds = orderedButtons.mapNotNull { buttonIds[it] }
        val set = ConstraintSet()
        set.clone(aaFacetBar)
        buttonIds.values.forEach { id ->
            set.clear(id, ConstraintSet.TOP)
            set.clear(id, ConstraintSet.BOTTOM)
            set.clear(id, ConstraintSet.START)
            set.clear(id, ConstraintSet.END)
            set.setVisibility(id, if (id in orderedIds) View.VISIBLE else View.GONE)
        }
        val gpsId = gpsIndicatorView.id
        set.clear(gpsId, ConstraintSet.TOP)
        set.clear(gpsId, ConstraintSet.BOTTOM)
        set.clear(gpsId, ConstraintSet.START)
        set.clear(gpsId, ConstraintSet.END)
        val showGps = gpsIndicatorEnabled && orderedIds.isNotEmpty()
        set.setVisibility(gpsId, if (showGps) View.VISIBLE else View.GONE)
        if (isBottomBar) {
            val edgePx = (20 * density).toInt()
            val gapLeft = ((if (orderedIds.size >= 4) 24 else 40) * density).toInt()
            orderedIds.forEachIndexed { index, vId ->
                set.connect(vId, ConstraintSet.START, if (index == 0) ConstraintSet.PARENT_ID else orderedIds[index - 1], if (index == 0) ConstraintSet.START else ConstraintSet.END, if (index == 0) edgePx else gapLeft)
                set.connect(vId, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, 0)
                set.connect(vId, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, 0)
            }
            if (showGps) {
                val gpsGapPx = (20 * density).toInt()
                set.connect(gpsId, ConstraintSet.START, orderedIds.last(), ConstraintSet.END, gpsGapPx)
                set.connect(gpsId, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, 0)
                set.connect(gpsId, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, 0)
            }
        } else {
            val railGapPx = ((if (orderedIds.size >= 4) 10 else 16) * density).toInt()
            orderedIds.forEachIndexed { index, vId ->
                set.connect(vId, ConstraintSet.BOTTOM, if (index == 0) ConstraintSet.PARENT_ID else orderedIds[index - 1], if (index == 0) ConstraintSet.BOTTOM else ConstraintSet.TOP, railGapPx)
                set.connect(vId, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, 0)
                set.connect(vId, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, 0)
            }
            if (showGps) {
                val gpsGapPx = (20 * density).toInt()
                set.connect(gpsId, ConstraintSet.BOTTOM, orderedIds.last(), ConstraintSet.TOP, gpsGapPx)
                set.connect(gpsId, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, 0)
                set.connect(gpsId, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, 0)
            }
        }
        set.applyTo(aaFacetBar)
        hiddenOriginalBar.visibility = View.GONE
    }

    private fun printBundle(extras: Bundle, index: Int): String{
        val keys = extras.keySet()
        return keys.joinToString { it } + " \r\n " + keys.mapNotNull { key ->
            val value = extras.get(key)
            if (value == null) "$key -> null"
            if (value is Bundle) {
                "$key -> Type:Bundle, ${printBundle(value, index + 1)}"
            } else {
                "$key -> ${value.toString()}, Type:${value!!::class.java.name}"
            }
        }.joinToString(separator = "\r\n", prefix = "    ".repeat(index)) { it }
    }

    // 竖排栏资源解析：legacy 优先（与升级前 16.1 一致），cielo 仅作兜底。
    private fun resolveVerticalRailResId(isRightHandDrive: Boolean): Int {
        // 升级前(16.1)正常：覆写成旧 legacy 竖排栏布局，其 content 自动让位 + 窄黑 rail
        // (旧 coolwalk 行为)。16.7 该 legacy 资源仍保留，继续用它即与升级前一致。
        // cielo 布局 content 不让位(实证 contentInset_left begin=0 → 遮挡)，只当 legacy
        // 资源不存在(更老/未来版本)才回退 cielo。—— legacy 优先，纠正 R2 的 cielo 优先。
        val legacy = if (isRightHandDrive) resLayoutRightResourceId else resLayoutLeftResourceId
        val cielo = if (isRightHandDrive) resLayoutRightCieloResourceId else resLayoutLeftCieloResourceId
        val use = if (legacy != 0) legacy else cielo
        log(tagName, "AaUiHook: vertical rail resId -> ${if (use == legacy && legacy != 0) "legacy" else "cielo"}=$use (rhd=$isRightHandDrive, legacy=$legacy cielo=$cielo)")
        return use
    }

    // 竖屏底栏资源解析：**必须用 single-pane 的 short_portrait**。
    // sys_ui_layout_portrait 是双拼(content 容器内 50% guideline：上半地图 widget +
    // 下半 app)，会让镜像内容只占下半屏、上半被 AA 默认 Google Maps 占（实机已证）；
    // sys_ui_layout_short_portrait 无 50% 分屏，content 区直接 Bottom_toTopOf 底栏 →
    // 镜像内容全屏。优先级：legacy-short > cielo-short > legacy-std > cielo-std
    // （legacy 优先沿用 16.7 已证根因：cielo content 不让位；std 双拼仅极端兜底）。
    // 返回 0 表示无可用资源 → 调用方回退竖排栏（无 regression）。
    private fun resolvePortraitResId(): Int {
        val candidates = linkedMapOf(
            "legacy-short" to resLayoutShortPortraitResourceId,
            "cielo-short" to resLayoutShortPortraitCieloResourceId,
            "legacy-std" to resLayoutPortraitResourceId,
            "cielo-std" to resLayoutPortraitCieloResourceId,
        )
        val pick = candidates.entries.firstOrNull { it.value != 0 }
        log(tagName, "AaUiHook: portrait resId -> ${pick?.key ?: "none"}=${pick?.value ?: 0} (candidates=$candidates)")
        return pick?.value ?: 0
    }

    // 按 Enum.name() 在该枚举类里反查目标常量（AA 16.7 layoutType 是混淆枚举，
    // 类名不稳但常量名 STANDARD_VERTICAL_RAIL[_RTL] 跨版本稳定）。
    private fun findEnumConstantByName(enumClass: Class<*>, targetName: String): Any? {
        return runCatching {
            enumClass.enumConstants?.firstOrNull { (it as? Enum<*>)?.name == targetName }
        }.getOrNull()
    }

    // 一次性诊断打点：hookBefore 每帧都会调用，不能每次都 log（会刷屏），
    // 但首次命中各分支时各打一条，便于实机 grep 确认改写真的发生。
    @Volatile private var loggedIntDecision = false
    @Volatile private var loggedEnumDecision = false
    @Volatile private var loggedSkipDecision = false
    @Volatile private var loggedPortraitDecision = false
    @Volatile private var loggedNativeDecision = false

    private fun hookLayout(config: SharedPreferences) {
        val ctor = layoutInfoConstructor
        if (ctor == null) {
            log(tagName, "AaUiHook: layoutInfoConstructor unresolved, skip hookLayout")
            return
        }
        val closeLauncherDashboard = AADisplayConfig.CloseLauncherDashboard.get(config)
        runtimeCtx.hookAfter(ctor) { param -> log(tagName, param.thisObject.toString()) }
        runtimeCtx.hookBefore(ctor) { param ->
            try {
                if (param.args.size < 5) return@hookBefore
                val layoutTypeArg = param.args[3]

                if (!closeLauncherDashboard) {
                    if (layoutTypeArg is Int && layoutTypeArg in setOf(8, 9, 10)) {
                        return@hookBefore
                    }
                    if (layoutTypeArg is Enum<*> && shouldKeepLayoutTypeByName(layoutTypeArg.name)) {
                        return@hookBefore
                    }
                    if (param.args.size > 5 && param.args[5] is Boolean) {
                        bottomBarMode = !(param.args[5] as Boolean)
                    }
                    if (!loggedNativeDecision) {
                        loggedNativeDecision = true
                        log(
                            tagName,
                            "AaUiHook: layout keep(native, CloseLauncherDashboard=false) " +
                                "layoutType=$layoutTypeArg hasVerticalRail=${param.args.getOrNull(5)} " +
                                "bottomBarMode=$bottomBarMode"
                        )
                    }
                    return@hookBefore
                }

                when (layoutTypeArg) {
                    // 16.1 及更早：layoutType 是 int，3=左舵竖排栏 4=右舵竖排栏，8/9/10=cluster/auxiliary 跳过
                    is Int -> {
                        when (layoutTypeArg) {
                            8, 9, 10 -> return@hookBefore
                        }
                        val isRightHandDrive = param.args[4] as Boolean
                        bottomBarMode = false // int 路径=旧 AA(≤16.1)，竖排栏；竖屏底栏只走 16.7 enum 路径
                        param.args[0] = resolveVerticalRailResId(isRightHandDrive)
                        param.args[3] = if (isRightHandDrive) 4 else 3 // layoutType left:3 right:4
                        if (param.args.size > 5 && param.args[5] is Boolean) {
                            param.args[5] = true // hasVerticalRail
                        }
                        if (!loggedIntDecision) {
                            loggedIntDecision = true
                            log(tagName, "AaUiHook: layout rewrite(int) -> verticalRail rhd=$isRightHandDrive resId=${param.args[0]}")
                        }
                    }
                    // 16.7 cielo：layoutType 是混淆枚举，按 Enum.name() 换成 STANDARD_VERTICAL_RAIL[_RTL]。
                    // 之前误用 name.startsWith("STANDARD") 把 PORTRAIT_STANDARD(=ordinal 10) 这种
                    // 内容屏排除掉了，导致竖屏 DHU 拿不到竖排栏 —— 改为按 keep 名单反向判断。
                    is Enum<*> -> {
                        val name = layoutTypeArg.name
                        if (shouldKeepLayoutTypeByName(name)) {
                            if (!loggedSkipDecision) {
                                loggedSkipDecision = true
                                log(tagName, "AaUiHook: layout keep(enum) name=$name (cluster/auxiliary/unknown)")
                            }
                            return@hookBefore
                        }
                        // 竖屏车机：AA 自己判定为 PORTRAIT*（实测竖屏车机传 PORTRAIT_STANDARD，
                        // ordinal 10）。不改写成竖排栏，而是 enum+resId 一起改成 single-pane
                        // 的 PORTRAIT_SHORT + sys_ui_layout_short_portrait（content 向上让位 +
                        // 底部黑横条、镜像内容全屏）。**必须 enum 也改**：复刻竖排栏"enum 与
                        // resId 一起改"的成例——否则 AA 仍按双拼 PORTRAIT_STANDARD 分配出
                        // 第二个内容面塞默认 Google Maps（实机已证：只改 resId 时上半是 Maps）。
                        // portrait 资源不可用（更老 AA）才落到下面竖排栏逻辑（无 regression）。
                        // 横屏 AA 传 WIDESCREEN/CANONICAL 等，不进此分支 → 自动维持现状左竖
                        // 排栏（满足"横屏后期=左侧"）。
                        if (name.startsWith("PORTRAIT")) {
                            val portraitResId = resolvePortraitResId()
                            if (portraitResId != 0) {
                                param.args[0] = portraitResId
                                val shortEnum = findEnumConstantByName(layoutTypeArg.javaClass, ENUM_PORTRAIT_SHORT)
                                if (shortEnum != null) param.args[3] = shortEnum
                                bottomBarMode = true
                                if (!loggedPortraitDecision) {
                                    loggedPortraitDecision = true
                                    log(tagName, "AaUiHook: layout portrait(enum) $name -> ${if (shortEnum != null) ENUM_PORTRAIT_SHORT else "$name(keep,enum miss)"}, resId=$portraitResId (bottom bar, single-pane)")
                                }
                                return@hookBefore
                            }
                            log(tagName, "AaUiHook: portrait resId unavailable for $name, fallback to vertical rail")
                        }
                        val isRightHandDrive = param.args[4] as Boolean
                        val targetEnumName = if (isRightHandDrive) ENUM_VERTICAL_RAIL_RHD else ENUM_VERTICAL_RAIL_LHD
                        val targetEnum = findEnumConstantByName(layoutTypeArg.javaClass, targetEnumName)
                        if (targetEnum == null) {
                            log(tagName, "AaUiHook: enum $targetEnumName not found in ${layoutTypeArg.javaClass.name}, keep original (was $name)")
                            return@hookBefore
                        }
                        bottomBarMode = false // 横屏内容屏：竖排栏，facet bar 竖向排布
                        param.args[0] = resolveVerticalRailResId(isRightHandDrive)
                        param.args[3] = targetEnum
                        if (param.args.size > 5 && param.args[5] is Boolean) {
                            param.args[5] = true // hasVerticalRail
                        }
                        if (!loggedEnumDecision) {
                            loggedEnumDecision = true
                            log(tagName, "AaUiHook: layout rewrite(enum) $name -> $targetEnumName rhd=$isRightHandDrive resId=${param.args[0]}")
                        }
                    }
                    else -> {
                        log(tagName, "AaUiHook: unexpected layoutType arg type=${layoutTypeArg?.javaClass?.name}, skip")
                        return@hookBefore
                    }
                }
            } catch (e: Throwable) {
                log(tagName, "AaUiHook: hookLayout error", e)
            }
        }
    }

    private fun resolveLayoutInfoConstructor(ctx: XposedRuntimeContext, className: String): Constructor<*> {
        // New AA versions frequently change obfuscated ctor tails; keep only stable prefix checks.
        log(tagName, "AaUiHook: resolveLayoutInfoConstructor for $className")

        // strict A — AA 16.7 cielo：(int,int,int, <layoutType enum 非基本类型>, bool, bool,
        //            <carDisplayUiInfo 非基本类型>, bool, bool, bool) 共 10 参
        val strictMatch167 = runCatching {
            ctx.findConstructor(className) {
                parameterCount == 10
                    && parameterTypes[0] == Int::class.javaPrimitiveType
                    && parameterTypes[1] == Int::class.javaPrimitiveType
                    && parameterTypes[2] == Int::class.javaPrimitiveType
                    && !parameterTypes[3].isPrimitive            // layoutType: enum
                    && parameterTypes[4] == Boolean::class.javaPrimitiveType
                    && parameterTypes[5] == Boolean::class.javaPrimitiveType
                    && !parameterTypes[6].isPrimitive            // carDisplayUiInfo
                    && parameterTypes[7] == Boolean::class.javaPrimitiveType
                    && parameterTypes[8] == Boolean::class.javaPrimitiveType
                    && parameterTypes[9] == Boolean::class.javaPrimitiveType
            }
        }.getOrNull()
        if (strictMatch167 != null) {
            log(tagName, "AaUiHook: strict 16.7 ctor selected, paramCount=10")
            return strictMatch167
        }

        // strict B — AA 16.1 及更早：(int,int,int,int, bool, bool, ?, bool) 共 8 参
        val strictMatch161 = runCatching {
            ctx.findConstructor(className) {
                parameterCount == 8
                    && parameterTypes[0] == Int::class.javaPrimitiveType
                    && parameterTypes[1] == Int::class.javaPrimitiveType
                    && parameterTypes[2] == Int::class.javaPrimitiveType
                    && parameterTypes[3] == Int::class.javaPrimitiveType
                    && parameterTypes[4] == Boolean::class.javaPrimitiveType
                    && parameterTypes[5] == Boolean::class.javaPrimitiveType
                    && parameterTypes[7] == Boolean::class.javaPrimitiveType
            }
        }.getOrNull()
        if (strictMatch161 != null) {
            log(tagName, "AaUiHook: strict 16.1 ctor selected, paramCount=8")
            return strictMatch161
        }

        // fallback — 仅锁定最稳定的前缀 (int,int,int, layoutType, isRightHandDrive:bool)，
        // 不再要求 layoutType 是 int（16.7 已变 enum），挑参数最多的那个有参构造器。
        val clazz = ctx.loadClass(className)
        val fallback = clazz.declaredConstructors
            .filter { ctor ->
                val p = ctor.parameterTypes
                p.size >= 5
                    && p[0] == Int::class.javaPrimitiveType
                    && p[1] == Int::class.javaPrimitiveType
                    && p[2] == Int::class.javaPrimitiveType
                    && p[4] == Boolean::class.javaPrimitiveType
            }
            .maxByOrNull { it.parameterCount }
            ?: throw NoSuchMethodException("AaUiHook: not found compatible LayoutInfo constructor for $className")

        fallback.isAccessible = true
        log(tagName, "AaUiHook: fallback constructor selected, paramCount=${fallback.parameterCount}, arg3=${fallback.parameterTypes[3].name}")
        return fallback
    }

    private fun hookFacetBar(config: SharedPreferences) {
        val closeLauncherDashboard = AADisplayConfig.CloseLauncherDashboard.get(config)
        val autoOpen = AADisplayConfig.AutoOpen.get(config)
        runtimeCtx.hookAfter(runtimeCtx.findMethod(LayoutInflater::class.java) {
            name == "inflate"
            && parameterCount == 3
            && parameterTypes[0] == Int::class.javaPrimitiveType // resource
            && parameterTypes[1] == ViewGroup::class.java // root
            && parameterTypes[2] == Boolean::class.javaPrimitiveType // attachToRoot
        }) { param ->
            if (param.args[0] as Int !in resLayoutFacetBarIds) {
                return@hookAfter
            }
            log(tagName, "AaUiHook: facet bar inflate hit id=${param.args[0]}, injecting aa_facet_bar")
            try {
            val resultViewGroup = param.result as ViewGroup? ?: return@hookAfter //androidx.constraintlayout.widget.ConstraintLayout
            val ctx = (param.thisObject as LayoutInflater).context
            val ctx2 = CommonContextWrapper.createAppCompatContext(ctx)
            val layoutInflater = LayoutInflater.from(ctx2)
            val resultViewGroupParent = (resultViewGroup.parent as ViewGroup?)?.apply {
                removeView(resultViewGroup)
            }
            if(closeLauncherDashboard){
                resultViewGroup.findViewById<View>(resIdLauncherAndDashboardIconId)?.apply {
                    setOnClickFinallyListener {
                        performLongClick()
                    }
                }
            }
            val aaFacetBar = layoutInflater.inflate(R.layout.aa_facet_bar, resultViewGroupParent, false) as ConstraintLayout
            // 不强设 aaFacetBar 宽度：让它 match_parent 填满 AA legacy facet slot（窄黑 rail），
            // 图标按 ConstraintSet 在窄 slot 内正常排布（与升级前 16.1 一致）。R4 曾用主屏
            // 密度算的 px 强设宽度，与投屏 display 密度不符，把图标布局撑坏，已移除。
            if (autoOpen) {
                scheduleAutoOpen(aaFacetBar)
            }
            val initSplitActive = latestSplitFeatureActive ?: AADisplayConfig.PseudoSplitScreenEnabled.get(config)
            val initOrder = latestSysbarOrder ?: SysbarButtonOrder.fromConfig(AADisplayConfig.SysbarButtonOrder.get(config))
            val initGpsIndicatorEnabled = latestGpsIndicatorEnabled ?: AADisplayConfig.SysbarGpsIndicatorEnabled.get(config)
            val createBtnView: (resId: Int, block: View.() -> Unit) -> ImageView = { resId, block ->
                ImageView(ctx).apply {
                    id = View.generateViewId()
                    layoutParams = ConstraintLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    // 统一缩放：所有图标在各自 44dp 盒内 FIT_CENTER，视觉尺寸一致。
                    // 不硬设 px（遵守 16.7 教训：投屏 display 密度≠主屏）；图标统一用
                    // 标准 Material Icons（24dp 网格、字重一致），盒同 + glyph 同 → 看齐。
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(resId)
                    block(this)
                    aaFacetBar.addView(this)
                }
            }
            val topIds = arrayListOf(
                resIdStatusBarId,
                resIdLauncherAndDashboardIconContainerId,
                resIdAssistantIconContainerId
            )
            val homeBtn = createBtnView(R.drawable.ic_sysbar_home) {
                val intentClick = Intent().apply {
                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
                    putExtra(AABroadcastConst.EXTRA_ACTION, KeyEvent.KEYCODE_HOME)
                }
                setOnClickListener {
                    ctx.sendBroadcast(intentClick)
                }
                setPadding(0, 5, 0, 5)
            }
            val recentBtn = createBtnView(R.drawable.ic_sysbar_recent) {
                val intentClick = Intent().apply {
                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
                    putExtra(AABroadcastConst.EXTRA_ACTION, KeyEvent.KEYCODE_APP_SWITCH)
                }
                setOnClickListener {
                    ctx.sendBroadcast(intentClick)
                }
                setPadding(0, 5, 0, 5)
            }
            val backBtn = createBtnView(R.drawable.ic_sysbar_back) {
                val intentClick = Intent().apply {
                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
                    putExtra(AABroadcastConst.EXTRA_ACTION, KeyEvent.KEYCODE_BACK)
                }
                setOnClickListener {
                    ctx.sendBroadcast(intentClick)
                }
                setPadding(0, 5, 0, 5)
            }
            val splitBtn = createBtnView(
                if (latestSplitEnabled) R.drawable.ic_sysbar_fullscreen else R.drawable.ic_sysbar_split
            ) {
                val intentToggle = Intent().apply {
                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
                    putExtra(AABroadcastConst.EXTRA_ACTION, AABroadcastConst.SCREEN_ACTION_SPLIT_TOGGLE)
                }
                val intentSwap = Intent().apply {
                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
                    putExtra(AABroadcastConst.EXTRA_ACTION, AABroadcastConst.SCREEN_ACTION_SPLIT_SWAP)
                }
                setOnClickListener {
                    ctx.sendBroadcast(intentToggle)
                }
                setOnLongClickListener {
                    ctx.sendBroadcast(intentSwap)
                    true
                }
                setPadding(0, 5, 0, 5)
            }
            val buttonMap = mapOf(
                SysbarButton.HOME to homeBtn.id,
                SysbarButton.RECENT to recentBtn.id,
                SysbarButton.BACK to backBtn.id,
                SysbarButton.SPLIT to splitBtn.id,
            )
            val gpsIndicatorView = createBtnView(
                if (latestGpsCarActive) R.drawable.ic_sysbar_gps_car else R.drawable.ic_sysbar_gps_phone
            ) {
                isClickable = false
                isFocusable = false
                setPadding(0, 5, 0, 5)
            }
            val movedTopIds = ArrayList<Int>()
            topIds.forEach { vId ->
                val view = resultViewGroup.findViewById<View>(vId) ?: run {
                    log(tagName, "AaUiHook: container id=$vId not in this facet bar variant, skip")
                    return@forEach
                }
                (view.parent as ViewGroup?)?.apply {
                    removeView(view)
                }
                aaFacetBar.addView(view)
                if (vId == resIdAssistantIconContainerId) {
                    view.findViewById<View>(resIdAssistantIconId)?.let { assistantIconView ->
                        assistantIconRef = WeakReference(assistantIconView)
                        val existingListener = assistantIconView
                            .getObjectOrNull("mListenerInfo")
                            ?.getObjectOrNull("mOnClickListener") as? View.OnClickListener
                        if (existingListener != null && existingListener !is FinallyListener) {
                            assistantIconView.setOnOriClickListener(existingListener)
                        }
                        assistantIconView.setOnClickFinallyListener {
                            val target = VoiceControlPolicy.resolveVoiceAssistTarget(
                                targetConfig = AADisplayConfig.VoiceAssistTarget.get(config),
                                legacyShell = AADisplayConfig.VoiceAssistShell.get(config),
                            )
                            if (bypassAssistantHook.get() || target == VoiceAssistTarget.ANDROID_AUTO) {
                                assistantIconView.performOriClick()
                            } else {
                                ctx.sendBroadcast(Intent().apply {
                                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
                                    putExtra(AABroadcastConst.EXTRA_ACTION, KeyEvent.KEYCODE_SEARCH)
                                    putExtra(AABroadcastConst.EXTRA_SOURCE, "aa_dock_assistant")
                                })
                            }
                        }
                    }
                }
                movedTopIds.add(vId)
            }
//            val statusBarOverlayId = View(ctx).run {
//                id = View.generateViewId()
//                layoutParams = ConstraintLayout.LayoutParams(0, 0)
//                val intentClick = Intent().apply {
//                    action = AABroadcastConst.ACTION_SCREEN_CONTROL
//                    putExtra(AABroadcastConst.EXTRA_ACTION, KeyEvent.KEYCODE_POWER)
//                }
//                setOnClickListener {
//                    ctx.sendBroadcast(intentClick)
//                }
//                val statusBar = aaFacetBar.findViewById<ViewGroup>(resIdStatusBarId)
//                setOnLongClickListener {
//                    if(statusBar.childCount > 0){
//                        statusBar.getChildAt(0).performClick()
//                    }
//                    true
//                }
//                aaFacetBar.addView(this)
//                id
//            }
            val set = ConstraintSet()
            set.clone(aaFacetBar)
            // 间距按**投屏 ctx 密度**算 px（非 appContext，不违反 16.7 教训）。竖屏底栏
            // 分三档（用户调校结果）：左 3 图标间距 gapLeft；右侧 AA 控件间距 gapRight
            // （AA 控件自带内边距、显疏，故小于左）；两侧贴边 edgePx（= 原间距的一半）。
            val density = ctx.resources.displayMetrics.density
            val gapRight = (20 * density).toInt()   // 右 status/launcher/assistant 之间（用户嫌太远→收紧）
            val edgePx = (20 * density).toInt()     // 最左/最右图标距屏幕边（原 40 ÷2）
            if (bottomBarMode) {
                movedTopIds.forEachIndexed { index, vId ->
                    set.connect(vId, ConstraintSet.END, if(index == 0) ConstraintSet.PARENT_ID else topIds[index-1], if(index == 0) ConstraintSet.END else ConstraintSet.START, if(index == 0) edgePx else gapRight)
                    set.connect(vId, ConstraintSet.TOP, ConstraintSet.PARENT_ID, ConstraintSet.TOP, 0)
                    set.connect(vId, ConstraintSet.BOTTOM, ConstraintSet.PARENT_ID, ConstraintSet.BOTTOM, 0)
                }
            } else {
                movedTopIds.forEachIndexed { index, vId ->
                    set.connect(vId, ConstraintSet.TOP, if(index == 0) ConstraintSet.PARENT_ID else topIds[index-1], if(index == 0) ConstraintSet.TOP else ConstraintSet.BOTTOM, 0)
                    set.connect(vId, ConstraintSet.END, ConstraintSet.PARENT_ID, ConstraintSet.END, 0)
                    set.connect(vId, ConstraintSet.START, ConstraintSet.PARENT_ID, ConstraintSet.START, 0)
                }
            }
//            set.connect(statusBarOverlayId, ConstraintSet.BOTTOM, resIdStatusBarId, ConstraintSet.BOTTOM, 0)
//            set.connect(statusBarOverlayId, ConstraintSet.TOP, resIdStatusBarId, ConstraintSet.TOP, 0)
//            set.connect(statusBarOverlayId, ConstraintSet.END, resIdStatusBarId, ConstraintSet.END, 0)
//            set.connect(statusBarOverlayId, ConstraintSet.START, resIdStatusBarId, ConstraintSet.START, 0)
            set.applyTo(aaFacetBar)
            resultViewGroup.visibility = View.GONE
            aaFacetBar.addView(resultViewGroup)
            applySysbarButtonsConstraint(
                aaFacetBar = aaFacetBar,
                hiddenOriginalBar = resultViewGroup,
                buttonIds = buttonMap,
                splitBtn = splitBtn,
                gpsIndicatorView = gpsIndicatorView,
                isBottomBar = bottomBarMode,
                density = density,
                splitFeatureActive = initSplitActive,
                splitEnabled = latestSplitEnabled,
                order = initOrder,
                gpsIndicatorEnabled = initGpsIndicatorEnabled,
                gpsCarActive = latestGpsCarActive,
            )
            facetBarRefs = FacetBarRefs(
                aaFacetBar = WeakReference(aaFacetBar),
                hiddenOriginalBar = WeakReference(resultViewGroup),
                splitBtn = WeakReference(splitBtn),
                gpsIndicatorView = WeakReference(gpsIndicatorView),
                buttonIds = buttonMap,
                isBottomBar = bottomBarMode,
                density = density,
            )
            param.result = aaFacetBar
            log(tagName, "AaUiHook: aa_facet_bar injected ok (mode=${if (bottomBarMode) "bottom" else "vertical"}, topIds=${movedTopIds.size}, splitActive=$initSplitActive, order=${initOrder.configValue})")
            } catch (e: Throwable) {
                log(tagName, "AaUiHook: aa_facet_bar inject failed for id=${param.args[0]}, keep original", e)
            }
        }
    }

    private fun hookBaseClick() {
        try {
            runtimeCtx.hookBefore(runtimeCtx.findMethod(View::class.java) {
                name == "setOnLongClickListener"
                && parameterCount == 1
                && parameterTypes[0] == View.OnLongClickListener::class.java
            }, XposedInterface.PRIORITY_LOWEST) {
                val listener = it.args[0] as? View.OnLongClickListener ?: return@hookBefore
                if (listener is FinallyListener) return@hookBefore
                val view = it.thisObject as View
                if (!view.hasOnLongClickListeners() || (view.getObjectOrNull("mListenerInfo")?.getObjectOrNull("mOnLongClickListener") is FinallyListener).not()) {
                    return@hookBefore
                }
                view.setOnOriLongClickListener(listener)
                it.returnEarly(null)
            }
        } catch (e: Throwable) {
            log(tagName, "hook View.setOnLongClickListener", e)
        }
        try {
            runtimeCtx.hookBefore(runtimeCtx.findMethod(View::class.java) {
                name == "setOnClickListener"
                && parameterCount == 1
                && parameterTypes[0] == View.OnClickListener::class.java
            }, XposedInterface.PRIORITY_LOWEST) {
                val listener = it.args[0] as? View.OnClickListener ?: return@hookBefore
                if (listener is FinallyListener) return@hookBefore
                val view = it.thisObject as View
                if (!view.hasOnClickListeners() || (view.getObjectOrNull("mListenerInfo")?.getObjectOrNull("mOnClickListener") is FinallyListener).not()) {
                    return@hookBefore
                }
                view.setOnOriClickListener(listener)
                it.returnEarly(null)
            }
        } catch (e: Throwable) {
            log(tagName, "hook View.setOnClickListener", e)
        }
    }

    private fun hookRadius(config: SharedPreferences) {
        if(!AADisplayConfig.ForceRightAngle.get(config)){
            return
        }
        try{
            val decorationClass = runtimeCtx.loadClass("com.google.android.gms.car.ProjectionWindowDecorationParams")
            val ctor = ProjectionWindowDecorationResolver.selectConstructor(decorationClass.declaredConstructors.asIterable())
            if (ctor == null) {
                log(
                    tagName,
                    "ProjectionWindowDecorationParams: no matching constructor found (declared=${decorationClass.declaredConstructors.map { it.parameterCount }})",
                )
                return
            }
            runtimeCtx.hookBefore(ctor) { param ->
                param.args[ProjectionWindowDecorationResolver.CORNER_RADIUS_ARG_INDEX] = 0
            }
            log(tagName, "ProjectionWindowDecorationParams: hooked constructor with ${ctor.parameterCount} params")
        } catch (e: Throwable) {
            log(tagName, "ProjectionWindowDecorationParams", e)
        }
    }

    private fun resolveAutoOpenLauncher(bridge: DexKitBridge, ctx: XposedRuntimeContext): AutoOpenLauncher? {
        try {
            val serviceClass = ctx.loadClass("com.google.android.projection.gearhead.service.CarSystemUiControllerService")
            val selection = AutoOpenMethodResolver.select(serviceClass.declaredMethods.asIterable())
            if (selection.method != null) {
                log(tagName, "AaUiHook: resolved autoOpen startMethod=${selection.method.name} (${selection.reason}), candidates=${selection.candidates}")
                return AutoOpenLauncher.StaticMethod(selection.method)
            }
            log(tagName, "AaUiHook: autoOpen startMethod unresolved (${selection.reason}), intentCandidates=${selection.candidates}")
        } catch (e: Throwable) {
            log(tagName, "AaUiHook: CarSystemUiControllerService unavailable for autoOpen, trying ProjectionContext fallback", e)
        }

        return runCatching {
            val projectionClasses = bridge.findClass {
                matcher {
                    usingStrings {
                        add("GH.ProjectionContext", StringMatchType.Equals, false)
                        add("startCarActivity(intent:%s, activityOptions:%s)", StringMatchType.Equals, false)
                    }
                }
            }
            if (projectionClasses.size != 1) {
                log(tagName, "AaUiHook: autoOpen ProjectionContext class count=${projectionClasses.size}, skip")
                return@runCatching null
            }

            val projectionClassData = projectionClasses[0]
            val lifetimeMatcher = MethodMatcher().apply {
                returnType = "void"
                paramTypes("android.content.Intent")
                usingStrings {
                    add("Attempting to start %s out of lifetime. Doing nothing", StringMatchType.Equals, false)
                }
            }
            val preferredStartName = projectionClassData.methods
                .findMethod(FindMethod().matcher(lifetimeMatcher))
                .singleOrNull()
                ?.methodName

            val projectionClass = ctx.loadClass(projectionClassData.name)
            val selection = AutoOpenMethodResolver.selectProjectionContext(
                projectionContextClass = projectionClass,
                preferredStartMethodName = preferredStartName,
            )
            if (selection.singletonGetter != null && selection.startMethod != null) {
                lastAutoOpenProjectionClass = projectionClassData.name
                lastAutoOpenPreferredStartMethod = preferredStartName
                log(
                    tagName,
                    "AaUiHook: resolved autoOpen ProjectionContext=${projectionClassData.name} " +
                        "${selection.singletonGetter.name}().${selection.startMethod.name} (${selection.reason}), " +
                        "singletons=${selection.singletonCandidates}, starts=${selection.startCandidates}"
                )
                AutoOpenLauncher.ProjectionContextMethod(
                    className = projectionClassData.name,
                    singletonGetter = selection.singletonGetter,
                    startMethod = selection.startMethod,
                )
            } else {
                log(
                    tagName,
                    "AaUiHook: autoOpen ProjectionContext=${projectionClassData.name} unresolved (${selection.reason}), " +
                        "preferred=$preferredStartName, singletons=${selection.singletonCandidates}, starts=${selection.startCandidates}"
                )
                null
            }
        }.onFailure { e ->
            log(tagName, "AaUiHook: ProjectionContext fallback failed for autoOpen", e)
        }.getOrNull()
    }

    private fun scheduleAutoOpen(anchorView: View) {
        val launcher = autoOpenLauncher
        if (launcher == null) {
            log(tagName, "AaUiHook: autoOpen skipped (launcher unresolved)")
            return
        }
        val generation = autoOpenGeneration.incrementAndGet()
        val retryDelaysMs = longArrayOf(1000L, 2000L)
        anchorView.post {
            runMain {
                retryDelaysMs.forEachIndexed { index, waitMs ->
                    delay(waitMs)
                    if (autoOpenGeneration.get() != generation) {
                        return@runMain
                    }
                    val attempt = index + 1
                    try {
                        val intent = Intent().apply {
                            component = ComponentName(BuildConfig.APPLICATION_ID, AaActivityService::class.java.name)
                            putExtra("android.intent.extra.PACKAGE_NAME", BuildConfig.APPLICATION_ID)
                        }
                        launcher.launch(intent)
                        log(tagName, "AaUiHook: autoOpen invoked ${launcher.description} (attempt=$attempt/${retryDelaysMs.size})")
                    } catch (e: Throwable) {
                        log(tagName, "AaUiHook: autoOpen invoke ${launcher.description} failed (attempt=$attempt/${retryDelaysMs.size})", e)
                    }
                }
            }
        }
    }

    interface FinallyListener
    private fun interface OnClickFinallyListener: View.OnClickListener, FinallyListener
    private fun interface OnLongClickFinallyListener: View.OnLongClickListener, FinallyListener
    private fun View.setOnClickFinallyListener(l: OnClickFinallyListener) = this.setOnClickListener(l)
    private fun View.setOnLongClickFinallyListener(l: OnLongClickFinallyListener) = this.setOnLongClickListener(l)
    private fun View.setOnOriClickListener(l: View.OnClickListener) = this.setTag(R.id.ori_click_listener, l)
    private fun View.setOnOriLongClickListener(l: View.OnLongClickListener) = this.setTag(R.id.ori_long_click_listener, l)
    private fun View.performOriClick() {
        val clickListener = this.getTag(R.id.ori_click_listener) as View.OnClickListener? ?: return
        clickListener.onClick(this)
    }
    private fun View.performOriLongClick(): Boolean {
        val clickListener = this.getTag(R.id.ori_long_click_listener) as View.OnLongClickListener? ?: return false
        return clickListener.onLongClick(this)
    }
}
