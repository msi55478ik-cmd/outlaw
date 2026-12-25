package com.jarves.mh.outlaw.run

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * IDEAS-1b (4) wiring of the schedule guard-rails (IDEAS1-b): the Application passes [projectExists] (a schedule whose
 * project was deleted turns itself off instead of running) and follows the run host's statuses so each scheduled run's
 * history line moves from « lancé » to « résultat livré » / « échec ».
 */
object ScheduleWiring {
    const val PREFIX = "sched-"

    /**
     * True when [projectId] is among the projects the app knows. An unreadable or EMPTY list proves nothing (first start,
     * storage error), so it answers true: a schedule is only turned off on positive evidence that its project is gone.
     */
    fun projectExists(projectId: String, knownIds: () -> Collection<String>): Boolean =
        runCatching { knownIds().let { it.isEmpty() || projectId in it } }.getOrDefault(true)

    /**
     * v21 (hf2 critic S4): an agent routine's prompt when it fires — the agent's brief around [instruction], with the
     * agent's memory as it is now (not frozen at creation). Null when the agent was deleted or its store is unreadable:
     * the run then gets the instruction alone.
     */
    fun agentPrompt(agentsDir: java.io.File, agentId: String, instruction: String): String? = runCatching {
        val store = com.jarves.mh.outlaw.agents.PersonalAgentStore(agentsDir)
        val agent = store.all().firstOrNull { it.id == agentId } ?: return@runCatching null
        // STOP critic R2 S3: the same masking as the chat path (memory notes could carry a key); this prompt is written
        // to the run journal on every fire.
        com.jarves.mh.outlaw.connect.KeyDetector.redact(com.jarves.mh.outlaw.agents.AgentBrief.compose(agent, store.memory(agent.id), instruction, brain = com.jarves.mh.outlaw.brain.AgentBrain.blockFor(agent, instruction)))
    }.getOrNull()

    /**
     * F5 S7: the engine and model of [agentId]'s own choice (PersonalAgent.engine/model), read when its routine fires;
     * null when the agent is on « Par défaut » or gone; [RoutineEngine.UNKNOWN] when it names an engine the run host does not know.
     */
    fun agentEngine(agentsDir: java.io.File, agentId: String): RoutineEngine? = runCatching {
        val agent = com.jarves.mh.outlaw.agents.PersonalAgentStore(agentsDir).all().firstOrNull { it.id == agentId } ?: return@runCatching null
        engineOfChoice(agent.engineChoice)
    }.getOrNull()

    /**
     * F5 S7: an agent's engine choice as the run host's engine id (« Par défaut » = null). F5 R3 S-R2-3: an engine the run
     * host does not know is [RoutineEngine.UNKNOWN] — its routine fails « Moteur indisponible », never runs elsewhere.
     */
    fun engineOfChoice(choice: com.jarves.mh.outlaw.agents.AgentEngineChoice): RoutineEngine? {
        val id = choice.engine ?: return null
        val engine = EngineId.entries.firstOrNull { it.stableId == id } ?: return RoutineEngine.UNKNOWN
        return RoutineEngine(engine, choice.model?.trim()?.takeIf { it.isNotEmpty() })
    }

    /** Code critic B1 R3 SHOULD: the routine's agent was archived (« Supprimer l’agent »); unreadable store = not archived. */
    fun agentArchived(agentsDir: java.io.File, agentId: String): Boolean = runCatching {
        com.jarves.mh.outlaw.agents.PersonalAgentStore(agentsDir).archived().any { it.id == agentId }
    }.getOrDefault(false)

    /** The status changes of scheduled runs in [items] (id, state, detail) not yet seen in [seen]; [seen] is updated. */
    fun changes(seen: MutableMap<String, RunState>, items: List<Triple<String, RunState, String>>): List<Triple<String, RunState, String>> =
        items.filter { (id, state, _) -> id.startsWith(PREFIX) && seen[id] != state }.onEach { (id, state, _) -> seen[id] = state }

    /** IDEAS-2: [onStatus]'s last argument = the host ended the run with a crash ([StopReason.CRASH]: process restart, dead engine). */
    suspend fun follow(
        runs: Flow<List<RunStatus>>,
        /** IDEAS-3 (RV-IDEAS2 S2): which crash ends count as interrupted (production: [isRestartEnd]). */
        restartEnd: (RunStatus) -> Boolean = { true },
        onStatus: suspend (runId: String, state: RunState, detail: String, interrupted: Boolean) -> Unit,
    ) {
        val seen = HashMap<String, RunState>()
        runs.collect { list ->
            val crashed = list.filter { it.stopReason == com.jarves.mh.model.StopReason.CRASH && restartEnd(it) }.map { it.spec.runId }.toSet()
            changes(seen, list.map { Triple(it.spec.runId, it.state, it.detail) }).forEach { (id, state, detail) -> onStatus(id, state, detail, id in crashed) }
        }
    }

    /**
     * IDEAS-3 (RV-IDEAS2 S2): a crash end caused by the process dying (the host could not resume the run after a restart,
     * or nobody claimed it) — not an engine error mid-run (a bad key, a provider error), after which tools may already
     * have run: that one stays « échec » and is never re-run on its own.
     * IH27 (RV-IH26 N-1): keyed on the stable [RunStatus.endCode] the host stores with the run, never on UI text. A run
     * saved before 1.2.3 has no code: its detail is then matched with the current texts, apostrophes folded (’ = '), so a
     * status saved by 1.2.1 (« d'Outlaw ») or by 1.2.2 (« d’Outlaw ») is still recognised.
     */
    fun isRestartEnd(status: RunStatus, texts: RunTexts): Boolean {
        status.endCode?.let { return it in RunEndCode.RESTART }
        val detail = foldApostrophes(status.detail)
        if (detail.isEmpty()) return false
        return detail == foldApostrophes(texts.resumeImpossible) || detail == foldApostrophes(texts.interruptedByRestart)
    }

    private fun foldApostrophes(s: String): String = s.replace('’', '\'').trim()

    /**
     * IDEAS-3 (RV-IDEAS2 MUST-1): the start-up order of scheduled-run recovery, the same wherever it is called from. The
     * sweep first waits for the run host's journal ([journalLoaded]): until then the host has no status for any run of the
     * previous process, and a run it is about to resume would be taken for lost and run twice. Then the host's statuses are
     * followed (a restart crash end re-runs once), then the slots missed while the phone was off fire, after the sweep and
     * never racing it. [onSubmitted] brings the engine up when anything was submitted (S4), so a re-run does not sit queued.
     * IDEAS-4 (RV-IDEAS3 SHOULD-1): the alarm receiver's own fireDue is not ordered with the sweep; the stale rule is decided
     * under the schedules' lock instead ([Schedules.recoverInterrupted]).
     * Requires host.recover() (RunHostImpl.loadOnStart) to run in this process: until it completes [journalLoaded], the
     * sweep, follow and the start-up fireDue wait (RV-IDEAS3 NIT-1; no timeout on purpose — it would re-open MUST-1).
     */
    fun startRecovery(
        scope: CoroutineScope,
        journalLoaded: suspend () -> Unit,
        schedules: Schedules,
        hostState: (runId: String) -> RunState?,
        runs: Flow<List<RunStatus>>,
        restartEnd: (RunStatus) -> Boolean,
        onSubmitted: () -> Unit,
    ): Job = scope.launch {
        schedules.onRelaunched = onSubmitted
        journalLoaded()
        runCatching { schedules.recoverInterrupted(hostState) }
        launch { follow(runs, restartEnd) { id, state, detail, interrupted -> schedules.onHostStatus(id, state, detail, interrupted) } }
        // A schedule missed while the phone was off fires once now.
        val fired = runCatching { schedules.fireDue() }.getOrDefault(emptyList())
        if (fired.isNotEmpty()) runCatching { onSubmitted() }
    }
}
