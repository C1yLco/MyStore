package com.looker.droidify.work

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FullScanTest {
    @Test
    fun overlappingWorkersShareFailureButNextScanRuns() = runTest {
        val scan = FullScan()
        val finish = CompletableDeferred<Boolean>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { scan.run { finish.await() } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { scan.run { error("duplicate") } }
        finish.complete(false)
        assertFalse(first.await())
        assertFalse(second.await())
        assertTrue(scan.run { true })
    }

    @Test
    fun cancellationLetsWaitingWorkerTakeOver() = runTest {
        val scan = FullScan()
        val first = async(start = CoroutineStart.UNDISPATCHED) { scan.run { awaitCancellation() } }
        val next = async(start = CoroutineStart.UNDISPATCHED) { scan.run { true } }
        first.cancelAndJoin()
        assertTrue(next.await())
    }
}
