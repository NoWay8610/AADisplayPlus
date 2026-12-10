package io.github.nitsuya.aa.display.xposed.hook.aa

object NavAllowlistPolicy {
    private val KNOWN_NAV_ANCHORS = setOf(
        "com.google.android.apps.maps",
        "com.waze",
        "com.google.android.apps.gmm",
    )

    fun appendPackageIfAllowlist(rawValue: String?, packageName: String): String? {
        if (rawValue.isNullOrBlank() || packageName.isBlank()) {
            return null
        }
        val parsedPackages = rawValue
            .split(",")
            .mapNotNull { token ->
                token.trim()
                    .substringBefore(":")
                    .trim()
                    .takeIf { it.isNotEmpty() }
            }
            .toSet()

        if (parsedPackages.none { it in KNOWN_NAV_ANCHORS }) {
            return null
        }
        if (packageName in parsedPackages) {
            return null
        }
        return "$rawValue,$packageName"
    }
}
