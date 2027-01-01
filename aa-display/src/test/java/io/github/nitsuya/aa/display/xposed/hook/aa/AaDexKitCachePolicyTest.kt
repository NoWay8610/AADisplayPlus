package io.github.nitsuya.aa.display.xposed.hook.aa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AaDexKitCachePolicyTest {

    @Test
    fun `sanitizeProcessSuffix and cacheFileName handle process variants`() {
        assertEquals("main", AaDexKitCachePolicy.sanitizeProcessSuffix("com.google.android.projection.gearhead"))
        assertEquals("projection", AaDexKitCachePolicy.sanitizeProcessSuffix("com.google.android.projection.gearhead:projection"))
        assertEquals("car", AaDexKitCachePolicy.sanitizeProcessSuffix("com.google.android.projection.gearhead:car"))
        assertEquals("shared", AaDexKitCachePolicy.sanitizeProcessSuffix("com.google.android.projection.gearhead:shared"))
        assertEquals("sub_proc_1", AaDexKitCachePolicy.sanitizeProcessSuffix("pkg:sub-proc.1"))
        assertEquals("main", AaDexKitCachePolicy.sanitizeProcessSuffix("pkg:"))
        assertEquals(
            "aadisplay_dexkit_cache_projection.properties",
            AaDexKitCachePolicy.cacheFileName("com.google.android.projection.gearhead:projection"),
        )
    }

    @Test
    fun `isValidCache enforces schema, versionCode, and lastUpdateTime`() {
        val fp = CacheFingerprint(aaVersionCode = 182664664L, aaLastUpdateTime = 1700000000000L)
        val valid = AaDexKitCachePolicy.buildCacheEntries(fp, mapOf("ui.layoutInfo.class" to "com.example.A"))
        assertTrue(AaDexKitCachePolicy.isValidCache(valid, fp))
        assertEquals("com.example.A", valid["ui.layoutInfo.class"])

        assertFalse(AaDexKitCachePolicy.isValidCache(valid, fp.copy(aaVersionCode = 1L)))
        assertFalse(AaDexKitCachePolicy.isValidCache(valid, fp.copy(aaLastUpdateTime = 2L)))
        assertFalse(AaDexKitCachePolicy.isValidCache(valid + (AaDexKitCachePolicy.KEY_SCHEMA to "999"), fp))
        assertFalse(AaDexKitCachePolicy.isValidCache(emptyMap(), fp))
    }
}
