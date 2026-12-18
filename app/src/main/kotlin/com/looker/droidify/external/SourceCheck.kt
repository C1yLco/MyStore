package com.looker.droidify.external

import kotlinx.coroutines.CancellationException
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
