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
        val bannerNodes = cleaned.filter { it.first.top <= bannerThresholdY }.ifEmpty { cleaned }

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

        val distText = findFirstDist(bannerNodes) ?: findFirstDist(cleaned)
        val turnText = findFirstTurn(bannerNodes) ?: findFirstTurn(cleaned)
        val timeText = findFirstTime(cleaned)

        val roadText = (bannerNodes + cleaned)
            .map { it.third }
            .firstOrNull { candidate ->
                val c = candidate.trim()
                c.length in 2..48 &&
                    c != distText &&
                    c != turnText &&
                    c != timeText &&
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
            .take(12)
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
