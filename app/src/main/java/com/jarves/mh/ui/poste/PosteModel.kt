package com.jarves.mh.ui.poste

import androidx.compose.runtime.Immutable
import com.jarves.mh.mission.FailKind
import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.mission.VerifiedState
import com.jarves.mh.ui.chatAge
import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.searchKey

/**
 * Lane N: Poste (home) as data (DESIGN_DOC §3 Poste, ADR 0003). Built by [PosteModel.build] from the real mission
 * index, the run slot, the broker's asks, connectivity and the project list — pure, so every Poste state is a unit
 * test and a screenshot with no view model. Texts are resolved by the composable (strings_05n).
 */
@Immutable
data class PosteUiState(
    val projects: List<ProjectChip> = emptyList(),
    /** The project new missions go to (switcher chip). Null only before the first project exists. */
    val project: ProjectChip? = null,
    val asks: List<PosteAsk> = emptyList(),
    val running: PosteRow? = null,
    val queued: List<PosteRow> = emptyList(),
    val recent: List<PosteRow> = emptyList(),
    /** More Récent rows exist than shown (pages of 50, ADR 0003). */
    val recentMore: Int = 0,
    val offline: Boolean = false,
    /** Messages waiting for the network (offline banner count). */
    val waitingForNetwork: Int = 0,
    val upgradeBanner: Boolean = false,
    val blocked: BlockedRow? = null,
    val search: PosteSearch? = null,
    /** Nothing anywhere yet: first launch (« Ton équipe est prête… »). */
    val firstRun: Boolean = false,
    /** UXV1: the mission index has not finished its first load yet (skeleton rows, never a false « empty »). */
    val loading: Boolean = false,
) {
    /** The selected project has no mission (« empty project » state with suggestions). */
    val projectEmpty: Boolean
        get() = !firstRun && !loading && asks.isEmpty() && running == null && queued.isEmpty() && recent.isEmpty()

    /** UX-B S3: Récent in date sections (pinned first, then Aujourd’hui, Hier, 7 derniers jours, Plus ancien). */
    val recentGroups: List<RecentGroup>
        get() = PosteModel.groupRecent(recent)

    /** DR_UXB1 NIT1: Récent rows name their project only when the list mixes projects (or a project and free chats). */
    val recentShowsProject: Boolean
        get() = recent.mapTo(HashSet()) { it.projectName }.size > 1
}

/** [free]: a free chat's hidden container (UX-B: QUICK_PROJECT); its rows carry no project name. */
@Immutable
data class ProjectChip(val id: String, val name: String, val missions: Int = 0, val free: Boolean = false)

/** UX-B S3: one date section of Récent; [age] null = the pinned section, always first. */
@Immutable
data class RecentGroup(val age: ChatAge?, val rows: List<PosteRow>)

/** One mission row. [tone] picks the one colour table of ADR 0003. */
@Immutable
data class PosteRow(
    val missionId: String,
    val projectId: String,
    val title: String,
    val status: RowStatus,
    val tone: RowTone,
    /** Running: millis since the turn started (the ticking counter). */
    val elapsedMs: Long? = null,
    val age: ChatAge? = null,
    val projectName: String? = null,
    val preview: String = "",
    val pinned: Boolean = false,
    /** Archived missions only show up in search, with « Désarchiver » in their menu. */
    val archived: Boolean = false,
    /** 2.0.0-beta2 drawer: the engine the chat ran on (AgentKind title, e.g. « Claude Code »), for its logo. */
    val engine: String? = null,
    /** 2.0.0-beta2 drawer: last activity, for « il y a 5 min ». 0 = unknown. */
    val updatedAt: Long = 0L,
)

enum class RowTone { Running, Parked, Queued, Success, Neutral, Error }

/** What the second line of a row says; the composable words it. */
sealed interface RowStatus {
    data class Running(val verb: String?, val step: Int, val stepCount: Int?) : RowStatus
    data class Queued(val position: Int, val waitingOnTitle: String?, val offline: Boolean) : RowStatus
    data class Done(val verified: VerifiedState?, val preview: String) : RowStatus
    data object Stopped : RowStatus
    data class Failed(val kind: FailKind) : RowStatus
    data object Blocked : RowStatus
    data object Draft : RowStatus
    data object Parked : RowStatus
}

/** A Te demande entry: the parked mission and the broker request it waits on (only ids and words, no actions). */
@Immutable
data class PosteAsk(
    val askId: String,
    val missionId: String,
    val projectId: String,
    val missionTitle: String,
    /** The card title, already worded by the approval mapper (« Lancer « npm test » dans Build ? »). */
    val question: String,
    val agentLine: String,
)

@Immutable
data class BlockedRow(val missionId: String?, val projectId: String?, val title: String)

@Immutable
data class PosteSearch(val query: String, val results: List<PosteRow>)

/** The live ask as the broker publishes it, reduced to what Poste shows. */
data class LiveAsk(val askId: String, val projectSlug: String?, val question: String, val agentLine: String)

object PosteModel {
    /**
     * RV_UXB1 SHOULD (midnight refresh): millis from [now] to the next local midnight in [zone] — the zone's own start of
     * the next day, so a 23 h or 25 h DST day is right. Never 0 (a tick exactly at midnight waits for the next one).
     */
    fun millisUntilNextMidnight(now: Long, zone: java.time.ZoneId): Long {
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val next = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return (next - now).coerceAtLeast(1L)
    }

    const val RECENT_PAGE = 50

    /** Pinned rows first (age null), then one section per [ChatAge] in order; row order inside a section kept. */
    fun groupRecent(rows: List<PosteRow>): List<RecentGroup> {
        val (pinned, rest) = rows.partition { it.pinned }
        val dated = ChatAge.entries.mapNotNull { a ->
            rest.filter { (it.age ?: ChatAge.EARLIER) == a }.takeIf { it.isNotEmpty() }?.let { RecentGroup(a, it) }
        }
        return listOfNotNull(pinned.takeIf { it.isNotEmpty() }?.let { RecentGroup(null, it) }) + dated
    }

    data class Inputs(
        val missions: List<MissionSummary>,
        val projects: List<ProjectChip>,
        val selectedProjectId: String?,
        val slot: RunSlots.Slot,
        /** The running mission's live counter (step, verb, start), when a turn runs. */
        val runningStep: Int = 1,
        val runningStepCount: Int? = null,
        val runningVerb: String? = null,
        val runningStartedAt: Long? = null,
        val asks: List<LiveAsk> = emptyList(),
        val online: Boolean = true,
        val waitingForNetwork: Int = 0,
        val upgradeAvailable: Boolean = false,
        val blocked: Boolean = false,
        val searchQuery: String? = null,
        val now: Long,
        val recentLimit: Int = RECENT_PAGE,
        /** Missions the person pinned (0.4 drawer « Épingler »): first in Récent. */
        val pinned: Set<String> = emptySet(),
        /**
         * Archived mission ids: kept out of Récent, the project counts and the first-run test, still found by search.
         * Never out of the live sections (RV-N MUST 3): the slot holder and queued missions always show.
         */
        val archived: Set<String> = emptySet(),
        /** Message-body search hits (mission id → snippet around the match), from the debounced IO pass (RV-N MUST 4). */
        val bodyHits: Map<String, String> = emptyMap(),
        /**
         * 2.2 (Guest 2026-10-26 09:52Z « enlève les discussions avec les agents dans la partie normale »): the chats that
         * are an agent's (its tasks, its group messages). They live only in the Agents space: never in Récent, the
         * project counts, the first-run test or the search here. Nothing is deleted; each stays under its agent.
         */
        val agentChats: Set<String> = emptySet(),
    )

    fun build(raw: Inputs): PosteUiState {
        val i = raw
        // Archived = out of the resting lists only (RV-N MUST 3); the live sections below read every mission.
        // 2.2: an agent's chats are out of the normal part too (Récent, counts, first run); they stay under their agent.
        val resting = i.missions.filter { it.id !in i.archived && it.id !in i.agentChats }
        val projectsById = i.projects.associateBy { it.id }
        val counts = resting.groupingBy { it.projectId }.eachCount()
        val projects = i.projects.map { it.copy(missions = counts[it.id] ?: 0) }
        // RV_UXB1 M2: a free chat is never Poste’s project: with only free chats, nothing is selected and the next
        // message starts a new free chat instead of piling into the last one.
        val selected = projects.firstOrNull { it.id == i.selectedProjectId && !it.free } ?: projects.firstOrNull { !it.free }
        val holder = (i.slot as? RunSlots.Slot.Held)
        val byId = i.missions.associateBy { it.id }

        // Te demande: the parked holder (one slot → at most one mission) with every ask it waits on.
        val parkedMission = holder?.takeIf { it.phase is RunSlots.Phase.Parked }?.let { byId[it.missionId] }
        val asks = if (parkedMission == null) emptyList() else i.asks.map { a ->
            PosteAsk(a.askId, parkedMission.id, parkedMission.projectId, parkedMission.title, a.question, a.agentLine)
        }.ifEmpty {
            val p = holder.phase as RunSlots.Phase.Parked
            listOf(PosteAsk(p.askId, parkedMission.id, parkedMission.projectId, parkedMission.title, "", ""))
        }

        val running = holder?.takeIf { it.phase is RunSlots.Phase.Running }?.let { h ->
            val m = byId[h.missionId] ?: return@let null
            PosteRow(
                missionId = m.id, projectId = m.projectId, title = m.title,
                status = RowStatus.Running(i.runningVerb, i.runningStep, i.runningStepCount),
                tone = RowTone.Running,
                elapsedMs = (i.now - (i.runningStartedAt ?: h.since)).coerceAtLeast(0L),
                projectName = projectsById[m.projectId]?.name?.let(com.jarves.mh.ui.search.SearchWords::humanProjectName),
            )
        }

        val waitingOn = parkedMission?.title
        val queued = i.missions.filter { it.state is MissionState.Queued && it.id != holder?.missionId }
            .sortedBy { (it.state as MissionState.Queued).pos }
            .mapIndexed { idx, m ->
                PosteRow(
                    missionId = m.id, projectId = m.projectId, title = m.title,
                    status = RowStatus.Queued(idx + 1, waitingOn, !i.online), tone = RowTone.Queued,
                    projectName = projectsById[m.projectId]?.name?.let(com.jarves.mh.ui.search.SearchWords::humanProjectName),
                )
            }

        val live = setOfNotNull(holder?.missionId) + queued.map { it.missionId }
        // UX-B S3 (chat-first): Récent lists every conversation of every project and every free chat, not only the
        // selected project's; the selected project stays the target of the next mission (switcher chip).
        val restingInProject = resting
            .filter { it.id !in live && it.state !is MissionState.Draft }
            .sortedWith(compareByDescending<MissionSummary> { it.id in i.pinned }.thenByDescending { it.updatedAt })
        val recent = restingInProject.take(i.recentLimit).map { row(it, i.now, projectsById).copy(pinned = it.id in i.pinned) }

        val blockedMission = i.missions.firstOrNull { it.state is MissionState.Blocked }
        val blocked = if (i.blocked || blockedMission != null) {
            BlockedRow(blockedMission?.id, blockedMission?.projectId, blockedMission?.title.orEmpty())
        } else null

        val search = i.searchQuery?.let { q ->
            val key = searchKey(q)
            val hits = if (key.isBlank()) emptyList() else i.missions
                .filter { it.id !in i.agentChats }
                .filter { searchKey(it.title).contains(key) || searchKey(it.preview).contains(key) || it.id in i.bodyHits }
                .sortedByDescending { it.updatedAt }
                .take(i.recentLimit)
                .map { m ->
                    // A hit only inside an older message shows that message's words around the match.
                    val inHead = searchKey(m.title).contains(key) || searchKey(m.preview).contains(key)
                    val r = row(m, i.now, projectsById).copy(archived = m.id in i.archived)
                    val snippet = i.bodyHits[m.id]
                    if (!inHead && snippet != null) r.copy(preview = snippet, status = (r.status as? RowStatus.Done)?.copy(preview = snippet) ?: r.status) else r
                }
            PosteSearch(q, hits)
        }

        return PosteUiState(
            projects = projects,
            project = selected,
            asks = asks,
            running = running,
            queued = queued,
            recent = recent,
            recentMore = (restingInProject.size - recent.size).coerceAtLeast(0),
            offline = !i.online,
            waitingForNetwork = if (i.online) 0 else i.waitingForNetwork,
            upgradeBanner = i.upgradeAvailable,
            blocked = blocked,
            search = search,
            firstRun = resting.none { it.state !is MissionState.Draft } && holder == null && queued.isEmpty(),
        )
    }

    private fun row(m: MissionSummary, now: Long, projects: Map<String, ProjectChip>): PosteRow {
        val (status, tone) = when (val s = m.state) {
            is MissionState.Done -> RowStatus.Done(s.verified ?: m.verified, m.preview) to
                if ((s.verified ?: m.verified) == VerifiedState.Verified) RowTone.Success else RowTone.Neutral
            MissionState.Stopped -> RowStatus.Stopped to RowTone.Neutral
            is MissionState.Failed -> RowStatus.Failed(s.kind) to RowTone.Error
            is MissionState.Blocked -> RowStatus.Blocked to RowTone.Error
            is MissionState.Queued -> RowStatus.Queued(s.pos + 1, null, false) to RowTone.Queued
            is MissionState.Running -> RowStatus.Running(s.verb, s.step, s.stepCount) to RowTone.Running
            is MissionState.Parked -> RowStatus.Parked to RowTone.Parked
            MissionState.Draft -> RowStatus.Draft to RowTone.Neutral
        }
        return PosteRow(
            missionId = m.id, projectId = m.projectId, title = m.title, status = status, tone = tone,
            age = chatAge(m.updatedAt, now), projectName = projects[m.projectId]?.takeUnless { it.free }?.name?.let(com.jarves.mh.ui.search.SearchWords::humanProjectName), preview = m.preview,
            engine = m.engine, updatedAt = m.updatedAt,
        )
    }
}
