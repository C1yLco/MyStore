package com.looker.droidify.external

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Persists the user's tracked external app sources as a JSON file in the app's storage. Mirrors
 * [com.looker.droidify.datastore.CustomButtonRepository] so we avoid a Room schema migration for
 * what is a short, user-managed list.
 */
@Singleton
class ExternalAppRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val mutex = Mutex()
    private var isLoaded = false
    private val _apps = MutableStateFlow<List<ExternalApp>>(emptyList())

    private var isAccountsLoaded = false
    private val _accounts = MutableStateFlow<List<ExternalAccount>>(emptyList())

    val apps: Flow<List<ExternalApp>> = flow {
        ensureLoaded()
        emitAll(_apps)
    }

    /** The sources as they stand, without waiting: empty until [apps] or [getApps] has loaded them. */
    val loadedApps: List<ExternalApp> get() = _apps.value

    /** Tracked whole-account sources (each expands to several [apps]). */
    val accounts: Flow<List<ExternalAccount>> = flow {
        ensureAccountsLoaded()
        emitAll(_accounts)
    }

    suspend fun getApps(): List<ExternalApp> {
        ensureLoaded()
        return _apps.value
    }

    suspend fun getAccounts(): List<ExternalAccount> {
        ensureAccountsLoaded()
        return _accounts.value
    }

    /**
     * Adds [app] unless an entry with the same key is already tracked, and says which of the two
     * happened.
     *
     * The answer is the point: this used to skip a duplicate in silence, and the one caller that tells
     * the user anything went on to say "Added" either way. A seeding pass that means to skip quietly
     * simply ignores it.
     */
    suspend fun addApp(app: ExternalApp): Boolean = mutex.withLock {
        ensureLoadedInternal()
        if (_apps.value.any { it.key == app.key }) return@withLock false
        if (ExternalApp.isSelfUpdateSource(app.key) && hasSelfUpdateSource()) {
            return@withLock false
        }
        val updated = _apps.value + app
        saveToFile(updated)
        _apps.value = updated
        true
    }

    private fun hasSelfUpdateSource() = _apps.value.any { ExternalApp.isSelfUpdateSource(it.key) }

    /** Replaces the tracked app sharing [ExternalApp.key], or adds it when absent. */
    suspend fun upsertApp(app: ExternalApp) {
        mutex.withLock {
            ensureLoadedInternal()
            val updated = if (_apps.value.any { it.key == app.key }) {
                _apps.value.map { if (it.key == app.key) app else it }
            } else {
                if (ExternalApp.isSelfUpdateSource(app.key) && hasSelfUpdateSource()) return
                _apps.value + app
            }
            saveToFile(updated)
            _apps.value = updated
        }
    }

    /** A null result means another entry owns the destination. Check and replace under one lock. */
    internal suspend fun moveApp(key: String, ref: ExternalSourceRef): ExternalApp? = mutex.withLock {
        ensureLoadedInternal()
        val apps = _apps.value
        val current = apps.firstOrNull { it.key == key } ?: throw IOException("Missing external source")
        val moved = current.retarget(ref)
        if (moved.key == key) return@withLock current
        val duplicate = apps.any { other ->
            other.key != key && other.repoKey.equals(moved.repoKey, ignoreCase = true)
        }
        if (duplicate) return@withLock null
        val updated = apps.map { if (it.key == key) moved else it }
        replaceApps(updated)
        moved
    }

    internal suspend fun retireOmnifySource() = mutex.withLock {
        ensureLoadedInternal()
        val apps = _apps.value
        val legacy = apps.firstOrNull { it.key == ExternalApp.OMNIFY_REPO_KEY } ?: return@withLock
        val keepCurrent = apps.any { it.key == ExternalApp.CURRENT_KEY }
        val updated = apps.filterNot { it.key == ExternalApp.OMNIFY_REPO_KEY }.toMutableList()
        if (!keepCurrent) {
            updated.add(apps.indexOf(legacy), legacy.copy(repo = "MyStore",
                label = if (legacy.label == "Omnify") "MyStore" else legacy.label))
        }
        replaceApps(updated)
    }

    private suspend fun replaceApps(updated: List<ExternalApp>) {
        withContext(Dispatchers.IO) {
            val file = File(context.filesDir, FILE_NAME)
            val temp = File(context.filesDir, "$FILE_NAME.tmp")
            temp.writeText(json.encodeToString(ListSerializer(ExternalApp.serializer()), updated))
            if (!temp.renameTo(file)) throw IOException("Cannot replace $FILE_NAME")
            _apps.value = updated
        }
    }

    suspend fun removeApp(key: String) {
        mutex.withLock {
            ensureLoadedInternal()
            val updated = _apps.value.filter { it.key != key }
            saveToFile(updated)
            _apps.value = updated
        }
    }

    /** Replaces the source [key] with what [transform] makes of it, in one write; nothing once it is gone. */
    suspend fun updateApp(key: String, transform: (ExternalApp) -> ExternalApp) {
        editApp(key, transform)
    }

    internal suspend fun editApp(key: String, transform: (ExternalApp) -> ExternalApp): ExternalApp? =
        mutex.withLock {
            ensureLoadedInternal()
            val current = _apps.value.firstOrNull { it.key == key } ?: return@withLock null
            val edited = transform(current)
            if (edited != current) {
                val updated = _apps.value.map { if (it.key == key) edited else it }
                saveToFile(updated)
                _apps.value = updated
            }
            edited
        }

    /** Gives every source the pre-release choice [mode], in one write. */
    suspend fun setPrereleasesOfAll(mode: PrereleaseMode) {
        mutex.withLock {
            ensureLoadedInternal()
            val updated = _apps.value.map { it.copy(prereleases = mode) }
            saveToFile(updated)
            _apps.value = updated
        }
    }

    /** Adds or replaces several apps in one write (used when an account discovers many repos). */
    suspend fun upsertApps(apps: List<ExternalApp>) {
        if (apps.isEmpty()) return
        mutex.withLock {
            ensureLoadedInternal()
            val byKey = apps.associateBy { it.key }
            val replaced = _apps.value.map { byKey[it.key] ?: it }
            val existingKeys = _apps.value.map { it.key }.toSet()
            // Account discovery and imports can supply the other spelling of an existing source.
            var hasSelf = hasSelfUpdateSource()
            val added = apps.filter { app ->
                if (app.key in existingKeys) return@filter false
                if (ExternalApp.isSelfUpdateSource(app.key)) {
                    if (hasSelf) return@filter false
                    hasSelf = true
                }
                true
            }
            val updated = replaced + added
            saveToFile(updated)
            _apps.value = updated
        }
    }

    /** Removes every app discovered from the account with [accountKey]. */
    suspend fun removeAppsByAccount(accountKey: String) {
        mutex.withLock {
            ensureLoadedInternal()
            val updated = _apps.value.filterNot { it.accountKey == accountKey }
            saveToFile(updated)
            _apps.value = updated
        }
    }

    /** Sets the enabled flag on every app of the account with [accountKey] (cascades the toggle). */
    suspend fun setAccountAppsEnabled(accountKey: String, enabled: Boolean) {
        mutex.withLock {
            ensureLoadedInternal()
            val updated = _apps.value.map {
                if (it.accountKey == accountKey && it.enabled != enabled) it.copy(enabled = enabled) else it
            }
            saveToFile(updated)
            _apps.value = updated
        }
    }

    /** Adds or replaces the account sharing [ExternalAccount.key]. */
    suspend fun upsertAccount(account: ExternalAccount) {
        mutex.withLock {
            ensureAccountsLoadedInternal()
            val updated = if (_accounts.value.any { it.key == account.key }) {
                _accounts.value.map { if (it.key == account.key) account else it }
            } else {
                if (ExternalAccount.isMaintainerAccount(account.key) &&
                    _accounts.value.any { ExternalAccount.isMaintainerAccount(it.key) }
                ) return
                _accounts.value + account
            }
            saveAccountsToFile(updated)
            _accounts.value = updated
        }
    }

    suspend fun removeAccount(key: String) {
        mutex.withLock {
            ensureAccountsLoadedInternal()
            val updated = _accounts.value.filter { it.key != key }
            saveAccountsToFile(updated)
            _accounts.value = updated
        }
    }

    private suspend fun ensureLoaded() {
        if (!isLoaded) {
            mutex.withLock { ensureLoadedInternal() }
        }
    }

    private suspend fun ensureLoadedInternal() {
        if (!isLoaded) {
            _apps.value = loadFromFile()
            isLoaded = true
        }
    }

    private suspend fun ensureAccountsLoaded() {
        if (!isAccountsLoaded) {
            mutex.withLock { ensureAccountsLoadedInternal() }
        }
    }

    private suspend fun ensureAccountsLoadedInternal() {
        if (!isAccountsLoaded) {
            _accounts.value = loadAccountsFromFile()
            isAccountsLoaded = true
        }
    }

    private suspend fun loadAccountsFromFile(): List<ExternalAccount> = withContext(Dispatchers.IO) {
        val file = File(context.filesDir, ACCOUNTS_FILE_NAME)
        if (!file.exists()) return@withContext emptyList()
        try {
            json.decodeFromString(ListSerializer(ExternalAccount.serializer()), file.readText())
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    private suspend fun saveAccountsToFile(accounts: List<ExternalAccount>) = withContext(Dispatchers.IO) {
        try {
            val file = File(context.filesDir, ACCOUNTS_FILE_NAME)
            file.writeText(json.encodeToString(ListSerializer(ExternalAccount.serializer()), accounts))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private suspend fun loadFromFile(): List<ExternalApp> = withContext(Dispatchers.IO) {
        val file = File(context.filesDir, FILE_NAME)
        // One-time migration: the feature was originally GitHub-only and stored its list in
        // github_apps.json. Its JSON is a compatible subset of ExternalApp (provider defaults to
        // GitHub), so we can read it straight in and re-save under the new name.
        if (!file.exists()) {
            val legacy = File(context.filesDir, LEGACY_FILE_NAME)
            if (legacy.exists()) {
                val migrated = decode(legacy)
                if (migrated.isNotEmpty()) saveToFile(migrated)
                runCatching { legacy.delete() }
                return@withContext migrated
            }
            return@withContext emptyList()
        }
        decode(file)
    }

    private fun decode(file: File): List<ExternalApp> = try {
        json.decodeFromString(ListSerializer(StoredExternalAppSerializer), file.readText())
    } catch (e: Exception) {
        e.printStackTrace()
        emptyList()
    }

    private suspend fun saveToFile(apps: List<ExternalApp>) = withContext(Dispatchers.IO) {
        try {
            val file = File(context.filesDir, FILE_NAME)
            file.writeText(json.encodeToString(ListSerializer(ExternalApp.serializer()), apps))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    companion object {
        private const val FILE_NAME = "external_apps.json"
        private const val LEGACY_FILE_NAME = "github_apps.json"
        private const val ACCOUNTS_FILE_NAME = "external_accounts.json"
    }
}
