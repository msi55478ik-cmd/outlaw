package com.jarves.mh.outlaw.run

import android.app.Application
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.outlaw.core.RunEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** What the host does with a run it found in the journal when the process started (NATIVE_HARNESS §11). */
enum class RecoveryAction {
    /** It was RUNNING/STARTING/WAITING_NETWORK: the engine session is resumed (an acknowledged prompt is never re-sent). */
    RESUME,
    /** It was PARKED on an approval: the engine is resumed and asks again (new request); the old ask is never answered allow. */
    REASK,
    /** It was QUEUED: it stays queued. */
    KEEP_QUEUED,
}

data class Recovery(val status: RunStatus, val action: RecoveryAction, val engine: EngineRecord)

/**
 * The words the host writes into a run's status detail (the notification line, the run's end card). French defaults
 * for tests; the Application fills them from the app's resources in the person's locale (RV-H6a SHOULD 4).
 */
data class RunTexts(
    val resumingAfterRestart: String = "Reprise après redémarrage",
    val interruptedByRestart: String = "Interrompue par un redémarrage",
    val engineUnavailable: String = "Moteur indisponible",
    val resumeImpossible: String = "Reprise impossible après le redémarrage d’Outlaw",
    val cancelled: String = "Annulé",
    val stopped: String = "Arrêté",
    val interrupted: String = "Interrompu",
    val parkRefused: String = "Refusé : pas de réponse en 10 min",
    // H6b (R2): the queue, the network wait and the emergency stop.
    val queued: String = "En file",
    val waitPrevious: String = "attend la tâche précédente",
    val waitNetwork: String = "attend le réseau",
    val waitWifi: String = "attend le Wi-Fi",
    val waitCharging: String = "attend la charge",
    val waitBattery: String = "batterie faible",
    val waitThermal: String = "téléphone trop chaud",
    val previousFailed: String = "Annulé : la tâche précédente n’a pas réussi",
    val waitingNetwork: String = "En attente du réseau",
    val pausedNetwork: String = "En pause · réseau",
    val emergencyStop: String = "Arrêt d’urgence",
    /** F5 S7: a routine on a CLI engine that is running a chat (one session per bridge) waits in the queue. */
    val engineBusy: String = "moteur occupé",
    /** RV-H6b M2: words the person typed that never reached the run before it ended (kept, never dropped silently). */
    val undelivered: String = "%1\$d message(s) non remis",
) {
    fun undeliveredDetail(n: Int): String = runCatching { undelivered.format(n) }.getOrDefault("$n")

    /** « En file · attend le Wi-Fi · batterie faible ». */
    fun waitDetail(blockers: Set<QueueBlocker>): String = (listOf(queued) + blockers.map {
        when (it) {
            QueueBlocker.PREVIOUS -> waitPrevious
            QueueBlocker.NETWORK -> waitNetwork
            QueueBlocker.UNMETERED -> waitWifi
            QueueBlocker.CHARGING -> waitCharging
            QueueBlocker.BATTERY_LOW -> waitBattery
            QueueBlocker.THERMAL -> waitThermal
        }
    }).joinToString(" · ")
}

/** An adapter that can take words mid-run (native: next tool boundary; CLI: the chat's follow-up). */
interface SteerableEngine {
    suspend fun steer(runId: String, text: String): Boolean
}

/**
 * The app-scoped run host (H6a, R1; NATIVE_HARNESS §11–13). One instance per process, created by
 * [com.jarves.mh.OutlawApplication]; runs live in [scope] (a [SupervisorJob]) — never in a view model's scope — so backing
 * out of the app, a cleared view model or a recreated activity does not stop them; the foreground [RunService] keeps the
 * process alive while anything is live or queued.
 *
 * Two kinds of run go through it, both journaled ([FileRunJournal]) with sequenced events:
 * - runs [submit]ted with a [RunSpec]: the host starts them through the [EngineAdapter] of their engine (at most
 *   [maxLive] live at once, §12) and resumes them after process death;
 * - chat turns the existing ChatSession path started on a CLI bridge ([track] / [record] / [finishTracked]): the host
 *   records them so the notification, the journal and the resume after process death cover them too.
 *
 * Approvals: a run that waits on the person is PARKED, keeps its slot, and after [parkTimeoutMs] with no answer the ask is
 * REFUSED through [refuseApproval]. The host never answers an approval allow — not on resume, not on timeout, never.
 */
class RunHostImpl(
    val journal: FileRunJournal,
    /** Live runs share this scope; a test passes its own. */
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: () -> Long = System::currentTimeMillis,
    val maxLive: Int = MAX_LIVE_RUNS,
    val parkTimeoutMs: Long = PARK_TIMEOUT_MS,
    /** Refuses one waiting approval (production: ApprovalBroker.answer(id, allow = false)). Deny only. */
    @Volatile var refuseApproval: (approvalId: String) -> Unit = {},
    private val newRunId: () -> String = { "run-" + UUID.randomUUID().toString() },
    /**
     * MUST 1 (RV-H6a): how long a run recovered at process start may wait to be claimed (by its chat, or by its
     * engine's adapter registering) before it ends FAILED « Interrompue par un redémarrage » — so nothing stays QUEUED
     * for ever, pinning the foreground service, and nothing comes back at the next start.
     */
    val recoveryClaimMs: Long = RECOVERY_CLAIM_MS,
) : RunHost {

    /** Localized status details (the Application sets them from resources). */
    @Volatile var texts: RunTexts = RunTexts()

    private val adapters = ConcurrentHashMap<EngineId, EngineAdapter>()
    private val _runs = MutableStateFlow<List<RunStatus>>(emptyList())
    override val runs: StateFlow<List<RunStatus>> = _runs.asStateFlow()

    private val lock = Any()
    private val statuses = LinkedHashMap<String, RunStatus>()
    private val engines = HashMap<String, EngineRecord>()
    private val flows = ConcurrentHashMap<String, MutableSharedFlow<SequencedEvent>>()
    private val startedAt = HashMap<String, Long>()
    private val parkJobs = HashMap<String, Job>()
    /** Chat turns: chatId -> runId of the turn that runs there, or of a run waiting to be resumed there. */
    private val trackedByChat = HashMap<String, String>()
    private val tracked = HashSet<String>()
    /**
     * RV-H6a2 MUST 1: recovered RESUME/REASK runs not handed over yet (to their chat, or resumed through their adapter
     * with resume = true). [pump] never starts them: a fresh start would re-send the original prompt with no history,
     * outside its chat, and run every tool call of the cut turn again.
     */
    private val recovering = HashSet<String>()
    /**
     * Outlaw 0.1.1 final, item 19 kept RV-H6a whole: a run recovered at process start (a chat turn waiting for its chat, a
     * RESUME/REASK run) holds the foreground service until it is claimed, ends, or [recoveryClaimMs] passes — the queue's
     * ordinary QUEUED runs (charger, Wi-Fi, a cooler phone) still keep neither the service nor the tick.
     */
    private val awaitingClaim = HashSet<String>()
    private var ticker: Job? = null

    /**
     * H6b: the task queue's admission (production: [Autonomy.queue]); null = every queued run may start (R1 behaviour).
     * Asked for each queued submitted run before [pump] starts it; never for chat turns (the person is there).
     */
    @Volatile var admission: ((RunStatus, List<RunStatus>) -> Admission)? = null
    /** H6b 4G resume: null = a network drop ends the run FAILED (R1 behaviour). */
    @Volatile var resumePolicy: ResumePolicy? = null
    /** The phone has a network now (production: [Autonomy.conditions]). */
    @Volatile var online: () -> Boolean = { true }
    /** Words for a run that cannot take them now wait here (« En attente du réseau »). */
    @Volatile var offlineQueue: OfflineQueue? = null
    /** Emergency stop: stops every chat turn through its chat (production: VmRunHost). */
    @Volatile var onStopChatTurns: () -> Unit = {}
    private val processKillers = java.util.concurrent.CopyOnWriteArrayList<() -> Int>()
    private val netTries = HashMap<String, Int>()
    private val netJobs = HashMap<String, Job>()
    private val netPaused = HashSet<String>()
    private val flushPending = HashSet<String>()
    private val flushMutex = kotlinx.coroutines.sync.Mutex()

    /** Emergency stop: kills processes the runs started (PRoot children, background jobs); returns how many. */
    fun addProcessKiller(killer: () -> Int) { processKillers += killer }

    /** Listeners told when anything is live or queued (RunService start/stop). */
    @Volatile var onLiveChanged: (live: Boolean) -> Unit = {}

    fun register(adapter: EngineAdapter) { adapters[adapter.id] = adapter }
    fun adapter(id: EngineId): EngineAdapter? = adapters[id]

    fun status(runId: String): RunStatus? = synchronized(lock) { statuses[runId] }
    fun engineRecord(runId: String): EngineRecord = synchronized(lock) { engines[runId] } ?: EngineRecord()
    fun startedAtMillis(runId: String): Long? = synchronized(lock) { startedAt[runId] }

    /** True while a run is live (starting, running, parked, waiting for the network) or queued. */
    val hasLiveWork: Boolean get() = synchronized(lock) { statuses.values.any { it.state.live || it.state == RunState.QUEUED } }

    /** Outlaw 0.1.1 final, item 19: something really executes (queued runs excluded) — what the tick and service need. */
    val hasRunningWork: Boolean get() = synchronized(lock) { statuses.values.any { it.state.live } }

    fun liveRuns(): List<RunStatus> = synchronized(lock) { statuses.values.filter { it.state.live } }

    // ------------------------------------------------------------------------------------------------------------
    // Submitted runs
    // ------------------------------------------------------------------------------------------------------------

    override suspend fun submit(spec: RunSpec) {
        val status = RunStatus(spec, RunState.QUEUED)
        synchronized(lock) { statuses[spec.runId] = status; engines[spec.runId] = EngineRecord() }
        journal.saveStatusNow(status)
        journal.saveEngine(spec.runId, EngineRecord())
        publish()
        pump()
    }

    /**
     * Starts queued submitted runs while fewer than [maxLive] are live; oldest first. Never a recovered run (RV-H6a2
     * MUST 1): a recovered chat turn waits for its chat, a recovered submitted run resumes only through [applyRecovery].
     */
    fun pump() {
        val waiting = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val toStart = synchronized(lock) {
            // RV-H6b SHOULD 7: a run paused « En pause · réseau » does not hold a slot while it waits for the network.
            var live = statuses.values.count { it.state.live && it.spec.runId !in netPaused }
            val submitted = statuses.values.filter { it.spec.runId !in tracked && engines[it.spec.runId]?.chatTurn != true }
            val admit = admission
            val out = mutableListOf<RunStatus>()
            for (s in submitted) {
                val id = s.spec.runId
                if (s.state != RunState.QUEUED || id in recovering || adapters[s.spec.engine] == null) continue
                // F5 S7: a CLI bridge runs one session at a time. While its engine runs anything else (a chat turn or
                // another run), this run waits « En file · moteur occupé » — it never falls back to another engine.
                if (s.spec.engine != EngineId.OUTLAW && statuses.values.any { o -> o.spec.runId != id && o.spec.engine == s.spec.engine && o.state.live }) {
                    val d = queuedBusyDetail()
                    if (s.detail != d) { statuses[id] = s.copy(detail = d); waiting += id }
                    continue
                }
                // H6b: the queue's conditions (« Mode Sobre », Wi-Fi, charge, previous task, battery, heat).
                when (val a = admit?.let { runCatching { it(s, submitted) }.getOrDefault(Admission.Start) } ?: Admission.Start) {
                    Admission.Start -> if (live < maxLive) {
                        val st = s.copy(state = RunState.STARTING, detail = "")
                        statuses[id] = st; startedAt[id] = clock(); out += st; live++
                    }
                    is Admission.Wait -> {
                        val d = texts.waitDetail(a.blockers)
                        if (s.detail != d) { statuses[id] = s.copy(detail = d); waiting += id }
                    }
                    Admission.PreviousFailed -> dropped += id
                }
            }
            out
        }
        waiting.forEach(::persist)
        dropped.forEach { end(it, RunState.CANCELLED, texts.previousFailed, StopReason.USER, RunEnd.CANCELLED) }
        if (waiting.isNotEmpty() && toStart.isEmpty()) publish()
        toStart.forEach { s ->
            journal.saveStatusNow(s.copy(state = RunState.STARTING))
            launchStart(s.spec, resume = false)
        }
        if (toStart.isNotEmpty()) publish()
    }

    private fun queuedBusyDetail(): String = texts.queued + " · " + texts.engineBusy

    private fun launchStart(spec: RunSpec, resume: Boolean, reask: Boolean = false) {
        val adapter = adapters[spec.engine] ?: return fail(spec.runId, texts.engineUnavailable, StopReason.NOT_INSTALLED)
        scope.launch {
            val emit: suspend (RuntimeEvent) -> Unit = { record(spec.runId, it) }
            try {
                val rec = engineRecord(spec.runId)
                if (resume && rec.promptAcknowledged && rec.engineSessionId != null) {
                    // Never re-send the acknowledged prompt; never replay an approval (a PARKED run asks again).
                    if (reask) rec.parkedApprovalIds.forEach { runCatching { refuseApproval(it) } }
                    setEngine(spec.runId, rec.copy(parkedApprovalIds = emptyList()))
                    update(spec.runId) { it.copy(state = RunState.RUNNING, detail = "") }
                    if (!adapter.resume(spec.runId, rec.engineSessionId, emit)) {
                        fail(spec.runId, texts.resumeImpossible, StopReason.CRASH, RunEndCode.RESTART_RESUME_IMPOSSIBLE)
                    } else scheduleFlush(spec.runId)
                } else {
                    // Not acknowledged: the prompt never reached the engine, so it is sent (once).
                    val session = adapter.start(spec, emit)
                    synchronized(lock) { engines[spec.runId] = (engines[spec.runId] ?: EngineRecord()).copy(engineSessionId = session) }
                    journal.saveEngine(spec.runId, engineRecord(spec.runId))
                    update(spec.runId) { if (it.state == RunState.STARTING) it.copy(state = RunState.RUNNING) else it }
                    // RV-H6b M2: words typed while the run was QUEUED go to the engine once it runs.
                    scheduleFlush(spec.runId)
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                fail(spec.runId, t.message ?: t.javaClass.simpleName, StopReason.CRASH)
            }
        }
    }

    override fun events(runId: String, afterSeq: Long): Flow<SequencedEvent> = channelFlow {
        val buffer = Channel<SequencedEvent>(Channel.UNLIMITED)
        // Subscribe to live events BEFORE reading the journal, so nothing falls between replay and live.
        val live = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { flowOf(runId).collect { buffer.send(it) } }
        var last = afterSeq
        for (e in journal.eventsAfterNow(runId, afterSeq)) { send(e); last = e.seq }
        if (status(runId)?.state?.terminal != false && !isLive(runId)) { live.cancel(); return@channelFlow }
        for (e in buffer) {
            if (e.seq <= last) continue
            send(e); last = e.seq
            if (e.event.isTerminal) break
        }
        live.cancel()
    }

    private fun isLive(runId: String) = status(runId)?.let { it.state.live || it.state == RunState.QUEUED } == true

    override suspend fun steer(runId: String, text: String) {
        // beta2 gauntlet M3: words steered into a running engine (or queued for it) are key-masked like every send.
        val masked = com.jarves.mh.outlaw.connect.KeyDetector.redact(text)
        val s = status(runId) ?: return
        val q = offlineQueue
        // H6b OfflineQueue: words typed while the run waits for the network (or the phone is offline) wait « En attente
        // du réseau » and go to the engine when it is back ([flushOffline]); a steer that does not land waits too.
        // PB2-5 (RV-H6b2 S2): older words still queued for this run go first — a direct steer would overtake them.
        val olderWaiting = q != null && q.forRun(runId).isNotEmpty()
        if (q != null && runId !in synchronized(lock) { tracked } && (s.state == RunState.WAITING_NETWORK || s.state == RunState.QUEUED || !online() || olderWaiting)) {
            q.enqueue(runId, s.spec.chatId, masked)
            if (olderWaiting && s.state == RunState.RUNNING && online()) scheduleFlush(runId)
            return
        }
        val taken = (adapters[s.spec.engine] as? SteerableEngine)?.steer(runId, masked) == true
        if (!taken && q != null && s.state.live && runId !in synchronized(lock) { tracked }) q.enqueue(runId, s.spec.chatId, masked)
    }

    /** Delivers the words that waited for [runId] (oldest first) once its engine can take them. */
    suspend fun flushOffline(runId: String? = null): Int {
        val q = offlineQueue ?: return 0
        return flushMutex.withLock {
            // A run that is gone or ended can no longer take its words: they are kept as undelivered, never dropped.
            q.items.value.map { it.runId }.distinct().filter { runId == null || it == runId }
                .filter { id -> status(id)?.state?.terminal != false }
                .forEach { id -> q.retire(id, cancelled = status(id)?.state == RunState.CANCELLED) }
            q.flush(runId) { m ->
                val s = status(m.runId)
                when {
                    s == null || s.state.terminal || s.state != RunState.RUNNING || !online() -> false
                    else -> (adapters[s.spec.engine] as? SteerableEngine)?.steer(m.runId, m.text) == true
                }
            }
        }
    }

    /**
     * RV-H6b M2: [runId]'s waiting words go to its engine shortly after it reaches RUNNING (a start, a network resume) and
     * again at each later event (the engine's next turn boundary) while any are left — at most one pending flush per run.
     */
    private fun scheduleFlush(runId: String) {
        val q = offlineQueue ?: return
        if (q.forRun(runId).isEmpty()) return
        if (!synchronized(lock) { flushPending.add(runId) }) return
        scope.launch {
            try {
                delay(OFFLINE_FLUSH_DELAY_MS)
            } finally {
                synchronized(lock) { flushPending -= runId }
            }
            flushOffline(runId)
        }
    }

    override suspend fun cancel(runId: String) {
        val s = status(runId) ?: return
        when {
            s.state == RunState.QUEUED -> end(runId, RunState.CANCELLED, texts.cancelled, StopReason.USER, RunEnd.CANCELLED)
            s.state.live -> {
                runCatching { adapters[s.spec.engine]?.stop(runId) }
                if (status(runId)?.state?.live == true) end(runId, RunState.CANCELLED, texts.stopped, StopReason.USER, RunEnd.CANCELLED)
            }
        }
    }

    /**
     * The notification's « Arrêter »: every live or queued submitted run stops (live chat turns stop through their chat).
     * A recovered chat turn still waiting in « En file » (tracked, QUEUED: no engine runs it yet) ends CANCELLED here and
     * its chat drops the queued resume turn ([onRecoveredChatCancelled]) — RV-H6a SHOULD 6.
     */
    suspend fun cancelAll() {
        val (waitingChat, others) = synchronized(lock) {
            statuses.values.filter { it.state.live || it.state == RunState.QUEUED }.partition { it.spec.runId in tracked && it.state == RunState.QUEUED }
        }
        waitingChat.forEach { s ->
            end(s.spec.runId, RunState.CANCELLED, texts.stopped, StopReason.USER, RunEnd.CANCELLED)
            runCatching { onRecoveredChatCancelled(s.spec.chatId) }
        }
        others.map { it.spec.runId }.filterNot { synchronized(lock) { it in tracked } }.forEach { cancel(it) }
    }

    /**
     * H6b emergency stop (scope 22 « andon », MASTER_SPEC 8.4): the notification's « Arrêter » and a long-press on the run
     * slot. Every run ends CANCELLED « Arrêt d'urgence » — live and queued submitted runs, runs waiting for the network,
     * recovered chat turns waiting in their chat, and live chat turns (stopped through their chat) — the queue is
     * emptied, and the processes the runs started (PRoot children, background jobs) are killed. Returns the runs stopped.
     */
    suspend fun stopAll(): Int {
        val all = synchronized(lock) {
            netJobs.values.forEach { it.cancel() }; netJobs.clear(); netPaused.clear(); netTries.clear()
            statuses.values.filter { it.state.live || it.state == RunState.QUEUED }
        }
        runCatching { onStopChatTurns() }
        for (s in all) {
            val id = s.spec.runId
            val chat = synchronized(lock) { id in tracked }
            if (!chat && s.state.live) runCatching { adapters[s.spec.engine]?.stop(id) }
            end(id, RunState.CANCELLED, texts.emergencyStop, StopReason.USER, RunEnd.CANCELLED)
            if (chat && s.state == RunState.QUEUED) runCatching { onRecoveredChatCancelled(s.spec.chatId) }
        }
        processKillers.forEach { k -> runCatching { k() } }
        return all.size
    }

    /**
     * H6b ResumePolicy: [event] is a network drop of a submitted run that can be resumed → WAITING_NETWORK « En attente du
     * réseau » with a backoff retry (5 s → 2 min, ≤ 10 tries), then « En pause · réseau » until the network is back.
     */
    private fun waitForNetwork(runId: String, event: RuntimeEvent.SessionFailed): Boolean {
        val policy = resumePolicy ?: return false
        if (!ResumePolicy.isNetworkDrop(event.kind)) return false
        val tries = synchronized(lock) {
            val s = statuses[runId] ?: return false
            if (!s.state.live || runId in tracked || engines[runId]?.chatTurn == true || adapters[s.spec.engine] == null) return false
            netTries[runId] ?: 0
        }
        if (policy.exhausted(tries)) {
            synchronized(lock) { netPaused += runId }
            update(runId) { it.copy(state = RunState.WAITING_NETWORK, detail = texts.pausedNetwork) }
            pump() // SHOULD 7: its slot goes to the next queued run
        } else {
            update(runId) { it.copy(state = RunState.WAITING_NETWORK, detail = texts.waitingNetwork) }
            scheduleNetworkRetry(runId, policy.delayMs(tries))
        }
        return true
    }

    private fun scheduleNetworkRetry(runId: String, delayMs: Long) {
        val job = scope.launch { delay(delayMs); retryNetwork(runId) }
        synchronized(lock) { netJobs.put(runId, job)?.cancel() }
    }

    /** One try: the engine session is resumed (never the acknowledged prompt again; old asks refused, never allowed). */
    internal fun retryNetwork(runId: String) {
        val policy = resumePolicy ?: return
        val (spec, tries) = synchronized(lock) {
            val s = statuses[runId] ?: return
            if (s.state != RunState.WAITING_NETWORK) return
            netJobs.remove(runId)
            val n = (netTries[runId] ?: 0) + 1
            netTries[runId] = n
            s.spec to n
        }
        if (!online()) {
            if (policy.exhausted(tries)) {
                synchronized(lock) { netPaused += runId }
                update(runId) { it.copy(detail = texts.pausedNetwork) }
                pump() // SHOULD 7: its slot goes to the next queued run
            } else scheduleNetworkRetry(runId, policy.delayMs(tries))
            return
        }
        val rec = engineRecord(runId)
        // launchStart flushes the run's waiting words once the session is back (RV-H6b M2).
        launchStart(spec, resume = true, reask = rec.parkedApprovalIds.isNotEmpty())
    }

    /** The network came back (or went): paused runs try again now, waiting ones skip their delay; the queue moves. */
    fun onNetworkChanged(isOnline: Boolean) {
        if (isOnline) {
            val ids = synchronized(lock) {
                statuses.values.filter { it.state == RunState.WAITING_NETWORK && it.spec.runId !in tracked }.map { it.spec.runId }.onEach { id ->
                    netJobs.remove(id)?.cancel()
                    if (netPaused.remove(id)) netTries[id] = 0
                }
            }
            ids.forEach(::retryNetwork)
            scope.launch { flushOffline() }
        }
        pump()
    }

    /** The chat layer drops the queued resume turn of [chatId] (production: VmRunHost). */
    @Volatile var onRecoveredChatCancelled: (chatId: String) -> Unit = {}

    // ------------------------------------------------------------------------------------------------------------
    // Chat turns (the ChatSession path on a CLI bridge)
    // ------------------------------------------------------------------------------------------------------------

    /**
     * A chat turn started: returns its run id. When the chat holds a run waiting to be resumed (process death), the
     * turn IS that run (same id, its sequence goes on), so the journal and the notification follow it.
     */
    fun track(spec: RunSpec): String {
        val runId: String
        val status: RunStatus
        synchronized(lock) {
            val pending = trackedByChat[spec.chatId]?.let { statuses[it] }?.takeIf { !it.state.terminal }
            runId = pending?.spec?.runId ?: spec.runId.ifBlank { newRunId() }
            status = (pending ?: RunStatus(spec.copy(runId = runId), RunState.STARTING))
                .copy(state = RunState.STARTING, detail = "")
            statuses[runId] = status
            // MUST 1: the chat-turn marker is persisted (engine.json), so a recovery is routed by origin, not by engine.
            engines[runId] = (engines[runId] ?: EngineRecord()).copy(chatTurn = true)
            trackedByChat[spec.chatId] = runId
            tracked += runId
            startedAt[runId] = clock()
        }
        journal.saveStatusNow(status)
        journal.saveEngine(runId, engineRecord(runId))
        publish()
        return runId
    }

    fun trackedRun(chatId: String): String? = synchronized(lock) { trackedByChat[chatId] }

    /** The chat turn ended (its CLI exited): DONE, or FAILED/CANCELLED as its last event said. */
    fun finishTracked(runId: String, completed: Boolean) {
        val s = status(runId) ?: return
        if (s.state.terminal) return
        when {
            completed -> end(runId, RunState.DONE, "", null, RunEnd.DONE)
            s.stopReason == StopReason.USER -> end(runId, RunState.CANCELLED, s.detail.ifBlank { texts.stopped }, StopReason.USER, RunEnd.CANCELLED)
            else -> end(runId, RunState.FAILED, s.detail.ifBlank { texts.interrupted }, s.stopReason ?: StopReason.UNKNOWN, RunEnd.FAILED)
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Events, parking, ends
    // ------------------------------------------------------------------------------------------------------------

    /** One engine event of [runId]: sequenced, journaled, published, and folded into the status. */
    fun record(runId: String, event: RuntimeEvent) {
        // H6b 4G resume: a submitted run that lost the network waits for it instead of ending (never a chat turn).
        if (event is RuntimeEvent.SessionFailed && waitForNetwork(runId, event)) return
        // Real progress after a network resume (an action started) gives the next outage its 10 tries back.
        if (event is RuntimeEvent.ToolStarted) synchronized(lock) { netTries -= runId }
        var statusChanged = false
        val seq: SequencedEvent = synchronized(lock) {
            val s = statuses[runId] ?: return
            if (s.state.terminal) return
            val next = SequencedEvent(s.lastSeq + 1, runId, event)
            journal.appendNow(runId, next)
            var st = s.copy(lastSeq = next.seq)
            when (event) {
                is RuntimeEvent.SessionStarted -> {
                    engines[runId] = (engines[runId] ?: EngineRecord()).let { r ->
                        r.copy(promptAcknowledged = true, engineSessionId = r.engineSessionId ?: event.sessionId.takeIf(String::isNotBlank))
                    }
                    journal.saveEngine(runId, engines[runId]!!)
                    if (st.state == RunState.STARTING) st = st.copy(state = RunState.RUNNING)
                }
                // « Étape N »: one step per action the engine starts (shown as at least 1 while running).
                is RuntimeEvent.ToolStarted -> st = st.copy(step = st.step + 1, detail = event.toolName)
                is RuntimeEvent.ToolRequested -> st = parkLocked(st, listOf(event.request.approvalId))
                is RuntimeEvent.ToolApproved, is RuntimeEvent.ToolRejected -> st = unparkLocked(st)
                is RuntimeEvent.SessionFailed -> st = st.copy(
                    detail = event.reason,
                    stopReason = event.kind ?: st.stopReason,
                )
                else -> if (st.state == RunState.STARTING) st = st.copy(state = RunState.RUNNING)
            }
            // 0.1.1 J (perf audit P0-1): a delta only moves lastSeq; the status file is rewritten (fsync + rename) only
            // when something else changed. The journal is the truth for lastSeq (FileRunJournal.loadNow repairs it).
            statusChanged = st.copy(lastSeq = s.lastSeq) != s
            statuses[runId] = st
            next
        }
        // The journal already holds it; a live reader buffers into an unlimited channel, so tryEmit never drops in practice.
        flowOf(runId).tryEmit(seq)
        when (val e = event) {
            is RuntimeEvent.SessionCompleted -> end(runId, RunState.DONE, "", null, RunEnd.DONE)
            is RuntimeEvent.SessionFailed -> {
                val user = e.kind == StopReason.USER
                end(runId, if (user) RunState.CANCELLED else RunState.FAILED, e.reason, e.kind ?: StopReason.UNKNOWN,
                    if (user) RunEnd.CANCELLED else RunEnd.FAILED)
            }
            else -> {
                if (statusChanged) persist(runId)
                publish()
                // RV-H6b M2: a steer the engine did not take goes again at its next event (turn boundary).
                if (status(runId)?.state == RunState.RUNNING) scheduleFlush(runId)
            }
        }
    }

    /**
     * The approval broker (CLI hook file or native ask) has [approvalIds] waiting for [runId]'s person: PARKED, the run
     * keeps its slot, and the [parkTimeoutMs] clock starts. An empty list = the asks were answered: RUNNING again.
     */
    fun setParked(runId: String, approvalIds: List<String>) {
        synchronized(lock) {
            val s = statuses[runId] ?: return
            if (s.state.terminal) return
            statuses[runId] = if (approvalIds.isEmpty()) unparkLocked(s) else parkLocked(s, approvalIds)
        }
        persist(runId)
        publish()
    }

    private fun parkLocked(s: RunStatus, ids: List<String>): RunStatus {
        val runId = s.spec.runId
        val rec = engines[runId] ?: EngineRecord()
        val merged = (rec.parkedApprovalIds + ids).distinct()
        engines[runId] = rec.copy(parkedApprovalIds = merged)
        journal.saveEngine(runId, engines[runId]!!)
        if (s.state != RunState.PARKED || parkJobs[runId]?.isActive != true) {
            parkJobs.remove(runId)?.cancel()
            parkJobs[runId] = scope.launch {
                delay(parkTimeoutMs)
                // 600 s with no answer = refused (never allowed).
                val waiting = synchronized(lock) { if (statuses[runId]?.state == RunState.PARKED) engines[runId]?.parkedApprovalIds.orEmpty() else emptyList() }
                waiting.forEach { id -> runCatching { refuseApproval(id) } }
                if (waiting.isNotEmpty()) {
                    synchronized(lock) { statuses[runId]?.let { statuses[runId] = unparkLocked(it).copy(detail = texts.parkRefused) } }
                    persist(runId); publish()
                }
            }
        }
        return s.copy(state = RunState.PARKED)
    }

    private fun unparkLocked(s: RunStatus): RunStatus {
        val runId = s.spec.runId
        parkJobs.remove(runId)?.cancel()
        engines[runId]?.let { if (it.parkedApprovalIds.isNotEmpty()) { engines[runId] = it.copy(parkedApprovalIds = emptyList()); journal.saveEngine(runId, engines[runId]!!) } }
        return if (s.state == RunState.PARKED) s.copy(state = RunState.RUNNING) else s
    }

    private fun fail(runId: String, detail: String, reason: StopReason, code: String? = null) =
        end(runId, RunState.FAILED, detail, reason, RunEnd.FAILED, code)

    private fun end(runId: String, state: RunState, detail: String, reason: StopReason?, runEnd: RunEnd, code: String? = null) {
        var waitingAsks: List<String> = emptyList()
        var endedEngine: EngineId? = null
        synchronized(lock) {
            val s = statuses[runId] ?: return
            if (s.state.terminal) return
            endedEngine = s.spec.engine
            parkJobs.remove(runId)?.cancel()
            // IDEAS-1 (3): a run that ends (cancelled, failed, done) can no longer use an answer: every approval it was
            // still waiting on is REFUSED below — cancel = deny, never allow (OpenClaw 2.0 approval hygiene, MIT, idea only).
            waitingAsks = engines[runId]?.parkedApprovalIds.orEmpty()
            statuses[runId] = s.copy(state = state, detail = detail.ifBlank { s.detail }, stopReason = reason, end = runEnd, endCode = code)
            startedAt.remove(runId)
            awaitingClaim -= runId
            if (runId in tracked) { tracked -= runId; trackedByChat.entries.removeAll { it.value == runId } }
            recovering -= runId
            netTries -= runId; netPaused -= runId; netJobs.remove(runId)?.cancel()
        }
        waitingAsks.forEach { id -> runCatching { refuseApproval(id) } }
        // RV-H6b M2: words still waiting for this run are kept (undelivered) and named on its end card, never deleted.
        val left = runCatching { offlineQueue?.retire(runId, cancelled = state == RunState.CANCELLED) }.getOrNull().orEmpty()
        if (left.isNotEmpty()) synchronized(lock) {
            statuses[runId]?.let { s ->
                statuses[runId] = s.copy(detail = listOf(s.detail, texts.undeliveredDetail(left.size)).filter(String::isNotBlank).joinToString(" · "))
            }
        }
        persist(runId)
        journal.close(runId)
        // F5 R3 S-R2-1: the engine lets go of a bridge this run held even when it never said the run ended.
        endedEngine?.let { e -> runCatching { adapters[e]?.onRunEnded(runId) } }
        publish()
        pump()
        journal.prune(KEEP_ENDED_RUNS) { it.state.live || it.state == RunState.QUEUED }
    }

    private fun setEngine(runId: String, rec: EngineRecord) {
        synchronized(lock) { engines[runId] = rec }
        journal.saveEngine(runId, rec)
    }

    private fun update(runId: String, f: (RunStatus) -> RunStatus) {
        synchronized(lock) { statuses[runId]?.let { statuses[runId] = f(it) } }
        persist(runId); publish()
    }

    private fun persist(runId: String) { status(runId)?.let(journal::saveStatusNow) }

    private fun flowOf(runId: String) = flows.getOrPut(runId) { MutableSharedFlow(replay = 0, extraBufferCapacity = 256) }

    private fun publish() {
        val (list, paused) = synchronized(lock) { statuses.values.toList() to netPaused.toSet() }
        val claiming = synchronized(lock) { awaitingClaim.toSet() }
        _runs.value = list
        // RV-H6b SHOULD 7: a run paused on the network alone does not keep the foreground service up (it is journaled
        // WAITING_NETWORK and resumes on reconnect, or at the next process start).
        // Outlaw 0.1.1 final, item 19 (AUDIT_PERF P0-2): a QUEUED run (waiting for the charger, Wi-Fi, a cooler phone or
        // the run before it) keeps neither the foreground service nor the 1 Hz tick — PowerGovernor's callbacks pump it.
        val live = list.any { (it.state.live && it.spec.runId !in paused) || (it.spec.runId in claiming && !it.state.terminal) }
        runCatching { onLiveChanged(live) }
        if (live) ensureTicker()
    }

    /** While anything is live: the journal's 2 s sync rule for quiet runs. */
    private fun ensureTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                delay(1_000)
                journal.flushDue()
                if (!hasRunningWork) break
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // Process start
    // ------------------------------------------------------------------------------------------------------------

    /**
     * Process start: rebuilds [runs] from the journal and decides what each unfinished run does. Submitted runs with a
     * registered adapter are resumed here ([applyRecovery]); chat turns are handed to the caller (the chat layer resumes
     * them in their own chat with [track]).
     */
    /** IDEAS-3 (RV-IDEAS2 MUST-1): completed once [loadOnStart] rebuilt [statuses] from the journal (or failed). */
    private val journalLoaded = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** IDEAS-3 (RV-IDEAS2 MUST-1): suspends until the journal was loaded; until then [status] is null for every old run. */
    suspend fun awaitJournalLoaded() = journalLoaded.await()

    fun loadOnStart(): List<Recovery> = try { loadJournal() } finally { journalLoaded.complete(Unit) }

    private fun loadJournal(): List<Recovery> {
        val loaded = journal.loadNow()
        val plan = mutableListOf<Recovery>()
        synchronized(lock) {
            for (s in loaded) {
                if (statuses.containsKey(s.spec.runId)) continue
                val rec = journal.loadEngine(s.spec.runId)
                engines[s.spec.runId] = rec
                val action = when (s.state) {
                    RunState.RUNNING, RunState.STARTING, RunState.WAITING_NETWORK -> RecoveryAction.RESUME
                    RunState.PARKED -> RecoveryAction.REASK
                    RunState.QUEUED -> RecoveryAction.KEEP_QUEUED
                    else -> null
                }
                statuses[s.spec.runId] = if (action == RecoveryAction.RESUME || action == RecoveryAction.REASK) {
                    recovering += s.spec.runId
                    s.copy(state = RunState.QUEUED, detail = texts.resumingAfterRestart)
                } else s
                if (action != null) plan += Recovery(s, action, rec)
            }
        }
        publish()
        return plan
    }

    /**
     * Resumes recovered runs. Routed by ORIGIN (MUST 1, RV-H6a): a chat turn (the persisted [EngineRecord.chatTurn]
     * marker — every engine, native « Outlaw » chat turns included) is offered to the chat layer through [chatTurn]; one
     * it does not take (project gone, nothing to resend) ends at once FAILED « Interrompue par un redémarrage ». A
     * submitted run resumes through its adapter; with no adapter yet it waits for [registerAndRecover], at most
     * [recoveryClaimMs] ([armRecoveryDeadline]).
     */
    fun applyRecovery(plan: List<Recovery>, chatTurn: (Recovery) -> Boolean = { false }) {
        for (r in plan) {
            val id = r.status.spec.runId
            // Already ended (abandoned by the deadline, stopped) or already started: nothing to do.
            if (status(id)?.state != RunState.QUEUED) continue
            when (r.action) {
                RecoveryAction.KEEP_QUEUED -> Unit
                RecoveryAction.RESUME, RecoveryAction.REASK -> {
                    // The old asks die with the old process: refused, never allowed; the engine asks again.
                    if (r.action == RecoveryAction.REASK) r.engine.parkedApprovalIds.forEach { runCatching { refuseApproval(it) } }
                    if (r.engine.chatTurn) {
                        val taken = runCatching { chatTurn(r) }.getOrDefault(false)
                        if (taken) synchronized(lock) { trackedByChat[r.status.spec.chatId] = id; tracked += id; recovering -= id }
                        else abandon(id)
                        continue
                    }
                    if (adapters[r.status.spec.engine] == null) {
                        synchronized(lock) { if (pendingSubmitted.none { it.status.spec.runId == id }) pendingSubmitted += r }
                        continue
                    }
                    // Claimed under the lock: a second applyRecovery (or anything else) cannot start it twice.
                    val claimed = synchronized(lock) {
                        val s = statuses[id]
                        if (s == null || s.state != RunState.QUEUED) false else {
                            statuses[id] = s.copy(state = RunState.STARTING)
                            startedAt[id] = clock()
                            recovering -= id
                            true
                        }
                    }
                    if (!claimed) continue
                    persist(id)
                    launchStart(r.status.spec, resume = true, reask = r.action == RecoveryAction.REASK)
                }
            }
        }
        publish()
        pump()
    }

    /**
     * Process start (the Application): rebuild from the journal. Chat turns (by their persisted marker, whatever the
     * engine) are queued for the chat layer, and a view model is brought up in the background so they resume even when
     * no activity opens (a START_STICKY restart); submitted runs resume through their adapter, or wait for it to
     * register. Whatever nobody claims within [recoveryClaimMs] ends FAILED and persisted (MUST 1, RV-H6a).
     */
    fun recoverOnProcessStart(app: Application) {
        if (recover()) runCatching { onChatRecoveries(app) }
    }

    /** [recoverOnProcessStart] without the Application: true when chat turns wait for the chat layer. */
    internal fun recover(): Boolean {
        val plan = runCatching { loadOnStart() }.getOrDefault(emptyList())
        val (chat, submitted) = plan.partition { it.engine.chatTurn && it.action != RecoveryAction.KEEP_QUEUED }
        synchronized(lock) { plan.filter { it.action != RecoveryAction.KEEP_QUEUED }.forEach { awaitingClaim += it.status.spec.runId } }
        publish()
        if (submitted.isNotEmpty()) applyRecovery(submitted)
        chat.forEach { chatRecoveries.add(it) }
        armRecoveryDeadline(plan.map { it.status.spec.runId })
        return chat.isNotEmpty()
    }

    /** Submitted runs waiting for their engine's adapter to register (the wiring builds it with the person's key). */
    private val pendingSubmitted = mutableListOf<Recovery>()

    /** Registers [adapter] and resumes the recovered runs that waited for it. */
    fun registerAndRecover(adapter: EngineAdapter) {
        register(adapter)
        val mine = synchronized(lock) { pendingSubmitted.filter { it.status.spec.engine == adapter.id }.also { pendingSubmitted.removeAll(it) } }
        if (mine.isNotEmpty()) applyRecovery(mine) else pump()
    }

    /**
     * The chat layer could not take these recoveries (the projects did not load in time, no view model came up): they end
     * at once, FAILED « Interrompue par un redémarrage », persisted.
     */
    fun abandonRecoveries(plan: List<Recovery>) = plan.forEach { abandon(it.status.spec.runId) }

    /**
     * After [recoveryClaimMs]: every recovered run still QUEUED that nobody claimed ends — a chat turn its chat did not
     * take (whether or not its engine has an adapter: [pump] never starts it, RV-H6a2 MUST 1), a RESUME/REASK run not
     * resumed, a queued submitted run with no adapter.
     */
    private fun armRecoveryDeadline(ids: List<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            delay(recoveryClaimMs)
            ids.filter { id ->
                synchronized(lock) {
                    val s = statuses[id]
                    s != null && s.state == RunState.QUEUED && id !in tracked &&
                        (adapters[s.spec.engine] == null || id in recovering || engines[id]?.chatTurn == true)
                }
            }.forEach(::abandon)
            synchronized(lock) { awaitingClaim.removeAll(ids.toSet()) }
            publish()
        }
    }

    /** One recovered run nobody resumes: refused asks (deny only), FAILED with a clear detail, persisted — never again. */
    private fun abandon(runId: String) {
        val s = status(runId) ?: return
        if (s.state != RunState.QUEUED) return
        synchronized(lock) { pendingSubmitted.removeAll { it.status.spec.runId == runId } }
        chatRecoveries.removeAll { it.status.spec.runId == runId }
        engineRecord(runId).parkedApprovalIds.forEach { runCatching { refuseApproval(it) } }
        end(runId, RunState.FAILED, texts.interruptedByRestart, StopReason.CRASH, RunEnd.FAILED, RunEndCode.RESTART_INTERRUPTED)
    }

    /** Brings the chat layer up for [takeChatRecoveries] (production: the app-scoped view model, in the background). */
    @Volatile var onChatRecoveries: (Application) -> Unit = {}

    /** Tests / process teardown. */
    fun close() { scope.cancel() }

    companion object {
        /** §12: at most 2 live runs at once (a CLI engine counts as one). */
        const val MAX_LIVE_RUNS = 2
        /** §11 / ApprovalProtocol.WAIT_SECONDS: 30 min without an answer = refused (OUTLAW 0.2.2 B2, Top 20 n°8). */
        const val PARK_TIMEOUT_MS = com.jarves.mh.hooks.ApprovalProtocol.WAIT_SECONDS * 1000L
        const val KEEP_ENDED_RUNS = 50
        /** MUST 1: a recovered run nobody claims ends after this (the view model's own wait is 30 s). */
        const val RECOVERY_CLAIM_MS = 60_000L
        /** After a network resume, words that waited are delivered once the engine is back at work. */
        const val OFFLINE_FLUSH_DELAY_MS = 1_500L

        @Volatile private var instance: RunHostImpl? = null

        /** The process's host (created by the Application; lazily for tests and components started first). */
        fun get(app: Application): RunHostImpl = instance ?: synchronized(this) {
            instance ?: RunHostImpl(FileRunJournal.forApp(app.filesDir)).also { instance = it }
        }

        fun peek(): RunHostImpl? = instance

        /** The Application's start: a fresh host on this process's files dir (replaces one a test left behind). */
        fun install(app: Application): RunHostImpl = synchronized(this) {
            instance?.close()
            RunHostImpl(FileRunJournal.forApp(app.filesDir)).also { instance = it }
        }

        /** Recoveries the chat layer still has to resume in their own chats (it takes them at bootstrap). */
        private val chatRecoveries = java.util.concurrent.ConcurrentLinkedQueue<Recovery>()

        fun takeChatRecoveries(): List<Recovery> = generateSequence { chatRecoveries.poll() }.toList()

        internal fun resetForTest() { synchronized(this) { instance?.close(); instance = null; chatRecoveries.clear() } }
    }
}

val RunState.live: Boolean get() = this == RunState.STARTING || this == RunState.RUNNING || this == RunState.PARKED || this == RunState.WAITING_NETWORK
val RunState.terminal: Boolean get() = this == RunState.DONE || this == RunState.FAILED || this == RunState.CANCELLED
private val RuntimeEvent.isTerminal: Boolean get() = this is RuntimeEvent.SessionCompleted || this is RuntimeEvent.SessionFailed
