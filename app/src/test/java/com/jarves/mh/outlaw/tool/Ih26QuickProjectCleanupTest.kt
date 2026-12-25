package com.jarves.mh.outlaw.tool

import com.jarves.mh.ui.QuickProjectCleanup
import com.jarves.mh.ui.QuickProjectCleanup.EMPTY_GRACE_MILLIS
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IH26 (DEV121-N1): an empty « Projet rapide » is no longer deleted on the next start; only once it is 24 h old. */
class Ih26QuickProjectCleanupTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    @Test fun aFreshEmptyQuickProjectSurvivesARestart() {
        assertFalse(QuickProjectCleanup.shouldDelete(0, 0, updatedAtMillis = now - minute, nowMillis = now))
        assertFalse(QuickProjectCleanup.shouldDelete(0, 0, updatedAtMillis = now - EMPTY_GRACE_MILLIS + minute, nowMillis = now))
    }

    @Test fun anEmptyQuickProjectOlderThan24hIsCleanedUp() {
        assertTrue(QuickProjectCleanup.shouldDelete(0, 0, updatedAtMillis = now - EMPTY_GRACE_MILLIS, nowMillis = now))
        assertTrue(QuickProjectCleanup.shouldDelete(0, 0, updatedAtMillis = now - 30L * 24 * 60 * minute, nowMillis = now))
    }

    @Test fun aQuickProjectWithAMessageOrAFileIsNeverDeleted() {
        val old = now - 365L * 24 * 60 * minute
        assertFalse(QuickProjectCleanup.shouldDelete(1, 0, old, now))
        assertFalse(QuickProjectCleanup.shouldDelete(0, 1, old, now))
    }

    @Test fun aTimestampInTheFutureCountsAsNew() {
        assertFalse(QuickProjectCleanup.shouldDelete(0, 0, updatedAtMillis = now + 5 * minute, nowMillis = now))
    }

    /** The start-up cleanup in MainViewModel goes through the 24 h rule, not the old « empty = delete ». */
    @Test fun theStartupCleanupUsesTheRule() {
        val vm = listOf(File("src/main/java/com/jarves/mh/ui/MainViewModel.kt"), File("app/src/main/java/com/jarves/mh/ui/MainViewModel.kt"))
            .first { it.exists() }.readText()
        assertTrue(vm.contains("QuickProjectCleanup.shouldDelete(userMessages, userFiles, project.updatedAtMillis"))
        assertFalse(vm.contains("val keep = userMessages > 0 || userFiles > 0"))
    }
}
