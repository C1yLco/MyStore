package com.looker.droidify.utility.common

import kotlin.test.Test
import kotlin.test.assertEquals

class SdkLabelTest {
    @Test
    fun `unknown levels use their numeric label`() {
        assertEquals("999", sdkLabel(999))
        assertEquals("-1", sdkLabel(-1))
        assertEquals("4.4W", sdkLabel(20))
    }
}
