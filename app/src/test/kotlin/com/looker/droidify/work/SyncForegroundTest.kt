package com.looker.droidify.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SyncForegroundTest {
    @Test
    fun promotesBeforeScanAndConflatesProgress() = runTest {
        val progress = MutableStateFlow<Float?>(null)
        val shown = mutableListOf<Int?>()
        withSyncForeground(progress, { shown.add(it) }, { throw it }) {
            assertEquals(listOf<Int?>(null), shown)
            progress.value = 0.279f
            delay(10)
            progress.value = 0.4f
            progress.value = 0.62f
            delay(480)
            assertEquals(listOf(null, 27), shown)
            delay(20)
            progress.value = 0.629f
            delay(600)
        }
        progress.value = 0.9f
        delay(600)
        assertEquals(listOf(null, 27, 62), shown)
    }

    @Test
    fun refusedPromotionStillRunsScanOnce() = runTest {
        var failures = 0
        var scans = 0
        val result = withSyncForeground(
            MutableStateFlow<Float?>(0f),
            show = { throw IllegalStateException() },
            onFailure = { failures++ },
        ) {
            scans++
            delay(600)
            true
        }
        assertEquals(true, result)
        assertEquals(1, failures)
        assertEquals(1, scans)
    }

    @Test
    fun cancellationDoesNotStartFallbackScan() = runTest {
        assertFailsWith<CancellationException> {
            withSyncForeground(
                MutableStateFlow<Float?>(null),
                show = { throw CancellationException() },
                onFailure = { error("取消不能降级") },
            ) { error("取消后不能启动扫描") }
        }
        Unit
    }
}
