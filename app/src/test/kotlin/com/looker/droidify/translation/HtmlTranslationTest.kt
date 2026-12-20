package com.looker.droidify.translation

import com.looker.droidify.translation.bergamot.EngineFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HtmlTranslationTest {
    @Test
    fun failedBatchKeepsOnlyTheUnreadableSegment() = runTest {
        val segments = listOf("first", "bad", "last")
        val result = translateBatch(segments, segments.joinToString("\n")) {
            if ("bad" in it) throw EngineFailure("worker died")
            it.uppercase()
        }
        assertEquals(listOf("FIRST", "bad", "LAST"), result)
    }

    @Test
    fun singleFailedSegmentIsNotReplayed() = runTest {
        var calls = 0
        val result = translateBatch(listOf("bad"), "bad") {
            calls++
            throw EngineFailure("worker died")
        }
        assertEquals(listOf("bad"), result)
        assertEquals(1, calls)
    }

    @Test
    fun cancellationDuringRecoveryPropagates() = runTest {
        assertFailsWith<CancellationException> {
            translateBatch(listOf("a", "b"), "a\nb") {
                if ('\n' in it) throw EngineFailure("worker died")
                throw CancellationException()
            }
        }
    }
}
