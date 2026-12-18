package com.looker.droidify.compose.externalApps

import com.looker.droidify.compose.components.PageTranslation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class ChangelogPage(
    private val scope: CoroutineScope,
    private val createTranslation: () -> PageTranslation,
) {
    class Entry(val html: String, val translation: PageTranslation)

    // Null while loading, empty when unavailable. Entries own their jobs even when scrolled off screen.
    private val _entries = MutableStateFlow<List<Entry>?>(null)
    val entries = _entries.asStateFlow()
    private var job: Job? = null

    fun load(fetch: suspend () -> List<String>?) {
        dismiss()
        job = scope.launch {
            val versions = fetch().orEmpty()
            ensureActive()
            val entries = versions.filterNot { it.isBlank() }.map { Entry(it, createTranslation()) }
            _entries.value = entries
            entries.firstOrNull()?.let { it.translation.autoTranslate(it.html) }
        }
    }

    fun dismiss() {
        job?.cancel()
        _entries.value?.forEach { it.translation.showOriginal() }
        _entries.value = null
    }
}
