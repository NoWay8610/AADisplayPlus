package io.github.nitsuya.aa.display.nav

data class NormalizedRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

data class DetectedBanner(
    val bounds: NormalizedRect,
    val blueRatio: Float,
    val whiteRatio: Float,
    val score: Float,
)

data class PixelBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
)

data class BannerRegions(
    val arrowRect: NormalizedRect,
    val textRect: NormalizedRect,
)

data class ArrowAnalysis(
    val turnSpec: NavTurnSpec,
    val dHashHex: String,
    val foregroundRatio: Float,
)

object NavVisualBannerDetector {

    private val SONOSAKI_LINE_REGEX = Regex("""(?:その先|そのさき).*$""")
    private val TRUNCATED_PAREN_REGEX = Regex("""\s*[（(][^)）]*?(?:…|\.{1,3})\s*$""")
    private val TRAILING_OPEN_PAREN_REGEX = Regex("""\s*[（(]\s*$""")
    private val STRAY_SINGLE_DOT_REGEX = Regex("""(?<!\.)\.$""")
    private val NOISE_ONLY_ROAD_REGEX = Regex("""^[\d.,\s\-+|｜/]+$""")
    private val EDGE_PUNCT_REGEX = Regex("""^[、,，.。・:：\-\s]+|[、,，。\s]+$""")
    private val DISTANCE_TOKEN_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*(km|キロメートル|キロ|mi|miles|mile|yd|yards|yard|ft|feet|foot|m|メートル)(?![a-zA-Z])""",
        RegexOption.IGNORE_CASE,
    )

    fun isGuidanceBlue(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return r <= 75 && g in 50..155 && b >= 150 && (b - r) >= 95 && (b - g) >= 50
    }

    fun isBannerWhite(argb: Int): Boolean {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        return r >= 175 && g >= 175 && b >= 175 && (maxC - minC) <= 55
    }

    fun detectBlueBanner(pixels: IntArray, width: Int, height: Int): DetectedBanner? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val total = width * height
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        var best: DetectedBanner? = null

        for (startIdx in 0 until total) {
            if (visited[startIdx] || !isGuidanceBlue(pixels[startIdx])) continue

            var head = 0
            var tail = 0
            queue[tail++] = startIdx
            visited[startIdx] = true

            var minX = width
            var minY = height
            var maxX = -1
            var maxY = -1
            var compCount = 0

            while (head < tail) {
                val idx = queue[head++]
                compCount++
                val x = idx % width
                val y = idx / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y

                if (x + 1 < width) {
                    val right = idx + 1
                    if (!visited[right] && isGuidanceBlue(pixels[right])) {
                        visited[right] = true
                        queue[tail++] = right
                    }
                }
                if (x - 1 >= 0) {
                    val left = idx - 1
                    if (!visited[left] && isGuidanceBlue(pixels[left])) {
                        visited[left] = true
                        queue[tail++] = left
                    }
                }
                if (y + 1 < height) {
                    val down = idx + width
                    if (!visited[down] && isGuidanceBlue(pixels[down])) {
                        visited[down] = true
                        queue[tail++] = down
                    }
                }
                if (y - 1 >= 0) {
                    val up = idx - width
                    if (!visited[up] && isGuidanceBlue(pixels[up])) {
                        visited[up] = true
                        queue[tail++] = up
                    }
                }
            }

            if (compCount < 16) continue

            val bw = maxX - minX + 1
            val bh = maxY - minY + 1
            val relW = bw.toFloat() / width.toFloat()
            val relH = bh.toFloat() / height.toFloat()
            val aspect = bw.toFloat() / bh.toFloat()
            val centerY = ((minY + maxY + 1) * 0.5f) / height.toFloat()

            if (relW !in 0.12f..0.85f) continue
            if (relH !in 0.045f..0.22f) continue
            if (aspect !in 1.4f..10.0f) continue
            if (centerY > 0.85f) continue

            var blueInBox = 0
            var whiteInBox = 0
            for (y in minY..maxY) {
                val rowOffset = y * width
                for (x in minX..maxX) {
                    val px = pixels[rowOffset + x]
                    if (isGuidanceBlue(px)) {
                        blueInBox++
                    } else if (isBannerWhite(px)) {
                        whiteInBox++
                    }
                }
            }

            val boxArea = (bw * bh).toFloat()
            val blueRatio = blueInBox / boxArea
            val whiteRatio = whiteInBox / boxArea
            val fillRatio = blueRatio + whiteRatio

            if (blueRatio < 0.50f) continue
            if (whiteRatio !in 0.008f..0.45f) continue
            if (fillRatio < 0.78f) continue

            val score = fillRatio * 2f + minOf(whiteRatio, 0.25f) * 3f + (1f - centerY) * 0.2f
            if (best == null || score > best.score) {
                best = DetectedBanner(
                    bounds = NormalizedRect(
                        left = minX.toFloat() / width.toFloat(),
                        top = minY.toFloat() / height.toFloat(),
                        right = (maxX + 1).toFloat() / width.toFloat(),
                        bottom = (maxY + 1).toFloat() / height.toFloat(),
                    ),
                    blueRatio = blueRatio,
                    whiteRatio = whiteRatio,
                    score = score,
                )
            }
        }

        return best
    }

    fun trimBannerBounds(pixels: IntArray, width: Int, height: Int): PixelBounds? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null

        val rowMinBlue = width * 0.35f
        var top = -1
        var bottom = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            var blueCount = 0
            for (x in 0 until width) {
                if (isGuidanceBlue(pixels[rowOffset + x])) {
                    blueCount++
                }
            }
            if (blueCount >= rowMinBlue) {
                if (top < 0) top = y
                bottom = y
            }
        }
        if (top < 0 || bottom < top) return null
        val trimmedH = bottom - top + 1
        if (trimmedH < 6) return null

        val colMinBlue = trimmedH * 0.35f
        var left = -1
        var right = -1
        for (x in 0 until width) {
            var blueCount = 0
            for (y in top..bottom) {
                if (isGuidanceBlue(pixels[y * width + x])) {
                    blueCount++
                }
            }
            if (blueCount >= colMinBlue) {
                if (left < 0) left = x
                right = x
            }
        }
        if (left < 0 || right < left) return null
        val trimmedW = right - left + 1
        if (trimmedW < 8) return null

        return PixelBounds(left = left, top = top, right = right + 1, bottom = bottom + 1)
    }

    fun findArrowTextSplitX(bannerPixels: IntArray, bw: Int, bh: Int): Int {
        if (bw <= 8 || bh <= 4 || bannerPixels.size < bw * bh) {
            return (bw * 0.22f).toInt().coerceIn(1, (bw - 1).coerceAtLeast(1))
        }
        val fallbackX = minOf((bw * 0.22f).toInt(), (bh * 0.85f).toInt())
            .coerceIn(4, (bw - 4).coerceAtLeast(4))

        val yStart = (bh * 0.08f).toInt().coerceIn(0, bh - 1)
        val yEnd = (bh * 0.92f).toInt().coerceIn(yStart + 1, bh)
        val colWhite = IntArray(bw)
        for (y in yStart until yEnd) {
            val rowOffset = y * bw
            for (x in 0 until bw) {
                if (isBannerWhite(bannerPixels[rowOffset + x])) {
                    colWhite[x]++
                }
            }
        }

        val maxArrowStart = (bw * 0.25f).toInt().coerceAtMost(bw - 1)
        var firstWhiteX = -1
        for (x in 0..maxArrowStart) {
            if (colWhite[x] > 0) {
                firstWhiteX = x
                break
            }
        }
        if (firstWhiteX < 0) return fallbackX

        val minArrowCols = maxOf(3, (bw * 0.03f).toInt())
        val minGapPx = maxOf(2, (bw * 0.015f).toInt())
        val maxGapStartX = (bw * 0.32f).toInt().coerceAtMost(bw - 4)
        val scanLimitX = (bw * 0.36f).toInt().coerceAtMost(bw - 2)

        var arrowCols = 0
        var gapStart = -1
        var bestGapStart = -1
        var bestGapLen = 0

        for (x in firstWhiteX..scanLimitX) {
            if (colWhite[x] > 0) {
                if (gapStart >= 0) {
                    val gapLen = x - gapStart
                    if (gapStart <= maxGapStartX && gapLen >= minGapPx) {
                        // Prefer the first clean blue gap separating arrow and text
                        return (gapStart + gapLen / 2).coerceIn(4, bw - 4)
                    }
                    if (gapStart <= maxGapStartX && gapLen > bestGapLen) {
                        bestGapStart = gapStart
                        bestGapLen = gapLen
                    }
                    gapStart = -1
                }
                arrowCols++
            } else if (arrowCols >= minArrowCols) {
                if (gapStart < 0) gapStart = x
            }
        }

        if (gapStart >= 0 && gapStart <= maxGapStartX) {
            val gapLen = scanLimitX - gapStart + 1
            if (gapLen >= minGapPx) {
                return (gapStart + gapLen / 2).coerceIn(4, bw - 4)
            }
            if (gapLen > bestGapLen) {
                bestGapStart = gapStart
                bestGapLen = gapLen
            }
        }

        if (bestGapStart >= 0 && bestGapLen >= 1) {
            return (bestGapStart + bestGapLen / 2).coerceIn(4, bw - 4)
        }
        return fallbackX
    }

    fun splitBannerRegions(banner: DetectedBanner, imageWidth: Int, imageHeight: Int): BannerRegions {
        val bounds = banner.bounds
        val bw = (bounds.right - bounds.left) * imageWidth.toFloat()
        val bh = (bounds.bottom - bounds.top) * imageHeight.toFloat()
        val arrowW = minOf(bw * 0.22f, bh * 0.85f).coerceAtLeast(1f)
        val arrowRight = (bounds.left + arrowW / imageWidth.toFloat()).coerceAtMost(bounds.right)

        val vPad = ((bounds.bottom - bounds.top) * 0.04f).coerceAtLeast(0f)
        val textTop = (bounds.top + vPad).coerceAtMost(bounds.bottom)
        val textBottom = (bounds.bottom - vPad).coerceAtLeast(textTop)

        return BannerRegions(
            arrowRect = NormalizedRect(
                left = bounds.left,
                top = bounds.top,
                right = arrowRight,
                bottom = bounds.bottom,
            ),
            textRect = NormalizedRect(
                left = arrowRight,
                top = textTop,
                right = bounds.right,
                bottom = textBottom,
            ),
        )
    }

    fun analyzeArrow(pixels: IntArray, width: Int, height: Int): ArrowAnalysis? {
        if (width <= 0 || height <= 0 || pixels.size < width * height) return null
        val mask = BooleanArray(width * height)
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        var whiteCount = 0

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                if (isBannerWhite(pixels[rowOffset + x])) {
                    mask[rowOffset + x] = true
                    whiteCount++
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }

        if (whiteCount < 8) return null
        val tw = maxX - minX + 1
        val th = maxY - minY + 1
        if (tw < 3 || th < 3) return null

        val foregroundRatio = whiteCount.toFloat() / (tw * th).toFloat()
        val dHashHex = computeBinaryDHashHex(mask, width, minX, minY, tw, th)
        val turnSpec = classifyArrowDirection(mask, width, minX, minY, tw, th)

        return ArrowAnalysis(
            turnSpec = turnSpec,
            dHashHex = dHashHex,
            foregroundRatio = foregroundRatio,
        )
    }

    private fun classifyArrowDirection(
        mask: BooleanArray,
        stride: Int,
        minX: Int,
        minY: Int,
        tw: Int,
        th: Int,
    ): NavTurnSpec {
        val runsPerRow = IntArray(th)
        val maxGapPerRow = IntArray(th)
        val maxRunPerRow = IntArray(th)

        for (ry in 0 until th) {
            val rowOffset = (minY + ry) * stride
            var runs = 0
            var inRun = false
            var curRunLen = 0
            var maxRunLen = 0
            var lastRunEnd = -1
            var maxGap = 0
            for (rx in 0 until tw) {
                val isWhite = mask[rowOffset + minX + rx]
                if (isWhite) {
                    if (!inRun) {
                        if (lastRunEnd >= 0) {
                            val gap = rx - lastRunEnd
                            if (gap > maxGap) maxGap = gap
                        }
                        runs++
                        inRun = true
                        curRunLen = 1
                    } else {
                        curRunLen++
                    }
                    if (curRunLen > maxRunLen) maxRunLen = curRunLen
                } else if (inRun) {
                    lastRunEnd = rx
                    inRun = false
                    curRunLen = 0
                }
            }
            runsPerRow[ry] = runs
            maxGapPerRow[ry] = maxGap
            maxRunPerRow[ry] = maxRunLen
        }

        // Check U-turn vs Sharp-turn (diagonal backward: ↙ / ↘)
        val bottom40Start = ((th * 0.60f).toInt()).coerceIn(0, th - 1)
        val bottom40MinGap = maxOf(1, (tw * 0.15f).toInt())
        var bottom40Checked = 0
        var bottom40Split = 0
        for (ry in bottom40Start until th) {
            bottom40Checked++
            if (runsPerRow[ry] >= 2 && maxGapPerRow[ry] >= bottom40MinGap) {
                bottom40Split++
            }
        }
        val bottom40SplitRatio = if (bottom40Checked > 0) bottom40Split.toFloat() / bottom40Checked.toFloat() else 0f

        val midLowerStart = ((th * 0.42f).toInt()).coerceIn(0, th - 1)
        val midLowerEnd = ((th * 0.85f).toInt()).coerceIn(midLowerStart + 1, th)
        val midLowerMinGap = maxOf(1, (tw * 0.12f).toInt())
        var midLowerChecked = 0
        var midLowerSplit = 0
        for (ry in midLowerStart until midLowerEnd) {
            midLowerChecked++
            if (runsPerRow[ry] >= 2 && maxGapPerRow[ry] >= midLowerMinGap) {
                midLowerSplit++
            }
        }
        val midLowerSplitRatio = if (midLowerChecked > 0) midLowerSplit.toFloat() / midLowerChecked.toFloat() else 0f

        val bot15Start = ((th * 0.85f).toInt()).coerceIn(0, th - 1)
        val leftCut = tw * 0.45f
        val rightCut = tw * 0.55f
        var bot15Left = 0
        var bot15Right = 0
        for (ry in bot15Start until th) {
            val rowOffset = (minY + ry) * stride
            for (rx in 0 until tw) {
                if (mask[rowOffset + minX + rx]) {
                    if (rx < leftCut) bot15Left++
                    else if (rx > rightCut) bot15Right++
                }
            }
        }

        if (bottom40SplitRatio >= 0.50f && bot15Left > 0 && bot15Right > 0) {
            val minLeg = minOf(bot15Left, bot15Right).toFloat()
            val maxLeg = maxOf(bot15Left, bot15Right).toFloat()
            if (minLeg / maxLeg >= 0.35f) {
                return NavTurnSpec(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED)
            }
        }

        if (midLowerSplitRatio >= 0.30f || bottom40SplitRatio >= 0.50f) {
            if (bot15Right > 0 && bot15Left <= bot15Right * 0.35f) {
                return NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.LEFT)
            }
            if (bot15Left > 0 && bot15Right <= bot15Left * 0.35f) {
                return NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.RIGHT)
            }
            if (bottom40SplitRatio >= 0.50f) {
                return NavTurnSpec(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED)
            }
        }

        // Compute top 45% run & mass metrics first, and check Y-fork in top 30% (only when no wide 90° bar exists)
        val top45End = maxOf(1, (th * 0.45f).toInt()).coerceAtMost(th)
        val top30End = maxOf(2, (th * 0.30f).toInt()).coerceAtMost(th)
        val topMinGap = maxOf(2, (tw * 0.14f).toInt())
        var top30SplitCount = 0
        var maxTopContiguousRun = 0
        var topLeftMass = 0
        var topRightMass = 0
        val midX = tw * 0.5f
        for (ry in 0 until top45End) {
            if (ry < top30End && runsPerRow[ry] >= 2 && maxGapPerRow[ry] >= topMinGap) {
                top30SplitCount++
            }
            if (maxRunPerRow[ry] > maxTopContiguousRun) {
                maxTopContiguousRun = maxRunPerRow[ry]
            }
            val rowOffset = (minY + ry) * stride
            for (rx in 0 until tw) {
                if (mask[rowOffset + minX + rx]) {
                    if (rx < midX) topLeftMass++ else topRightMass++
                }
            }
        }
        val maxTopRunRatio = maxTopContiguousRun.toFloat() / tw.coerceAtLeast(1).toFloat()
        val top30SplitRatio = top30SplitCount.toFloat() / top30End.toFloat()
        if (maxTopRunRatio < 0.62f && top30SplitRatio >= 0.35f) {
            return when {
                topRightMass > topLeftMass * 1.15f -> NavTurnSpec(NavTurnType.FORK, NavTurnSide.RIGHT)
                topLeftMass > topRightMass * 1.15f -> NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT)
                else -> NavTurnSpec(NavTurnType.FORK, NavTurnSide.UNSPECIFIED)
            }
        }

        val topLimitRelY = maxOf(1, (th * 0.35f).toInt())
        val botStartRelY = ((th * 0.65f).toInt()).coerceIn(0, th - 1)

        val scale = maxOf(tw, th).coerceAtLeast(1).toFloat()
        var topSumX = 0.0
        var topCount = 0
        for (ry in 0 until topLimitRelY) {
            val rowOffset = (minY + ry) * stride
            for (rx in 0 until tw) {
                if (mask[rowOffset + minX + rx]) {
                    topSumX += rx.toDouble()
                    topCount++
                }
            }
        }

        var botSumX = 0.0
        var botCount = 0
        for (ry in botStartRelY until th) {
            val rowOffset = (minY + ry) * stride
            for (rx in 0 until tw) {
                if (mask[rowOffset + minX + rx]) {
                    botSumX += rx.toDouble()
                    botCount++
                }
            }
        }

        if (topCount == 0 || botCount == 0) {
            return NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED)
        }

        val topMeanRx = (topSumX / topCount).toFloat()
        val botMeanRx = (botSumX / botCount).toFloat()
        val dxScaled = (topMeanRx - botMeanRx) / scale
        val absDx = kotlin.math.abs(dxScaled)

        return when {
            (absDx >= 0.24f && maxTopRunRatio >= 0.72f) || absDx >= 0.48f -> {
                if (dxScaled > 0f) NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT)
                else NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT)
            }
            absDx >= 0.07f -> {
                if (dxScaled > 0f) NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT)
                else NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT)
            }
            else -> NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED)
        }
    }

    private fun computeBinaryDHashHex(
        mask: BooleanArray,
        stride: Int,
        minX: Int,
        minY: Int,
        tw: Int,
        th: Int,
    ): String {
        val gridW = 9
        val gridH = 8
        val grid = IntArray(gridW * gridH)
        for (gy in 0 until gridH) {
            val ry = ((gy + 0.5f) * th / gridH).toInt().coerceIn(0, th - 1)
            val rowOffset = (minY + ry) * stride
            for (gx in 0 until gridW) {
                val rx = ((gx + 0.5f) * tw / gridW).toInt().coerceIn(0, tw - 1)
                grid[gy * gridW + gx] = if (mask[rowOffset + minX + rx]) 1 else 0
            }
        }
        var hash = 0L
        var bit = 0
        for (gy in 0 until gridH) {
            val rowOffset = gy * gridW
            for (gx in 0 until gridH) {
                if (grid[rowOffset + gx] > grid[rowOffset + gx + 1]) {
                    hash = hash or (1L shl bit)
                }
                bit++
            }
        }
        return hash.toULong().toString(16).padStart(16, '0')
    }

    fun cleanBannerOcrText(rawText: String): Pair<String, String?> {
        if (rawText.isBlank()) return "" to null
        val cleanedLines = rawText.lineSequence()
            .map { line ->
                val norm = NavNotificationParser.normalizeOcrArtifacts(
                    NavNotificationParser.normalizeDigitsAndSpaces(line),
                )
                SONOSAKI_LINE_REGEX.replace(norm, "").trim()
            }
            .filter { it.isNotEmpty() }
            .toList()

        val text = cleanedLines.joinToString(" ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (text.isEmpty()) return "" to null

        val distMatch = DISTANCE_TOKEN_REGEX.find(text)
        if (distMatch == null) {
            return EDGE_PUNCT_REGEX.replace(text, "") to null
        }

        val distText = distMatch.value.replace(Regex("""\s+"""), " ").trim()
        val rawRemainder = (text.substring(0, distMatch.range.first) + " " + text.substring(distMatch.range.last + 1))
            .replace(Regex("""\s+"""), " ")
            .trim()
        val strippedTruncated = TRAILING_OPEN_PAREN_REGEX.replace(
            TRUNCATED_PAREN_REGEX.replace(rawRemainder, ""),
            "",
        ).trim()
        val strippedDot = STRAY_SINGLE_DOT_REGEX.replace(strippedTruncated, "").trim()
        val remainder = EDGE_PUNCT_REGEX.replace(strippedDot, "")
        val isNoise = remainder.isEmpty() ||
            NOISE_ONLY_ROAD_REGEX.matches(remainder) ||
            (remainder.length == 1 && remainder[0].code < 0x80)

        return if (!isNoise) {
            distText to remainder
        } else {
            distText to null
        }
    }
}
