package io.github.nitsuya.aa.display.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavProfileMatcherTest {

    private fun profile(
        id: String,
        pkg: String = "com.google.android.apps.maps",
        source: String = NavProfile.SOURCE_BUILTIN,
        enabled: Boolean = true,
        min: Long? = null,
        max: Long? = null,
        exact: String? = null,
    ) = NavProfile(
        id = id,
        packageName = pkg,
        displayName = id,
        source = source,
        enabled = enabled,
        minVersionCode = min,
        maxVersionCode = max,
        exactVersionName = exact,
    )

    @Test
    fun matchesVersionConstraints() {
        val unbounded = profile("u")
        assertTrue(NavProfileMatcher.matchesVersion(unbounded, null, null))
        assertTrue(NavProfileMatcher.matchesVersion(unbounded, 100L, "1.0.0"))

        val range = profile("r", min = 100L, max = 200L)
        assertFalse(NavProfileMatcher.matchesVersion(range, null, "1.0"))
        assertFalse(NavProfileMatcher.matchesVersion(range, 99L, "1.0"))
        assertTrue(NavProfileMatcher.matchesVersion(range, 100L, "1.0"))
        assertTrue(NavProfileMatcher.matchesVersion(range, 200L, "1.0"))
        assertFalse(NavProfileMatcher.matchesVersion(range, 201L, "1.0"))

        val minOnly = profile("min", min = 500L)
        assertTrue(NavProfileMatcher.matchesVersion(minOnly, 500L, null))
        assertFalse(NavProfileMatcher.matchesVersion(minOnly, 499L, null))

        val exact = profile("ex", exact = "11.150.0")
        assertTrue(NavProfileMatcher.matchesVersion(exact, 999L, "11.150.0"))
        assertFalse(NavProfileMatcher.matchesVersion(exact, 999L, "11.151.0"))
        assertFalse(NavProfileMatcher.matchesVersion(exact, 999L, null))
    }

    @Test
    fun selectsHighestPriorityMatchingProfile() {
        val builtinAll = profile("b_all", source = NavProfile.SOURCE_BUILTIN)
        val builtinRange = profile("b_range", source = NavProfile.SOURCE_BUILTIN, min = 100L, max = 300L)
        val capturedWide = profile("c_wide", source = NavProfile.SOURCE_CAPTURED, min = 100L, max = 500L)
        val capturedNarrow = profile("c_narrow", source = NavProfile.SOURCE_CAPTURED, min = 150L, max = 250L)
        val capturedDisabled = profile("c_off", source = NavProfile.SOURCE_CAPTURED, enabled = false, exact = "2.0")

        val all = listOf(builtinAll, builtinRange, capturedWide, capturedNarrow, capturedDisabled)
        assertEquals("c_narrow", NavProfileMatcher.selectProfile(all, "com.google.android.apps.maps", 200L, "2.0")?.id)
        assertEquals("c_wide", NavProfileMatcher.selectProfile(all, "com.google.android.apps.maps", 120L, "1.2")?.id)
        assertEquals("b_all", NavProfileMatcher.selectProfile(all, "com.google.android.apps.maps", 50L, "0.5")?.id)
        assertNull(NavProfileMatcher.selectProfile(all, "other.pkg", 200L, "2.0"))
    }

    @Test
    fun formatsVersionScopeLabels() {
        assertEquals("全バージョン", NavProfileMatcher.formatVersionScope(profile("a")))
        assertEquals("v5.2.0 限定", NavProfileMatcher.formatVersionScope(profile("b", exact = "5.2.0")))
        assertEquals("code 100〜200", NavProfileMatcher.formatVersionScope(profile("c", min = 100L, max = 200L)))
        assertEquals("code 100〜", NavProfileMatcher.formatVersionScope(profile("d", min = 100L)))
        assertEquals("〜code 200", NavProfileMatcher.formatVersionScope(profile("e", max = 200L)))
    }
}
