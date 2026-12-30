package com.looker.droidify.external

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExternalApiRetryTest {
    @Test
    fun retryOnlyTransientStatuses() {
        assertTrue(shouldRetryStatus(408))
        assertTrue(shouldRetryStatus(500))
        assertTrue(shouldRetryStatus(502))
        assertTrue(shouldRetryStatus(503))
        assertFalse(shouldRetryStatus(429))
        assertFalse(shouldRetryStatus(401))
        assertFalse(shouldRetryStatus(403))
        assertFalse(shouldRetryStatus(404))
    }
}
