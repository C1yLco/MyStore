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
    fun manualCheckAfterBackgroundFailureForcesOnceAndUsesOwnResult() = runTest {
        val scan = FullScan()
        val finish = CompletableDeferred<Boolean>()
        val background = async(start = CoroutineStart.UNDISPATCHED) {
            scan.run { force ->
                assertFalse(force)
                finish.await()
            }
        }
        val manual = async(start = CoroutineStart.UNDISPATCHED) {
            scan.run(requestedAt = 10) { force ->
                assertTrue(force)
                scan.forcedCheckFinished(20)
                true
            }
        }
        finish.complete(false)
        assertFalse(background.await())
        assertTrue(manual.await())
        assertTrue(scan.run(requestedAt = 15) { error("重复扫描") })
        assertTrue(scan.run(requestedAt = 21) { force -> force })
    }

    @Test
    fun retryOnlyForcesIfExternalCheckDidNotFinish() = runTest {
        val scan = FullScan()
        assertTrue(scan.run(requestedAt = 1, retry = true) { force ->
            scan.forcedCheckFinished(2)
            force
        })
        assertFalse(scan.run(requestedAt = 1, retry = true) { force -> force })
    }

    @Test
    fun singleRepoWaitsForFullScanAndRunsIndependently() = runTest {
        val scan = FullScan()
        val finish = CompletableDeferred<Boolean>()
        val full = async(start = CoroutineStart.UNDISPATCHED) { scan.run { finish.await() } }
        val single = async(start = CoroutineStart.UNDISPATCHED) { scan.single { true } }
        assertFalse(single.isCompleted)
        finish.complete(false)
        assertFalse(full.await())
        assertTrue(single.await())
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
