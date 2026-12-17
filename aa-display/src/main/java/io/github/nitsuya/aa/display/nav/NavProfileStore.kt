package io.github.nitsuya.aa.display.nav

import android.content.Context
import android.os.Build
import android.util.Log
import io.github.nitsuya.aa.display.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NavProfileStore {
    private const val TAG = "AADisplay_NavProfileStore"
    private const val ASSET_PROFILES = "nav_profiles.json"
    private const val USER_PROFILES_FILE = "nav_profiles_user.json"
    private const val BUILTIN_OVERRIDES_FILE = "nav_builtin_overrides.json"
    private const val CAPTURED_SAMPLES_FILE = "nav_captured_samples.json"
    private const val ICON_PREVIEWS_FILE = "nav_captured_icon_previews.json"
    private const val MAX_CAPTURED_SAMPLES = 60
    private const val MAX_ICON_PREVIEWS = 64
    private const val AA_PACKAGE = "com.google.android.projection.gearhead"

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
    private var cachedIconPreviews: MutableMap<String, String>? = null

    fun getAllProfiles(context: Context): List<NavProfile> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            val builtins = loadBuiltinsLocked(appCtx)
            val overrides = loadOverridesLocked(appCtx)
            val users = loadUserProfilesLocked(appCtx)
            val mergedBuiltins = builtins
                .filterNot { NavExcludedPackages.isExcluded(it.packageName) }
                .map { base ->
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
            val filteredUsers = users.filterNot { NavExcludedPackages.isExcluded(it.packageName) }
            return mergedBuiltins + filteredUsers
        }
    }

    fun hasProfileForPackage(context: Context, packageName: String): Boolean {
        if (NavExcludedPackages.isExcluded(packageName)) return false
        return getAllProfiles(context).any { it.packageName == packageName }
    }

    fun resolveProfile(
        context: Context,
        packageName: String,
        versionCode: Long?,
        versionName: String?,
    ): NavProfile? {
        if (NavExcludedPackages.isExcluded(packageName)) return null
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
        if (NavExcludedPackages.isExcluded(profile.packageName)) return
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
        if (NavExcludedPackages.isExcluded(sample.packageName)) return
        val appCtx = context.applicationContext
        synchronized(lock) {
            val samples = loadSamplesLocked(appCtx)
            val lastForPkg = samples.lastOrNull { it.packageName == sample.packageName }
            if (lastForPkg != null &&
                lastForPkg.title == sample.title &&
                lastForPkg.text == sample.text &&
                lastForPkg.subText == sample.subText &&
                lastForPkg.bigText == sample.bigText &&
                lastForPkg.iconHash == sample.iconHash &&
                lastForPkg.source == sample.source &&
                lastForPkg.matchedBy == sample.matchedBy &&
                lastForPkg.parsedTurnType == sample.parsedTurnType &&
                lastForPkg.parsedTurnSide == sample.parsedTurnSide &&
                lastForPkg.parsedDistanceMeters == sample.parsedDistanceMeters &&
                lastForPkg.parsedRoadName == sample.parsedRoadName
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
                .filterNot { NavExcludedPackages.isExcluded(it.packageName) }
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
            val previews = loadIconPreviewsLocked(appCtx)
            if (packageName == null) {
                samples.clear()
                if (previews.isNotEmpty()) {
                    previews.clear()
                    saveIconPreviewsLocked(appCtx, previews)
                }
            } else {
                samples.removeAll { it.packageName == packageName }
                val referencedHashes = samples.mapNotNull { it.iconHash }.toSet()
                val removedPreview = previews.keys.removeAll { it !in referencedHashes }
                if (removedPreview) {
                    saveIconPreviewsLocked(appCtx, previews)
                }
            }
            saveSamplesLocked(appCtx, samples)
        }
    }

    fun recordIconPreview(context: Context, iconHash: String, pngBase64: String) {
        val normHash = iconHash.trim().lowercase()
        val cleanBase64 = pngBase64.trim()
        if (normHash.isEmpty() || cleanBase64.isEmpty()) return
        val appCtx = context.applicationContext
        synchronized(lock) {
            val previews = loadIconPreviewsLocked(appCtx)
            if (previews[normHash] == cleanBase64) return
            previews.remove(normHash)
            previews[normHash] = cleanBase64
            while (previews.size > MAX_ICON_PREVIEWS) {
                val oldestKey = previews.keys.firstOrNull() ?: break
                previews.remove(oldestKey)
            }
            saveIconPreviewsLocked(appCtx, previews)
        }
    }

    fun getIconPreviews(context: Context): Map<String, String> {
        val appCtx = context.applicationContext
        synchronized(lock) {
            return LinkedHashMap(loadIconPreviewsLocked(appCtx))
        }
    }

    fun buildExportBundleJson(context: Context): String {
        val appCtx = context.applicationContext
        val aaInfo = runCatching {
            appCtx.packageManager.getPackageInfo(AA_PACKAGE, 0)
        }.getOrNull()
        val deviceInfo = NavExportDeviceInfo(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            sdkInt = Build.VERSION.SDK_INT,
            appVersionName = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE.toLong(),
            aaVersionName = aaInfo?.versionName,
            aaVersionCode = aaInfo?.longVersionCode,
        )
        val exportedAtIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US).format(Date())
        return NavProfileTransfer.buildExportJson(
            exportedAtIso = exportedAtIso,
            device = deviceInfo,
            profiles = getAllProfiles(appCtx),
            samples = getCapturedSamples(appCtx),
            iconPreviews = getIconPreviews(appCtx),
        )
    }

    fun importProfilesFromJson(context: Context, rawJson: String): NavImportResult {
        val result = NavProfileTransfer.parseImportJson(rawJson)
        result.importedProfiles.forEach { profile ->
            upsertUserProfile(context, profile)
        }
        return result
    }

    private fun loadBuiltinsLocked(context: Context): List<NavProfile> {
        cachedBuiltins?.let { return it }
        val parsed = runCatching {
            val raw = context.assets.open(ASSET_PROFILES).bufferedReader().use { it.readText() }
            NavProfileTransfer.parseProfileArrayJson(raw, defaultSource = NavProfile.SOURCE_BUILTIN)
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
                NavProfileTransfer.parseProfileArrayJson(
                    file.readText(),
                    defaultSource = NavProfile.SOURCE_CAPTURED,
                ).toMutableList()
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
        val serialized = profiles.map { NavProfileTransfer.serializeProfile(it) }
        runCatching {
            File(context.filesDir, USER_PROFILES_FILE).writeText(NavProfileTransfer.toPrettyJson(serialized))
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
                val root = NavProfileTransfer.asStringMap(NavProfileTransfer.parseJsonValue(file.readText()))
                root?.forEach { (id, rawObj) ->
                    val obj = NavProfileTransfer.asStringMap(rawObj) ?: return@forEach
                    val enabled = if (obj.containsKey("enabled") && obj["enabled"] != null) {
                        NavProfileTransfer.optBoolean(obj, "enabled", true)
                    } else {
                        null
                    }
                    map[id] = BuiltinOverride(
                        enabled = enabled,
                        minVersionCode = NavProfileTransfer.optNullableLong(obj, "minVersionCode"),
                        maxVersionCode = NavProfileTransfer.optNullableLong(obj, "maxVersionCode"),
                        exactVersionName = NavProfileTransfer.optNullableString(obj, "exactVersionName"),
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
        val root = LinkedHashMap<String, Any?>(overrides.size)
        overrides.forEach { (id, ov) ->
            val obj = linkedMapOf<String, Any?>(
                "minVersionCode" to ov.minVersionCode,
                "maxVersionCode" to ov.maxVersionCode,
                "exactVersionName" to ov.exactVersionName,
            )
            if (ov.enabled != null) {
                obj["enabled"] = ov.enabled
            }
            root[id] = obj
        }
        runCatching {
            File(context.filesDir, BUILTIN_OVERRIDES_FILE).writeText(NavProfileTransfer.toPrettyJson(root))
        }.onFailure { e ->
            Log.w(TAG, "Failed to write $BUILTIN_OVERRIDES_FILE", e)
        }
    }

    private fun loadSamplesLocked(context: Context): MutableList<NavCapturedSample> {
        cachedSamples?.let { return it }
        val file = File(context.filesDir, CAPTURED_SAMPLES_FILE)
        val list = if (file.exists()) {
            runCatching {
                NavProfileTransfer.parseSampleListJson(file.readText()).toMutableList()
            }.onFailure { e ->
                Log.w(TAG, "Failed to read $CAPTURED_SAMPLES_FILE", e)
            }.getOrDefault(mutableListOf())
        } else {
            mutableListOf()
        }
        cachedSamples = list
        return list
    }

    private fun saveSamplesLocked(context: Context, samples: List<NavCapturedSample>) {
        val serialized = samples.map { NavProfileTransfer.serializeSample(it) }
        runCatching {
            File(context.filesDir, CAPTURED_SAMPLES_FILE).writeText(NavProfileTransfer.toPrettyJson(serialized))
        }.onFailure { e ->
            Log.w(TAG, "Failed to write $CAPTURED_SAMPLES_FILE", e)
        }
    }

    private fun loadIconPreviewsLocked(context: Context): MutableMap<String, String> {
        cachedIconPreviews?.let { return it }
        val file = File(context.filesDir, ICON_PREVIEWS_FILE)
        val map = if (file.exists()) {
            runCatching {
                NavProfileTransfer.parseStringMapJson(file.readText())
            }.onFailure { e ->
                Log.w(TAG, "Failed to read $ICON_PREVIEWS_FILE", e)
            }.getOrDefault(LinkedHashMap())
        } else {
            LinkedHashMap()
        }
        cachedIconPreviews = map
        return map
    }

    private fun saveIconPreviewsLocked(context: Context, previews: Map<String, String>) {
        runCatching {
            File(context.filesDir, ICON_PREVIEWS_FILE).writeText(NavProfileTransfer.toPrettyJson(previews))
        }.onFailure { e ->
            Log.w(TAG, "Failed to write $ICON_PREVIEWS_FILE", e)
        }
    }
}
