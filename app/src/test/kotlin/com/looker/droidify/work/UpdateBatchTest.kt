package com.looker.droidify.work

import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkInfo.State
import com.looker.droidify.datastore.model.AutoSync
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class UpdateBatchTest {
    @Test
    fun `retry backoff after self replacement is not an active update`() {
        assertTrue(showsBatchProgress(State.ENQUEUED, 0, automatic = false))
        assertFalse(showsBatchProgress(State.ENQUEUED, 1, automatic = false))
        assertFalse(showsBatchProgress(State.ENQUEUED, 0, automatic = true))
        assertTrue(showsBatchProgress(State.RUNNING, 1, automatic = false))
        assertTrue(showsBatchProgress(State.RUNNING, 1, automatic = true))
        assertFalse(showsBatchProgress(State.SUCCEEDED, 1, automatic = false))
    }

    @Test
    fun `startup cancels only when disabled and never enqueues a new pass`() {
        assertEquals(AutoUpdateAction.CANCEL, AutoUpdateAction.from(initial = true, enabled = false))
        assertEquals(AutoUpdateAction.KEEP, AutoUpdateAction.from(initial = true, enabled = true))
        assertEquals(AutoUpdateAction.ENQUEUE, AutoUpdateAction.from(initial = false, enabled = true))
        assertEquals(AutoUpdateAction.CANCEL, AutoUpdateAction.from(initial = false, enabled = false))
    }

    @Test
    fun `ambiguous pre migration batches respect opt out unlike manual snapshots`() {
        assertFalse(BatchOrigin.LEGACY.allowed(false))
        assertTrue(BatchOrigin.LEGACY.allowed(true))
        assertTrue(BatchOrigin.MANUAL.allowed(false))
    }

    @Test
    fun `automatic download retains network charging and battery requirements`() {
        val constraints = AutoSync.WIFI_PLUGGED_IN.downloadConstraints()
        assertEquals(NetworkType.UNMETERED, constraints.requiredNetworkType)
        assertTrue(constraints.requiresCharging())
        assertTrue(constraints.requiresBatteryNotLow())
        assertFalse(AutoSync.WIFI_ONLY.downloadConstraints().requiresCharging())
        assertEquals(NetworkType.CONNECTED, AutoSync.ALWAYS.downloadConstraints().requiredNetworkType)
    }

    @Test
    fun `automatic work never replaces a manual run and respects opt out`() {
        assertEquals(ExistingWorkPolicy.KEEP, BatchOrigin.AUTOMATIC.policy)
        assertFalse(BatchOrigin.AUTOMATIC.allowed(false))
        assertTrue(BatchOrigin.AUTOMATIC.allowed(true))
        assertTrue(BatchOrigin.MANUAL.allowed(false))
    }

    @Test
    fun `large mixed batch survives restart without WorkManager data`(@TempDir directory: File) {
        val file = File(directory, "request")
        val batch = UpdateBatch(List(1000) { "org.example.app$it" }, List(500) { "GITHUB/owner/仓库#$it" })
        batch.save(file)
        assertTrue(file.length() > 10240)
        assertEquals(batch, UpdateBatch.read(file))
        assertEquals(batch, UpdateBatch.read(file))
    }
}
