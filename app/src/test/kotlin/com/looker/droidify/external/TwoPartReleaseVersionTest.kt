package com.looker.droidify.external

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * MyStore is released as two-part versions ("1.0", "1.1", ... "1.9", "2.0") under tags such as "v1.0",
 * with the signed APK named "MyStore-v1.0.apk". The built-in update check reads the version out of
 * those names, so they have to parse and order like any other dotted version.
 */
class TwoPartReleaseVersionTest {

    @Test
    fun `a two-part tag and apk name read as their version`() {
        assertEquals("1.0", dottedVersionOrNull("MyStore-v1.0.apk"))
        assertEquals("1.0", dottedVersionOrNull("v1.0"))
        assertEquals("1.0", releaseVersionLabel("MyStore-v1.0.apk", "v1.0"))
        assertEquals("0.9", installedVersionOrNull("0.9"))
    }

    @Test
    fun `two-part versions order numerically across the carry`() {
        assertTrue(compareVersionStrings("1.0", "0.9") > 0)
        assertTrue(compareVersionStrings("2.0", "1.9") > 0)
        assertTrue(compareVersionStrings("1.10", "1.9") > 0)
        assertEquals(0, compareVersionStrings("1.1", "1.1"))
    }
}
