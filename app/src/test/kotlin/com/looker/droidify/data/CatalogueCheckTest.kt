package com.looker.droidify.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CatalogueCheckTest {
    @Test
    fun `one unavailable repository does not restart a completed check`() {
        assertTrue(catalogueCheckCompleted(listOf(false, true)))
        assertTrue(catalogueCheckCompleted(listOf(true, true)))
    }

    @Test
    fun `a total failure still needs a retry`() {
        assertFalse(catalogueCheckCompleted(listOf(false)))
        assertFalse(catalogueCheckCompleted(listOf(false, false)))
    }

    @Test
    fun `external only checks can finish`() {
        assertTrue(catalogueCheckCompleted(emptyList()))
    }
}
