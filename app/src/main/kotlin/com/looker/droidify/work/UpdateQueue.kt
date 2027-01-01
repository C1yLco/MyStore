package com.looker.droidify.work

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * One package of the batch: [key] names it on screen, [self] when it is this app itself. [download]
 * gives back its install, left to carry out once the download has made room for the next one, or null
 * when there is nothing to install.
 */
internal class UpdateStep(val key: String, val self: Boolean, val download: suspend () -> Install?)

/** Installs a package already downloaded. */
internal typealias Install = suspend () -> Unit

/** Packages downloading, waiting to be installed or being installed at once: enough that a download is
 *  always ready for the installer, few enough that a long batch's APKs don't fill the storage while an
 *  install waits to be confirmed. */
private const val MAX_UNDERWAY = 10

/** One consumer owns admission. Running downloads share the same slots even across scan results. */
internal suspend fun runUpdateQueue(
    initial: List<UpdateStep>,
    parallelism: Int,
    syncing: Flow<Boolean>?,
    pending: Flow<List<UpdateStep>>,
    snapshot: suspend () -> List<UpdateStep>,
    allowed: suspend () -> Boolean,
    grow: (Int) -> Unit,
    execute: suspend (UpdateStep) -> Install?,
) = coroutineScope {
    val seen = mutableSetOf<String>()
    val slots = Semaphore(parallelism)
    val underway = Semaphore(MAX_UNDERWAY)
    val self = mutableListOf<UpdateStep>()
    val wake = Channel<Unit>(Channel.CONFLATED)
    val changes = Channel<List<UpdateStep>>(Channel.CONFLATED)
    val running = mutableListOf<kotlinx.coroutines.Job>()
    fun enqueue(steps: List<UpdateStep>) {
        val fresh = steps.filter { seen.add(it.key) }
        if (fresh.isEmpty()) return
        grow(fresh.size)
        for (step in fresh) {
            if (step.self) self.add(step) else {
                val job = launch {
                    underway.withPermit {
                        val install = slots.withPermit { if (allowed()) execute(step) else null }
                        install?.invoke()
                    }
                }
                running.add(job)
                job.invokeOnCompletion { wake.trySend(Unit) }
            }
        }
    }
    enqueue(initial)
    if (syncing != null) {
        val scan = launch { syncing.first { !it } }
        scan.invokeOnCompletion { wake.trySend(Unit) }
        val observer = launch {
            pending.collect {
                changes.trySend(it)
                wake.trySend(Unit)
            }
        }
        while (allowed()) {
            running.removeAll { it.isCompleted }
            if (running.isEmpty() && scan.isCompleted) {
                // The last DB invalidation may still be throttled when WorkManager reports idle.
                enqueue(snapshot())
                if (running.isEmpty()) break
            }
            wake.receive()
            changes.tryReceive().getOrNull()?.let(::enqueue)
        }
        observer.cancel()
        scan.cancel()
    }
    running.forEach { it.join() }
    for (step in self) if (allowed()) execute(step)?.invoke()
}
