package com.looker.droidify.work

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Workers have independent schedules. Share a concurrent scan's result, keeping each worker's
 * notification and scheduling decisions separate. A cancelled owner leaves the next caller free to run. */
internal class FullScan {
    private val mutex = Mutex()

    @Volatile
    private var generation = 0L
    private var result = false

    // 单仓库同步也要互斥，但不能代替全量检查。
    suspend fun single(sync: suspend () -> Boolean): Boolean = mutex.withLock { sync() }

    private var forcedThrough = Long.MIN_VALUE

    fun forcedCheckFinished(now: Long) {
        forcedThrough = now
    }

    suspend fun run(
        requestedAt: Long? = null,
        retry: Boolean = false,
        scan: suspend (Boolean) -> Boolean,
    ): Boolean {
        val observed = generation
        return mutex.withLock {
            // 用户队列串行执行。只合并强制检查结束前的点击，重试仍需同步仓库。
            val force = requestedAt != null && requestedAt > forcedThrough
            if (requestedAt != null && !retry && !force) return@withLock true
            if (requestedAt != null || observed == generation) {
                result = scan(force)
                generation++
            }
            result
        }
    }
}
