package io.github.nitsuya.aa.display.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinLauncherPolicyTest {

    @Test
    fun isBuiltinLauncherMatchesSentinelWithTrimming() {
        assertTrue(BuiltinLauncherPolicy.isBuiltinLauncher(BuiltinLauncherPolicy.BUILTIN_LAUNCHER_VALUE))
        assertTrue(BuiltinLauncherPolicy.isBuiltinLauncher("  __builtin_launcher__  "))
        assertFalse(BuiltinLauncherPolicy.isBuiltinLauncher(null))
        assertFalse(BuiltinLauncherPolicy.isBuiltinLauncher(""))
        assertFalse(BuiltinLauncherPolicy.isBuiltinLauncher("   "))
        assertFalse(BuiltinLauncherPolicy.isBuiltinLauncher("com.ss.squarehome2"))
    }

    @Test
    fun resolveLaunchableHomePackageReturnsNullForEmptyOrBuiltin() {
        assertNull(BuiltinLauncherPolicy.resolveLaunchableHomePackage(null))
        assertNull(BuiltinLauncherPolicy.resolveLaunchableHomePackage(""))
        assertNull(BuiltinLauncherPolicy.resolveLaunchableHomePackage("   "))
        assertNull(BuiltinLauncherPolicy.resolveLaunchableHomePackage("__builtin_launcher__"))
        assertNull(BuiltinLauncherPolicy.resolveLaunchableHomePackage(" __builtin_launcher__ "))
        assertEquals(
            "com.ss.squarehome2",
            BuiltinLauncherPolicy.resolveLaunchableHomePackage("  com.ss.squarehome2  "),
        )
    }

    @Test
    fun parseAndSerializePackageListDeduplicatesTrimsAndSkipsSentinel() {
        val parsed = BuiltinLauncherPolicy.parsePackageList(
            "  com.app.one \n\n__builtin_launcher__\ncom.app.two\ncom.app.one\n   ",
        )
        assertEquals(listOf("com.app.one", "com.app.two"), parsed)
        assertEquals(emptyList<String>(), BuiltinLauncherPolicy.parsePackageList(null))
        assertEquals(emptyList<String>(), BuiltinLauncherPolicy.parsePackageList("   \n  "))

        val serialized = BuiltinLauncherPolicy.serializePackageList(
            listOf(" com.app.one ", "", "__builtin_launcher__", "com.app.two", "com.app.one"),
        )
        assertEquals("com.app.one\ncom.app.two", serialized)
        assertEquals("", BuiltinLauncherPolicy.serializePackageList(emptyList()))
    }
}
