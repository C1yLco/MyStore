package com.looker.droidify.datastore

import com.looker.droidify.datastore.model.UiStyle
import kotlin.test.Test
import kotlin.test.assertEquals

class UiStyleTest {
    @Test
    fun missingOrUnknownStyleKeepsOriginalAppearance() {
        for (value in listOf(null, "", "FUTURE_STYLE")) {
            assertEquals(UiStyle.DEFAULT, UiStyle.fromPreference(value))
        }
    }

    @Test
    fun allStylesRoundTripByName() {
        UiStyle.entries.forEach { assertEquals(it, UiStyle.fromPreference(it.name)) }
    }
}
