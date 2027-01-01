package io.github.nitsuya.aa.display.ui.aa

import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.core.view.InputDeviceCompat
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NormalizedTapPoint
import io.github.nitsuya.aa.display.nav.VoiceMicSearchPolicy
import io.github.nitsuya.aa.display.nav.VoiceTapStepSpec
import io.github.nitsuya.aa.display.service.NavAccessibilityService
import io.github.nitsuya.aa.display.util.VoiceAssistCancelAction
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VoiceMicTapController(
    private val displayIdProvider: () -> Int,
    private val virtualDisplaySizeProvider: () -> Pair<Int, Int>,
    private val visualAnalyzerProvider: () -> NavVisualScreenAnalyzer?,
) {
    enum class VoiceActionResult {
        TRIGGERED,
        CANCELLED,
        TRIGGER_FAILED,
    }

    companion object {
        private const val TAG = "AADisplay_VoiceMicTap"
        private const val FRAME_CAPTURE_TIMEOUT_MS = 1_500L
        private const val VOICE_SESSION_WINDOW_MS = 25_000L
        private const val VOICE_IME_SUPPRESS_IN_FLIGHT_MS = 4_000L
        private const val VOICE_IME_SUPPRESS_SETTLE_MS = 1_500L
    }

    private val inFlight = AtomicBoolean(false)
    @Volatile
    private var lastVoiceTriggerElapsedMs: Long = 0L
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "VoiceMicTap").apply { isDaemon = true }
    }

    private fun isVoiceSessionActive(): Boolean {
        val last = lastVoiceTriggerElapsedMs
        return last > 0L && (SystemClock.elapsedRealtime() - last) in 0L..VOICE_SESSION_WINDOW_MS
    }

    fun triggerAsync(source: String, onFinished: (Boolean) -> Unit) {
        triggerOrCancelAsync(
            source = source,
            allowCancelIfActive = false,
            cancelAction = VoiceAssistCancelAction.CANCEL_ONLY,
        ) { result ->
            onFinished(result == VoiceActionResult.TRIGGERED)
        }
    }

    fun triggerOrCancelAsync(
        source: String,
        allowCancelIfActive: Boolean,
        cancelAction: VoiceAssistCancelAction,
        isVirtualDisplayIme: Boolean = false,
        onFinished: (VoiceActionResult) -> Unit,
    ) {
        if (!inFlight.compareAndSet(false, true)) {
            Log.i(TAG, "triggerOrCancelAsync skipped: already in flight (source=$source)")
            return
        }
        NavNotificationBus.extendPhoneImeOverlaySuppression(
            SystemClock.elapsedRealtime(),
            VOICE_IME_SUPPRESS_IN_FLIGHT_MS,
        )
        executor.execute {
            var result = VoiceActionResult.TRIGGER_FAILED
            try {
                val displayId = displayIdProvider()
                val (vdWidth, vdHeight) = virtualDisplaySizeProvider()
                if (displayId == Display.INVALID_DISPLAY || vdWidth <= 0 || vdHeight <= 0) {
                    Log.w(TAG, "triggerOrCancelAsync aborted: invalid display state displayId=$displayId size=${vdWidth}x$vdHeight")
                    result = VoiceActionResult.TRIGGER_FAILED
                } else {
                    val (accPkg, initialNodes) = NavAccessibilityService.captureInteractiveNodes(displayId)
                    val voiceActive = VoiceMicSearchPolicy.isVoiceInputModeActive(
                        foregroundPackage = accPkg,
                        nodes = initialNodes,
                        displayWidth = vdWidth,
                        displayHeight = vdHeight,
                        sessionActive = isVoiceSessionActive(),
                    )
                    if (allowCancelIfActive && voiceActive) {
                        Log.i(TAG, "voice input active -> cancelling (source=$source action=$cancelAction pkg=$accPkg)")
                        lastVoiceTriggerElapsedMs = 0L
                        executeCancel(displayId, vdWidth, vdHeight, cancelAction)
                        result = VoiceActionResult.CANCELLED
                    } else {
                        val ok = executeTrigger(
                            source = source,
                            displayId = displayId,
                            vdWidth = vdWidth,
                            vdHeight = vdHeight,
                            accPkg = accPkg,
                            initialNodes = initialNodes,
                            isVirtualDisplayIme = isVirtualDisplayIme,
                        )
                        if (ok) {
                            lastVoiceTriggerElapsedMs = SystemClock.elapsedRealtime()
                            result = VoiceActionResult.TRIGGERED
                        } else {
                            result = VoiceActionResult.TRIGGER_FAILED
                        }
                    }
                }
            } catch (e: Throwable) {
                Log.w(TAG, "triggerOrCancelAsync failed (source=$source)", e)
                result = VoiceActionResult.TRIGGER_FAILED
            } finally {
                NavNotificationBus.setPhoneImeOverlaySuppression(
                    SystemClock.elapsedRealtime(),
                    VOICE_IME_SUPPRESS_SETTLE_MS,
                )
                inFlight.set(false)
                onFinished(result)
            }
        }
    }

    fun shutdown() {
        NavNotificationBus.clearPhoneImeOverlaySuppression()
        runCatching { executor.shutdownNow() }
    }

    private fun executeCancel(
        displayId: Int,
        vdWidth: Int,
        vdHeight: Int,
        cancelAction: VoiceAssistCancelAction,
    ) {
        runCatching { CoreApi.pressKey(KeyEvent.KEYCODE_BACK) }
            .onFailure { Log.w(TAG, "executeCancel: initial BACK failed", it) }
        runCatching { Thread.sleep(350L) }

        val (afterPkg, afterNodes) = NavAccessibilityService.captureInteractiveNodes(displayId)
        val stillActive = VoiceMicSearchPolicy.isVoiceInputModeActive(
            foregroundPackage = afterPkg,
            nodes = afterNodes,
            displayWidth = vdWidth,
            displayHeight = vdHeight,
            sessionActive = false,
        )
        if (stillActive) {
            val cancelPoint = VoiceMicSearchPolicy.findVoiceCancelPoint(afterNodes, vdWidth, vdHeight)
            if (cancelPoint != null) {
                val tapped = injectTap(cancelPoint, vdWidth, vdHeight)
                Log.i(TAG, "executeCancel: tapped cancel button ok=$tapped reason=${cancelPoint.reason}")
                runCatching { Thread.sleep(350L) }
            }
        }

        if (cancelAction == VoiceAssistCancelAction.RETURN_TO_CURRENT_LOCATION) {
            runCatching { Thread.sleep(350L) }
            val imeVisibleBeforeBack = NavAccessibilityService.isImeVisible(displayId)
            runCatching { CoreApi.pressKey(KeyEvent.KEYCODE_BACK) }
                .onFailure { Log.w(TAG, "executeCancel: return-to-map BACK failed", it) }
            runCatching { Thread.sleep(400L) }
            val stillHasEditable = NavAccessibilityService.hasEditableInput(displayId, requireFocused = false)
            Log.i(TAG, "executeCancel: after return-to-map BACK imeBefore=$imeVisibleBeforeBack stillHasEditable=$stillHasEditable")
            if (imeVisibleBeforeBack || stillHasEditable) {
                runCatching { CoreApi.pressKey(KeyEvent.KEYCODE_BACK) }
                    .onFailure { Log.w(TAG, "executeCancel: extra BACK failed", it) }
                Log.i(TAG, "executeCancel: sent extra BACK to leave search screen")
            }
        }
    }

    private fun executeTrigger(
        source: String,
        displayId: Int,
        vdWidth: Int,
        vdHeight: Int,
        accPkg: String?,
        initialNodes: List<io.github.nitsuya.aa.display.nav.UiClickableNode>,
        isVirtualDisplayIme: Boolean,
    ): Boolean {
        val fgPkg = accPkg ?: NavNotificationBus.lastForegroundPackage
        val spec = VoiceMicSearchPolicy.specForPackage(fgPkg)
        Log.i(TAG, "executeTrigger start: source=$source pkg=$fgPkg spec=${spec.displayName} steps=${spec.steps.size}")

        if (spec.steps.size >= 2) {
            val directMicCheckStep = spec.steps.last().copy(ocrSearchBarRightEdgeFallback = false)
            val existingMic = detectStepPoint(displayId, vdWidth, vdHeight, directMicCheckStep, initialNodes)
            if (VoiceMicSearchPolicy.shouldSkipFirstStep(existingMic != null) && existingMic != null) {
                Log.i(TAG, "mic already visible (${existingMic.reason}), skipping step 1")
                return injectTap(existingMic, vdWidth, vdHeight)
            }
        }

        for ((index, step) in spec.steps.withIndex()) {
            if (index > 0) {
                val imeVisible = NavAccessibilityService.isImeVisible(displayId)
                val focusedEditable = isVirtualDisplayIme && NavAccessibilityService.hasEditableInput(displayId, requireFocused = true)
                Log.i(TAG, "step ${index + 1} pre-check: imeVisible=$imeVisible focusedEditable=$focusedEditable virtualIme=$isVirtualDisplayIme")
                if (imeVisible || focusedEditable) {
                    runCatching { CoreApi.pressKey(KeyEvent.KEYCODE_BACK) }
                        .onFailure { Log.w(TAG, "IME dismiss BACK failed", it) }
                    runCatching { Thread.sleep(400L) }
                }
            }
            val nodes = if (index == 0) {
                initialNodes
            } else {
                NavAccessibilityService.captureInteractiveNodes(displayId).second
            }
            var point = detectStepPoint(displayId, vdWidth, vdHeight, step, nodes)
            if (point == null && index > 0) {
                for (retry in 1..2) {
                    runCatching { Thread.sleep(350L) }
                    val retryNodes = NavAccessibilityService.captureInteractiveNodes(displayId).second
                    point = detectStepPoint(displayId, vdWidth, vdHeight, step, retryNodes)
                    if (point != null) break
                }
            }
            if (point == null) {
                Log.w(TAG, "step ${index + 1}/${spec.steps.size} (${step.name}) not found for pkg=$fgPkg")
                return false
            }
            val tapped = injectTap(point, vdWidth, vdHeight)
            Log.i(TAG, "step ${index + 1}/${spec.steps.size} (${step.name}) tapped=$tapped reason=${point.reason} ratio=(${point.xRatio},${point.yRatio})")
            if (!tapped) return false
            if (index < spec.steps.lastIndex && step.waitAfterMs > 0L) {
                runCatching { Thread.sleep(step.waitAfterMs) }
            }
        }
        return true
    }

    private fun detectStepPoint(
        displayId: Int,
        vdWidth: Int,
        vdHeight: Int,
        step: VoiceTapStepSpec,
        nodes: List<io.github.nitsuya.aa.display.nav.UiClickableNode>,
    ): NormalizedTapPoint? {
        // 1. Accessibility UI nodes (fastest, works for icon-only mic buttons)
        val uiPoint = VoiceMicSearchPolicy.findBestUiNodePoint(nodes, step, vdWidth, vdHeight)
        if (uiPoint != null) {
            Log.i(TAG, "detected via Accessibility: step=${step.name} reason=${uiPoint.reason}")
            return uiPoint
        }

        // 2. On-demand OCR fallback (ML Kit Japanese text recognizer)
        val analyzer = visualAnalyzerProvider() ?: return null
        val frame = captureFrameSync(analyzer) ?: return null
        val (bitmap, width, height) = frame
        return try {
            val boxes = analyzer.recognizeTextBoxes(bitmap)
            val ocrPoint = VoiceMicSearchPolicy.findBestOcrPoint(boxes, step, width, height)
            if (ocrPoint != null) {
                Log.i(TAG, "detected via OCR: step=${step.name} reason=${ocrPoint.reason} boxes=${boxes.size}")
            } else {
                val sampleTexts = boxes.take(8).joinToString(" | ") { it.text.replace('\n', ' ').take(24) }
                Log.i(TAG, "OCR found no match: step=${step.name} boxes=${boxes.size} texts=[$sampleTexts]")
            }
            ocrPoint
        } finally {
            if (!bitmap.isRecycled) {
                bitmap.recycle()
            }
        }
    }

    private fun captureFrameSync(analyzer: NavVisualScreenAnalyzer): Triple<android.graphics.Bitmap, Int, Int>? {
        val latch = CountDownLatch(1)
        var captured: Triple<android.graphics.Bitmap, Int, Int>? = null
        analyzer.captureSingleFrame { bmp, w, h ->
            if (bmp != null && w > 0 && h > 0) {
                captured = Triple(bmp, w, h)
            }
            latch.countDown()
        }
        val completed = runCatching { latch.await(FRAME_CAPTURE_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!completed) {
            Log.w(TAG, "captureFrameSync timed out")
            return null
        }
        return captured
    }

    private fun injectTap(point: NormalizedTapPoint, vdWidth: Int, vdHeight: Int): Boolean {
        val x = (point.xRatio * vdWidth).coerceIn(0f, (vdWidth - 1).coerceAtLeast(0).toFloat())
        val y = (point.yRatio * vdHeight).coerceIn(0f, (vdHeight - 1).coerceAtLeast(0).toFloat())
        val downTime = SystemClock.uptimeMillis()
        val downEvent = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0).apply {
            source = InputDeviceCompat.SOURCE_TOUCHSCREEN
        }
        val upEvent = MotionEvent.obtain(downTime, downTime + 40L, MotionEvent.ACTION_UP, x, y, 0).apply {
            source = InputDeviceCompat.SOURCE_TOUCHSCREEN
        }
        return try {
            CoreApi.touch(downEvent)
            CoreApi.touch(upEvent)
            true
        } catch (e: Throwable) {
            Log.w(TAG, "injectTap failed at ($x, $y)", e)
            false
        } finally {
            downEvent.recycle()
            upEvent.recycle()
        }
    }
}
