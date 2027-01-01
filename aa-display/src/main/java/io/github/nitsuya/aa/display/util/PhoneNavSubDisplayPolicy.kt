package io.github.nitsuya.aa.display.util

import kotlin.math.abs
import kotlin.math.roundToInt

enum class PhoneNavSubDisplayFitMode(val configValue: String) {
    FIT_VERTICAL("fit_vertical"),
    FIT_WIDTH_CROP_TOP("fit_width_crop_top"),
    FIT_WIDTH_CROP_BOTTOM("fit_width_crop_bottom");

    companion object {
        fun fromConfig(raw: String?): PhoneNavSubDisplayFitMode {
            val normalized = raw?.trim()
            return entries.firstOrNull { it.configValue.equals(normalized, ignoreCase = true) }
                ?: FIT_VERTICAL
        }
    }
}

enum class PhoneDisplayPriorState {
    NORMAL_ON,
    PHYSICAL_POWER_OFF,
    BLACKOUT_OVERLAY,
}

data class ImageFitTransform(
    val scale: Float,
    val dx: Float,
    val dy: Float,
)

data class ColumnCropRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class ColumnPanelShape(
    val leftRatio: Float,
    val topRatio: Float,
    val rightRatio: Float,
    val bottomRatio: Float,
    val topCornerRadiusRatio: Float = 0f,
    val bottomCornerRadiusRatio: Float = 0f,
    val isPill: Boolean = false,
)

data class PanelShapeStabilizerState(
    val stableShapes: List<ColumnPanelShape>? = null,
    val pendingShapes: List<ColumnPanelShape>? = null,
    val pendingCount: Int = 0,
)

data class UiPanelNode(
    val viewId: String?,
    val className: String?,
    val text: String?,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val depth: Int,
)

object PhoneNavSubDisplayPolicy {
    const val DEFAULT_LANDSCAPE_COLUMN_WIDTH_RATIO = 0.25f
    const val MIN_LANDSCAPE_COLUMN_WIDTH_RATIO = 0.12f
    const val MAX_LANDSCAPE_COLUMN_WIDTH_RATIO = 0.55f
    const val COLUMN_RIGHT_MARGIN_RATIO = 0.005f

    const val PANEL_STABILIZE_DEADBAND = 0.025f
    const val PANEL_SETTLE_CONFIRM_FRAMES = 2

    const val DEFAULT_YAHOO_RIGHT_COLUMN_LEFT_RATIO = 0.82f
    const val MIN_YAHOO_RIGHT_COLUMN_LEFT_RATIO = 0.55f
    const val MAX_YAHOO_RIGHT_COLUMN_LEFT_RATIO = 0.90f
    const val YAHOO_LAYOUT_SWITCH_THRESHOLD = 0.04f

    fun shouldShowPhoneNavSubDisplay(
        featureEnabled: Boolean,
        clusterRelayEnabled: Boolean,
        clusterStarted: Boolean,
        navActiveOnCluster: Boolean,
        hasClusterGuidance: Boolean,
        hasVerifiedVisualGuidance: Boolean,
    ): Boolean {
        if (!featureEnabled) return false
        return if (clusterRelayEnabled) {
            if (clusterStarted) {
                navActiveOnCluster && hasClusterGuidance
            } else {
                hasClusterGuidance
            }
        } else {
            hasVerifiedVisualGuidance
        }
    }

    fun computeImageFitTransform(
        bitmapWidth: Int,
        bitmapHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
        fitMode: PhoneNavSubDisplayFitMode,
    ): ImageFitTransform {
        if (bitmapWidth <= 0 || bitmapHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) {
            return ImageFitTransform(scale = 1f, dx = 0f, dy = 0f)
        }
        val bw = bitmapWidth.toFloat()
        val bh = bitmapHeight.toFloat()
        val vw = viewWidth.toFloat()
        val vh = viewHeight.toFloat()

        return when (fitMode) {
            PhoneNavSubDisplayFitMode.FIT_VERTICAL -> {
                val scale = minOf(vw / bw, vh / bh)
                val dx = (vw - bw * scale) / 2f
                val dy = (vh - bh * scale) / 2f
                ImageFitTransform(scale = scale, dx = dx, dy = dy)
            }
            PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_TOP -> {
                val scale = vw / bw
                val scaledH = bh * scale
                val dy = if (scaledH > vh) vh - scaledH else (vh - scaledH) / 2f
                ImageFitTransform(scale = scale, dx = 0f, dy = dy)
            }
            PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_BOTTOM -> {
                val scale = vw / bw
                val scaledH = bh * scale
                val dy = if (scaledH > vh) 0f else (vh - scaledH) / 2f
                ImageFitTransform(scale = scale, dx = 0f, dy = dy)
            }
        }
    }

    fun computeNavColumnCropRect(
        frameWidth: Int,
        frameHeight: Int,
        bannerLeftRatio: Float?,
        bannerRightRatio: Float?,
        cachedColumnWidthRatio: Float?,
    ): ColumnCropRect? {
        if (frameWidth <= 0 || frameHeight <= 0) return null
        if (frameWidth <= frameHeight) {
            return ColumnCropRect(left = 0, top = 0, right = frameWidth, bottom = frameHeight)
        }
        val rightRatio = when {
            bannerLeftRatio != null &&
                bannerRightRatio != null &&
                bannerLeftRatio <= 0.15f &&
                bannerRightRatio in 0.12f..0.60f -> {
                (bannerRightRatio + COLUMN_RIGHT_MARGIN_RATIO)
                    .coerceIn(MIN_LANDSCAPE_COLUMN_WIDTH_RATIO, MAX_LANDSCAPE_COLUMN_WIDTH_RATIO)
            }
            cachedColumnWidthRatio != null &&
                cachedColumnWidthRatio in MIN_LANDSCAPE_COLUMN_WIDTH_RATIO..MAX_LANDSCAPE_COLUMN_WIDTH_RATIO -> {
                cachedColumnWidthRatio
            }
            else -> DEFAULT_LANDSCAPE_COLUMN_WIDTH_RATIO
        }
        val rightPx = computeColumnWidthPx(frameWidth, frameHeight, rightRatio)
        return ColumnCropRect(left = 0, top = 0, right = rightPx, bottom = frameHeight)
    }

    fun computeColumnWidthPx(
        totalWidth: Int,
        totalHeight: Int,
        rightRatio: Float,
    ): Int {
        if (totalWidth <= 0 || totalHeight <= 0) return 0
        if (totalWidth <= totalHeight) return totalWidth
        val computed = (totalWidth * rightRatio).roundToInt().coerceIn(1, totalWidth)
        return (computed - 1).coerceAtLeast(1)
    }

    fun detectGuidanceWindowRightRatio(
        pixels: IntArray,
        width: Int,
        height: Int,
        bannerRightRatio: Float,
    ): Float? {
        if (width < 32 || height < 32 || pixels.size < width * height) return null
        val bannerRightX = (bannerRightRatio * width).roundToInt().coerceIn(2, width - 2)
        val xStart = (bannerRightX - (width * 0.015f).roundToInt()).coerceAtLeast(2)
        val xEnd = (bannerRightX + (width * 0.045f).roundToInt()).coerceAtMost(width - 2)
        if (xStart > xEnd) return null

        val sampledRows = (height + 1) / 2
        if (sampledRows <= 0) return null

        var bestX = -1
        var bestEdgeRows = 0
        for (x in xStart..xEnd) {
            var edgeRows = 0
            var y = 0
            while (y < height) {
                val rowOffset = y * width
                if (colorDiffL1(pixels[rowOffset + x], pixels[rowOffset + x + 1]) >= 54 &&
                    colorDiffL1(pixels[rowOffset + x - 2], pixels[rowOffset + x]) <= 36
                ) {
                    edgeRows++
                }
                y += 2
            }
            if (edgeRows > bestEdgeRows) {
                bestEdgeRows = edgeRows
                bestX = x
            }
        }
        if (bestX < 0 || bestEdgeRows.toFloat() / sampledRows.toFloat() < 0.22f) {
            return null
        }
        return ((bestX + 1).toFloat() / width.toFloat())
            .coerceIn(MIN_LANDSCAPE_COLUMN_WIDTH_RATIO, MAX_LANDSCAPE_COLUMN_WIDTH_RATIO)
    }

    private fun isEndButtonRed(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return r >= 175 && g in 35..155 && b in 30..145 && (r - g) >= 55 && (r - b) >= 60
    }

    private fun isProgressBarPixel(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val isBlue = b >= 145 && (b - r) >= 50
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val isLightBar = minC >= 165 && (maxC - minC) <= 45
        return isBlue || isLightBar
    }

    private fun isLaneCardBlue(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return b >= 150 && (b - r) >= 75 && (b - g) >= 35
    }

    private fun isLaneCardPinColor(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val isRedPin = r >= 175 && (r - g) >= 60 && (r - b) >= 60
        val isGreenPin = g >= 165 && (g - r) >= 45 && (g - b) >= 45
        val isPurplePin = r >= 130 && b >= 175 && (b - g) >= 45 && (r - g) >= 25
        return isRedPin || isGreenPin || isPurplePin
    }

    private fun arePanelShapesClose(
        a: List<ColumnPanelShape>,
        b: List<ColumnPanelShape>,
        tolerance: Float,
    ): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            val s1 = a[i]
            val s2 = b[i]
            if (s1.isPill != s2.isPill ||
                abs(s1.topRatio - s2.topRatio) > tolerance ||
                abs(s1.bottomRatio - s2.bottomRatio) > tolerance ||
                abs(s1.leftRatio - s2.leftRatio) > tolerance ||
                abs(s1.rightRatio - s2.rightRatio) > tolerance
            ) {
                return false
            }
        }
        return true
    }

    fun stabilizeMoviLinkPanelShapes(
        state: PanelShapeStabilizerState,
        detected: List<ColumnPanelShape>?,
        confirmFrames: Int = PANEL_SETTLE_CONFIRM_FRAMES,
    ): Pair<PanelShapeStabilizerState, List<ColumnPanelShape>?> {
        if (detected == null) {
            return PanelShapeStabilizerState() to null
        }
        val current = state.stableShapes
        if (current != null && arePanelShapesClose(current, detected, PANEL_STABILIZE_DEADBAND)) {
            return PanelShapeStabilizerState(stableShapes = current) to current
        }
        val matchesPending = state.pendingShapes != null &&
            arePanelShapesClose(state.pendingShapes, detected, 0.020f)
        val nextCount = if (matchesPending) state.pendingCount + 1 else 1
        return if (nextCount >= confirmFrames.coerceAtLeast(1)) {
            PanelShapeStabilizerState(stableShapes = detected) to detected
        } else {
            PanelShapeStabilizerState(
                stableShapes = null,
                pendingShapes = detected,
                pendingCount = nextCount,
            ) to null
        }
    }

    fun extractPanelShapesFromUiNodes(
        rootLeft: Int,
        rootTop: Int,
        rootWidth: Int,
        rootHeight: Int,
        columnRightRatio: Float,
        nodes: List<UiPanelNode>,
        bannerTopRatio: Float? = null,
        bannerBottomRatio: Float? = null,
    ): List<ColumnPanelShape>? {
        if (rootWidth <= 0 ||
            rootHeight <= 0 ||
            columnRightRatio !in MIN_LANDSCAPE_COLUMN_WIDTH_RATIO..MAX_LANDSCAPE_COLUMN_WIDTH_RATIO ||
            nodes.isEmpty()
        ) {
            return null
        }

        val colRightVd = rootWidth.toFloat() * columnRightRatio
        val vdH = rootHeight.toFloat()

        fun moviLinkViewId(viewId: String?): String =
            if (viewId != null && viewId.startsWith("jp.co.toyotaconnected.tlbsapp:id/")) {
                viewId.substring("jp.co.toyotaconnected.tlbsapp:id/".length)
            } else {
                ""
            }

        val moviLinkWhitelistIds = setOf(
            "forward_route_info_frame",
            "nav_hmi_lane_list_info_1st",
            "nav_hmi_lane_list_info_2nd",
            "nav_hmi_lane_list_info_3rd",
            "turn_list",
            "zoom_in_guidance_frame",
            "eta_frame",
            "nav_hmi_expandable_eta",
            "demo_speed_select_card",
        )
        val moviLinkTransparentContainerIds = setOf(
            "forward_route_info_frame_option_anim_view",
            "route_guide_frame_left_pain",
            "route_guide_header_frame",
            "nav_hmi_lane_list_info_frame",
            "forward_route_info_frame_option_frame",
            "forward_route_info_frame_option",
        )

        data class WhitelistMatch(
            val id: String,
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
        )

        val whitelisted = ArrayList<WhitelistMatch>(8)
        for (node in nodes) {
            val id = moviLinkViewId(node.viewId)
            if (id !in moviLinkWhitelistIds) continue
            val l = (node.left - rootLeft) / colRightVd
            val r = (node.right - rootLeft) / colRightVd
            val t = (node.top - rootTop) / vdH
            val b = (node.bottom - rootTop) / vdH
            val w = r - l
            val h = b - t
            if (l >= -0.02f && r <= 1.08f && w >= 0.70f && h in 0.040f..0.995f && b > 0.01f && t < 0.99f) {
                whitelisted.add(WhitelistMatch(id, l, t, r, b))
            }
        }
        if (whitelisted.isNotEmpty()) {
            val hasEtaFrame = whitelisted.any { it.id == "eta_frame" }
            val filtered = if (hasEtaFrame) {
                whitelisted.filterNot { it.id == "nav_hmi_expandable_eta" }
            } else {
                whitelisted
            }
            val shapes = ArrayList<ColumnPanelShape>(filtered.size)
            for (m in filtered) {
                val l = m.left.coerceIn(0f, 1f)
                val t = m.top.coerceIn(0f, 1f)
                val r = m.right.coerceIn(l, 1f)
                val b = m.bottom.coerceIn(t, 1f)
                val shape = when (m.id) {
                    "forward_route_info_frame" -> {
                        val pl = (l + 0.005f).coerceAtMost(r - 0.05f)
                        val pr = (r - 0.005f).coerceAtLeast(pl + 0.05f)
                        val pt = (t + 0.006f).coerceAtMost(b - 0.03f)
                        val pb = (b - 0.003f).coerceAtLeast(pt + 0.03f)
                        ColumnPanelShape(
                            leftRatio = pl,
                            topRatio = pt,
                            rightRatio = pr,
                            bottomRatio = pb,
                            topCornerRadiusRatio = 0.052f,
                            bottomCornerRadiusRatio = 0.052f,
                        )
                    }
                    "nav_hmi_lane_list_info_1st",
                    "nav_hmi_lane_list_info_2nd",
                    "nav_hmi_lane_list_info_3rd",
                    -> {
                        val pl = (l + 0.004f).coerceAtMost(r - 0.05f)
                        val pr = (r - 0.004f).coerceAtLeast(pl + 0.05f)
                        val pt = (t + 0.002f).coerceAtMost(b - 0.02f)
                        val pb = (b - 0.002f).coerceAtLeast(pt + 0.02f)
                        ColumnPanelShape(
                            leftRatio = pl,
                            topRatio = pt,
                            rightRatio = pr,
                            bottomRatio = pb,
                            isPill = true,
                        )
                    }
                    "turn_list" -> {
                        val pr = (r - 0.004f).coerceAtLeast(l + 0.05f)
                        val pb = (b - 0.003f).coerceAtLeast(t + 0.10f)
                        ColumnPanelShape(
                            leftRatio = l,
                            topRatio = t,
                            rightRatio = pr,
                            bottomRatio = pb,
                            topCornerRadiusRatio = 0f,
                            bottomCornerRadiusRatio = 0.060f,
                        )
                    }
                    "zoom_in_guidance_frame" -> {
                        ColumnPanelShape(
                            leftRatio = l,
                            topRatio = t,
                            rightRatio = r,
                            bottomRatio = b,
                            topCornerRadiusRatio = 0f,
                            bottomCornerRadiusRatio = 0f,
                        )
                    }
                    else -> {
                        // eta_frame / nav_hmi_expandable_eta / demo_speed_select_card
                        val pr = (r - 0.004f).coerceAtLeast(l + 0.05f)
                        val pt = (t + 0.003f).coerceAtMost(b - 0.03f)
                        ColumnPanelShape(
                            leftRatio = l,
                            topRatio = pt,
                            rightRatio = pr,
                            bottomRatio = b,
                            topCornerRadiusRatio = 0.062f,
                            bottomCornerRadiusRatio = 0f,
                        )
                    }
                }
                shapes.add(shape)
            }
            shapes.sortBy { it.topRatio }
            if (shapes.isEmpty()) return null
            if (bannerTopRatio != null && bannerBottomRatio != null && bannerBottomRatio > bannerTopRatio) {
                val minOverlap = (bannerBottomRatio - bannerTopRatio) * 0.50f
                val coversBanner = shapes.any { s ->
                    (minOf(s.bottomRatio, bannerBottomRatio) - maxOf(s.topRatio, bannerTopRatio)) >= minOverlap
                }
                if (!coversBanner) return null
            }
            return shapes
        }

        data class NormCandidate(
            val left: Float,
            val top: Float,
            val right: Float,
            val bottom: Float,
            val depth: Int,
        )

        val candidates = ArrayList<NormCandidate>(nodes.size)
        for (node in nodes) {
            if (moviLinkViewId(node.viewId) in moviLinkTransparentContainerIds) continue
            val l = (node.left - rootLeft) / colRightVd
            val r = (node.right - rootLeft) / colRightVd
            val t = (node.top - rootTop) / vdH
            val b = (node.bottom - rootTop) / vdH
            val w = r - l
            val h = b - t
            if (l >= -0.02f && r <= 1.08f && w >= 0.70f && h in 0.045f..0.995f) {
                candidates.add(NormCandidate(l, t, r, b, node.depth))
            }
        }
        if (candidates.isEmpty()) return null

        val endButtonNodes = nodes.filter { it.text?.contains("終了") == true }
        fun endButtonTopOffsetIn(p: NormCandidate): Float? {
            var minOffset: Float? = null
            for (en in endButtonNodes) {
                val el = (en.left - rootLeft) / colRightVd
                val er = (en.right - rootLeft) / colRightVd
                val et = (en.top - rootTop) / vdH
                val eb = (en.bottom - rootTop) / vdH
                val cx = (el + er) * 0.5f
                val cy = (et + eb) * 0.5f
                if (cx in (p.left - 0.02f)..(p.right + 0.02f) && cy in (p.top - 0.01f)..(p.bottom + 0.01f)) {
                    val off = et - p.top
                    if (minOffset == null || off < minOffset) {
                        minOffset = off
                    }
                }
            }
            return minOffset
        }

        fun hasEndButtonNearTop(p: NormCandidate): Boolean {
            val off = endButtonTopOffsetIn(p)
            return off != null && off in -0.02f..0.11f
        }

        fun isTransparentBottomSheetHost(p: NormCandidate): Boolean {
            val off = endButtonTopOffsetIn(p)
            return off != null && off > 0.11f
        }

        // Drop transparent wrapper containers:
        // - BottomSheet host wrappers whose "終了" button sits far below their top (> 0.11f)
        // - Wrappers whose deeper enclosed candidates split into >= 2 Y-intervals with gap >= 0.010f
        // - Mid-column lane-list containers wrapping >= 2 stacked touching pill-sized children
        // Never drop bottom-anchored ETA / Expanded Drawer containers holding "終了" near their top
        val nonWrappers = candidates.filter { p ->
            if (isTransparentBottomSheetHost(p)) {
                return@filter false
            }
            if (p.bottom >= 0.96f && p.top > 0.10f && hasEndButtonNearTop(p)) {
                return@filter true
            }
            val enclosed = candidates
                .filter { c ->
                    c.depth > p.depth &&
                        c.top >= p.top - 0.01f &&
                        c.bottom <= p.bottom + 0.01f &&
                        (c.bottom - c.top) < (p.bottom - p.top) - 0.02f
                }
                .sortedBy { it.top }
            if (enclosed.size < 2) {
                true
            } else {
                var mergedEnd = enclosed[0].bottom
                var hasSplitGap = false
                for (i in 1 until enclosed.size) {
                    val c = enclosed[i]
                    if (c.top - mergedEnd >= 0.010f) {
                        hasSplitGap = true
                        break
                    }
                    if (c.bottom > mergedEnd) {
                        mergedEnd = c.bottom
                    }
                }
                val isLaneListWrapper = p.top >= 0.10f &&
                    p.bottom <= 0.80f &&
                    (p.bottom - p.top) in 0.12f..0.40f &&
                    run {
                        var stackedCount = 0
                        var lastBottom = Float.NEGATIVE_INFINITY
                        for (c in enclosed) {
                            val ch = c.bottom - c.top
                            if (ch in 0.045f..0.115f && c.top >= lastBottom - 0.012f) {
                                stackedCount++
                                lastBottom = c.bottom
                            }
                        }
                        stackedCount >= 2
                    }
                !hasSplitGap && !isLaneListWrapper
            }
        }
        if (nonWrappers.isEmpty()) return null

        // Deduplicate nested wrappers of the same panel (prefer shallowest, then tallest)
        val sorted = nonWrappers.sortedWith(
            compareBy<NormCandidate>({ it.depth }, { -(it.bottom - it.top) }),
        )
        val kept = ArrayList<NormCandidate>(sorted.size)
        for (c in sorted) {
            val covered = kept.any { k ->
                k.top <= c.top + 0.012f && k.bottom >= c.bottom - 0.012f
            }
            if (!covered) {
                kept.add(c)
            }
        }
        if (kept.isEmpty()) return null

        kept.sortBy { it.top }

        val shapes = ArrayList<ColumnPanelShape>(kept.size)
        for (p in kept) {
            val l = p.left.coerceIn(0f, 1f)
            val t = p.top.coerceIn(0f, 1f)
            val r = p.right.coerceIn(l, 1f)
            val b = p.bottom.coerceIn(t, 1f)
            val h = b - t
            val hasEndBtn = hasEndButtonNearTop(p)

            val shape = when {
                // Floating lane card pill
                t >= 0.10f && b <= 0.82f && h in 0.045f..0.115f && l >= 0.012f -> {
                    val pl = (l + 0.004f).coerceAtMost(r - 0.05f)
                    val pr = (r - 0.004f).coerceAtLeast(pl + 0.05f)
                    val pt = (t + 0.002f).coerceAtMost(b - 0.02f)
                    val pb = (b - 0.002f).coerceAtLeast(pt + 0.02f)
                    ColumnPanelShape(leftRatio = pl, topRatio = pt, rightRatio = pr, bottomRatio = pb, isPill = true)
                }
                // Floating blue banner
                t <= 0.035f && b <= 0.25f && l >= 0.012f -> {
                    val pl = (l + 0.005f).coerceAtMost(r - 0.05f)
                    val pr = (r - 0.005f).coerceAtLeast(pl + 0.05f)
                    val pt = (t + 0.006f).coerceAtMost(b - 0.03f)
                    val pb = (b - 0.003f).coerceAtLeast(pt + 0.03f)
                    ColumnPanelShape(
                        leftRatio = pl,
                        topRatio = pt,
                        rightRatio = pr,
                        bottomRatio = pb,
                        topCornerRadiusRatio = 0.052f,
                        bottomCornerRadiusRatio = 0.052f,
                    )
                }
                // Turn list card
                t <= 0.015f && b > 0.18f && l < 0.02f -> {
                    val pr = (r - 0.004f).coerceAtLeast(l + 0.05f)
                    val pb = (b - 0.015f).coerceAtLeast(t + 0.10f)
                    ColumnPanelShape(
                        leftRatio = l,
                        topRatio = t,
                        rightRatio = pr,
                        bottomRatio = pb,
                        topCornerRadiusRatio = 0f,
                        bottomCornerRadiusRatio = 0.060f,
                    )
                }
                // Bottom ETA card / Expanded drawer
                b >= 0.96f && l < 0.02f && (t >= 0.75f || hasEndBtn) -> {
                    val pr = (r - 0.004f).coerceAtLeast(l + 0.05f)
                    val pt = (t + 0.005f).coerceAtMost(b - 0.05f)
                    ColumnPanelShape(
                        leftRatio = l,
                        topRatio = pt,
                        rightRatio = pr,
                        bottomRatio = b,
                        topCornerRadiusRatio = 0.062f,
                        bottomCornerRadiusRatio = 0f,
                    )
                }
                // Bottom 3D/2D branch diagram
                b >= 0.96f && l < 0.02f -> {
                    ColumnPanelShape(
                        leftRatio = l,
                        topRatio = t,
                        rightRatio = r,
                        bottomRatio = b,
                        topCornerRadiusRatio = 0f,
                        bottomCornerRadiusRatio = 0f,
                    )
                }
                // Default rounded card
                else -> {
                    ColumnPanelShape(
                        leftRatio = l,
                        topRatio = t,
                        rightRatio = r,
                        bottomRatio = b,
                        topCornerRadiusRatio = 0.045f,
                        bottomCornerRadiusRatio = 0.045f,
                    )
                }
            }
            shapes.add(shape)
        }
        if (shapes.isEmpty()) return null
        if (bannerTopRatio != null && bannerBottomRatio != null && bannerBottomRatio > bannerTopRatio) {
            val minOverlap = (bannerBottomRatio - bannerTopRatio) * 0.50f
            val coversBanner = shapes.any { s ->
                (minOf(s.bottomRatio, bannerBottomRatio) - maxOf(s.topRatio, bannerTopRatio)) >= minOverlap
            }
            if (!coversBanner) return null
        }
        return shapes
    }

    fun extractMoviLinkPanelShapes(
        pixels: IntArray,
        width: Int,
        height: Int,
        columnRightRatio: Float,
        bannerLeftRatio: Float?,
        bannerTopRatio: Float?,
        bannerRightRatio: Float?,
        bannerBottomRatio: Float?,
    ): List<ColumnPanelShape>? {
        if (width < 32 ||
            height < 32 ||
            width <= height ||
            pixels.size < width * height ||
            columnRightRatio !in MIN_LANDSCAPE_COLUMN_WIDTH_RATIO..MAX_LANDSCAPE_COLUMN_WIDTH_RATIO ||
            bannerTopRatio == null ||
            bannerBottomRatio == null ||
            bannerBottomRatio <= bannerTopRatio
        ) {
            return null
        }

        val colRightX = ((columnRightRatio * width).roundToInt() - 1).coerceIn(8, width - 1)
        val colW = colRightX + 1
        val bTop = bannerTopRatio.coerceIn(0f, 1f)
        val bBot = bannerBottomRatio.coerceIn(bTop, 1f)
        val bannerH = (bBot - bTop).coerceAtLeast(0.04f)
        val bBotY = (bBot * height).roundToInt().coerceIn(1, height - 1)

        val bannerColLeft = bannerLeftRatio?.let { (it / columnRightRatio).coerceIn(0f, 1f) } ?: 0.03f
        val bannerColRight = bannerRightRatio?.let { (it / columnRightRatio).coerceIn(bannerColLeft, 1f) } ?: 0.955f

        // Anchor 1: Panel B (ETA card in States 1 & 2, expanded drawer in State 4) via coral-red [終了] button
        val endXStart = (colW * 0.50f).toInt().coerceIn(0, colRightX)
        val minEndRedPixels = maxOf(3, (colW * 0.10f).roundToInt())
        val minEndRedSpan = maxOf(5, (colW * 0.14f).roundToInt())
        val minEndBtnH = maxOf(3, (height * 0.025f).roundToInt())
        val maxEndBtnH = (height * 0.18f).roundToInt()

        var bestEndTop = -1
        var bestEndBot = -1
        var bestEndRightX = -1
        var bestEndH = 0
        var runTop = -1
        var runBot = -1
        var runMaxRightX = -1
        var gapRows = 0
        for (y in bBotY until height) {
            val rowOffset = y * width
            var redCount = 0
            var firstRedX = -1
            var lastRedX = -1
            for (x in endXStart..colRightX) {
                if (isEndButtonRed(pixels[rowOffset + x])) {
                    redCount++
                    if (firstRedX < 0) firstRedX = x
                    lastRedX = x
                }
            }
            val matches = redCount >= minEndRedPixels &&
                firstRedX >= 0 &&
                (lastRedX - firstRedX + 1) >= minEndRedSpan
            if (matches) {
                if (runTop < 0) {
                    runTop = y
                    runMaxRightX = lastRedX
                } else if (lastRedX > runMaxRightX) {
                    runMaxRightX = lastRedX
                }
                runBot = y
                gapRows = 0
            } else if (runTop >= 0) {
                gapRows++
                if (gapRows > 1) {
                    val runH = runBot - runTop + 1
                    if (runH in minEndBtnH..maxEndBtnH && runH > bestEndH) {
                        bestEndH = runH
                        bestEndTop = runTop
                        bestEndBot = runBot
                        bestEndRightX = runMaxRightX
                    }
                    runTop = -1
                    runBot = -1
                    runMaxRightX = -1
                    gapRows = 0
                }
            }
        }
        if (runTop >= 0) {
            val runH = runBot - runTop + 1
            if (runH in minEndBtnH..maxEndBtnH && runH > bestEndH) {
                bestEndH = runH
                bestEndTop = runTop
                bestEndBot = runBot
                bestEndRightX = runMaxRightX
            }
        }
        val panelB: ColumnPanelShape? = if (bestEndTop >= 0) {
            val endBtnTopRatio = bestEndTop.toFloat() / height.toFloat()
            val endBtnBotRatio = (bestEndBot + 1).toFloat() / height.toFloat()
            val endBtnH = (endBtnBotRatio - endBtnTopRatio).coerceAtLeast(0f)
            val endBtnColRight = ((bestEndRightX + 1).toFloat() / colW.toFloat()).coerceIn(0.75f, 1.0f)
            val panelRight = (endBtnColRight + 0.026f).coerceIn(0.955f, 0.978f)
            val panelBTop = (endBtnTopRatio - maxOf(endBtnH * 0.62f, 0.040f)).coerceIn(bBot, 0.95f)
            ColumnPanelShape(
                leftRatio = 0f,
                topRatio = panelBTop,
                rightRatio = panelRight,
                bottomRatio = 1.0f,
                topCornerRadiusRatio = 0.055f,
                bottomCornerRadiusRatio = 0f,
            )
        } else {
            null
        }

        // Anchor 2: Panel C (3D/2D JCT / branch diagram in State 3) via single vertical progress bar column
        val progressMaxX = maxOf(2, (colW * 0.07f).roundToInt()).coerceAtMost(colRightX)
        val halfY = (height / 2).coerceIn(bBotY, height - 1)
        val minLowerHalfBarRows = ((height - halfY) * 0.60f).roundToInt().coerceAtLeast(4)
        var bestBarX = -1
        var bestBarCount = 0
        for (x in 1..progressMaxX) {
            var count = 0
            for (y in halfY until height) {
                if (isProgressBarPixel(pixels[y * width + x])) {
                    count++
                }
            }
            if (count > bestBarCount) {
                bestBarCount = count
                bestBarX = x
            }
        }

        val minJctH = (height * 0.40f).roundToInt()
        val minJctBottomY = (height * 0.90f).roundToInt()
        var bestJctTop = -1
        var bestJctH = 0
        if (bestBarX >= 1 && bestBarCount >= minLowerHalfBarRows) {
            var jRunTop = -1
            var jRunBot = -1
            var jGapRows = 0
            for (y in bBotY until height) {
                val hasBar = isProgressBarPixel(pixels[y * width + bestBarX])
                if (hasBar) {
                    if (jRunTop < 0) jRunTop = y
                    jRunBot = y
                    jGapRows = 0
                } else if (jRunTop >= 0) {
                    jGapRows++
                    if (jGapRows > 2) {
                        val runH = jRunBot - jRunTop + 1
                        if (runH >= minJctH && jRunBot >= minJctBottomY && runH > bestJctH) {
                            bestJctH = runH
                            bestJctTop = jRunTop
                        }
                        jRunTop = -1
                        jRunBot = -1
                        jGapRows = 0
                    }
                }
            }
            if (jRunTop >= 0) {
                val runH = jRunBot - jRunTop + 1
                if (runH >= minJctH && jRunBot >= minJctBottomY && runH > bestJctH) {
                    bestJctH = runH
                    bestJctTop = jRunTop
                }
            }
        }
        val panelC: ColumnPanelShape? = if (bestJctTop >= 0) {
            val jctTop = (bestJctTop.coerceAtLeast(bBotY).toFloat() / height.toFloat()).coerceIn(bBot, 0.95f)
            ColumnPanelShape(
                leftRatio = 0f,
                topRatio = jctTop,
                rightRatio = 0.968f,
                bottomRatio = 1.0f,
                topCornerRadiusRatio = 0f,
                bottomCornerRadiusRatio = 0f,
            )
        } else {
            null
        }

        // Fail-safe: return null if neither lower anchor is recognized
        val lowerPanel = panelC ?: panelB ?: return null

        val isTurnListState1 = bTop > 0.04f
        if (isTurnListState1) {
            val bTopY = (bTop * height).roundToInt().coerceIn(0, height - 1)
            val sampleBotY = (bTopY - 2).coerceAtLeast(0)
            val sampleTopY = (bTopY - 8).coerceAtLeast(0)
            val sampleXStart = (colW * 0.15f).toInt().coerceIn(0, colRightX)
            val sampleXEnd = (colW * 0.85f).toInt().coerceIn(sampleXStart, colRightX)
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            var bgCount = 0
            for (y in sampleTopY..sampleBotY) {
                val rowOffset = y * width
                for (x in sampleXStart..sampleXEnd) {
                    val px = pixels[rowOffset + x]
                    val r = (px ushr 16) and 0xFF
                    val g = (px ushr 8) and 0xFF
                    val b = px and 0xFF
                    if (maxOf(r, g, b) - minOf(r, g, b) <= 28) {
                        sumR += r
                        sumG += g
                        sumB += b
                        bgCount++
                    }
                }
            }

            var scannedBotRatio = bBot
            if (bgCount >= 6) {
                val bgColor = (0xFF shl 24) or
                    (((sumR / bgCount).toInt()) shl 16) or
                    (((sumG / bgCount).toInt()) shl 8) or
                    ((sumB / bgCount).toInt())
                val lowerTopY = (lowerPanel.topRatio * height).roundToInt().coerceIn(bBotY, height)
                val scanXStart = (colW * 0.10f).toInt().coerceIn(0, colRightX)
                val scanXEnd = (colW * 0.90f).toInt().coerceIn(scanXStart, colRightX)
                val scanSpan = (scanXEnd - scanXStart + 1).toFloat()
                val maxMissRows = maxOf(2, (height * 0.018f).roundToInt())
                var lastCardY = bBotY - 1
                var missRows = 0
                for (y in bBotY until lowerTopY) {
                    val rowOffset = y * width
                    var matchCount = 0
                    for (x in scanXStart..scanXEnd) {
                        val px = pixels[rowOffset + x]
                        val r = (px ushr 16) and 0xFF
                        val g = (px ushr 8) and 0xFF
                        val b = px and 0xFF
                        val maxC = maxOf(r, g, b)
                        val minC = minOf(r, g, b)
                        val matchesBg = colorDiffL1(px, bgColor) <= 28
                        val matchesWhite = minC >= 170 && (maxC - minC) <= 35
                        val matchesPaGreen = g >= 120 && (g - r) >= 35
                        if (matchesBg || matchesWhite || matchesPaGreen) {
                            matchCount++
                        }
                    }
                    if (matchCount.toFloat() / scanSpan >= 0.50f) {
                        lastCardY = y
                        missRows = 0
                    } else {
                        missRows++
                        if (missRows > maxMissRows) {
                            break
                        }
                    }
                }
                scannedBotRatio = (lastCardY.coerceAtLeast(bBotY).toFloat() / height.toFloat()).coerceIn(bBot, lowerPanel.topRatio)
            }

            val minCollapseBot = minOf(lowerPanel.topRatio, (bBot + (bannerH * 0.82f).coerceIn(0.048f, 0.068f)).coerceAtMost(1.0f))
            val topPanelBot = maxOf(minCollapseBot, scannedBotRatio).coerceAtMost(lowerPanel.topRatio)
            val topRight = panelB?.rightRatio ?: 0.972f
            return listOf(
                ColumnPanelShape(
                    leftRatio = 0f,
                    topRatio = 0f,
                    rightRatio = topRight,
                    bottomRatio = topPanelBot,
                    topCornerRadiusRatio = 0f,
                    bottomCornerRadiusRatio = 0.055f,
                ),
                lowerPanel,
            )
        }

        // States 2, 3, 4: Floating blue banner
        val floatLeft = if (bannerLeftRatio != null) (bannerColLeft - 0.004f).coerceIn(0.022f, 0.045f) else 0.030f
        val floatRight = if (bannerRightRatio != null) (bannerColRight + 0.004f).coerceIn(0.945f, 0.970f) else 0.958f
        val floatTop = (bTop - 0.003f).coerceAtLeast(0f)
        val shapes = ArrayList<ColumnPanelShape>(5)
        shapes.add(
            ColumnPanelShape(
                leftRatio = floatLeft,
                topRatio = floatTop,
                rightRatio = floatRight,
                bottomRatio = bBot,
                topCornerRadiusRatio = 0.045f,
                bottomCornerRadiusRatio = 0.045f,
            ),
        )

        // State 2: Variable 0..3 separate pill lane cards between banner and ETA card
        if (lowerPanel.topRatio - bBot > 0.12f) {
            val laneBlueStart = (colW * 0.18f).toInt().coerceIn(0, colRightX)
            val laneBlueEnd = (colW * 0.85f).toInt().coerceIn(laneBlueStart, colRightX)
            val pinStart = (colW * 0.03f).toInt().coerceIn(0, colRightX)
            val pinEnd = (colW * 0.24f).toInt().coerceIn(pinStart, colRightX)
            val lowerTopY = (lowerPanel.topRatio * height).roundToInt().coerceIn(1, height)
            var searchTopY = (bBot * height).roundToInt().coerceIn(0, lowerTopY - 1)
            val firstSlotMaxPx = (height * 0.14f).roundToInt().coerceAtLeast(1)
            val nextSlotMaxPx = (height * 0.095f).roundToInt().coerceAtLeast(1)

            for (slot in 0 until 3) {
                val slotMaxPx = if (slot == 0) firstSlotMaxPx else nextSlotMaxPx
                val slotEndY = minOf(lowerTopY - 1, searchTopY + slotMaxPx)
                if (searchTopY >= slotEndY) break

                var firstAnchorY = -1
                var lastAnchorY = -1
                var anchorRowCount = 0
                var missRows = 0
                for (y in searchTopY..slotEndY) {
                    val rowOffset = y * width
                    var bluePixels = 0
                    for (x in laneBlueStart..laneBlueEnd) {
                        if (isLaneCardBlue(pixels[rowOffset + x])) {
                            bluePixels++
                        }
                    }
                    var pinPixels = 0
                    for (x in pinStart..pinEnd) {
                        if (isLaneCardPinColor(pixels[rowOffset + x])) {
                            pinPixels++
                        }
                    }
                    if (bluePixels >= 2 || pinPixels >= 1) {
                        if (firstAnchorY < 0) firstAnchorY = y
                        lastAnchorY = y
                        anchorRowCount++
                        missRows = 0
                    } else if (firstAnchorY >= 0) {
                        missRows++
                        if (missRows > 2) {
                            break
                        }
                    }
                }

                if (anchorRowCount >= 2 && firstAnchorY >= 0 && lastAnchorY >= firstAnchorY) {
                    val anchorTopR = firstAnchorY.toFloat() / height.toFloat()
                    val anchorBotR = (lastAnchorY + 1).toFloat() / height.toFloat()
                    val minTopR = if (slot == 0) bBot else shapes.last().bottomRatio
                    val pillH = 0.078f
                    val pillBot = minOf(lowerPanel.topRatio, anchorBotR + 0.009f)
                    val pillTop = minOf(anchorTopR - 0.012f, pillBot - pillH).coerceAtLeast(minTopR)
                    if (pillBot - pillTop >= 0.045f) {
                        shapes.add(
                            ColumnPanelShape(
                                leftRatio = floatLeft,
                                topRatio = pillTop,
                                rightRatio = floatRight,
                                bottomRatio = pillBot,
                                isPill = true,
                            ),
                        )
                        searchTopY = (pillBot * height).roundToInt().coerceIn(0, lowerTopY)
                    } else {
                        break
                    }
                } else {
                    break
                }
            }
        }

        shapes.add(lowerPanel)
        return shapes
    }

    fun detectYahooRightColumnLeftRatio(
        pixels: IntArray,
        width: Int,
        height: Int,
        topRatio: Float,
    ): Float? {
        if (width < 32 || height < 32 || pixels.size < width * height) return null
        val xStart = (width * MIN_YAHOO_RIGHT_COLUMN_LEFT_RATIO).roundToInt().coerceAtLeast(2)
        val xEnd = (width * MAX_YAHOO_RIGHT_COLUMN_LEFT_RATIO).roundToInt().coerceAtMost(width - 3)
        if (xStart > xEnd) return null

        val yStart = ((height * topRatio).roundToInt().coerceIn(0, height - 2) + 2).coerceAtMost(height - 1)
        val sampledRows = ((height - yStart) + 1) / 2
        if (sampledRows <= 0) return null

        var bestX = -1
        var bestEdgeRows = 0
        for (x in xStart..xEnd) {
            var edgeRows = 0
            var y = yStart
            while (y < height) {
                val rowOffset = y * width
                if (colorDiffL1(pixels[rowOffset + x - 1], pixels[rowOffset + x]) >= 54 &&
                    colorDiffL1(pixels[rowOffset + x], pixels[rowOffset + x + 2]) <= 36
                ) {
                    edgeRows++
                }
                y += 2
            }
            if (edgeRows > bestEdgeRows) {
                bestEdgeRows = edgeRows
                bestX = x
            }
        }
        if (bestX < 0 || bestEdgeRows.toFloat() / sampledRows.toFloat() < 0.22f) {
            return null
        }
        return (bestX.toFloat() / width.toFloat())
            .coerceIn(MIN_YAHOO_RIGHT_COLUMN_LEFT_RATIO, MAX_YAHOO_RIGHT_COLUMN_LEFT_RATIO)
    }

    fun shouldUpdateYahooRightColumnLeftRatio(
        lockedLeftRatio: Float?,
        detectedLeftRatio: Float?,
    ): Boolean {
        if (detectedLeftRatio == null) return false
        if (lockedLeftRatio == null) return true
        return abs(detectedLeftRatio - lockedLeftRatio) >= YAHOO_LAYOUT_SWITCH_THRESHOLD
    }

    fun computeYahooRightColumnCropRect(
        totalWidth: Int,
        totalHeight: Int,
        leftRatio: Float,
        topRatio: Float,
    ): ColumnCropRect? {
        if (totalWidth <= 0 || totalHeight <= 0) return null
        val rawTop = (totalHeight * topRatio).roundToInt().coerceIn(0, (totalHeight - 1).coerceAtLeast(0))
        val topPx = if (rawTop > 0) (rawTop + 1).coerceAtMost(totalHeight - 1) else 0
        val leftPx = if (totalWidth <= totalHeight) {
            0
        } else {
            ((totalWidth * leftRatio).roundToInt().coerceIn(0, totalWidth - 1) + 1).coerceAtMost(totalWidth - 1)
        }
        if (totalWidth - leftPx < 1 || totalHeight - topPx < 1) return null
        return ColumnCropRect(left = leftPx, top = topPx, right = totalWidth, bottom = totalHeight)
    }

    fun applyMildSharpen(pixels: IntArray, width: Int, height: Int): IntArray {
        if (width < 3 || height < 3 || pixels.size < width * height) {
            return pixels.copyOf()
        }
        val out = IntArray(width * height)
        applyMildSharpenInto(pixels, out, width, height)
        return out
    }

    fun applyMildSharpenInto(
        pixels: IntArray,
        out: IntArray,
        width: Int,
        height: Int,
    ): Boolean {
        val total = width * height
        if (width < 3 || height < 3 || pixels.size < total || out.size < total) {
            return false
        }
        // Copy top and bottom border rows unchanged
        System.arraycopy(pixels, 0, out, 0, width)
        val lastRowOffset = (height - 1) * width
        System.arraycopy(pixels, lastRowOffset, out, lastRowOffset, width)

        for (y in 1 until height - 1) {
            val rowOffset = y * width
            val topRowOffset = rowOffset - width
            val bottomRowOffset = rowOffset + width
            out[rowOffset] = pixels[rowOffset]
            out[rowOffset + width - 1] = pixels[rowOffset + width - 1]

            for (x in 1 until width - 1) {
                val idx = rowOffset + x
                val c = pixels[idx]
                val t = pixels[topRowOffset + x]
                val b = pixels[bottomRowOffset + x]
                val l = pixels[idx - 1]
                val r = pixels[idx + 1]

                val cR = (c ushr 16) and 0xFF
                val cG = (c ushr 8) and 0xFF
                val cB = c and 0xFF

                val lapR = (cR shl 2) - ((t ushr 16) and 0xFF) - ((b ushr 16) and 0xFF) - ((l ushr 16) and 0xFF) - ((r ushr 16) and 0xFF)
                val lapG = (cG shl 2) - ((t ushr 8) and 0xFF) - ((b ushr 8) and 0xFF) - ((l ushr 8) and 0xFF) - ((r ushr 8) and 0xFF)
                val lapB = (cB shl 2) - (t and 0xFF) - (b and 0xFF) - (l and 0xFF) - (r and 0xFF)

                val outR = if (abs(lapR) >= 12) (cR + (lapR * 3) / 16).coerceIn(0, 255) else cR
                val outG = if (abs(lapG) >= 12) (cG + (lapG * 3) / 16).coerceIn(0, 255) else cG
                val outB = if (abs(lapB) >= 12) (cB + (lapB * 3) / 16).coerceIn(0, 255) else cB

                out[idx] = 0xFF000000.toInt() or (outR shl 16) or (outG shl 8) or outB
            }
        }
        return true
    }

    private fun colorDiffL1(a: Int, b: Int): Int {
        val dr = ((a ushr 16) and 0xFF) - ((b ushr 16) and 0xFF)
        val dg = ((a ushr 8) and 0xFF) - ((b ushr 8) and 0xFF)
        val db = (a and 0xFF) - (b and 0xFF)
        return abs(dr) + abs(dg) + abs(db)
    }
}
