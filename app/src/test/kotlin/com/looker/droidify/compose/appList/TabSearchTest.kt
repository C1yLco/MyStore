package com.looker.droidify.compose.appList

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TabSearchTest {
    @Test
    fun closingOneSearchDoesNotClearOtherTabs() {
        val searches = createTabSearches()
        for (tab in AppTab.entries) {
            val search = searches.getValue(tab)
            assertFalse(search.expanded)
            assertEquals("", search.query.text.toString())
            search.toggle()
            search.query.setTextAndPlaceCursorAtEnd(tab.name)
        }
        searches.getValue(AppTab.INSTALLED).toggle()
        for ((tab, search) in searches) {
            if (tab == AppTab.INSTALLED) {
                assertFalse(search.expanded)
                assertEquals("", search.query.text.toString())
            } else {
                assertTrue(search.expanded)
                assertEquals(tab.name, search.query.text.toString())
            }
        }
    }
}
