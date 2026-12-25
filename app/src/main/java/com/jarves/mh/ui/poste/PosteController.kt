package com.jarves.mh.ui.poste

import android.content.Context
import androidx.core.content.edit
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.mission.FileTranscriptSource
import com.jarves.mh.mission.MissionIndex
import com.jarves.mh.mission.MissionProgress
import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.QueuedRef
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.mission.TranscriptEvents
import com.jarves.mh.mission.TranscriptSource
import com.jarves.mh.mission.WriteScheduler
import com.jarves.mh.session.ChatSession
import com.jarves.mh.session.ChatSessionManager
import com.jarves.mh.ui.ChatIndexStore
import com.jarves.mh.ui.ChatMeta
import com.jarves.mh.ui.readChatTexts
import com.jarves.mh.ui.searchChatBodies
import com.jarves.mh.ui.searchKey
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * RV_UXB1 SHOULD (midnight refresh): [clock] at once, then again at each local midnight in [zone] — collected only while
 * Poste is shown. [sleep] waits on a real-time pool by default, never on a test or main-looper scheduler, so a test that
 * runs its scheduler until idle never spins through endless midnights; tests inject [sleep] and take a few ticks.
 */
internal fun midnightTicks(
    clock: () -> Long,
    zone: () -> ZoneId,
    sleep: suspend (Long) -> Unit = { ms -> withContext(Dispatchers.Default) { delay(ms) } },
): Flow<Long> = flow {
    while (true) {
        val now = clock()
        emit(now)
        sleep(PosteModel.millisUntilNextMidnight(now, zone()))
    }
}

/**
 * Lane N: the glue between the app's live machinery (the session manager, the broker, connectivity) and Poste.
 * It owns the [MissionIndex] projection and drives the [RunSlots] park/answer/timeout from the broker. Thin on
 * purpose (ADR 0002): no run lives here, so the background-run lane can host the same index and slots elsewhere.
 */
internal class PosteController(
    context: Context,
    private val scope: CoroutineScope,
    private val sessions: ChatSessionManager,
    private val slots: RunSlots,
    /** Projects as the app knows them (id, name), newest first. */
    private val projects: StateFlow<List<ProjectChip>>,
    /** Everything else Poste reads from the app state, as one small value. */
    private val app: StateFlow<AppSignals>,
    /** RV_UXB1 SHOULD: Récent's clock and zone, injectable (tests). */
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    /** UXV1: false until the mission index finished its first disk load (the home shows skeleton rows until then). */
    private val indexLoaded = MutableStateFlow(false)

    data class AppSignals(
        val online: Boolean = true,
        val upgradeAvailable: Boolean = false,
        val blocked: Boolean = false,
        val activeProjectId: String? = null,
    )

    private val filesDir = context.filesDir
    private val prefs = context.getSharedPreferences("outlaw_poste", Context.MODE_PRIVATE)

    val index = MissionIndex(
        file = File(filesDir, "missions.json"),
        source = FileTranscriptSource(File(filesDir, "chats"), { projects.value.map { TranscriptSource.ProjectRef(it.id, it.name) } }),
        scheduler = WriteScheduler.io(scope),
    )

    val brokers = BrokerApprovalPort.liveBrokerFlow()

    private val _selected = MutableStateFlow(prefs.getString(KEY_PROJECT, null))
    private val _search = MutableStateFlow<String?>(null)
    /** The query the body pass ran for, and its hits (mission id → snippet). Only used while it is the live query. */
    private val _bodyHits = MutableStateFlow<Pair<String, Map<String, String>>?>(null)
    private var bodyJob: Job? = null
    private val _recentLimit = MutableStateFlow(PosteModel.RECENT_PAGE)
    private val _now = MutableStateFlow(System.currentTimeMillis())
    private val _meta = MutableStateFlow<Map<String, ChatMeta>>(emptyMap())
    private var ticker: Job? = null

    init {
        TranscriptEvents.listener = { projectId, chatId ->
            if (chatId == null) index.chatListChanged(projectId) else index.transcriptChanged(projectId, chatId)
        }
        scope.launch(Dispatchers.IO) {
            // 2.2: which chats are an agent's, before the first list is shown (they stay out of the normal part).
            runCatching { com.jarves.mh.ui.myagents.agentStore(filesDir).publishChats() } // archived agents' chats stay out of Récent (B1 R2 M3)
            index.load()
            indexLoaded.value = true
            refreshMeta()
        }
        // The slot and the index follow the session manager's one running turn.
        scope.launch {
            var last: ChatSession? = null
            sessions.running.collect { s ->
                val prev = last
                last = s
                if (prev != null && prev !== s) {
                    MissionProgress.clear(prev.chatId)
                    withContext(Dispatchers.IO) { index.settle(prev.chatId) }
                }
                if (s != null) {
                    index.setState(s.chatId, MissionState.Running(), System.currentTimeMillis())
                    ensureTicker()
                }
            }
        }
        scope.launch {
            sessions.queued.collect { q -> index.applyQueue(q.map { QueuedRef(it.projectId, it.chatId) }) }
        }
        scope.launch {
            projects.collect { list -> if (list.isNotEmpty()) withContext(Dispatchers.IO) { index.reconcile(); refreshMeta() } }
        }
    }

    /** Ticks once a second while a mission holds the slot: counter, broker → park/answer, the 600 s rule. */
    private fun ensureTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                _now.value = now
                if (brokers.value == null) brokers.value = ApprovalBroker.live
                syncParking()
                slots.tick()
                publishProgress(now)
                if (slots.isFree && sessions.running.value == null) break
                delay(1_000)
            }
        }
    }

    private fun syncParking() {
        val holder = slots.holder ?: return
        val b = brokers.value
        val ask = b?.pending?.value?.firstOrNull()?.request?.id ?: b?.questions?.value?.firstOrNull()?.id
        val slot = slots.slot.value as? RunSlots.Slot.Held ?: return
        when {
            ask != null && slot.phase !is RunSlots.Phase.Parked -> {
                slots.park(holder, ask)
                index.setState(holder, MissionState.Parked(ask), System.currentTimeMillis())
            }
            ask == null && slot.phase is RunSlots.Phase.Parked -> {
                // The broker already resolved the ask (a tap, a refusal or its timeout); this only moves the slot
                // back to Running. It approves nothing. Parking on any pending ask is right while one CLI is live.
                slots.answer(holder, allowed = true)
                index.setState(holder, MissionState.Running(), System.currentTimeMillis())
            }
        }
    }

    private fun publishProgress(now: Long) {
        val s = sessions.running.value ?: return
        val st = s.state.value
        val step = st.activity.size.coerceAtLeast(1)
        val verb = st.activity.lastOrNull { !it.isComplete }?.title ?: st.activity.lastOrNull()?.title
        MissionProgress.update(MissionProgress.Live(s.chatId, step, null, verb, st.taskStartedAtMillis ?: now))
    }

    fun selectProject(projectId: String) {
        _selected.value = projectId
        prefs.edit { putString(KEY_PROJECT, projectId) }
    }

    /**
     * Search: title and preview match at once (PosteModel); message bodies — every saved message of every mission,
     * older chunks included, like the 0.4 drawer — are read off the main thread after a short pause in typing
     * (RV-N MUST 4).
     */
    fun setSearch(query: String?) {
        _search.value = query
        bodyJob?.cancel()
        if (query == null || searchKey(query).trim().length < 2) {
            _bodyHits.value = null
            return
        }
        bodyJob = scope.launch(Dispatchers.IO) {
            delay(BODY_SEARCH_DEBOUNCE_MS)
            val missions = index.missions.value.filter { _meta.value[it.id]?.deleted != true }
            val hits = searchMissionBodies(filesDir, query, missions, cancelled = { !isActive })
            if (isActive && _search.value == query) _bodyHits.value = query to hits
        }
    }

    // F5 (AUDIT A P1 #33): the drawer's own search — every mission (running, queued, older than the 50 of Récent),
    // accents ignored, message bodies too — without switching Poste into its search mode.
    private val _drawerSearch = MutableStateFlow<String?>(null)
    private val _drawerBodyHits = MutableStateFlow<Pair<String, Map<String, String>>?>(null)
    private var drawerBodyJob: Job? = null

    fun setDrawerSearch(query: String?) {
        val q = query?.takeIf { it.isNotBlank() }
        if (_drawerSearch.value == q) return
        _drawerSearch.value = q
        drawerBodyJob?.cancel()
        if (q == null || searchKey(q).trim().length < 2) {
            _drawerBodyHits.value = null
            return
        }
        drawerBodyJob = scope.launch(Dispatchers.IO) {
            delay(BODY_SEARCH_DEBOUNCE_MS)
            val missions = index.missions.value.filter { _meta.value[it.id]?.deleted != true }
            val hits = searchMissionBodies(filesDir, q, missions, cancelled = { !isActive })
            if (isActive && _drawerSearch.value == q) _drawerBodyHits.value = q to hits
        }
    }

    /** The drawer search's hits (null = no query), built by the same [PosteModel] search as Poste's. */
    val drawerResults: StateFlow<List<PosteRow>?> by lazy {
        combine(inputsA, _drawerSearch, _drawerBodyHits, nowAndAgents) { (a, _), q, hits, (now, agentChats) ->
            if (q == null) return@combine null
            val visible = a.missions
                .filter { a.meta[it.id]?.deleted != true }
                .map { m -> a.meta[m.id]?.title?.let { m.copy(title = it) } ?: m }
            PosteModel.build(
                PosteModel.Inputs(
                    missions = visible,
                    projects = a.projects,
                    selectedProjectId = a.selected,
                    slot = a.slot,
                    searchQuery = q,
                    now = now,
                    recentLimit = DRAWER_SEARCH_LIMIT,
                    archived = a.meta.filterValues { it.archived }.keys,
                    bodyHits = hits?.takeIf { it.first == q }?.second.orEmpty(),
                    agentChats = agentChats,
                ),
            ).search?.results
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /** « Afficher n de plus »: one more page of Récent (ADR 0003, pages of 50). */
    fun showMore() { _recentLimit.value += PosteModel.RECENT_PAGE }

    /** Re-reads every project's rename/pin/archive/delete metadata (the 0.4 drawer store, unchanged). */
    suspend fun refreshMeta() = withContext(Dispatchers.IO) {
        _meta.value = projects.value.flatMap { p -> ChatIndexStore.forProject(filesDir, p.id).all().entries }
            .associate { it.key to it.value }
    }

    fun mutateMeta(projectId: String, op: (ChatIndexStore) -> Unit) {
        scope.launch(Dispatchers.IO) {
            op(ChatIndexStore.forProject(filesDir, projectId))
            refreshMeta()
        }
    }

    private val inputsA = combine(index.missions, slots.slot, _meta, projects, _selected) { m, slot, meta, p, sel ->
        Quint(m, slot, meta, p, sel)
    }.combine(_recentLimit) { q, limit -> q to limit }

    private val searchInputs = _search.combine(_bodyHits) { q, hits -> q to hits?.takeIf { it.first == q }?.second.orEmpty() }

    /** The newest of the running ticker and the midnight tick: Récent's date sections move at midnight even when idle. */
    private val nowTicks = _now.combine(midnightTicks(clock, zone)) { a, b -> maxOf(a, b) }

    private val nowAndAgents = nowTicks.combine(com.jarves.mh.outlaw.agents.AgentChats.ids) { now, agents -> now to agents }

    val state: StateFlow<PosteUiState> = combine(inputsA, app, searchInputs, nowAndAgents, sessions.queued) { (a, recentLimit), sig, (query, bodyHits), (now, agentChats), queue ->
        val visible = a.missions
            .filter { a.meta[it.id]?.deleted != true }
            .map { m -> a.meta[m.id]?.title?.let { m.copy(title = it) } ?: m }
        val live = MissionProgress.live
        PosteModel.build(
            PosteModel.Inputs(
                missions = visible,
                projects = a.projects,
                selectedProjectId = a.selected ?: sig.activeProjectId,
                slot = a.slot,
                runningStep = live?.step ?: 1,
                runningStepCount = live?.stepCount,
                runningVerb = live?.verb,
                runningStartedAt = live?.startedAt,
                asks = emptyList(),
                online = sig.online,
                waitingForNetwork = queue.size,
                upgradeAvailable = sig.upgradeAvailable,
                blocked = sig.blocked,
                searchQuery = query,
                now = now,
                pinned = a.meta.filterValues { it.pinned }.keys,
                recentLimit = recentLimit,
                archived = a.meta.filterValues { it.archived }.keys,
                bodyHits = bodyHits,
                agentChats = agentChats,
            ),
        )
    }.combine(indexLoaded) { s, loaded -> if (loaded) s else s.copy(loading = true, firstRun = false) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), PosteUiState(loading = true))

    private data class Quint(
        val missions: List<com.jarves.mh.mission.MissionSummary>,
        val slot: RunSlots.Slot,
        val meta: Map<String, ChatMeta>,
        val projects: List<ProjectChip>,
        val selected: String?,
    )

    private companion object {
        const val KEY_PROJECT = "project"
        const val BODY_SEARCH_DEBOUNCE_MS = 250L
        const val DRAWER_SEARCH_LIMIT = 200
    }
}

/**
 * RV-N MUST 4: the 0.4 drawer's message-body search over every project's missions, newest first (same reader,
 * same snippets: [readChatTexts], [searchChatBodies]). Reads files: call it off the main thread.
 */
internal fun searchMissionBodies(
    filesDir: File,
    query: String,
    missions: List<com.jarves.mh.mission.MissionSummary>,
    limit: Int = 30,
    cancelled: () -> Boolean = { false },
): Map<String, String> {
    val ordered = missions.sortedByDescending { it.updatedAt }
    val projectOf = ordered.associate { it.id to it.projectId }
    return searchChatBodies(query, ordered.map { it.id }, load = { id -> readChatTexts(filesDir, projectOf.getValue(id), id) }, limit = limit, cancelled = cancelled)
}
