package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavVisualBannerDetectorTest {

    private val mapBgColor = 0xFF1F2B40.toInt()
    private val guidanceBlue = 0xFF1952B8.toInt()
    private val pureWhite = 0xFFFFFFFF.toInt()
    private val lavenderLabel = 0xFF6987D7.toInt()
    private val cyanRoute = 0xFF00D0FF.toInt()

    private fun fillRect(
        pixels: IntArray,
        w: Int,
        h: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        color: Int,
    ) {
        val x0 = left.coerceIn(0, w)
        val x1 = right.coerceIn(0, w)
        val y0 = top.coerceIn(0, h)
        val y1 = bottom.coerceIn(0, h)
        for (y in y0 until y1) {
            val row = y * w
            for (x in x0 until x1) {
                pixels[row + x] = color
            }
        }
    }

    private fun drawSyntheticBanner(
        pixels: IntArray,
        w: Int,
        h: Int,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ) {
        fillRect(pixels, w, h, left, top, right, bottom, guidanceBlue)
        val bh = bottom - top
        val bw = right - left
        // Arrow block on left (~12% area)
        fillRect(
            pixels, w, h,
            left + (bh * 0.25f).toInt(),
            top + (bh * 0.20f).toInt(),
            left + (bh * 0.55f).toInt(),
            bottom - (bh * 0.20f).toInt(),
            pureWhite,
        )
        // Text bar on right
        fillRect(
            pixels, w, h,
            left + (bh * 1.1f).toInt(),
            top + (bh * 0.30f).toInt(),
            right - (bw * 0.12f).toInt(),
            top + (bh * 0.65f).toInt(),
            pureWhite,
        )
    }

    @Test
    fun `detectBlueBanner finds expanded banner across resolutions without fixed coords`() {
        for ((w, h) in listOf(320 to 180, 240 to 135, 180 to 320)) {
            val pixels = IntArray(w * h) { mapBgColor }
            val bLeft = 0
            val bTop = (h * 0.63f).toInt()
            val bRight = (w * 0.24f).toInt()
            val bBottom = (h * 0.72f).toInt()
            drawSyntheticBanner(pixels, w, h, bLeft, bTop, bRight, bBottom)

            val detected = NavVisualBannerDetector.detectBlueBanner(pixels, w, h)
            assertNotNull("Expected banner for ${w}x${h}", detected)
            detected!!
            assertTrue(detected.bounds.left <= 0.02f)
            assertTrue(kotlin.math.abs(detected.bounds.top - 0.63f) < 0.03f)
            assertTrue(kotlin.math.abs(detected.bounds.right - 0.24f) < 0.03f)

            val regions = NavVisualBannerDetector.splitBannerRegions(detected, w, h)
            assertTrue(regions.arrowRect.right > regions.arrowRect.left)
            assertEquals(regions.arrowRect.right, regions.textRect.left, 0.001f)
            assertTrue(regions.textRect.right > regions.textRect.left)
        }
    }

    @Test
    fun `detectBlueBanner finds collapsed top-left banner`() {
        val w = 320
        val h = 180
        val pixels = IntArray(w * h) { mapBgColor }
        drawSyntheticBanner(pixels, w, h, 2, 16, 74, 34)

        val detected = NavVisualBannerDetector.detectBlueBanner(pixels, w, h)
        assertNotNull(detected)
        detected!!
        assertTrue(detected.bounds.top < 0.12f)
        assertTrue(detected.bounds.right < 0.26f)
    }

    @Test
    fun `detectBlueBanner ignores lavender road labels, solid lakes, and cyan route lines`() {
        val w = 320
        val h = 180
        val pixels = IntArray(w * h) { mapBgColor }
        // Lavender label (must fail isGuidanceBlue)
        fillRect(pixels, w, h, 140, 140, 220, 154, lavenderLabel)
        // Solid blue rectangle without any white text/arrow (whiteRatio == 0)
        fillRect(pixels, w, h, 250, 10, 310, 28, guidanceBlue)
        // Thin vertical cyan route line
        fillRect(pixels, w, h, 180, 0, 184, 180, cyanRoute)

        val detected = NavVisualBannerDetector.detectBlueBanner(pixels, w, h)
        assertNull(detected)
    }

    @Test
    fun `detectBlueBanner accepts sparse roadless banner with distance and arrow only`() {
        val w = 320
        val h = 180
        val pixels = IntArray(w * h) { mapBgColor }
        // Wide banner 78x16 = 1248 px; white arrow + short distance = 16 px (~1.28% white ratio)
        fillRect(pixels, w, h, 0, 112, 78, 128, guidanceBlue)
        fillRect(pixels, w, h, 4, 118, 6, 122, pureWhite)
        fillRect(pixels, w, h, 14, 118, 16, 122, pureWhite)

        val detected = NavVisualBannerDetector.detectBlueBanner(pixels, w, h)
        assertNotNull("Expected sparse roadless banner to be detected", detected)
        detected!!
        assertTrue(detected.whiteRatio in 0.008f..0.025f)

        val snap = NavNotificationSnapshot(
            packageName = "jp.co.toyotaconnected.tlbsapp",
            appVersionCode = 490L,
            appVersionName = "4.1.0",
            notificationKey = "vis:jp.co.toyotaconnected.tlbsapp",
            title = "7.6 km",
            text = null,
            subText = null,
            bigText = "7.6 km",
            isOngoing = true,
            iconHash = "0011223344556677",
            hasIcon = true,
            postedAtMs = 1L,
            visualTurnHint = NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
        )
        val parsed = NavNotificationParser.parse(snap, null)!!
        assertEquals(7600, parsed.distanceMeters)
        assertEquals("", parsed.roadName)
        assertEquals(NavTurnType.TURN, parsed.turnType)
        assertEquals(NavTurnSide.LEFT, parsed.turnSide)
    }

    @Test
    fun `analyzeArrow classifies straight, right, left, slight, and u-turn`() {
        val w = 48
        val h = 48

        fun makeArrow(draw: (IntArray) -> Unit): IntArray {
            val px = IntArray(w * h) { guidanceBlue }
            draw(px)
            return px
        }

        // Straight up arrow
        val straight = makeArrow { px ->
            fillRect(px, w, h, 21, 8, 27, 40, pureWhite)
            fillRect(px, w, h, 14, 10, 34, 15, pureWhite)
        }
        val straightRes = NavVisualBannerDetector.analyzeArrow(straight, w, h)
        assertNotNull(straightRes)
        assertEquals(NavTurnType.STRAIGHT, straightRes!!.turnSpec.type)
        assertEquals(16, straightRes.dHashHex.length)

        // Right turn arrow (bottom-left stem going right at top)
        val rightTurn = makeArrow { px ->
            fillRect(px, w, h, 12, 16, 17, 40, pureWhite)
            fillRect(px, w, h, 12, 10, 38, 16, pureWhite)
        }
        val rightRes = NavVisualBannerDetector.analyzeArrow(rightTurn, w, h)!!
        assertEquals(NavTurnType.TURN, rightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, rightRes.turnSpec.side)

        // Left turn arrow (bottom-right stem going left at top)
        val leftTurn = makeArrow { px ->
            fillRect(px, w, h, 31, 16, 36, 40, pureWhite)
            fillRect(px, w, h, 10, 10, 36, 16, pureWhite)
        }
        val leftRes = NavVisualBannerDetector.analyzeArrow(leftTurn, w, h)!!
        assertEquals(NavTurnType.TURN, leftRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, leftRes.turnSpec.side)

        // Slight right arrow
        val slightRight = makeArrow { px ->
            fillRect(px, w, h, 18, 26, 23, 40, pureWhite)
            fillRect(px, w, h, 22, 16, 27, 27, pureWhite)
            fillRect(px, w, h, 25, 8, 30, 17, pureWhite)
        }
        val slightRightRes = NavVisualBannerDetector.analyzeArrow(slightRight, w, h)!!
        assertEquals(NavTurnType.SLIGHT_TURN, slightRightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, slightRightRes.turnSpec.side)

        // U-turn (inverted U with two separated vertical legs at bottom)
        val uTurn = makeArrow { px ->
            fillRect(px, w, h, 11, 12, 16, 40, pureWhite)
            fillRect(px, w, h, 32, 12, 37, 40, pureWhite)
            fillRect(px, w, h, 11, 8, 37, 13, pureWhite)
        }
        val uTurnRes = NavVisualBannerDetector.analyzeArrow(uTurn, w, h)!!
        assertEquals(NavTurnType.U_TURN, uTurnRes.turnSpec.type)

        // Wide 45° slight right arrow (diagonal stem + head, large dxScaled but not 90° horizontal bar)
        val wideSlightRight = makeArrow { px ->
            for (i in 0..24) {
                val cx = 12 + (i * 0.75f).toInt()
                val cy = 38 - i
                fillRect(px, w, h, cx - 2, cy - 2, cx + 3, cy + 2, pureWhite)
            }
            // Arrowhead at top-right
            fillRect(px, w, h, 26, 8, 34, 15, pureWhite)
        }
        val wideSlightRightRes = NavVisualBannerDetector.analyzeArrow(wideSlightRight, w, h)!!
        assertEquals(NavTurnType.SLIGHT_TURN, wideSlightRightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, wideSlightRightRes.turnSpec.side)

        // Wide 45° slight left arrow
        val wideSlightLeft = makeArrow { px ->
            for (i in 0..24) {
                val cx = 35 - (i * 0.75f).toInt()
                val cy = 38 - i
                fillRect(px, w, h, cx - 2, cy - 2, cx + 3, cy + 2, pureWhite)
            }
            fillRect(px, w, h, 13, 8, 21, 15, pureWhite)
        }
        val wideSlightLeftRes = NavVisualBannerDetector.analyzeArrow(wideSlightLeft, w, h)!!
        assertEquals(NavTurnType.SLIGHT_TURN, wideSlightLeftRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, wideSlightLeftRes.turnSpec.side)

        // Y-fork with right branch emphasized
        val forkRight = makeArrow { px ->
            // Bottom stem
            fillRect(px, w, h, 21, 24, 27, 42, pureWhite)
            // Left muted branch
            fillRect(px, w, h, 12, 10, 16, 22, pureWhite)
            // Right thick branch + arrowhead
            fillRect(px, w, h, 30, 8, 38, 24, pureWhite)
        }
        val forkRightRes = NavVisualBannerDetector.analyzeArrow(forkRight, w, h)!!
        assertEquals(NavTurnType.FORK, forkRightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, forkRightRes.turnSpec.side)

        // Y-fork with left branch emphasized
        val forkLeft = makeArrow { px ->
            // Bottom stem
            fillRect(px, w, h, 21, 24, 27, 42, pureWhite)
            // Left thick branch + arrowhead
            fillRect(px, w, h, 10, 8, 18, 24, pureWhite)
            // Right muted branch
            fillRect(px, w, h, 32, 10, 36, 22, pureWhite)
        }
        val forkLeftRes = NavVisualBannerDetector.analyzeArrow(forkLeft, w, h)!!
        assertEquals(NavTurnType.FORK, forkLeftRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, forkLeftRes.turnSpec.side)

        // Sharp left (↙): stem on right going down to bottom, diagonal arm going down-left stopping above bottom 15%
        val sharpLeft = makeArrow { px ->
            fillRect(px, w, h, 31, 10, 36, 42, pureWhite)
            fillRect(px, w, h, 18, 8, 35, 13, pureWhite)
            fillRect(px, w, h, 12, 12, 18, 31, pureWhite)
        }
        val sharpLeftRes = NavVisualBannerDetector.analyzeArrow(sharpLeft, w, h)!!
        assertEquals(NavTurnType.SHARP_TURN, sharpLeftRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, sharpLeftRes.turnSpec.side)

        // Sharp right (↘): stem on left going down to bottom, diagonal arm going down-right stopping above bottom 15%
        val sharpRight = makeArrow { px ->
            fillRect(px, w, h, 12, 10, 17, 42, pureWhite)
            fillRect(px, w, h, 13, 8, 30, 13, pureWhite)
            fillRect(px, w, h, 30, 12, 36, 31, pureWhite)
        }
        val sharpRightRes = NavVisualBannerDetector.analyzeArrow(sharpRight, w, h)!!
        assertEquals(NavTurnType.SHARP_TURN, sharpRightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, sharpRightRes.turnSpec.side)

        // MoviLink-style 90° left turn with pointed triangular arrowhead (barb creates 2 runs at ~30..45% height)
        val pointedLeftTurn = makeArrow { px ->
            // Right-side vertical stem
            fillRect(px, w, h, 31, 16, 36, 42, pureWhite)
            // Upper horizontal bar
            fillRect(px, w, h, 14, 13, 36, 18, pureWhite)
            // Pointed triangular tip extending above & below bar on the left
            fillRect(px, w, h, 14, 7, 19, 23, pureWhite)
            fillRect(px, w, h, 10, 10, 15, 20, pureWhite)
            fillRect(px, w, h, 7, 13, 11, 17, pureWhite)
        }
        val pointedLeftRes = NavVisualBannerDetector.analyzeArrow(pointedLeftTurn, w, h)!!
        assertEquals(NavTurnType.TURN, pointedLeftRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, pointedLeftRes.turnSpec.side)

        // MoviLink-style 90° right turn with pointed triangular arrowhead
        val pointedRightTurn = makeArrow { px ->
            // Left-side vertical stem
            fillRect(px, w, h, 12, 16, 17, 42, pureWhite)
            // Upper horizontal bar
            fillRect(px, w, h, 12, 13, 34, 18, pureWhite)
            // Pointed triangular tip extending above & below bar on the right
            fillRect(px, w, h, 29, 7, 34, 23, pureWhite)
            fillRect(px, w, h, 33, 10, 38, 20, pureWhite)
            fillRect(px, w, h, 37, 13, 41, 17, pureWhite)
        }
        val pointedRightRes = NavVisualBannerDetector.analyzeArrow(pointedRightTurn, w, h)!!
        assertEquals(NavTurnType.TURN, pointedRightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, pointedRightRes.turnSpec.side)
    }

    @Test
    fun `findArrowTextSplitX separates arrow and 2-line or 1-line text in the blue gap`() {
        // Synthetic 2-line collapsed banner (280x90): arrow at x=12..34, gap 35..47, text 48..250
        val w2 = 280
        val h2 = 90
        val collapsed = IntArray(w2 * h2) { guidanceBlue }
        fillRect(collapsed, w2, h2, 12, 16, 35, 74, pureWhite)
        fillRect(collapsed, w2, h2, 48, 12, 130, 38, pureWhite)
        fillRect(collapsed, w2, h2, 48, 48, 220, 76, pureWhite)
        val splitCollapsed = NavVisualBannerDetector.findArrowTextSplitX(collapsed, w2, h2)
        assertTrue("Expected split inside blue gap [35..47], got $splitCollapsed", splitCollapsed in 35..47)

        // Synthetic 1-line expanded banner (295x48): arrow at x=12..34, gap 35..52, text 53..260
        val w1 = 295
        val h1 = 48
        val expanded = IntArray(w1 * h1) { guidanceBlue }
        fillRect(expanded, w1, h1, 12, 10, 35, 38, pureWhite)
        fillRect(expanded, w1, h1, 53, 14, 120, 34, pureWhite)
        fillRect(expanded, w1, h1, 140, 14, 260, 34, pureWhite)
        val splitExpanded = NavVisualBannerDetector.findArrowTextSplitX(expanded, w1, h1)
        assertTrue("Expected split inside blue gap [35..52], got $splitExpanded", splitExpanded in 35..52)
    }

    @Test
    fun `cleanBannerOcrText strips sonosaki and splits distance and road`() {
        val (d1, r1) = NavVisualBannerDetector.cleanBannerOcrText("1.4 km\nその先")
        assertEquals("1.4 km", d1)
        assertNull(r1)

        val (d2, r2) = NavVisualBannerDetector.cleanBannerOcrText("510 m 松戸市立総合...")
        assertEquals("510 m", d2)
        assertEquals("松戸市立総合...", r2)

        val (d3, r3) = NavVisualBannerDetector.cleanBannerOcrText("11 km その先 1\n久喜白岡JCT")
        assertEquals("11 km", d3)
        assertEquals("久喜白岡JCT", r3)

        val (d4, r4) = NavVisualBannerDetector.cleanBannerOcrText("780 m その先 T\n三郷JCT")
        assertEquals("780 m", d4)
        assertEquals("三郷JCT", r4)

        val (d5, r5) = NavVisualBannerDetector.cleanBannerOcrText("50 m その先ア")
        assertEquals("50 m", d5)
        assertNull(r5)
    }

    @Test
    fun `NavNotificationParser uses visualTurnHint fallback and respects iconHashMap override`() {
        val snap = NavNotificationSnapshot(
            packageName = "jp.co.toyotaconnected.tlbsapp",
            appVersionCode = 100L,
            appVersionName = "1.0.0",
            notificationKey = "vis:movilink",
            title = "510 m",
            text = "松戸市立総合...",
            subText = null,
            bigText = "510 m 松戸市立総合...",
            isOngoing = true,
            iconHash = "0123456789abcdef",
            hasIcon = true,
            postedAtMs = 1L,
            visualTurnHint = NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
        )
        val parsedFallback = NavNotificationParser.parse(snap, null)!!
        assertEquals(NavTurnType.SLIGHT_TURN, parsedFallback.turnType)
        assertEquals(NavTurnSide.RIGHT, parsedFallback.turnSide)
        assertEquals(510, parsedFallback.distanceMeters)
        assertEquals("松戸市立総合...", parsedFallback.roadName)
        assertEquals("visualArrow", parsedFallback.matchedBy)

        val learnedProfile = NavProfile(
            id = "learned",
            packageName = "jp.co.toyotaconnected.tlbsapp",
            displayName = "MoviLink",
            source = NavProfile.SOURCE_CAPTURED,
            iconHashMap = mapOf(
                "0123456789abcdef" to NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
            ),
        )
        val parsedLearned = NavNotificationParser.parse(snap, learnedProfile)!!
        assertEquals(NavTurnType.TURN, parsedLearned.turnType)
        assertEquals(NavTurnSide.RIGHT, parsedLearned.turnSide)
        assertEquals("iconHash", parsedLearned.matchedBy)
    }

    private fun cropPixels(
        pixels: IntArray,
        width: Int,
        bounds: PixelBounds,
    ): IntArray {
        val tw = bounds.right - bounds.left
        val th = bounds.bottom - bounds.top
        val out = IntArray(tw * th)
        for (y in 0 until th) {
            System.arraycopy(pixels, (bounds.top + y) * width + bounds.left, out, y * tw, tw)
        }
        return out
    }

    private fun extractArrowSlice(
        pixels: IntArray,
        width: Int,
        height: Int,
        splitX: Int,
    ): IntArray {
        val out = IntArray(splitX * height)
        for (y in 0 until height) {
            System.arraycopy(pixels, y * width, out, y * splitX, splitX)
        }
        return out
    }

    @Test
    fun `trimBannerBounds strips top and bottom white divider lines`() {
        val w = 225
        val h = 40
        val pixels = IntArray(w * h) { guidanceBlue }
        // Top 1px white line and bottom 2px white divider line
        fillRect(pixels, w, h, 0, 0, w, 1, pureWhite)
        fillRect(pixels, w, h, 0, 38, w, 40, pureWhite)
        // Arrow and text inside the blue banner
        fillRect(pixels, w, h, 18, 8, 36, 30, pureWhite)
        fillRect(pixels, w, h, 56, 12, 180, 28, pureWhite)

        val trimmed = NavVisualBannerDetector.trimBannerBounds(pixels, w, h)
        assertNotNull(trimmed)
        assertEquals(PixelBounds(0, 1, 225, 38), trimmed)
    }

    @Test
    fun `trimBannerBounds restores accurate arrow classification with bottom divider`() {
        val w = 225
        val h = 38

        fun runTrimmedClassification(drawArrow: (IntArray) -> Unit): NavTurnSpec {
            val pixels = IntArray(w * h) { guidanceBlue }
            drawArrow(pixels)
            // Text block on right (separated by blue gap around x=42..54)
            fillRect(pixels, w, h, 56, 10, 160, 28, pureWhite)
            // 2px full-width white separator at bottom that previously broke arrow analysis
            fillRect(pixels, w, h, 0, h - 2, w, h, pureWhite)

            val trimmed = NavVisualBannerDetector.trimBannerBounds(pixels, w, h)!!
            val tw = trimmed.right - trimmed.left
            val th = trimmed.bottom - trimmed.top
            val cropped = cropPixels(pixels, w, trimmed)
            val splitX = NavVisualBannerDetector.findArrowTextSplitX(cropped, tw, th)
            val arrowPixels = extractArrowSlice(cropped, tw, th, splitX)
            return NavVisualBannerDetector.analyzeArrow(arrowPixels, splitX, th)!!.turnSpec
        }

        // 90-degree right turn (↱)
        val rightTurnSpec = runTrimmedClassification { px ->
            fillRect(px, w, h, 18, 12, 22, 29, pureWhite)
            fillRect(px, w, h, 18, 10, 36, 14, pureWhite)
            fillRect(px, w, h, 31, 7, 36, 17, pureWhite)
            fillRect(px, w, h, 35, 9, 39, 15, pureWhite)
        }
        assertEquals(NavTurnType.TURN, rightTurnSpec.type)
        assertEquals(NavTurnSide.RIGHT, rightTurnSpec.side)

        // Slight left (↖)
        val slightLeftSpec = runTrimmedClassification { px ->
            fillRect(px, w, h, 26, 23, 30, 30, pureWhite)
            fillRect(px, w, h, 23, 15, 27, 23, pureWhite)
            fillRect(px, w, h, 20, 7, 24, 15, pureWhite)
        }
        assertEquals(NavTurnType.SLIGHT_TURN, slightLeftSpec.type)
        assertEquals(NavTurnSide.LEFT, slightLeftSpec.side)

        // Straight (↑)
        val straightSpec = runTrimmedClassification { px ->
            fillRect(px, w, h, 25, 8, 29, 30, pureWhite)
            fillRect(px, w, h, 20, 10, 34, 14, pureWhite)
        }
        assertEquals(NavTurnType.STRAIGHT, straightSpec.type)
    }

    @Test
    fun `cleanBannerOcrText strips truncated trailing parentheses but preserves closed ones`() {
        val (d1, r1) = NavVisualBannerDetector.cleanBannerOcrText("890 m 鷹野五丁目 (...")
        assertEquals("890 m", d1)
        assertEquals("鷹野五丁目", r1)

        val (d2, r2) = NavVisualBannerDetector.cleanBannerOcrText("750 m 鷹野五丁目(.")
        assertEquals("750 m", d2)
        assertEquals("鷹野五丁目", r2)

        val (d3, r3) = NavVisualBannerDetector.cleanBannerOcrText("620 m 鷹野五丁目(..")
        assertEquals("620 m", d3)
        assertEquals("鷹野五丁目", r3)

        val (d4, r4) = NavVisualBannerDetector.cleanBannerOcrText("400 m 鷹野五丁目 (")
        assertEquals("400 m", d4)
        assertEquals("鷹野五丁目", r4)

        val (d5, r5) = NavVisualBannerDetector.cleanBannerOcrText("300 m 鷹野五丁目(東)")
        assertEquals("300 m", d5)
        assertEquals("鷹野五丁目(東)", r5)

        val (d6, r6) = NavVisualBannerDetector.cleanBannerOcrText("19 km 久喜白岡JCT.")
        assertEquals("19 km", d6)
        assertEquals("久喜白岡JCT", r6)

        val (d7, r7) = NavVisualBannerDetector.cleanBannerOcrText("510 m 松戸市立総合...")
        assertEquals("510 m", d7)
        assertEquals("松戸市立総合...", r7)
    }

    @Test
    fun `analyzeArrow keeps 45-degree slight turns with wide arrowhead as SLIGHT_TURN`() {
        val w = 48
        val h = 48

        // Slight right (↗): arrowhead spans ~60% of tw (maxTopRunRatio ≈ 0.60, dxScaled ≈ 0.37)
        val slightRightWideHead = IntArray(w * h) { guidanceBlue }
        fillRect(slightRightWideHead, w, h, 14, 26, 18, 38, pureWhite)
        fillRect(slightRightWideHead, w, h, 16, 20, 21, 27, pureWhite)
        fillRect(slightRightWideHead, w, h, 19, 16, 24, 21, pureWhite)
        fillRect(slightRightWideHead, w, h, 22, 10, 34, 16, pureWhite)
        fillRect(slightRightWideHead, w, h, 28, 10, 34, 21, pureWhite)
        val rightRes = NavVisualBannerDetector.analyzeArrow(slightRightWideHead, w, h)!!
        assertEquals(NavTurnType.SLIGHT_TURN, rightRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, rightRes.turnSpec.side)

        // Mirrored slight left (↖)
        val slightLeftWideHead = IntArray(w * h) { guidanceBlue }
        fillRect(slightLeftWideHead, w, h, 30, 26, 34, 38, pureWhite)
        fillRect(slightLeftWideHead, w, h, 27, 20, 32, 27, pureWhite)
        fillRect(slightLeftWideHead, w, h, 24, 16, 29, 21, pureWhite)
        fillRect(slightLeftWideHead, w, h, 14, 10, 26, 16, pureWhite)
        fillRect(slightLeftWideHead, w, h, 14, 10, 20, 21, pureWhite)
        val leftRes = NavVisualBannerDetector.analyzeArrow(slightLeftWideHead, w, h)!!
        assertEquals(NavTurnType.SLIGHT_TURN, leftRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, leftRes.turnSpec.side)
    }

    @Test
    fun `detectYahooTopBanner detects dark blue local banner and stops before touching moat`() {
        val w = 320
        val h = 180
        val yahooBlue = 0xFF01388B.toInt()
        val dividerBlue = 0xFF6E9EDC.toInt()
        val pixels = IntArray(w * h) { mapBgColor }

        // Main top bar: full width, y=[0..16), with protruding top-left arrow box x=[0..22), y=[0..23)
        fillRect(pixels, w, h, 0, 0, w, 16, yahooBlue)
        fillRect(pixels, w, h, 0, 0, 22, 23, yahooBlue)
        // Thin vertical separator line between arrow box and text bar
        fillRect(pixels, w, h, 21, 0, 22, 16, dividerBlue)
        // Left-turn white arrow inside arrow box
        fillRect(pixels, w, h, 12, 7, 15, 19, pureWhite)
        fillRect(pixels, w, h, 5, 6, 15, 9, pureWhite)
        // White text inside top bar ("100m・左折")
        fillRect(pixels, w, h, 32, 4, 120, 12, pureWhite)
        // Dark-blue moat touching the bottom edge of the bar ONLY on the left half
        fillRect(pixels, w, h, 26, 16, 175, 80, yahooBlue)

        val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)
        assertNotNull("Expected Yahoo local blue top banner", detected)
        detected!!
        assertEquals(YahooBannerTheme.LOCAL_BLUE, detected.theme)
        assertEquals(0f, detected.barBounds.top, 0.01f)
        // Must stop at main banner bottom (y=16 -> 0.089), NOT absorb the moat (y=80 -> 0.444)
        assertTrue("Expected barBounds.bottom near 16/180, got ${detected.barBounds.bottom}", detected.barBounds.bottom in 0.07f..0.11f)
        assertTrue("Expected protruding arrowRect.bottom near 23/180, got ${detected.arrowRect.bottom}", detected.arrowRect.bottom in 0.11f..0.15f)
        assertTrue(detected.arrowRect.right < detected.textRect.left)
        assertTrue(detected.textRect.left in 0.06f..0.09f)
    }

    @Test
    fun `detectYahooTopBanner detects dark green highway banner and classifies straight arrow`() {
        val w = 320
        val h = 180
        val yahooGreen = 0xFF005703.toInt()
        val dividerGreen = 0xFF66B267.toInt()
        val pixels = IntArray(w * h) { mapBgColor }

        fillRect(pixels, w, h, 0, 0, w, 16, yahooGreen)
        fillRect(pixels, w, h, 0, 0, 22, 23, yahooGreen)
        fillRect(pixels, w, h, 21, 0, 22, 16, dividerGreen)
        // Straight arrow (↑)
        fillRect(pixels, w, h, 9, 6, 12, 19, pureWhite)
        fillRect(pixels, w, h, 6, 5, 15, 8, pureWhite)
        // White text ("2.5km・浜崎橋JCT")
        fillRect(pixels, w, h, 32, 4, 150, 12, pureWhite)

        val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)
        assertNotNull("Expected Yahoo highway green top banner", detected)
        detected!!
        assertEquals(YahooBannerTheme.HIGHWAY_GREEN, detected.theme)

        val ax0 = (detected.arrowRect.left * w).toInt()
        val ay0 = (detected.arrowRect.top * h).toInt()
        val ax1 = (detected.arrowRect.right * w).toInt()
        val ay1 = (detected.arrowRect.bottom * h).toInt()
        val aw = ax1 - ax0
        val ah = ay1 - ay0
        val arrowPx = IntArray(aw * ah)
        for (y in 0 until ah) {
            System.arraycopy(pixels, (ay0 + y) * w + ax0, arrowPx, y * aw, aw)
        }
        val arrowRes = NavVisualBannerDetector.analyzeArrow(arrowPx, aw, ah)
        assertNotNull(arrowRes)
        assertEquals(NavTurnType.STRAIGHT, arrowRes!!.turnSpec.type)
    }

    @Test
    fun `detectYahooTopBanner ignores centered blue dialog button`() {
        val w = 320
        val h = 180
        val yahooBlue = 0xFF01388B.toInt()
        val pixels = IntArray(w * h) { mapBgColor }
        // Centered blue button ("ドライブ記録を見る") at y=[90..106]
        fillRect(pixels, w, h, 127, 90, 193, 106, yahooBlue)
        fillRect(pixels, w, h, 138, 95, 182, 101, pureWhite)

        assertNull(NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h))
    }

    @Test
    fun `detectYahooTopBanner scales across ultrawide, standard, square, and portrait aspect ratios`() {
        val yahooGreen = 0xFF005703.toInt()
        val dividerGreen = 0xFF66B267.toInt()
        val cases = listOf(
            420 to 160,
            320 to 180,
            240 to 240,
            180 to 320,
        )
        for ((w, h) in cases) {
            val pixels = IntArray(w * h) { mapBgColor }
            val barH = (h * 0.09f).toInt().coerceAtLeast(10)
            val arrowW = (barH * 1.35f).toInt().coerceAtLeast(10)
            val arrowH = (barH * 1.45f).toInt().coerceAtLeast(barH + 4)

            fillRect(pixels, w, h, 0, 0, w, barH, yahooGreen)
            fillRect(pixels, w, h, 0, 0, arrowW, arrowH, yahooGreen)
            fillRect(pixels, w, h, arrowW - 1, 0, arrowW, barH, dividerGreen)
            // Straight arrow centered in arrow box
            val axCenter = (arrowW - 1) / 2
            fillRect(pixels, w, h, axCenter - 1, (arrowH * 0.25f).toInt(), axCenter + 2, (arrowH * 0.80f).toInt(), pureWhite)
            fillRect(pixels, w, h, axCenter - 4, (arrowH * 0.20f).toInt(), axCenter + 5, (arrowH * 0.35f).toInt(), pureWhite)
            // Text block inside main bar (~22% width, matching real glyph density)
            val textLeft = arrowW + 6
            val textRight = (textLeft + (w * 0.22f).toInt()).coerceAtMost(w - 6)
            fillRect(pixels, w, h, textLeft, (barH * 0.30f).toInt(), textRight, (barH * 0.70f).toInt(), pureWhite)

            val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)
            assertNotNull("Expected detection for ${w}x${h}", detected)
            detected!!
            assertEquals("Theme mismatch for ${w}x${h}", YahooBannerTheme.HIGHWAY_GREEN, detected.theme)
            val expectedArrowRight = arrowW.toFloat() / w.toFloat()
            assertTrue(
                "Expected arrowRect.right near $expectedArrowRight for ${w}x${h}, got ${detected.arrowRect.right}",
                kotlin.math.abs(detected.arrowRect.right - expectedArrowRight) <= 0.03f,
            )
            assertTrue("Expected textRect.left > arrowRect.right for ${w}x${h}", detected.textRect.left > detected.arrowRect.right)
        }
    }

    @Test
    fun `detectYahooTopBanner does not swallow distance digits when water touches arrow box`() {
        val w = 320
        val h = 180
        val yahooBlue = 0xFF01388B.toInt()
        val pixels = IntArray(w * h) { mapBgColor }
        // Top bar height 16px, arrow box height 23px (square ~25px wide)
        fillRect(pixels, w, h, 0, 0, w, 16, yahooBlue)
        fillRect(pixels, w, h, 0, 0, 25, 23, yahooBlue)
        // Dark-blue water touching BOTH below and right of arrow box (up to x=75)
        fillRect(pixels, w, h, 25, 16, 75, 23, yahooBlue)
        // White distance digits starting around x=33
        fillRect(pixels, w, h, 33, 4, 65, 12, pureWhite)

        val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)!!
        assertEquals(YahooBannerTheme.LOCAL_BLUE, detected.theme)
        // Must stay cleanly left of x=33 (33/320 = 0.103)
        assertTrue(
            "Expected arrowRect.right left of digits (0.103), got ${detected.arrowRect.right}",
            detected.arrowRect.right < 0.095f,
        )
    }

    @Test
    fun `detectYahooTopBanner stops arrowRect bottom before white road line underneath`() {
        val w = 320
        val h = 180
        val yahooBlue = 0xFF01388B.toInt()
        val pixels = IntArray(w * h) { mapBgColor }
        fillRect(pixels, w, h, 0, 0, w, 16, yahooBlue)
        fillRect(pixels, w, h, 0, 0, 24, 23, yahooBlue)
        // Bright white horizontal road immediately below arrow box
        fillRect(pixels, w, h, 0, 23, 60, 26, pureWhite)
        fillRect(pixels, w, h, 32, 4, 90, 12, pureWhite)

        val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)!!
        assertTrue(
            "Expected arrowRect.bottom <= 23/180 (0.128), got ${detected.arrowRect.bottom}",
            detected.arrowRect.bottom <= 23f / h,
        )
    }

    @Test
    fun `analyzeArrow strips detached bottom border line and keeps Yahoo large-barb 90-degree turn as TURN`() {
        val w = 48
        val h = 48
        val yahooBlue = 0xFF01388B.toInt()

        // Yahoo-style 90° left turn with large triangular arrowhead reaching y=24 (~50% height) + thin white bottom line
        val yahooLeft = IntArray(w * h) { yahooBlue }
        fillRect(yahooLeft, w, h, 30, 15, 36, 38, pureWhite)
        fillRect(yahooLeft, w, h, 14, 14, 36, 19, pureWhite)
        fillRect(yahooLeft, w, h, 14, 9, 20, 25, pureWhite)
        fillRect(yahooLeft, w, h, 10, 12, 16, 22, pureWhite)
        fillRect(yahooLeft, w, h, 6, 15, 11, 19, pureWhite)
        // Detached thin horizontal white line near bottom edge
        fillRect(yahooLeft, w, h, 6, 44, 42, 46, pureWhite)

        val res = NavVisualBannerDetector.analyzeArrow(yahooLeft, w, h)!!
        assertEquals(NavTurnType.TURN, res.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, res.turnSpec.side)

        // Mirrored right turn
        val yahooRight = IntArray(w * h) { yahooBlue }
        fillRect(yahooRight, w, h, 12, 15, 18, 38, pureWhite)
        fillRect(yahooRight, w, h, 12, 14, 34, 19, pureWhite)
        fillRect(yahooRight, w, h, 28, 9, 34, 25, pureWhite)
        fillRect(yahooRight, w, h, 32, 12, 38, 22, pureWhite)
        fillRect(yahooRight, w, h, 37, 15, 42, 19, pureWhite)
        fillRect(yahooRight, w, h, 6, 44, 42, 46, pureWhite)

        val resRight = NavVisualBannerDetector.analyzeArrow(yahooRight, w, h)!!
        assertEquals(NavTurnType.TURN, resRight.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, resRight.turnSpec.side)
    }

    @Test
    fun `cleanBannerOcrText strips latin middle dot U+00B7`() {
        val (d1, r1) = NavVisualBannerDetector.cleanBannerOcrText("720m· 晴海大橋南詰")
        assertEquals("720m", d1)
        assertEquals("晴海大橋南詰", r1)

        val (d2, r2) = NavVisualBannerDetector.cleanBannerOcrText("10m·かえつ学園西")
        assertEquals("10m", d2)
        assertEquals("かえつ学園西", r2)
    }

    @Test
    fun `analyzeArrow classifies Yahoo deep-barb 90-degree turns as TURN not SHARP_TURN`() {
        val yahooBlue = 0xFF01388B.toInt()
        val rightRows = listOf(
            "..........##....",
            ".........####...",
            "..........####..",
            "..........#####.",
            "..........######",
            ".......#########",
            "....############",
            "..##############",
            "..##############",
            ".###############",
            "#######....#####",
            "#####.....######",
            "#####.....######",
            "#####.....#####.",
            "#####....####...",
            "#####....###....",
            "#####...........",
            "#####...........",
            "#####...........",
            "#####...........",
            "#####...........",
            "#####...........",
            "####............",
        )
        val leftRows = listOf(
            ".......##..........",
            "......###..........",
            ".....####..........",
            "....#####..........",
            "...######..........",
            "..##########.......",
            "###############....",
            "################...",
            "#################..",
            "##################.",
            ".#######....######.",
            "..#######.....####.",
            "...######.....####.",
            "....#####.....#####",
            "......###.....#####",
            ".......##.....#####",
            "..............#####",
            "..............#####",
            "..............#####",
            "..............#####",
            "..............#####",
            "..............#####",
            "...............###.",
        )

        fun rasterize(rows: List<String>, pad: Int = 4): Triple<IntArray, Int, Int> {
            val w = rows[0].length + pad * 2
            val h = rows.size + pad * 2
            val px = IntArray(w * h) { yahooBlue }
            for (y in rows.indices) {
                for (x in rows[y].indices) {
                    if (rows[y][x] == '#') px[(y + pad) * w + (x + pad)] = pureWhite
                }
            }
            return Triple(px, w, h)
        }

        val (rPx, rW, rH) = rasterize(rightRows)
        val rRes = NavVisualBannerDetector.analyzeArrow(rPx, rW, rH)!!
        assertEquals(NavTurnType.TURN, rRes.turnSpec.type)
        assertEquals(NavTurnSide.RIGHT, rRes.turnSpec.side)

        val (lPx, lW, lH) = rasterize(leftRows)
        val lRes = NavVisualBannerDetector.analyzeArrow(lPx, lW, lH)!!
        assertEquals(NavTurnType.TURN, lRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, lRes.turnSpec.side)
    }

    @Test
    fun `cleanBannerOcrText cleans prefix and suffix separately around distance token`() {
        assertEquals(
            "1.2km" to "出口 台場IC",
            NavVisualBannerDetector.cleanBannerOcrText("出口 1.2km。台場IC"),
        )
        assertEquals(
            "10m" to "左折",
            NavVisualBannerDetector.cleanBannerOcrText("10m,左折"),
        )
        assertEquals(
            "190m" to "海浜公園入口",
            NavVisualBannerDetector.cleanBannerOcrText("190m.海浜公園入口"),
        )
    }

    @Test
    fun `analyzeArrow classifies Yahoo U-turn and strips detached right-edge artifact on left turn`() {
        val yahooBlue = 0xFF01388B.toInt()
        val uTurnRows = listOf(
            ".......###............",
            "....#########.........",
            "...###########........",
            "..#############.......",
            ".###############......",
            ".#####.....#####......",
            "#####......######.....",
            "#####.......#####.....",
            "#####.......#####.....",
            "#####.####..#####.####",
            "#####.################",
            "#####..##############.",
            "#####...#############.",
            "#####....###########..",
            "#####.....#########...",
            "#####......#######....",
            "#####......######.....",
            "#####.......#####.....",
            "#####........###......",
            "#####.................",
            "#####.................",
            "#####.................",
            ".###..................",
        )
        val leftWithSideNoiseRows = listOf(
            "......#............#...",
            "....###............#...",
            "...####............#...",
            "..#####............#...",
            ".#########.........#...",
            "############.......#...",
            "#############......#...",
            "##############.....#...",
            ".######...#####....#...",
            "..#####....####....#...",
            "...####....####....#...",
            "....###....####....#...",
            "......#....####....#...",
            "...........####....#...",
            "...........####....####",
            "...........####....####",
            "...........####....####",
            "...........####....####",
            "...................####",
            "...................####",
        )

        fun rasterize(rows: List<String>, pad: Int = 0): Triple<IntArray, Int, Int> {
            val w = rows[0].length + pad * 2
            val h = rows.size + pad * 2
            val px = IntArray(w * h) { yahooBlue }
            for (y in rows.indices) {
                for (x in rows[y].indices) {
                    if (rows[y][x] == '#') px[(y + pad) * w + (x + pad)] = pureWhite
                }
            }
            return Triple(px, w, h)
        }

        val (uPx, uW, uH) = rasterize(uTurnRows, pad = 2)
        val uRes = NavVisualBannerDetector.analyzeArrow(uPx, uW, uH)!!
        assertEquals(NavTurnType.U_TURN, uRes.turnSpec.type)

        val (lPx, lW, lH) = rasterize(leftWithSideNoiseRows, pad = 0)
        val lRes = NavVisualBannerDetector.analyzeArrow(lPx, lW, lH)!!
        assertEquals(NavTurnType.TURN, lRes.turnSpec.type)
        assertEquals(NavTurnSide.LEFT, lRes.turnSpec.side)
    }

    @Test
    fun `detectYahooTopBanner stops arrow box before white map road and skips green banner exit badge`() {
        val w = 320
        val h = 180
        val yahooBlue = 0xFF01388B.toInt()
        val yahooGreen = 0xFF005703.toInt()
        val exitBadgeBlue = 0xFF1670DE.toInt()

        // 1. Protruding arrow box adjacent to bright white map road on the right
        val bluePixels = IntArray(w * h) { mapBgColor }
        fillRect(bluePixels, w, h, 0, 0, w, 16, yahooBlue)
        fillRect(bluePixels, w, h, 0, 0, 22, 24, yahooBlue)
        // Bright white road immediately to the right of the protruding box
        fillRect(bluePixels, w, h, 22, 16, 40, 24, pureWhite)
        fillRect(bluePixels, w, h, 36, 4, 110, 12, pureWhite)

        val detectedBlue = NavVisualBannerDetector.detectYahooTopBanner(bluePixels, w, h)!!
        assertTrue(
            "Expected arrowRect.right <= 22/320 (0.06875), got ${detectedBlue.arrowRect.right}",
            detectedBlue.arrowRect.right <= 22f / w,
        )

        // 2. Highway green banner with blue [出口] badge before "2.1km・大井IC"
        val greenPixels = IntArray(w * h) { mapBgColor }
        fillRect(greenPixels, w, h, 0, 0, w, 18, yahooGreen)
        fillRect(greenPixels, w, h, 0, 0, 24, 26, yahooGreen)
        // Blue [出口] pill badge at x=28..42
        fillRect(greenPixels, w, h, 28, 3, 42, 15, exitBadgeBlue)
        fillRect(greenPixels, w, h, 31, 6, 39, 12, pureWhite)
        // Distance & road text to the right of badge
        fillRect(greenPixels, w, h, 48, 4, 120, 14, pureWhite)

        val detectedGreen = NavVisualBannerDetector.detectYahooTopBanner(greenPixels, w, h)!!
        assertEquals(YahooBannerTheme.HIGHWAY_GREEN, detectedGreen.theme)
        assertTrue(
            "Expected textRect.left >= 42/320 (0.13125), got ${detectedGreen.textRect.left}",
            detectedGreen.textRect.left >= 42f / w,
        )
    }

    @Test
    fun `cleanBannerOcrText drops prefix before distance when requested for Yahoo banners`() {
        assertEquals(
            "2.1km" to "大井IC",
            NavVisualBannerDetector.cleanBannerOcrText("間2.1km大井IC", dropPrefixBeforeDistance = true),
        )
        assertEquals(
            "70m" to "有明JCT",
            NavVisualBannerDetector.cleanBannerOcrText("| 70m·有明JCT", dropPrefixBeforeDistance = true),
        )
    }

    @Test
    fun `prepareBannerTextForOcr tightly crops text and inverts dark banner to black on white`() {
        val w = 320
        val h = 24
        val yahooBlue = 0xFF01388B.toInt()
        val pixels = IntArray(w * h) { yahooBlue }
        // White text strokes only in x=10..80, leaving x=81..319 empty dark blue
        fillRect(pixels, w, h, 10, 6, 30, 18, pureWhite)
        fillRect(pixels, w, h, 50, 6, 80, 18, pureWhite)

        val prepared = NavVisualBannerDetector.prepareBannerTextForOcr(pixels, w, h)
        assertNotNull(prepared)
        prepared!!
        assertTrue("Expected trailing empty blue bar stripped (< 130), got ${prepared.width}", prepared.width < 130)
        // Outer quiet-zone corner is pure white
        assertEquals(0xFFFFFFFF.toInt(), prepared.pixels[0])
        // Gap between the two text blocks (around center of prepared image) is converted to pure white
        val midY = prepared.height / 2
        val gapX = prepared.width / 2
        assertEquals(0xFFFFFFFF.toInt(), prepared.pixels[midY * prepared.width + gapX])
        // At least one text stroke pixel is pure black
        assertTrue(prepared.pixels.any { it == 0xFF000000.toInt() })

        // Empty dark-green banner returns null
        val yahooGreen = 0xFF005703.toInt()
        val emptyGreen = IntArray(w * h) { yahooGreen }
        assertNull(NavVisualBannerDetector.prepareBannerTextForOcr(emptyGreen, w, h))
    }

    @Test
    fun `detectBlueBanner accepts MoviLink daytime blue and rejects lavender, pale water, and cyan`() {
        val w = 320
        val h = 180
        val dayMapBg = 0xFFEFECE6.toInt()
        val moviLinkDayBlue = 0xFF6699FF.toInt()
        val paleWater = 0xFFAADAFF.toInt()

        val pixels = IntArray(w * h) { dayMapBg }
        // Lavender road label, pale map water, and cyan route must all be ignored
        fillRect(pixels, w, h, 140, 140, 220, 154, lavenderLabel)
        fillRect(pixels, w, h, 220, 20, 300, 40, paleWater)
        fillRect(pixels, w, h, 180, 0, 184, 180, cyanRoute)
        assertNull(NavVisualBannerDetector.detectBlueBanner(pixels, w, h))

        // Add daytime MoviLink turn card (#6699FF) with white arrow and text
        val bLeft = 0
        val bTop = (h * 0.63f).toInt()
        val bRight = (w * 0.24f).toInt()
        val bBottom = (h * 0.72f).toInt()
        fillRect(pixels, w, h, bLeft, bTop, bRight, bBottom, moviLinkDayBlue)
        val bh = bBottom - bTop
        val bw = bRight - bLeft
        fillRect(
            pixels, w, h,
            bLeft + (bh * 0.25f).toInt(),
            bTop + (bh * 0.20f).toInt(),
            bLeft + (bh * 0.55f).toInt(),
            bBottom - (bh * 0.20f).toInt(),
            pureWhite,
        )
        fillRect(
            pixels, w, h,
            bLeft + (bh * 1.1f).toInt(),
            bTop + (bh * 0.30f).toInt(),
            bRight - (bw * 0.12f).toInt(),
            bTop + (bh * 0.65f).toInt(),
            pureWhite,
        )

        val detected = NavVisualBannerDetector.detectBlueBanner(pixels, w, h)
        assertNotNull("Expected MoviLink daytime #6699FF banner to be detected", detected)

        val cropW = bRight - bLeft
        val cropH = bBottom - bTop
        val crop = cropPixels(pixels, w, PixelBounds(bLeft, bTop, bRight, bBottom))
        val trimmed = NavVisualBannerDetector.trimBannerBounds(crop, cropW, cropH)
        assertNotNull(trimmed)
        val splitX = NavVisualBannerDetector.findArrowTextSplitX(crop, cropW, cropH)
        assertTrue("Expected split between arrow and text, got $splitX", splitX in 10..20)
        val arrowPx = extractArrowSlice(crop, cropW, cropH, splitX)
        assertNotNull(NavVisualBannerDetector.analyzeArrow(arrowPx, splitX, cropH))

        // OCR preparation converts daytime #6699FF background to pure white and text to pure black
        val textW = cropW - splitX
        val textPx = IntArray(textW * cropH)
        for (y in 0 until cropH) {
            System.arraycopy(crop, y * cropW + splitX, textPx, y * textW, textW)
        }
        val prepared = NavVisualBannerDetector.prepareBannerTextForOcr(textPx, textW, cropH)
        assertNotNull(prepared)
        prepared!!
        assertEquals(0xFFFFFFFF.toInt(), prepared.pixels[0])
        assertTrue(prepared.pixels.any { it == 0xFF000000.toInt() })
        // Empty #6699FF strip must return null
        val emptyDay = IntArray(120 * 24) { moviLinkDayBlue }
        assertNull(NavVisualBannerDetector.prepareBannerTextForOcr(emptyDay, 120, 24))
    }

    @Test
    fun `detectYahooTopBanner detects daytime local blue and highway green themes`() {
        val w = 320
        val h = 180
        val dayMapBg = 0xFFEFECE6.toInt()

        val localDayColors = listOf(0xFF0059E0.toInt(), 0xFF1C46C5.toInt(), 0xFF0165FF.toInt())
        for (bg in localDayColors) {
            val pixels = IntArray(w * h) { dayMapBg }
            fillRect(pixels, w, h, 0, 0, w, 16, bg)
            fillRect(pixels, w, h, 0, 0, 22, 23, bg)
            fillRect(pixels, w, h, 9, 6, 12, 19, pureWhite)
            fillRect(pixels, w, h, 6, 5, 15, 8, pureWhite)
            fillRect(pixels, w, h, 32, 4, 120, 12, pureWhite)

            val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)
            assertNotNull("Expected daytime Yahoo local blue detection for #${Integer.toHexString(bg)}", detected)
            assertEquals(YahooBannerTheme.LOCAL_BLUE, detected!!.theme)

            val textCrop = cropPixels(pixels, w, PixelBounds(30, 0, w, 16))
            val prepared = NavVisualBannerDetector.prepareBannerTextForOcr(textCrop, w - 30, 16)
            assertNotNull(prepared)
            assertEquals(0xFFFFFFFF.toInt(), prepared!!.pixels[0])
            assertTrue(prepared.pixels.any { it == 0xFF000000.toInt() })
        }

        val highwayDayColors = listOf(0xFF008212.toInt(), 0xFF028849.toInt(), 0xFF03A056.toInt())
        for (bg in highwayDayColors) {
            val pixels = IntArray(w * h) { dayMapBg }
            fillRect(pixels, w, h, 0, 0, w, 16, bg)
            fillRect(pixels, w, h, 0, 0, 22, 23, bg)
            fillRect(pixels, w, h, 9, 6, 12, 19, pureWhite)
            fillRect(pixels, w, h, 6, 5, 15, 8, pureWhite)
            fillRect(pixels, w, h, 32, 4, 150, 12, pureWhite)

            val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)
            assertNotNull("Expected daytime Yahoo highway green detection for #${Integer.toHexString(bg)}", detected)
            assertEquals(YahooBannerTheme.HIGHWAY_GREEN, detected!!.theme)

            val textCrop = cropPixels(pixels, w, PixelBounds(30, 0, w, 16))
            val prepared = NavVisualBannerDetector.prepareBannerTextForOcr(textCrop, w - 30, 16)
            assertNotNull(prepared)
            assertEquals(0xFFFFFFFF.toInt(), prepared!!.pixels[0])
            assertTrue(prepared.pixels.any { it == 0xFF000000.toInt() })
        }
    }

    @Test
    fun `detectBlueBanner detects full-width and near-full-width banner in 30 percent portrait sub-pane`() {
        val cases = listOf(
            // (scanW, scanH, relW, topRatio, heightRatio)
            listOf(192, 320, 0.92f, 0.72f, 0.068f),
            listOf(192, 320, 1.00f, 0.72f, 0.068f),
            listOf(192, 320, 1.00f, 0.84f, 0.070f),
            listOf(320, 531, 0.92f, 0.72f, 0.068f),
            listOf(320, 531, 1.00f, 0.84f, 0.070f),
        )
        for (c in cases) {
            val w = c[0] as Int
            val h = c[1] as Int
            val relW = c[2] as Float
            val topRatio = c[3] as Float
            val heightRatio = c[4] as Float
            val pixels = IntArray(w * h) { mapBgColor }
            val bRight = (w * relW).toInt().coerceAtMost(w)
            val bTop = (h * topRatio).toInt()
            val bBottom = (bTop + (h * heightRatio).toInt()).coerceAtMost(h)
            drawSyntheticBanner(pixels, w, h, 0, bTop, bRight, bBottom)

            val detected = NavVisualBannerDetector.detectBlueBanner(pixels, w, h)
            assertNotNull("Expected banner for ${w}x${h} relW=$relW top=$topRatio", detected)
            detected!!
            assertTrue("Expected right >= 0.90f, got ${detected.bounds.right}", detected.bounds.right >= 0.90f)
        }

        // Sparse roadless full-width banner (~0.6% white ratio) with slender straight arrow
        val w = 320
        val h = 531
        val sparsePixels = IntArray(w * h) { mapBgColor }
        val bTop = 446
        val bBottom = 482
        val bh = bBottom - bTop
        fillRect(sparsePixels, w, h, 0, bTop, w, bBottom, guidanceBlue)
        // Slender straight arrow (4px shaft + 8px arrowhead -> 8px >= minArrowCols)
        fillRect(sparsePixels, w, h, 16, bTop + 10, 20, bBottom - 6, pureWhite)
        fillRect(sparsePixels, w, h, 12, bTop + 6, 20, bTop + 11, pureWhite)
        // Short distance block after narrow gap (20..24 -> 4px >= minGapPx)
        fillRect(sparsePixels, w, h, 24, bTop + 14, 34, bTop + 20, pureWhite)

        val sparseDetected = NavVisualBannerDetector.detectBlueBanner(sparsePixels, w, h)
        assertNotNull("Expected sparse full-width roadless banner detection", sparseDetected)
        val bannerSlice = cropPixels(sparsePixels, w, PixelBounds(0, bTop, w, bBottom))
        val splitX = NavVisualBannerDetector.findArrowTextSplitX(bannerSlice, w, bh)
        assertTrue("Expected splitX inside gap [20..24], got $splitX", splitX in 20..24)
    }

    @Test
    fun `detectBlueBanners returns multiple candidates when blue button and wide guidance banner coexist`() {
        val w = 192
        val h = 320
        val pixels = IntArray(w * h) { mapBgColor }
        // Small floating blue button with high white ratio (could score well alone)
        drawSyntheticBanner(pixels, w, h, 120, 40, 184, 72)
        // Full-width guidance banner near bottom
        drawSyntheticBanner(pixels, w, h, 0, 260, w, 286)

        val candidates = NavVisualBannerDetector.detectBlueBanners(pixels, w, h, maxCandidates = 3)
        assertTrue("Expected at least 2 candidates, got ${candidates.size}", candidates.size >= 2)
        assertTrue(
            "Expected wide guidance banner among candidates",
            candidates.any { (it.bounds.right - it.bounds.left) >= 0.90f && it.bounds.top >= 0.75f },
        )
    }

    @Test
    fun `detectYahooTopBanner detects banner below 3dp active pane indicator in portrait sub-pane`() {
        val w = 180
        val h = 320
        val activeIndicatorCyan = 0xFF4FC3F7.toInt()
        val yahooBlue = 0xFF01388B.toInt()
        val yahooGreen = 0xFF005703.toInt()
        for ((bg, expectedTheme) in listOf(
            yahooBlue to YahooBannerTheme.LOCAL_BLUE,
            yahooGreen to YahooBannerTheme.HIGHWAY_GREEN,
        )) {
            val pixels = IntArray(w * h) { mapBgColor }
            // 3px top active-pane indicator
            fillRect(pixels, w, h, 0, 0, w, 3, activeIndicatorCyan)
            // Yahoo top bar underneath indicator
            fillRect(pixels, w, h, 0, 3, w, 27, bg)
            fillRect(pixels, w, h, 0, 3, 30, 39, bg)
            // Straight arrow and text (~30% of span width to match realistic glyph density)
            fillRect(pixels, w, h, 12, 12, 17, 32, pureWhite)
            fillRect(pixels, w, h, 8, 9, 21, 14, pureWhite)
            fillRect(pixels, w, h, 42, 10, 88, 20, pureWhite)

            val detected = NavVisualBannerDetector.detectYahooTopBanner(pixels, w, h)
            assertNotNull("Expected Yahoo banner below indicator for $expectedTheme", detected)
            detected!!
            assertEquals(expectedTheme, detected.theme)
            assertTrue("Expected arrowRect.right > arrowRect.left", detected.arrowRect.right > detected.arrowRect.left)
            assertTrue("Expected textRect.left > arrowRect.right", detected.textRect.left > detected.arrowRect.right)
        }
    }
}
