package io.github.nitsuya.aa.display.ui.aa

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.Window
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import io.github.nitsuya.aa.display.nav.NavCaptureSource
import io.github.nitsuya.aa.display.nav.NavClusterCommandPolicy
import io.github.nitsuya.aa.display.nav.NavExcludedPackages
import io.github.nitsuya.aa.display.nav.NavIconHasher
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NavNotificationParser
import io.github.nitsuya.aa.display.nav.NavNotificationSnapshot
import io.github.nitsuya.aa.display.nav.NavVisualBannerDetector
import io.github.nitsuya.aa.display.nav.NormalizedRect
import io.github.nitsuya.aa.display.nav.OcrTextBox
import io.github.nitsuya.aa.display.service.NavAccessibilityService
import io.github.nitsuya.aa.display.util.ColumnPanelShape
import io.github.nitsuya.aa.display.util.PanelShapeStabilizerState
import io.github.nitsuya.aa.display.util.PhoneNavSubDisplayPolicy
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class NavVisualScreenAnalyzer(
    private val context: Context,
    private val windowProvider: () -> Window?,
    private val targetViewProvider: () -> View?,
    private val onPhoneNavColumnFrame: ((ByteArray?) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "AADisplay_NavVisual"
        private const val DEFAULT_POLL_INTERVAL_MS = NavClusterCommandPolicy.DEFAULT_POLL_INTERVAL_MS
        private const val ACCESSIBILITY_SUPPRESS_MS = 3_000L
        private const val MAX_CAPTURE_WIDTH = 960
        private const val SCAN_WIDTH = 320
        private const val OCR_TIMEOUT_MS = 2_000L
        private const val MAX_PHONE_BINDER_BYTES = 450_000
        private const val DEFAULT_MOVILINK_PKG = "jp.co.toyotaconnected.tlbsapp"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)
    private val phoneCopyInFlight = AtomicBoolean(false)
    private val versionCache = ConcurrentHashMap<String, Pair<Long?, String?>>()
    private val lock = Any()

    private var copyThread: HandlerThread? = null
    private var copyHandler: Handler? = null
    private var recognizer: TextRecognizer? = null
    private var reusableBmp: Bitmap? = null
    private var reusablePhoneColBmp: Bitmap? = null
    private var reusablePhoneMaskedBmp: Bitmap? = null
    private var reusableScanBmp: Bitmap? = null
    private var reusableScanPixels: IntArray? = null
    private var reusableSigRowPixels: IntArray? = null
    private var reusableSharpenSrc: IntArray? = null
    private var reusableSharpenDst: IntArray? = null
    private var reusableSharpenedBmp: Bitmap? = null
    private val reusableEncodeStream = ByteArrayOutputStream(64 * 1024)
    private val scanPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val scanDstRect = Rect()

    @Volatile
    private var running = false
    @Volatile
    private var phoneSubDisplayEnabled: Boolean = false
    @Volatile
    private var phoneSubDisplayMaskBg: Boolean = false
    @Volatile
    private var clusterRelayEnabled: Boolean = false
    @Volatile
    private var clusterStarted: Boolean = false
    @Volatile
    private var clusterNavActive: Boolean = false
    @Volatile
    private var clusterHasGuidance: Boolean = false
    @Volatile
    private var pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS
    private var consecutiveMisses = 0
    private var lastActivePkg: String? = null
    private var lastFingerprint: String? = null
    private var lastBannerPixelSignature: Long? = null
    private var cachedColumnWidthRatio: Float? = null
    private var lastBannerLeftRatio: Float? = null
    private var lastBannerTopRatio: Float? = null
    private var lastBannerRightRatio: Float? = null
    private var lastBannerBottomRatio: Float? = null
    private var panelShapeStabilizer = PanelShapeStabilizerState()
    private var cachedYahooRightLeftRatio: Float? = null
    private var cachedYahooTopCropRatio: Float? = null
    private var phoneColumnRightAligned: Boolean = false
    private var phoneNavActive = false
    private var lastPhoneFrameSignature: Long? = null
    private var lastFrameW: Int = 0
    private var lastFrameH: Int = 0
    private var lastNativeViewW: Int = 0
    private var lastNativeViewH: Int = 0
    private var lastLoggedDiagKey: String? = null
    private var lastLoggedA11yPanelSummary: String? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!running) return
            requestCapture()
            if (running) {
                mainHandler.postDelayed(this, pollIntervalMs)
            }
        }
    }

    fun setPollIntervalMs(intervalMs: Long) {
        val normalized = intervalMs.coerceIn(
            NavClusterCommandPolicy.MIN_POLL_INTERVAL_MS,
            NavClusterCommandPolicy.MAX_POLL_INTERVAL_MS,
        )
        if (pollIntervalMs == normalized) return
        pollIntervalMs = normalized
        if (running) {
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, normalized)
        }
    }

    private fun resetPhoneColumnCropCaches() {
        cachedColumnWidthRatio = null
        lastBannerLeftRatio = null
        lastBannerTopRatio = null
        lastBannerRightRatio = null
        lastBannerBottomRatio = null
        panelShapeStabilizer = PanelShapeStabilizerState()
        lastLoggedA11yPanelSummary = null
        cachedYahooRightLeftRatio = null
        cachedYahooTopCropRatio = null
        phoneColumnRightAligned = false
    }

    fun setPhoneSubDisplayEnabled(enabled: Boolean) {
        phoneSubDisplayEnabled = enabled
        if (!enabled) {
            resetPhoneColumnCropCaches()
            clearPhoneNavSubDisplayIfActive()
        }
    }

    fun setPhoneSubDisplayMaskBg(enabled: Boolean) {
        if (phoneSubDisplayMaskBg == enabled) return
        phoneSubDisplayMaskBg = enabled
        panelShapeStabilizer = PanelShapeStabilizerState()
        lastPhoneFrameSignature = null
    }

    fun updateClusterNavState(
        relayEnabled: Boolean,
        clusterStarted: Boolean,
        navActiveOnCluster: Boolean,
        hasGuidance: Boolean,
    ) {
        this.clusterRelayEnabled = relayEnabled
        this.clusterStarted = clusterStarted
        this.clusterNavActive = navActiveOnCluster
        this.clusterHasGuidance = hasGuidance
        val allowed = isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = lastActivePkg != null)
        if (!allowed) {
            resetPhoneColumnCropCaches()
            clearPhoneNavSubDisplayIfActive()
        } else if (!phoneNavActive && running && phoneSubDisplayEnabled) {
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.post(pollRunnable)
        }
    }

    private fun isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance: Boolean): Boolean =
        PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
            featureEnabled = phoneSubDisplayEnabled,
            clusterRelayEnabled = clusterRelayEnabled,
            clusterStarted = clusterStarted,
            navActiveOnCluster = clusterNavActive,
            hasClusterGuidance = clusterHasGuidance,
            hasVerifiedVisualGuidance = hasVerifiedVisualGuidance,
        )

    private fun clearPhoneNavSubDisplayIfActive() {
        val wasActive = phoneNavActive
        phoneNavActive = false
        lastPhoneFrameSignature = null
        if (wasActive) {
            onPhoneNavColumnFrame?.invoke(null)
        }
    }

    fun start() {
        synchronized(lock) {
            if (running) return
            running = true
            consecutiveMisses = 0
            if (copyThread == null || copyThread?.isAlive != true) {
                val thread = HandlerThread("NavPixelCopy").apply {
                    isDaemon = true
                    start()
                }
                copyThread = thread
                copyHandler = Handler(thread.looper)
            }
            if (recognizer == null) {
                recognizer = TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            }
        }
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.postDelayed(pollRunnable, pollIntervalMs)
    }

    fun stop() {
        val prevPkg: String?
        synchronized(lock) {
            if (!running && copyThread == null && recognizer == null && reusableBmp == null && reusablePhoneColBmp == null && reusablePhoneMaskedBmp == null) return
            running = false
            mainHandler.removeCallbacks(pollRunnable)
            prevPkg = lastActivePkg
            lastActivePkg = null
            lastFingerprint = null
            lastBannerPixelSignature = null
            lastFrameW = 0
            lastFrameH = 0
            lastNativeViewW = 0
            lastNativeViewH = 0
            lastLoggedDiagKey = null
            lastLoggedA11yPanelSummary = null
            consecutiveMisses = 0
            NavNotificationBus.lastVisualDiag = "-"
            runCatching { recognizer?.close() }
            recognizer = null
            runCatching { reusableBmp?.takeIf { !it.isRecycled }?.recycle() }
            reusableBmp = null
            runCatching { reusablePhoneColBmp?.takeIf { !it.isRecycled }?.recycle() }
            reusablePhoneColBmp = null
            runCatching { reusablePhoneMaskedBmp?.takeIf { !it.isRecycled }?.recycle() }
            reusablePhoneMaskedBmp = null
            runCatching { reusableScanBmp?.takeIf { !it.isRecycled }?.recycle() }
            reusableScanBmp = null
            runCatching { reusableSharpenedBmp?.takeIf { !it.isRecycled }?.recycle() }
            reusableSharpenedBmp = null
            reusableScanPixels = null
            reusableSigRowPixels = null
            reusableSharpenSrc = null
            reusableSharpenDst = null
            reusableEncodeStream.reset()
            copyHandler = null
            runCatching { copyThread?.quitSafely() }
            copyThread = null
        }
        inFlight.set(false)
        phoneCopyInFlight.set(false)
        resetPhoneColumnCropCaches()
        clearPhoneNavSubDisplayIfActive()
        if (prevPkg != null) {
            NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
        }
    }

    fun captureSingleFrame(onResult: (Bitmap?, Int, Int) -> Unit) {
        val window = windowProvider()
        val view = targetViewProvider()
        if (window == null || view == null || !view.isAttachedToWindow || view.width <= 0 || view.height <= 0) {
            onResult(null, 0, 0)
            return
        }
        val handler = ensureCopyHandler()
        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val srcRect = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
        val capW = minOf(MAX_CAPTURE_WIDTH, view.width).coerceAtLeast(1)
        val capH = (view.height.toFloat() * capW.toFloat() / view.width.toFloat()).roundToInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(capW, capH, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(
                window,
                srcRect,
                bmp,
                { copyResult ->
                    if (copyResult == PixelCopy.SUCCESS) {
                        onResult(bmp, capW, capH)
                    } else {
                        bmp.recycle()
                        onResult(null, 0, 0)
                    }
                },
                handler,
            )
        }.onFailure { e ->
            Log.w(TAG, "captureSingleFrame PixelCopy failed", e)
            if (!bmp.isRecycled) bmp.recycle()
            onResult(null, 0, 0)
        }
    }

    fun recognizeTextBoxes(bitmap: Bitmap): List<OcrTextBox> {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return emptyList()
        return runCatching {
            val image = InputImage.fromBitmap(bitmap, 0)
            val task = getOrCreateRecognizer().process(image)
            val result = Tasks.await(task, OCR_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            val boxes = ArrayList<OcrTextBox>()
            for (block in result.textBlocks) {
                for (line in block.lines) {
                    val rect = line.boundingBox ?: continue
                    val lineText = line.text.trim()
                    if (lineText.isEmpty()) continue
                    boxes.add(
                        OcrTextBox(
                            text = lineText,
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                        )
                    )
                }
            }
            boxes
        }.getOrElse { e ->
            Log.w(TAG, "recognizeTextBoxes failed", e)
            emptyList()
        }
    }

    private fun ensureCopyHandler(): Handler {
        synchronized(lock) {
            val existing = copyHandler
            if (existing != null && copyThread?.isAlive == true) return existing
            val thread = HandlerThread("NavPixelCopy").apply {
                isDaemon = true
                start()
            }
            copyThread = thread
            return Handler(thread.looper).also { copyHandler = it }
        }
    }

    private fun getOrCreateRecognizer(): TextRecognizer {
        synchronized(lock) {
            recognizer?.let { return it }
            return TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                .also { recognizer = it }
        }
    }

    private fun obtainReusableBitmap(width: Int, height: Int): Bitmap {
        synchronized(lock) {
            val existing = reusableBmp
            if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
                return existing
            }
            existing?.takeIf { !it.isRecycled }?.recycle()
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                reusableBmp = it
            }
        }
    }

    private fun obtainReusablePhoneColBitmap(width: Int, height: Int): Bitmap {
        synchronized(lock) {
            val existing = reusablePhoneColBmp
            if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
                return existing
            }
            existing?.takeIf { !it.isRecycled }?.recycle()
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                reusablePhoneColBmp = it
            }
        }
    }

    private fun obtainReusablePhoneMaskedBitmap(width: Int, height: Int): Bitmap {
        synchronized(lock) {
            val existing = reusablePhoneMaskedBmp
            if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
                return existing
            }
            existing?.takeIf { !it.isRecycled }?.recycle()
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                reusablePhoneMaskedBmp = it
            }
        }
    }

    private fun obtainReusableScanBitmap(width: Int, height: Int): Bitmap {
        synchronized(lock) {
            val existing = reusableScanBmp
            if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
                return existing
            }
            existing?.takeIf { !it.isRecycled }?.recycle()
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                reusableScanBmp = it
            }
        }
    }

    private fun obtainReusableScanPixels(size: Int): IntArray {
        val existing = reusableScanPixels
        if (existing != null && existing.size == size) return existing
        return IntArray(size).also { reusableScanPixels = it }
    }

    private fun obtainReusableSigRowPixels(width: Int): IntArray {
        val existing = reusableSigRowPixels
        if (existing != null && existing.size >= width) return existing
        return IntArray(width).also { reusableSigRowPixels = it }
    }

    private fun obtainReusableSharpenedBitmap(width: Int, height: Int): Bitmap {
        synchronized(lock) {
            val existing = reusableSharpenedBmp
            if (existing != null && !existing.isRecycled && existing.width == width && existing.height == height) {
                return existing
            }
            existing?.takeIf { !it.isRecycled }?.recycle()
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                reusableSharpenedBmp = it
            }
        }
    }

    private fun applySenderSideSharpen(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 3 || h < 3) return src
        val total = w * h
        val srcBuf = reusableSharpenSrc?.takeIf { it.size == total }
            ?: IntArray(total).also { reusableSharpenSrc = it }
        val dstBuf = reusableSharpenDst?.takeIf { it.size == total }
            ?: IntArray(total).also { reusableSharpenDst = it }
        src.getPixels(srcBuf, 0, w, 0, 0, w, h)
        if (!PhoneNavSubDisplayPolicy.applyMildSharpenInto(srcBuf, dstBuf, w, h)) {
            return src
        }
        val outBmp = obtainReusableSharpenedBitmap(w, h)
        outBmp.setPixels(dstBuf, 0, w, 0, 0, w, h)
        return outBmp
    }

    private fun requestCapture() {
        val needCluster = NavNotificationBus.isActive()
        val needPhoneSub = phoneSubDisplayEnabled
        if (!running || (!needCluster && !needPhoneSub)) {
            NavNotificationBus.lastVisualDiag = "IDLE"
            return
        }
        if (NavExcludedPackages.isExcluded(NavNotificationBus.lastForegroundPackage)) {
            clearExcludedVisualState()
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        val accessibilitySuppressed = !NavVisualBannerDetector.prefersVisualTopBanner(NavNotificationBus.lastForegroundPackage) &&
            nowElapsed - NavNotificationBus.lastAccessibilityDispatchElapsedMs < ACCESSIBILITY_SUPPRESS_MS
        if (accessibilitySuppressed && !needPhoneSub) {
            NavNotificationBus.lastVisualDiag = "ACC_OK"
            return
        }
        val skipOcr = accessibilitySuppressed
        if (!inFlight.compareAndSet(false, true)) return

        val window = windowProvider()
        val view = targetViewProvider()
        val handler = synchronized(lock) { copyHandler }
        if (window == null || view == null || handler == null || !view.isAttachedToWindow || view.width <= 0 || view.height <= 0) {
            NavNotificationBus.lastVisualDiag = "NO_WIN"
            inFlight.set(false)
            return
        }

        val loc = IntArray(2)
        view.getLocationInWindow(loc)
        val srcRect = Rect(loc[0], loc[1], loc[0] + view.width, loc[1] + view.height)
        val capW = minOf(MAX_CAPTURE_WIDTH, view.width).coerceAtLeast(1)
        val capH = (view.height.toFloat() * capW.toFloat() / view.width.toFloat()).roundToInt().coerceAtLeast(1)
        val bmp = obtainReusableBitmap(capW, capH)

        runCatching {
            PixelCopy.request(
                window,
                srcRect,
                bmp,
                { copyResult ->
                    try {
                        if (copyResult == PixelCopy.SUCCESS) {
                            analyzeBitmap(bmp, skipOcr = skipOcr, window = window, viewSrcRect = srcRect)
                        } else {
                            setVisualDiag("PC_ERR:$copyResult", bmp.width, bmp.height)
                        }
                    } finally {
                        inFlight.set(false)
                    }
                },
                handler,
            )
        }.onFailure { e ->
            Log.w(TAG, "PixelCopy.request failed", e)
            setVisualDiag("PC_EX:${e.javaClass.simpleName}")
            inFlight.set(false)
        }
    }

    private fun setVisualDiag(diag: String, fw: Int = lastFrameW, fh: Int = lastFrameH) {
        NavNotificationBus.lastVisualDiag = diag
        val key = diag.substringBefore(':').substringBefore(' ')
        if (key != lastLoggedDiagKey) {
            lastLoggedDiagKey = key
            Log.i(TAG, "visual diag -> $key (${fw}x${fh})")
        }
    }

    private fun clearExcludedVisualState() {
        val prevPkg = lastActivePkg
        lastActivePkg = null
        lastFingerprint = null
        lastBannerPixelSignature = null
        consecutiveMisses = 0
        resetPhoneColumnCropCaches()
        clearPhoneNavSubDisplayIfActive()
        if (prevPkg != null) {
            lastLoggedDiagKey = null
            NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
        }
        setVisualDiag("EXCLUDED")
    }

    private fun analyzeBitmap(
        frame: Bitmap,
        skipOcr: Boolean = false,
        window: Window? = null,
        viewSrcRect: Rect? = null,
    ) {
        try {
            if (!running || (!NavNotificationBus.isActive() && !phoneSubDisplayEnabled)) {
                NavNotificationBus.lastVisualDiag = "IDLE"
                return
            }
            if (NavExcludedPackages.isExcluded(NavNotificationBus.lastForegroundPackage)) {
                clearExcludedVisualState()
                return
            }

            val fw = frame.width
            val fh = frame.height
            if (fw <= 0 || fh <= 0 || frame.isRecycled) {
                setVisualDiag("NO_BMP", fw, fh)
                return
            }
            val nativeViewW = viewSrcRect?.width() ?: 0
            val nativeViewH = viewSrcRect?.height() ?: 0
            val nativeChanged = viewSrcRect != null && (nativeViewW != lastNativeViewW || nativeViewH != lastNativeViewH)
            if (fw != lastFrameW || fh != lastFrameH || nativeChanged) {
                lastFrameW = fw
                lastFrameH = fh
                if (viewSrcRect != null) {
                    lastNativeViewW = nativeViewW
                    lastNativeViewH = nativeViewH
                }
                lastBannerPixelSignature = null
                lastPhoneFrameSignature = null
                resetPhoneColumnCropCaches()
            }

            val scanW = minOf(SCAN_WIDTH, fw).coerceAtLeast(1)
            val scanH = (fh.toFloat() * scanW.toFloat() / fw.toFloat()).roundToInt().coerceAtLeast(1)

            val scanBmp = obtainReusableScanBitmap(scanW, scanH)
            scanDstRect.set(0, 0, scanW, scanH)
            Canvas(scanBmp).drawBitmap(frame, null, scanDstRect, scanPaint)
            val scanPixels = obtainReusableScanPixels(scanW * scanH)
            scanBmp.getPixels(scanPixels, 0, scanW, 0, 0, scanW, scanH)

            val fgPkg = NavNotificationBus.lastForegroundPackage?.takeIf { it.isNotBlank() }
            if (NavVisualBannerDetector.prefersVisualTopBanner(fgPkg)) {
                analyzeYahooTopBanner(
                    frame = frame,
                    scanPixels = scanPixels,
                    scanW = scanW,
                    scanH = scanH,
                    pkg = fgPkg!!,
                    skipOcr = skipOcr,
                    window = window,
                    viewSrcRect = viewSrcRect,
                )
                return
            }
            if (fgPkg == null) {
                val detectedYahoo = NavVisualBannerDetector.detectYahooTopBanner(scanPixels, scanW, scanH)
                if (detectedYahoo != null) {
                    analyzeYahooTopBanner(
                        frame = frame,
                        scanPixels = scanPixels,
                        scanW = scanW,
                        scanH = scanH,
                        pkg = NavVisualBannerDetector.PKG_YAHOO_CARNAVI,
                        skipOcr = skipOcr,
                        window = window,
                        viewSrcRect = viewSrcRect,
                        preDetected = detectedYahoo,
                    )
                    return
                }
            }

            val banners = NavVisualBannerDetector.detectBlueBanners(scanPixels, scanW, scanH, maxCandidates = 3)
            if (banners.isEmpty()) {
                consecutiveMisses++
                if (consecutiveMisses >= 3) {
                    lastActivePkg?.let { prevPkg ->
                        NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                    }
                    lastActivePkg = null
                    lastFingerprint = null
                    lastBannerPixelSignature = null
                    resetPhoneColumnCropCaches()
                    clearPhoneNavSubDisplayIfActive()
                } else if (phoneNavActive) {
                    if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = lastActivePkg != null)) {
                        if (phoneColumnRightAligned) {
                            emitYahooPhoneNavColumnIfEnabled(frame, barBounds = null, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                        } else {
                            emitPhoneNavColumnIfEnabled(frame, bannerBounds = null, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                        }
                    } else {
                        clearPhoneNavSubDisplayIfActive()
                    }
                }
                setVisualDiag("NO_BANNER", fw, fh)
                return
            }

            if (skipOcr) {
                if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = true)) {
                    emitPhoneNavColumnIfEnabled(frame, banners[0].bounds, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                } else {
                    clearPhoneNavSubDisplayIfActive()
                }
                return
            }

            var lastFailureDiag = "NO_BANNER_CROP"
            var firstBannerSig: Long? = null
            for ((candidateIdx, banner) in banners.withIndex()) {
                val rawBannerCrop = cropNormalized(frame, banner.bounds)
                if (rawBannerCrop == null) {
                    lastFailureDiag = "NO_BANNER_CROP"
                    continue
                }

                val rawW = rawBannerCrop.width
                val rawH = rawBannerCrop.height
                val rawPixels = IntArray(rawW * rawH)
                rawBannerCrop.getPixels(rawPixels, 0, rawW, 0, 0, rawW, rawH)
                val trimmed = NavVisualBannerDetector.trimBannerBounds(rawPixels, rawW, rawH)
                if (trimmed == null) {
                    if (!rawBannerCrop.isRecycled) rawBannerCrop.recycle()
                    lastFailureDiag = "NO_BANNER_TRIM"
                    continue
                }

                val bannerCrop: Bitmap
                val bannerPixels: IntArray
                if (trimmed.left == 0 && trimmed.top == 0 && trimmed.right == rawW && trimmed.bottom == rawH) {
                    bannerCrop = rawBannerCrop
                    bannerPixels = rawPixels
                } else {
                    bannerCrop = Bitmap.createBitmap(
                        rawBannerCrop,
                        trimmed.left,
                        trimmed.top,
                        trimmed.right - trimmed.left,
                        trimmed.bottom - trimmed.top,
                    )
                    if (!rawBannerCrop.isRecycled) rawBannerCrop.recycle()
                    bannerPixels = IntArray(bannerCrop.width * bannerCrop.height)
                    bannerCrop.getPixels(bannerPixels, 0, bannerCrop.width, 0, 0, bannerCrop.width, bannerCrop.height)
                }

                var arrowCrop: Bitmap? = null
                var textCrop: Bitmap? = null
                var ocrInputBmp: Bitmap? = null
                var arrowIconBitmap: Bitmap? = null
                var shouldContinue = false
                try {
                    val cw = bannerCrop.width
                    val ch = bannerCrop.height
                    val bannerSig = computeBannerPixelSignature(bannerPixels, cw, ch)
                    if (candidateIdx == 0) {
                        firstBannerSig = bannerSig
                        if (bannerSig == lastBannerPixelSignature && lastActivePkg != null) {
                            consecutiveMisses = 0
                            if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = true)) {
                                emitPhoneNavColumnIfEnabled(frame, banner.bounds, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                            } else {
                                clearPhoneNavSubDisplayIfActive()
                            }
                            return
                        }
                    }

                    val splitX = NavVisualBannerDetector.findArrowTextSplitX(bannerPixels, cw, ch)
                        .coerceIn(4, (cw - 4).coerceAtLeast(4))
                    val vPad = (ch * 0.03f).roundToInt().coerceIn(0, (ch / 6).coerceAtLeast(0))
                    val textH = (ch - vPad * 2).coerceAtLeast(4)

                    arrowCrop = Bitmap.createBitmap(bannerCrop, 0, 0, splitX, ch)
                    textCrop = Bitmap.createBitmap(bannerCrop, splitX, vPad, (cw - splitX).coerceAtLeast(4), textH)

                    val aw = arrowCrop.width
                    val ah = arrowCrop.height
                    val aPixels = IntArray(aw * ah)
                    arrowCrop.getPixels(aPixels, 0, aw, 0, 0, aw, ah)
                    arrowIconBitmap = buildClusterArrowIcon(aPixels, aw, ah)
                    val arrowAnalysis = NavVisualBannerDetector.analyzeArrow(aPixels, aw, ah)

                    val tw = textCrop.width
                    val th = textCrop.height
                    val tPixels = IntArray(tw * th)
                    textCrop.getPixels(tPixels, 0, tw, 0, 0, tw, th)
                    val (ocrBmp, shouldRecycleOcr) = buildOcrInputBitmap(textCrop, tPixels, tw, th)
                    if (shouldRecycleOcr) ocrInputBmp = ocrBmp

                    val ocrClient = getOrCreateRecognizer()
                    val rawOcr = runCatching {
                        val result = Tasks.await(
                            ocrClient.process(InputImage.fromBitmap(ocrBmp, 0)),
                            OCR_TIMEOUT_MS,
                            TimeUnit.MILLISECONDS,
                        )
                        result.text
                    }.onFailure { e ->
                        Log.w(TAG, "ML Kit OCR failed", e)
                    }.getOrNull().orEmpty()

                    val (cleanedTitle, cleanedRoad) = NavVisualBannerDetector.cleanBannerOcrText(rawOcr)
                    if (cleanedTitle.isBlank()) {
                        lastFailureDiag = "OCR_EMPTY"
                        arrowIconBitmap?.recycle()
                        shouldContinue = true
                    } else {
                        val hasNavSignal = NavNotificationParser.parseDistance(cleanedTitle) != null ||
                            NavNotificationParser.parseTurnFromText(rawOcr) != null
                        if (!hasNavSignal && (banner.bounds.top > 0.35f || candidateIdx < banners.lastIndex)) {
                            lastFailureDiag = "OCR_NO_NAV"
                            arrowIconBitmap?.recycle()
                            shouldContinue = true
                        } else {
                            val pkg = NavNotificationBus.lastForegroundPackage?.takeIf { it.isNotBlank() }
                                ?: DEFAULT_MOVILINK_PKG
                            if (NavExcludedPackages.isExcluded(pkg)) {
                                clearExcludedVisualState()
                                arrowIconBitmap?.recycle()
                                return
                            }
                            val (resolvedCode, resolvedName) = resolvePackageVersion(pkg)
                            val rawSingleLine = rawOcr.replace(Regex("""\s+"""), " ").trim().takeIf { it.isNotBlank() }
                            val previewBase64 = if (NavNotificationBus.captureEnabled && arrowIconBitmap != null) {
                                NavIconHasher.encodePreviewPngBase64(arrowIconBitmap)
                            } else {
                                null
                            }

                            val snapshot = NavNotificationSnapshot(
                                packageName = pkg,
                                appVersionCode = resolvedCode,
                                appVersionName = resolvedName,
                                notificationKey = "vis:$pkg",
                                title = cleanedTitle,
                                text = cleanedRoad,
                                subText = null,
                                bigText = rawSingleLine,
                                isOngoing = true,
                                iconHash = arrowAnalysis?.dHashHex,
                                hasIcon = arrowAnalysis != null,
                                postedAtMs = System.currentTimeMillis(),
                                visualTurnHint = arrowAnalysis?.turnSpec,
                                captureSource = NavCaptureSource.VISUAL,
                                visualBannerBounds = banner.bounds,
                                visualSplitRatio = splitX.toFloat() / cw.toFloat(),
                                iconPreviewPngBase64 = previewBase64,
                            )

                            val turnLabel = arrowAnalysis?.turnSpec?.debugLabel() ?: "-"
                            setVisualDiag("OK:$turnLabel ${cleanedTitle.take(18)}", fw, fh)
                            consecutiveMisses = 0
                            lastBannerPixelSignature = if (candidateIdx == 0) bannerSig else null

                            val fingerprint = "$pkg|$cleanedTitle|$cleanedRoad|${arrowAnalysis?.dHashHex}|${arrowAnalysis?.turnSpec}"
                            if (fingerprint == lastFingerprint) {
                                arrowIconBitmap?.recycle()
                            } else {
                                val prevPkg = lastActivePkg
                                if (prevPkg != null && prevPkg != pkg) {
                                    NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                                }
                                lastActivePkg = pkg
                                lastFingerprint = fingerprint

                                if (NavNotificationBus.hasListeners()) {
                                    NavNotificationBus.dispatchPosted(snapshot, arrowIconBitmap)
                                } else {
                                    NavNotificationBus.recordStandaloneSampleIfNeeded(context, snapshot)
                                    arrowIconBitmap?.recycle()
                                }
                            }

                            if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = true)) {
                                emitPhoneNavColumnIfEnabled(frame, banner.bounds, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                            } else {
                                clearPhoneNavSubDisplayIfActive()
                            }
                            return
                        }
                    }
                } finally {
                    if (ocrInputBmp != null && !ocrInputBmp!!.isRecycled) ocrInputBmp!!.recycle()
                    if (arrowCrop != null && !arrowCrop.isRecycled) arrowCrop.recycle()
                    if (textCrop != null && !textCrop.isRecycled) textCrop.recycle()
                    if (!bannerCrop.isRecycled) bannerCrop.recycle()
                }
                if (!shouldContinue) return
            }

            consecutiveMisses++
            if (consecutiveMisses >= 3) {
                lastActivePkg?.let { prevPkg ->
                    NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                }
                lastActivePkg = null
                lastFingerprint = null
                lastBannerPixelSignature = null
                resetPhoneColumnCropCaches()
                clearPhoneNavSubDisplayIfActive()
            } else if (!isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = lastActivePkg != null)) {
                clearPhoneNavSubDisplayIfActive()
            }
            lastBannerPixelSignature = if (lastFailureDiag == "OCR_NO_NAV" && banners.size == 1 && lastActivePkg == null) {
                firstBannerSig
            } else {
                null
            }
            setVisualDiag(lastFailureDiag, fw, fh)
        } catch (t: Throwable) {
            Log.w(TAG, "analyzeBitmap failed", t)
            setVisualDiag("ERR:${t.javaClass.simpleName}")
        }
    }

    private fun resolveRefinedColumnRightRatio(
        frameW: Int,
        frameH: Int,
        bannerBounds: NormalizedRect?,
        scanPixels: IntArray?,
        scanW: Int,
        scanH: Int,
    ): Float? {
        if (bannerBounds == null || frameW <= frameH || scanPixels == null) return null
        if (bannerBounds.left > 0.15f || bannerBounds.right !in 0.12f..0.60f) return null
        return PhoneNavSubDisplayPolicy.detectGuidanceWindowRightRatio(
            pixels = scanPixels,
            width = scanW,
            height = scanH,
            bannerRightRatio = bannerBounds.right,
        )
    }

    private fun updateCachedColumnWidthRatio(
        frameW: Int,
        frameH: Int,
        bounds: NormalizedRect,
        refinedRightRatio: Float? = null,
    ) {
        if (frameW > frameH && bounds.left <= 0.15f && bounds.right in 0.12f..0.60f) {
            cachedColumnWidthRatio = (refinedRightRatio ?: (bounds.right + PhoneNavSubDisplayPolicy.COLUMN_RIGHT_MARGIN_RATIO))
                .coerceIn(
                    PhoneNavSubDisplayPolicy.MIN_LANDSCAPE_COLUMN_WIDTH_RATIO,
                    PhoneNavSubDisplayPolicy.MAX_LANDSCAPE_COLUMN_WIDTH_RATIO,
                )
        }
    }

    private fun emitPhoneNavColumnIfEnabled(
        frame: Bitmap,
        bannerBounds: NormalizedRect?,
        scanPixels: IntArray? = null,
        scanW: Int = 0,
        scanH: Int = 0,
        window: Window? = null,
        viewSrcRect: Rect? = null,
    ) {
        if (!phoneSubDisplayEnabled || onPhoneNavColumnFrame == null) return
        phoneColumnRightAligned = false
        // Lock the acquired column width after initial detection; only re-acquire after
        // resolution changes (which reset cachedColumnWidthRatio) or navigation restarts.
        if (cachedColumnWidthRatio == null && bannerBounds != null) {
            val refinedRightRatio = resolveRefinedColumnRightRatio(
                frameW = frame.width,
                frameH = frame.height,
                bannerBounds = bannerBounds,
                scanPixels = scanPixels,
                scanW = scanW,
                scanH = scanH,
            )
            updateCachedColumnWidthRatio(frame.width, frame.height, bannerBounds, refinedRightRatio)
        }

        if (bannerBounds != null) {
            lastBannerLeftRatio = bannerBounds.left
            lastBannerTopRatio = bannerBounds.top
            lastBannerRightRatio = bannerBounds.right
            lastBannerBottomRatio = bannerBounds.bottom
        }
        val rightRatio = if (frame.width <= frame.height) {
            1.0f
        } else {
            cachedColumnWidthRatio ?: PhoneNavSubDisplayPolicy.DEFAULT_LANDSCAPE_COLUMN_WIDTH_RATIO
        }
        val panelShapes: List<ColumnPanelShape>? = if (phoneSubDisplayMaskBg && frame.width > frame.height) {
            val a11yCapture = NavAccessibilityService.captureLeftColumnPanelNodes(NavNotificationBus.targetDisplayId)
            val a11yShapes = if (a11yCapture != null) {
                val (rootBounds, uiNodes) = a11yCapture
                PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
                    rootLeft = rootBounds.left,
                    rootTop = rootBounds.top,
                    rootWidth = rootBounds.width(),
                    rootHeight = rootBounds.height(),
                    columnRightRatio = rightRatio,
                    nodes = uiNodes,
                    bannerTopRatio = bannerBounds?.top ?: lastBannerTopRatio,
                    bannerBottomRatio = bannerBounds?.bottom ?: lastBannerBottomRatio,
                )
            } else {
                null
            }
            if (a11yShapes != null) {
                val summary = "a11y:${a11yShapes.size}:" + a11yShapes.joinToString(",") {
                    "${(it.topRatio * 100).roundToInt()}-${(it.bottomRatio * 100).roundToInt()}${if (it.isPill) "P" else ""}"
                }
                if (summary != lastLoggedA11yPanelSummary) {
                    lastLoggedA11yPanelSummary = summary
                    Log.i(TAG, "phone sub-display mask -> $summary")
                }
                panelShapeStabilizer = PanelShapeStabilizerState()
                a11yShapes
            } else if (scanPixels != null && scanW > 0 && scanH > 0) {
                if (lastLoggedA11yPanelSummary != "pixel-fallback") {
                    lastLoggedA11yPanelSummary = "pixel-fallback"
                    Log.i(TAG, "phone sub-display mask -> pixel-fallback")
                }
                val rawShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
                    pixels = scanPixels,
                    width = scanW,
                    height = scanH,
                    columnRightRatio = rightRatio,
                    bannerLeftRatio = bannerBounds?.left ?: lastBannerLeftRatio,
                    bannerTopRatio = bannerBounds?.top ?: lastBannerTopRatio,
                    bannerRightRatio = bannerBounds?.right ?: lastBannerRightRatio,
                    bannerBottomRatio = bannerBounds?.bottom ?: lastBannerBottomRatio,
                )
                val (nextState, stabilizedShapes) = PhoneNavSubDisplayPolicy.stabilizeMoviLinkPanelShapes(
                    state = panelShapeStabilizer,
                    detected = rawShapes,
                )
                panelShapeStabilizer = nextState
                stabilizedShapes
            } else {
                null
            }
        } else {
            null
        }

        val handler = synchronized(lock) { copyHandler }
        if (window != null &&
            viewSrcRect != null &&
            handler != null &&
            running &&
            viewSrcRect.width() > frame.width &&
            viewSrcRect.width() >= 4 &&
            viewSrcRect.height() >= 4
        ) {
            if (!phoneCopyInFlight.compareAndSet(false, true)) return
            val nativeW = PhoneNavSubDisplayPolicy.computeColumnWidthPx(
                totalWidth = viewSrcRect.width(),
                totalHeight = viewSrcRect.height(),
                rightRatio = rightRatio,
            ).coerceIn(4, viewSrcRect.width())
            val nativeH = viewSrcRect.height()
            val colSrcRect = Rect(viewSrcRect.left, viewSrcRect.top, viewSrcRect.left + nativeW, viewSrcRect.bottom)
            val colBmp = obtainReusablePhoneColBitmap(nativeW, nativeH)
            runCatching {
                PixelCopy.request(
                    window,
                    colSrcRect,
                    colBmp,
                    { res ->
                        try {
                            if (res == PixelCopy.SUCCESS) {
                                encodeAndDispatchPhoneColumn(colBmp, requireLock = true, panelShapes = panelShapes)
                            }
                        } finally {
                            phoneCopyInFlight.set(false)
                        }
                    },
                    handler,
                )
            }.onFailure { e ->
                Log.w(TAG, "native column PixelCopy failed", e)
                phoneCopyInFlight.set(false)
            }
            return
        }

        val cropW = PhoneNavSubDisplayPolicy.computeColumnWidthPx(
            totalWidth = frame.width,
            totalHeight = frame.height,
            rightRatio = rightRatio,
        )
        val cropH = frame.height
        if (cropW < 4 || cropH < 4) return

        val crop = runCatching {
            Bitmap.createBitmap(frame, 0, 0, cropW, cropH)
        }.getOrNull() ?: return
        try {
            encodeAndDispatchPhoneColumn(crop, requireLock = false, panelShapes = panelShapes)
        } finally {
            if (!crop.isRecycled) crop.recycle()
        }
    }

    private fun encodeAndDispatchPhoneColumn(
        colBmp: Bitmap,
        requireLock: Boolean,
        panelShapes: List<ColumnPanelShape>? = null,
    ) {
        val encoded: ByteArray? = try {
            val doEncode: () -> ByteArray? = {
                if (!running || !phoneSubDisplayEnabled || colBmp.isRecycled) {
                    null
                } else {
                    val bmpToEncode: Bitmap = if (panelShapes != null && panelShapes.isNotEmpty()) {
                        val outBmp = obtainReusablePhoneMaskedBitmap(colBmp.width, colBmp.height)
                        outBmp.eraseColor(Color.BLACK)
                        val canvas = Canvas(outBmp)
                        val path = Path()
                        val wf = colBmp.width.toFloat()
                        val hf = colBmp.height.toFloat()
                        for (shape in panelShapes) {
                            val l = (wf * shape.leftRatio).coerceIn(0f, wf)
                            val t = (hf * shape.topRatio).coerceIn(0f, hf)
                            val r = (wf * shape.rightRatio).coerceIn(l, wf)
                            val b = (hf * shape.bottomRatio).coerceIn(t, hf)
                            if (r <= l || b <= t) continue
                            path.reset()
                            val rect = RectF(l, t, r, b)
                            if (shape.isPill) {
                                val rad = (b - t) * 0.5f
                                path.addRoundRect(rect, rad, rad, Path.Direction.CW)
                            } else {
                                val topR = (wf * shape.topCornerRadiusRatio).coerceIn(0f, minOf((r - l) * 0.5f, (b - t) * 0.5f))
                                val botR = (wf * shape.bottomCornerRadiusRatio).coerceIn(0f, minOf((r - l) * 0.5f, (b - t) * 0.5f))
                                val radii = floatArrayOf(
                                    topR, topR,
                                    topR, topR,
                                    botR, botR,
                                    botR, botR,
                                )
                                path.addRoundRect(rect, radii, Path.Direction.CW)
                            }
                            canvas.save()
                            canvas.clipPath(path)
                            canvas.drawBitmap(colBmp, 0f, 0f, null)
                            canvas.restore()
                        }
                        outBmp
                    } else {
                        colBmp
                    }
                    val sig = computeColumnSignature(bmpToEncode)
                    if (phoneNavActive && sig == lastPhoneFrameSignature) {
                        null
                    } else {
                        val finalBmp = runCatching { applySenderSideSharpen(bmpToEncode) }.getOrElse {
                            Log.w(TAG, "applySenderSideSharpen failed; using unsharpened bitmap", it)
                            bmpToEncode
                        }
                        reusableEncodeStream.reset()
                        val ok = finalBmp.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, reusableEncodeStream)
                        if (ok && reusableEncodeStream.size() in 1..MAX_PHONE_BINDER_BYTES) {
                            lastPhoneFrameSignature = sig
                            phoneNavActive = true
                            reusableEncodeStream.toByteArray()
                        } else {
                            null
                        }
                    }
                }
            }
            if (requireLock) {
                synchronized(lock) { doEncode() }
            } else {
                doEncode()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "encodeAndDispatchPhoneColumn failed", t)
            null
        }
        if (encoded != null) {
            onPhoneNavColumnFrame?.invoke(encoded)
        }
    }

    private fun computeColumnSignature(bitmap: Bitmap): Long {
        val w = bitmap.width
        val h = bitmap.height
        val rowPixels = obtainReusableSigRowPixels(w)
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        val prime = 1099511628211L
        hash = (hash xor w.toLong()) * prime
        hash = (hash xor h.toLong()) * prime
        val stepX = 4
        val stepY = 4
        var y = 0
        while (y < h) {
            bitmap.getPixels(rowPixels, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val px = rowPixels[x]
                val quantized = ((px ushr 19) and 0x1F) shl 10 or
                    (((px ushr 11) and 0x1F) shl 5) or
                    ((px ushr 3) and 0x1F)
                hash = (hash xor quantized.toLong()) * prime
                x += stepX
            }
            y += stepY
        }
        return hash
    }

    private fun emitYahooPhoneNavColumnIfEnabled(
        frame: Bitmap,
        barBounds: NormalizedRect?,
        scanPixels: IntArray? = null,
        scanW: Int = 0,
        scanH: Int = 0,
        window: Window? = null,
        viewSrcRect: Rect? = null,
    ) {
        if (!phoneSubDisplayEnabled || onPhoneNavColumnFrame == null) return
        phoneColumnRightAligned = true
        if (barBounds != null) {
            cachedYahooTopCropRatio = barBounds.bottom
        }
        val topRatio = cachedYahooTopCropRatio ?: 0f
        if (frame.width > frame.height && scanPixels != null) {
            val detectedLeft = PhoneNavSubDisplayPolicy.detectYahooRightColumnLeftRatio(
                pixels = scanPixels,
                width = scanW,
                height = scanH,
                topRatio = topRatio,
            )
            if (PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(cachedYahooRightLeftRatio, detectedLeft)) {
                cachedYahooRightLeftRatio = detectedLeft
            }
        }
        val leftRatio = if (frame.width <= frame.height) {
            0f
        } else {
            cachedYahooRightLeftRatio ?: PhoneNavSubDisplayPolicy.DEFAULT_YAHOO_RIGHT_COLUMN_LEFT_RATIO
        }

        val handler = synchronized(lock) { copyHandler }
        if (window != null &&
            viewSrcRect != null &&
            handler != null &&
            running &&
            viewSrcRect.width() > frame.width &&
            viewSrcRect.width() >= 4 &&
            viewSrcRect.height() >= 4
        ) {
            val crop = PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(
                totalWidth = viewSrcRect.width(),
                totalHeight = viewSrcRect.height(),
                leftRatio = leftRatio,
                topRatio = topRatio,
            ) ?: return
            val nativeW = crop.right - crop.left
            val nativeH = crop.bottom - crop.top
            if (nativeW < 4 || nativeH < 4) return
            if (!phoneCopyInFlight.compareAndSet(false, true)) return
            val colSrcRect = Rect(
                viewSrcRect.left + crop.left,
                viewSrcRect.top + crop.top,
                viewSrcRect.left + crop.right,
                viewSrcRect.top + crop.bottom,
            )
            val colBmp = obtainReusablePhoneColBitmap(nativeW, nativeH)
            runCatching {
                PixelCopy.request(
                    window,
                    colSrcRect,
                    colBmp,
                    { res ->
                        try {
                            if (res == PixelCopy.SUCCESS) {
                                encodeAndDispatchPhoneColumn(colBmp, requireLock = true)
                            }
                        } finally {
                            phoneCopyInFlight.set(false)
                        }
                    },
                    handler,
                )
            }.onFailure { e ->
                Log.w(TAG, "yahoo native column PixelCopy failed", e)
                phoneCopyInFlight.set(false)
            }
            return
        }

        val crop = PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(
            totalWidth = frame.width,
            totalHeight = frame.height,
            leftRatio = leftRatio,
            topRatio = topRatio,
        ) ?: return
        val cropW = crop.right - crop.left
        val cropH = crop.bottom - crop.top
        if (cropW < 4 || cropH < 4) return

        val cropped = runCatching {
            Bitmap.createBitmap(frame, crop.left, crop.top, cropW, cropH)
        }.getOrNull() ?: return
        try {
            encodeAndDispatchPhoneColumn(cropped, requireLock = false)
        } finally {
            if (!cropped.isRecycled) cropped.recycle()
        }
    }

    private fun analyzeYahooTopBanner(
        frame: Bitmap,
        scanPixels: IntArray,
        scanW: Int,
        scanH: Int,
        pkg: String,
        skipOcr: Boolean = false,
        window: Window? = null,
        viewSrcRect: Rect? = null,
        preDetected: io.github.nitsuya.aa.display.nav.YahooTopBanner? = null,
    ) {
        val yahoo = preDetected ?: NavVisualBannerDetector.detectYahooTopBanner(scanPixels, scanW, scanH)
        if (yahoo == null) {
            consecutiveMisses++
            if (consecutiveMisses >= 3) {
                lastActivePkg?.let { prevPkg ->
                    NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                }
                lastActivePkg = null
                lastFingerprint = null
                lastBannerPixelSignature = null
                resetPhoneColumnCropCaches()
                clearPhoneNavSubDisplayIfActive()
            } else if (phoneNavActive) {
                if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = lastActivePkg != null)) {
                    emitYahooPhoneNavColumnIfEnabled(frame, barBounds = null, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                } else {
                    clearPhoneNavSubDisplayIfActive()
                }
            }
            setVisualDiag("NO_BANNER", frame.width, frame.height)
            return
        }
        if (skipOcr) {
            if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = true)) {
                emitYahooPhoneNavColumnIfEnabled(frame, yahoo.barBounds, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
            } else {
                clearPhoneNavSubDisplayIfActive()
            }
            return
        }

        var arrowCrop: Bitmap? = null
        var textCrop: Bitmap? = null
        var ocrInputBmp: Bitmap? = null
        var arrowIconBitmap: Bitmap? = null
        try {
            arrowCrop = cropNormalized(frame, yahoo.arrowRect)
            textCrop = cropNormalized(frame, yahoo.textRect)
            if (arrowCrop == null || textCrop == null) {
                setVisualDiag("NO_BANNER_CROP", frame.width, frame.height)
                return
            }

            val aw = arrowCrop.width
            val ah = arrowCrop.height
            val tw = textCrop.width
            val th = textCrop.height
            val aPixels = IntArray(aw * ah)
            arrowCrop.getPixels(aPixels, 0, aw, 0, 0, aw, ah)
            val tPixels = IntArray(tw * th)
            textCrop.getPixels(tPixels, 0, tw, 0, 0, tw, th)

            val bannerSig = computeYahooBannerPixelSignature(aPixels, aw, ah, tPixels, tw, th)
            if (bannerSig == lastBannerPixelSignature && lastActivePkg == pkg) {
                consecutiveMisses = 0
                if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = true)) {
                    emitYahooPhoneNavColumnIfEnabled(frame, yahoo.barBounds, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
                } else {
                    clearPhoneNavSubDisplayIfActive()
                }
                return
            }

            arrowIconBitmap = buildClusterArrowIcon(aPixels, aw, ah)
            val arrowAnalysis = NavVisualBannerDetector.analyzeArrow(aPixels, aw, ah)

            val (ocrBmp, shouldRecycleOcr) = buildOcrInputBitmap(textCrop, tPixels, tw, th)
            if (shouldRecycleOcr) ocrInputBmp = ocrBmp

            val ocrClient = getOrCreateRecognizer()
            val rawOcr = runCatching {
                val result = Tasks.await(
                    ocrClient.process(InputImage.fromBitmap(ocrBmp, 0)),
                    OCR_TIMEOUT_MS,
                    TimeUnit.MILLISECONDS,
                )
                result.text
            }.onFailure { e ->
                Log.w(TAG, "ML Kit OCR failed (yahoo)", e)
            }.getOrNull().orEmpty()

            val (cleanedTitle, cleanedRoad) = NavVisualBannerDetector.cleanBannerOcrText(
                rawOcr,
                dropPrefixBeforeDistance = true,
            )
            if (cleanedTitle.isBlank()) {
                consecutiveMisses++
                if (consecutiveMisses >= 3) {
                    lastActivePkg?.let { prevPkg ->
                        NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                    }
                    lastActivePkg = null
                    lastFingerprint = null
                    resetPhoneColumnCropCaches()
                    clearPhoneNavSubDisplayIfActive()
                } else if (!isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = lastActivePkg != null)) {
                    clearPhoneNavSubDisplayIfActive()
                }
                lastBannerPixelSignature = null
                setVisualDiag("OCR_EMPTY", frame.width, frame.height)
                arrowIconBitmap?.recycle()
                return
            }
            if (NavNotificationParser.parseDistance(cleanedTitle) == null &&
                NavNotificationParser.parseTurnFromText(rawOcr) == null
            ) {
                consecutiveMisses++
                if (consecutiveMisses >= 3) {
                    lastActivePkg?.let { prevPkg ->
                        NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                    }
                    lastActivePkg = null
                    lastFingerprint = null
                    resetPhoneColumnCropCaches()
                    clearPhoneNavSubDisplayIfActive()
                } else if (!isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = lastActivePkg != null)) {
                    clearPhoneNavSubDisplayIfActive()
                }
                lastBannerPixelSignature = if (lastActivePkg == null) bannerSig else null
                setVisualDiag("OCR_NO_NAV", frame.width, frame.height)
                arrowIconBitmap?.recycle()
                return
            }

            val (resolvedCode, resolvedName) = resolvePackageVersion(pkg)
            val rawSingleLine = rawOcr.replace(Regex("""\s+"""), " ").trim().takeIf { it.isNotBlank() }
            val previewBase64 = if (NavNotificationBus.captureEnabled && arrowIconBitmap != null) {
                NavIconHasher.encodePreviewPngBase64(arrowIconBitmap)
            } else {
                null
            }

            val snapshot = NavNotificationSnapshot(
                packageName = pkg,
                appVersionCode = resolvedCode,
                appVersionName = resolvedName,
                notificationKey = "vis:$pkg",
                title = cleanedTitle,
                text = cleanedRoad,
                subText = null,
                bigText = rawSingleLine,
                isOngoing = true,
                iconHash = arrowAnalysis?.dHashHex,
                hasIcon = arrowAnalysis != null,
                postedAtMs = System.currentTimeMillis(),
                visualTurnHint = arrowAnalysis?.turnSpec,
                captureSource = NavCaptureSource.VISUAL,
                visualBannerBounds = yahoo.barBounds,
                visualSplitRatio = yahoo.arrowRect.right,
                iconPreviewPngBase64 = previewBase64,
            )

            val turnLabel = arrowAnalysis?.turnSpec?.debugLabel() ?: "-"
            val themeTag = if (yahoo.theme == io.github.nitsuya.aa.display.nav.YahooBannerTheme.HIGHWAY_GREEN) "G" else "B"
            setVisualDiag("OK[$themeTag]:$turnLabel ${cleanedTitle.take(16)}", frame.width, frame.height)
            consecutiveMisses = 0
            lastBannerPixelSignature = bannerSig
            if (isPhoneSubDisplayAllowed(hasVerifiedVisualGuidance = true)) {
                emitYahooPhoneNavColumnIfEnabled(frame, yahoo.barBounds, scanPixels = scanPixels, scanW = scanW, scanH = scanH, window = window, viewSrcRect = viewSrcRect)
            } else {
                clearPhoneNavSubDisplayIfActive()
            }

            val fingerprint = "$pkg|$cleanedTitle|$cleanedRoad|${arrowAnalysis?.dHashHex}|${arrowAnalysis?.turnSpec}"
            if (fingerprint == lastFingerprint) {
                arrowIconBitmap?.recycle()
                return
            }

            val prevPkg = lastActivePkg
            if (prevPkg != null && prevPkg != pkg) {
                NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
            }
            lastActivePkg = pkg
            lastFingerprint = fingerprint

            if (NavNotificationBus.hasListeners()) {
                NavNotificationBus.dispatchPosted(snapshot, arrowIconBitmap)
            } else {
                NavNotificationBus.recordStandaloneSampleIfNeeded(context, snapshot)
                arrowIconBitmap?.recycle()
            }
        } finally {
            if (ocrInputBmp != null && !ocrInputBmp!!.isRecycled) ocrInputBmp!!.recycle()
            if (arrowCrop != null && !arrowCrop.isRecycled) arrowCrop.recycle()
            if (textCrop != null && !textCrop.isRecycled) textCrop.recycle()
        }
    }

    private fun computeYahooBannerPixelSignature(
        aPixels: IntArray,
        aw: Int,
        ah: Int,
        tPixels: IntArray,
        tw: Int,
        th: Int,
    ): Long {
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        val prime = 1099511628211L
        hash = (hash xor aw.toLong()) * prime
        hash = (hash xor ah.toLong()) * prime
        hash = (hash xor tw.toLong()) * prime
        hash = (hash xor th.toLong()) * prime
        var y = 0
        while (y < ah) {
            val rowOffset = y * aw
            var x = 0
            while (x < aw) {
                val px = aPixels[rowOffset + x]
                val bucket = when {
                    NavVisualBannerDetector.isBannerWhite(px) -> 2L
                    NavVisualBannerDetector.isYahooBannerBackground(px) -> 1L
                    else -> 0L
                }
                hash = (hash xor bucket) * prime
                x += 2
            }
            y += 2
        }
        y = 0
        while (y < th) {
            val rowOffset = y * tw
            var x = 0
            while (x < tw) {
                val px = tPixels[rowOffset + x]
                val bucket = when {
                    NavVisualBannerDetector.isBannerWhite(px) -> 2L
                    NavVisualBannerDetector.isYahooBannerBackground(px) -> 1L
                    else -> 0L
                }
                hash = (hash xor bucket) * prime
                x += 2
            }
            y += 2
        }
        return hash
    }

    private fun cropNormalized(src: Bitmap, rect: NormalizedRect): Bitmap? {
        val w = src.width
        val h = src.height
        val x = (rect.left * w).roundToInt().coerceIn(0, (w - 1).coerceAtLeast(0))
        val y = (rect.top * h).roundToInt().coerceIn(0, (h - 1).coerceAtLeast(0))
        val r = (rect.right * w).roundToInt().coerceIn(x + 1, w)
        val b = (rect.bottom * h).roundToInt().coerceIn(y + 1, h)
        val cw = r - x
        val ch = b - y
        if (cw < 4 || ch < 4) return null
        return Bitmap.createBitmap(src, x, y, cw, ch)
    }

    private fun computeBannerPixelSignature(pixels: IntArray, width: Int, height: Int): Long {
        var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
        val prime = 1099511628211L
        hash = (hash xor width.toLong()) * prime
        hash = (hash xor height.toLong()) * prime
        var y = 0
        while (y < height) {
            val rowOffset = y * width
            var x = 0
            while (x < width) {
                val px = pixels[rowOffset + x]
                val bucket = when {
                    NavVisualBannerDetector.isBannerWhite(px) -> 2L
                    NavVisualBannerDetector.isGuidanceBlue(px) -> 1L
                    else -> 0L
                }
                hash = (hash xor bucket) * prime
                x += 2
            }
            y += 2
        }
        return hash
    }

    private fun buildClusterArrowIcon(pixels: IntArray, width: Int, height: Int): Bitmap? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        var bgMinSum = 0L
        var bgCount = 0
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val px = pixels[rowOffset + x]
                if (NavVisualBannerDetector.isAnyBannerBackground(px)) {
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    bgMinSum += minOf(r, g, b)
                    bgCount++
                } else if (NavVisualBannerDetector.isBannerWhite(px)) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null

        val bgAvgMin = if (bgCount > 0) (bgMinSum / bgCount).toInt() else 0
        val alphaFloor = maxOf(85, (bgAvgMin + 15).coerceAtMost(155))
        val alphaSpan = (215 - alphaFloor).coerceAtLeast(1)

        val expMinX = (minX - 1).coerceAtLeast(0)
        val expMinY = (minY - 1).coerceAtLeast(0)
        val expMaxX = (maxX + 1).coerceAtMost(width - 1)
        val expMaxY = (maxY + 1).coerceAtMost(height - 1)

        val tw = expMaxX - expMinX + 1
        val th = expMaxY - expMinY + 1
        val tightPixels = IntArray(tw * th)
        for (ry in 0 until th) {
            val srcOffset = (expMinY + ry) * width + expMinX
            val dstOffset = ry * tw
            for (rx in 0 until tw) {
                val px = pixels[srcOffset + rx]
                if (NavVisualBannerDetector.isAnyBannerBackground(px)) {
                    tightPixels[dstOffset + rx] = Color.TRANSPARENT
                } else {
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    val minC = minOf(r, g, b)
                    val alpha = ((minC - alphaFloor) * 255 / alphaSpan).coerceIn(0, 255)
                    tightPixels[dstOffset + rx] = if (alpha > 0) {
                        Color.argb(alpha, 255, 255, 255)
                    } else {
                        Color.TRANSPARENT
                    }
                }
            }
        }

        val cropped = Bitmap.createBitmap(tightPixels, tw, th, Bitmap.Config.ARGB_8888)
        val targetSize = 100
        val innerMax = 72f
        val scale = minOf(innerMax / tw.toFloat(), innerMax / th.toFloat())
        val drawW = (tw * scale).roundToInt().coerceIn(1, targetSize)
        val drawH = (th * scale).roundToInt().coerceIn(1, targetSize)
        val left = (targetSize - drawW) * 0.5f
        val top = (targetSize - drawH) * 0.5f

        val out = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(cropped, null, RectF(left, top, left + drawW, top + drawH), paint)
        cropped.recycle()
        return out
    }

    private fun buildOcrInputBitmap(
        textCrop: Bitmap,
        tPixels: IntArray,
        tw: Int,
        th: Int,
    ): Pair<Bitmap, Boolean> {
        val prepared = NavVisualBannerDetector.prepareBannerTextForOcr(tPixels, tw, th)
        if (prepared != null) {
            val baseBmp = Bitmap.createBitmap(
                prepared.pixels,
                prepared.width,
                prepared.height,
                Bitmap.Config.ARGB_8888,
            )
            val scale = when {
                prepared.height < 48 -> 3
                prepared.height < 96 -> 2
                else -> 1
            }
            return if (scale > 1) {
                val scaledBmp = Bitmap.createScaledBitmap(
                    baseBmp,
                    (prepared.width * scale).coerceAtLeast(1),
                    (prepared.height * scale).coerceAtLeast(1),
                    true,
                )
                baseBmp.recycle()
                scaledBmp to true
            } else {
                baseBmp to true
            }
        }
        val ocrScale = when {
            th < 48 -> 3
            th < 96 -> 2
            else -> 1
        }
        return if (ocrScale > 1) {
            Bitmap.createScaledBitmap(
                textCrop,
                (tw * ocrScale).coerceAtLeast(1),
                (th * ocrScale).coerceAtLeast(1),
                true,
            ) to true
        } else {
            textCrop to false
        }
    }

    private fun resolvePackageVersion(packageName: String): Pair<Long?, String?> {
        versionCache[packageName]?.let { return it }
        val info = runCatching {
            val pi = context.packageManager.getPackageInfo(packageName, 0)
            pi.longVersionCode to pi.versionName
        }.getOrDefault(null to null)
        versionCache[packageName] = info
        return info
    }
}
