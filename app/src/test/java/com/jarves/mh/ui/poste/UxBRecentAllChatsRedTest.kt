package com.jarves.mh.ui.poste

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** UX-B S3 (chat-first): Récent lists every chat of every project and every free chat, in date sections. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxBRecentAllChatsRedTest {
    @Suppress("DEPRECATION") // same as the other compose tests here: v1 rule (immediate dispatcher)
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val day = 86_400_000L
    // Thursday noon, local time: today / yesterday / last week / older are unambiguous.
    private val now = java.util.Calendar.getInstance().apply {
        set(2026, 9, 22, 12, 0, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    private val projects = listOf(ProjectChip("p1", "App"), ProjectChip("p2", "Site"), ProjectChip("q", "Bonjour", free = true))

    private fun m(id: String, project: String, ago: Long) = MissionSummary(
        id = id, projectId = project, title = "Conversation $id", state = MissionState.Done(), updatedAt = now - ago, preview = "aperçu $id",
    )

    private fun state(pinned: Set<String> = emptySet()) = PosteModel.build(
        PosteModel.Inputs(
            missions = listOf(m("a", "p1", 60_000), m("b", "p2", day), m("c", "q", 3 * day), m("d", "p2", 30 * day)),
            projects = projects, selectedProjectId = "p1", slot = RunSlots.Slot.Free, now = now, pinned = pinned,
        ),
    )

    @Test fun recentListsEveryProjectAndFreeChatGroupedByDate() {
        val s = state()
        assertEquals(listOf("a", "b", "c", "d"), s.recent.map { it.missionId })
        assertEquals(listOf(ChatAge.TODAY, ChatAge.YESTERDAY, ChatAge.WEEK, ChatAge.EARLIER), s.recentGroups.map { it.age })
        assertEquals(listOf(listOf("a"), listOf("b"), listOf("c"), listOf("d")), s.recentGroups.map { g -> g.rows.map { it.missionId } })
        assertEquals("Site", s.recent.first { it.missionId == "b" }.projectName)
        assertNull("a free chat carries no project name", s.recent.first { it.missionId == "c" }.projectName)
    }

    @Test fun pinnedSectionComesFirst() {
        val s = state(pinned = setOf("d"))
        assertEquals(listOf(null, ChatAge.TODAY, ChatAge.YESTERDAY, ChatAge.WEEK), s.recentGroups.map { it.age })
        assertEquals(listOf("d"), s.recentGroups.first().rows.map { it.missionId })
    }

    @Test fun posteRendersDateSectionsAndOtherProjectsNames() {
        val s = state()
        compose.setContent { ScreenshotFrame(false) { PosteScreen(s, PosteActions()) } }
        compose.waitForIdle()
        listOf("Aujourd’hui", "Hier", "7 derniers jours", "Plus ancien").forEach { h ->
            compose.onAllNodesWithText(h).assertCountEquals(1)
        }
        listOf("a", "b", "c", "d").forEach { compose.onAllNodesWithText("Conversation $it").assertCountEquals(1) }
        val site = compose.onAllNodesWithText("Site", substring = true, useUnmergedTree = true).fetchSemanticsNodes().size
        assertTrue("both Site rows name their project, got $site", site >= 2)
        compose.onAllNodesWithText("Bonjour", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }
}
