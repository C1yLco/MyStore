package com.looker.droidify.external

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Adding a source, and above all whether the store says what it did.
 *
 * It used to skip a source it already tracked without a word, and the one caller that talks to the
 * user went on to say "Added" either way: an app reached from a badge link that was already in the
 * list was reported as added and nothing happened. Making that impossible is the point of the answer
 * these tests are about.
 */
class ExternalSourceStoreTest {

    @TempDir
    lateinit var dir: File

    private fun store(): ExternalAppRepository {
        val context = mockk<Context>()
        every { context.filesDir } returns dir
        return ExternalAppRepository(context)
    }

    private lateinit var repository: ExternalAppRepository

    private val adaway = ExternalApp(owner = "AdAway", repo = "AdAway")

    @Test
    fun `retiring Omnify keeps the current subscription on disk`() = runTest {
        val current = ExternalApp(owner = "C1yLco", repo = "MyStore", label = "Custom", enabled = false)
        val old = current.copy(repo = "Omnify", enabled = true)
        File(dir, "external_apps.json").writeText(kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(ExternalApp.serializer()), listOf(old, adaway, current),
        ))
        repository.retireOmnifySource()
        repository.retireOmnifySource()
        assertEquals(listOf(adaway, current), store().getApps())
    }

    @Test
    fun `legacy only is renamed without resetting preferences`() = runTest {
        val old = ExternalApp(owner = "C1yLco", repo = "Omnify", enabled = false, label = "Personal")
        repository.addApp(old)
        repository.retireOmnifySource()
        assertEquals(listOf(old.copy(repo = "MyStore")), store().getApps())
    }

    @BeforeEach
    fun setUp() {
        repository = store()
    }

    @Test
    fun `late lookup and install preserve newer source preferences`() = runTest {
        repository.addApp(adaway)
        val edited = adaway.copy(enabled = false, apkFilter = "mobile", nameOverridden = true, label = "Mine")
        repository.updateApp(adaway.key) { edited }
        repository.updateApp(adaway.key) { current ->
            assertFalse(current.acceptsLookupFrom(adaway))
            current.copy(installedTag = "v1")
        }
        assertEquals(edited.copy(installedTag = "v1"), store().getApps().single())
        assertFalse(adaway.copy(latestTag = "v2").acceptsLookupFrom(adaway))
        assertTrue(adaway.copy(installedTag = "v1").acceptsLookupFrom(adaway))
    }

    @Test
    fun `a moved account source remembers the original discovery across edits`() = runTest {
        val original = adaway.copy(accountKey = "GITHUB/AdAway")
        repository.addApp(original)
        val first = requireNotNull(repository.moveApp(original.key, requireNotNull(parseExternalSource("user/first"))))
        repository.moveApp(first.key, requireNotNull(parseExternalSource("user/second")))
        val moved = store().getApps().single()
        assertEquals(null, moved.accountKey)
        assertEquals(original.repoKey, moved.movedFromAccountRepo)
    }

    @Test
    fun `moving a variant preserves settings and drops old release data even after a late write`() = runTest {
        val configured = adaway.copy(
            packageName = "org.example.app",
            installedTag = "v1",
            label = "Custom",
            nameOverridden = true,
            variant = "mobile",
            apkFilter = "arm64",
            versionIncludeFilter = "mobile",
            versionExcludeFilter = "nightly",
            prereleases = PrereleaseMode.BOTH,
            muteUpdates = true,
            repoIconUrl = "https://example.org/custom.png",
            iconOverridden = true,
            iconChecked = true,
            adaptiveIconChecked = true,
        )
        val old = configured.copy(latestTag = "v2", latestApkUrl = "old.apk", latestApkSigners = listOf("old"))
        repository.addApp(old)
        val url = requireNotNull(trackingAddress(" https://gitlab.com/group/team/new.git/-/releases?ref=abc "))
        val ref = requireNotNull(parseExternalSource(url))
        val moved = repository.moveApp(old.key, ref)
        assertEquals("GITLAB/group/team/new#mobile", moved?.key)
        repository.updateApp(old.key) { old }
        assertEquals(
            listOf(configured.copy(provider = SourceProvider.GITLAB, owner = "group/team", repo = "new")),
            store().getApps(),
        )
    }

    @Test
    fun `duplicate destination leaves both sources unchanged and equivalent URL is a no-op`() = runTest {
        val other = ExternalApp(provider = SourceProvider.CODEBERG, owner = "user", repo = "project")
        repository.addApp(adaway)
        repository.addApp(other)
        val duplicate = requireNotNull(parseExternalSource("https://codeberg.org/user/project.git"))
        assertEquals(null, repository.moveApp(adaway.key, duplicate))
        assertEquals(adaway, repository.moveApp(adaway.key, requireNotNull(parseExternalSource(adaway.webUrl))))
        assertEquals(listOf(adaway, other), store().getApps())
    }

    @Test
    fun `invalid tracking addresses are rejected before resolution`() {
        for (input in listOf("", "https://github.com/owner", "ftp://github.com/a/b", "bad url/x", "a/..", "https:///a/b")) {
            assertEquals(null, trackingAddress(input), input)
        }
        assertEquals("owner/repo", trackingAddress("owner/repo"))
    }

    @Test
    fun `a source that is not tracked yet is added, and says so`() = runTest {
        assertTrue(repository.addApp(adaway))

        assertEquals(listOf(adaway.key), repository.getApps().map { it.key })
    }

    @Test
    fun `the same source twice says no the second time and stays one entry`() = runTest {
        assertTrue(repository.addApp(adaway))

        assertFalse(repository.addApp(adaway), "the second add cannot report success")
        assertEquals(1, repository.getApps().size)
    }

    @Test
    fun `the answer is about the key, not the rest of the entry`() = runTest {
        repository.addApp(adaway)

        // Same repository, renamed and re-configured: still the same source, so still not an add.
        val again = adaway.copy(label = "AdAway (custom)", nameOverridden = true, muteUpdates = true)
        assertFalse(repository.addApp(again))
        assertEquals("AdAway", repository.getApps().single().label, "the tracked entry is untouched")
    }

    @Test
    fun `another repository of the same owner is its own source`() = runTest {
        assertTrue(repository.addApp(adaway))

        assertTrue(repository.addApp(ExternalApp(owner = "AdAway", repo = "AdAway-fork")))
        assertEquals(2, repository.getApps().size)
    }

    @Test
    fun `a source already on disk is recognised by a store that has read nothing yet`() = runTest {
        // The whole bug: the caller checked a list it held in memory, which is empty until a screen has
        // asked for it, and an add arriving from a badge link arrives before that. The store itself
        // reads what is really there, which is why its answer is the one to believe.
        repository.addApp(adaway)

        val fresh = store()
        assertFalse(fresh.addApp(adaway), "a fresh store must still see what is already saved")
        assertEquals(1, fresh.getApps().size)
    }

    @Test
    fun `what was added survives a restart`() = runTest {
        repository.addApp(adaway)
        repository.addApp(ExternalApp(owner = "Zverik", repo = "every_door"))

        val fresh = store()
        assertEquals(
            listOf("AdAway/AdAway", "Zverik/every_door"),
            fresh.getApps().map { it.path },
        )
    }

    @Test
    fun `an upsert replaces rather than refusing, unlike an add`() = runTest {
        repository.addApp(adaway)

        repository.upsertApp(adaway.copy(label = "AdAway (custom)"))

        assertEquals("AdAway (custom)", repository.getApps().single().label)
        assertEquals(1, repository.getApps().size)
    }

    @Test
    fun `removing a source lets it be added again`() = runTest {
        repository.addApp(adaway)
        repository.removeApp(adaway.key)

        assertTrue(repository.addApp(adaway))
        assertEquals(1, repository.getApps().size)
    }
}
