package io.github.nitsuya.aa.display.ui.aa

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class NavVisualScreenAnalyzer(
    private val context: Context,
    private val windowProvider: () -> Window?,
    private val targetViewProvider: () -> View?,
) {
    companion object {
        private const val TAG = "AADisplay_NavVisual"
        private const val DEFAULT_POLL_INTERVAL_MS = NavClusterCommandPolicy.DEFAULT_POLL_INTERVAL_MS
        private const val ACCESSIBILITY_SUPPRESS_MS = 3_000L
        private const val MAX_CAPTURE_WIDTH = 960
        private const val SCAN_WIDTH = 320
        private const val OCR_TIMEOUT_MS = 2_000L
        private const val DEFAULT_MOVILINK_PKG = "jp.co.toyotaconnected.tlbsapp"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inFlight = AtomicBoolean(false)
    private val versionCache = ConcurrentHashMap<String, Pair<Long?, String?>>()
    private val lock = Any()

    private var copyThread: HandlerThread? = null
    private var copyHandler: Handler? = null
    private var recognizer: TextRecognizer? = null
    private var reusableBmp: Bitmap? = null

    @Volatile
    private var running = false
    @Volatile
    private var pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS
    private var consecutiveMisses = 0
    private var lastActivePkg: String? = null
    private var lastFingerprint: String? = null
    private var lastBannerPixelSignature: Long? = null
    private var lastFrameW: Int = 0
    private var lastFrameH: Int = 0
    private var lastLoggedDiagKey: String? = null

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
            if (!running && copyThread == null && recognizer == null && reusableBmp == null) return
            running = false
            mainHandler.removeCallbacks(pollRunnable)
            prevPkg = lastActivePkg
            lastActivePkg = null
            lastFingerprint = null
            lastBannerPixelSignature = null
            lastFrameW = 0
            lastFrameH = 0
            lastLoggedDiagKey = null
            consecutiveMisses = 0
            NavNotificationBus.lastVisualDiag = "-"
            runCatching { recognizer?.close() }
            recognizer = null
            runCatching { reusableBmp?.takeIf { !it.isRecycled }?.recycle() }
            reusableBmp = null
            copyHandler = null
            runCatching { copyThread?.quitSafely() }
            copyThread = null
        }
        inFlight.set(false)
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

    private fun requestCapture() {
        if (!running || !NavNotificationBus.isActive()) {
            NavNotificationBus.lastVisualDiag = "IDLE"
            return
        }
        if (NavExcludedPackages.isExcluded(NavNotificationBus.lastForegroundPackage)) {
            clearExcludedVisualState()
            return
        }
        val nowElapsed = SystemClock.elapsedRealtime()
        if (!NavVisualBannerDetector.prefersVisualTopBanner(NavNotificationBus.lastForegroundPackage) &&
            nowElapsed - NavNotificationBus.lastAccessibilityDispatchElapsedMs < ACCESSIBILITY_SUPPRESS_MS
        ) {
            NavNotificationBus.lastVisualDiag = "ACC_OK"
            return
        }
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
                            analyzeBitmap(bmp)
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
        if (prevPkg != null) {
            lastLoggedDiagKey = null
            NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
        }
        setVisualDiag("EXCLUDED")
    }

    private fun analyzeBitmap(frame: Bitmap) {
        try {
            if (!running || !NavNotificationBus.isActive()) {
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
            if (fw != lastFrameW || fh != lastFrameH) {
                lastFrameW = fw
                lastFrameH = fh
                lastBannerPixelSignature = null
            }

            val scanW = minOf(SCAN_WIDTH, fw).coerceAtLeast(1)
            val scanH = (fh.toFloat() * scanW.toFloat() / fw.toFloat()).roundToInt().coerceAtLeast(1)

            val scanBmp = Bitmap.createScaledBitmap(frame, scanW, scanH, true)
            val scanPixels = IntArray(scanW * scanH)
            scanBmp.getPixels(scanPixels, 0, scanW, 0, 0, scanW, scanH)
            if (scanBmp !== frame && !scanBmp.isRecycled) {
                scanBmp.recycle()
            }

            val fgPkg = NavNotificationBus.lastForegroundPackage?.takeIf { it.isNotBlank() }
            if (NavVisualBannerDetector.prefersVisualTopBanner(fgPkg)) {
                analyzeYahooTopBanner(frame, scanPixels, scanW, scanH, fgPkg!!)
                return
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
                }
                setVisualDiag("NO_BANNER", fw, fh)
                return
            }
            consecutiveMisses = 0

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
                            lastBannerPixelSignature = if (candidateIdx == 0) bannerSig else null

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

            lastBannerPixelSignature = if (lastFailureDiag == "OCR_NO_NAV" && banners.size == 1) firstBannerSig else null
            setVisualDiag(lastFailureDiag, fw, fh)
        } catch (t: Throwable) {
            Log.w(TAG, "analyzeBitmap failed", t)
            setVisualDiag("ERR:${t.javaClass.simpleName}")
        }
    }

    private fun analyzeYahooTopBanner(
        frame: Bitmap,
        scanPixels: IntArray,
        scanW: Int,
        scanH: Int,
        pkg: String,
    ) {
        val yahoo = NavVisualBannerDetector.detectYahooTopBanner(scanPixels, scanW, scanH)
        if (yahoo == null) {
            consecutiveMisses++
            if (consecutiveMisses >= 3) {
                lastActivePkg?.let { prevPkg ->
                    NavNotificationBus.dispatchRemoved(prevPkg, "vis:$prevPkg")
                }
                lastActivePkg = null
                lastFingerprint = null
                lastBannerPixelSignature = null
            }
            setVisualDiag("NO_BANNER", frame.width, frame.height)
            return
        }
        consecutiveMisses = 0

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
                lastBannerPixelSignature = null
                setVisualDiag("OCR_EMPTY", frame.width, frame.height)
                arrowIconBitmap?.recycle()
                return
            }
            if (NavNotificationParser.parseDistance(cleanedTitle) == null &&
                NavNotificationParser.parseTurnFromText(rawOcr) == null
            ) {
                lastBannerPixelSignature = bannerSig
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
            lastBannerPixelSignature = bannerSig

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
