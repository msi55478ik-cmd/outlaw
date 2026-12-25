package com.jarves.mh.ui.poste

import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.mission.RunSlots
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane N acceptance: Poste's sections come from the real mission index, never more than one Running row. */
class PosteModelTest {
    private val now = 1_800_000_000_000L
    private val app = ProjectChip("p1", "App")
    private val site = ProjectChip("p2", "Site")

    private fun m(id: String, project: String = "p1", state: MissionState = MissionState.Done(), updated: Long = now - 1_000) =
        MissionSummary(id = id, projectId = project, title = "Mission $id", state = state, updatedAt = updated, preview = "preview $id")

    private fun build(
        missions: List<MissionSummary>,
        slot: RunSlots.Slot = RunSlots.Slot.Free,
        selected: String? = "p1",
        online: Boolean = true,
        query: String? = null,
        recentLimit: Int = PosteModel.RECENT_PAGE,
        projects: List<ProjectChip> = listOf(app, site),
        archived: Set<String> = emptySet(),
        bodyHits: Map<String, String> = emptyMap(),
    ) = PosteModel.build(
        PosteModel.Inputs(
            missions = missions, projects = projects, selectedProjectId = selected, slot = slot,
            online = online, waitingForNetwork = 2, searchQuery = query, now = now, recentLimit = recentLimit,
            archived = archived, bodyHits = bodyHits,
        ),
    )

    // RV_UXB1 M2: a free chat is never Poste’s project, even when it was the last one opened.
    @Test fun aFreeChatIsNeverTheSelectedProject() {
        val free = ProjectChip("q1", "Une question", free = true)
        assertNull(build(emptyList(), projects = listOf(free), selected = "q1").project)
        assertNull(build(emptyList(), projects = listOf(free), selected = null).project)
        assertEquals("p1", build(emptyList(), projects = listOf(free, app), selected = "q1").project?.id)
    }

    @Test fun firstRunWhenNothingExists() {
        val s = build(emptyList(), projects = emptyList(), selected = null)
        assertTrue(s.firstRun)
        assertNull(s.project)
    }

    // UX-B S3 (D-UXB4-1): Récent is global now, so another project's chat shows on Poste instead of the empty state.
    @Test fun otherProjectsChatShowsInRecentNotEmptyState() {
        val s = build(listOf(m("a", project = "p2")), selected = "p1")
        assertFalse(s.firstRun)
        assertFalse(s.projectEmpty)
        assertEquals(listOf("a"), s.recent.map { it.missionId })
        assertEquals(1, s.projects.first { it.id == "p2" }.missions)
    }

    @Test fun runningHolderIsTheOnlyRunningRowAndLeavesRecent() {
        val missions = listOf(m("a", state = MissionState.Running()), m("b"), m("c", state = MissionState.Queued(0)))
        val s = build(missions, slot = RunSlots.Slot.Held("a", RunSlots.Phase.Running, now - 72_000))
        assertEquals("a", s.running?.missionId)
        assertEquals(72_000L, s.running?.elapsedMs)
        assertEquals(listOf("c"), s.queued.map { it.missionId })
        assertEquals(listOf("b"), s.recent.map { it.missionId })
    }

    @Test fun parkedHolderMovesToTeDemandeNotRunning() {
        val missions = listOf(m("a", state = MissionState.Parked("ask1")), m("c", state = MissionState.Queued(0)))
        val s = build(missions, slot = RunSlots.Slot.Held("a", RunSlots.Phase.Parked("ask1", now), now - 5_000))
        assertNull(s.running)
        assertEquals(listOf("ask1"), s.asks.map { it.askId })
        val q = s.queued.single().status as RowStatus.Queued
        assertEquals("Mission a", q.waitingOnTitle)
    }

    @Test fun offlineShowsBannerCount() {
        val s = build(listOf(m("a")), online = false)
        assertTrue(s.offline)
        assertEquals(2, s.waitingForNetwork)
    }

    @Test fun recentPagesAndShowMore() {
        val many = (1..60).map { m("m$it", updated = now - it * 1_000L) }
        val first = build(many)
        assertEquals(50, first.recent.size)
        assertEquals(10, first.recentMore)
        assertEquals("m1", first.recent.first().missionId)
        val more = build(many, recentLimit = 100)
        assertEquals(60, more.recent.size)
        assertEquals(0, more.recentMore)
    }

    @Test fun searchMatchesTitleAndPreviewAcrossProjects() {
        val s = build(listOf(m("a"), m("b", project = "p2")), query = "preview b")
        assertNotNull(s.search)
        assertEquals(listOf("b"), s.search!!.results.map { it.missionId })
    }

    @Test fun archivedLeavesSectionsButSearchFindsIt() {
        val missions = listOf(m("a"), m("b"))
        val s = build(missions, archived = setOf("b"))
        assertEquals(listOf("a"), s.recent.map { it.missionId })
        val found = build(missions, archived = setOf("b"), query = "Mission b").search!!.results.single()
        assertTrue(found.archived)
    }

    @Test fun blockedMissionSurfaces() {
        val s = build(listOf(m("a", state = MissionState.Blocked("403"))))
        assertEquals("a", s.blocked?.missionId)
    }

    // ---- N3 (RV-N MUST 3): archiving never hides a live mission.

    @Test fun archivedRunningHolderStillShowsAsRunning() {
        val missions = listOf(m("a", state = MissionState.Running()), m("b"))
        val s = build(missions, slot = RunSlots.Slot.Held("a", RunSlots.Phase.Running, now - 1_000), archived = setOf("a"))
        assertEquals("a", s.running?.missionId)
    }

    @Test fun archivedParkedHolderStillAsks() {
        val missions = listOf(m("a", state = MissionState.Parked("ask1")))
        val s = build(missions, slot = RunSlots.Slot.Held("a", RunSlots.Phase.Parked("ask1", now), now - 5_000), archived = setOf("a"))
        assertEquals(listOf("a"), s.asks.map { it.missionId })
    }

    @Test fun archivedQueuedMissionStaysQueued() {
        val missions = listOf(m("a", state = MissionState.Running()), m("q", state = MissionState.Queued(0)))
        val s = build(missions, slot = RunSlots.Slot.Held("a", RunSlots.Phase.Running, now - 1_000), archived = setOf("q"))
        assertEquals(listOf("q"), s.queued.map { it.missionId })
    }

    @Test fun everythingArchivedButALiveRunIsNotFirstRun() {
        val missions = listOf(m("a", state = MissionState.Running()))
        val held = build(missions, slot = RunSlots.Slot.Held("a", RunSlots.Phase.Running, now - 1_000), archived = setOf("a"))
        assertFalse(held.firstRun)
        assertEquals("a", held.running?.missionId)
        val queuedOnly = build(listOf(m("q", state = MissionState.Queued(0))), archived = setOf("q"))
        assertFalse(queuedOnly.firstRun)
        assertEquals(listOf("q"), queuedOnly.queued.map { it.missionId })
    }

    @Test fun archivedStillLeavesRecentAndProjectCounts() {
        val s = build(listOf(m("a"), m("b")), archived = setOf("b"))
        assertEquals(listOf("a"), s.recent.map { it.missionId })
        assertEquals(1, s.projects.first { it.id == "p1" }.missions)
    }

    // ---- N3 (RV-N MUST 4): body hits from the IO pass join the title/preview matches.

    @Test fun searchFindsAWordOnlyInAnOlderMessage() {
        val missions = listOf(m("a"), m("b", project = "p2", updated = now - 90_000_000))
        val s = build(missions, query = "stripe", bodyHits = mapOf("b" to "…installe stripe dans le panier…"))
        val hit = s.search!!.results.single()
        assertEquals("b", hit.missionId)
        assertEquals("…installe stripe dans le panier…", hit.preview)
        assertEquals("Site", hit.projectName)
    }
}
