package io.github.nitsuya.aa.display.util

object BuiltinLauncherPolicy {
    const val BUILTIN_LAUNCHER_VALUE = "__builtin_launcher__"

    fun isBuiltinLauncher(homePackage: String?): Boolean {
        return homePackage?.trim() == BUILTIN_LAUNCHER_VALUE
    }

    fun resolveLaunchableHomePackage(homePackage: String?): String? {
        val trimmed = homePackage?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed == BUILTIN_LAUNCHER_VALUE) return null
        return trimmed
    }

    fun parsePackageList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val result = LinkedHashSet<String>()
        for (line in raw.split("\n")) {
            val trimmed = line.trim()
            if (trimmed.isNotEmpty() && trimmed != BUILTIN_LAUNCHER_VALUE) {
                result.add(trimmed)
            }
        }
        return result.toList()
    }

    fun serializePackageList(packages: Collection<String>): String {
        val result = LinkedHashSet<String>()
        for (pkg in packages) {
            val trimmed = pkg.trim()
            if (trimmed.isNotEmpty() && trimmed != BUILTIN_LAUNCHER_VALUE) {
                result.add(trimmed)
            }
        }
        return result.joinToString("\n")
    }
}
