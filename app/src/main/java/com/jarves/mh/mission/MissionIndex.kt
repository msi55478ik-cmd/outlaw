package com.jarves.mh.mission

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Runs [block] after [delayMs], off the caller's thread in production; a fake in tests drives time by hand. */
fun interface WriteScheduler {
    fun schedule(delayMs: Long, block: () -> Unit)

    companion object {
        fun io(scope: CoroutineScope): WriteScheduler = WriteScheduler { ms, block ->
            scope.launch(Dispatchers.IO) {
                if (ms > 0) delay(ms)
                block()
            }
        }
    }
}

/**
 * Lane N (ADR 0003): the mission index, one small JSON file (`missions.json`, atomic temp+rename) projected
 * from the real chat transcripts + the send queue + the run slot. It is never the truth: missing or corrupt,
 * it is rebuilt from the transcripts. Every change is coalesced: at most one disk write per [minGapMs] (ADR
 * 0003: ≤ 1 write / 500 ms), and transcript changes are re-read in the same throttled pass.
 *
 * No Android or UI dependency: a background worker can own one.
 */
class MissionIndex(
    private val file: File,
    private val source: TranscriptSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val scheduler: WriteScheduler,
    private val minGapMs: Long = 500L,
    private val onCorrupt: (Throwable) -> Unit = {},
) : MissionStore {
    private val lock = Any()
    private val byId = LinkedHashMap<String, MissionSummary>()
    private val dirtyChats = LinkedHashSet<Pair<String, String>>()
    private val dirtyProjects = LinkedHashSet<String>()
    private var passScheduled = false
    private var lastPassAt = Long.MIN_VALUE / 2

    /*
     * UXB12 (D-UXB12-1): a live write (upsert, update/setState, remove, queue) stamps its row. A pass that read the disk
     * (load, reconcile) commits what it read except for rows written after it began: those are newer and win, so a
     * question parked or a row removed while the pass read the files is never lost or brought back. Stamps no running
     * pass still needs are dropped at each commit (bounded by the rows written meanwhile).
     */
    private var writeSeq = 0L
    private val writtenAt = HashMap<String, Long>()
    private val passesSince = ArrayList<Long>()

    private fun stamp(id: String) { writtenAt[id] = ++writeSeq } // under lock

    private fun beginDiskPass(): Long = synchronized(lock) { writeSeq.also { passesSince += it } }

    /** Under lock: rows written since [since] as they are now (null = removed meanwhile). */
    private fun writtenSince(since: Long): Map<String, MissionSummary?> =
        writtenAt.filterValues { it > since }.keys.associateWith { byId[it] }

    private fun endDiskPass(since: Long) = synchronized(lock) {
        passesSince.remove(since)
        val floor = passesSince.minOrNull() ?: Long.MAX_VALUE
        writtenAt.values.removeAll { it <= floor }
    }
    private val _missions = MutableStateFlow<List<MissionSummary>>(emptyList())

    /** Every mission, newest first. */
    override val missions: StateFlow<List<MissionSummary>> = _missions.asStateFlow()

    /** Disk writes done (tests: debounce). */
    @Volatile var writeCount: Int = 0
        private set

    /** How the last [load] went (diagnostics, tests). */
    enum class LoadResult { Loaded, RebuiltMissing, RebuiltCorrupt }

    /**
     * Reads the file; rebuilds from the transcripts when it is missing or damaged. Live states read from disk
     * (Running / Parked) belong to a process that is gone: they become `Failed(Interrupted)` (« Reprendre »)
     * until the run slot claims the mission again. Chats created by older code paths are merged in.
     */
    fun load(): LoadResult {
        val since = beginDiskPass()
        try {
            return loadFile(since)
        } finally {
            endDiskPass(since)
        }
    }

    private fun loadFile(since: Long): LoadResult {
        val parsed: List<MissionSummary>? = if (!file.isFile) null else try {
            val root = JSONObject(file.readText())
            val arr = root.getJSONArray("missions")
            (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(MissionSummary::fromJson) }
        } catch (t: Throwable) {
            onCorrupt(t)
            null
        }
        val result = when {
            parsed != null -> LoadResult.Loaded
            file.exists() -> LoadResult.RebuiltCorrupt
            else -> LoadResult.RebuiltMissing
        }
        synchronized(lock) {
            val newer = writtenSince(since)
            byId.clear()
            parsed?.forEach { m ->
                byId[m.id] = if (m.state.holdsSlot) m.copy(state = MissionState.Failed(FailKind.Interrupted), pendingAskId = null) else m
            }
            newer.forEach { (id, m) -> if (m != null) byId[id] = m else byId.remove(id) }
        }
        reconcile(rebuildAll = parsed == null)
        return result
    }

    /** Throws the index away and projects it again from every transcript (keeps C/F2 counters by id). */
    fun rebuild() = reconcile(rebuildAll = true)

    /**
     * Adds chats the index does not know yet, drops missions whose chat is gone, and (with [rebuildAll])
     * re-reads every transcript. Runs on the caller's thread: call it off main.
     */
    fun reconcile(rebuildAll: Boolean = false) {
        val since = beginDiskPass()
        try {
            reconcileFrom(since, rebuildAll)
        } finally {
            endDiskPass(since)
        }
    }

    private fun reconcileFrom(since: Long, rebuildAll: Boolean) {
        val fresh = LinkedHashMap<String, MissionSummary>()
        val known = synchronized(lock) { HashMap(byId) }
        for (project in source.projects()) {
            for (chat in source.chats(project.id)) {
                val old = known[chat.id]?.takeIf { it.projectId == project.id }
                if (old != null && !rebuildAll) {
                    fresh[chat.id] = old.copy(title = chat.title.ifBlank { old.title })
                    continue
                }
                val tail = source.tail(project.id, chat.id)
                val resting = FileTranscriptSource.restingState(tail)
                fresh[chat.id] = MissionSummary(
                    id = chat.id,
                    projectId = project.id,
                    title = chat.title,
                    agentPreset = old?.agentPreset,
                    engine = old?.engine,
                    modelId = old?.modelId,
                    state = old?.state?.takeIf { it.holdsSlot || it is MissionState.Queued } ?: resting,
                    // UXB12: a question still parked in this process keeps its ask id with its kept state.
                    pendingAskId = old?.pendingAskId?.takeIf { old.state is MissionState.Parked },
                    startedAt = chat.createdAt,
                    updatedAt = maxOf(chat.updatedAt, tail?.lastAt ?: 0L),
                    verified = (resting as? MissionState.Done)?.verified,
                    bytesUsed = old?.bytesUsed ?: 0L,
                    leftovers = old?.leftovers ?: 0,
                    preview = tail?.preview.orEmpty(),
                )
            }
        }
        synchronized(lock) {
            // A live mission (slot or queue) whose chat list was not readable this time is kept, never lost.
            byId.values.filter { it.id !in fresh && (it.state.holdsSlot || it.state is MissionState.Queued) }
                .forEach { fresh[it.id] = it }
            writtenSince(since).forEach { (id, m) -> if (m != null) fresh[id] = m else fresh.remove(id) }
            byId.clear()
            byId.putAll(fresh)
        }
        changed()
    }

    override fun get(id: String): MissionSummary? = synchronized(lock) { byId[id] }

    /** Inserts or replaces one row. */
    override fun upsert(summary: MissionSummary) {
        synchronized(lock) { byId[summary.id] = summary; stamp(summary.id) }
        changed()
    }

    /** Applies [transform] to mission [id] when it exists; returns the new row. */
    override fun update(id: String, transform: (MissionSummary) -> MissionSummary): MissionSummary? {
        val next = synchronized(lock) {
            val cur = byId[id] ?: return null
            transform(cur).also { byId[id] = it; stamp(id) }
        }
        changed()
        return next
    }

    override fun setState(id: String, state: MissionState, now: Long) = update(id) {
        it.copy(
            state = state,
            updatedAt = now,
            pendingAskId = (state as? MissionState.Parked)?.askId,
            queuePos = (state as? MissionState.Queued)?.pos,
            verified = (state as? MissionState.Done)?.verified ?: it.verified,
        )
    }

    fun setState(id: String, state: MissionState) = setState(id, state, clock())

    override fun remove(id: String) {
        if (synchronized(lock) { byId.remove(id)?.also { stamp(id) } } != null) changed()
    }

    fun removeProject(projectId: String) {
        val gone = synchronized(lock) {
            byId.values.filter { it.projectId == projectId }.map { it.id }.onEach { byId.remove(it); stamp(it) }
        }
        if (gone.isNotEmpty()) changed()
    }

    /**
     * A transcript was saved (the chat store calls this on every save, i.e. while an answer streams):
     * its row is re-read in the next throttled pass, never more than once per [minGapMs].
     */
    override fun transcriptChanged(projectId: String, chatId: String) {
        synchronized(lock) { dirtyChats += projectId to chatId }
        schedulePass()
    }

    /** A project's chat list changed (new, renamed or deleted chat): reconciled in the next throttled pass. */
    fun chatListChanged(projectId: String) {
        synchronized(lock) { dirtyProjects += projectId }
        schedulePass()
    }

    /** The mission's turn ended: its live state is dropped and its resting state read from the transcript. */
    fun settle(id: String) {
        val m = update(id) { it.copy(state = MissionState.Done(it.verified), pendingAskId = null) } ?: return
        transcriptChanged(m.projectId, m.id)
    }

    /**
     * The persisted send queue in order (0.4 schema, [QueuedRef] per entry): missions with queued items are
     * `Queued(pos)` unless they hold the slot; a mission no longer queued goes back to its resting state.
     */
    override fun applyQueue(queue: List<QueuedRef>) {
        val firstPos = LinkedHashMap<String, Int>()
        queue.forEachIndexed { i, q -> q.chatId?.let { if (it !in firstPos) firstPos[it] = i } }
        var touched = false
        synchronized(lock) {
            for ((id, m) in byId.entries.toList()) {
                val pos = firstPos[id]
                val next = when {
                    m.state.holdsSlot -> m.copy(queuePos = pos)
                    pos != null -> m.copy(state = MissionState.Queued(pos), queuePos = pos)
                    m.state is MissionState.Queued -> m.copy(state = MissionState.Done(m.verified), queuePos = null)
                    else -> m
                }
                if (next != m) { byId[id] = next; stamp(id); touched = true }
            }
        }
        if (touched) changed()
    }

    /** Writes now (app going to background, tests). */
    override fun flushNow() = runPass()

    private fun changed() {
        publish()
        schedulePass()
    }

    private fun publish() {
        _missions.value = synchronized(lock) { byId.values.sortedByDescending { it.updatedAt } }
    }

    private fun schedulePass() {
        val wait: Long
        synchronized(lock) {
            if (passScheduled) return
            passScheduled = true
            wait = (lastPassAt + minGapMs - clock()).coerceAtLeast(0L)
        }
        scheduler.schedule(wait) { runPass() }
    }

    private fun runPass() {
        val dirty: List<Pair<String, String>>
        synchronized(lock) {
            passScheduled = false
            lastPassAt = clock()
            dirty = dirtyChats.toList()
            dirtyChats.clear()
        }
        val projectsDirty = synchronized(lock) { dirtyProjects.toList().also { dirtyProjects.clear() } }
        if (projectsDirty.isNotEmpty()) reconcileProjects(projectsDirty)
        if (dirty.isNotEmpty()) {
            val titles = HashMap<String, Map<String, TranscriptSource.ChatRef>>()
            for ((projectId, chatId) in dirty) {
                val chat = titles.getOrPut(projectId) { source.chats(projectId).associateBy { it.id } }[chatId]
                val tail = source.tail(projectId, chatId)
                synchronized(lock) {
                    val cur = byId[chatId]
                    byId[chatId] = when {
                        cur == null && chat == null -> return@synchronized
                        cur == null -> MissionSummary(
                            id = chatId, projectId = projectId, title = chat!!.title,
                            state = FileTranscriptSource.restingState(tail), startedAt = chat.createdAt,
                            updatedAt = maxOf(chat.updatedAt, tail?.lastAt ?: 0L), preview = tail?.preview.orEmpty(),
                        )
                        else -> {
                            val resting = FileTranscriptSource.restingState(tail)
                            val live = cur.state.holdsSlot || cur.state is MissionState.Queued
                            cur.copy(
                                title = chat?.title?.ifBlank { null } ?: cur.title,
                                preview = tail?.preview ?: cur.preview,
                                updatedAt = maxOf(cur.updatedAt, tail?.lastAt ?: 0L),
                                state = if (live || cur.state is MissionState.Blocked && resting !is MissionState.Done) cur.state else resting,
                                verified = (resting as? MissionState.Done)?.verified ?: cur.verified,
                            )
                        }
                    }
                }
            }
            publish()
        }
        write()
    }

    /** Adds the new chats of [projectIds], drops their deleted ones, updates titles; other projects untouched. */
    private fun reconcileProjects(projectIds: List<String>) {
        for (pid in projectIds) {
            val chats = source.chats(pid)
            if (chats.isEmpty() && !source.projects().any { it.id == pid }) {
                synchronized(lock) { byId.values.removeAll { it.projectId == pid && !it.state.holdsSlot } }
                continue
            }
            val ids = chats.map { it.id }.toSet()
            for (chat in chats) {
                val cur = get(chat.id)
                if (cur == null) {
                    val tail = source.tail(pid, chat.id)
                    synchronized(lock) {
                        // A row written while the tail was read is newer: kept.
                        byId.putIfAbsent(chat.id, MissionSummary(
                            id = chat.id, projectId = pid, title = chat.title,
                            state = FileTranscriptSource.restingState(tail), startedAt = chat.createdAt,
                            updatedAt = maxOf(chat.updatedAt, tail?.lastAt ?: 0L), preview = tail?.preview.orEmpty(),
                        ))
                    }
                } else if (chat.title.isNotBlank() && chat.title != cur.title) {
                    // Re-read under the lock: a stale copy would undo a live write (UXB12).
                    synchronized(lock) { byId[chat.id]?.let { now -> byId[chat.id] = now.copy(title = chat.title) } }
                }
            }
            if (chats.isNotEmpty()) synchronized(lock) {
                byId.values.removeAll { it.projectId == pid && it.id !in ids && !it.state.holdsSlot && it.state !is MissionState.Queued }
            }
        }
        publish()
    }

    private fun write() {
        val snapshot = synchronized(lock) { byId.values.toList() }
        val body = JSONObject()
            .put("v", 1)
            .put("missions", JSONArray().apply { snapshot.forEach { put(it.toJson()) } })
            .toString()
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(body)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            writeCount++
        }.onFailure(onCorrupt)
    }
}

/** One queue entry as the index needs it (decoupled from the UI's QueuedFollowUp). */
data class QueuedRef(val projectId: String, val chatId: String?)
