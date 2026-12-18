package com.looker.droidify.external

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltInSourceTest {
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
