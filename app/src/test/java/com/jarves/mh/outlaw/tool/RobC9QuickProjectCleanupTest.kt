package com.jarves.mh.outlaw.tool

import com.jarves.mh.ui.QuickProjectCleanup
import com.jarves.mh.ui.QuickProjectCleanup.EMPTY_GRACE_MILLIS
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C9: an old « empty » quick project whose chat file could not be read is never deleted. */
class RobC9QuickProjectCleanupTest {
    private val now = 1_800_000_000_000L
    private val old = now - 30 * EMPTY_GRACE_MILLIS

    @Test fun aDamagedChatFileKeepsTheProject() {
        assertFalse(QuickProjectCleanup.shouldDelete(0, 0, old, now, damagedChatData = true))
    }

    @Test fun withoutDamageTheOldRuleStands() {
        assertTrue(QuickProjectCleanup.shouldDelete(0, 0, old, now, damagedChatData = false))
        assertTrue(QuickProjectCleanup.shouldDelete(0, 0, old, now))
    }
}
