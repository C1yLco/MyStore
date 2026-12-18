package com.looker.droidify.compose.appList

import com.looker.droidify.data.model.AppMinimal
import com.looker.droidify.data.model.PackageName
import com.looker.droidify.external.ExternalApp
import kotlin.test.Test
import kotlin.test.assertEquals

class FollowedAppsTest {
    private val pkg = "com.c1ylco.mystore"
    private val store = ExternalApp(owner = "C1yLco", repo = "MyStore", packageName = pkg)

    @Test
    fun `renamed sources and repeated entries count as one installed package`() {
        val sources = listOf(store, store.copy(repo = "Omnify"), store)
        assertEquals(listOf(FollowedApp.External(store, pkg)), followedApps(emptyList(), sources))
    }

    @Test
    fun `first catalogue entry wins across repositories and external sources`() {
        val app = AppMinimal(1L, PackageName(pkg), "MyStore", null, null, "1.1")
        val result = followedApps(listOf(app, app.copy(appId = 2L)), listOf(store))
        assertEquals(listOf(FollowedApp.Catalogue(app)), result)
    }

    @Test
    fun `same label with different packages stays distinct and unresolved sources are skipped`() {
        val sources = listOf(store.copy(packageName = null), store, store.copy(packageName = "$pkg.beta"))
        assertEquals(listOf(pkg, "$pkg.beta"), followedApps(emptyList(), sources).map { it.packageName })
    }
}
