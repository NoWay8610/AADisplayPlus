package io.github.nitsuya.aa.display.ui.setting

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollapsiblePreferenceCategoryPolicyTest {

    @Test
    fun `only CategoryBase and non-collapsible categories default to expanded`() {
        assertTrue(CollapsiblePreferenceCategory.isCollapsibleKey("CategoryBase"))
        assertTrue(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryBase"))

        assertFalse(CollapsiblePreferenceCategory.isCollapsibleKey("CategoryAbout"))
        assertTrue(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryAbout"))
        assertFalse(CollapsiblePreferenceCategory.isCollapsibleKey("CategoryCredit"))
        assertTrue(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryCredit"))

        assertTrue(CollapsiblePreferenceCategory.isCollapsibleKey("CategoryMediaBar"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryMediaBar"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryCarGps"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryCarNav"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryDisplay"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryShell"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey("CategoryAndroidAuto"))
        assertFalse(CollapsiblePreferenceCategory.defaultExpandedForKey(null))
    }

    @Test
    fun `preference persistence key uses stable prefix`() {
        assertEquals(
            "category_expanded_CategoryBase",
            CollapsiblePreferenceCategory.prefKeyFor("CategoryBase"),
        )
        assertEquals(
            "category_expanded_CategoryDisplay",
            CollapsiblePreferenceCategory.prefKeyFor("CategoryDisplay"),
        )
    }
}
