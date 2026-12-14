package io.github.nitsuya.aa.display.nav

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object NavProfileStore {
    private const val TAG = "AADisplay_NavProfileStore"
    private const val ASSET_PROFILES = "nav_profiles.json"
    private const val USER_PROFILES_FILE = "nav_profiles_user.json"
    private const val BUILTIN_OVERRIDES_FILE = "nav_builtin_overrides.json"
    private const val CAPTURED_SAMPLES_FILE = "nav_captured_samples.json"
    private const val MAX_CAPTURED_SAMPLES = 60

    private data class BuiltinOverride(
        val enabled: Boolean?,
        val minVersionCode: Long?,
        val maxVersionCode: Long?,
        val exactVersionName: String?,
    )

    private val lock = Any()
    private var cachedBuiltins: List<NavProfile>? = null
    private var cachedUserProfiles: MutableList<NavProfile>? = null
    private var cachedOverrides: MutableMap<String, BuiltinOverride>? = null
    private var cachedSamples: MutableList<NavCapturedSample>? = null

    fun getAllProfiles(context: Context): List<NavProfile> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val builtins = loadBuiltinsLocked(appCtx)
            val overrides = loadOverridesLocked(appCtx)
            val users = loadUserProfilesLocked(appCtx)
            val mergedBuiltins = builtins.map { base ->
                val ov = overrides[base.id]
                if (ov == null) {
                    base
                } else {
                    base.copy(
                        enabled = ov.enabled ?: base.enabled,
                        minVersionCode = ov.minVersionCode,
                        maxVersionCode = ov.maxVersionCode,
                        exactVersionName = ov.exactVersionName,
                    )
                }
            }
            return mergedBuiltins + users
        }
    }

    fun hasProfileForPackage(context: Context, packageName: String): Boolean {
        return getAllProfiles(context).any { it.packageName == packageName }
    }

    fun resolveProfile(
        context: Context,
        packageName: String,
        versionCode: Long?,
        versionName: String?,
    ): NavProfile? {
        return NavProfileMatcher.selectProfile(
            profiles = getAllProfiles(context),
            packageName = packageName,
            versionCode = versionCode,
            versionName = versionName,
        )
    }

    fun setProfileEnabled(context: Context, profileId: String, enabled: Boolean) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val users = loadUserProfilesLocked(appCtx)
            val userIdx = users.indexOfFirst { it.id == profileId }
            if (userIdx >= 0) {
                users[userIdx] = users[userIdx].copy(enabled = enabled)
                saveUserProfilesLocked(appCtx, users)
                return
            }
            val base = loadBuiltinsLocked(appCtx).firstOrNull { it.id == profileId } ?: return
            val overrides = loadOverridesLocked(appCtx)
            val cur = overrides[profileId]
            overrides[profileId] = BuiltinOverride(
                enabled = enabled,
                minVersionCode = cur?.minVersionCode ?: base.minVersionCode,
                maxVersionCode = cur?.maxVersionCode ?: base.maxVersionCode,
                exactVersionName = cur?.exactVersionName ?: base.exactVersionName,
            )
            saveOverridesLocked(appCtx, overrides)
        }
    }

    fun updateVersionConstraint(
        context: Context,
        profileId: String,
        minVersionCode: Long?,
        maxVersionCode: Long?,
        exactVersionName: String?,
    ) {
        val appCtx = context.applicationContext
        val cleanExact = exactVersionName?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            val users = loadUserProfilesLocked(appCtx)
            val userIdx = users.indexOfFirst { it.id == profileId }
            if (userIdx >= 0) {
                users[userIdx] = users[userIdx].copy(
                    minVersionCode = minVersionCode,
                    maxVersionCode = maxVersionCode,
                    exactVersionName = cleanExact,
                )
                saveUserProfilesLocked(appCtx, users)
                return
            }
            val base = loadBuiltinsLocked(appCtx).firstOrNull { it.id == profileId } ?: return
            val overrides = loadOverridesLocked(appCtx)
            val cur = overrides[profileId]
            overrides[profileId] = BuiltinOverride(
                enabled = cur?.enabled ?: base.enabled,
                minVersionCode = minVersionCode,
                maxVersionCode = maxVersionCode,
                exactVersionName = cleanExact,
            )
            saveOverridesLocked(appCtx, overrides)
        }
    }

    fun resetBuiltinOverride(context: Context, profileId: String) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val overrides = loadOverridesLocked(appCtx)
            if (overrides.remove(profileId) != null) {
                saveOverridesLocked(appCtx, overrides)
            }
        }
    }

    fun upsertUserProfile(context: Context, profile: NavProfile) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val users = loadUserProfilesLocked(appCtx)
            val idx = users.indexOfFirst { it.id == profile.id }
            if (idx >= 0) {
                users[idx] = profile
            } else {
                users.add(profile)
            }
            saveUserProfilesLocked(appCtx, users)
        }
    }

    fun deleteUserProfile(context: Context, profileId: String): Boolean {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val users = loadUserProfilesLocked(appCtx)
            val removed = users.removeAll { it.id == profileId }
            if (removed) {
                saveUserProfilesLocked(appCtx, users)
            }
            return removed
        }
    }

    fun recordSample(context: Context, sample: NavCapturedSample) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val samples = loadSamplesLocked(appCtx)
            val lastForPkg = samples.lastOrNull { it.packageName == sample.packageName }
            if (lastForPkg != null &&
                lastForPkg.title == sample.title &&
                lastForPkg.text == sample.text &&
                lastForPkg.subText == sample.subText &&
                lastForPkg.bigText == sample.bigText &&
                lastForPkg.iconHash == sample.iconHash
            ) {
                return
            }
            samples.add(sample)
            while (samples.size > MAX_CAPTURED_SAMPLES) {
                samples.removeAt(0)
            }
            saveSamplesLocked(appCtx, samples)
        }
    }

    fun getCapturedSamples(context: Context, packageName: String? = null): List<NavCapturedSample> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val all = loadSamplesLocked(appCtx)
            return if (packageName == null) {
                all.toList().reversed()
            } else {
                all.filter { it.packageName == packageName }.reversed()
            }
        }
    }

    fun clearCapturedSamples(context: Context, packageName: String? = null) {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val samples = loadSamplesLocked(appCtx)
            if (packageName == null) {
                samples.clear()
            } else {
                samples.removeAll { it.packageName == packageName }
            }
            saveSamplesLocked(appCtx, samples)
        }
    }

    private fun loadBuiltinsLocked(context: Context): List<NavProfile> {
        cachedBuiltins?.let { return it }
        val parsed = runCatching {
            val raw = context.assets.open(ASSET_PROFILES).bufferedReader().use { it.readText() }
            parseProfileArray(JSONArray(raw), defaultSource = NavProfile.SOURCE_BUILTIN)
        }.onFailure { e ->
            Log.w(TAG, "Failed to load builtin nav_profiles.json", e)
        }.getOrDefault(emptyList())
        cachedBuiltins = parsed
        return parsed
    }

    private fun loadUserProfilesLocked(context: Context): MutableList<NavProfile> {
        cachedUserProfiles?.let { return it }
        val file = File(context.filesDir, USER_PROFILES_FILE)
        val parsed = if (file.exists()) {
            runCatching {
                parseProfileArray(JSONArray(file.readText()), defaultSource = NavProfile.SOURCE_CAPTURED).toMutableList()
            }.onFailure { e ->
                Log.w(TAG, "Failed to read $USER_PROFILES_FILE", e)
            }.getOrDefault(mutableListOf())
        } else {
            mutableListOf()
        }
        cachedUserProfiles = parsed
        return parsed
    }

    private fun saveUserProfilesLocked(context: Context, profiles: List<NavProfile>) {
        val arr = JSONArray()
        profiles.forEach { arr.put(serializeProfile(it)) }
        runCatching {
            File(context.filesDir, USER_PROFILES_FILE).writeText(arr.toString(2))
        }.onFailure { e ->
            Log.w(TAG, "Failed to write $USER_PROFILES_FILE", e)
        }
    }

    private fun loadOverridesLocked(context: Context): MutableMap<String, BuiltinOverride> {
        cachedOverrides?.let { return it }
        val file = File(context.filesDir, BUILTIN_OVERRIDES_FILE)
        val map = LinkedHashMap<String, BuiltinOverride>()
        if (file.exists()) {
            runCatching {
                val root = JSONObject(file.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val obj = root.optJSONObject(id) ?: continue
                    map[id] = BuiltinOverride(
                        enabled = if (obj.has("enabled") && !obj.isNull("enabled")) obj.optBoolean("enabled") else null,
                        minVersionCode = optNullableLong(obj, "minVersionCode"),
                        maxVersionCode = optNullableLong(obj, "maxVersionCode"),
                        exactVersionName = optNullableString(obj, "exactVersionName"),
                    )
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to read $BUILTIN_OVERRIDES_FILE", e)
            }
        }
        cachedOverrides = map
        return map
    }

    private fun saveOverridesLocked(context: Context, overrides: Map<String, BuiltinOverride>) {
        val root = JSONObject()
        overrides.forEach { (id, ov) ->
            val obj = JSONObject().apply {
                if (ov.enabled != null) put("enabled", ov.enabled)
                put("minVersionCode", ov.minVersionCode ?: JSONObject.NULL)
                put("maxVersionCode", ov.maxVersionCode ?: JSONObject.NULL)
                put("exactVersionName", ov.exactVersionName ?: JSONObject.NULL)
            }
            root.put(id, obj)
        }
        runCatching {
            File(context.filesDir, BUILTIN_OVERRIDES_FILE).writeText(root.toString(2))
        }.onFailure { e ->
            Log.w(TAG, "Failed to write $BUILTIN_OVERRIDES_FILE", e)
        }
    }

    private fun loadSamplesLocked(context: Context): MutableList<NavCapturedSample> {
        cachedSamples?.let { return it }
        val file = File(context.filesDir, CAPTURED_SAMPLES_FILE)
        val list = mutableListOf<NavCapturedSample>()
        if (file.exists()) {
            runCatching {
                val arr = JSONArray(file.readText())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    list.add(
                        NavCapturedSample(
                            timestampMs = obj.optLong("timestampMs", 0L),
                            packageName = obj.optString("packageName", ""),
                            versionCode = optNullableLong(obj, "versionCode"),
                            versionName = optNullableString(obj, "versionName"),
                            title = optNullableString(obj, "title"),
                            text = optNullableString(obj, "text"),
                            subText = optNullableString(obj, "subText"),
                            bigText = optNullableString(obj, "bigText"),
                            iconHash = optNullableString(obj, "iconHash"),
                            parsedSummary = optNullableString(obj, "parsedSummary"),
                        )
                    )
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to read $CAPTURED_SAMPLES_FILE", e)
            }
        }
        cachedSamples = list
        return list
    }

    private fun saveSamplesLocked(context: Context, samples: List<NavCapturedSample>) {
        val arr = JSONArray()
        samples.forEach { sample ->
            arr.put(
                JSONObject().apply {
                    put("timestampMs", sample.timestampMs)
                    put("packageName", sample.packageName)
                    put("versionCode", sample.versionCode ?: JSONObject.NULL)
                    put("versionName", sample.versionName ?: JSONObject.NULL)
                    put("title", sample.title ?: JSONObject.NULL)
                    put("text", sample.text ?: JSONObject.NULL)
                    put("subText", sample.subText ?: JSONObject.NULL)
                    put("bigText", sample.bigText ?: JSONObject.NULL)
                    put("iconHash", sample.iconHash ?: JSONObject.NULL)
                    put("parsedSummary", sample.parsedSummary ?: JSONObject.NULL)
                }
            )
        }
        runCatching {
            File(context.filesDir, CAPTURED_SAMPLES_FILE).writeText(arr.toString(2))
        }.onFailure { e ->
            Log.w(TAG, "Failed to write $CAPTURED_SAMPLES_FILE", e)
        }
    }

    private fun parseProfileArray(arr: JSONArray, defaultSource: String): List<NavProfile> {
        val result = mutableListOf<NavProfile>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id", "").trim()
            val pkg = obj.optString("packageName", "").trim()
            if (id.isEmpty() || pkg.isEmpty()) continue
            val rules = mutableListOf<NavKeywordRule>()
            obj.optJSONArray("keywordRules")?.let { rArr ->
                for (j in 0 until rArr.length()) {
                    val r = rArr.optJSONObject(j) ?: continue
                    val kw = r.optString("keyword", "").trim()
                    if (kw.isNotEmpty()) {
                        rules.add(
                            NavKeywordRule(
                                keyword = kw,
                                type = NavTurnType.fromName(r.optString("type")),
                                side = NavTurnSide.fromName(r.optString("side")),
                            )
                        )
                    }
                }
            }
            val iconMap = LinkedHashMap<String, NavTurnSpec>()
            obj.optJSONObject("iconHashMap")?.let { hObj ->
                val keys = hObj.keys()
                while (keys.hasNext()) {
                    val hash = keys.next()
                    val specObj = hObj.optJSONObject(hash) ?: continue
                    iconMap[hash] = NavTurnSpec(
                        type = NavTurnType.fromName(specObj.optString("type")),
                        side = NavTurnSide.fromName(specObj.optString("side")),
                    )
                }
            }
            result.add(
                NavProfile(
                    id = id,
                    packageName = pkg,
                    displayName = obj.optString("displayName", pkg),
                    source = obj.optString("source", defaultSource),
                    enabled = obj.optBoolean("enabled", true),
                    minVersionCode = optNullableLong(obj, "minVersionCode"),
                    maxVersionCode = optNullableLong(obj, "maxVersionCode"),
                    exactVersionName = optNullableString(obj, "exactVersionName"),
                    capturedVersionCode = optNullableLong(obj, "capturedVersionCode"),
                    capturedVersionName = optNullableString(obj, "capturedVersionName"),
                    forwardCustomImage = obj.optBoolean("forwardCustomImage", true),
                    distanceFields = optStringList(obj.optJSONArray("distanceFields"), NavProfile.DEFAULT_FIELD_ORDER),
                    roadFields = optStringList(obj.optJSONArray("roadFields"), NavProfile.DEFAULT_ROAD_FIELD_ORDER),
                    turnFields = optStringList(obj.optJSONArray("turnFields"), NavProfile.DEFAULT_FIELD_ORDER),
                    keywordRules = rules,
                    iconHashMap = iconMap,
                )
            )
        }
        return result
    }

    private fun serializeProfile(profile: NavProfile): JSONObject {
        return JSONObject().apply {
            put("id", profile.id)
            put("packageName", profile.packageName)
            put("displayName", profile.displayName)
            put("source", profile.source)
            put("enabled", profile.enabled)
            put("minVersionCode", profile.minVersionCode ?: JSONObject.NULL)
            put("maxVersionCode", profile.maxVersionCode ?: JSONObject.NULL)
            put("exactVersionName", profile.exactVersionName ?: JSONObject.NULL)
            put("capturedVersionCode", profile.capturedVersionCode ?: JSONObject.NULL)
            put("capturedVersionName", profile.capturedVersionName ?: JSONObject.NULL)
            put("forwardCustomImage", profile.forwardCustomImage)
            put("distanceFields", JSONArray(profile.distanceFields))
            put("roadFields", JSONArray(profile.roadFields))
            put("turnFields", JSONArray(profile.turnFields))
            put(
                "keywordRules",
                JSONArray().apply {
                    profile.keywordRules.forEach { rule ->
                        put(
                            JSONObject().apply {
                                put("keyword", rule.keyword)
                                put("type", rule.type.name)
                                put("side", rule.side.name)
                            }
                        )
                    }
                }
            )
            put(
                "iconHashMap",
                JSONObject().apply {
                    profile.iconHashMap.forEach { (hash, spec) ->
                        put(
                            hash,
                            JSONObject().apply {
                                put("type", spec.type.name)
                                put("side", spec.side.name)
                            }
                        )
                    }
                }
            )
        }
    }

    private fun optNullableLong(obj: JSONObject, key: String): Long? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optLong(key)
    }

    private fun optNullableString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key).takeIf { it.isNotBlank() }
    }

    private fun optStringList(arr: JSONArray?, fallback: List<String>): List<String> {
        if (arr == null || arr.length() == 0) return fallback
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            arr.optString(i).takeIf { it.isNotBlank() }?.let { list.add(it) }
        }
        return if (list.isEmpty()) fallback else list
    }
}
