package io.github.nitsuya.aa.display.nav

object NavProfileMatcher {

    fun matchesVersion(
        profile: NavProfile,
        versionCode: Long?,
        versionName: String?,
    ): Boolean {
        val exact = profile.exactVersionName?.trim()?.takeIf { it.isNotEmpty() }
        if (exact != null) {
            if (versionName.isNullOrBlank() || !versionName.equals(exact, ignoreCase = false)) {
                return false
            }
        }
        val min = profile.minVersionCode
        val max = profile.maxVersionCode
        if (min != null || max != null) {
            if (versionCode == null) return false
            if (min != null && versionCode < min) return false
            if (max != null && versionCode > max) return false
        }
        return true
    }

    fun selectProfile(
        profiles: List<NavProfile>,
        packageName: String,
        versionCode: Long?,
        versionName: String?,
    ): NavProfile? {
        return profiles
            .asSequence()
            .filter { it.enabled && it.packageName == packageName }
            .filter { matchesVersion(it, versionCode, versionName) }
            .sortedWith(
                compareBy<NavProfile>(
                    { if (it.source != NavProfile.SOURCE_BUILTIN) 0 else 1 },
                    { if (!it.exactVersionName.isNullOrBlank()) 0 else 1 },
                    { specificityTier(it) },
                    { rangeSpan(it) },
                    { it.id },
                )
            )
            .firstOrNull()
    }

    private fun specificityTier(profile: NavProfile): Int {
        val hasMin = profile.minVersionCode != null
        val hasMax = profile.maxVersionCode != null
        return when {
            hasMin && hasMax -> 0
            hasMin || hasMax -> 1
            else -> 2
        }
    }

    private fun rangeSpan(profile: NavProfile): Long {
        val min = profile.minVersionCode
        val max = profile.maxVersionCode
        if (min != null && max != null && max >= min) {
            return max - min
        }
        return Long.MAX_VALUE
    }

    fun formatVersionScope(profile: NavProfile): String {
        val exact = profile.exactVersionName?.trim()?.takeIf { it.isNotEmpty() }
        if (exact != null) {
            return "v$exact 限定"
        }
        val min = profile.minVersionCode
        val max = profile.maxVersionCode
        return when {
            min != null && max != null -> "code $min〜$max"
            min != null -> "code $min〜"
            max != null -> "〜code $max"
            else -> "全バージョン"
        }
    }
}
