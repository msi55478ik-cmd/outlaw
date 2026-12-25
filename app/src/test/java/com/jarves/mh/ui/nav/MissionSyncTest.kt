package com.jarves.mh.ui.nav

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Lane N: the view model ↔ back stack rule and the outlaw://mission deep link. */
@RunWith(RobolectricTestRunner::class)
class MissionSyncTest {
    private val a = Mission("p1", "c1")
    private val b = Mission("p1", "c2")

    @Test fun shellNavigatesOnlyWhenTheViewModelShowsAnotherMission() {
        assertEquals(MissionSync.Action.Navigate, MissionSync.shell(top = null, vm = a))
        assertEquals(MissionSync.Action.Navigate, MissionSync.shell(top = a, vm = b))
        assertEquals(MissionSync.Action.None, MissionSync.shell(top = a, vm = a))
        // Closing a mission never navigates from the shell: the entry pops itself.
        assertEquals(MissionSync.Action.None, MissionSync.shell(top = a, vm = null))
    }

    @Test fun coldDeepLinkOpensThenPopsWhenClosed() {
        val ids = listOf("p1")
        assertEquals(MissionSync.Action.Open(a), MissionSync.entry(a, vm = null, seen = false, projectIds = ids))
        assertEquals(MissionSync.Action.None, MissionSync.entry(a, vm = a, seen = false, projectIds = ids))
        assertEquals(MissionSync.Action.Pop, MissionSync.entry(a, vm = null, seen = true, projectIds = ids))
    }

    @Test fun switchingMissionInsideTheRouteLeavesTheMoveToTheShell() {
        assertEquals(MissionSync.Action.None, MissionSync.entry(a, vm = b, seen = true, projectIds = listOf("p1")))
    }

    @Test fun missingProjectPops() {
        assertEquals(MissionSync.Action.Pop, MissionSync.entry(Mission("gone", "c"), vm = null, seen = false, projectIds = listOf("p1")))
    }

    @Test fun deepLinkRoundTripsAndRejectsOthers() {
        val uri = Uri.parse(OutlawDeepLinks.mission("p 1/x", "c#2"))
        assertEquals(Mission("p 1/x", "c#2"), OutlawDeepLinks.parseMission(uri))
        assertNull(OutlawDeepLinks.parseMission(Uri.parse("outlaw://mission/only-one")))
        assertNull(OutlawDeepLinks.parseMission(Uri.parse("https://mission/p/c")))
        assertNull(OutlawDeepLinks.parseMission(Uri.parse("outlaw://settings/p/c")))
        assertNull(OutlawDeepLinks.parseMission(null))
    }
}
