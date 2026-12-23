package com.looker.droidify.external

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

internal fun refreshTooSoon(last: Long?, now: Long): Boolean =
    last != null && now - last < REFRESH_THROTTLE_MS

/** A failed source must not skip the remaining sources. Cancellation of the scan still propagates. */
internal suspend fun trySourceCheck(timeoutMillis: Long, check: suspend () -> Unit): Boolean {
    currentCoroutineContext().ensureActive()
    return try {
        withTimeoutOrNull(timeoutMillis) {
            check()
            true
        } ?: false
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        false
    }
}

private const val REFRESH_THROTTLE_MS = 10 * 60 * 1000L

/** Fixed workers: time spent waiting for a slot does not consume a source's timeout. */
internal suspend fun <T> List<T>.checkConcurrently(check: suspend (T) -> Unit) = coroutineScope {
    val queue = iterator()
    List(minOf(size, 4)) {
        async {
            while (true) {
                currentCoroutineContext().ensureActive()
                val item = synchronized(queue) { if (queue.hasNext()) queue.next() else return@async }
                check(item)
            }
        }
    }.awaitAll()
    Unit
}
