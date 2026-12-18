package com.looker.droidify.compose.appList

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InstalledSourcesTest {
    private val catalogue = listOf("z", "shared", "a")

    private fun sources(selected: InstalledSource?) = InstalledSources(
        catalogue = catalogue,
        externalKeys = mapOf("shared" to "github", "outside" to "gitlab"),
        externalOnlyCount = 1,
        deviceCount = 2,
        selected = selected,
    ) { it }

    @Test
    fun sharedPackageCountsOnceUnderItsDetailDestination() {
        val all = sources(null)
        assertEquals(6, all.all)
        assertEquals(2, all.fdroid)
        assertEquals(2, all.external)
        assertEquals(catalogue, all.visible)
        assertTrue(all.showExternal)
        assertTrue(all.showDevice)
    }

    @Test
    fun filtersKeepOrderAndExcludeUnmanagedApps() {
        val repo = sources(InstalledSource.FDROID)
        assertEquals(listOf("z", "a"), repo.visible)
        assertFalse(repo.showExternal)
        assertFalse(repo.showDevice)
        val tracked = sources(InstalledSource.EXTERNAL)
        assertEquals(listOf("shared"), tracked.visible)
        assertTrue(tracked.showExternal)
        assertFalse(tracked.showDevice)
        assertEquals(6, tracked.all)
    }

    @Test
    fun searchCountsOnlyMatchingRowsAndAllowsEmptySelection() {
        val results = InstalledSources(
            listOf("shared"), mapOf("unmatched" to "github"), 0, 0, InstalledSource.EXTERNAL,
        ) { it }
        assertEquals(1, results.all)
        assertEquals(1, results.fdroid)
        assertEquals(0, results.external)
        assertTrue(results.visible.isEmpty())
    }
}
