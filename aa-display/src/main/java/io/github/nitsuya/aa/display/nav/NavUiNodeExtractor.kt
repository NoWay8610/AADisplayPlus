package io.github.nitsuya.aa.display.nav

data class UiTextNode(
    val viewId: String?,
    val text: String?,
    val contentDescription: String?,
    val top: Int,
    val bottom: Int,
    val left: Int,
    val right: Int,
)

object NavUiNodeExtractor {

    private val IGNORED_VIEW_IDS = setOf(
        "zoom_text",
        "controller_vics",
        "navigation_highway_view_skewer",
        "present_location_icon",
    )
    private val PURE_NUMBER_REGEX = Regex("""^\d+(?:\.\d+)?$""")
    private val PURE_UNIT_REGEX = Regex("""^(?:km|m|キロメートル|キロ|メートル)$""", RegexOption.IGNORE_CASE)
    private val PUNCT_ONLY_REGEX = Regex("""^[・.,、。:：\-+＋|｜/\s]+$""")

    fun shortViewId(rawViewId: String?): String? {
        val raw = rawViewId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val idIdx = raw.indexOf(":id/")
        if (idIdx >= 0 && idIdx + 4 < raw.length) {
            return raw.substring(idIdx + 4)
        }
        val slashIdx = raw.lastIndexOf('/')
        return if (slashIdx >= 0 && slashIdx + 1 < raw.length) {
            raw.substring(slashIdx + 1)
        } else {
            raw
        }
    }

    fun buildSnapshotFromNodes(
        packageName: String,
        versionCode: Long?,
        versionName: String?,
        displayHeight: Int,
        nodes: List<UiTextNode>,
        postedAtMs: Long,
    ): NavNotificationSnapshot? {
        if (nodes.isEmpty()) return null

        val seen = HashSet<Pair<String?, String>>()
        val cleaned = nodes
            .mapNotNull { node ->
                val text = node.text?.trim()?.takeIf { it.isNotEmpty() }
                val desc = node.contentDescription?.trim()?.takeIf { it.isNotEmpty() }
                val combined = text ?: desc ?: return@mapNotNull null
                Triple(node, shortViewId(node.viewId), combined)
            }
            .sortedWith(compareBy<Triple<UiTextNode, String?, String>>({ it.first.top }, { it.first.left }))
            .filter { (_, shortId, combined) -> seen.add(shortId to combined) }

        if (cleaned.isEmpty()) return null

        val bannerThresholdY = if (displayHeight > 0) (displayHeight * 0.45f).toInt() else Int.MAX_VALUE
        val guidanceCandidates = cleaned.filter { (_, shortId, _) -> shortId !in IGNORED_VIEW_IDS }
        val bannerNodes = guidanceCandidates.filter { it.first.top <= bannerThresholdY }.ifEmpty { guidanceCandidates }

        fun findCombinedSplitDist(list: List<Triple<UiTextNode, String?, String>>): String? {
            for ((numNode, _, _) in list) {
                val rawNum = numNode.text?.trim() ?: numNode.contentDescription?.trim() ?: continue
                val normNum = NavNotificationParser.normalizeDigitsAndSpaces(rawNum)
                if (!PURE_NUMBER_REGEX.matches(normNum)) continue
                for ((unitNode, _, _) in list) {
                    if (unitNode === numNode) continue
                    val rawUnit = unitNode.text?.trim() ?: unitNode.contentDescription?.trim() ?: continue
                    val normUnit = NavNotificationParser.normalizeDigitsAndSpaces(rawUnit)
                    if (!PURE_UNIT_REGEX.matches(normUnit)) continue
                    val nodeMaxH = maxOf(numNode.bottom - numNode.top, unitNode.bottom - unitNode.top).coerceAtLeast(1)
                    val maxDeltaY = if (displayHeight > 0) {
                        maxOf((displayHeight * 0.12f).toInt(), nodeMaxH * 2)
                    } else {
                        nodeMaxH * 2
                    }.coerceAtLeast(1)
                    if (kotlin.math.abs(unitNode.top - numNode.top) <= maxDeltaY) {
                        val combined = "$normNum$normUnit"
                        if (NavNotificationParser.parseDistance(combined) != null) return combined
                    }
                }
            }
            return null
        }

        fun findFirstDist(list: List<Triple<UiTextNode, String?, String>>): String? {
            for ((node, _, _) in list) {
                val t = node.text?.trim()?.takeIf { it.isNotEmpty() }
                if (t != null && NavNotificationParser.parseDistance(t) != null) return t
                val d = node.contentDescription?.trim()?.takeIf { it.isNotEmpty() }
                if (d != null && NavNotificationParser.parseDistance(d) != null) return d
            }
            return null
        }

        fun findFirstTurn(list: List<Triple<UiTextNode, String?, String>>): String? {
            for ((node, _, _) in list) {
                val t = node.text?.trim()?.takeIf { it.isNotEmpty() }
                if (t != null && NavNotificationParser.parseTurnFromText(t) != null) return t
                val d = node.contentDescription?.trim()?.takeIf { it.isNotEmpty() }
                if (d != null && NavNotificationParser.parseTurnFromText(d) != null) return d
            }
            return null
        }

        fun findFirstTime(list: List<Triple<UiTextNode, String?, String>>): String? {
            for ((node, _, _) in list) {
                val t = node.text?.trim()?.takeIf { it.isNotEmpty() }
                if (t != null && NavNotificationParser.parseRemainingTimeSeconds(t) > 0) return t
                val d = node.contentDescription?.trim()?.takeIf { it.isNotEmpty() }
                if (d != null && NavNotificationParser.parseRemainingTimeSeconds(d) > 0) return d
            }
            return null
        }

        val distText = findCombinedSplitDist(bannerNodes)
            ?: findFirstDist(bannerNodes)
            ?: findCombinedSplitDist(guidanceCandidates)
            ?: findFirstDist(guidanceCandidates)
        val turnText = findFirstTurn(bannerNodes) ?: findFirstTurn(guidanceCandidates)
        val timeText = findFirstTime(guidanceCandidates)

        val roadText = (bannerNodes + guidanceCandidates)
            .map { it.third }
            .firstOrNull { candidate ->
                val c = candidate.trim()
                val norm = NavNotificationParser.normalizeDigitsAndSpaces(c)
                c.length in 2..48 &&
                    c != distText &&
                    c != turnText &&
                    c != timeText &&
                    !PURE_NUMBER_REGEX.matches(norm) &&
                    !PURE_UNIT_REGEX.matches(norm) &&
                    !PUNCT_ONLY_REGEX.matches(norm) &&
                    NavNotificationParser.parseDistance(c) == null &&
                    NavNotificationParser.parseRemainingTimeSeconds(c) <= 0
            }

        val title = when {
            distText != null && turnText != null && distText != turnText -> "$distText $turnText"
            distText != null -> distText
            turnText != null -> turnText
            else -> null
        }

        val bigText = cleaned
            .take(24)
            .joinToString("\n") { (_, shortId, textOrDesc) ->
                "${shortId ?: "node"}: $textOrDesc"
            }

        return NavNotificationSnapshot(
            packageName = packageName,
            appVersionCode = versionCode,
            appVersionName = versionName,
            notificationKey = "vd:$packageName",
            title = title,
            text = roadText,
            subText = timeText,
            bigText = bigText,
            isOngoing = true,
            iconHash = null,
            hasIcon = false,
            postedAtMs = postedAtMs,
            captureSource = NavCaptureSource.ACCESSIBILITY,
        )
    }
}
