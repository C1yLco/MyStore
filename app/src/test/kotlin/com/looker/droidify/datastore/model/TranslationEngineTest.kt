package com.looker.droidify.datastore.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class TranslationEngineTest {
    @Test
    fun `legacy offline preferences and backups select Mozilla`() {
        assertEquals(TranslationEngine.BERGAMOT, TranslationEngine.fromPreference("MLKIT"))
        assertEquals(TranslationEngine.BERGAMOT, Json.decodeFromString<TranslationEngine>("\"MLKIT\""))
        assertEquals(TranslationEngine.NONE, TranslationEngine.fromPreference(null))
        assertEquals(TranslationEngine.NONE, TranslationEngine.fromPreference("unknown"))
        TranslationEngine.entries.forEach { assertEquals(it, TranslationEngine.fromPreference(it.name)) }
    }
}
