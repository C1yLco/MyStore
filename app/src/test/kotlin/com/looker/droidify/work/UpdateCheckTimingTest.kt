package com.looker.droidify.work

import com.looker.droidify.datastore.model.AutoSync
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class UpdateCheckTimingTest {

    private val now = 100.days.inWholeMilliseconds

    private fun hoursAgo(hours: Int) = now - hours.hours.inWholeMilliseconds

    @Test
    fun `disabled checks stay off even without history or after a long absence`() {
        assertFalse(isAutomaticCheckDue(AutoSync.NEVER, null, 3.hours, now))
        assertFalse(isAutomaticCheckDue(AutoSync.NEVER, hoursAgo(48), 3.hours, now))
    }

    @Test
    fun `all automatic modes wait for the full interval after a completed check`() {
        for (mode in listOf(AutoSync.ALWAYS, AutoSync.WIFI_ONLY, AutoSync.WIFI_PLUGGED_IN)) {
            assertTrue(isAutomaticCheckDue(mode, null, 3.hours, now))
            assertFalse(isAutomaticCheckDue(mode, hoursAgo(3) + 1, 3.hours, now))
            assertTrue(isAutomaticCheckDue(mode, hoursAgo(3), 3.hours, now))
        }
    }

    @Test
    fun `a check is due once the chosen frequency has gone by`() {
        assertFalse(isCheckDue(hoursAgo(11), 12.hours, now))
        assertTrue(isCheckDue(hoursAgo(12), 12.hours, now))
        assertFalse(isCheckDue(hoursAgo(12), 1.days, now))
    }

    @Test
    fun `a device with no finished check is owed one`() {
        assertTrue(isCheckDue(null, 12.hours, now))
    }

    @Test
    fun `a frequent check is given a full day before counting as stopped`() {
        assertFalse(isBackgroundStalled(hoursAgo(23), 1.hours, now))
        assertTrue(isBackgroundStalled(hoursAgo(24), 1.hours, now))
        assertFalse(isBackgroundStalled(hoursAgo(23), 3.hours, now))
        assertTrue(isBackgroundStalled(hoursAgo(24), 3.hours, now))
    }

    @Test
    fun `background checks count as stopped after two missed runs and a margin`() {
        assertFalse(isBackgroundStalled(hoursAgo(23), 6.hours, now))
        assertTrue(isBackgroundStalled(hoursAgo(24), 6.hours, now))
        assertFalse(isBackgroundStalled(hoursAgo(35), 12.hours, now))
        assertTrue(isBackgroundStalled(hoursAgo(36), 12.hours, now))
        assertFalse(isBackgroundStalled(hoursAgo(59), 1.days, now))
        assertTrue(isBackgroundStalled(hoursAgo(60), 1.days, now))
    }
}
