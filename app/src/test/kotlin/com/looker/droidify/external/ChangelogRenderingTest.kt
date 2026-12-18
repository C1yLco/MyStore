package com.looker.droidify.external

import com.looker.droidify.compose.externalApps.CHANGELOG_WINDOW_PX
import com.looker.droidify.compose.externalApps.changelogWindowCount
import com.looker.droidify.translation.MAX_TRANSLATE_CHUNK
import com.looker.droidify.translation.translationChunks
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChangelogRenderingTest {
    @Test
    fun bitwardenSectionsAndPullNumbersStayTogether() {
        val root = "https://github.com/bitwarden/android/pull/"
        val numbers = listOf(7584, 7594, 7616, 7302)
        val markdown = """
            ## v2026.12.0-bwpm
            # Overview
            * Improved account security

            ## What's Changed
            ### ✨ Community Highlight
            * [PM-46511] [PM-41337] fix: use distinct vault icon in ${root}7584
            * [PM-46627] fix: Don't force Key Connector users in ${root}7594
            * [PM-46955] [PM-43426] fix: Read identity titles case-insensitively in ${root}7616
            * [PM-40773] bug: Track accessibility service connection state in ${root}7302
            ### :shipit: Feature Development
            * [PM-45372] feat: Add Navigation3 base classes and tools in ${root}7507
            ### 🐛 Bug fixes
            ### ⚙️ Maintenance
            ### 📦 Dependency Updates
            ### 🎨 Other
            ## New Contributors
            **Builds Source:** https://github.com/bitwarden/android/actions/runs/48397300498
        """.trimIndent()
        val html = renderMarkdownToHtml(markdown)
        assertEquals(listOf(html), splitChangelog(html))
        val wrapped = wrapUrlLabels(html)
        assertTrue("<h3>🚀 Feature Development</h3>" in wrapped)
        assertTrue("runs/<wbr>48397300498" in wrapped)
        for (number in numbers) {
            assertTrue("href=\"$root$number\"" in wrapped)
            assertTrue("pull/<wbr>$number</a>" in wrapped)
        }
        assertEquals(html, wrapped.replace("<wbr>", ""))
    }

    @Test
    fun preserveCodeAttributesTimesAndUnknownNames() {
        val html = renderMarkdownToHtml(
            ":sparkles: :bug: :shipit: 12:30:45 :unknown: `:shipit:`\n\n" +
                "```\n:bug:\n```\n\n<a title=\":lock:\">:lock:</a>",
        )
        assertTrue("✨ 🐛 🚀 12:30:45 :unknown: <code>:shipit:</code>" in html)
        assertTrue("<pre><code>:bug:\n</code></pre>" in html)
        assertTrue("<a title=\":lock:\">🔒</a>" in html)
    }

    @Test
    fun nestedVersionsAndDependencyTitlesDoNotSplitRelease() {
        val first = "<h1>Changelog</h1><h2>[1.2.3]</h2><h3>v2 API</h3><h3>v3 API</h3>"
        val second = "<h2>v1.2.2</h2><h2>Upgrade SDK 35.0</h2><h2>Support v2</h2><p>end</p>"
        assertEquals(listOf(first), splitChangelog(first))
        assertEquals(listOf(first, second), splitChangelog(first + second))
        assertEquals(listOf(second), splitChangelog(second))
    }

    @Test
    fun longTranslationRunsPreserveSeparatorsSurrogatesAndTail() {
        val text = "Intro\n" + "a".repeat(1499) + "🚀" + "paragraph ".repeat(500) + "END"
        val chunks = translationChunks(text)
        assertEquals("Intro\n", chunks.first())
        assertTrue(chunks.all { it.length <= MAX_TRANSLATE_CHUNK && !it.last().isHighSurrogate() })
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun tallDocumentIncludesLastPartialWindow() {
        assertEquals(1, changelogWindowCount(0))
        assertEquals(1, changelogWindowCount(CHANGELOG_WINDOW_PX))
        assertEquals(2, changelogWindowCount(CHANGELOG_WINDOW_PX + 1))
        assertEquals(5, changelogWindowCount(262_143))
    }
}
