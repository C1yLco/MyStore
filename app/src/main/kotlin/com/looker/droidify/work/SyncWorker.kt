package com.looker.droidify.work

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.hasKeyWithValueOfType
import com.looker.droidify.R
import com.looker.droidify.data.PendingUpdates
import com.looker.droidify.data.RepoRepository
import com.looker.droidify.datastore.SettingsRepository
import com.looker.droidify.datastore.model.AutoSync
import com.looker.droidify.external.ExternalRefresher
import com.looker.droidify.sync.SyncProgress
import com.looker.droidify.utility.common.createNotificationChannel
import com.looker.droidify.utility.common.extension.exceptCancellation
import com.looker.droidify.utility.common.toForegroundInfo
import com.looker.droidify.utility.diagnostics.DiagnosticLog
import com.looker.droidify.utility.diagnostics.StorageReport
import com.looker.droidify.utility.notifications.showUpdatesAvailableNotification
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.toJavaDuration

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val syncProgress: SyncProgress,
    private val repoRepository: RepoRepository,
    private val externalRefresher: ExternalRefresher,
    private val settingsRepository: SettingsRepository,
    private val pendingUpdates: PendingUpdates,
    private val updateCheckHistory: UpdateCheckHistory,
) : CoroutineWorker(context, workerParams) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repoId = if (inputData.hasKeyWithValueOfType<Int>(KEY_REPO_ID)) {
            inputData.getInt(KEY_REPO_ID, -1).takeIf { it >= 0 }
        } else {
            null
        }
        val trigger = inputData.getString(KEY_TRIGGER)
        Log.i(TAG, "SyncWorker started (repoId=$repoId)")
        DiagnosticLog.log(
            "worker start: ${trigger ?: "launch"} sync, repo=${repoId ?: "all"}, " +
                "attempt ${runAttemptCount + 1}",
        )
        // Periodic work can follow a manual check or a catch-up too closely. Recheck at execution.
        if (trigger == TRIGGER_CATCH_UP || trigger == TRIGGER_PERIODIC) {
            if (!updateCheckHistory.isAutomaticCheckDue(settingsRepository.getInitial())) {
                if (trigger == TRIGGER_PERIODIC) updateCheckHistory.backgroundRan()
                return@withContext Result.success()
            }
        }
        try {
            val success = if (repoId != null) {
                fullScan.single { syncCatalogue(repoId) }
            } else {
                val requestedAt = if (trigger == TRIGGER_USER) {
                    inputData.getLong(KEY_REQUESTED_AT, Long.MAX_VALUE)
                } else null
                fullScan.run(requestedAt, retry = runAttemptCount > 0) { force ->
                    val completed = foregroundSync("正在检查应用更新") {
                        coroutineScope {
                            launch {
                                try {
                                    externalRefresher.refresh(force = force)
                                    if (force) fullScan.forcedCheckFinished(SystemClock.elapsedRealtimeNanos())
                                } catch (t: Throwable) {
                                    t.exceptCancellation()
                                    Log.w(TAG, "External source refresh failed", t)
                                }
                            }
                            repoRepository.syncAll()
                        }
                    }
                    if (completed) updateCheckHistory.checkFinished()
                    completed
                }
            }
            if (trigger == TRIGGER_PERIODIC) updateCheckHistory.backgroundRan()
            // Now that both halves have been re-checked, hand over to the automatic installer if the
            // user asked for one. Only on a pass nobody pressed for, the catch-up being a scheduled one
            // arriving late: a manual sync happens with the app in front of the user, where the Updates
            // tab and its "Update all" button are right there, and starting installs out from under a
            // deliberate tap on Sync would be a surprise. The catch-up posts no update summary, as it was
            // started by opening the app, where that same tab shows what it finds.
            if (repoId == null && (trigger == TRIGGER_PERIODIC || trigger == TRIGGER_CATCH_UP)) {
                AutoUpdateWorker.enqueue(applicationContext, settingsRepository)
            }
            if (repoId == null && trigger == TRIGGER_PERIODIC) {
                try {
                    notifyAvailableUpdates()
                } catch (t: Throwable) {
                    t.exceptCancellation()
                    Log.w(TAG, "Could not post the updates notification", t)
                }
            }
            if (success) {
                Log.i(TAG, "Sync completed successfully (repoId=$repoId)")
                DiagnosticLog.log("worker end: success")
                StorageReport.log(applicationContext, "after a sync")
                Result.success()
            } else {
                Log.w(TAG, "Sync reported failure (repoId=$repoId)")
                DiagnosticLog.log("worker end: failure")
                retryOrGiveUp(repoId)
            }
        } catch (t: Throwable) {
            DiagnosticLog.log("worker stopped: ${t.javaClass.simpleName}")
            t.exceptCancellation()
            Log.e(TAG, "Sync failed with exception", t)
            retryOrGiveUp(repoId)
        }
    }

    /** Syncs the requested repository. */
    private suspend fun syncCatalogue(repoId: Int): Boolean {
        val repo = repoRepository.getRepo(repoId)
        return if (repo != null) {
            foregroundSync("正在同步仓库：${repo.name}") { countingWhatFollows(repoId) { repoRepository.sync(repo) } }
        } else {
            Log.w(TAG, "Repo not found for id=$repoId; falling back to syncAll")
            foregroundSync("正在同步仓库") { repoRepository.syncAll() }
        }
    }

    /**
     * Runs [repoId]'s [sync] with the repositories queued behind it counted in its progress: switched on
     * together, as on a first launch, they are one wait to the user. They stop counting unless the sync
     * succeeds, as the next one then has to wait for a retry, or was cancelled along with this one.
     */
    private suspend fun countingWhatFollows(repoId: Int, sync: suspend () -> Boolean): Boolean = coroutineScope {
        val queue = launch {
            queuedRepositories(applicationContext).collect { repoRepository.expectNext(it - repoId) }
        }
        var success = false
        try {
            sync().also { success = it }
        } finally {
            withContext(NonCancellable) {
                queue.cancelAndJoin()
                if (!success) repoRepository.expectNext(emptySet())
            }
        }
    }

    /**
     * Retry a failed sync a few times, then give up with [Result.success] rather than [Result.retry].
     * Syncs are chained under one unique work name (see [enqueueUserSync]); a work that retries forever
     * would block every repo queued behind it, so a repo whose server is down or broken must not stall
     * the others. Finishing "successfully" just lets the chain proceed — the repo keeps its old data and
     * is retried by the next periodic or manual sync, not this run.
     */
    private fun retryOrGiveUp(repoId: Int?): Result =
        if (runAttemptCount + 1 < MAX_SYNC_ATTEMPTS) {
            Log.w(TAG, "Sync retry ${runAttemptCount + 1}/$MAX_SYNC_ATTEMPTS (repoId=$repoId)")
            Result.retry()
        } else {
            Log.w(TAG, "Sync gave up after $MAX_SYNC_ATTEMPTS attempts (repoId=$repoId)")
            Result.success()
        }

    /**
     * Tells the user what a background check turned up, if they asked to be told.
     *
     * The notification itself had been written and then never wired to anything, so "Notify about
     * updates" had no effect whatsoever, on by default, for as long as it had existed. It lists what
     * the Updates tab lists, catalogue and external sources together, since [PendingUpdates] answers
     * with the same rules the tab does.
     *
     * Nothing is posted while automatic installation is on: those updates are about to be installed,
     * and each install announces itself. An empty result clears any notification still showing from a
     * previous round, so one can't outlive the updates it was about.
     */
    private suspend fun notifyAvailableUpdates() {
        if (!settingsRepository.getInitial().notifyUpdate) return
        if (settingsRepository.getInitial().autoUpdate) return
        applicationContext.showUpdatesAvailableNotification(pendingUpdates.allAsEntries())
    }

    private suspend fun foregroundSync(title: String, scan: suspend () -> Boolean): Boolean =
        withSyncForeground(
            fraction = syncProgress.fraction,
            show = { percent ->
                if (percent == null) {
                    applicationContext.createNotificationChannel(SYNC_CHANNEL_ID, "更新检查", showBadge = true)
                }
                setForeground(createForegroundInfo(title, percent))
            },
            onFailure = { e ->
                Log.w(TAG, "无法显示同步前台通知，继续扫描", e)
                DiagnosticLog.log("同步前台通知失败：${e.javaClass.simpleName}")
            },
            scan = scan,
        )

    private val cancelIntent by lazy {
        WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
    }

    private fun createForegroundInfo(title: String, percent: Int?): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, SYNC_CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(percent?.let { "已完成 $it%" })
            .setProgress(100, percent ?: 0, percent == null)
            .setSmallIcon(R.drawable.ic_sync)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .apply {
                // 取消周期工作会删除后续计划，取消手动队列的前项会连带取消后项。
                if (inputData.hasKeyWithValueOfType<Int>(KEY_REPO_ID)) {
                    addAction(R.drawable.ic_cancel, applicationContext.getString(R.string.cancel), cancelIntent)
                }
            }
            .build()

        return notification.toForegroundInfo(id.hashCode().let { if (it == 0) 124 else it })
    }

    enum class ManualWait { QUEUED, RETRY }

    companion object {
        private const val MANUAL_CHECK = "SyncWorker.manualCheck"

        fun manualWait(context: Context): Flow<ManualWait?> = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWorkFlow(MANUAL_CHECK)
            .map { infos ->
                val pending = infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
                when {
                    pending == null -> null
                    pending.runAttemptCount > 0 -> ManualWait.RETRY
                    else -> ManualWait.QUEUED
                }
            }

        private val fullScan = FullScan()
        private const val TRIGGER_LAUNCH = "launch"
        private const val TAG = "SyncWorker"
        private const val REPO_TAG_PREFIX = "$TAG.repo."
        private const val SYNC_CHANNEL_ID = "sync_channel"
        // Total tries (initial + retries) before a failing sync gives up so it can't block the ones
        // chained behind it.
        private const val MAX_SYNC_ATTEMPTS = 3
        private const val KEY_REPO_ID = "repo_id"
        private const val KEY_REQUESTED_AT = "requested_at"
        private const val KEY_TRIGGER = "trigger"
        private const val TRIGGER_USER = "user"
        private const val TRIGGER_PERIODIC = "periodic"
        private const val TRIGGER_CATCH_UP = "catchUp"

        private const val FULL_WORK_NAME = "$TAG.full"
        private const val USER_WORK_NAME = "$TAG.user"

        private const val CATCH_UP_WORK_NAME = "$TAG.catchUp"

        /** For a sync the user asked for: any connection will do, since they are waiting on it. The
         *  scheduled one goes by their auto-sync choice instead (see [workConstraints]). */
        private val userSyncConstraints: Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        private fun oneTimeRequest(
            trigger: String,
            constraints: Constraints,
            repoId: Int? = null,
        ): OneTimeWorkRequest {
            val data = Data.Builder()
                .putString(KEY_TRIGGER, trigger)
                .apply {
                    if (trigger == TRIGGER_USER && repoId == null) {
                        putLong(KEY_REQUESTED_AT, SystemClock.elapsedRealtimeNanos())
                    }
                }
                .apply { if (repoId != null) putInt(KEY_REPO_ID, repoId) }
                .build()

            return OneTimeWorkRequestBuilder<SyncWorker>()
                .setInputData(data)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .apply { if (trigger != TRIGGER_CATCH_UP) addTag(USER_WORK_NAME) }
                // A per-repo tag, since WorkInfo never exposes its own inputData back (only tags,
                // progress and outputData) — this is what lets isSyncingRepo() below tell *this*
                // repo's sync apart from any other queued/running one.
                .apply { if (repoId != null) addTag(repoSyncTag(repoId)) }
                .build()
        }

        private fun userSyncRequest(repoId: Int?): OneTimeWorkRequest =
            oneTimeRequest(TRIGGER_USER, userSyncConstraints, repoId)

        fun enqueueUserSync(context: Context, repoId: Int? = null) {
            // A manual full check must not sit behind a repository's retry backoff.
            // FullScan still serializes actual scans; KEEP coalesces repeated taps.
            if (repoId == null) {
                WorkManager.getInstance(context).enqueueUniqueWork(
                    MANUAL_CHECK, ExistingWorkPolicy.KEEP, userSyncRequest(null),
                )
                return
            }
            // APPEND_OR_REPLACE, not KEEP: enabling several repos in quick succession enqueues one sync
            // each under the same unique name. KEEP dropped every sync after the first (only some repos
            // synced, the rest needed a manual re-sync). Appending chains them so all enabled repos are
            // synced, one after another — which also avoids decoding several large indexes at once (a
            // memory spike on low-RAM devices). OR_REPLACE keeps the chain going even if one repo's sync
            // ends up failing, instead of cancelling the ones queued behind it.
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(
                    uniqueWorkName = USER_WORK_NAME,
                    existingWorkPolicy = ExistingWorkPolicy.APPEND_OR_REPLACE,
                    request = userSyncRequest(repoId),
                )
            Log.i(TAG, "User sync enqueued (repoId=$repoId)")
        }

        /**
         * Starts the catalogue's first sync again, right now.
         *
         * For the cold start whose sync is still waiting: held back by the network constraint on a
         * launch with no connection, or serving out a retry delay after failing for want of one. Both
         * leave the moment of the next attempt to WorkManager, which on a device that has just joined a
         * network can be minutes of a screen with nothing on it. Called when the connection comes back
         * with the catalogue still empty (see AppListViewModel), so the wait is the connection's, not a
         * timer's.
         *
         * REPLACE, where [enqueueUserSync] appends: the catalogue being empty means nothing has ever
         * been synced, so a full sync covers everything the queued one would have, and appending would
         * merely run the same work twice over.
         */
        fun restartUserSync(context: Context) {
            enqueueFull(context, TRIGGER_LAUNCH, ExistingWorkPolicy.REPLACE)
        }

        fun enqueueLaunchSync(context: Context) {
            enqueueFull(context, TRIGGER_LAUNCH, ExistingWorkPolicy.KEEP)
        }

        private fun enqueueFull(context: Context, trigger: String, policy: ExistingWorkPolicy) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                FULL_WORK_NAME,
                policy,
                oneTimeRequest(trigger, userSyncConstraints),
            )
        }

        fun syncRepo(context: Context, repoId: Int) {
            enqueueUserSync(context, repoId)
        }

        /** Foreground catch-up is automatic, not a user request. */
        fun enqueueCatchUp(context: Context, autoSync: AutoSync) {
            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(
                    uniqueWorkName = CATCH_UP_WORK_NAME,
                    existingWorkPolicy = ExistingWorkPolicy.KEEP,
                    request = oneTimeRequest(TRIGGER_CATCH_UP, autoSync.workConstraints()),
                )
        }

        /**
         * [autoSync] is the user's own choice of when background work may run; see [workConstraints].
         * A sync they press for themselves goes through [enqueueUserSync] instead and ignores it.
         *
         * [existing] is what happens to the schedule in place: [ExistingPeriodicWorkPolicy.UPDATE] for
         * a changed setting, [ExistingPeriodicWorkPolicy.KEEP] otherwise. A process can start because
         * the job itself woke it, and updating the schedule at that moment stopped the job and lost it
         * until the app was next opened.
         */
        fun schedulePeriodicSync(
            context: Context,
            repeatInterval: Duration,
            autoSync: AutoSync,
            existing: ExistingPeriodicWorkPolicy,
        ) {
            if (autoSync == AutoSync.NEVER) return
            val data = Data.Builder()
                .putString(KEY_TRIGGER, TRIGGER_PERIODIC)
                .build()

            val request = PeriodicWorkRequestBuilder<SyncWorker>(repeatInterval.toJavaDuration())
                .setInputData(data)
                .setConstraints(autoSync.workConstraints())
                // Delay the first periodic run by a full interval: a freshly-scheduled periodic work
                // otherwise fires immediately, and on first launch it would run *alongside* the one-time
                // launch sync — two full index parses at once exhausted memory on low-RAM TVs. The
                // one-time sync covers "now"; the periodic only needs to cover later.
                .setInitialDelay(repeatInterval.toJavaDuration())
                .addTag(TAG)
                .build()

            WorkManager
                .getInstance(context)
                .enqueueUniquePeriodicWork(
                    uniqueWorkName = TAG,
                    existingPeriodicWorkPolicy = existing,
                    request = request,
                )
            Log.i(TAG, "Periodic sync scheduled every $repeatInterval ($autoSync)")
        }

        /**
         * Stops the sync running now, whichever started it: the user's, a catch-up or the scheduled one
         * (a header's sync bar, tapped twice). Stopping a periodic work takes it off the schedule too, so
         * the scheduled one, when among them, goes back on the schedule [settingsRepository] sets.
         */
        suspend fun cancelRunning(context: Context, settingsRepository: SettingsRepository) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(MANUAL_CHECK)
            val running = workManager.getWorkInfosByTagFlow(TAG).first()
                .filter { it.state == WorkInfo.State.RUNNING }
            running.forEach { workManager.cancelWorkById(it.id) }
            DiagnosticLog.log("sync stopped by the user: ${running.size} running")
            if (running.any { it.periodicityInfo != null }) {
                val settings = settingsRepository.getInitial()
                schedulePeriodicSync(
                    context = context,
                    repeatInterval = settings.syncInterval,
                    autoSync = settings.autoSync,
                    existing = ExistingPeriodicWorkPolicy.KEEP,
                )
            }
        }

        fun cancelPeriodic(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(TAG)
        }

        fun cancelCatchUp(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(CATCH_UP_WORK_NAME)
        }

        /**
         * Emits `true` while any sync (manual, repo-enable, periodic) is actively running. Drives
         * the in-app progress bar so the user sees the catalog is loading — notably on first launch,
         * where the list would otherwise look empty/broken until the first sync finishes.
         */
        fun isSyncing(context: Context): Flow<Boolean> =
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(TAG)
                .map { infos -> infos.any { it.state == WorkInfo.State.RUNNING } }

        /**
         * Emits `true` while a sync the user is waiting on is running *or* still to run: held back by
         * the network constraint, queued behind another repository, or serving out a retry delay.
         *
         * [isSyncing] answers for a sync that is actually running, which is what a progress bar needs.
         * A first launch spends most of its time in the states it leaves out, and answering "nothing is
         * happening" there is what left the catalogue screen blank and silent with no explanation.
         *
         * Only this queue, never the periodic sync: that one is permanently scheduled and so would
         * answer `true` for ever.
         */
        fun isSyncScheduled(context: Context): Flow<Boolean> =
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(USER_WORK_NAME)
                .map { infos -> infos.any { !it.state.isFinished } }

        /** The repositories whose own sync, asked for by the user, has yet to end. */
        private fun queuedRepositories(context: Context): Flow<Set<Int>> =
            WorkManager.getInstance(context)
                .getWorkInfosForUniqueWorkFlow(USER_WORK_NAME)
                .map { infos ->
                    infos.filter { !it.state.isFinished }
                        .flatMap { it.tags }
                        .mapNotNullTo(HashSet()) { it.substringAfter(REPO_TAG_PREFIX, "").toIntOrNull() }
                }
                .distinctUntilChanged()

        private fun repoSyncTag(repoId: Int): String = "$REPO_TAG_PREFIX$repoId"

        /**
         * Emits `true` while [repoId]'s own sync is enqueued or running — distinct from [isSyncing],
         * which can't tell repos apart. Drives a focused progress indicator right on that repo's own
         * row (e.g. around its enable toggle) instead of only the screen-wide bar, so enabling several
         * repos in quick succession shows each one's own status without the list otherwise changing.
         */
        fun isSyncingRepo(context: Context, repoId: Int): Flow<Boolean> =
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(repoSyncTag(repoId))
                .map { infos ->
                    infos.any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
                }
    }
}
