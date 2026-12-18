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

    suspend fun run(scan: suspend () -> Boolean): Boolean {
        val observed = generation
        return mutex.withLock {
            if (observed == generation) {
                result = scan()
                generation++
            }
            result
        }
    }
}
