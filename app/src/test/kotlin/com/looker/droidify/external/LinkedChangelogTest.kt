package com.looker.droidify.external

import com.looker.droidify.data.model.Links
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Reading a catalogue app's changelog link as something the app can show itself. */
class LinkedChangelogTest {

    @Test
    fun `a GitHub releases page is read from its release notes`() {
        assertEquals(
            LinkedChangelog.Releases(SourceProvider.GITHUB, "Kunzisoft", "KeePassDX"),
            linkedChangelog("https://github.com/Kunzisoft/KeePassDX/releases"),
        )
        assertEquals(
            LinkedChangelog.Releases(SourceProvider.GITHUB, "owner", "repo"),
            linkedChangelog("https://github.com/owner/repo/releases/latest"),
        )
    }

    @Test
    fun `a GitHub file page is read raw, relative to its folder`() {
        assertEquals(
            LinkedChangelog.File(
                rawUrl = "https://raw.githubusercontent.com/owner/repo/HEAD/docs/CHANGELOG.md",
                baseUrl = "https://raw.githubusercontent.com/owner/repo/HEAD/docs/",
            ),
            linkedChangelog("https://github.com/owner/repo/blob/HEAD/docs/CHANGELOG.md"),
        )
        assertEquals(
            LinkedChangelog.File(
                rawUrl = "https://raw.githubusercontent.com/owner/repo/HEAD/CHANGELOG",
                baseUrl = "https://raw.githubusercontent.com/owner/repo/HEAD/",
            ),
            linkedChangelog("https://raw.githubusercontent.com/owner/repo/HEAD/CHANGELOG"),
        )
    }

    @Test
    fun `GitLab keeps nested groups`() {
        assertEquals(
            LinkedChangelog.Releases(SourceProvider.GITLAB, "group/sub", "repo"),
            linkedChangelog("https://gitlab.com/group/sub/repo/-/releases"),
        )
        assertEquals(
            LinkedChangelog.File(
                rawUrl = "https://gitlab.com/group/repo/-/raw/main/CHANGELOG.md",
                baseUrl = "https://gitlab.com/group/repo/-/raw/main/",
            ),
            linkedChangelog("https://gitlab.com/group/repo/-/blob/main/CHANGELOG.md"),
        )
    }

    @Test
    fun `a Codeberg file comes from its API, its images from the web raw path`() {
        assertEquals(
            LinkedChangelog.File(
                rawUrl = "https://codeberg.org/api/v1/repos/owner/repo/raw/CHANGELOG.md?ref=main",
                baseUrl = "https://codeberg.org/owner/repo/raw/branch/main/",
            ),
            linkedChangelog("https://codeberg.org/owner/repo/src/branch/main/CHANGELOG.md"),
        )
        assertEquals(
            LinkedChangelog.Releases(SourceProvider.CODEBERG, "owner", "repo"),
            linkedChangelog("https://codeberg.org/owner/repo/releases"),
        )
    }

    @Test
    fun `other links stay in the browser`() {
        listOf(
            "https://gitlab.com/souch/SMP/tags",
            "https://github.com/jroal/a2dpvolume/wiki/Log-of-Updates",
            "https://github.com/owner/repo/tree/master/fastlane/metadata/android/en-US/changelogs",
            "https://eddyizm.github.io/tempus/CHANGELOG.html",
            "https://github.com/owner/repo/blob/main/docs/changelog.html",
            "https://framagit.org/owner/repo/-/releases",
            "not a url",
        ).forEach { assertNull(linkedChangelog(it), it) }
    }

    @Test
    fun `GitHub source links identify projects regardless of subpage`() {
        val expected = LinkedChangelog.Releases(SourceProvider.GITHUB, "session-foundation", "session-android")
        for (url in listOf(
            "https://www.github.com/session-foundation/session-android",
            " http://GITHUB.COM/session-foundation/session-android.git/ ",
            "https://github.com/session-foundation/session-android/tree/main/app",
            "https://github.com/session-foundation/session-android/releases/latest?x=1",
        )) {
            assertEquals(expected, githubChangelogFallback("", Links(sourceCode = url)))
        }
        val issues = "https://github.com/session-foundation/session-android/issues"
        assertEquals(expected, githubChangelogFallback(null, Links(sourceCode = "bad url", issueTracker = issues)))
    }

    @Test
    fun `catalogue notes and explicit links take precedence over inferred releases`() {
        val links = Links(sourceCode = "https://github.com/a/b", issueTracker = "https://github.com/x/y/issues")
        assertNull(githubChangelogFallback("notes", links))
        assertNull(githubChangelogFallback("", links.copy(changelog = "https://example.org/news")))
        assertEquals(
            LinkedChangelog.Releases(SourceProvider.GITHUB, "a", "b"),
            githubChangelogFallback(" ", links.copy(changelog = " ")),
        )
    }

    @Test
    fun `invalid or unrelated project URLs are ignored`() {
        for (url in listOf(
            "git://github.com/a/b", "https://github.com.evil.org/a/b", "https://gitlab.com/a/b",
            "https://github.com/a", "https://github.com/a/.git", "https://github.com/a/..",
        )) {
            assertNull(githubChangelogFallback(null, Links(sourceCode = url)))
        }
    }

    private fun notes(tag: String, preview: Boolean = false) =
        Release(tag, null, preview, emptyList(), body = "notes")

    @Test
    fun `version matches complete tags with common prefixes`() {
        val latest = notes("11.2.3")
        for (tag in listOf("1.2.3", "v1.2.3", "V1.2.3", "release-v1.2.3", "android/1.2.3", "version_1.2.3")) {
            val match = notes(tag)
            assertEquals(listOf(match, latest), listOf(latest, match).changelogReleases("v1.2.3"))
        }
    }

    @Test
    fun `pin a matching release and keep other nonblank notes newest first`() {
        val preview = notes("v3.0-rc1", preview = true)
        val stable = notes("v2.0")
        val blank = notes("v2.1").copy(body = " ")
        val older = notes("1.0")
        val releases = listOf(preview, blank, stable, older)
        val newestFirst = listOf(preview, stable, older)
        assertEquals(listOf(stable, preview, older), releases.changelogReleases("2.0"))
        assertEquals(newestFirst, releases.changelogReleases("3.0-rc1"))
        assertEquals(newestFirst, releases.changelogReleases("2.1"))
        assertEquals(newestFirst, releases.changelogReleases(null))
        assertEquals(emptyList(), listOf(blank).changelogReleases("2.1"))
        assertEquals(emptyList(), emptyList<Release>().changelogReleases(null))
    }
}
