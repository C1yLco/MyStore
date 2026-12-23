package com.looker.droidify.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How far a synchronisation has come, catalogue repositories and external sources together, so the
 * header can say it in one figure. Each repository and each source weighs the same: a repository
 * counts what its index download has reached until it is saved, a source counts once it is checked.
 *
 * What has finished keeps counting, done, until everything has: the repositories are often through
 * before the sources, and dropping them would make the figure fall back.
 */
@Singleton
class SyncProgress @Inject constructor() {

    private val lock = Any()

    /** Each repository of the current synchronisation, 0f..1f. */
    private var repositories = emptyMap<Int, Float>()
    private var runningRepositories = emptySet<Int>()

    /** The external sources checked, and how many the refresh checks; null when none ran. */
    private var sources: Pair<Int, Int>? = null
    private var sourcesRunning = false

    // When the other half registers late, spread its work over the remaining bar.
    private var lastRaw = 0f
    private val _fraction = MutableStateFlow<Float?>(null)

    /** How far everything running has come, 0f..1f, or null when nothing is. */
    val fraction: StateFlow<Float?> = _fraction.asStateFlow()

    /** Counts [repoIds] in at nothing done, those already running keeping where they are. Returns the
     *  ones this added, for [finishRepositories]. */
    fun expectRepositories(repoIds: Collection<Int>): List<Int> = synchronized(lock) {
        val added = repoIds.filterNot(runningRepositories::contains)
        repositories = repositories + added.associateWith { 0f }
        runningRepositories = runningRepositories + added
        publish()
        added
    }

    fun reportRepository(repoId: Int, fraction: Float) = synchronized(lock) {
        if (repoId in runningRepositories) {
            repositories = repositories + (repoId to fraction.coerceIn(repositories.getValue(repoId), 1f))
            publish()
        }
    }

    fun finishRepositories(repoIds: Collection<Int>) = synchronized(lock) {
        runningRepositories = runningRepositories - repoIds.toSet()
        repositories = repositories + repoIds.associateWith { 1f }
        publish()
    }

    class ActiveSource(val label: String, val startedAt: Long)

    private val active = linkedSetOf<ActiveSource>()
    private val _oldest = MutableStateFlow<ActiveSource?>(null)
    val oldest = _oldest.asStateFlow()

    fun beginSource(label: String, startedAt: Long): ActiveSource = synchronized(lock) {
        val step = ActiveSource(label, startedAt)
        active.add(step)
        _oldest.value = active.first()
        step
    }

    fun endSource(step: ActiveSource) = synchronized(lock) {
        if (active.remove(step)) sourceChecked()
        _oldest.value = active.firstOrNull()
    }

    fun startSources(count: Int) = synchronized(lock) {
        sources = 0 to count
        sourcesRunning = true
        publish()
    }

    fun sourceChecked() = synchronized(lock) {
        sources = sources?.let { (done, total) -> (done + 1).coerceAtMost(total) to total }
        publish()
    }

    fun finishSources() = synchronized(lock) {
        sources = sources?.let { (_, total) -> total to total }
        sourcesRunning = false
        publish()
    }

    private fun publish() {
        if (runningRepositories.isEmpty() && !sourcesRunning) {
            repositories = emptyMap()
            sources = null
            lastRaw = 0f
            _fraction.value = null
        } else {
            val raw = syncFraction(repositories.values, sources) ?: return
            val previous = _fraction.value ?: 0f
            if (raw > lastRaw) {
                val share = (raw - lastRaw) / (1f - lastRaw)
                _fraction.value = (previous + share * (1f - previous)).coerceAtMost(0.99f)
            } else {
                _fraction.value = previous
            }
            lastRaw = raw
        }
    }
}

/** [repositories]' own progress and [sources]' (checked, total), as one fraction of all their units;
 *  null when there is nothing to count. */
internal fun syncFraction(repositories: Collection<Float>, sources: Pair<Int, Int>?): Float? {
    val units = repositories.size + (sources?.second ?: 0)
    if (units == 0) return null
    return ((repositories.sum() + (sources?.first ?: 0)) / units).coerceIn(0f, 1f)
}
