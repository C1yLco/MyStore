package com.looker.droidify.work

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateQueueTest {
    private fun step(key: String) = UpdateStep(key, key == "store") { null }

    @Test
    fun `batch respects the selected number of slots`() = runTest {
        for (limit in listOf(1, 4, 8)) {
            var active = 0
            var peak = 0
            runUpdateQueue(
                initial = (1..10).map { step(it.toString()) }, parallelism = limit,
                syncing = null, pending = flow {}, snapshot = { emptyList() },
                allowed = { true }, grow = {}, execute = {
                    active++
                    peak = maxOf(peak, active)
                    kotlinx.coroutines.delay(1)
                    active--
                    null
                },
            )
            assertEquals(limit, peak)
        }
    }

    @Test
    fun `empty queue waits for scan and takes final snapshot before self update`() = runTest {
        val scanning = MutableStateFlow(true)
        val pending = MutableStateFlow(listOf(step("a")))
        val done = mutableListOf<String>()
        var total = 0
        val job = launch {
            runUpdateQueue(
                initial = listOf(step("store"), step("a")), parallelism = 2,
                syncing = scanning, pending = pending,
                snapshot = { listOf(step("a"), step("b"), step("c")) },
                allowed = { true }, grow = { total += it }, execute = { done.add(it.key); null },
            )
        }
        runCurrent()
        assertEquals(listOf("a"), done)
        pending.value = listOf(step("a"), step("b"))
        runCurrent()
        assertEquals(listOf("a", "b"), done)
        scanning.value = false
        job.join()
        assertEquals(listOf("a", "b", "c", "store"), done)
        assertEquals(4, total)
    }

    @Test
    fun `filtered batch never expands or waits for a scan`() = runTest {
        val done = mutableListOf<String>()
        runUpdateQueue(
            initial = listOf(step("a")), parallelism = 1, syncing = null,
            pending = flow { error("unexpected collection") }, snapshot = { error("unexpected snapshot") },
            allowed = { true }, grow = {}, execute = { done.add(it.key); null },
        )
        assertEquals(listOf("a"), done)
    }
}
