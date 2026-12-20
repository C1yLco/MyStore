package com.looker.droidify.external

import com.looker.droidify.datastore.Settings
import com.looker.droidify.datastore.SettingsRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BugeReleaseHistoryTest {
    @TempDir
    lateinit var cacheDir: File

    private val versions = listOf(
        "14.102.170", "14.100.170", "14.98.169", "14.97.168", "14.96.167",
        "13.95.164", "13.95.162", "13.93.161", "13.92.158", "13.92.156",
    )
    private val legacy = ExternalApp(
        owner = "BugeStudioTeam",
        repo = "Buge-App-Manager",
        variant = "appmanager13",
        versionIncludeFilter = "AppManager13.",
        latestTag = "AppManager13.95.164",
        installedTag = "AppManager13.95.164",
    )

    private fun reload(app: ExternalApp) =
        Json.decodeFromString(StoredExternalAppSerializer, Json.encodeToString(ExternalApp.serializer(), app))

    @Test
    fun `reloading a tracked family restores the five missing GitHub releases`() = runTest {
        val response = versions.joinToString(prefix = "[", postfix = "]") { version ->
            val tag = "AppManager$version"
            val apk = "BugeAppManager-v$version-release.apk"
            val url = "https://github.com/BugeStudioTeam/Buge-App-Manager/releases/download/$tag/$apk"
            """
            {"tag_name":"$tag","name":"Buge App Manager $version","draft":false,"prerelease":false,
             "assets":[{"name":"$apk","browser_download_url":"$url"}]}
            """.trimIndent()
        }
        val settings = mockk<SettingsRepository>()
        coEvery { settings.getInitial() } returns Settings()
        val client = HttpClient(MockEngine { respond(response) })
        try {
            val api = ExternalApi(client, settings, ConditionalGetCache(cacheDir), backgroundScope)
            val old = api.releaseHistory(legacy, limit = 5).releases
            assertEquals(legacy.installedTag, old.first().tag)

            val app = reload(legacy)
            assertEquals(legacy.copy(versionIncludeFilter = "AppManager"), app)
            assertEquals(app, reload(app))
            val history = api.releaseHistory(app, limit = versions.size)
            val releases = history.releases
            assertEquals("AppManager14.102.170", history.offer?.tag)
            assertEquals(versions.map { "AppManager$it" }, releases.map { it.tag })
            assertEquals("BugeAppManager-v14.102.170-release.apk", releases.first().assets.single().name)
            assertTrue(appFamilies(releases, app.repo).isEmpty())
        } finally {
            client.close()
        }
    }

    @Test
    fun `manual filters and unrelated variants survive reload`() {
        for (app in listOf(legacy.copy(variant = ""), legacy.copy(versionIncludeFilter = "13.95"))) {
            assertEquals(app, reload(app))
        }
    }
}
