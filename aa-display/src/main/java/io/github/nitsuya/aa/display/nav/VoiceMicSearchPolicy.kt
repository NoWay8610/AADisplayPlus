package io.github.nitsuya.aa.display.nav

data class UiClickableNode(
    val viewId: String?,
    val text: String?,
    val contentDescription: String?,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

data class OcrTextBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
}

data class NormalizedTapPoint(
    val xRatio: Float,
    val yRatio: Float,
    val reason: String,
)

data class VoiceTapStepSpec(
    val name: String,
    val viewIdKeywords: List<String>,
    val contentDescKeywords: List<String>,
    val textKeywords: List<String>,
    val ocrTextKeywords: List<String>,
    val ocrSearchBarRightEdgeFallback: Boolean = false,
    val searchBarKeywords: List<String> = DEFAULT_SEARCH_BAR_KEYWORDS,
    val excludeViewIdKeywords: List<String> = emptyList(),
    val waitAfterMs: Long = 0L,
) {
    companion object {
        val DEFAULT_MIC_VIEW_ID_KEYWORDS = listOf("mic", "voice", "speech", "audio_search", "voice_search")
        val DEFAULT_MIC_TEXT_KEYWORDS = listOf("音声", "マイク", "voice", "mic", "speak", "talk")
        val DEFAULT_SEARCH_VIEW_ID_KEYWORDS = listOf("search", "kensaku", "find", "destination")
        val DEFAULT_SEARCH_TEXT_KEYWORDS = listOf("検索", "目的地", "探す", "フリーワード", "どこへ", "search")
        val DEFAULT_SEARCH_BAR_KEYWORDS = listOf("検索", "目的地", "探す", "フリーワード", "どこへ", "行きたい", "search")
    }
}

data class AppVoiceTriggerSpec(
    val packageName: String,
    val displayName: String,
    val steps: List<VoiceTapStepSpec>,
)

object VoiceMicSearchPolicy {
    const val PKG_MOVILINK = "jp.co.toyotaconnected.tlbsapp"
    const val PKG_CARNAVITIME = "com.navitime.local.carnavitime"
    const val PKG_YAHOO_CARNAVI = "jp.co.yahoo.android.apps.navi"

    private val MIC_STEP = VoiceTapStepSpec(
        name = "mic_button",
        viewIdKeywords = VoiceTapStepSpec.DEFAULT_MIC_VIEW_ID_KEYWORDS,
        contentDescKeywords = VoiceTapStepSpec.DEFAULT_MIC_TEXT_KEYWORDS,
        textKeywords = VoiceTapStepSpec.DEFAULT_MIC_TEXT_KEYWORDS,
        ocrTextKeywords = listOf("音声", "マイク", "voice", "mic"),
        ocrSearchBarRightEdgeFallback = true,
        excludeViewIdKeywords = listOf("stop_voice", "voice_guide", "mute", "volume"),
    )

    private val SEARCH_STEP = VoiceTapStepSpec(
        name = "search_button",
        viewIdKeywords = VoiceTapStepSpec.DEFAULT_SEARCH_VIEW_ID_KEYWORDS,
        contentDescKeywords = VoiceTapStepSpec.DEFAULT_SEARCH_TEXT_KEYWORDS,
        textKeywords = VoiceTapStepSpec.DEFAULT_SEARCH_TEXT_KEYWORDS,
        ocrTextKeywords = listOf("検索", "目的地", "探す", "フリーワード", "どこへ", "search"),
        ocrSearchBarRightEdgeFallback = false,
        waitAfterMs = 700L,
    )

    private val VOICE_CANCEL_STEP = VoiceTapStepSpec(
        name = "voice_cancel",
        viewIdKeywords = listOf("voice_cancel", "cancel_voice", "speech_cancel", "btn_cancel", "cancel_btn", "cancel"),
        contentDescKeywords = listOf("キャンセル", "音声入力をキャンセル", "音声認識を中止", "cancel", "close"),
        textKeywords = listOf("キャンセル", "やめる", "cancel"),
        ocrTextKeywords = listOf("キャンセル", "やめる", "cancel"),
        ocrSearchBarRightEdgeFallback = false,
        excludeViewIdKeywords = listOf("guide_stop", "stop_guide", "end_route", "route_cancel", "stop_voice_guide"),
    )

    private val CURRENT_LOCATION_STEP = VoiceTapStepSpec(
        name = "current_location",
        viewIdKeywords = listOf("following_me", "current_location", "my_location", "recenter", "return_current", "car_pos", "self_pos"),
        contentDescKeywords = listOf("現在地", "現在位置", "自車位置", "現在地に戻る", "my location", "current location", "recenter"),
        textKeywords = listOf("現在地", "現在位置", "自車位置"),
        ocrTextKeywords = listOf("現在地", "現在位置", "自車位置"),
        ocrSearchBarRightEdgeFallback = false,
        excludeViewIdKeywords = listOf("guide_stop", "search", "menu"),
    )

    private val SPEECH_RECOGNIZER_PACKAGES = setOf(
        "com.google.android.googlequicksearchbox",
        "com.google.android.tts",
        "com.google.android.as",
        "com.samsung.android.bixby.agent",
    )

    private val VOICE_LISTENING_TEXT_KEYWORDS = listOf(
        "話しかけて",
        "お話し",
        "聞き取り",
        "音声認識",
        "音声入力中",
        "マイクに向かって",
        "speak now",
        "listening",
        "try saying",
    )

    private val VOICE_LISTENING_VIEW_ID_KEYWORDS = listOf(
        "voice_listening",
        "voice_recog",
        "voice_input",
        "speech_input",
        "voice_dialog",
        "voice_wave",
    )

    private val YAHOO_MIC_STEP = MIC_STEP.copy(
        viewIdKeywords = MIC_STEP.viewIdKeywords + "icon_right",
        ocrSearchBarRightEdgeFallback = false,
    )

    private val BUILTIN_SPECS: Map<String, AppVoiceTriggerSpec> = mapOf(
        PKG_MOVILINK to AppVoiceTriggerSpec(
            packageName = PKG_MOVILINK,
            displayName = "MoviLink",
            steps = listOf(MIC_STEP),
        ),
        PKG_CARNAVITIME to AppVoiceTriggerSpec(
            packageName = PKG_CARNAVITIME,
            displayName = "カーナビタイム",
            steps = listOf(MIC_STEP),
        ),
        PKG_YAHOO_CARNAVI to AppVoiceTriggerSpec(
            packageName = PKG_YAHOO_CARNAVI,
            displayName = "Yahoo!カーナビ",
            steps = listOf(SEARCH_STEP, YAHOO_MIC_STEP),
        ),
    )

    private val GENERIC_SPEC = AppVoiceTriggerSpec(
        packageName = "*",
        displayName = "Generic",
        steps = listOf(MIC_STEP),
    )

    fun specForPackage(packageName: String?): AppVoiceTriggerSpec {
        if (packageName.isNullOrBlank()) return GENERIC_SPEC
        return BUILTIN_SPECS[packageName] ?: GENERIC_SPEC
    }

    fun shouldSkipFirstStep(micAlreadyFound: Boolean): Boolean = micAlreadyFound

    fun isVoiceInputModeActive(
        foregroundPackage: String?,
        nodes: List<UiClickableNode>,
        displayWidth: Int,
        displayHeight: Int,
        sessionActive: Boolean,
    ): Boolean {
        if (!foregroundPackage.isNullOrBlank() && foregroundPackage in SPEECH_RECOGNIZER_PACKAGES) {
            return true
        }
        for (node in nodes) {
            val viewIdLower = node.viewId?.lowercase().orEmpty()
            if (VOICE_LISTENING_VIEW_ID_KEYWORDS.any { viewIdLower.contains(it) }) {
                return true
            }
            val descLower = node.contentDescription?.lowercase().orEmpty()
            val textLower = node.text?.lowercase().orEmpty()
            if (VOICE_LISTENING_TEXT_KEYWORDS.any { descLower.contains(it) || textLower.contains(it) }) {
                return true
            }
        }
        if (sessionActive &&
            nodes.isNotEmpty() &&
            specForPackage(foregroundPackage).steps.size == 1 &&
            findBestUiNodePoint(nodes, MIC_STEP, displayWidth, displayHeight) == null
        ) {
            return true
        }
        return false
    }

    fun findVoiceCancelPoint(
        nodes: List<UiClickableNode>,
        displayWidth: Int,
        displayHeight: Int,
    ): NormalizedTapPoint? = findBestUiNodePoint(nodes, VOICE_CANCEL_STEP, displayWidth, displayHeight)

    fun findCurrentLocationButtonPoint(
        nodes: List<UiClickableNode>,
        displayWidth: Int,
        displayHeight: Int,
    ): NormalizedTapPoint? = findBestUiNodePoint(nodes, CURRENT_LOCATION_STEP, displayWidth, displayHeight)

    fun findBestUiNodePoint(
        nodes: List<UiClickableNode>,
        step: VoiceTapStepSpec,
        displayWidth: Int,
        displayHeight: Int,
    ): NormalizedTapPoint? {
        if (displayWidth <= 0 || displayHeight <= 0 || nodes.isEmpty()) return null

        var bestNode: UiClickableNode? = null
        var bestScore = Int.MIN_VALUE
        var bestReason = ""

        for (node in nodes) {
            if (node.width <= 0 || node.height <= 0) continue
            if (node.right <= 0 || node.bottom <= 0 || node.left >= displayWidth || node.top >= displayHeight) continue
            // Skip full-screen container nodes
            if (node.width >= (displayWidth * 0.92f) && node.height >= (displayHeight * 0.75f)) continue

            val viewIdLower = node.viewId?.lowercase().orEmpty()
            if (step.excludeViewIdKeywords.any { viewIdLower.contains(it.lowercase()) }) continue
            val descLower = node.contentDescription?.lowercase().orEmpty()
            val textLower = node.text?.lowercase().orEmpty()

            var score = 0
            var matchedReason: String? = null

            val descHit = step.contentDescKeywords.firstOrNull { descLower.contains(it.lowercase()) }
            if (descHit != null) {
                score += 60
                matchedReason = "ui_desc:$descHit"
            }

            val idHit = step.viewIdKeywords.firstOrNull { viewIdLower.contains(it.lowercase()) }
            if (idHit != null) {
                score += 50
                if (matchedReason == null) matchedReason = "ui_id:$idHit"
            }

            val textHit = step.textKeywords.firstOrNull { textLower.contains(it.lowercase()) }
            if (textHit != null) {
                score += 45
                if (matchedReason == null) matchedReason = "ui_text:$textHit"
            }

            if (matchedReason == null) continue

            if (node.clickable) score += 20
            // Prefer compact button-like bounds over wide containers
            if (node.width <= (displayWidth * 0.35f)) score += 10
            if (node.height <= (displayHeight * 0.2f)) score += 10

            // For wide search bar nodes on a mic step, avoid tapping dead center (which opens keyboard instead of mic)
            if (step.name == "mic_button" && node.width > (displayWidth * 0.45f) && node.height < (displayHeight * 0.16f)) {
                score -= 25
            }

            if (score > bestScore) {
                bestScore = score
                bestNode = node
                bestReason = matchedReason
            }
        }

        val target = bestNode ?: return null
        val xRatio = (target.centerX / displayWidth.toFloat()).coerceIn(0f, 1f)
        val yRatio = (target.centerY / displayHeight.toFloat()).coerceIn(0f, 1f)
        return NormalizedTapPoint(xRatio = xRatio, yRatio = yRatio, reason = bestReason)
    }

    fun findBestOcrPoint(
        boxes: List<OcrTextBox>,
        step: VoiceTapStepSpec,
        imageWidth: Int,
        imageHeight: Int,
    ): NormalizedTapPoint? {
        if (imageWidth <= 0 || imageHeight <= 0 || boxes.isEmpty()) return null

        // Pass 1: Direct OCR keyword match (e.g. "音声", "マイク", "検索")
        var bestDirect: OcrTextBox? = null
        var bestDirectScore = Int.MIN_VALUE
        var bestDirectReason = ""
        for (box in boxes) {
            if (box.width <= 0 || box.height <= 0) continue
            val normalized = box.text.trim().lowercase()
            if (normalized.isEmpty()) continue
            val hit = step.ocrTextKeywords.firstOrNull { normalized.contains(it.lowercase()) } ?: continue
            var score = 50
            if (normalized == hit.lowercase()) score += 20
            // Avoid matching giant text blocks
            if (box.height <= (imageHeight * 0.12f)) score += 10
            if (score > bestDirectScore) {
                bestDirectScore = score
                bestDirect = box
                bestDirectReason = "ocr_text:$hit"
            }
        }
        if (bestDirect != null) {
            return NormalizedTapPoint(
                xRatio = (bestDirect.centerX / imageWidth.toFloat()).coerceIn(0f, 1f),
                yRatio = (bestDirect.centerY / imageHeight.toFloat()).coerceIn(0f, 1f),
                reason = bestDirectReason,
            )
        }

        // Pass 2: Search-bar right-edge fallback for mic buttons drawn as icon-only inside a search box
        if (!step.ocrSearchBarRightEdgeFallback) return null
        val barBox = boxes
            .filter { it.width > 0 && it.height > 0 && it.height <= (imageHeight * 0.14f) }
            .filter { box ->
                val lower = box.text.trim().lowercase()
                step.searchBarKeywords.any { lower.contains(it.lowercase()) }
            }
            .maxByOrNull { it.width }
            ?: return null

        // Estimate right edge of the enclosing search bar:
        // If text already spans near right side, tap slightly inside its right side;
        // otherwise place at symmetric margin relative to left edge (typical full-width search bar).
        val estimatedBarRight = if (barBox.right > imageWidth * 0.72f) {
            barBox.right.toFloat()
        } else {
            val leftMargin = barBox.left.toFloat().coerceIn(imageWidth * 0.02f, imageWidth * 0.18f)
            (imageWidth.toFloat() - leftMargin)
        }
        val tapX = (estimatedBarRight - imageWidth * 0.055f).coerceIn(imageWidth * 0.7f, imageWidth * 0.96f)
        val tapY = barBox.centerY.coerceIn(0f, imageHeight.toFloat())
        return NormalizedTapPoint(
            xRatio = (tapX / imageWidth.toFloat()).coerceIn(0f, 1f),
            yRatio = (tapY / imageHeight.toFloat()).coerceIn(0f, 1f),
            reason = "ocr_search_bar_right:${barBox.text.trim().take(12)}",
        )
    }
}
