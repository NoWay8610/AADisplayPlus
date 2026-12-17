package io.github.nitsuya.aa.display.nav

enum class NavTurnType(val aaCode: Int) {
    UNKNOWN(0),
    DEPART(1),
    NAME_CHANGE(2),
    SLIGHT_TURN(3),
    TURN(4),
    SHARP_TURN(5),
    U_TURN(6),
    ON_RAMP(7),
    OFF_RAMP(8),
    FORK(9),
    MERGE(10),
    ROUNDABOUT_ENTER(11),
    ROUNDABOUT_EXIT(12),
    ROUNDABOUT_ENTER_AND_EXIT(13),
    STRAIGHT(14),
    DESTINATION(19);

    companion object {
        fun fromName(value: String?): NavTurnType {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: UNKNOWN
        }
    }
}

enum class NavTurnSide(val aaCode: Int) {
    LEFT(1),
    RIGHT(2),
    UNSPECIFIED(3);

    companion object {
        fun fromName(value: String?): NavTurnSide {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: UNSPECIFIED
        }
    }
}

enum class NavDistanceUnit(val aaCode: Int) {
    METERS(1),
    KILOMETERS(2),
    MILES(3),
    FEET(4),
    YARDS(5),
}

data class NavTurnSpec(
    val type: NavTurnType,
    val side: NavTurnSide = NavTurnSide.UNSPECIFIED,
) {
    fun debugLabel(): String = formatTurnDebugLabel(type, side)
}

fun formatTurnDebugLabel(type: NavTurnType, side: NavTurnSide): String = when (type) {
    NavTurnType.STRAIGHT -> "↑直進"
    NavTurnType.TURN -> when (side) {
        NavTurnSide.LEFT -> "←左折"
        NavTurnSide.RIGHT -> "→右折"
        NavTurnSide.UNSPECIFIED -> "↔右左折"
    }
    NavTurnType.SLIGHT_TURN -> when (side) {
        NavTurnSide.LEFT -> "↖斜め左"
        NavTurnSide.RIGHT -> "↗斜め右"
        NavTurnSide.UNSPECIFIED -> "↑斜め"
    }
    NavTurnType.SHARP_TURN -> when (side) {
        NavTurnSide.LEFT -> "↙急左折"
        NavTurnSide.RIGHT -> "↘急右折"
        NavTurnSide.UNSPECIFIED -> "↔急カーブ"
    }
    NavTurnType.U_TURN -> "↩Uターン"
    NavTurnType.FORK -> when (side) {
        NavTurnSide.LEFT -> "↖左分岐"
        NavTurnSide.RIGHT -> "↗右分岐"
        NavTurnSide.UNSPECIFIED -> "↑分岐"
    }
    NavTurnType.MERGE -> when (side) {
        NavTurnSide.LEFT -> "↖左合流"
        NavTurnSide.RIGHT -> "↗右合流"
        NavTurnSide.UNSPECIFIED -> "↑合流"
    }
    NavTurnType.OFF_RAMP -> when (side) {
        NavTurnSide.LEFT -> "↖左出口"
        NavTurnSide.RIGHT -> "↗右出口"
        NavTurnSide.UNSPECIFIED -> "↗出口"
    }
    NavTurnType.ON_RAMP -> when (side) {
        NavTurnSide.LEFT -> "↖左入口"
        NavTurnSide.RIGHT -> "↗右入口"
        NavTurnSide.UNSPECIFIED -> "↑入口"
    }
    NavTurnType.ROUNDABOUT_ENTER,
    NavTurnType.ROUNDABOUT_EXIT,
    NavTurnType.ROUNDABOUT_ENTER_AND_EXIT -> "○環状"
    NavTurnType.DESTINATION -> "★到着"
    NavTurnType.DEPART -> "↑出発"
    NavTurnType.NAME_CHANGE -> "↑道なり"
    NavTurnType.UNKNOWN -> "?不明"
}

fun formatTurnClusterLabel(type: NavTurnType, side: NavTurnSide): String = when (type) {
    NavTurnType.STRAIGHT -> "直進"
    NavTurnType.TURN -> when (side) {
        NavTurnSide.LEFT -> "左折"
        NavTurnSide.RIGHT -> "右折"
        NavTurnSide.UNSPECIFIED -> "右左折"
    }
    NavTurnType.SLIGHT_TURN -> when (side) {
        NavTurnSide.LEFT -> "斜め左"
        NavTurnSide.RIGHT -> "斜め右"
        NavTurnSide.UNSPECIFIED -> "斜め"
    }
    NavTurnType.SHARP_TURN -> when (side) {
        NavTurnSide.LEFT -> "急左折"
        NavTurnSide.RIGHT -> "急右折"
        NavTurnSide.UNSPECIFIED -> "急カーブ"
    }
    NavTurnType.U_TURN -> "Uターン"
    NavTurnType.FORK -> when (side) {
        NavTurnSide.LEFT -> "左分岐"
        NavTurnSide.RIGHT -> "右分岐"
        NavTurnSide.UNSPECIFIED -> "分岐"
    }
    NavTurnType.MERGE -> when (side) {
        NavTurnSide.LEFT -> "左合流"
        NavTurnSide.RIGHT -> "右合流"
        NavTurnSide.UNSPECIFIED -> "合流"
    }
    NavTurnType.OFF_RAMP -> when (side) {
        NavTurnSide.LEFT -> "左出口"
        NavTurnSide.RIGHT -> "右出口"
        NavTurnSide.UNSPECIFIED -> "出口"
    }
    NavTurnType.ON_RAMP -> when (side) {
        NavTurnSide.LEFT -> "左入口"
        NavTurnSide.RIGHT -> "右入口"
        NavTurnSide.UNSPECIFIED -> "入口"
    }
    NavTurnType.ROUNDABOUT_ENTER,
    NavTurnType.ROUNDABOUT_EXIT,
    NavTurnType.ROUNDABOUT_ENTER_AND_EXIT -> "環状交差点"
    NavTurnType.DESTINATION -> "目的地"
    NavTurnType.DEPART -> "出発"
    NavTurnType.NAME_CHANGE -> "道なり"
    NavTurnType.UNKNOWN -> ""
}

data class ClusterTurnWire(
    val turnCode: Int,
    val sideCode: Int,
)

object NavClusterCommandPolicy {
    const val DEFAULT_POLL_INTERVAL_MS = 500L
    const val MIN_POLL_INTERVAL_MS = 100L
    const val MAX_POLL_INTERVAL_MS = 5_000L

    fun normalizePollIntervalMs(rawMs: Int): Long {
        if (rawMs <= 0) return DEFAULT_POLL_INTERVAL_MS
        return rawMs.toLong().coerceIn(MIN_POLL_INTERVAL_MS, MAX_POLL_INTERVAL_MS)
    }

    fun resolveTurnNumber(turnType: NavTurnType): Int = when (turnType) {
        NavTurnType.ROUNDABOUT_ENTER_AND_EXIT,
        NavTurnType.ROUNDABOUT_EXIT -> 1
        else -> -1
    }

    /**
     * Android Auto's cluster protocol defines FORK/TURN/SLIGHT/SHARP/OFF_RAMP/ON_RAMP/U_TURN
     * only with LEFT or RIGHT side (and ROUNDABOUT with CW/CCW). Sending UNSPECIFIED for
     * those types causes head units (including DHU) to drop the turn event and stay on the
     * previous maneuver.
     */
    fun resolveClusterTurnWire(turnType: NavTurnType, turnSide: NavTurnSide): ClusterTurnWire {
        if (turnSide != NavTurnSide.UNSPECIFIED) {
            return ClusterTurnWire(turnType.aaCode, turnSide.aaCode)
        }
        return when (turnType) {
            NavTurnType.FORK,
            NavTurnType.TURN,
            NavTurnType.SLIGHT_TURN,
            NavTurnType.SHARP_TURN,
            NavTurnType.OFF_RAMP,
            NavTurnType.ON_RAMP -> ClusterTurnWire(
                NavTurnType.STRAIGHT.aaCode,
                NavTurnSide.UNSPECIFIED.aaCode,
            )
            NavTurnType.U_TURN -> ClusterTurnWire(
                NavTurnType.U_TURN.aaCode,
                NavTurnSide.RIGHT.aaCode,
            )
            NavTurnType.ROUNDABOUT_ENTER,
            NavTurnType.ROUNDABOUT_EXIT,
            NavTurnType.ROUNDABOUT_ENTER_AND_EXIT -> ClusterTurnWire(
                turnType.aaCode,
                NavTurnSide.LEFT.aaCode,
            )
            else -> ClusterTurnWire(turnType.aaCode, turnSide.aaCode)
        }
    }

    fun resolveRoadName(guidance: NavParsedGuidance): String {
        val cleaned = guidance.roadName.trim()
        if (cleaned.isNotEmpty()) return cleaned
        return guidance.turnClusterLabel().ifBlank { "案内中" }
    }
}

/**
 * Stabilizes transient single-frame OCR glitches (dropped trailing characters or
 * 1-character substitution noise) for the duration of a single maneuver, while
 * immediately accepting new turns, distance jumps, longer reads, or unnamed exits.
 */
class NavRoadNameStabilizer {
    companion object {
        private const val FLICKER_CONFIRM_COUNT = 3
        private const val DROP_CONFIRM_COUNT = 6
        private const val DISTANCE_JUMP_TOLERANCE_METERS = 50
    }

    private var committedRoad: String = ""
    private var lastTurnType: NavTurnType? = null
    private var lastTurnSide: NavTurnSide? = null
    private var lastDistanceMeters: Int = -1
    private var pendingRoad: String? = null
    private var pendingCount: Int = 0

    fun reset() {
        committedRoad = ""
        lastTurnType = null
        lastTurnSide = null
        lastDistanceMeters = -1
        pendingRoad = null
        pendingCount = 0
    }

    fun stabilize(guidance: NavParsedGuidance): String {
        val rawRoad = guidance.roadName.trim()
        val sameTurn = lastTurnType == guidance.turnType &&
            lastTurnSide == guidance.turnSide &&
            (lastDistanceMeters < 0 ||
                guidance.distanceMeters < 0 ||
                guidance.distanceMeters <= lastDistanceMeters + DISTANCE_JUMP_TOLERANCE_METERS)

        lastTurnType = guidance.turnType
        lastTurnSide = guidance.turnSide
        lastDistanceMeters = guidance.distanceMeters

        if (!sameTurn || rawRoad.isEmpty() || committedRoad.isEmpty()) {
            committedRoad = rawRoad
            pendingRoad = null
            pendingCount = 0
            return committedRoad
        }

        if (rawRoad == committedRoad) {
            pendingRoad = null
            pendingCount = 0
            return committedRoad
        }

        if (rawRoad.startsWith(committedRoad) ||
            (rawRoad.length == committedRoad.length + 1 &&
                committedRoad.length >= 2 &&
                levenshteinAtMostOne(committedRoad, rawRoad))
        ) {
            committedRoad = rawRoad
            pendingRoad = null
            pendingCount = 0
            return committedRoad
        }

        val isDroppedSuffix = committedRoad.startsWith(rawRoad)
        val isDroppedInternalChar = rawRoad.length == committedRoad.length - 1 &&
            rawRoad.length >= 2 &&
            levenshteinAtMostOne(committedRoad, rawRoad)
        val isSingleCharOcrJitter = committedRoad.length >= 3 &&
            rawRoad.length >= 3 &&
            levenshteinAtMostOne(committedRoad, rawRoad)

        if (isDroppedSuffix || isDroppedInternalChar || isSingleCharOcrJitter) {
            if (pendingRoad == rawRoad) {
                pendingCount++
            } else {
                pendingRoad = rawRoad
                pendingCount = 1
            }
            val requiredConfirmCount = if (isDroppedSuffix || isDroppedInternalChar) {
                DROP_CONFIRM_COUNT
            } else {
                FLICKER_CONFIRM_COUNT
            }
            if (pendingCount >= requiredConfirmCount) {
                committedRoad = rawRoad
                pendingRoad = null
                pendingCount = 0
            }
            return committedRoad
        }

        committedRoad = rawRoad
        pendingRoad = null
        pendingCount = 0
        return committedRoad
    }

    private fun levenshteinAtMostOne(a: String, b: String): Boolean {
        val lenA = a.length
        val lenB = b.length
        if (kotlin.math.abs(lenA - lenB) > 1) return false
        if (lenA == lenB) {
            var diffs = 0
            for (i in 0 until lenA) {
                if (a[i] != b[i]) {
                    diffs++
                    if (diffs > 1) return false
                }
            }
            return true
        }
        val shorter = if (lenA < lenB) a else b
        val longer = if (lenA < lenB) b else a
        var i = 0
        var j = 0
        var skipped = false
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] == longer[j]) {
                i++
                j++
            } else if (skipped) {
                return false
            } else {
                skipped = true
                j++
            }
        }
        return true
    }
}

data class NavKeywordRule(
    val keyword: String,
    val type: NavTurnType,
    val side: NavTurnSide = NavTurnSide.UNSPECIFIED,
)

data class NavProfile(
    val id: String,
    val packageName: String,
    val displayName: String,
    val source: String,
    val enabled: Boolean = true,
    val minVersionCode: Long? = null,
    val maxVersionCode: Long? = null,
    val exactVersionName: String? = null,
    val capturedVersionCode: Long? = null,
    val capturedVersionName: String? = null,
    val forwardCustomImage: Boolean = true,
    val distanceFields: List<String> = DEFAULT_FIELD_ORDER,
    val roadFields: List<String> = DEFAULT_ROAD_FIELD_ORDER,
    val turnFields: List<String> = DEFAULT_FIELD_ORDER,
    val keywordRules: List<NavKeywordRule> = emptyList(),
    val iconHashMap: Map<String, NavTurnSpec> = emptyMap(),
) {
    companion object {
        const val SOURCE_BUILTIN = "builtin"
        const val SOURCE_CAPTURED = "captured"
        val DEFAULT_FIELD_ORDER = listOf("title", "text", "bigText", "subText")
        val DEFAULT_ROAD_FIELD_ORDER = listOf("text", "title", "bigText", "subText")
    }
}

object NavExcludedPackages {
    const val GOOGLE_MAPS = "com.google.android.apps.maps"
    const val COCCHI = "jp.pioneer.cocchi"
    val PACKAGES: Set<String> = setOf(GOOGLE_MAPS, COCCHI)

    fun isExcluded(packageName: String?): Boolean {
        return !packageName.isNullOrBlank() && packageName in PACKAGES
    }
}

object NavCaptureSource {
    const val NOTIFICATION = "notification"
    const val ACCESSIBILITY = "accessibility"
    const val VISUAL = "visual"
    const val UNKNOWN = "unknown"
}

data class NavNotificationSnapshot(
    val packageName: String,
    val appVersionCode: Long?,
    val appVersionName: String?,
    val notificationKey: String,
    val title: String?,
    val text: String?,
    val subText: String?,
    val bigText: String?,
    val isOngoing: Boolean,
    val iconHash: String?,
    val hasIcon: Boolean,
    val postedAtMs: Long,
    val visualTurnHint: NavTurnSpec? = null,
    val captureSource: String = NavCaptureSource.UNKNOWN,
    val visualBannerBounds: NormalizedRect? = null,
    val visualSplitRatio: Float? = null,
    val iconPreviewPngBase64: String? = null,
) {
    fun fieldValue(fieldName: String): String? = when (fieldName) {
        "title" -> title
        "text" -> text
        "subText" -> subText
        "bigText" -> bigText
        else -> null
    }

    fun allFieldValues(): List<Pair<String, String>> {
        return listOfNotNull(
            title?.takeIf { it.isNotBlank() }?.let { "title" to it },
            text?.takeIf { it.isNotBlank() }?.let { "text" to it },
            bigText?.takeIf { it.isNotBlank() }?.let { "bigText" to it },
            subText?.takeIf { it.isNotBlank() }?.let { "subText" to it },
        )
    }
}

data class NavParsedDistance(
    val distanceMeters: Int,
    val displayDistanceE3: Int,
    val unit: NavDistanceUnit,
)

data class NavParsedGuidance(
    val packageName: String,
    val profileId: String?,
    val turnType: NavTurnType,
    val turnSide: NavTurnSide,
    val roadName: String,
    val distanceMeters: Int,
    val displayDistanceE3: Int,
    val displayDistanceUnit: NavDistanceUnit,
    val timeSeconds: Int,
    val matchedBy: String,
) {
    fun turnDebugLabel(): String = formatTurnDebugLabel(turnType, turnSide)
    fun turnClusterLabel(): String = formatTurnClusterLabel(turnType, turnSide)
}

data class NavCapturedSample(
    val timestampMs: Long,
    val packageName: String,
    val versionCode: Long?,
    val versionName: String?,
    val title: String?,
    val text: String?,
    val subText: String?,
    val bigText: String?,
    val iconHash: String?,
    val parsedSummary: String?,
    val source: String? = null,
    val visualTurnType: String? = null,
    val visualTurnSide: String? = null,
    val matchedBy: String? = null,
    val parsedTurnType: String? = null,
    val parsedTurnSide: String? = null,
    val parsedDistanceMeters: Int? = null,
    val parsedRoadName: String? = null,
    val bannerBounds: String? = null,
    val arrowSplitRatio: Float? = null,
)
