package com.looker.droidify.external

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SourceCheckTest {
    @Test
    fun firstCheckAfterBootIsNeverThrottled() {
        assertFalse(refreshTooSoon(null, 100))
        assertTrue(refreshTooSoon(100, 101))
        assertFalse(refreshTooSoon(100, 600_100))
    }

    @Test
    fun timeoutAndFailureAllowNextSourceButCancellationPropagates() = runTest {
        assertFalse(trySourceCheck(100) { awaitCancellation() })
        assertFalse(trySourceCheck(100) { error("broken source") })
        assertTrue(trySourceCheck(100) {})
        assertFailsWith<CancellationException> {
            trySourceCheck(100) { throw CancellationException() }
        }
    }

    @Test
    fun githubRespectsResetAndRetryAfterWithoutBlockingOnPermissionErrors() {
        assertEquals(200L, githubRetryAt(403, 0, 200, 20, 100))
        assertEquals(220L, githubRetryAt(429, 0, 200, 120, 100))
        assertEquals(160L, githubRetryAt(429, null, null, null, 100))
        assertNull(githubRetryAt(403, 10, 200, null, 100))
        assertNull(githubRetryAt(200, 0, 200, null, 100))
    }

    @Test
    fun fourWorkersDrainTheQueueWithoutWaitingForTheSlowest() = runTest {
        var active = 0
        var peak = 0
        val finished = mutableListOf<Int>()
        val sources = (0..11).toList()
        sources.checkConcurrently { id ->
            active++
            peak = maxOf(peak, active)
            kotlinx.coroutines.delay(if (id == 0) 1000L else 10L)
            finished.add(id)
            active--
        }
        assertEquals(4, peak)
        assertEquals(sources, finished.sorted())
        assertEquals(0, finished.last())
    }
}
