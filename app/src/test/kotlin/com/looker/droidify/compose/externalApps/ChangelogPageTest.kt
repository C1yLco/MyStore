package com.looker.droidify.compose.externalApps

import com.looker.droidify.compose.components.DescriptionTranslation
import com.looker.droidify.compose.components.PageTranslation
import com.looker.droidify.datastore.Settings
import com.looker.droidify.datastore.SettingsRepository
import com.looker.droidify.datastore.model.TranslationEngine
import com.looker.droidify.external.splitChangelog
import com.looker.droidify.translation.TranslationManager
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ChangelogPageTest {
    @Test
    fun `two versions keep intro and subsections with their version`() {
        val first = "<h1>Changes</h1><h2>[2.0]</h2><h3>Fixes</h3><p>New</p>"
        val second = "<h2 id='old'>v1</h2><p>Old</p>"
        assertEquals(listOf(first, second), splitChangelog(first + second))
        assertEquals(listOf(first), splitChangelog(first))
    }

    @Test
    fun `only the first entry gets an automatic request and dismiss cancels every entry`() = runTest {
        val page = ChangelogPage(this) { mockk<PageTranslation>(relaxUnitFun = true) }
        page.load { listOf("new", "older", "oldest") }
        testScheduler.runCurrent()
        val entries = requireNotNull(page.entries.value)
        assertEquals(3, entries.size)
        verify(exactly = 1) { entries.first().translation.autoTranslate("new") }
        entries.drop(1).forEach { entry ->
            verify(exactly = 0) { entry.translation.autoTranslate(any()) }
        }
        page.dismiss()
        entries.forEach { entry -> verify { entry.translation.showOriginal() } }
    }

    @Test
    fun `auto off still permits manual translation and independent toggles`() = runTest {
        val settings = mockk<SettingsRepository>()
        coEvery { settings.getInitial() } returns Settings(translationEngine = TranslationEngine.BERGAMOT, autoTranslate = false)
        val manager = mockk<TranslationManager>()
        coEvery { manager.translateWholeHtml(any(), any(), null) } returns "translated"
        val page = ChangelogPage(this) { PageTranslation(this, manager, settings, mockk(), "Changelog") }
        page.load { listOf("new", "old") }
        testScheduler.runCurrent()
        coVerify(exactly = 0) { manager.detectLanguage(any()) }
        val entries = requireNotNull(page.entries.value)
        for (entry in entries) {
            entry.translation.translate(entry.html)
            entry.translation.state.first { it is DescriptionTranslation.Translated }
        }
        entries.first().translation.showOriginal()
        assertEquals(DescriptionTranslation.Original, entries.first().translation.state.value)
        assertEquals(DescriptionTranslation.Translated("", "translated"), entries.last().translation.state.value)
        page.dismiss()
    }
}
