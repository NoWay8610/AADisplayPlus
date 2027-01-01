package io.github.nitsuya.aa.display.util

import android.view.Display
import io.github.nitsuya.aa.display.service.NavAccessibilityService
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneNavSubDisplayPolicyTest {

    @Test
    fun fitModeFromConfigParsesValuesWithVerticalDefault() {
        assertEquals(PhoneNavSubDisplayFitMode.FIT_VERTICAL, PhoneNavSubDisplayFitMode.fromConfig(null))
        assertEquals(PhoneNavSubDisplayFitMode.FIT_VERTICAL, PhoneNavSubDisplayFitMode.fromConfig(""))
        assertEquals(PhoneNavSubDisplayFitMode.FIT_VERTICAL, PhoneNavSubDisplayFitMode.fromConfig("unknown"))
        assertEquals(PhoneNavSubDisplayFitMode.FIT_VERTICAL, PhoneNavSubDisplayFitMode.fromConfig("fit_vertical"))
        assertEquals(PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_TOP, PhoneNavSubDisplayFitMode.fromConfig("FIT_WIDTH_CROP_TOP"))
        assertEquals(PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_BOTTOM, PhoneNavSubDisplayFitMode.fromConfig("  fit_width_crop_bottom  "))
    }

    @Test
    fun computeImageFitTransformHandlesAllModes() {
        // Bitmap taller than view after matching width: 300x900 into 1080x2340
        // scaleW = 3.6 -> scaledH = 3240 > 2340; scaleH = 2.6 -> scaledW = 780 < 1080
        val fitVertical = PhoneNavSubDisplayPolicy.computeImageFitTransform(300, 900, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_VERTICAL)
        assertEquals(2.6f, fitVertical.scale, 0.001f)
        assertEquals(150f, fitVertical.dx, 0.01f)
        assertEquals(0f, fitVertical.dy, 0.01f)

        val cropTop = PhoneNavSubDisplayPolicy.computeImageFitTransform(300, 900, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_TOP)
        assertEquals(3.6f, cropTop.scale, 0.001f)
        assertEquals(0f, cropTop.dx, 0.01f)
        assertEquals(-900f, cropTop.dy, 0.01f)

        val cropBottom = PhoneNavSubDisplayPolicy.computeImageFitTransform(300, 900, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_BOTTOM)
        assertEquals(3.6f, cropBottom.scale, 0.001f)
        assertEquals(0f, cropBottom.dx, 0.01f)
        assertEquals(0f, cropBottom.dy, 0.01f)

        // Bitmap shorter than view after matching width: 300x400 into 1080x2340
        // scaleW = 3.6 -> scaledH = 1440 < 2340 -> centered vertically in all modes
        val shortVertical = PhoneNavSubDisplayPolicy.computeImageFitTransform(300, 400, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_VERTICAL)
        assertEquals(3.6f, shortVertical.scale, 0.001f)
        assertEquals(0f, shortVertical.dx, 0.01f)
        assertEquals(450f, shortVertical.dy, 0.01f)

        val shortCropTop = PhoneNavSubDisplayPolicy.computeImageFitTransform(300, 400, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_TOP)
        assertEquals(3.6f, shortCropTop.scale, 0.001f)
        assertEquals(0f, shortCropTop.dx, 0.01f)
        assertEquals(450f, shortCropTop.dy, 0.01f)

        val shortCropBottom = PhoneNavSubDisplayPolicy.computeImageFitTransform(300, 400, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_WIDTH_CROP_BOTTOM)
        assertEquals(3.6f, shortCropBottom.scale, 0.001f)
        assertEquals(0f, shortCropBottom.dx, 0.01f)
        assertEquals(450f, shortCropBottom.dy, 0.01f)

        // Invalid dimensions safely return identity
        val invalid = PhoneNavSubDisplayPolicy.computeImageFitTransform(0, 400, 1080, 2340, PhoneNavSubDisplayFitMode.FIT_VERTICAL)
        assertEquals(ImageFitTransform(1f, 0f, 0f), invalid)
    }

    @Test
    fun computeNavColumnCropRectHandlesLandscapeBannerCacheFallbackAndPortrait() {
        assertNull(PhoneNavSubDisplayPolicy.computeNavColumnCropRect(0, 720, null, null, null))
        assertNull(PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1280, -1, null, null, null))

        // Portrait / 30% sub-pane uses full width
        assertEquals(
            ColumnCropRect(0, 0, 359, 636),
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(359, 636, 0.02f, 0.96f, 0.25f),
        )

        // Landscape with valid left-side banner adds tight right margin (0.005) minus 1px right trim
        assertEquals(
            ColumnCropRect(0, 0, 239, 720), // (0.235 + 0.005) * 1000 - 1 = 239
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1000, 720, 0.01f, 0.235f, 0.30f),
        )

        // Landscape with banner at lower bound (0.12) keeps tight margin; below 0.12 falls back to default (0.25)
        assertEquals(
            ColumnCropRect(0, 0, 124, 720), // (0.12 + 0.005) * 1000 - 1 = 124
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1000, 720, 0.01f, 0.12f, null),
        )
        assertEquals(
            ColumnCropRect(0, 0, 249, 720), // 0.25 * 1000 - 1 = 249
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1000, 720, 0.01f, 0.11f, null),
        )

        // Full-screen vs split-screen: banner right ratio adapts tightly without clipping or bleed (-1px trim)
        assertEquals(
            ColumnCropRect(0, 0, 222, 720), // (0.218 + 0.005) * 1000 - 1 = 222 (full screen)
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1000, 720, 0.0f, 0.218f, null),
        )
        assertEquals(
            ColumnCropRect(0, 0, 247, 600), // (0.305 + 0.005) * 800 - 1 = 247 (70% split pane)
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(800, 600, 0.0f, 0.305f, null),
        )

        // Landscape with banner not on left falls back to cached width (-1px trim)
        assertEquals(
            ColumnCropRect(0, 0, 319, 720), // 0.32 * 1000 - 1 = 319
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1000, 720, 0.40f, 0.80f, 0.32f),
        )

        // Landscape without banner or valid cache falls back to DEFAULT_LANDSCAPE_COLUMN_WIDTH_RATIO (0.25, -1px trim)
        assertEquals(
            ColumnCropRect(0, 0, 249, 720), // 0.25 * 1000 - 1 = 249
            PhoneNavSubDisplayPolicy.computeNavColumnCropRect(1000, 720, null, null, null),
        )
    }

    @Test
    fun computeColumnWidthPxTrimsOnePixelOnLandscapeOnly() {
        assertEquals(0, PhoneNavSubDisplayPolicy.computeColumnWidthPx(0, 720, 0.25f))
        assertEquals(0, PhoneNavSubDisplayPolicy.computeColumnWidthPx(1000, 0, 0.25f))
        // Portrait / square keeps full width unchanged
        assertEquals(400, PhoneNavSubDisplayPolicy.computeColumnWidthPx(400, 720, 0.25f))
        assertEquals(720, PhoneNavSubDisplayPolicy.computeColumnWidthPx(720, 720, 0.25f))
        // Landscape subtracts 1px from right edge
        assertEquals(319, PhoneNavSubDisplayPolicy.computeColumnWidthPx(1280, 720, 0.25f))
        // Lower bound clamps safely to 1px
        assertEquals(1, PhoneNavSubDisplayPolicy.computeColumnWidthPx(10, 5, 0.01f))
    }

    @Test
    fun shouldShowPhoneNavSubDisplayGatesOnClusterAndVisualVerification() {
        // Feature disabled always returns false
        assertFalse(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = false,
                clusterRelayEnabled = true,
                clusterStarted = true,
                navActiveOnCluster = true,
                hasClusterGuidance = true,
                hasVerifiedVisualGuidance = true,
            ),
        )

        // Cluster relay ON + cluster started: requires both navActiveOnCluster and hasClusterGuidance
        assertTrue(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = true,
                clusterStarted = true,
                navActiveOnCluster = true,
                hasClusterGuidance = true,
                hasVerifiedVisualGuidance = false,
            ),
        )
        assertFalse(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = true,
                clusterStarted = true,
                navActiveOnCluster = false,
                hasClusterGuidance = true,
                hasVerifiedVisualGuidance = true,
            ),
        )
        assertFalse(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = true,
                clusterStarted = true,
                navActiveOnCluster = true,
                hasClusterGuidance = false,
                hasVerifiedVisualGuidance = true,
            ),
        )

        // Cluster relay ON + cluster not started: falls back to hasClusterGuidance
        assertTrue(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = true,
                clusterStarted = false,
                navActiveOnCluster = false,
                hasClusterGuidance = true,
                hasVerifiedVisualGuidance = false,
            ),
        )
        assertFalse(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = true,
                clusterStarted = false,
                navActiveOnCluster = true,
                hasClusterGuidance = false,
                hasVerifiedVisualGuidance = true,
            ),
        )

        // Cluster relay OFF: requires verified visual guidance
        assertTrue(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = false,
                clusterStarted = true,
                navActiveOnCluster = false,
                hasClusterGuidance = false,
                hasVerifiedVisualGuidance = true,
            ),
        )
        assertFalse(
            PhoneNavSubDisplayPolicy.shouldShowPhoneNavSubDisplay(
                featureEnabled = true,
                clusterRelayEnabled = false,
                clusterStarted = true,
                navActiveOnCluster = true,
                hasClusterGuidance = true,
                hasVerifiedVisualGuidance = false,
            ),
        )
    }

    @Test
    fun detectGuidanceWindowRightRatioSnapsToVerticalPanelEdge() {
        val w = 320
        val h = 180
        val edgeX = 79 // right edge of panel is x=79 -> expected ratio = 80/320 = 0.25f

        // Synthetic panel: uniform white left [0..edgeX], darker textured map right [edgeX+1..w-1]
        val panelPixels = IntArray(w * h)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                panelPixels[row + x] = if (x <= edgeX) {
                    0xFFF8F8F8.toInt()
                } else {
                    val v = 0x60 + ((x * 7 + y * 13) and 0x3F)
                    (0xFF shl 24) or (v shl 16) or ((v + 12) shl 8) or (v + 20)
                }
            }
        }

        // Works when bannerRightRatio is slightly narrower than the true panel edge
        val snappedFromNarrow = PhoneNavSubDisplayPolicy.detectGuidanceWindowRightRatio(
            pixels = panelPixels,
            width = w,
            height = h,
            bannerRightRatio = 0.22f,
        )
        assertEquals(80f / 320f, snappedFromNarrow!!, 0.0001f)

        // Works when bannerRightRatio is slightly wider than the true panel edge
        val snappedFromWide = PhoneNavSubDisplayPolicy.detectGuidanceWindowRightRatio(
            pixels = panelPixels,
            width = w,
            height = h,
            bannerRightRatio = 0.26f,
        )
        assertEquals(80f / 320f, snappedFromWide!!, 0.0001f)

        // Uniform frame with no vertical edge returns null
        val uniform = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        assertNull(
            PhoneNavSubDisplayPolicy.detectGuidanceWindowRightRatio(
                pixels = uniform,
                width = w,
                height = h,
                bannerRightRatio = 0.25f,
            ),
        )
    }

    @Test
    fun applyMildSharpenPreservesFlatAreasAndEnhancesEdges() {
        val w = 5
        val h = 5
        val flat = IntArray(w * h) { 0xFF808080.toInt() }
        val flatOut = PhoneNavSubDisplayPolicy.applyMildSharpen(flat, w, h)
        for (i in flat.indices) {
            assertEquals(flat[i], flatOut[i])
        }

        // Dark background with a bright center pixel (simulating crisp text stroke edge)
        val edge = IntArray(w * h) { 0xFF303030.toInt() }
        edge[2 * w + 2] = 0xFFC0C0C0.toInt()
        val edgeOut = PhoneNavSubDisplayPolicy.applyMildSharpen(edge, w, h)

        val centerBefore = edge[2 * w + 2] and 0xFF
        val centerAfter = edgeOut[2 * w + 2] and 0xFF
        val neighborBefore = edge[2 * w + 1] and 0xFF
        val neighborAfter = edgeOut[2 * w + 1] and 0xFF

        // Contrast increases while staying clamped in 0..255 with opaque alpha
        assertTrue(centerAfter > centerBefore)
        assertTrue(neighborAfter < neighborBefore)
        assertEquals(0xFF000000.toInt(), edgeOut[2 * w + 2] and 0xFF000000.toInt())
        assertEquals(0xFF000000.toInt(), edgeOut[2 * w + 1] and 0xFF000000.toInt())

        // High-value edge clamps safely to 255 and 0
        val extreme = IntArray(w * h) { 0xFF000000.toInt() }
        extreme[2 * w + 2] = 0xFFFFFFFF.toInt()
        val extremeOut = PhoneNavSubDisplayPolicy.applyMildSharpen(extreme, w, h)
        assertEquals(0xFFFFFFFF.toInt(), extremeOut[2 * w + 2])
        assertEquals(0xFF000000.toInt(), extremeOut[2 * w + 1])
    }

    @Test
    fun detectYahooRightColumnLeftRatioHandlesListAndJctAndUniform() {
        val w = 320
        val h = 180
        val topH = 14 // top bar occupies y in 0..13 (ratio ~0.078)

        fun buildYahooFrame(panelLeftX: Int): IntArray {
            val px = IntArray(w * h)
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    px[row + x] = when {
                        y < topH -> 0xFF01388B.toInt() // navy top bar
                        x < panelLeftX -> {
                            val v = 0x35 + ((x * 7 + y * 13) and 0x2F)
                            (0xFF shl 24) or (v shl 16) or ((v + 10) shl 8) or (v + 24)
                        }
                        else -> 0xFFD8D8D8.toInt() // uniform light guidance column on right
                    }
                }
            }
            return px
        }

        // Normal Yahoo right list (~0.84)
        val normalLeft = PhoneNavSubDisplayPolicy.detectYahooRightColumnLeftRatio(
            pixels = buildYahooFrame(panelLeftX = 269),
            width = w,
            height = h,
            topRatio = 14f / 180f,
        )
        assertEquals(269f / 320f, normalLeft!!, 0.0001f)

        // 3D JCT diagram right panel (~0.75)
        val jctLeft = PhoneNavSubDisplayPolicy.detectYahooRightColumnLeftRatio(
            pixels = buildYahooFrame(panelLeftX = 240),
            width = w,
            height = h,
            topRatio = 14f / 180f,
        )
        assertEquals(240f / 320f, jctLeft!!, 0.0001f)

        // Uniform frame returns null
        val uniform = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        assertNull(
            PhoneNavSubDisplayPolicy.detectYahooRightColumnLeftRatio(
                pixels = uniform,
                width = w,
                height = h,
                topRatio = 14f / 180f,
            ),
        )
    }

    @Test
    fun shouldUpdateYahooRightColumnLeftRatioLocksSmallWobbleAndSwitchesOnLargeDelta() {
        assertFalse(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(null, null))
        assertFalse(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(0.84f, null))
        assertTrue(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(null, 0.84f))
        // Small wobble (< 0.04) stays locked
        assertFalse(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(0.84f, 0.82f))
        assertFalse(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(0.84f, 0.87f))
        // Layout switch between normal list (~0.84) and 3D JCT (~0.75) updates
        assertTrue(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(0.84f, 0.75f))
        assertTrue(PhoneNavSubDisplayPolicy.shouldUpdateYahooRightColumnLeftRatio(0.75f, 0.84f))
    }

    @Test
    fun computeYahooRightColumnCropRectRemovesTopBarAndTrimsLeftSeam() {
        assertNull(PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(0, 660, 0.84f, 0.08f))
        assertNull(PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(1200, 0, 0.84f, 0.08f))

        // Landscape: top = round(660*0.08)+1 = 54, left = round(1200*0.84)+1 = 1009
        assertEquals(
            ColumnCropRect(left = 1009, top = 54, right = 1200, bottom = 660),
            PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(1200, 660, 0.84f, 0.08f),
        )

        // Portrait keeps full width (left = 0) while still removing top bar + 1px
        assertEquals(
            ColumnCropRect(left = 0, top = 54, right = 400, bottom = 660),
            PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(400, 660, 0.84f, 0.08f),
        )

        // topRatio == 0 keeps top = 0
        assertEquals(
            ColumnCropRect(left = 1009, top = 0, right = 1200, bottom = 660),
            PhoneNavSubDisplayPolicy.computeYahooRightColumnCropRect(1200, 660, 0.84f, 0f),
        )
    }

    @Test
    fun extractMoviLinkPanelShapesHandlesState1ShortAndLongTurnLists() {
        val w = 320
        val h = 180
        val rightEdgeX = 79 // colW = 80
        val endBtnLeft = 63 // ~0.79 in col
        val endBtnRight = 75 // ~0.95 in col

        // 1-item short list: banner 0.07..0.14 (bannerLeft=0.002), '^' bar 0.14..0.20, map gap, [終了] button 0.91..0.977
        val shortPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                shortPixels[row + x] = when {
                    x <= rightEdgeX && ratio in 0.91f..0.977f && x in endBtnLeft..endBtnRight -> 0xFFF26457.toInt()
                    x <= rightEdgeX && ratio < 0.07f -> 0xFF33363C.toInt()
                    x <= rightEdgeX && ratio < 0.14f -> 0xFF0078D4.toInt()
                    x <= rightEdgeX && ratio < 0.20f -> 0xFF33363C.toInt()
                    else -> 0xFF3A4F6B.toInt()
                }
            }
        }
        val shortShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = shortPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.002f,
            bannerTopRatio = 0.07f,
            bannerRightRatio = 0.245f,
            bannerBottomRatio = 0.14f,
        )
        assertTrue("expected 2 shapes for State 1 short list, got $shortShapes", shortShapes != null && shortShapes.size == 2)
        val shortTop = shortShapes!![0]
        val shortBot = shortShapes[1]
        assertEquals(0f, shortTop.leftRatio, 0.001f)
        assertEquals(0f, shortTop.topRatio, 0.001f)
        assertTrue("expected shortTop bottom=${shortTop.bottomRatio} in 0.19..0.22", shortTop.bottomRatio in 0.19f..0.22f)
        assertTrue("expected shortTop bottomCornerRadiusRatio > 0", shortTop.bottomCornerRadiusRatio > 0f)
        assertTrue("expected shortTop rightRatio=${shortTop.rightRatio} < 0.985", shortTop.rightRatio < 0.985f)
        assertTrue("expected shortBot top=${shortBot.topRatio} in 0.85..0.89", shortBot.topRatio in 0.85f..0.89f)
        assertTrue("expected shortBot topCornerRadiusRatio > 0", shortBot.topCornerRadiusRatio > 0f)
        assertEquals(1.0f, shortBot.bottomRatio, 0.001f)

        // Long list: banner 0.72..0.785 (bannerLeft=0.002), [終了] button 0.908..0.974 -> STILL 2 tight rounded shapes
        val longPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                longPixels[row + x] = when {
                    x <= rightEdgeX && ratio in 0.908f..0.974f && x in endBtnLeft..endBtnRight -> 0xFFF26457.toInt()
                    x <= rightEdgeX && ratio < 0.72f -> 0xFF33363C.toInt()
                    x <= rightEdgeX && ratio < 0.785f -> 0xFF0078D4.toInt()
                    else -> 0xFF33363C.toInt()
                }
            }
        }
        val longShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = longPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.002f,
            bannerTopRatio = 0.72f,
            bannerRightRatio = 0.245f,
            bannerBottomRatio = 0.785f,
        )
        assertTrue("expected 2 tight shapes for State 1 long list, got $longShapes", longShapes != null && longShapes.size == 2)
        assertTrue("expected longTop bottomCornerRadiusRatio > 0", longShapes!![0].bottomCornerRadiusRatio > 0f)
        assertTrue("expected longTop rightRatio < 0.985", longShapes[0].rightRatio < 0.985f)
        assertTrue("expected longBot top=${longShapes[1].topRatio} in 0.85..0.89", longShapes[1].topRatio in 0.85f..0.89f)
        assertTrue("expected longBot topCornerRadiusRatio > 0", longShapes[1].topCornerRadiusRatio > 0f)

        // Photo 2 case: rows BELOW blue banner (banner 0.38..0.52, PA row 0.52..0.64 with green badge, '^' 0.64..0.70, map gap 0.70..0.86, ETA [終了] 0.91..0.97)
        val belowPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                belowPixels[row + x] = when {
                    x <= rightEdgeX && ratio in 0.91f..0.97f && x in endBtnLeft..endBtnRight -> 0xFFF26457.toInt()
                    x <= rightEdgeX && ratio < 0.38f -> 0xFF33363C.toInt()
                    x <= rightEdgeX && ratio < 0.52f -> 0xFF0078D4.toInt()
                    x <= rightEdgeX && ratio in 0.56f..0.62f && x in 22..34 -> 0xFF00A850.toInt() // green PA badge
                    x <= rightEdgeX && ratio < 0.70f -> 0xFF33363C.toInt() // PA row + '^' bar
                    else -> 0xFF3A5B7C.toInt() // blue-gray map gap
                }
            }
        }
        val belowShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = belowPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.002f,
            bannerTopRatio = 0.38f,
            bannerRightRatio = 0.245f,
            bannerBottomRatio = 0.52f,
        )
        assertTrue("expected 2 shapes for State 1 with rows below banner, got $belowShapes", belowShapes != null && belowShapes.size == 2)
        assertTrue("expected belowTop bottom=${belowShapes!![0].bottomRatio} in 0.68..0.72", belowShapes[0].bottomRatio in 0.68f..0.72f)
    }

    @Test
    fun extractMoviLinkPanelShapesHandlesState2WithZeroOneAndTwoLaneCards() {
        val w = 320
        val h = 180
        val rightEdgeX = 79
        val endBtnLeft = 63
        val endBtnRight = 75

        // 0 lane cards: floating banner 0.009..0.115 + empty map gap + ETA [終了] 0.91..0.977
        val zeroPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                zeroPixels[row + x] = when {
                    ratio in 0.009f..0.115f && x in 2..76 -> 0xFF0078D4.toInt()
                    ratio in 0.91f..0.977f && x in endBtnLeft..endBtnRight -> 0xFFF26457.toInt()
                    else -> {
                        val v = 0x35 + ((x * 3 + y * 5) and 0x1F)
                        (0xFF shl 24) or (v shl 16) or ((v + 12) shl 8) or (v + 24)
                    }
                }
            }
        }
        val zeroShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = zeroPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.009f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 2 shapes for 0 lane cards, got $zeroShapes", zeroShapes != null && zeroShapes.size == 2)
        assertTrue("expected rounded blue banner", zeroShapes!![0].topCornerRadiusRatio > 0f && zeroShapes[0].bottomCornerRadiusRatio > 0f)
        assertTrue("expected top-rounded ETA card", zeroShapes[1].topCornerRadiusRatio > 0f)

        // 2 lane cards matching screenshot 1: gap 0.115..0.18, green pin pill 1 (~0.19..0.24), purple pin pill 2 (~0.29..0.34)
        val twoPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                twoPixels[row + x] = when {
                    ratio in 0.009f..0.115f && x in 2..76 -> 0xFF0078D4.toInt()
                    // Pill 1: green pin + blue lane icon
                    ratio in 0.195f..0.235f && x in 6..12 -> 0xFF34C759.toInt()
                    ratio in 0.205f..0.245f && x in 34..42 -> 0xFF0078D4.toInt()
                    // Pill 2: purple pin + blue lane icon
                    ratio in 0.295f..0.335f && x in 6..12 -> 0xFFA259FF.toInt()
                    ratio in 0.305f..0.345f && x in 34..42 -> 0xFF0078D4.toInt()
                    // ETA [終了]
                    ratio in 0.91f..0.977f && x in endBtnLeft..endBtnRight -> 0xFFF26457.toInt()
                    else -> {
                        val v = 0x35 + ((x * 3 + y * 5) and 0x0F)
                        (0xFF shl 24) or (v shl 16) or ((v + 12) shl 8) or (v + 24)
                    }
                }
            }
        }
        val twoShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = twoPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.009f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 4 shapes for 2 lane cards, got $twoShapes", twoShapes != null && twoShapes.size == 4)
        val banner = twoShapes!![0]
        val pill1 = twoShapes[1]
        val pill2 = twoShapes[2]
        val eta = twoShapes[3]
        assertTrue("expected pill1 isPill", pill1.isPill)
        assertTrue("expected pill2 isPill", pill2.isPill)
        assertTrue("expected gap between banner (${banner.bottomRatio}) and pill1 (${pill1.topRatio})", pill1.topRatio > banner.bottomRatio + 0.03f)
        assertTrue("expected gap between pill1 (${pill1.bottomRatio}) and pill2 (${pill2.topRatio})", pill2.topRatio >= pill1.bottomRatio)
        assertTrue("expected ETA top=${eta.topRatio} in 0.85..0.89", eta.topRatio in 0.85f..0.89f)

        // Quantized bannerLeftRatio = 0.002f (bannerColLeft <= 0.018f) with bannerTop = 0.008f must STILL be State 2
        val quantShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = twoPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.002f,
            bannerTopRatio = 0.008f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 4 shapes for quantized State 2 banner, got $quantShapes", quantShapes != null && quantShapes.size == 4)
        assertEquals(0.115f, quantShapes!![0].bottomRatio, 0.001f)
        assertTrue("expected clamped floatLeft=${quantShapes[0].leftRatio} >= 0.022", quantShapes[0].leftRatio >= 0.022f)
        assertTrue("expected pill1 isPill for quantized State 2", quantShapes[1].isPill)

        // Lower-half blue lane icon only (no pin) must still cover upper-half text area inside pill
        val iconOnlyPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                iconOnlyPixels[row + x] = when {
                    ratio in 0.009f..0.115f && x in 2..76 -> 0xFF0078D4.toInt()
                    ratio in 0.215f..0.245f && x in 34..40 -> 0xFF0078D4.toInt()
                    ratio in 0.91f..0.977f && x in endBtnLeft..endBtnRight -> 0xFFF26457.toInt()
                    else -> {
                        val v = 0x35 + ((x * 3 + y * 5) and 0x0F)
                        (0xFF shl 24) or (v shl 16) or ((v + 12) shl 8) or (v + 24)
                    }
                }
            }
        }
        val iconOnlyShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = iconOnlyPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.009f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 3 shapes for icon-only lane card, got $iconOnlyShapes", iconOnlyShapes != null && iconOnlyShapes.size == 3)
        val iconPill = iconOnlyShapes!![1]
        assertTrue("expected iconPill.topRatio=${iconPill.topRatio} <= 0.188 (protects upper-half text)", iconPill.topRatio <= 0.188f)
        assertTrue("expected iconPill.bottomRatio=${iconPill.bottomRatio} >= 0.250", iconPill.bottomRatio >= 0.250f)
        assertTrue("expected iconPill height >= 0.070", (iconPill.bottomRatio - iconPill.topRatio) >= 0.070f)
    }

    @Test
    fun extractMoviLinkPanelShapesHandlesState3Jct3dDiagram() {
        val w = 320
        val h = 180
        val rightEdgeX = 79
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = when {
                    ratio in 0.008f..0.115f && x in 2..76 -> 0xFF0078D4.toInt() // floating top blue banner
                    ratio >= 0.175f && x in 1..3 -> 0xFF4C9BFF.toInt() // left blue vertical progress bar
                    ratio >= 0.175f && x <= rightEdgeX -> {
                        if (x in 30..50) 0xFF1A1A1A.toInt() else 0xFF285818.toInt() // 3D JCT diagram
                    }
                    else -> 0xFF3A4F6B.toInt()
                }
            }
        }

        val shapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = pixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.008f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 2 shapes for State 3, got $shapes", shapes != null && shapes.size == 2)
        val banner = shapes!![0]
        val jct = shapes[1]
        assertTrue("expected rounded blue banner", banner.topCornerRadiusRatio > 0f && banner.bottomCornerRadiusRatio > 0f)
        assertEquals(0f, jct.topCornerRadiusRatio, 0.001f)
        assertTrue("expected JCT rightRatio=${jct.rightRatio} < 0.98", jct.rightRatio < 0.98f)
        assertTrue("expected JCT top=${jct.topRatio} in 0.16..0.19", jct.topRatio in 0.16f..0.19f)
        assertEquals(1.0f, jct.bottomRatio, 0.001f)

        // Photo 4 case: all-white progress bar at 0 m
        val whiteBarPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                whiteBarPixels[row + x] = when {
                    ratio in 0.008f..0.115f && x in 2..76 -> 0xFF0078D4.toInt()
                    ratio >= 0.175f && x in 1..3 -> 0xFFF0F0F0.toInt()
                    ratio >= 0.175f && x <= rightEdgeX -> if (x in 30..50) 0xFF1A1A1A.toInt() else 0xFF4CA04C.toInt()
                    else -> 0xFF3A4F6B.toInt()
                }
            }
        }
        val whiteBarShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = whiteBarPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.008f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 2 shapes for white-bar 3D JCT (0m), got $whiteBarShapes", whiteBarShapes != null && whiteBarShapes.size == 2)
        assertTrue("expected white-bar JCT top=${whiteBarShapes!![1].topRatio} in 0.16..0.19", whiteBarShapes[1].topRatio in 0.16f..0.19f)

        // Photo 5 case: half light-blue / half light-gray progress bar at 170 m with taller lane-equipped banner 0.008..0.19
        val splitBarPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                splitBarPixels[row + x] = when {
                    ratio in 0.008f..0.19f && x in 2..76 -> 0xFF0078D4.toInt()
                    ratio >= 0.20f && ratio < 0.65f && x in 1..3 -> 0xFF66B2FF.toInt()
                    ratio >= 0.65f && x in 1..3 -> 0xFFC0C0C0.toInt()
                    ratio >= 0.20f && x <= rightEdgeX -> if (x in 30..50) 0xFF202020.toInt() else 0xFF4C8040.toInt()
                    else -> 0xFF3A4F6B.toInt()
                }
            }
        }
        val splitBarShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = splitBarPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.008f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.19f,
        )
        assertTrue("expected 2 shapes for split-bar 3D JCT (170m), got $splitBarShapes", splitBarShapes != null && splitBarShapes.size == 2)
        assertTrue("expected split-bar JCT top=${splitBarShapes!![1].topRatio} in 0.19..0.22", splitBarShapes[1].topRatio in 0.19f..0.22f)

        // Photo 2 case: white map text at x=0 and x=5 inside gap (0.12..0.17) while real bar is at x=2 (0.18..1.00)
        val noisyGapPixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                noisyGapPixels[row + x] = when {
                    ratio in 0.008f..0.115f && x in 2..76 -> 0xFF0078D4.toInt()
                    ratio in 0.12f..0.17f && (x == 0 || x == 5) -> 0xFFF0F0F0.toInt() // white map text clutter in gap
                    ratio >= 0.18f && x == 2 -> 0xFF66B2FF.toInt() // actual vertical progress bar column
                    ratio >= 0.18f && x <= rightEdgeX -> 0xFF285818.toInt()
                    else -> 0xFF3A4F6B.toInt()
                }
            }
        }
        val noisyGapShapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = noisyGapPixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.008f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 2 shapes for noisy-gap JCT, got $noisyGapShapes", noisyGapShapes != null && noisyGapShapes.size == 2)
        assertTrue("expected noisy-gap JCT top=${noisyGapShapes!![1].topRatio} in 0.17..0.20 (not pulled up by x=0/x=5 clutter)", noisyGapShapes[1].topRatio in 0.17f..0.20f)
    }

    @Test
    fun extractMoviLinkPanelShapesHandlesState4ExpandedDrawer() {
        val w = 320
        val h = 180
        val rightEdgeX = 79
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = when {
                    ratio in 0.003f..0.114f && x in 2..76 -> 0xFF0078D4.toInt() // floating top blue banner
                    ratio in 0.204f..0.269f && x in 63..75 -> 0xFFF26457.toInt() // high [終了] button inside expanded drawer
                    x <= rightEdgeX && ratio >= 0.16f -> 0xFF2B2E35.toInt() // expanded drawer
                    else -> 0xFF3A4F6B.toInt()
                }
            }
        }

        val shapes = PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
            pixels = pixels,
            width = w,
            height = h,
            columnRightRatio = 0.25f,
            bannerLeftRatio = 0.008f,
            bannerTopRatio = 0.003f,
            bannerRightRatio = 0.24f,
            bannerBottomRatio = 0.114f,
        )
        assertTrue("expected 2 shapes for State 4, got $shapes", shapes != null && shapes.size == 2)
        val drawer = shapes!![1]
        assertTrue("expected drawer top=${drawer.topRatio} in 0.145..0.175", drawer.topRatio in 0.145f..0.175f)
        assertTrue("expected drawer topCornerRadiusRatio > 0", drawer.topCornerRadiusRatio > 0f)
        assertEquals(1.0f, drawer.bottomRatio, 0.001f)
    }

    @Test
    fun extractMoviLinkPanelShapesFailsSafeWhenNoLowerAnchorFound() {
        val w = 320
        val h = 180
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val ratio = y.toFloat() / h.toFloat()
            val row = y * w
            for (x in 0 until w) {
                pixels[row + x] = if (x in 2..76 && ratio < 0.12f) {
                    0xFF0078D4.toInt()
                } else {
                    0xFF3A4F6B.toInt()
                }
            }
        }

        assertNull(
            PhoneNavSubDisplayPolicy.extractMoviLinkPanelShapes(
                pixels = pixels,
                width = w,
                height = h,
                columnRightRatio = 0.25f,
                bannerLeftRatio = 0.008f,
                bannerTopRatio = 0.003f,
                bannerRightRatio = 0.24f,
                bannerBottomRatio = 0.12f,
            ),
        )
    }

    @Test
    fun stabilizeMoviLinkPanelShapesLocksJitterAndWaitsForAnimationToSettle() {
        val base = listOf(
            ColumnPanelShape(0.03f, 0.01f, 0.96f, 0.12f, 0.045f, 0.045f),
            ColumnPanelShape(0f, 0.87f, 0.97f, 1.0f, 0.055f, 0f),
        )
        val jittered = listOf(
            ColumnPanelShape(0.03f, 0.01f, 0.96f, 0.135f, 0.045f, 0.045f), // +0.015 <= 0.025 deadband
            ColumnPanelShape(0f, 0.858f, 0.97f, 1.0f, 0.055f, 0f), // -0.012 <= 0.025 deadband
        )
        val moved = listOf(
            ColumnPanelShape(0.03f, 0.01f, 0.96f, 0.12f, 0.045f, 0.045f),
            ColumnPanelShape(0f, 0.72f, 0.97f, 1.0f, 0.055f, 0f), // -0.15 > deadband
        )

        // Initial detection waits 2 frames to lock
        val (s1, out1) = PhoneNavSubDisplayPolicy.stabilizeMoviLinkPanelShapes(PanelShapeStabilizerState(), base, confirmFrames = 2)
        assertNull("expected null on frame 1 while settling", out1)

        val (s2, out2) = PhoneNavSubDisplayPolicy.stabilizeMoviLinkPanelShapes(s1, base, confirmFrames = 2)
        assertEquals(base, out2)

        // Small jitter within ±0.025 deadband stays locked to exact base coordinates
        val (s3, out3) = PhoneNavSubDisplayPolicy.stabilizeMoviLinkPanelShapes(s2, jittered, confirmFrames = 2)
        assertEquals(base, out3)

        // Large animation jump (> deadband) unmasks for frame 1, then locks once 2 consecutive frames agree
        val (s4, out4) = PhoneNavSubDisplayPolicy.stabilizeMoviLinkPanelShapes(s3, moved, confirmFrames = 2)
        assertNull("expected null during animation transition", out4)

        val (_, out5) = PhoneNavSubDisplayPolicy.stabilizeMoviLinkPanelShapes(s4, moved, confirmFrames = 2)
        assertEquals(moved, out5)
    }

    @Test
    fun extractPanelShapesFromUiNodesSplitsTransparentWrapperForState1AndState2() {
        val rootW = 1200
        val rootH = 1000
        val colRightRatio = 0.25f // colRightVd = 300

        // State 1: transparent full-column wrapper containing Turn list (0..845) + ETA card (870..1000) with "終了"
        val state1Nodes = listOf(
            UiPanelNode("root", "FrameLayout", null, 0, 0, rootW, rootH, depth = 0),
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("turn_list", "RecyclerView", null, 0, 0, 288, 845, depth = 2),
            UiPanelNode("row1", "LinearLayout", null, 0, 0, 288, 120, depth = 3),
            UiPanelNode("row2", "LinearLayout", null, 0, 120, 288, 845, depth = 3),
            UiPanelNode("eta_card", "LinearLayout", null, 0, 870, 288, 1000, depth = 2),
            UiPanelNode("end_btn", "Button", "終了", 220, 910, 278, 975, depth = 3),
        )
        val s1 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(0, 0, rootW, rootH, colRightRatio, state1Nodes)
        assertTrue("expected 2 shapes for State 1 a11y, got $s1", s1 != null && s1.size == 2)
        assertEquals(0f, s1!![0].topRatio, 0.001f)
        assertEquals(0.830f, s1[0].bottomRatio, 0.001f)
        assertTrue("expected turn list bottomCornerRadiusRatio > 0", s1[0].bottomCornerRadiusRatio > 0f)
        assertEquals(0.875f, s1[1].topRatio, 0.001f)
        assertEquals(1.0f, s1[1].bottomRatio, 0.001f)
        assertTrue("expected ETA topCornerRadiusRatio > 0", s1[1].topCornerRadiusRatio > 0f)

        // State 2 (0 lane cards): floating banner + ETA card
        val state2ZeroNodes = listOf(
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("banner", "LinearLayout", null, 9, 10, 286, 115, depth = 2),
            UiPanelNode("eta_card", "LinearLayout", null, 0, 870, 288, 1000, depth = 2),
            UiPanelNode("end_btn", "Button", "終了", 220, 910, 278, 975, depth = 3),
        )
        val s2z = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(0, 0, rootW, rootH, colRightRatio, state2ZeroNodes)
        assertTrue("expected 2 shapes for State 2 (0 lane), got $s2z", s2z != null && s2z.size == 2)
        assertTrue("expected floating banner rounded", s2z!![0].topCornerRadiusRatio > 0f && s2z[0].bottomCornerRadiusRatio > 0f)
        assertEquals(0.016f, s2z[0].topRatio, 0.001f)
        assertEquals(0.112f, s2z[0].bottomRatio, 0.001f)
        assertEquals(0.875f, s2z[1].topRatio, 0.001f)

        // State 2 (2 lane cards with lane_list wrapper — Photo 5 regression case: 0.021f gap splits wrapper)
        val state2TwoNodes = listOf(
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("banner", "LinearLayout", null, 9, 10, 286, 115, depth = 2),
            UiPanelNode("lane_list", "RecyclerView", null, 9, 182, 286, 349, depth = 2),
            UiPanelNode("lane1", "LinearLayout", null, 9, 182, 286, 255, depth = 3),
            UiPanelNode("lane2", "LinearLayout", null, 9, 276, 286, 349, depth = 3),
            UiPanelNode("eta_card", "LinearLayout", null, 0, 870, 288, 1000, depth = 2),
            UiPanelNode("end_btn", "Button", "終了", 220, 910, 278, 975, depth = 3),
        )
        val s2t = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(0, 0, rootW, rootH, colRightRatio, state2TwoNodes)
        assertTrue("expected 4 shapes for State 2 (2 lanes, wrapper split), got $s2t", s2t != null && s2t.size == 4)
        assertTrue("expected lane1 isPill", s2t!![1].isPill)
        assertTrue("expected lane2 isPill", s2t[2].isPill)
        assertEquals(0.184f, s2t[1].topRatio, 0.001f)
        assertEquals(0.253f, s2t[1].bottomRatio, 0.001f)
        assertEquals(0.278f, s2t[2].topRatio, 0.001f)
        assertEquals(0.347f, s2t[2].bottomRatio, 0.001f)
    }

    @Test
    fun extractPanelShapesFromUiNodesDistinguishesState3BranchFromState4Drawer() {
        val rootW = 1200
        val rootH = 1000
        val colRightRatio = 0.25f

        // State 3: floating banner + sharp branch diagram (NO "終了" text)
        val state3Nodes = listOf(
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("banner", "LinearLayout", null, 9, 8, 286, 115, depth = 2),
            UiPanelNode("branch_view", "FrameLayout", null, 0, 180, 288, 1000, depth = 2),
        )
        val s3 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(0, 0, rootW, rootH, colRightRatio, state3Nodes)
        assertTrue("expected 2 shapes for State 3 a11y, got $s3", s3 != null && s3.size == 2)
        assertEquals(0.180f, s3!![1].topRatio, 0.001f)
        assertEquals(0f, s3[1].topCornerRadiusRatio, 0.001f)
        assertEquals(0f, s3[1].bottomCornerRadiusRatio, 0.001f)

        // State 4: floating banner + expanded drawer (160..1000) with "終了" and internal 0.015f gap between header & menu
        val state4Nodes = listOf(
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("banner", "LinearLayout", null, 9, 3, 286, 114, depth = 2),
            UiPanelNode("drawer", "LinearLayout", null, 0, 160, 288, 1000, depth = 2),
            UiPanelNode("drawer_hdr", "LinearLayout", null, 0, 165, 288, 280, depth = 3),
            UiPanelNode("end_btn", "Button", "終了", 220, 200, 278, 265, depth = 4),
            UiPanelNode("menu1", "LinearLayout", "経路情報", 0, 295, 288, 365, depth = 3),
            UiPanelNode("menu2", "LinearLayout", "ターンリスト", 0, 365, 288, 435, depth = 3),
            UiPanelNode("menu3", "LinearLayout", "設定", 0, 435, 288, 510, depth = 3),
        )
        val s4 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(0, 0, rootW, rootH, colRightRatio, state4Nodes)
        assertTrue("expected 2 shapes for State 4 a11y, got $s4", s4 != null && s4.size == 2)
        assertEquals(0.165f, s4!![1].topRatio, 0.001f)
        assertEquals(1.0f, s4[1].bottomRatio, 0.001f)
        assertEquals(0.062f, s4[1].topCornerRadiusRatio, 0.001f)
    }

    @Test
    fun extractPanelShapesFromUiNodesReturnsNullWhenNoLeftColumnPanelsExist() {
        val nodes = listOf(
            UiPanelNode("root", "FrameLayout", null, 0, 0, 1200, 1000, depth = 0),
            UiPanelNode("map_surface", "SurfaceView", null, 0, 0, 1200, 1000, depth = 1),
        )
        assertNull(
            PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(0, 0, 1200, 1000, 0.25f, nodes),
        )
    }

    @Test
    fun extractPanelShapesFromUiNodesDropsTransparentBottomSheetHostInStates1And2() {
        val rootW = 1200
        val rootH = 1000
        val colRightRatio = 0.25f // colRightVd = 300

        // State 1 with transparent 18-100 BottomSheet host wrapping ETA card (870..1000) containing "終了" (910..975)
        val state1WithHost = listOf(
            UiPanelNode("root", "FrameLayout", null, 0, 0, rootW, rootH, depth = 0),
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("turn_list", "RecyclerView", null, 0, 0, 288, 845, depth = 2),
            UiPanelNode("bottom_sheet_host", "FrameLayout", null, 0, 180, 288, 1000, depth = 1),
            UiPanelNode("eta_card", "LinearLayout", null, 0, 870, 288, 1000, depth = 2),
            UiPanelNode("end_btn", "Button", "終了", 220, 910, 278, 975, depth = 3),
        )
        val s1 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            rootLeft = 0,
            rootTop = 0,
            rootWidth = rootW,
            rootHeight = rootH,
            columnRightRatio = colRightRatio,
            nodes = state1WithHost,
            bannerTopRatio = 0.72f,
            bannerBottomRatio = 0.79f,
        )
        assertTrue("expected 2 shapes (host dropped) for State 1, got $s1", s1 != null && s1.size == 2)
        assertEquals(0f, s1!![0].topRatio, 0.001f)
        assertEquals(0.830f, s1[0].bottomRatio, 0.001f)
        assertEquals(0.875f, s1[1].topRatio, 0.001f)
        assertEquals(1.0f, s1[1].bottomRatio, 0.001f)

        // State 2 (0 lane cards) with transparent 18-100 BottomSheet host wrapping ETA card (870..1000)
        val state2ZeroWithHost = listOf(
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("banner", "LinearLayout", null, 9, 10, 286, 115, depth = 2),
            UiPanelNode("bottom_sheet_host", "FrameLayout", null, 0, 180, 288, 1000, depth = 1),
            UiPanelNode("eta_card", "LinearLayout", null, 0, 870, 288, 1000, depth = 2),
            UiPanelNode("end_btn", "Button", "終了", 220, 910, 278, 975, depth = 3),
        )
        val s2z = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            rootLeft = 0,
            rootTop = 0,
            rootWidth = rootW,
            rootHeight = rootH,
            columnRightRatio = colRightRatio,
            nodes = state2ZeroWithHost,
            bannerTopRatio = 0.01f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 2 shapes (host dropped) for State 2 (0 lane), got $s2z", s2z != null && s2z.size == 2)
        assertEquals(0.016f, s2z!![0].topRatio, 0.001f)
        assertEquals(0.112f, s2z[0].bottomRatio, 0.001f)
        assertEquals(0.875f, s2z[1].topRatio, 0.001f)
        assertEquals(1.0f, s2z[1].bottomRatio, 0.001f)
    }

    @Test
    fun extractPanelShapesFromUiNodesSplitsTouchingLanePillsAndGuardsBanner() {
        val rootW = 1200
        val rootH = 1000
        val colRightRatio = 0.25f

        // Two touching pill-sized lane cards (182..265 and 265..349) inside lane_list (182..349)
        val touchingLanes = listOf(
            UiPanelNode("left_col", "FrameLayout", null, 0, 0, 290, 1000, depth = 1),
            UiPanelNode("banner", "LinearLayout", null, 9, 10, 286, 115, depth = 2),
            UiPanelNode("lane_list", "RecyclerView", null, 9, 182, 286, 349, depth = 2),
            UiPanelNode("lane1", "LinearLayout", null, 9, 182, 286, 265, depth = 3),
            UiPanelNode("lane2", "LinearLayout", null, 9, 265, 286, 349, depth = 3),
            UiPanelNode("eta_card", "LinearLayout", null, 0, 870, 288, 1000, depth = 2),
            UiPanelNode("end_btn", "Button", "終了", 220, 910, 278, 975, depth = 3),
        )
        val shapes = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            rootLeft = 0,
            rootTop = 0,
            rootWidth = rootW,
            rootHeight = rootH,
            columnRightRatio = colRightRatio,
            nodes = touchingLanes,
            bannerTopRatio = 0.008f,
            bannerBottomRatio = 0.115f,
        )
        assertTrue("expected 4 shapes with touching lane pills split, got $shapes", shapes != null && shapes.size == 4)
        assertTrue("expected lane1 isPill", shapes!![1].isPill)
        assertTrue("expected lane2 isPill", shapes[2].isPill)
        assertEquals(0.184f, shapes[1].topRatio, 0.001f)
        assertEquals(0.263f, shapes[1].bottomRatio, 0.001f)
        assertEquals(0.267f, shapes[2].topRatio, 0.001f)
        assertEquals(0.347f, shapes[2].bottomRatio, 0.001f)

        // Missing banner frame (only branch_view 180..1000 present) must fail closed to null
        val missingBannerNodes = listOf(
            UiPanelNode("branch_view", "FrameLayout", null, 0, 180, 288, 1000, depth = 2),
        )
        assertNull(
            PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
                rootLeft = 0,
                rootTop = 0,
                rootWidth = rootW,
                rootHeight = rootH,
                columnRightRatio = colRightRatio,
                nodes = missingBannerNodes,
                bannerTopRatio = 0.008f,
                bannerBottomRatio = 0.115f,
            ),
        )
    }

    @Test
    fun extractPanelShapesFromUiNodesUsesMoviLinkViewIdWhitelistAcrossAllFourStates() {
        val pkg = "jp.co.toyotaconnected.tlbsapp:id/"
        val rootW = 1200
        val rootH = 660
        val colRightRatio = 280f / 1200f

        val commonTransparentWrappers = listOf(
            UiPanelNode("${pkg}route_guide_frame_left_pain", "RelativeLayout", null, 0, 0, 280, 660, depth = 17),
            UiPanelNode(null, "FrameLayout", null, 0, 118, 280, 660, depth = 18),
            UiPanelNode("${pkg}forward_route_info_frame_option_anim_view", "LinearLayout", null, 0, 118, 280, 660, depth = 19),
        )

        // State 1: turn_list + eta_frame (+ always-visible transparent anim_view 118..660)
        val state1 = commonTransparentWrappers + listOf(
            UiPanelNode("${pkg}turn_list", "LinearLayout", null, 0, 0, 280, 561, depth = 20),
            UiPanelNode("${pkg}nav_hmi_expandable_eta", "GuidanceEtaExpandableView", null, 0, 571, 280, 660, depth = 18),
            UiPanelNode("${pkg}eta_frame", "LinearLayout", null, 0, 571, 280, 660, depth = 19),
        )
        val s1 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            0, 0, rootW, rootH, colRightRatio, state1,
            bannerTopRatio = 0.72f, bannerBottomRatio = 0.79f,
        )
        assertTrue("expected 2 shapes for State 1 whitelist, got $s1", s1 != null && s1.size == 2)
        assertEquals(0f, s1!![0].topRatio, 0.001f)
        assertEquals(561f / 660f - 0.003f, s1[0].bottomRatio, 0.001f)
        assertEquals(0f, s1[0].topCornerRadiusRatio, 0.001f)
        assertEquals(0.060f, s1[0].bottomCornerRadiusRatio, 0.001f)
        assertEquals(571f / 660f + 0.003f, s1[1].topRatio, 0.001f)
        assertEquals(1.0f, s1[1].bottomRatio, 0.001f)
        assertEquals(0.062f, s1[1].topCornerRadiusRatio, 0.001f)

        // State 2 (0 lanes): forward_route_info_frame + eta_frame (+ transparent anim_view)
        val state2Zero = commonTransparentWrappers + listOf(
            UiPanelNode("${pkg}route_guide_header_frame", "LinearLayout", null, 0, 0, 280, 78, depth = 18),
            UiPanelNode("${pkg}forward_route_info_frame", "ShadowLinearLayout", null, 5, 5, 275, 78, depth = 19),
            UiPanelNode("${pkg}eta_frame", "LinearLayout", null, 0, 571, 280, 660, depth = 19),
        )
        val s2z = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            0, 0, rootW, rootH, colRightRatio, state2Zero,
            bannerTopRatio = 0.008f, bannerBottomRatio = 0.118f,
        )
        assertTrue("expected 2 shapes for State 2 (0 lanes) whitelist, got $s2z", s2z != null && s2z.size == 2)
        assertEquals(5f / 660f + 0.006f, s2z!![0].topRatio, 0.001f)
        assertEquals(78f / 660f - 0.003f, s2z[0].bottomRatio, 0.001f)
        assertEquals(0.052f, s2z[0].topCornerRadiusRatio, 0.001f)
        assertEquals(0.052f, s2z[0].bottomCornerRadiusRatio, 0.001f)
        assertEquals(571f / 660f + 0.003f, s2z[1].topRatio, 0.001f)

        // State 2 (2 lanes): forward_route_info_frame + 1st/2nd lane pills + eta_frame (+ wrappers)
        val state2Two = commonTransparentWrappers + listOf(
            UiPanelNode("${pkg}route_guide_header_frame", "LinearLayout", null, 0, 0, 280, 78, depth = 18),
            UiPanelNode("${pkg}forward_route_info_frame", "ShadowLinearLayout", null, 5, 5, 275, 78, depth = 19),
            UiPanelNode("${pkg}nav_hmi_lane_list_info_frame", "FrameLayout", null, 0, 118, 280, 237, depth = 19),
            UiPanelNode("${pkg}nav_hmi_lane_list_info_1st", "ShadowLaneListItemView", null, 5, 118, 275, 170, depth = 20),
            UiPanelNode("${pkg}nav_hmi_lane_list_info_2nd", "ShadowLaneListItemView", null, 5, 175, 275, 227, depth = 20),
            UiPanelNode("${pkg}eta_frame", "LinearLayout", null, 0, 571, 280, 660, depth = 19),
        )
        val s2t = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            0, 0, rootW, rootH, colRightRatio, state2Two,
            bannerTopRatio = 0.008f, bannerBottomRatio = 0.118f,
        )
        assertTrue("expected 4 shapes for State 2 (2 lanes) whitelist, got $s2t", s2t != null && s2t.size == 4)
        assertTrue("expected lane 1 isPill", s2t!![1].isPill)
        assertTrue("expected lane 2 isPill", s2t[2].isPill)
        assertEquals(118f / 660f + 0.002f, s2t[1].topRatio, 0.001f)
        assertEquals(170f / 660f - 0.002f, s2t[1].bottomRatio, 0.001f)
        assertEquals(175f / 660f + 0.002f, s2t[2].topRatio, 0.001f)
        assertEquals(227f / 660f - 0.002f, s2t[2].bottomRatio, 0.001f)

        // State 3: forward_route_info_frame + zoom_in_guidance_frame (sharp corners)
        val state3 = commonTransparentWrappers + listOf(
            UiPanelNode("${pkg}forward_route_info_frame", "ShadowLinearLayout", null, 5, 5, 275, 78, depth = 19),
            UiPanelNode("${pkg}zoom_in_guidance_frame", "RelativeLayout", null, 0, 118, 280, 660, depth = 20),
        )
        val s3 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            0, 0, rootW, rootH, colRightRatio, state3,
            bannerTopRatio = 0.008f, bannerBottomRatio = 0.118f,
        )
        assertTrue("expected 2 shapes for State 3 whitelist, got $s3", s3 != null && s3.size == 2)
        assertEquals(118f / 660f, s3!![1].topRatio, 0.001f)
        assertEquals(1.0f, s3[1].bottomRatio, 0.001f)
        assertEquals(0f, s3[1].topCornerRadiusRatio, 0.001f)
        assertEquals(0f, s3[1].bottomCornerRadiusRatio, 0.001f)

        // State 4: forward_route_info_frame + expanded eta_frame (top rounded)
        val state4 = commonTransparentWrappers + listOf(
            UiPanelNode("${pkg}forward_route_info_frame", "ShadowLinearLayout", null, 5, 5, 275, 78, depth = 19),
            UiPanelNode("${pkg}eta_frame", "LinearLayout", null, 0, 108, 280, 660, depth = 19),
        )
        val s4 = PhoneNavSubDisplayPolicy.extractPanelShapesFromUiNodes(
            0, 0, rootW, rootH, colRightRatio, state4,
            bannerTopRatio = 0.008f, bannerBottomRatio = 0.118f,
        )
        assertTrue("expected 2 shapes for State 4 whitelist, got $s4", s4 != null && s4.size == 2)
        assertEquals(108f / 660f + 0.003f, s4!![1].topRatio, 0.001f)
        assertEquals(1.0f, s4[1].bottomRatio, 0.001f)
        assertEquals(0.062f, s4[1].topCornerRadiusRatio, 0.001f)
    }

    @Test
    fun applyMildSharpenIntoMatchesAllocatingVersionAndValidatesBounds() {
        val w = 4
        val h = 4
        val src = IntArray(w * h) { idx ->
            val v = if ((idx / w + idx % w) % 2 == 0) 60 else 180
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        val expected = PhoneNavSubDisplayPolicy.applyMildSharpen(src, w, h)
        val reused = IntArray(w * h)
        assertTrue(PhoneNavSubDisplayPolicy.applyMildSharpenInto(src, reused, w, h))
        assertArrayEquals(expected, reused)

        assertFalse(PhoneNavSubDisplayPolicy.applyMildSharpenInto(src, IntArray(w * h - 1), w, h))
        assertFalse(PhoneNavSubDisplayPolicy.applyMildSharpenInto(src, reused, 2, 2))
    }

    @Test
    fun navAccessibilityShouldKeepPollingOnlyWhenDisplayOrBusActive() {
        assertFalse(NavAccessibilityService.shouldKeepPolling(Display.INVALID_DISPLAY, busActive = false))
        assertTrue(NavAccessibilityService.shouldKeepPolling(Display.INVALID_DISPLAY, busActive = true))
        assertTrue(NavAccessibilityService.shouldKeepPolling(8, busActive = false))
        assertTrue(NavAccessibilityService.shouldKeepPolling(8, busActive = true))
    }
}
