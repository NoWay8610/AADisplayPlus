package io.github.nitsuya.aa.display.ui.aa

import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import androidx.core.view.InputDeviceCompat
import io.github.nitsuya.aa.display.CoreApi
import io.github.nitsuya.aa.display.nav.NavNotificationBus
import io.github.nitsuya.aa.display.nav.NormalizedTapPoint
import io.github.nitsuya.aa.display.nav.VoiceMicSearchPolicy
import io.github.nitsuya.aa.display.nav.VoiceTapStepSpec
import io.github.nitsuya.aa.display.service.NavAccessibilityService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class VoiceMicTapController(
    private val displayIdProvider: () -> Int,
    private val virtualDisplaySizeProvider: () -> Pair<Int, Int>,
    private val visualAnalyzerProvider: () -> NavVisualScreenAnalyzer?,
) {
    companion object {
        private const val TAG = "AADisplay_VoiceMicTap"
        private const val FRAME_CAPTURE_TIMEOUT_MS = 1_500L
    }

    private val inFlight = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "VoiceMicTap").apply { isDaemon = true }
    }

    fun triggerAsync(source: String, onFinished: (Boolean) -> Unit) {
        if (!inFlight.compareAndSet(false, true)) {
            Log.i(TAG, "triggerAsync skipped: already in flight (source=$source)")
            return
        }
        executor.execute {
            var success = false
            try {
                success = executeTrigger(source)
            } catch (e: Throwable) {
                Log.w(TAG, "executeTrigger failed (source=$source)", e)
                success = false
            } finally {
                inFlight.set(false)
                onFinished(success)
            }
        }
    }

    fun shutdown() {
        runCatching { executor.shutdownNow() }
    }

    private fun executeTrigger(source: String): Boolean {
        val displayId = displayIdProvider()
        val (vdWidth, vdHeight) = virtualDisplaySizeProvider()
        if (displayId == Display.INVALID_DISPLAY || vdWidth <= 0 || vdHeight <= 0) {
            Log.w(TAG, "executeTrigger aborted: invalid display state displayId=$displayId size=${vdWidth}x$vdHeight")
            return false
        }

        val (accPkg, initialNodes) = NavAccessibilityService.captureInteractiveNodes(displayId)
        val fgPkg = accPkg ?: NavNotificationBus.lastForegroundPackage
        val spec = VoiceMicSearchPolicy.specForPackage(fgPkg)
        Log.i(TAG, "executeTrigger start: source=$source pkg=$fgPkg spec=${spec.displayName} steps=${spec.steps.size}")

        if (spec.steps.size >= 2) {
            val finalStep = spec.steps.last()
            val existingMic = detectStepPoint(displayId, vdWidth, vdHeight, finalStep, initialNodes)
            if (VoiceMicSearchPolicy.shouldSkipFirstStep(existingMic != null) && existingMic != null) {
                Log.i(TAG, "mic already visible (${existingMic.reason}), skipping step 1")
                return injectTap(existingMic, vdWidth, vdHeight)
            }
        }

        for ((index, step) in spec.steps.withIndex()) {
            val nodes = if (index == 0) {
                initialNodes
            } else {
                NavAccessibilityService.captureInteractiveNodes(displayId).second
            }
            val point = detectStepPoint(displayId, vdWidth, vdHeight, step, nodes)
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
