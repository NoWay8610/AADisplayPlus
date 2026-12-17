package io.github.nitsuya.aa.display.nav

data class NavExportDeviceInfo(
    val manufacturer: String,
    val model: String,
    val androidRelease: String,
    val sdkInt: Int,
    val appVersionName: String?,
    val appVersionCode: Long?,
    val aaVersionName: String?,
    val aaVersionCode: Long?,
)

data class NavImportResult(
    val importedProfiles: List<NavProfile>,
    val skippedExcludedCount: Int = 0,
    val invalidCount: Int = 0,
    val errorMessage: String? = null,
)

object NavProfileTransfer {

    const val EXPORT_SCHEMA_VERSION = 1

    fun buildExportJson(
        exportedAtIso: String,
        device: NavExportDeviceInfo,
        profiles: List<NavProfile>,
        samples: List<NavCapturedSample>,
        iconPreviews: Map<String, String>,
    ): String {
        val root = linkedMapOf<String, Any?>(
            "schemaVersion" to EXPORT_SCHEMA_VERSION,
            "exportedAt" to exportedAtIso,
            "device" to linkedMapOf<String, Any?>(
                "manufacturer" to device.manufacturer,
                "model" to device.model,
                "androidRelease" to device.androidRelease,
                "sdkInt" to device.sdkInt,
                "appVersionName" to device.appVersionName,
                "appVersionCode" to device.appVersionCode,
                "aaVersionName" to device.aaVersionName,
                "aaVersionCode" to device.aaVersionCode,
            ),
            "excludedPackages" to NavExcludedPackages.PACKAGES.toList().sorted(),
            "profiles" to profiles
                .filterNot { NavExcludedPackages.isExcluded(it.packageName) }
                .map { serializeProfile(it) },
            "samples" to samples
                .filterNot { NavExcludedPackages.isExcluded(it.packageName) }
                .map { serializeSample(it) },
            "iconPreviews" to LinkedHashMap<String, Any?>(iconPreviews.size).apply {
                iconPreviews.forEach { (hash, b64) ->
                    if (hash.isNotBlank() && b64.isNotBlank()) {
                        put(hash, b64)
                    }
                }
            },
        )
        return toPrettyJson(root)
    }

    fun parseImportJson(rawJson: String): NavImportResult {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return NavImportResult(
                importedProfiles = emptyList(),
                errorMessage = "Empty JSON input",
            )
        }
        val parsed = runCatching { parseJsonValue(trimmed) }.getOrElse { e ->
            return NavImportResult(
                importedProfiles = emptyList(),
                errorMessage = e.message ?: "Invalid JSON syntax",
            )
        }

        val rawItems: List<Any?> = when (parsed) {
            is List<*> -> parsed
            is Map<*, *> -> {
                val bundleProfiles = parsed["profiles"]
                when {
                    bundleProfiles is List<*> -> bundleProfiles
                    parsed.containsKey("profiles") -> {
                        return NavImportResult(
                            importedProfiles = emptyList(),
                            errorMessage = "'profiles' must be a JSON array",
                        )
                    }
                    else -> listOf(parsed)
                }
            }
            else -> {
                return NavImportResult(
                    importedProfiles = emptyList(),
                    errorMessage = "JSON root must be an object or array",
                )
            }
        }

        val imported = mutableListOf<NavProfile>()
        var skippedExcluded = 0
        var invalidCount = 0

        for (item in rawItems) {
            val map = asStringMap(item)
            if (map == null) {
                invalidCount++
                continue
            }
            val pkg = optNullableString(map, "packageName")?.trim()
            if (pkg.isNullOrEmpty()) {
                invalidCount++
                continue
            }
            if (NavExcludedPackages.isExcluded(pkg)) {
                skippedExcluded++
                continue
            }
            val profile = parseSingleProfile(
                obj = map,
                defaultSource = NavProfile.SOURCE_CAPTURED,
                allowMissingId = true,
                forceSource = NavProfile.SOURCE_CAPTURED,
            )
            if (profile == null) {
                invalidCount++
            } else {
                imported.add(profile)
            }
        }

        val errorMsg = if (imported.isEmpty() && skippedExcluded == 0) {
            "No valid navigation profiles found"
        } else {
            null
        }
        return NavImportResult(
            importedProfiles = imported,
            skippedExcludedCount = skippedExcluded,
            invalidCount = invalidCount,
            errorMessage = errorMsg,
        )
    }

    fun serializeProfile(profile: NavProfile): Map<String, Any?> {
        return linkedMapOf(
            "id" to profile.id,
            "packageName" to profile.packageName,
            "displayName" to profile.displayName,
            "source" to profile.source,
            "enabled" to profile.enabled,
            "minVersionCode" to profile.minVersionCode,
            "maxVersionCode" to profile.maxVersionCode,
            "exactVersionName" to profile.exactVersionName,
            "capturedVersionCode" to profile.capturedVersionCode,
            "capturedVersionName" to profile.capturedVersionName,
            "forwardCustomImage" to profile.forwardCustomImage,
            "distanceFields" to profile.distanceFields,
            "roadFields" to profile.roadFields,
            "turnFields" to profile.turnFields,
            "keywordRules" to profile.keywordRules.map { rule ->
                linkedMapOf(
                    "keyword" to rule.keyword,
                    "type" to rule.type.name,
                    "side" to rule.side.name,
                )
            },
            "iconHashMap" to LinkedHashMap<String, Any?>(profile.iconHashMap.size).apply {
                profile.iconHashMap.forEach { (hash, spec) ->
                    put(
                        hash,
                        linkedMapOf(
                            "type" to spec.type.name,
                            "side" to spec.side.name,
                        ),
                    )
                }
            },
        )
    }

    fun parseProfileArrayJson(rawJson: String, defaultSource: String): List<NavProfile> {
        val root = parseJsonValue(rawJson)
        val arr = root as? List<*> ?: return emptyList()
        return parseProfileList(arr, defaultSource)
    }

    fun parseProfileList(arr: List<*>, defaultSource: String): List<NavProfile> {
        val result = mutableListOf<NavProfile>()
        for (item in arr) {
            val map = asStringMap(item) ?: continue
            parseSingleProfile(map, defaultSource = defaultSource)?.let { result.add(it) }
        }
        return result
    }

    fun parseSingleProfile(
        obj: Map<String, Any?>,
        defaultSource: String,
        allowMissingId: Boolean = false,
        forceSource: String? = null,
    ): NavProfile? {
        val pkg = optNullableString(obj, "packageName")?.trim() ?: return null
        var id = optNullableString(obj, "id")?.trim().orEmpty()
        val capturedVersionCode = optNullableLong(obj, "capturedVersionCode")
        val minVersionCode = optNullableLong(obj, "minVersionCode")
        if (id.isEmpty()) {
            if (!allowMissingId) return null
            val safePkg = pkg.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val ver = capturedVersionCode ?: minVersionCode ?: 0L
            id = "imported_${safePkg}_$ver"
        }

        val rules = mutableListOf<NavKeywordRule>()
        val rawRules = obj["keywordRules"] as? List<*>
        rawRules?.forEach { rItem ->
            val rMap = asStringMap(rItem) ?: return@forEach
            val kw = optNullableString(rMap, "keyword")?.trim()
            if (!kw.isNullOrEmpty()) {
                rules.add(
                    NavKeywordRule(
                        keyword = kw,
                        type = NavTurnType.fromName(optNullableString(rMap, "type")),
                        side = NavTurnSide.fromName(optNullableString(rMap, "side")),
                    )
                )
            }
        }

        val iconMap = LinkedHashMap<String, NavTurnSpec>()
        val rawIconMap = asStringMap(obj["iconHashMap"])
        rawIconMap?.forEach { (hash, specVal) ->
            val normHash = hash.trim().lowercase()
            val specMap = asStringMap(specVal) ?: return@forEach
            if (normHash.isNotEmpty()) {
                iconMap[normHash] = NavTurnSpec(
                    type = NavTurnType.fromName(optNullableString(specMap, "type")),
                    side = NavTurnSide.fromName(optNullableString(specMap, "side")),
                )
            }
        }

        val source = forceSource ?: optNullableString(obj, "source") ?: defaultSource
        return NavProfile(
            id = id,
            packageName = pkg,
            displayName = optNullableString(obj, "displayName") ?: pkg,
            source = source,
            enabled = optBoolean(obj, "enabled", true),
            minVersionCode = minVersionCode,
            maxVersionCode = optNullableLong(obj, "maxVersionCode"),
            exactVersionName = optNullableString(obj, "exactVersionName"),
            capturedVersionCode = capturedVersionCode,
            capturedVersionName = optNullableString(obj, "capturedVersionName"),
            forwardCustomImage = optBoolean(obj, "forwardCustomImage", true),
            distanceFields = optStringList(obj["distanceFields"] as? List<*>, NavProfile.DEFAULT_FIELD_ORDER),
            roadFields = optStringList(obj["roadFields"] as? List<*>, NavProfile.DEFAULT_ROAD_FIELD_ORDER),
            turnFields = optStringList(obj["turnFields"] as? List<*>, NavProfile.DEFAULT_FIELD_ORDER),
            keywordRules = rules,
            iconHashMap = iconMap,
        )
    }

    fun serializeSample(sample: NavCapturedSample): Map<String, Any?> {
        return linkedMapOf(
            "timestampMs" to sample.timestampMs,
            "packageName" to sample.packageName,
            "versionCode" to sample.versionCode,
            "versionName" to sample.versionName,
            "title" to sample.title,
            "text" to sample.text,
            "subText" to sample.subText,
            "bigText" to sample.bigText,
            "iconHash" to sample.iconHash,
            "parsedSummary" to sample.parsedSummary,
            "source" to sample.source,
            "visualTurnType" to sample.visualTurnType,
            "visualTurnSide" to sample.visualTurnSide,
            "matchedBy" to sample.matchedBy,
            "parsedTurnType" to sample.parsedTurnType,
            "parsedTurnSide" to sample.parsedTurnSide,
            "parsedDistanceMeters" to sample.parsedDistanceMeters,
            "parsedRoadName" to sample.parsedRoadName,
            "bannerBounds" to sample.bannerBounds,
            "arrowSplitRatio" to sample.arrowSplitRatio,
        )
    }

    fun parseSampleListJson(rawJson: String): List<NavCapturedSample> {
        val root = parseJsonValue(rawJson)
        val arr = root as? List<*> ?: return emptyList()
        val list = mutableListOf<NavCapturedSample>()
        for (item in arr) {
            val map = asStringMap(item) ?: continue
            list.add(
                NavCapturedSample(
                    timestampMs = optNullableLong(map, "timestampMs") ?: 0L,
                    packageName = optNullableString(map, "packageName").orEmpty(),
                    versionCode = optNullableLong(map, "versionCode"),
                    versionName = optNullableString(map, "versionName"),
                    title = optNullableString(map, "title"),
                    text = optNullableString(map, "text"),
                    subText = optNullableString(map, "subText"),
                    bigText = optNullableString(map, "bigText"),
                    iconHash = optNullableString(map, "iconHash"),
                    parsedSummary = optNullableString(map, "parsedSummary"),
                    source = optNullableString(map, "source"),
                    visualTurnType = optNullableString(map, "visualTurnType"),
                    visualTurnSide = optNullableString(map, "visualTurnSide"),
                    matchedBy = optNullableString(map, "matchedBy"),
                    parsedTurnType = optNullableString(map, "parsedTurnType"),
                    parsedTurnSide = optNullableString(map, "parsedTurnSide"),
                    parsedDistanceMeters = optNullableInt(map, "parsedDistanceMeters"),
                    parsedRoadName = optNullableString(map, "parsedRoadName"),
                    bannerBounds = optNullableString(map, "bannerBounds"),
                    arrowSplitRatio = optNullableFloat(map, "arrowSplitRatio"),
                )
            )
        }
        return list
    }

    fun parseStringMapJson(rawJson: String): MutableMap<String, String> {
        val root = parseJsonValue(rawJson)
        val map = asStringMap(root) ?: return LinkedHashMap()
        val out = LinkedHashMap<String, String>(map.size)
        map.forEach { (k, v) ->
            val str = v as? String
            if (k.isNotBlank() && !str.isNullOrBlank()) {
                out[k] = str
            }
        }
        return out
    }

    fun asStringMap(value: Any?): Map<String, Any?>? {
        val raw = value as? Map<*, *> ?: return null
        val out = LinkedHashMap<String, Any?>(raw.size)
        raw.forEach { (k, v) ->
            if (k is String) out[k] = v
        }
        return out
    }

    fun optNullableLong(obj: Map<String, Any?>, key: String): Long? {
        val v = obj[key] ?: return null
        return when (v) {
            is Number -> v.toLong()
            is String -> v.trim().toLongOrNull()
            else -> null
        }
    }

    fun optNullableInt(obj: Map<String, Any?>, key: String): Int? {
        val v = obj[key] ?: return null
        return when (v) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    fun optNullableFloat(obj: Map<String, Any?>, key: String): Float? {
        val v = obj[key] ?: return null
        return when (v) {
            is Number -> v.toFloat().takeIf { it.isFinite() }
            is String -> v.trim().toFloatOrNull()?.takeIf { it.isFinite() }
            else -> null
        }
    }

    fun optNullableString(obj: Map<String, Any?>, key: String): String? {
        val v = obj[key] as? String ?: return null
        return v.takeIf { it.isNotBlank() }
    }

    fun optBoolean(obj: Map<String, Any?>, key: String, fallback: Boolean): Boolean {
        return when (val v = obj[key]) {
            is Boolean -> v
            is String -> v.toBooleanStrictOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun optStringList(arr: List<*>?, fallback: List<String>): List<String> {
        if (arr.isNullOrEmpty()) return fallback
        val list = mutableListOf<String>()
        for (item in arr) {
            val s = item as? String
            if (!s.isNullOrBlank()) list.add(s)
        }
        return if (list.isEmpty()) fallback else list
    }

    fun parseJsonValue(raw: String): Any? {
        return JsonReader(raw).parseRoot()
    }

    fun toPrettyJson(value: Any?, indentStep: Int = 2): String {
        val sb = StringBuilder()
        appendJson(sb, value, depth = 0, indentStep = indentStep)
        return sb.toString()
    }

    private fun appendJson(sb: StringBuilder, value: Any?, depth: Int, indentStep: Int) {
        when (value) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Number -> {
                if (value is Double && !value.isFinite()) {
                    sb.append("null")
                } else if (value is Float && !value.isFinite()) {
                    sb.append("null")
                } else {
                    sb.append(value.toString())
                }
            }
            is String -> appendEscapedString(sb, value)
            is Map<*, *> -> {
                if (value.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append("{\n")
                var first = true
                val childIndent = " ".repeat((depth + 1) * indentStep)
                value.forEach { (k, v) ->
                    if (!first) sb.append(",\n")
                    first = false
                    sb.append(childIndent)
                    appendEscapedString(sb, k?.toString().orEmpty())
                    sb.append(": ")
                    appendJson(sb, v, depth + 1, indentStep)
                }
                sb.append('\n')
                sb.append(" ".repeat(depth * indentStep))
                sb.append('}')
            }
            is Iterable<*> -> {
                val items = value.toList()
                if (items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append("[\n")
                val childIndent = " ".repeat((depth + 1) * indentStep)
                items.forEachIndexed { idx, item ->
                    if (idx > 0) sb.append(",\n")
                    sb.append(childIndent)
                    appendJson(sb, item, depth + 1, indentStep)
                }
                sb.append('\n')
                sb.append(" ".repeat(depth * indentStep))
                sb.append(']')
            }
            else -> appendEscapedString(sb, value.toString())
        }
    }

    private fun appendEscapedString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u")
                        sb.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    private class JsonReader(private val input: String) {
        private var pos = 0

        fun parseRoot(): Any? {
            skipWhitespace()
            val value = readValue()
            skipWhitespace()
            if (pos < input.length) {
                throw IllegalArgumentException("Unexpected trailing character at index $pos")
            }
            return value
        }

        private fun readValue(): Any? {
            skipWhitespace()
            if (pos >= input.length) {
                throw IllegalArgumentException("Unexpected end of JSON")
            }
            return when (val ch = input[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> throw IllegalArgumentException("Unexpected character '$ch' at index $pos")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = LinkedHashMap<String, Any?>()
            if (pos < input.length && input[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (pos >= input.length || input[pos] != '"') {
                    throw IllegalArgumentException("Expected object key string at index $pos")
                }
                val key = readString()
                skipWhitespace()
                if (pos >= input.length || input[pos] != ':') {
                    throw IllegalArgumentException("Expected ':' after key at index $pos")
                }
                pos++
                val value = readValue()
                map[key] = value
                skipWhitespace()
                if (pos >= input.length) {
                    throw IllegalArgumentException("Unterminated JSON object")
                }
                when (input[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw IllegalArgumentException("Expected ',' or '}' at index $pos")
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<Any?>()
            if (pos < input.length && input[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(readValue())
                skipWhitespace()
                if (pos >= input.length) {
                    throw IllegalArgumentException("Unterminated JSON array")
                }
                when (input[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw IllegalArgumentException("Expected ',' or ']' at index $pos")
                }
            }
        }

        private fun readString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < input.length) {
                val ch = input[pos++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= input.length) {
                            throw IllegalArgumentException("Unterminated escape sequence")
                        }
                        when (val esc = input[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > input.length) {
                                    throw IllegalArgumentException("Incomplete unicode escape at index $pos")
                                }
                                val hex = input.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                    ?: throw IllegalArgumentException("Invalid unicode escape '\\u$hex'")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("Invalid escape '\\$esc'")
                        }
                    }
                    else -> {
                        if (ch.code < 0x20) {
                            throw IllegalArgumentException("Unescaped control character in string at index ${pos - 1}")
                        }
                        sb.append(ch)
                    }
                }
            }
            throw IllegalArgumentException("Unterminated JSON string")
        }

        private fun readLiteral(literal: String, value: Any?): Any? {
            if (!input.startsWith(literal, pos)) {
                throw IllegalArgumentException("Invalid token at index $pos")
            }
            pos += literal.length
            return value
        }

        private fun readNumber(): Number {
            val start = pos
            if (input[pos] == '-') pos++
            if (pos >= input.length || input[pos] !in '0'..'9') {
                throw IllegalArgumentException("Invalid number at index $start")
            }
            if (input[pos] == '0') {
                pos++
            } else {
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            var isFloat = false
            if (pos < input.length && input[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= input.length || input[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid fraction in number at index $start")
                }
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            if (pos < input.length && (input[pos] == 'e' || input[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < input.length && (input[pos] == '+' || input[pos] == '-')) pos++
                if (pos >= input.length || input[pos] !in '0'..'9') {
                    throw IllegalArgumentException("Invalid exponent in number at index $start")
                }
                while (pos < input.length && input[pos] in '0'..'9') pos++
            }
            val token = input.substring(start, pos)
            return if (!isFloat) {
                token.toLongOrNull() ?: token.toDouble()
            } else {
                token.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid number '$token'")
            }
        }

        private fun skipWhitespace() {
            while (pos < input.length) {
                when (input[pos]) {
                    ' ', '\t', '\r', '\n' -> pos++
                    else -> return
                }
            }
        }
    }
}
