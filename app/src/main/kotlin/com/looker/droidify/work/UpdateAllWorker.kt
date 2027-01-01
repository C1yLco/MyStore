package com.looker.droidify.work

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import com.looker.droidify.datastore.SettingsRepository
import com.looker.droidify.datastore.model.AutoSync
import java.io.File
import java.io.IOException
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.looker.droidify.data.encryption.sha256Hex
import com.looker.droidify.BuildConfig
import com.looker.droidify.R
import com.looker.droidify.data.AppRepository
import com.looker.droidify.data.FollowedSource
import com.looker.droidify.data.FollowedSources
import com.looker.droidify.data.PendingUpdates
import com.looker.droidify.data.RepoRepository
import com.looker.droidify.data.model.Package
import com.looker.droidify.data.model.PackageName
import com.looker.droidify.data.model.Repo
import com.looker.droidify.data.model.selectForDevice
import com.looker.droidify.data.offeredUnder
import com.looker.droidify.data.preferringInstalledKey
import com.looker.droidify.data.catalogueReleaseAdvances
import com.looker.droidify.data.signerMismatch
import com.looker.droidify.external.ExternalApp
import com.looker.droidify.external.ExternalAppRepository
import com.looker.droidify.external.ExternalDownload
import com.looker.droidify.external.ExternalInstallOutcome
import com.looker.droidify.external.ExternalInstaller
import com.looker.droidify.installer.InstallManager
import com.looker.droidify.installer.model.InstallItem
import com.looker.droidify.installer.model.InstallState
import com.looker.droidify.installer.model.isInProgress
import com.looker.droidify.network.ApkFileDownloader
import com.looker.droidify.network.NetworkResponse
import com.looker.droidify.utility.common.cache.Cache
import com.looker.droidify.utility.diagnostics.DiagnosticLog
import com.looker.droidify.utility.common.extension.calculateHash
import com.looker.droidify.utility.common.extension.getPackageInfoCompat
import com.looker.droidify.utility.common.extension.singleSignature
import com.looker.droidify.utility.common.extension.versionCodeCompat
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import com.looker.droidify.utility.common.extension.exceptCancellation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Downloads and installs every pending update in one go, so the Updates tab can offer a single
 * "Update all" instead of making the user tap each app.
 *
 * Both halves of that tab, catalogue apps ([KEY_PACKAGES]) and tracked external sources
 * ([KEY_EXTERNAL_KEYS]), in one batch, so the button covers the list it sits above rather than part
 * of it. They take different routes only because they resolve their APKs differently, not because
 * they mean different things to the user.
 *
 * Up to the configured number of packages download at once, taken in the order asked for: a slow server
 * holds up only its own download, the next one starting as soon as any is through, whether or not it is
 * installed yet. Whichever download finishes first is installed first, one at a time, with up to
 * [MAX_UNDERWAY] packages between the start of their download and the end of their install. Omnify itself
 * waits for every other install to be done, as its own ends the batch.
 *
 * Unfiltered manual runs also admit newly discovered pending updates until the scan and queue drain. For a catalogue package it resolves the best release this device
 * can run ([selectForDevice]), downloads + hash-verifies it with the shared [Downloader], and hands it
 * to [InstallManager], which queues the installs one after another and shows a per-app notification.
 * An external source goes through [ExternalInstaller], which does the same for a release APK the
 * refresher has already resolved.
 *
 * A package whose newer release is signed by a different key than the installed copy can't be updated
 * in place, so it goes through [InstallManager.reinstall]: the old copy is uninstalled (the system
 * asks the user to confirm) and the new version installs automatically once it's gone — the same flow
 * the app's own page offers, so a batch update isn't cut short by a signature change. The equivalent
 * for an external source is [ExternalInstallOutcome.NEEDS_USER], which is skipped rather than
 * uninstalled behind the user's back and stays listed for them to carry out.
 */
@HiltWorker
class UpdateAllWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val installManager: InstallManager,
    private val appRepository: AppRepository,
    private val repoRepository: RepoRepository,
    private val apkFileDownloader: ApkFileDownloader,
    private val batchProgress: BatchUpdateProgress,
    private val externalAppRepository: ExternalAppRepository,
    private val externalInstaller: ExternalInstaller,
    private val pendingUpdates: PendingUpdates,
    private val settings: SettingsRepository,
    private val followedSources: FollowedSources,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!permitted()) return@withContext Result.success()
        val file = snapshot(applicationContext, id.toString())
        val request = when {
            origin == BatchOrigin.AUTOMATIC -> UpdateBatch(
                pendingUpdates.catalogueApps().map { it.packageName.name },
                pendingUpdates.externalApps().map { it.key },
            )
            file.exists() -> try {
                UpdateBatch.read(file)
            } catch (e: IOException) {
                Log.e(TAG, "Cannot read update batch", e)
                return@withContext Result.failure()
            } catch (e: kotlinx.serialization.SerializationException) {
                Log.e(TAG, "Invalid update batch", e)
                return@withContext Result.failure()
            }
            // Requests queued by versions before the snapshot migration.
            else -> UpdateBatch(
                inputData.getStringArray(KEY_PACKAGES)?.toList().orEmpty(),
                inputData.getStringArray(KEY_EXTERNAL_KEYS)?.toList().orEmpty(),
            )
        }
        val (packages, externalKeys) = request
        if (packages.isEmpty() && externalKeys.isEmpty()) return@withContext Result.success()

        // Resolved here rather than carried in the input: a source's latest release is what the
        // refresher records, and the record is what ExternalInstaller reads. Keys are all that has to
        // survive the trip. Kept in the order asked for, so the batch counts up the way the list reads.
        val tracked = externalAppRepository.getApps().associateBy { it.key }
        val external = externalKeys.mapNotNull(tracked::get)
        val ownPackage = applicationContext.packageName
        fun steps(names: Collection<String>, sources: List<ExternalApp>) =
            names.map { name -> UpdateStep(name, name == ownPackage) { downloadCatalogueApp(name) } } +
                sources.map { app -> UpdateStep(app.key, app.packageName == ownPackage) { downloadExternalApp(app) } }

        val live = origin == BatchOrigin.MANUAL && request.followUpdates && runAttemptCount == 0
        batch = batchProgress.start(0)
        try {
            runUpdateQueue(
                initial = steps(packages, external),
                parallelism = settings.getInitial().updateParallelism,
                syncing = if (live) SyncWorker.isSyncing(applicationContext) else null,
                pending = pendingUpdates.stream.map { steps(it.cataloguePackages, it.external) },
                snapshot = { pendingUpdates.current().let { steps(it.cataloguePackages, it.external) } },
                allowed = ::stillGoing,
                grow = batchProgress::grow,
                execute = ::executeStep,
            )
        } finally {
            // In a finally so a cancelled batch (the user leaving, the system stopping the work)
            // doesn't leave a download frozen on screen at whatever percentage it had reached.
            batchProgress.end()
            if (BuildConfig.DIAGNOSTICS) DiagnosticLog.log("Update all: batch over")
        }
        file.delete()
        Result.success()
    }

    /** This run's batch, as [BatchUpdateProgress.start] named it. */
    private var batch = 0

    private val origin by lazy {
        when {
            AUTO_TAG in tags -> BatchOrigin.AUTOMATIC
            // Before v1.4 both origins used inline arrays. Respect opt-out for ambiguous jobs,
            // but never expand their explicit selection into a full automatic run.
            inputData.getStringArray(KEY_PACKAGES) != null ||
                inputData.getStringArray(KEY_EXTERNAL_KEYS) != null -> BatchOrigin.LEGACY
            else -> BatchOrigin.MANUAL
        }
    }

    private suspend fun permitted(): Boolean = !isStopped &&
        (origin == BatchOrigin.MANUAL || origin.allowed(settings.getInitial().autoUpdate))

    private suspend fun stillGoing(): Boolean = !batchProgress.isStopped(batch) && permitted()

    private suspend fun executeStep(step: UpdateStep): Install? {
        if (step.self) {
            installManager.state.first { states -> states.values.none { it.isInProgress } }
            if (!stillGoing()) return null
        }
        batchProgress.startPackage(step.key)
        logStep("started", step.key)
        publishStep()
        val install = try {
            step.download()
        } catch (e: Exception) {
            e.exceptCancellation()
            Log.w(TAG, "Update failed for ${step.key}", e)
            null
        }
        if (install == null) {
            finishStep(step)
            return null
        }
        return {
            try {
                install()
            } catch (e: Exception) {
                e.exceptCancellation()
                Log.w(TAG, "Install failed for ${step.key}", e)
            }
            finishStep(step)
        }
    }

    private suspend fun finishStep(step: UpdateStep) {
        batchProgress.finishPackage(step.key)
        logStep("done with", step.key)
        publishStep()
    }

    /**
     * Moves the notification count along. One at a time: the packages running together
     * would otherwise publish over each other out of order.
     */
    private suspend fun publishStep() = stepPublishing.withLock {
        val state = batchProgress.state.value ?: return@withLock
        showBatchStep(R.string.batch_updating_FORMAT, state.position, state.count)
    }

    private val stepPublishing = Mutex()

    /** A catalogue app, asked again at its turn rather than trusted from when Update all was tapped: an
     *  app updated by hand meanwhile, from its own page, was downloaded and installed a second time. */
    private suspend fun downloadCatalogueApp(packageName: String): Install? {
        if (packageName !in pendingUpdates.cataloguePackages()) {
            logSkippedAsUpToDate()
            return null
        }
        return downloadOne(packageName)
    }

    /** The same as [downloadCatalogueApp], with the source's record as it is now rather than as it was. */
    private suspend fun downloadExternalApp(app: ExternalApp): Install? {
        val current = pendingUpdates.externalApps().firstOrNull { it.key == app.key }
        if (current == null) {
            logSkippedAsUpToDate()
            return null
        }
        return downloadOneExternal(current)
    }

    private fun logStep(what: String, key: String) {
        if (!BuildConfig.DIAGNOSTICS) return
        val inFlight = batchProgress.state.value?.items?.size ?: 0
        DiagnosticLog.log("Update all: $what $key, $inFlight in flight")
    }

    private fun logSkippedAsUpToDate() {
        if (BuildConfig.DIAGNOSTICS) DiagnosticLog.log("Update all: an app already updated meanwhile, skipped")
    }

    /**
     * One external source. Anything but [ExternalInstallOutcome.STARTED] is a source that cannot be
     * updated on its own (a signature change or a downgrade needing a confirmed uninstall, a release
     * that turns out to be a different package, nothing installed to update); it is skipped rather
     * than aborting the rest, and stays listed for the user to carry out from its own page.
     */
    private suspend fun downloadOneExternal(app: ExternalApp): Install? {
        val download = externalInstaller.downloadLatest(
            app = app,
            onDownload = { read, total -> batchProgress.reportDownload(app.key, read.value, total?.value) },
        )
        batchProgress.finishDownload(app.key)
        return when (download) {
            is ExternalDownload.Ready -> ({ installOneExternal(download) })
            is ExternalDownload.Skipped -> {
                Log.i(TAG, "Skipped ${app.key}: ${download.outcome}")
                null
            }
        }
    }

    private suspend fun installOneExternal(download: ExternalDownload.Ready) {
        val app = download.app
        // Asked again once downloaded: the batch may have been cancelled, or the app updated by hand,
        // during the download.
        val outcome = externalInstaller.install(download) {
            stillGoing() && pendingUpdates.externalApps().any { it.key == app.key }
        }
        // Over by now unless it waited too long on a confirmation (see ExternalInstaller.install).
        val installed = installManager.state.value[PackageName(download.packageName)] == InstallState.Installed
        if (outcome == ExternalInstallOutcome.STARTED && installed) batchProgress.installedTag(app.key, app.latestTag)
        if (outcome == ExternalInstallOutcome.UP_TO_DATE) logSkippedAsUpToDate()
        if (outcome != ExternalInstallOutcome.STARTED) Log.i(TAG, "Skipped ${app.key}: $outcome")
    }

    private suspend fun downloadOne(packageName: String): Install? {
        // Every release of this package across enabled repos, paired with its repo, or in the one repo
        // the user follows for it.
        val followed = followedSources.current()[packageName] as? FollowedSource.Repository
        val apps = appRepository.getApp(PackageName(packageName)).first()
            .filter { followed == null || it.repoId.toInt() == followed.repoId }
        val candidates = apps.flatMap { app ->
            val repo = repoRepository.getRepo(app.repoId.toInt())
            if (repo != null) app.packages.orEmpty().map { pkg -> pkg to repo } else emptyList()
        }
        val suggested = apps.maxOfOrNull { it.metadata.suggestedVersionCode } ?: 0L
        // Among the builds its pre-release choice offers, like the Updates tab that listed it, and with no
        // repository followed, signed with the installed copy's key when any is.
        val offered = candidates.offeredUnder(appRepository.prereleasesOf(packageName))
        val target = (if (followed == null) offered.preferringInstalledKey(installedSigner(packageName)) else offered)
            .selectForDevice(suggested)
        if (target == null) {
            Log.w(TAG, "No compatible release for $packageName")
            return null
        }
        val (pkg, repo) = target
        // Now that the release is known, an app's version list can mark the row being downloaded.
        batchProgress.setTargetVersion(packageName, pkg.manifest.versionCode)

        // Download and verify first — never touch the installed app until the new APK is in hand.
        val cacheFileName = downloadAndVerify(packageName, pkg, repo) ?: return null
        return { installOne(packageName, pkg, cacheFileName) }
    }

    private suspend fun installOne(packageName: String, pkg: Package, cacheFileName: String) {
        // Asked again once downloaded, and of the device itself rather than the installed-apps table,
        // which only catches up a moment after an install: the app may have been updated by hand, from
        // its own page, during the download.
        val installedNow = applicationContext.packageManager.getPackageInfoCompat(packageName)
        val alreadyCurrent = installedNow != null && (
            installedNow.versionCodeCompat >= pkg.manifest.versionCode ||
                !catalogueReleaseAdvances(
                    installedNow.versionName,
                    installedNow.singleSignature?.calculateHash(),
                    pkg.manifest.versionName,
                    pkg.manifest.signer,
                )
            )
        if (alreadyCurrent) {
            logSkippedAsUpToDate()
            return
        }

        // Cancelled during the download: nothing more of the batch is installed.
        if (!stillGoing()) return

        if (installedWithDifferentSignature(packageName, pkg)) {
            // Android can't update across signers in place. Rather than skip (leaving the user to do
            // it by hand), do the same uninstall-then-reinstall the app page offers: the system asks
            // to confirm the uninstall, then the new version installs automatically.
            Log.i(TAG, "Reinstalling $packageName across a signature change")
            installManager.reinstall(PackageName(packageName), cacheFileName)
        } else if (packageName == applicationContext.packageName) {
            // Omnify itself, last of the batch: handed over and left to it. Its install ends this process,
            // the batch with it if it were still waiting, and WorkManager then ran the whole batch again
            // once Omnify was opened, the button back on it for nothing. The Updates tab stays on the batch
            // while this install runs (see AppListViewModel.isUpdatingAll).
            installManager.install(InstallItem(PackageName(packageName), cacheFileName))
        } else {
            // Done once Android has installed it, not as soon as it is handed over: the batch, and the
            // "Update all" button showing it, would otherwise end while its last installs still run.
            // Bounded as an external source's install is (see ExternalInstaller.install), for one
            // waiting on a confirmation nobody answers.
            val ended = installManager.awaitUnattended {
                installManager.installAndAwait(InstallItem(PackageName(packageName), cacheFileName))
            }
            if (ended == InstallState.Installed) batchProgress.installed(packageName, pkg.manifest.versionCode)
            if (BuildConfig.DIAGNOSTICS) {
                DiagnosticLog.log("Update all: install of $packageName ${ended ?: "not over in time, moving on"}")
            }
        }
    }

    /**
     * Downloads [pkg] from [repo] and checks it against the index hash. Returns the release cache
     * file name on success, or null if the download or verification failed.
     */
    private suspend fun downloadAndVerify(packageName: String, pkg: Package, repo: Repo): String? {
        val cacheFileName = pkg.apk.hash.replace('/', '-') + ".apk"
        // Reuse an already-downloaded, hash-verified APK instead of fetching it again.
        val cachedRelease = Cache.getReleaseFile(applicationContext, cacheFileName)
        if (cachedRelease.exists() && cachedRelease.sha256Hex().equals(pkg.apk.hash, ignoreCase = true)) {
            return cacheFileName
        }
        // V2 index file names start with a slash; join like the sync layer does (concatenate),
        // never Uri.appendPath() which would percent-encode the leading slash.
        val url = repo.address.removeSuffix("/") + "/" + pkg.apk.name.removePrefix("/")
        val partialFile = Cache.getPartialReleaseFile(applicationContext, cacheFileName)
        val response = apkFileDownloader.download(
            url = url,
            target = partialFile,
            headers = {
                repo.authentication?.let { authentication(it.username, it.password) }
            },
        ) { read, total ->
            // The batch downloads outside any screen, so this is the only place the bytes are known.
            // BatchUpdateProgress throttles them; this callback fires far too often to publish raw.
            batchProgress.reportDownload(packageName, read.value, total?.value)
        }
        batchProgress.finishDownload(packageName)
        if (response !is NetworkResponse.Success) {
            Log.w(TAG, "Download failed for ${pkg.apk.name}")
            partialFile.delete()
            return null
        }
        if (!partialFile.sha256Hex().equals(pkg.apk.hash, ignoreCase = true)) {
            Log.w(TAG, "Hash mismatch for ${pkg.apk.name}")
            partialFile.delete()
            return null
        }
        Cache.promoteRelease(applicationContext, cacheFileName)
        return cacheFileName
    }

    /**
     * True when [packageName] is already installed but signed by a key the [pkg] release isn't. The
     * index records each release's signer(s) in [Package.manifest].signer (a SHA-256 of the cert); we
     * compute the installed cert's hash the same way ([singleSignature] + [calculateHash]) so the two
     * are directly comparable via [signerMismatch] — the one shared definition of this comparison (see
     * [com.looker.droidify.data.InstalledIdentityRepository]), which also handles the
     * nothing-to-compare cases (not installed, no declared signer, unreadable signature) as "no
     * conflict" rather than skipping on uncertainty.
     */
    private fun installedWithDifferentSignature(packageName: String, pkg: Package): Boolean =
        signerMismatch(installedSigner(packageName), pkg.manifest.signer)

    /** The fingerprint of the key [packageName]'s copy on the device is signed with, if it is installed. */
    private fun installedSigner(packageName: String): String? = applicationContext.packageManager
        .getPackageInfoCompat(packageName)
        ?.singleSignature
        ?.calculateHash()

    companion object {
        private const val TAG = "UpdateAllWorker"
        private const val KEY_PACKAGES = "packages"
        private const val KEY_EXTERNAL_KEYS = "external_keys"
        private const val AUTO_TAG = "UpdateAllWorker.automatic"

        /**
         * Enqueues a one-shot update of [packageNames] (catalogue) and [externalKeys] (tracked
         * sources); a second tap replaces a queued run.
         */
        suspend fun updateAll(context: Context, packageNames: List<String>, externalKeys: List<String>, followUpdates: Boolean) {
            if (packageNames.isEmpty() && externalKeys.isEmpty()) return
            withContext(Dispatchers.IO) {
                val request = OneTimeWorkRequestBuilder<UpdateAllWorker>()
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                    .addTag(TAG)
                    .build()
                val file = snapshot(context, request.id.toString())
                try {
                    // Only one manual request survives REPLACE. Reclaim abandoned snapshots lazily.
                    file.parentFile?.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7) }
                        ?.forEach { it.delete() }
                    UpdateBatch(packageNames, externalKeys, followUpdates).save(file)
                } catch (e: IOException) {
                    file.delete()
                    Log.e(TAG, "Cannot persist update batch", e)
                    return@withContext
                }
                WorkManager.getInstance(context).enqueueUniqueWork(TAG, BatchOrigin.MANUAL.policy, request)
            }
        }

        private fun snapshot(context: Context, id: String): File =
            File(File(context.noBackupFilesDir, "update-batches").apply { mkdirs() }, id)

        internal fun scheduleAutomatic(context: Context, mode: AutoSync) {
            val request = OneTimeWorkRequestBuilder<UpdateAllWorker>()
                .setConstraints(mode.downloadConstraints())
                .addTag(TAG)
                .addTag(AUTO_TAG)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(TAG, BatchOrigin.AUTOMATIC.policy, request)
        }

        internal fun cancelAutomatic(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(AUTO_TAG)
        }

        /**
         * Stops a running batch. Cancelling the work cancels the coroutine it runs in, so the
         * download in flight is abandoned and [doWork]'s finally clears the on-screen progress. [progress]
         * is told first, as the work only stops a moment later and must not install anything meanwhile.
         *
         * The whole batch, not one app: the run is a single piece of work, so there is no per-app
         * handle to pull. Cancel on an app's page therefore means "stop
         * updating", not "skip this one", which is the plain reading of the button given that the
         * page shows the batch's download as its own.
         */
        fun cancel(context: Context, progress: BatchUpdateProgress) {
            progress.stop()
            WorkManager.getInstance(context).cancelUniqueWork(TAG)
            Log.i(TAG, "Update-all cancelled")
        }

        /** Keep the button locked on the first tap, but not during retry backoff after
         *  process death (notably when MyStore replaces its own APK). */
        fun isUpdating(context: Context): Flow<Boolean> =
            WorkManager.getInstance(context)
                .getWorkInfosByTagFlow(TAG)
                .map { infos ->
                    infos.any {
                        showsBatchProgress(it.state, it.runAttemptCount, automatic = AUTO_TAG in it.tags)
                    }
                }
    }
}

internal fun showsBatchProgress(state: WorkInfo.State, attempts: Int, automatic: Boolean): Boolean =
    state == WorkInfo.State.RUNNING || (state == WorkInfo.State.ENQUEUED && attempts == 0 && !automatic)
