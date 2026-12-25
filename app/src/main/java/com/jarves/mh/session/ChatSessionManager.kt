package com.jarves.mh.session

import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.SendGate
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.ui.QueuedFollowUp
import com.jarves.mh.ui.SendQueueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the manager needs besides [ChatSessionHost]: storage of the queue and the other busy work. */
internal interface SessionManagerHooks {
    fun loadMessages(projectId: String, chatId: String): List<ChatMessage>
    fun loadQueue(): String?
    fun saveQueue(encoded: String)
    /** An Android build or a terminal command holds the Linux guest: no turn starts meanwhile. */
    fun externalBusy(): Boolean
    fun chatTitle(projectId: String, chatId: String): String?
    /** The person deleted this chat (its Undo window may still be open): nothing queued for it ever starts. */
    fun chatDeleted(projectId: String, chatId: String): Boolean = false
    /** A chat that is not on screen sent its queued message (m1): a quiet note, never a navigation. */
    fun sentInBackground(chatTitle: String) {}
    /** The running chat, the queue badges or the open chat changed. */
    fun sessionsChanged() {}
    /**
     * B4.4 group fix: a queued message is about to start — a group member's on its own [engine], the person's own (null)
     * on their engine again. False = the switch did not happen: the message waits (never runs on the wrong engine).
     */
    fun useEngine(engine: com.jarves.mh.ui.TurnEngine?): Boolean = true
}

/**
 * H6a: the RunHost's view of chat turns. Every turn a [ChatSession] starts on a CLI bridge is a run of the app-scoped
 * RunHost (journaled, sequenced, in the foreground service's notification, resumed after process death). Default: none.
 */
internal interface RunTracker {
    /** A turn started in [session]; returns its run id (or null when nothing tracks runs). */
    fun turnStarted(session: ChatSession): String? = null
    fun event(runId: String, event: RuntimeEvent) {}
    fun turnEnded(runId: String) {}

    companion object {
        val NONE = object : RunTracker {}
    }
}

/**
 * Owns the [ChatSession]s of the open project, keyed by chat id (0.4 L5): the chat on screen
 * ([active]), the one whose turn runs ([running], one at a time, app-wide), the send queue shared
 * by all chats (persisted, so it survives the process being killed), and the routing of runtime
 * events to the session that started the turn.
 */
internal class ChatSessionManager(
    private val host: ChatSessionHost,
    private val hooks: SessionManagerHooks,
    private val scope: CoroutineScope,
    /** Lane N (ADR 0003): the one run slot, shared with Poste and a later background runner. */
    val slots: com.jarves.mh.mission.RunSlotPort = com.jarves.mh.mission.RunSlots(),
    /** H6a: the app-scoped RunHost's record of each turn ([scope] itself comes from the RunHost, not a view model). */
    private val runs: RunTracker = RunTracker.NONE,
    private val sessionFactory: (Project, String, List<ChatMessage>) -> ChatSession = { project, chatId, messages ->
        ChatSession(project, chatId, messages, host, scope)
    },
) {
    /** The RunHost run id of the turn running in each chat (H6a). */
    private val runIds = HashMap<String, String>()

    /** The run id of [chatId]'s live turn, or null. */
    fun runIdOf(chatId: String): String? = runIds[chatId]

    private val sessions = LinkedHashMap<String, ChatSession>()
    private val _active = MutableStateFlow<ChatSession?>(null)
    /** The chat on screen. */
    val active: StateFlow<ChatSession?> = _active.asStateFlow()
    private val _running = MutableStateFlow<ChatSession?>(null)
    /** The chat whose turn is running (any chat of the open project), or null. */
    val running: StateFlow<ChatSession?> = _running.asStateFlow()
    /** The session that started the latest turn: runtime events go there (late events included). */
    var turnOwner: ChatSession? = null
        private set

    /** Messages waiting for the network or for the running turn, all chats, oldest first. */
    private val queue = java.util.ArrayDeque<QueuedFollowUp>()
    private val _queued = MutableStateFlow<List<QueuedFollowUp>>(emptyList())

    /** Lane N: the persisted queue as a flow (Poste « En file », the mission index). Same 0.4 entries. */
    val queued: StateFlow<List<QueuedFollowUp>> = _queued.asStateFlow()
    /** Set while Stop is ending a turn so the next queued item ("send now") can go. */
    var steeringToFollowUp: Boolean = false

    init {
        queue.addAll(SendQueueStore.decode(hooks.loadQueue()))
        _queued.value = queue.toList()
    }

    fun session(chatId: String): ChatSession? = sessions[chatId]
    fun all(): Collection<ChatSession> = sessions.values

    /** The open chat's session, creating it from the saved transcript if needed. */
    fun open(project: Project, chatId: String, messages: List<ChatMessage>? = null): ChatSession {
        _active.value?.flush()
        val existing = sessions[chatId]?.takeIf { it.project.id == project.id }
        val session = existing ?: sessionFactory(project, chatId, messages ?: hooks.loadMessages(project.id, chatId)).also {
            sessions[chatId] = it
        }
        _active.value = session
        refreshQueue()
        return session
    }

    /** Session for a chat that is not on screen (a queued message leaving in the background). */
    private fun background(project: Project, chatId: String): ChatSession =
        sessions[chatId]?.takeIf { it.project.id == project.id }
            ?: sessionFactory(project, chatId, hooks.loadMessages(project.id, chatId)).also { sessions[chatId] = it }

    /** The project closed (nothing runs): every session goes; their transcripts are saved already. */
    fun closeAll() {
        sessions.values.forEach { it.flush(); it.cancelSideWork(); it.persistMessages() }
        sessions.clear()
        _active.value = null
        if (_running.value != null) _running.value = null
        hooks.sessionsChanged()
    }

    /** A deleted chat's session goes away (never the running one). */
    fun forget(chatId: String) {
        val session = sessions[chatId] ?: return
        if (session === _running.value) return
        sessions.remove(chatId)
        if (_active.value === session) _active.value = null
    }

    val anyBusy: Boolean get() = _running.value != null || !slots.isFree || sessions.values.any { it.resendInFlight }

    /** True when [session] must queue: a turn runs, or another mission holds the slot (Running OR Parked). */
    @Suppress("UNUSED_PARAMETER")
    fun busyFor(session: ChatSession): Boolean = anyBusy || routineHoldsEngine()

    /**
     * F5 S7: true while a routine runs on the open engine's CLI bridge (one session per bridge). A chat send then queues
     * behind it — never a second session on that bridge — and the queue drains when the routine lets the bridge go.
     */
    @Volatile var engineHeldByRoutine: () -> Boolean = { false }

    fun routineHoldsEngine(): Boolean = runCatching { engineHeldByRoutine() }.getOrDefault(false)

    /** F5 R3 N-M3: automatic turn starts (verify fix, Reprendre) that found a routine on the bridge; first out on drain. */
    private class HeldStart(val projectId: String, val chatId: String, val start: () -> Unit)
    private val heldStarts = ArrayDeque<HeldStart>()

    fun deferStart(projectId: String, chatId: String, start: () -> Unit) {
        synchronized(heldStarts) { heldStarts.addLast(HeldStart(projectId, chatId, start)) }
    }

    // ---------------------------------------------------------------------------------------
    // Runtime events and turn lifecycle
    // ---------------------------------------------------------------------------------------

    /** The chat whose event [dispatch] is handing to its session right now (H6a: its turn end is told after the event). */
    private var dispatchingChat: String? = null
    private var endedInDispatch: String? = null

    fun dispatch(event: RuntimeEvent) {
        val target = turnOwner ?: _active.value ?: return
        val runId = runIds[target.chatId]
        val outer = dispatchingChat
        val outerEnded = endedInDispatch
        dispatchingChat = target.chatId
        endedInDispatch = null
        // STOP critic R2 S2: a stopped run's late words are dropped by the chat; the journal skips them too.
        val dropped = target.dropsAsStopped(event)
        val ended = try {
            target.onRuntimeEvent(event)
            endedInDispatch
        } finally {
            dispatchingChat = outer
            endedInDispatch = outerEnded
        }
        if (runId != null && !dropped) {
            // H6a: the run records every event in order, the terminal one included; a terminal event the session
            // absorbed (a failed key retried with the next one, a stale session's end) is not the run's end.
            if (!event.endsTurn() || ended == runId) runs.event(runId, event)
        }
        // The turn ended on this event: the run ends after its last event is journaled (never before it).
        ended?.let(runs::turnEnded)
    }

    private fun RuntimeEvent.endsTurn() = this is RuntimeEvent.SessionCompleted || this is RuntimeEvent.SessionFailed

    fun onTurnStarted(session: ChatSession) {
        // One slot: a turn only ever starts through the gate (drain / sendIn check it), so this always succeeds;
        // a false here would mean a second live CLI and is logged by the slot's history.
        slots.acquire(session.chatId)
        runs.turnStarted(session)?.let { runIds[session.chatId] = it }
        turnOwner = session
        _running.value = session
        hooks.sessionsChanged()
    }

    fun onTurnEnded(session: ChatSession) {
        if (_running.value === session) _running.value = null
        slots.release(session.chatId)
        runIds.remove(session.chatId)?.let { runId ->
            // Inside dispatch of this chat's event: told by dispatch once the event itself is recorded.
            if (dispatchingChat == session.chatId) endedInDispatch = runId else runs.turnEnded(runId)
        }
        steeringToFollowUp = false
        hooks.sessionsChanged()
        if (queue.isNotEmpty()) {
            scope.launch {
                delay(150)
                if (_running.value == null) drain(preferred = session, anyChat = true)
            }
        } else {
            // B4.4 group fix (code review MUST 2): the round is over — the person's own engine again (a no-op when no
            // member switched away from it). When it cannot switch back now, their next message does it.
            scope.launch {
                delay(150)
                if (_running.value == null && queue.isEmpty()) runCatching { hooks.useEngine(null) }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Send queue
    // ---------------------------------------------------------------------------------------

    /** Queues a message of [session]; true when it waits behind a turn of ANOTHER chat. */
    fun enqueue(session: ChatSession, prompt: String, attachments: List<ChatAttachment>, modeOverride: AgyMode?, wrap: com.jarves.mh.model.PromptWrap? = null, engine: com.jarves.mh.ui.TurnEngine? = null): Boolean {
        queue.addLast(QueuedFollowUp(projectId = session.project.id, prompt = prompt, attachments = attachments, modeOverride = modeOverride, chatId = session.chatId, wrap = wrap, engine = engine))
        session.update { it.copy(pendingAttachments = emptyList()) }
        refreshQueue()
        val runningOther = _running.value
        return runningOther != null && runningOther !== session
    }

    /** Edit/Retry offline: the item is built by the session (it carries a preamble). */
    fun enqueue(item: QueuedFollowUp) {
        queue.addLast(item)
        refreshQueue()
    }

    fun remove(id: String) {
        if (queue.removeAll { it.id == id }) refreshQueue()
    }

    /**
     * A deleted mission's queued messages go with it (RV-N MUST 2): no ghost « En file » row in Poste, and nothing
     * left at the head of the queue for a chat that no longer exists.
     */
    fun dropQueued(projectId: String, chatId: String) {
        if (queue.removeAll { it.projectId == projectId && it.chatId == chatId }) refreshQueue()
    }

    /**
     * Poste « Supprimer » (RV-N2 MUST 1): [chatId]'s queued items leave the queue at once, so the run that ends inside
     * the 10 s Undo window cannot start them. They are returned, in queue order, for Undo to [enqueue] back.
     */
    fun takeQueued(projectId: String, chatId: String): List<QueuedFollowUp> {
        val mine = queue.filter { it.projectId == projectId && it.chatId == chatId }
        if (mine.isNotEmpty()) {
            // RV-N3 SHOULD 3: each item remembers the id of the item before it, so Undo puts it back in its place.
            val list = queue.toList()
            mine.forEach { item ->
                val at = list.indexOf(item)
                takenAfter[item.id] = list.subList(0, at).lastOrNull { o -> mine.none { it.id == o.id } }?.id
            }
            queue.removeAll { it.projectId == projectId && it.chatId == chatId }
            refreshQueue()
        }
        return mine
    }

    /** For [restoreQueued]: the item each taken item followed (null = it was first). */
    private val takenAfter = HashMap<String, String?>()

    /**
     * Undo of « Supprimer » (RV-N3 SHOULD 3): [items] go back where they were — right after the item they followed
     * (or first), not at the tail behind what was queued during the Undo window. An item whose predecessor left the
     * queue meanwhile goes after the nearest older survivor, else first.
     */
    fun restoreQueued(items: List<QueuedFollowUp>) {
        if (items.isEmpty()) return
        val list = queue.toMutableList()
        var lastPlaced: String? = null
        var lastAnchor: String? = null
        for (item in items) {
            val after = takenAfter.remove(item.id)
            val index = when {
                // Several items taken from the same place keep their order.
                lastPlaced != null && after == lastAnchor -> list.indexOfFirst { it.id == lastPlaced } + 1
                after == null -> 0
                list.any { it.id == after } -> list.indexOfFirst { it.id == after } + 1
                else -> lastPlaced?.let { id -> list.indexOfFirst { it.id == id } + 1 } ?: 0
            }
            list.add(index.coerceIn(0, list.size), item)
            lastPlaced = item.id
            lastAnchor = after
        }
        queue.clear()
        queue.addAll(list)
        refreshQueue()
    }

    /** "Envoyer maintenant": the item goes first; returns it, or null. */
    fun moveToFront(id: String): QueuedFollowUp? {
        val selected = queue.firstOrNull { it.id == id } ?: return null
        queue.remove(selected)
        queue.addFirst(selected)
        refreshQueue()
        return selected
    }

    /** Stop in [session]: its queued messages go too (other chats keep theirs). */
    fun clearQueue(session: ChatSession) {
        // CRITIC_F5_R3 MUST-R3-1: Stop means stop — a held automatic start of this chat goes too.
        synchronized(heldStarts) { heldStarts.removeAll { it.projectId == session.project.id && it.chatId == session.chatId } }
        if (queue.removeAll { SendQueueStore.belongsTo(it, session.project.id, session.chatId) }) refreshQueue()
    }

    val hasQueued: Boolean get() = queue.isNotEmpty()

    /** Messages waiting, all chats (the background-run notification shows it). */
    val queuedCount: Int get() = queue.size

    /** The title of the chat whose turn makes [session]'s messages wait, or null. */
    fun waitingBehind(session: ChatSession): String? {
        val other = _running.value?.takeIf { it !== session } ?: return null
        return hooks.chatTitle(other.project.id, other.chatId)
    }

    /** Chats of [projectId] holding a queued message (drawer badge). */
    fun queuedChatIds(projectId: String?): Set<String> =
        if (projectId == null) emptySet() else queue.filter { it.projectId == projectId }.mapNotNull { it.chatId }.toSet()

    /** Saves the whole queue and gives every session its own items. */
    fun refreshQueue() {
        hooks.saveQueue(SendQueueStore.encode(queue))
        _queued.value = queue.toList()
        sessions.values.forEach { s ->
            val mine = queue.filter { SendQueueStore.belongsTo(it, s.project.id, s.chatId) }
            if (mine != s.state.value.queuedFollowUps) s.update { it.copy(queuedFollowUps = mine) }
        }
        hooks.sessionsChanged()
    }

    /**
     * Sends what can leave now: the [preferred] chat's next item, then the chat on screen's, then
     * (when [anyChat]: network back, app restarted, a turn ended) another chat of the project, in
     * ITS OWN session in the background — the person is never taken to another chat (m1).
     */
    fun drain(preferred: ChatSession? = null, anyChat: Boolean = false) {
        val busy = anyBusy || hooks.externalBusy() || routineHoldsEngine()
        if (!host.online() || busy) {
            refreshQueue()
            return
        }
        // F5 R3 N-M3: a turn start that waited for a routine goes first, exactly as it was asked (auto kind kept).
        // CRITIC_F5_R3 MUST-R3-1: a chat deleted meanwhile never runs it (RV-N2); Stop already dropped its entries.
        while (true) {
            val held = synchronized(heldStarts) { heldStarts.removeFirstOrNull() } ?: break
            if (hooks.chatDeleted(held.projectId, held.chatId)) continue
            held.start()
            return
        }
        val candidates = listOfNotNull(preferred, _active.value).distinct()
        for (s in candidates) {
            // A deleted mission never runs, even inside its Undo window (RV-N2 MUST 1, belt to takeQueued).
            if (hooks.chatDeleted(s.project.id, s.chatId)) continue
            val next = SendQueueStore.next(queue, s.project.id, s.chatId) ?: continue
            if (!SendGate.canDrain(host.online(), busy, 1)) return
            startQueued(s, next)
            return
        }
        if (!anyChat) {
            refreshQueue()
            return
        }
        val reference = _active.value ?: preferred ?: return
        // Oldest first; an entry whose chat has no title (gone, or not of this project's list) is skipped, never
        // sent and never allowed to hold up the chats behind it (RV-N MUST 2). It is kept: nothing is dropped here.
        for (other in queue.filter { it.projectId == reference.project.id && it.chatId != null && it.chatId != reference.chatId }) {
            val chatId = other.chatId ?: continue
            if (hooks.chatDeleted(reference.project.id, chatId)) continue
            val title = hooks.chatTitle(reference.project.id, chatId) ?: continue
            startQueued(background(reference.project, chatId), other)
            // 0.1.1 groups: a member answering in the group thread is no « message sent in … » of the person's.
            if (other.wrap?.silent != true) hooks.sentInBackground(title)
            return
        }
        refreshQueue()
    }

    /** Group fix: how many drains in a row found the member's engine could not be switched to (bounded retries). */
    private var switchRetries = 0

    private fun startQueued(session: ChatSession, item: QueuedFollowUp) {
        // B4.4 group fix: a group member's message runs on its own engine, switched to just before it starts; when the
        // switch cannot happen now, the message stays first in the queue for the next drain.
        if (!runCatching { hooks.useEngine(item.engine) }.getOrDefault(false)) {
            refreshQueue()
            if (switchRetries++ < MAX_SWITCH_RETRIES) scope.launch {
                delay(SWITCH_RETRY_MS)
                if (_running.value == null) drain(preferred = session, anyChat = true)
            }
            return
        }
        switchRetries = 0
        queue.remove(item)
        refreshQueue()
        item.historyPreamble?.let(session::useHistoryPreamble)
        session.startPrompt(item.prompt, item.attachments, modeOverride = item.modeOverride, wrap = item.wrap)
    }
}

private const val MAX_SWITCH_RETRIES = 20
private const val SWITCH_RETRY_MS = 1_000L
