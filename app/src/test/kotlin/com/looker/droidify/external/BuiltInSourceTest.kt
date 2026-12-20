package com.looker.droidify.external

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInSourceTest {
    @Test
    fun `legacy tracking key resolves the renamed repository`() {
        val app = ExternalApp(owner = "C1yLco", repo = "Omnify")
        assertEquals("GITHUB/C1yLco/Omnify", app.key)
        assertEquals("https://github.com/C1yLco/MyStore", app.webUrl)
        assertEquals("https://github.com/other/Omnify", app.copy(owner = "other").webUrl)
    }

    @Test
    fun `fresh history advances the offer without clobbering newer state`() {
        val app = ExternalApp(owner = "C1yLco", repo = "Omnify", latestTag = "v1.6", enabled = true)
        val next = Release("v1.7", null, false, emptyList())
        val history = ReleaseHistory(listOf(next.copy(tag = "v1.8-beta", isPrerelease = true), next), true, next)
        assertEquals(next, history.newOfferFor(app, app))
        assertEquals(null, history.newOfferFor(app.copy(apkFilter = "phone"), app))
        assertEquals(null, history.newOfferFor(app.copy(enabled = false), app))
        val newer = app.copy(latestTag = "v1.8")
        assertEquals(null, history.newOfferFor(newer, app))
        assertEquals(null, history.newOfferFor(newer, newer))
        assertEquals(null, history.copy(offer = null).newOfferFor(app, app))
    }

    @Test
    fun `released and current update sources are recognized by exact key`() {
        assertTrue(ExternalApp.isSelfUpdateSource("GITHUB/C1yLco/Omnify"))
        assertTrue(ExternalApp.isSelfUpdateSource("GITHUB/C1yLco/MyStore"))
        assertFalse(ExternalApp.isSelfUpdateSource("GITHUB/other/MyStore"))
        assertFalse(ExternalApp.isSelfUpdateSource("GITHUB/C1yLco/MyStore-fork"))
    }

    @Test
    fun `branding keeps the original subscription and custom account name`() {
        val old = ExternalAccount(owner = "Victor-root", description = "Maintainer of Omnify")
        assertTrue(ExternalAccount.isMaintainerAccount(old.key))
        assertTrue(ExternalAccount.isMaintainerAccount("GITHUB/C1yLco"))
        assertFalse(ExternalAccount.isMaintainerAccount("GITHUB/other"))
        assertEquals("MyStore", old.displayLabel)
        assertEquals("Maintainer of MyStore", old.displayDescription)
        assertEquals("Personal", old.copy(label = "Personal").displayLabel)
        assertEquals("https://github.com/Victor-root", old.webUrl)
    }
}
