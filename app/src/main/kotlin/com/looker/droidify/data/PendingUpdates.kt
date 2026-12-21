package com.looker.droidify.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.looker.droidify.BuildConfig
import com.looker.droidify.data.model.AppMinimal
import com.looker.droidify.datastore.SettingsRepository
import com.looker.droidify.datastore.get
import com.looker.droidify.datastore.model.SortOrder
import com.looker.droidify.external.ExternalApp
import com.looker.droidify.external.ExternalAppRepository
import com.looker.droidify.external.ExternalRefresher
import com.looker.droidify.external.releaseVersionLabel
import com.looker.droidify.model.InstalledItem
import com.looker.droidify.utility.notifications.UpdateEntry
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapLatest
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "PendingUpdates"

// Legacy, renamed and manually added subscriptions can all offer the running APK. Choose only
// among eligible offers so a hidden, disabled or unfollowed source cannot displace the user's choice.
internal fun List<ExternalApp>.singleSelfUpdate(ownPackage: String): List<ExternalApp> {
    val offers = filter { it.packageName == ownPackage }
    if (offers.size < 2) return this
    val best = offers.maxWith(
        compareBy<ExternalApp> { ExternalApp.isSelfUpdateSource(it.key) }
            .thenBy { it.latestReleaseAt }
            .thenBy { it.key == ExternalApp.CURRENT_KEY },
    )
    val first = indexOfFirst { it.packageName == ownPackage }
    return mapIndexedNotNull { index, app ->
        when {
            index == first -> best
            app.packageName == ownPackage -> null
            else -> app
        }
    }
}

/** Everything with an update waiting at one moment: the catalogue half as package names (the rows to
 *  show are read for them where they are shown) with the version each has installed, the external half
 *  as the sources themselves. */
data class PendingUpdateSet(
    /** Each package with an update waiting, with the version code installed when that was worked out. */
    val catalogue: Map<String, Long>,
    val external: List<ExternalApp>,
    // A new offer must reach collectors even when the installed codes and package set stay the same.
    val offers: Map<String, SuggestedVersion>,
) {
    val cataloguePackages: Set<String> get() = catalogue.keys

    fun withOfferedVersions(rows: List<AppMinimal>): List<AppMinimal> = rows.map { row ->
        val offer = offers[row.packageName.name] ?: return@map row
        row.copy(suggestedVersion = offer.versionName)
    }

    /** How many apps are waiting, whatever a screen's own search or filter happens to show of them. */
    val count: Int get() = cataloguePackages.size + external.size
}

/**
 * What currently has an update waiting, catalogue and external sources alike: the one place that
 * answers it, for the "updates available" notification and for the Updates tab alike.
 *
 * Both used to work it out on their own. The tab combined four flows that each start from an empty
 * placeholder, so for as long as they took to answer it showed an empty list that looked exactly like
 * "everything is up to date", while the notification, built from fresh reads, named real updates.
 * Everything here is read fresh, and [stream] re-reads it whenever one of its inputs changes, so a
 * screen can show the same answer a worker asks for once.
 *
 * Both halves defer to the shared predicates the rules live in: [hasCatalogueUpdate] and
 * [ExternalApp.isUpdatePending].
 */
@Singleton
class PendingUpdates @Inject constructor(
    private val appRepository: AppRepository,
    private val installedRepository: InstalledRepository,
    private val externalAppRepository: ExternalAppRepository,
    private val externalRefresher: ExternalRefresher,
    private val settingsRepository: SettingsRepository,
    private val followedSources: FollowedSources,
    @param:ApplicationContext private val context: Context,
) {

    /**
     * [cataloguePackages] and [externalApps], again whenever something either reads changes: the
     * catalogue (a sync), the installed apps, the tracked sources, which apps the user hid, or which
     * source the user follows for one.
     *
     * Those flows only say that something changed: what to do about it is read fresh each time, so a
     * placeholder can never be mistaken for an answer. The first value is therefore a real one, and
     * nothing is emitted before it: a collector that has not received one yet is still waiting, which is
     * different from there being nothing to update.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val stream: Flow<PendingUpdateSet> = combine(
        appRepository.throttledCatalogChanges,
        installedRepository.getAllStream(),
        externalAppRepository.apps,
        // The apps hidden, and the pre-release choices deciding which builds count as an update.
        settingsRepository.get { Triple(hiddenApps, defaultPrereleases, cataloguePrereleases) },
        followedSources.stored,
    ) { _, _, _, _, _ -> }
        .mapLatest {
            val sides = sides()
            pendingSet(sides, externalApps(sides)).also { pending ->
                if (BuildConfig.TRACES) {
                    Log.d(TAG, "pending: ${pending.cataloguePackages} + ${pending.external.map { it.key }}")
                }
            }
        }
        .distinctUntilChanged()

    /**
     * Installed catalogue apps with a newer device-compatible build available, carrying the name and
     * offered version so a caller can list them to the user without querying again.
     *
     * Apps the user hid are left out, so this matches the Updates tab rather than quietly acting on
     * something that was deliberately taken off every listing. So are apps an external source installed
     * and still accounts for, for the same reason and rather more urgently: what the Updates tab merely
     * shows, this installs on its own, and a version code that means one thing to the catalogue and
     * another to the source it really came from is how that becomes a silent downgrade.
     */
    suspend fun catalogueApps(): List<AppMinimal> {
        val pending = pendingSet(sides(), emptyList())
        if (pending.cataloguePackages.isEmpty()) return emptyList()
        val rows = appRepository.apps(sortOrder = SortOrder.NAME, packageNames = pending.cataloguePackages.toList())
        return pending.withOfferedVersions(rows)
    }

    /** The package names [catalogueApps] lists: the catalogue half of everything waiting. */
    suspend fun cataloguePackages(): Set<String> = catalogueUpdates(sides()).keys

    /** What both halves read to tell which side updates an installed package, read once for the two. */
    private class Sides(
        val hidden: Set<String>,
        val followed: Map<String, FollowedSource>,
        val installedApps: List<InstalledItem>,
        val suggested: Map<String, SuggestedVersion>,
        val externallyOwned: Set<String>,
    )

    private suspend fun sides(): Sides {
        val followed = followedSources.current()
        val installedApps = installedRepository.getAllStream().first()
        val installedSigners = installedApps.associate { it.packageName to it.signature }
        val suggested = appRepository.suggestedVersions(followed = followed, installedSigners = installedSigners)
        return Sides(
            hidden = settingsRepository.get { hiddenApps }.first(),
            followed = followed,
            installedApps = installedApps,
            suggested = suggested,
            externallyOwned = externallySourcedPackages(installedSigners, suggested, followed),
        )
    }

    suspend fun current(): PendingUpdateSet {
        val sides = sides()
        return pendingSet(sides, externalApps(sides))
    }

    private fun pendingSet(sides: Sides, external: List<ExternalApp>): PendingUpdateSet {
        val updates = catalogueUpdates(sides)
        return PendingUpdateSet(updates, external, updates.keys.associateWith { sides.suggested.getValue(it) })
    }

    /** [cataloguePackages], each with the version code installed. */
    private fun catalogueUpdates(sides: Sides): Map<String, Long> = sides.installedApps
        .filter { installed ->
            installed.packageName !in sides.hidden &&
                hasCatalogueUpdate(
                    installedVersionCode = installed.versionCode,
                    installedVersionName = installed.version,
                    installedSigner = installed.signature,
                    isSystemApp = { isSystemApp(installed.packageName) },
                    installedFromExternalSource = installed.packageName in sides.externallyOwned,
                    suggested = sides.suggested[installed.packageName],
                )
        }
        .associate { it.packageName to it.versionCode }

    /**
     * Installed packages a tracked external source, not the catalogue, is responsible for: the one the
     * user follows for it, else by the same rule the Updates tab reads ([externalSourceOwns]).
     *
     * Disabled and muted sources count too, since turning a source off says nothing about where the copy
     * on the device came from. The installed version is read live from the package manager rather than
     * trusted from the source's own record, for the reason [externalApps] gives below.
     */
    private suspend fun externallySourcedPackages(
        installedSigners: Map<String, String>,
        suggested: Map<String, SuggestedVersion>,
        followed: Map<String, FollowedSource>,
    ): Set<String> = externalAppRepository.getApps()
        .mapNotNullTo(mutableSetOf()) { app ->
            val pkg = app.packageName ?: return@mapNotNullTo null
            if (pkg !in installedSigners) return@mapNotNullTo null
            val owns = app.takesUpdates(followed[pkg]) {
                // Another build holding the package name isn't this source's to update.
                !app.isForeignCopy(installedSigners[pkg]) &&
                    externalSourceOwns(
                        ownsInstalled = app.ownsInstalled(externalRefresher.installedVersionName(pkg)),
                        installedSigner = installedSigners[pkg],
                        catalogueSigners = suggested[pkg]?.signers.orEmpty(),
                    )
            }
            pkg.takeIf { owns }
        }

    /**
     * External sources with a newer release than the copy actually on the device.
     *
     * The installed version is read live from the package manager rather than from the source's own
     * record, for the same reason the Updates tab does it: a record can be out of step with reality
     * (installed before the source was tracked, or an install that never really landed), and
     * [ExternalApp.isUpdatePending] uses the live value to settle it. A source that isn't installed at
     * all therefore yields nothing here: automatic updates update, they never install something new.
     * Nor does a source other than the one the user follows for its package, once they follow one.
     *
     * With none followed, a package the catalogue offers too is the catalogue's unless the rule its page
     * reads ([externalSourceOwns]) gives it to the source, the half [catalogueUpdates] stands aside for.
     * Taking every such package listed it twice, once from each side, when neither could tell it was
     * theirs: Étagère, on F-Droid and on framagit.org, installed by hand.
     */
    suspend fun externalApps(): List<ExternalApp> = externalApps(sides())

    private suspend fun externalApps(sides: Sides): List<ExternalApp> =
        externalAppRepository.getApps().filter { app ->
            if (app.key in sides.hidden) return@filter false
            val pkg = app.packageName
            val takes = app.takesUpdates(pkg?.let { sides.followed[it] }) {
                pkg == null || pkg !in sides.suggested || pkg in sides.externallyOwned
            }
            // Another build holding the package name isn't this app installed (see installedVersionOf).
            takes && app.isUpdatePending(externalRefresher.installedVersionOf(app))
        }.singleSelfUpdate(BuildConfig.APPLICATION_ID)

    /**
     * Everything waiting, both halves together, as the name and version pairs a notification lists.
     * Catalogue first, then external sources, each already in its own order.
     */
    suspend fun allAsEntries(): List<UpdateEntry> {
        val catalogue = catalogueApps().map { UpdateEntry(it.name, it.suggestedVersion) }
        val external = externalApps().map {
            UpdateEntry(it.label, releaseVersionLabel(it.latestApkName, it.latestTag))
        }
        return catalogue + external
    }

    private fun isSystemApp(packageName: String): Boolean = runCatching {
        val flags = context.packageManager.getApplicationInfo(packageName, 0).flags
        (flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
    }.getOrDefault(false)
}
