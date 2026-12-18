package com.looker.droidify.compose.appList

import kotlin.test.Test
import kotlin.test.assertEquals

class HomePageTest {
    private fun pages(current: Int, resumed: Boolean, scrolling: Boolean = false) =
        (0..3).filter { shouldBuildHomePage(it, current, resumed, scrolling) }

    @Test
    fun backPreviewOnlyBuildsTheRestoredTab() {
        for (tab in 0..3) assertEquals(listOf(tab), pages(tab, resumed = false))
    }

    @Test
    fun resumeOrSwipeWarmsOnlyImmediateNeighbours() {
        assertEquals(listOf(0, 1), pages(0, resumed = true))
        assertEquals(listOf(1, 2, 3), pages(2, resumed = true))
        assertEquals(listOf(2, 3), pages(3, resumed = false, scrolling = true))
    }
}
