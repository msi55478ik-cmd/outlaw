package com.jarves.mh.ui.f5

import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.ui.poste.PosteModel
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.PosteUiState
import com.jarves.mh.ui.poste.ProjectChip
import com.jarves.mh.ui.poste.RowStatus
import com.jarves.mh.ui.poste.RowTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AUDIT A P1 #33: the drawer searched only Récent's 50 resting chats (no running or queued chat, nothing older, no
 * message bodies, accents counted). Red on beta 3: DrawerFilter over posteUi.recent was the whole search.
 */
class F5DrawerSearchTest {
    private val projects = listOf(ProjectChip("p1", "boutique"))

    @Test fun theModelSearchFindsOlderChatsWithoutAccents() {
        // 60 resting chats: the one searched is the oldest, past Récent's first page.
        val missions = (0 until 60).map { i -> MissionSummary("m$i", "p1", if (i == 0) "Résumé du sprint" else "Chat $i", updatedAt = 1_000L + i) }
        val ui = PosteModel.build(
            PosteModel.Inputs(missions = missions, projects = projects, selectedProjectId = "p1", slot = RunSlots.Slot.Free, searchQuery = "resume", now = 10_000L, recentLimit = 200),
        )
        assertEquals(listOf("m0"), ui.search!!.results.map { it.missionId })
    }

    @Test fun aRunningChatIsFoundAndNothingIsListedTwice() {
        val running = PosteRow(missionId = "live", projectId = "p1", title = "Refonte du panier", status = RowStatus.Running(null, 1, null), tone = RowTone.Running)
        val poste = PosteUiState(projects = projects, running = running)
        val r = DrawerSearch.results("panier", poste, listOf(running))
        assertEquals(listOf("live"), r.map { it.missionId })
        // The full search's older hits come after the rows already on screen.
        val older = running.copy(missionId = "old", title = "Ancien panier")
        assertEquals(listOf("live", "old"), DrawerSearch.results("panier", poste, listOf(older, running)).map { it.missionId })
        assertTrue(DrawerSearch.results("panier", PosteUiState(projects = projects), null).isEmpty())
    }
}
