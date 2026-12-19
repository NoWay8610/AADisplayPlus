package io.github.nitsuya.aa.display.nav

import kotlin.math.roundToInt

object NavNotificationParser {
    private val DISTANCE_REGEX = Regex(
        """(\d+(?:\.\d+)?)\s*(km|キロメートル|キロ|mi|miles|mile|yd|yards|yard|ft|feet|foot|m|メートル)(?![a-zA-Z])""",
        RegexOption.IGNORE_CASE,
    )
    private val TIME_HM_JA = Regex("""(\d+)\s*時間\s*(?:(\d+)\s*分)?""")
    private val TIME_M_JA = Regex("""(\d+)\s*分""")
    private val TIME_HM_EN = Regex("""(\d+)\s*(?:hr|hrs|hour|hours)\s*(?:(\d+)\s*(?:min|mins|m))?""", RegexOption.IGNORE_CASE)
    private val TIME_M_EN = Regex("""(\d+)\s*(?:min|mins|minute|minutes)(?![a-zA-Z])""", RegexOption.IGNORE_CASE)
    private val SONOSAKI_ARTIFACT_REGEX = Regex("""(?:その先|そのさき)(?:\s*[A-Za-z0-9|｜↑↓←→↗↖↘↙・\-ぁ-んァ-ヶ])?(?=\s|$)""")
    private val BARE_TURN_LABEL_REGEX = Regex(
        """^(?:左折|右折|直進|まっすぐ|道なり|Uターン|Ｕターン|斜め左|斜め右|左斜め方向|右斜め方向|左斜め|右斜め|左方向|右方向|左斜め後|右斜め後|斜め左後|斜め右後|急左折|急右折|出口)$"""
    )
    private val NOISE_ONLY_ROAD_REGEX = Regex("""^[\d.,\s\-+|｜/]+$""")
    private val OCR_LEADING_ZERO_DIST_REGEX = Regex(
        """(?<![A-Za-z0-9])[Oo〇](?=\s*(?:km|キロメートル|キロ|m|メートル)(?![a-zA-Z]))""",
        RegexOption.IGNORE_CASE,
    )
    private val OCR_TRAILING_ZERO_DIST_REGEX = Regex(
        """(?<=\d)[Oo〇]+(?=\d*\s*(?:km|キロメートル|キロ|m|メートル)(?![a-zA-Z]))""",
        RegexOption.IGNORE_CASE,
    )
    private val OCR_IC_DUPLICATE_I_REGEX = Regex(
        """([\u4E00-\u9FFFぁ-んァ-ヶ])[1|｜lI]IC(?=$|\s|[（()）,、。・·]|入口|出口|ランプ|方面)"""
    )
    private val OCR_IC_MISREAD_I_REGEX = Regex(
        """([\u4E00-\u9FFFぁ-んァ-ヶ])(?:[|｜l1]|I\s+)C(?=$|\s|[（()）,、。・·]|入口|出口|ランプ|方面)"""
    )
    private val OCR_IC_MISSING_I_REGEX = Regex(
        """([\u4E00-\u9FFFぁ-んァ-ヶ]{2,})C(?=$|\s|[（()）,、。・·]|入口|出口|ランプ|方面)"""
    )
    private val OCR_JCT_MISREAD_J_REGEX = Regex(
        """([\u4E00-\u9FFFぁ-んァ-ヶ])[┘┛┚┙」｣』】\]〕]CT(?=$|\s|[（()）,、。・·]|方面|分岐|入口|出口)"""
    )
    private val OCR_CJK_COLON_REGEX = Regex(
        """([\u4E00-\u9FFFぁ-んァ-ヶ])[:：;；]([\u4E00-\u9FFFぁ-んァ-ヶ])"""
    )

    private val BUILTIN_TURN_RULES: List<Pair<Regex, NavTurnSpec>> = listOf(
        // U-turn
        Regex("""Uターン|Ｕターン|u-turn|make a u turn""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.U_TURN, NavTurnSide.UNSPECIFIED),
        // Destination / arrival (exclude UI search/input prompts like "目的地を検索")
        Regex("""目的地(?!.*(?:検索|設定|入力|履歴|追加|削除))|到着|arrive|destination""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.DESTINATION, NavTurnSide.UNSPECIFIED),
        // Sharp turn (including diagonal-backward Japanese phrasing)
        Regex("""斜め左後|左斜め後|左後ろ|左後方|大きく左|鋭角に左|sharp left""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.LEFT),
        Regex("""斜め右後|右斜め後|右後ろ|右後方|大きく右|鋭角に右|sharp right""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.SHARP_TURN, NavTurnSide.RIGHT),
        // Slight turn
        Regex("""斜め左|左斜め|やや左|道なりに左|keep left|slight left|bear left""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.LEFT),
        Regex("""斜め右|右斜め|やや右|道なりに右|keep right|slight right|bear right""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.SLIGHT_TURN, NavTurnSide.RIGHT),
        // Fork / Branch
        Regex("""左.*(?:分岐|JCT|ジャンクション)|(?:分岐|JCT|ジャンクション).*左|fork left""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.FORK, NavTurnSide.LEFT),
        Regex("""右.*(?:分岐|JCT|ジャンクション)|(?:分岐|JCT|ジャンクション).*右|fork right""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.FORK, NavTurnSide.RIGHT),
        Regex("""分岐|ジャンクション|JCT""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.FORK, NavTurnSide.UNSPECIFIED),
        // Merge
        Regex("""左に合流|左へ合流|merge left""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.MERGE, NavTurnSide.LEFT),
        Regex("""右に合流|右へ合流|merge right""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.MERGE, NavTurnSide.RIGHT),
        Regex("""合流|merge""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.MERGE, NavTurnSide.UNSPECIFIED),
        // Off-ramp / Exit
        Regex("""左.*出口|左.*降り|exit left""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.OFF_RAMP, NavTurnSide.LEFT),
        Regex("""右.*出口|右.*降り|exit right""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.OFF_RAMP, NavTurnSide.RIGHT),
        Regex("""出口|降りる|下りる|off.?ramp|take exit""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.OFF_RAMP, NavTurnSide.UNSPECIFIED),
        // On-ramp
        Regex("""入口|入る|乗る|on.?ramp""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.ON_RAMP, NavTurnSide.UNSPECIFIED),
        // Roundabout
        Regex("""ロータリー|ラウンドアバウト|環状交差点|roundabout""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.ROUNDABOUT_ENTER_AND_EXIT, NavTurnSide.UNSPECIFIED),
        // Standard left / right turn
        Regex("""左折|左へ曲|左方向|turn left|\bleft\b""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.TURN, NavTurnSide.LEFT),
        Regex("""右折|右へ曲|右方向|turn right|\bright\b""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.TURN, NavTurnSide.RIGHT),
        // Straight
        Regex("""直進|まっすぐ|道なり|continue straight|head\b|straight""", RegexOption.IGNORE_CASE) to
            NavTurnSpec(NavTurnType.STRAIGHT, NavTurnSide.UNSPECIFIED),
    )

    fun normalizeDigitsAndSpaces(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when {
                ch in '\uFF01'..'\uFF5E' -> sb.append((ch.code - 0xFEE0).toChar())
                ch == '　' -> sb.append(' ')
                else -> sb.append(ch)
            }
        }
        return sb.toString().trim()
    }

    fun normalizeOcrArtifacts(raw: String): String {
        var text = OCR_LEADING_ZERO_DIST_REGEX.replace(raw, "0")
        text = OCR_TRAILING_ZERO_DIST_REGEX.replace(text) { "0".repeat(it.value.length) }
        text = OCR_IC_DUPLICATE_I_REGEX.replace(text, "$1IC")
        text = OCR_IC_MISREAD_I_REGEX.replace(text, "$1IC")
        text = OCR_IC_MISSING_I_REGEX.replace(text, "$1IC")
        text = OCR_JCT_MISREAD_J_REGEX.replace(text, "$1JCT")
        while (OCR_CJK_COLON_REGEX.containsMatchIn(text)) {
            text = OCR_CJK_COLON_REGEX.replace(text, "$1$2")
        }
        return text
    }

    fun parseDistance(raw: String?): NavParsedDistance? {
        if (raw.isNullOrBlank()) return null
        val text = normalizeOcrArtifacts(normalizeDigitsAndSpaces(raw))
        val match = DISTANCE_REGEX.find(text) ?: return null
        val value = match.groupValues[1].toDoubleOrNull() ?: return null
        if (!value.isFinite() || value < 0.0) return null
        val unitToken = match.groupValues[2].lowercase()
        return when (unitToken) {
            "km", "キロ", "キロメートル" -> {
                val meters = (value * 1000.0).roundToInt().coerceAtLeast(0)
                val e3 = (value * 1000.0).roundToInt().coerceAtLeast(0)
                NavParsedDistance(meters, e3, NavDistanceUnit.KILOMETERS)
            }
            "mi", "mile", "miles" -> {
                val meters = (value * 1609.344).roundToInt().coerceAtLeast(0)
                val e3 = (value * 1000.0).roundToInt().coerceAtLeast(0)
                NavParsedDistance(meters, e3, NavDistanceUnit.MILES)
            }
            "yd", "yard", "yards" -> {
                val meters = (value * 0.9144).roundToInt().coerceAtLeast(0)
                val e3 = (value * 1000.0).roundToInt().coerceAtLeast(0)
                NavParsedDistance(meters, e3, NavDistanceUnit.YARDS)
            }
            "ft", "foot", "feet" -> {
                val meters = (value * 0.3048).roundToInt().coerceAtLeast(0)
                val e3 = (value * 1000.0).roundToInt().coerceAtLeast(0)
                NavParsedDistance(meters, e3, NavDistanceUnit.FEET)
            }
            else -> {
                val meters = value.roundToInt().coerceAtLeast(0)
                val e3 = (meters * 1000).coerceAtLeast(0)
                NavParsedDistance(meters, e3, NavDistanceUnit.METERS)
            }
        }
    }

    fun parseRemainingTimeSeconds(raw: String?): Int {
        if (raw.isNullOrBlank()) return -1
        val text = normalizeDigitsAndSpaces(raw)
        TIME_HM_JA.find(text)?.let { m ->
            val hours = m.groupValues[1].toIntOrNull() ?: 0
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            val total = hours * 3600 + mins * 60
            if (total > 0) return total
        }
        TIME_M_JA.find(text)?.let { m ->
            val mins = m.groupValues[1].toIntOrNull() ?: 0
            if (mins > 0) return mins * 60
        }
        TIME_HM_EN.find(text)?.let { m ->
            val hours = m.groupValues[1].toIntOrNull() ?: 0
            val mins = m.groupValues[2].toIntOrNull() ?: 0
            val total = hours * 3600 + mins * 60
            if (total > 0) return total
        }
        TIME_M_EN.find(text)?.let { m ->
            val mins = m.groupValues[1].toIntOrNull() ?: 0
            if (mins > 0) return mins * 60
        }
        return -1
    }

    fun parseTurnFromText(raw: String?, extraRules: List<NavKeywordRule> = emptyList()): NavTurnSpec? {
        if (raw.isNullOrBlank()) return null
        val text = normalizeOcrArtifacts(normalizeDigitsAndSpaces(raw))
        for (rule in extraRules) {
            if (rule.keyword.isNotBlank() && text.contains(rule.keyword, ignoreCase = true)) {
                return NavTurnSpec(rule.type, rule.side)
            }
        }
        for ((regex, spec) in BUILTIN_TURN_RULES) {
            if (regex.containsMatchIn(text)) {
                return spec
            }
        }
        return null
    }

    private fun isDirectionalTurnType(type: NavTurnType): Boolean = when (type) {
        NavTurnType.FORK,
        NavTurnType.MERGE,
        NavTurnType.OFF_RAMP,
        NavTurnType.ON_RAMP,
        NavTurnType.TURN,
        NavTurnType.SLIGHT_TURN,
        NavTurnType.SHARP_TURN -> true
        else -> false
    }

    const val DEFAULT_ICON_HASH_MAX_HAMMING = 4

    fun hammingDistanceHex64(a: String, b: String): Int? {
        val normA = a.trim()
        val normB = b.trim()
        if (normA.length != 16 || normB.length != 16) return null
        val va = normA.toULongOrNull(16) ?: return null
        val vb = normB.toULongOrNull(16) ?: return null
        return (va xor vb).countOneBits()
    }

    fun matchIconHash(
        hash: String?,
        iconHashMap: Map<String, NavTurnSpec>,
        maxHammingDistance: Int = DEFAULT_ICON_HASH_MAX_HAMMING,
    ): Pair<NavTurnSpec, Int>? {
        val normHash = hash?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        if (iconHashMap.isEmpty()) return null

        iconHashMap[normHash]?.let { return it to 0 }
        iconHashMap[hash.trim()]?.let { return it to 0 }

        var bestDist = Int.MAX_VALUE
        var bestSpec: NavTurnSpec? = null
        var ambiguous = false

        for ((candidateHash, spec) in iconHashMap) {
            val dist = hammingDistanceHex64(normHash, candidateHash) ?: continue
            if (dist > maxHammingDistance) continue
            when {
                dist < bestDist -> {
                    bestDist = dist
                    bestSpec = spec
                    ambiguous = false
                }
                dist == bestDist && spec != bestSpec -> {
                    ambiguous = true
                }
            }
        }
        return if (!ambiguous && bestSpec != null) bestSpec to bestDist else null
    }

    fun parse(snapshot: NavNotificationSnapshot, profile: NavProfile?): NavParsedGuidance? {
        var matchedBy = ""
        var turnSpec: NavTurnSpec? = null

        val hash = snapshot.iconHash
        if (!hash.isNullOrBlank() && profile != null) {
            matchIconHash(hash, profile.iconHashMap)?.let { (spec, dist) ->
                turnSpec = spec
                matchedBy = if (dist == 0) "iconHash" else "iconHashNear:$dist"
            }
        }

        val turnOrder = profile?.turnFields?.takeIf { it.isNotEmpty() } ?: NavProfile.DEFAULT_FIELD_ORDER
        val extraRules = profile?.keywordRules.orEmpty()
        if (turnSpec == null) {
            for (field in turnOrder) {
                val spec = parseTurnFromText(snapshot.fieldValue(field), extraRules)
                if (spec != null) {
                    turnSpec = spec
                    matchedBy = "text:$field"
                    break
                }
            }
        }
        if (turnSpec == null) {
            for ((field, value) in snapshot.allFieldValues()) {
                val spec = parseTurnFromText(value, extraRules)
                if (spec != null) {
                    turnSpec = spec
                    matchedBy = "fallback:$field"
                    break
                }
            }
        }
        val currentTurn = turnSpec
        val visualHint = snapshot.visualTurnHint
        if (snapshot.captureSource == NavCaptureSource.VISUAL &&
            currentTurn != null &&
            visualHint != null &&
            currentTurn.side == NavTurnSide.UNSPECIFIED &&
            currentTurn.type in setOf(NavTurnType.FORK, NavTurnType.ON_RAMP, NavTurnType.OFF_RAMP) &&
            visualHint.type == NavTurnType.STRAIGHT
        ) {
            turnSpec = visualHint
            matchedBy = "visualArrow"
        } else if (currentTurn != null &&
            currentTurn.side == NavTurnSide.UNSPECIFIED &&
            visualHint != null &&
            visualHint.side != NavTurnSide.UNSPECIFIED &&
            isDirectionalTurnType(currentTurn.type)
        ) {
            turnSpec = currentTurn.copy(side = visualHint.side)
        }
        if (turnSpec == null && visualHint != null) {
            turnSpec = visualHint
            matchedBy = "visualArrow"
        }

        var distance: NavParsedDistance? = null
        val distOrder = profile?.distanceFields?.takeIf { it.isNotEmpty() } ?: NavProfile.DEFAULT_FIELD_ORDER
        for (field in distOrder) {
            val parsed = parseDistance(snapshot.fieldValue(field))
            if (parsed != null) {
                distance = parsed
                break
            }
        }
        if (distance == null) {
            for ((_, value) in snapshot.allFieldValues()) {
                val parsed = parseDistance(value)
                if (parsed != null) {
                    distance = parsed
                    break
                }
            }
        }

        // Ignore generic notifications that contain neither a distance nor a turn cue.
        if (distance == null && turnSpec == null) {
            return null
        }

        var timeSeconds = -1
        for ((_, value) in snapshot.allFieldValues()) {
            val secs = parseRemainingTimeSeconds(value)
            if (secs > 0) {
                timeSeconds = secs
                break
            }
        }

        val roadOrder = profile?.roadFields?.takeIf { it.isNotEmpty() } ?: NavProfile.DEFAULT_ROAD_FIELD_ORDER
        val roadName = extractRoadName(
            snapshot = snapshot,
            roadOrder = roadOrder,
            skipBigTextDump = snapshot.captureSource == NavCaptureSource.ACCESSIBILITY ||
                (snapshot.captureSource == NavCaptureSource.VISUAL &&
                    snapshot.packageName == NavVisualBannerDetector.PKG_YAHOO_CARNAVI &&
                    !snapshot.title.isNullOrBlank()),
        )

        val resolvedTurn = turnSpec ?: NavTurnSpec(NavTurnType.UNKNOWN, NavTurnSide.UNSPECIFIED)
        if (matchedBy.isEmpty()) matchedBy = "distanceOnly"

        return NavParsedGuidance(
            packageName = snapshot.packageName,
            profileId = profile?.id,
            turnType = resolvedTurn.type,
            turnSide = resolvedTurn.side,
            roadName = roadName,
            distanceMeters = distance?.distanceMeters ?: -1,
            displayDistanceE3 = distance?.displayDistanceE3 ?: -1,
            displayDistanceUnit = distance?.unit ?: NavDistanceUnit.METERS,
            timeSeconds = timeSeconds,
            matchedBy = matchedBy,
        )
    }

    private fun extractRoadName(
        snapshot: NavNotificationSnapshot,
        roadOrder: List<String>,
        skipBigTextDump: Boolean = false,
    ): String {
        val tried = LinkedHashSet<String>()
        val candidates = mutableListOf<String>()
        for (field in roadOrder) {
            if (skipBigTextDump && field == "bigText") continue
            tried.add(field)
            snapshot.fieldValue(field)?.let { candidates.add(it) }
        }
        for ((field, value) in snapshot.allFieldValues()) {
            if (skipBigTextDump && field == "bigText") continue
            if (tried.add(field)) candidates.add(value)
        }
        for (raw in candidates) {
            val cleaned = cleanRoadCandidate(raw)
            if (cleaned.isNotEmpty()) {
                return cleaned
            }
        }
        return ""
    }

    private fun cleanRoadCandidate(raw: String): String {
        var text = normalizeOcrArtifacts(normalizeDigitsAndSpaces(raw))
        text = DISTANCE_REGEX.replace(text, " ")
        text = TIME_HM_JA.replace(text, " ")
        text = TIME_M_JA.replace(text, " ")
        text = TIME_HM_EN.replace(text, " ")
        text = TIME_M_EN.replace(text, " ")
        text = SONOSAKI_ARTIFACT_REGEX.replace(text, " ")
        text = text.replace(Regex("""[・·•･|｜/]+"""), " ")
        text = text.replace(Regex("""\s+"""), " ").trim()
        // Strip leading connector particles left over from "300m先 左折 ..."
        text = text.replace(Regex("""^(?:先|の|で|を|へ)\s*"""), "").trim()
        text = text.replace(Regex("""^[、,，.。・·•･:：;；\-]+|[、,，。・·•･:：;；\-]+$"""), "").trim()
        text = text.replace(Regex("""^出口(?:[\s、,，.。・·•･]+)(?=\S)"""), "").trim()
        text = text.replace(Regex("""^[、,，.。・·•･:：;；\-]+|[、,，。・·•･:：;；\-]+$"""), "").trim()
        if (text.isBlank() ||
            NOISE_ONLY_ROAD_REGEX.matches(text) ||
            BARE_TURN_LABEL_REGEX.matches(text) ||
            (text.length == 1 && text[0].code < 0x80)
        ) {
            return ""
        }
        return text.take(64)
    }

    fun looksLikeNavigationNotification(snapshot: NavNotificationSnapshot): Boolean {
        val all = snapshot.allFieldValues()
        if (all.isEmpty()) return false
        val hasDist = all.any { parseDistance(it.second) != null }
        val hasTurn = all.any { parseTurnFromText(it.second) != null }
        return hasDist || (snapshot.isOngoing && hasTurn)
    }

    fun generateAutoProfile(
        packageName: String,
        displayName: String,
        versionCode: Long?,
        versionName: String?,
        samples: List<NavCapturedSample>,
    ): NavProfile {
        val distScores = LinkedHashMap<String, Int>()
        val turnScores = LinkedHashMap<String, Int>()
        val roadScores = LinkedHashMap<String, Int>()
        NavProfile.DEFAULT_FIELD_ORDER.forEach {
            distScores[it] = 0
            turnScores[it] = 0
            roadScores[it] = 0
        }

        for (sample in samples) {
            val fields = listOf(
                "title" to sample.title,
                "text" to sample.text,
                "bigText" to sample.bigText,
                "subText" to sample.subText,
            )
            for ((name, raw) in fields) {
                if (raw.isNullOrBlank()) continue
                if (parseDistance(raw) != null) {
                    distScores[name] = (distScores[name] ?: 0) + 1
                }
                if (parseTurnFromText(raw) != null) {
                    turnScores[name] = (turnScores[name] ?: 0) + 1
                }
                if (cleanRoadCandidate(raw).isNotEmpty()) {
                    roadScores[name] = (roadScores[name] ?: 0) + 1
                }
            }
        }

        val defaultIdx = NavProfile.DEFAULT_FIELD_ORDER.withIndex().associate { it.value to it.index }
        fun ranked(scores: Map<String, Int>, tieOrder: Map<String, Int>): List<String> {
            return scores.keys.sortedWith(
                compareByDescending<String> { scores[it] ?: 0 }
                    .thenBy { tieOrder[it] ?: 99 }
            )
        }
        val roadTie = NavProfile.DEFAULT_ROAD_FIELD_ORDER.withIndex().associate { it.value to it.index }

        val safePkg = packageName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return NavProfile(
            id = "captured_${safePkg}_${versionCode ?: 0L}",
            packageName = packageName,
            displayName = displayName.ifBlank { packageName },
            source = NavProfile.SOURCE_CAPTURED,
            enabled = true,
            minVersionCode = versionCode,
            maxVersionCode = null,
            exactVersionName = null,
            capturedVersionCode = versionCode,
            capturedVersionName = versionName,
            forwardCustomImage = true,
            distanceFields = ranked(distScores, defaultIdx),
            roadFields = ranked(roadScores, roadTie),
            turnFields = ranked(turnScores, defaultIdx),
        )
    }
}
