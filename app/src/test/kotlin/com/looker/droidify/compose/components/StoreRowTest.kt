package com.looker.droidify.compose.components

import kotlin.test.Test
import kotlin.test.assertEquals

class StoreRowTest {
    @Test
    fun installedAndTargetVersionsAreDistinct() {
        assertEquals("1.0 → 1.1 · F-Droid", storeRowText("1.0", "1.1", "F-Droid", null))
        assertEquals("1.1 · GitHub", storeRowText("1.1", "1.1", "GitHub", ""))
    }

    @Test
    fun partialMetadataHasNoDanglingSeparators() {
        assertEquals("RSS 阅读器", storeRowText(null, "", " ", "RSS 阅读器"))
        assertEquals("", storeRowText(null, null, "", null))
    }
}
