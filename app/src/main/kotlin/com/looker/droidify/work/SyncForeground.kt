package com.looker.droidify.work

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/** 先等待前台提升，再启动扫描。系统拒绝时继续普通工作，避免每次进度变化都重试。 */
internal suspend fun <T> withSyncForeground(
    fraction: StateFlow<Float?>,
    show: suspend (Int?) -> Unit,
    onFailure: (Exception) -> Unit,
    scan: suspend () -> T,
): T = coroutineScope {
    suspend fun publish(percent: Int?): Boolean = try {
        show(percent)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(e)
        false
    }

    if (!publish(null)) return@coroutineScope scan()
    val updates = launch {
        fraction.filterNotNull()
            .map { (it.coerceIn(0f, 1f) * 100).toInt() }
            .distinctUntilChanged()
            .takeWhile { publish(it) }
            .collect {
                // StateFlow 在等待期间保留最新值，停止变化时也能补上最后一次进度。
                delay(500)
            }
    }
    try {
        scan()
    } finally {
        updates.cancel()
    }
}
