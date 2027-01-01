package io.github.nitsuya.aa.display.xposed.hook.aa

internal data class CacheFingerprint(
    val aaVersionCode: Long,
    val aaLastUpdateTime: Long,
)

internal object AaDexKitCachePolicy {
    const val SCHEMA_VERSION = 1

    const val KEY_SCHEMA = "meta.schema"
    const val KEY_AA_VERSION_CODE = "meta.aaVersionCode"
    const val KEY_AA_LAST_UPDATE_TIME = "meta.aaLastUpdateTime"

    fun sanitizeProcessSuffix(processName: String): String {
        val raw = if (processName.contains(':')) {
            processName.substringAfterLast(':')
        } else {
            "main"
        }
        val cleaned = raw.replace(Regex("[^A-Za-z0-9_]"), "_")
        return cleaned.ifBlank { "main" }
    }

    fun cacheFileName(processName: String): String {
        return "aadisplay_dexkit_cache_${sanitizeProcessSuffix(processName)}.properties"
    }

    fun isValidCache(entries: Map<String, String>, fingerprint: CacheFingerprint): Boolean {
        return entries[KEY_SCHEMA] == SCHEMA_VERSION.toString() &&
            entries[KEY_AA_VERSION_CODE] == fingerprint.aaVersionCode.toString() &&
            entries[KEY_AA_LAST_UPDATE_TIME] == fingerprint.aaLastUpdateTime.toString()
    }

    fun buildCacheEntries(
        fingerprint: CacheFingerprint,
        symbols: Map<String, String>,
    ): Map<String, String> {
        val result = LinkedHashMap<String, String>(symbols.size + 3)
        result[KEY_SCHEMA] = SCHEMA_VERSION.toString()
        result[KEY_AA_VERSION_CODE] = fingerprint.aaVersionCode.toString()
        result[KEY_AA_LAST_UPDATE_TIME] = fingerprint.aaLastUpdateTime.toString()
        result.putAll(symbols)
        return result
    }
}
