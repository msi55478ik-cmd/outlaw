package com.jarves.mh.ui

import com.jarves.mh.R
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.hooks.ModeMigration
import com.jarves.mh.mission.RunSlots
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.outlaw.run.EngineId
import com.jarves.mh.outlaw.run.Recovery
import com.jarves.mh.outlaw.run.RunHostImpl
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.adapters.CliEngineAdapter
import com.jarves.mh.session.ChatSession
import com.jarves.mh.session.RunTracker
import com.jarves.mh.runtime.AgySlash
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.ui.agy.AgyReportCache
import com.jarves.mh.ui.agy.VmAgyCommandSource
import com.jarves.mh.v2arch.coordinator.EngineCoordinator
import com.jarves.mh.v2arch.coordinator.TelemetryHub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * H6a run ownership of the view model (NATIVE_HARNESS §11): the chat turns live in [chatScope], a child of the
 * app-scoped [RunHostImpl]'s SupervisorJob on the main thread — NOT in viewModelScope — so clearing the view model does
 * not cancel a live turn; and every turn is a RunHost run ([RunTracker]): journaled, in the foreground notification,
 * PARKED while an approval waits (600 s → refused, never allowed), resumed in its own chat after process death.
 */
internal class VmRunHost(vm: MainViewModel) : VmPart(vm), RunTracker {
    val host: RunHostImpl = RunHostImpl.get(vm.getApplication())

    /** The scope the ChatSessionManager and its sessions run in (H6a: injected from the RunHost). */
    val chatScope: CoroutineScope = CoroutineScope(SupervisorJob(host.scope.coroutineContext[Job]) + Dispatchers.Main.immediate)

    /** RV-H6a2 SHOULD 2: the queued follow-up each recovered chat turn resumes with, so « Arrêter » drops exactly it. */
    private val recoveredFollowUps = RecoveredFollowUps()

    /** The chat pill's carry-over of agy's own context report from one agy run of a chat to the next. */
    private val agySeeds = com.jarves.mh.v2arch.telemetry.AgyContextSeeds()

    init {
        // Deny only: the 600 s rule of a parked run refuses through the live broker; nothing here can allow.
        host.refuseApproval = { id -> ApprovalBroker.live?.answer(id, allow = false, reason = host.texts.parkRefused) }
        // H6b emergency stop: every chat turn stops through its own chat (CLI and native alike).
        host.onStopChatTurns = { vm.sessions.all().forEach { runCatching { it.stop() } } }
        // SHOULD 6: « Arrêter » on a recovered turn still waiting in « En file »: its queued resume turn goes too.
        // RV-H6a2 SHOULD 2: by the follow-up's id — the RESUME_PROMPT one or the ORIGINAL prompt (unacknowledged).
        host.onRecoveredChatCancelled = { chatId ->
            recoveredFollowUps.dropFor(chatId, vm.sessions.queued.value.map { it.id }).forEach { vm.sessions.remove(it) }
        }
    }

    /** 2.0 item 1: a bridge's events as its engine's unified coordinator lets them through. */
    private class CoordinatedBridge(val engine: AgentKind, val events: Flow<RuntimeEvent>)

    private fun coordinated(bridge: RuntimeBridge): CoordinatedBridge {
        val engine = when {
            bridge === vm.claudeRuntime -> AgentKind.CLAUDE_CODE
            bridge === vm.dshRuntime -> AgentKind.DEEPSEEK_HARNESS
            bridge === vm.antigravityRuntime -> AgentKind.ANTIGRAVITY
            bridge === vm.cursorRuntime -> AgentKind.CURSOR
            bridge === vm.copilotRuntime -> AgentKind.COPILOT
            bridge === vm.hermesRuntime -> AgentKind.HERMES_AGENT
            bridge === vm.openClawRuntime -> AgentKind.OPENCLAW
            bridge === vm.geminiRuntime -> AgentKind.GEMINI_CLI
            bridge === vm.codexRuntime -> AgentKind.CODEX
            else -> AgentKind.OUTLAW
        }
        val coordinator = EngineCoordinator(
            engine,
            modelOf = { if (engine == AgentKind.ANTIGRAVITY) vm.state.value.antigravityModel else "" },
            // agy starts a new session id per turn: the pill's % carries the previous run's own report of this chat, only
            // when the bridge said this run resumes the same agy conversation (Retry / Edit / « Résumer et continuer »
            // clear the saved id, so the bridge hands agy none: no seed).
            contextSeedOf = { sessionId ->
                if (engine != AgentKind.ANTIGRAVITY) null else vm.sessions.turnOwner?.let { owner ->
                    TelemetryHub.agyContextSeed(agySeeds, "${owner.project.id}/${owner.chatId}", sessionId)
                }
            },
        )
        return CoordinatedBridge(engine, bridge.events.transform { event -> coordinator.accept(event).forEach { emit(it) } })
    }

    /**
     * Critic R2 S1: agy's /usage is refreshed once AFTER each agy turn (successful or failed: both can change the usage),
     * never beside a live turn, at most every 60 s (the cache's minute). A tap that is already waiting shares the same agy
     * process through the cache's single-flight lock; a turn starting meanwhile stops it, and it runs again afterwards.
     * Critic R4 S1: the chat's own after-turn agy calls (title on a chat's first turn, auto-review) start at the same
     * moment. The refresh gives them [afterTurnSettleMs] to begin, then waits on the bridge's busy gate until they have
     * ended; one that begins later still stops the report, which runs again once the gate is free (never two agy).
     */
    private fun refreshAgyUsageAfterTurn() {
        chatScope.launch {
            delay(afterTurnSettleMs)
            val source = VmAgyCommandSource(vm)
            // F2 (pill critic R5 S1): not beside the idle warm agy the turn just parked (two agy in memory); the gauge
            // keeps its last rows and their age until a tap (which ends the warm agy first) or a turn without one.
            AgyReportCache.shared.whenIdle("usage", source.account(), source::turnRunning, afterTurnPollMs) {
                try {
                    AgySlash.reportRows(vm.antigravityRuntime.slashReport("usage", endsWarm = false))
                        .also { usageRefreshOwed.set(false) } // R2 NIT-2: it ran, nothing is owed any more
                } catch (e: com.jarves.mh.runtime.AgyReportSkipped) {
                    // F2 (critic S8): skipped beside the parked warm agy; it runs once that agy has ended idle.
                    usageRefreshOwed.set(true)
                    throw e
                }
            }
            afterTurnRefreshesDone.incrementAndGet()
        }
    }

    /** F2 (critic S8): an after-turn /usage refresh was skipped beside the parked warm agy and has not run since. */
    private val usageRefreshOwed = java.util.concurrent.atomic.AtomicBoolean(false)

    /** F5 S7: the CLI bridges, by engine (the same instances the chats use). */
    private fun cliBridges(): Map<EngineId, Pair<AgentKind, RuntimeBridge>> =
        ROUTINE_CLI_KINDS.associate { kind -> engineOf(kind) to (kind to bridgeOf(kind)) }

    private fun bridgeOf(kind: AgentKind): RuntimeBridge = when (kind) {
        AgentKind.CLAUDE_CODE -> vm.claudeRuntime
        AgentKind.DEEPSEEK_HARNESS -> vm.dshRuntime
        AgentKind.ANTIGRAVITY -> vm.antigravityRuntime
        AgentKind.CURSOR -> vm.cursorRuntime
        AgentKind.COPILOT -> vm.copilotRuntime
        AgentKind.HERMES_AGENT -> vm.hermesRuntime
        AgentKind.OPENCLAW -> vm.openClawRuntime
        AgentKind.GEMINI_CLI -> vm.geminiRuntime
        AgentKind.CODEX -> vm.codexRuntime
        else -> error("no CLI bridge for $kind")
    }

    /** F5 S7: an Antigravity routine's model applies to its run only (agy reads one global model setting). */
    private val agyModelSwap = com.jarves.mh.outlaw.run.RoutineModelSwap(
        { _state.value.antigravityModel }, { vm.setAntigravityModel(it) }, AgyModelSwapStore(getApplication()),
    )

    private fun registerCliEngines() {
        cliBridges().forEach { (engine, kb) ->
            val (kind, bridge) = kb
            val adapter = CliEngineAdapter(engine, bridge, host.scope, cliLauncher(kind))
            adapter.specFor = { id -> host.status(id)?.spec }
            // F5 S7: a chat send queued behind this routine starts once the bridge is free (after its event tail).
            adapter.onReleased = {
                // CRITIC_F5_R3 NIT-R3-1: not under the next routine that already took the bridge (it ends the swap itself).
                if (kind == AgentKind.ANTIGRAVITY) host.scope.launch(Dispatchers.Main) { if (!adapter.holdsRun()) agyModelSwap.end() }
                host.scope.launch(Dispatchers.Main) { delay(CliEngineAdapter.OWN_TAIL_MS + 100); vm.sessions.drain(anyChat = true) }
            }
            host.register(adapter)
        }
        // F5 S7 (reverse guard): while a routine holds the open engine's bridge, a chat send queues instead of opening a
        // second session on it.
        vm.sessions.engineHeldByRoutine = { (host.adapter(engineOf(_state.value.agentKind)) as? CliEngineAdapter)?.ownsBridge() == true }
        host.pump()
    }

    /**
     * F5 S7: how a routine's turn starts on a CLI bridge — the routine's project, no chat history (a routine run is its own
     * task), the engine's own saved provider profile, and the agent's model where the engine takes one ([routineModelRoute]).
     */
    private fun cliLauncher(kind: AgentKind) = com.jarves.mh.outlaw.run.adapters.CliLauncher { bridge, spec, prompt, _, _ ->
        val project = _state.value.projects.firstOrNull { it.id == spec.projectId } ?: error(host.texts.engineUnavailable)
        val provider = withContext(Dispatchers.IO) { vm.preferences.loadProvider(vm.vault, kind) }
        val model = spec.model?.takeIf { it.isNotBlank() }
        when (routineModelRoute(kind)) {
            // F5 S7: for this run only; restored when the routine lets the bridge go (RoutineModelSwap.end).
            RoutineModelRoute.GLOBAL_SWAP -> if (model != null) withContext(Dispatchers.Main) { agyModelSwap.begin(model) }
            // B4H2: this run's launch line only (null = the engine's own saved model, never a stale one).
            RoutineModelRoute.LAUNCH_FLAG -> (bridge as? com.jarves.mh.runtime.AcpRuntimeBridge)?.modelForNextTurn(project.id, model)
            RoutineModelRoute.ENGINE_OWN -> Unit
        }
        com.jarves.mh.runtime.WarmCliSessions.turnStarting(bridge)
        bridge.startSession(project.id, project.slug, project.kind, prompt, emptyList(), provider)
    }

    /** F5 R3 N-M4: a host-submitted run (a routine) holds [engine]'s bridge, or did within its tail. */
    private fun routineOwns(engine: AgentKind): Boolean {
        return (host.adapter(engineOf(engine)) as? CliEngineAdapter)?.ownsBridge() == true
    }

    /** Starts the collectors that must outlive the view model (called once the session manager exists). */
    fun start() {
        val sessions = vm.sessions
        // F2 (critic S8): warm reuse parks agy after every turn, so the after-turn refresh was skipped every time and the
        // gauge only moved on a tap. The refresh it owes runs once that warm agy has ended idle (one agy in memory).
        vm.antigravityRuntime.warmPool.onIdleExpired = {
            if (usageRefreshOwed.getAndSet(false)) refreshAgyUsageAfterTurn()
        }

        // F5 R3 S-R2-2: a routine's Antigravity model left behind by a process death goes back to the person's own.
        viewModelScope.launch(Dispatchers.Main) { agyModelSwap.restoreAfterRestart() }
        // Every bridge's events reach the chat that started the turn, in the RunHost's scope (all six engines: the native
        // « Outlaw » bridge is the sixth — without it a native chat turn's events reached no chat).
        // 2.0 item 1: each bridge is seen through its engine's unified coordinator (clean text, no raw JSON, typed events
        // published for the telemetry gauge / activity rows) before the chat sees its events.
        listOf(vm.claudeRuntime, vm.dshRuntime, vm.antigravityRuntime, vm.cursorRuntime, vm.copilotRuntime, vm.outlaw.bridge, vm.hermesRuntime, vm.openClawRuntime, vm.geminiRuntime, vm.codexRuntime).map(::coordinated).forEach { bridge ->
            chatScope.launch {
                bridge.events.collect { event ->
                    // F5 S7 / R3 N-M4: a routine running on this engine owns its events; they never reach any chat (with the
                    // reverse guard no chat turn legitimately runs on a bridge a routine holds).
                    if (routineOwns(bridge.engine)) return@collect
                    sessions.dispatch(event)
                    if (bridge.engine == AgentKind.ANTIGRAVITY && (event is RuntimeEvent.SessionCompleted || event is RuntimeEvent.SessionFailed)) {
                        refreshAgyUsageAfterTurn()
                    }
                }
            }
        }
        // Lane N's slot is parked by Poste's ticker from the broker; the run follows it (PARKED, keeps the slot).
        chatScope.launch(Dispatchers.Main) {
            sessions.slots.slot.collect { slot ->
                val held = slot as? RunSlots.Slot.Held ?: return@collect
                val runId = sessions.runIdOf(held.missionId) ?: return@collect
                when (val phase = held.phase) {
                    is RunSlots.Phase.Parked -> host.setParked(runId, listOf(phase.askId))
                    RunSlots.Phase.Running -> host.setParked(runId, emptyList())
                }
            }
        }
        // Not immediate: start() runs inside MainViewModel's constructor, and a recovery touches parts of the view
        // model declared after it (backgroundRuns via sessionsChanged) — it starts once the view model is built.
        // W1b: the native engine's adapter registers here (submitted native runs resume from their journal transcript);
        // native chat turns still resume only through their chat, below.
        chatScope.launch(Dispatchers.Main) {
            runCatching { vm.outlaw.registerWithRunHost(host) }
            // F5 S7 (root decision 2026-10-27): a routine's run uses its agent's own engine. Each CLI engine's adapter
            // registers here with a launcher built from the live bridge; the host keeps such a run queued while that
            // engine runs a chat (one session per bridge), so it never falls back to Outlaw.
            runCatching { registerCliEngines() }
            resumeRecovered()
        }
        // RV-H6b M2: words the person typed to a run that ended before they reached it are never dropped. When the run
        // was not cancelled by the person, its chat sends them as its next message (« En file », removable); after
        // « Arrêter » / « Arrêt d'urgence » they are only kept and named on the run's end card, never sent on their own.
        chatScope.launch(Dispatchers.Main) {
            val q = host.offlineQueue ?: return@launch
            if (withTimeoutOrNull(RECOVERY_WAIT_MS) { _state.first { it.projects.isNotEmpty() } } == null) return@launch
            q.undelivered.collect { list ->
                val take = list.filter { !it.cancelled }.mapNotNull { u ->
                    val projectId = host.status(u.message.runId)?.spec?.projectId ?: return@mapNotNull null
                    if (_state.value.projects.none { it.id == projectId }) return@mapNotNull null
                    u.message to QueuedFollowUp(projectId = projectId, prompt = com.jarves.mh.outlaw.connect.KeyDetector.redact(u.message.text), attachments = emptyList(), chatId = u.message.chatId.ifBlank { null })
                }
                if (take.isEmpty()) return@collect
                take.forEach { vm.sessions.enqueue(it.second) }
                q.forgetUndelivered(take.map { it.first.id })
                take.mapNotNull { it.first.chatId.ifBlank { null } }.distinct().forEach { chat ->
                    vm.sessions.session(chat)?.let { vm.sessions.drain(preferred = it) }
                }
            }
        }
    }

    // --------------------------------------------------------------------------------------------------------------
    // RunTracker
    // --------------------------------------------------------------------------------------------------------------

    override fun turnStarted(session: ChatSession): String? = runCatching {
        val prompt = session.state.value.messages.lastOrNull { it.fromUser }?.text.orEmpty()
        host.track(
            RunSpec(
                runId = "",
                engine = engineOf(_state.value.agentKind),
                projectId = session.project.id,
                chatId = session.chatId,
                prompt = prompt,
                startMode = vm.runStartMode(session.project.id),
            ),
        )
    }.getOrNull()

    override fun event(runId: String, event: RuntimeEvent) = host.record(runId, event)

    override fun turnEnded(runId: String) = host.finishTracked(runId, completed = true)

    // --------------------------------------------------------------------------------------------------------------
    // Process death
    // --------------------------------------------------------------------------------------------------------------

    /**
     * Chat turns that were live when the process died (every engine, the native « Outlaw » included: routed by origin,
     * MUST 1) resume in their own chat: a queued follow-up that is [CliEngineAdapter.RESUME_PROMPT] when the engine had
     * acknowledged the prompt — a NEW turn carrying the chat's saved history (no engine session is resumed by id, SHOULD
     * 3) — else the original prompt (it never reached the engine). The resumed turn is the same RunHost run. A run that
     * was PARKED asks again: its old ask was refused by the orphan drain, never allowed. A recovery that cannot resume
     * here (no projects within [RECOVERY_WAIT_MS], project gone, nothing to resend) ends FAILED at once (MUST 1).
     */
    private suspend fun resumeRecovered() {
        val list = RunHostImpl.takeChatRecoveries()
        if (list.isEmpty()) return
        if (withTimeoutOrNull(RECOVERY_WAIT_MS) { _state.first { it.projects.isNotEmpty() } } == null) {
            host.abandonRecoveries(list)
            return
        }
        // v21 (hf2 critic S3): on a START_STICKY restart the chat is not open yet, so an unacknowledged turn's bubble (and
        // its agent brief) is read from the saved chat — a disk read, done off the main thread before the resume.
        val closed = list.filter { !it.engine.promptAcknowledged }.map { it.status.spec }.filter { vm.sessions.session(it.chatId) == null }
        val saved: Map<String, com.jarves.mh.model.ChatMessage?> = if (closed.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
            closed.associate { s -> s.chatId to runCatching { lastTyped(vm.preferences.loadMessages(s.projectId, s.chatId)) }.getOrNull() }
        }
        host.applyRecovery(list) { r -> resumeInChat(r, saved) }
    }

    private fun recoveredWrap(chatId: String, prompt: String, saved: Map<String, com.jarves.mh.model.ChatMessage?>): Pair<com.jarves.mh.model.PromptWrap?, String> {
        val open = vm.sessions.session(chatId)?.state?.value?.messages
        return recoveredWrapOf(prompt, if (open != null) lastTyped(open) else saved[chatId])
    }

    private fun resumeInChat(r: Recovery, saved: Map<String, com.jarves.mh.model.ChatMessage?>): Boolean {
        val spec = r.status.spec
        val project = _state.value.projects.firstOrNull { it.id == spec.projectId } ?: return false
        // RV-H6a SHOULD 3 (W1b): the resume turn is a bubble the person sees — in their language (same meaning as
        // [CliEngineAdapter.RESUME_PROMPT]: an approval that was pending was NOT given).
        // beta2 gauntlet R2 (code S11): a journal written before keys were masked everywhere is masked on resume too.
        val prompt = if (r.engine.promptAcknowledged) str(R.string.run_resume_prompt) else com.jarves.mh.outlaw.connect.KeyDetector.redact(spec.prompt)
        if (prompt.isBlank()) return false
        // hf2: a run's prompt is the bubble's typed text; an agent's brief (on that bubble, or composed into a routine's
        // prompt by 2.0.0-beta2) goes back around it for the engine, never into the bubble.
        val (wrap, shown) = if (r.engine.promptAcknowledged) null to prompt else recoveredWrap(spec.chatId, prompt, saved)
        val followUp = QueuedFollowUp(projectId = project.id, prompt = shown, attachments = emptyList(), chatId = spec.chatId, wrap = wrap)
        recoveredFollowUps.remember(spec.chatId, followUp.id)
        vm.sessions.enqueue(followUp)
        // No activity on screen (a START_STICKY restart): open the project in the background so the queue can drain.
        // With the person on another project, it waits in « En file » and leaves when they come back (never a switch).
        if (_state.value.activeProject?.id != project.id && !AppViewModels.attached) vm.openProject(project)
        vm.sessions.drain(preferred = vm.sessions.session(spec.chatId), anyChat = true)
        return true
    }

    /**
     * The view model is cleared: the turns go on when one is live; otherwise their scope goes with it.
     * SHOULD 7 (RV-H6a), the rule this relies on: in production a view model is never cleared while work is live
     * (AppViewModels.activityFinished keeps the store when liveWork). If a store is cleared mid-run anyway (tests do it on
     * purpose), this scope keeps collecting the bridges until idle, and a view model built meanwhile collects them too
     * (events of the old turn would also reach its active chat) — not reachable in production; a per-run router is R2.
     */
    fun cleared(liveWork: Boolean) {
        if (!liveWork) {
            chatScope.cancel()
            return
        }
        // The turn goes on without its view model; once nothing is live (and the last transcript write landed), its
        // scope goes too — nothing of a cleared view model lingers.
        chatScope.launch {
            while (vm.hasLiveWork()) delay(IDLE_POLL_MS)
            delay(LAST_WRITE_GRACE_MS)
            chatScope.cancel()
        }
    }

    /** B4H2: how a routine's own model reaches its engine. */
    enum class RoutineModelRoute {
        /** Antigravity: one global model setting, swapped for the run and put back ([com.jarves.mh.outlaw.run.RoutineModelSwap]). */
        GLOBAL_SWAP,
        /** An ACP engine whose launch line takes a model flag (Gemini CLI's `-m`): this run's launch only. */
        LAUNCH_FLAG,
        /** Outlaw holds no model for it (its saved provider profile or its own config): the agent picker offers none. */
        ENGINE_OWN,
    }

    companion object {
        private const val RECOVERY_WAIT_MS = 30_000L

        /** Critic R4 S1: how long the after-turn /usage refresh lets the chat's own after-turn agy calls begin first. */
        @Volatile internal var afterTurnSettleMs = 3_000L

        /** How often the after-turn refresh re-reads the busy gate while it waits (tests shorten it). */
        @Volatile internal var afterTurnPollMs = AgyReportCache.POLL_MS

        /** After-turn refreshes that have finished (answer kept, or the fresh one reused): tests wait on it, not on time. */
        internal val afterTurnRefreshesDone = java.util.concurrent.atomic.AtomicInteger()

        /** The person's last typed bubble of a chat (what an unacknowledged recovered turn resends). */
        internal fun lastTyped(messages: List<com.jarves.mh.model.ChatMessage>): com.jarves.mh.model.ChatMessage? =
            messages.lastOrNull { it.fromUser && !it.auto }

        /**
         * hf2: the brief an unacknowledged recovered turn goes back to the engine with, and the text its bubble shows: the
         * brief saved on that bubble when it is the same text, else a 2.0.0-beta2 composed prompt split, else none.
         */
        internal fun recoveredWrapOf(prompt: String, onBubble: com.jarves.mh.model.ChatMessage?): Pair<com.jarves.mh.model.PromptWrap?, String> {
            val brief = onBubble?.brief
            if (brief != null && onBubble.text == prompt.trim()) return brief to prompt
            return com.jarves.mh.outlaw.agents.AgentBrief.splitComposed(prompt) ?: (null to prompt)
        }
        private const val IDLE_POLL_MS = 500L
        private const val LAST_WRITE_GRACE_MS = 2_000L

        /** F5 S7: the CLI engines whose adapter the run host registers, so an agent's routine runs on its own engine. */
        internal val ROUTINE_CLI_KINDS: List<AgentKind> = listOf(
            AgentKind.CLAUDE_CODE, AgentKind.DEEPSEEK_HARNESS, AgentKind.ANTIGRAVITY, AgentKind.CURSOR,
            AgentKind.COPILOT, AgentKind.HERMES_AGENT, AgentKind.OPENCLAW,
            // v23-int: F3's Gemini CLI, an ACP engine like Hermes Agent / OpenClaw (its model is the agent's or its own).
            AgentKind.GEMINI_CLI,
            // 0.2.1: Codex, an ACP engine too.
            AgentKind.CODEX,
        )

        /** B4H2: the route of [kind]'s routine model. */
        fun routineModelRoute(kind: AgentKind): RoutineModelRoute = when {
            kind == AgentKind.ANTIGRAVITY -> RoutineModelRoute.GLOBAL_SWAP
            // Gemini CLI today: its profile's model flag (`-m`) carries this run's model, its saved model stays as it is.
            com.jarves.mh.runtime.acp.AcpEngines.of(kind)?.modelFlag != null -> RoutineModelRoute.LAUNCH_FLAG
            else -> RoutineModelRoute.ENGINE_OWN
        }

        /** The RunHost engine of a picker entry (the CLI engines; the native one is H1b's « Outlaw »). */
        fun engineOf(kind: AgentKind): EngineId = EngineId.entries.firstOrNull { it.stableId == kind.stableId } ?: EngineId.CLAUDE_CODE

        /**
         * F5 R3 S-R2-3: the « Par défaut » engine a routine runs on, from the stored Outlaw engine; null when that engine is
         * one the run host does not know (the routine fails « Moteur indisponible », never runs on Claude Code instead).
         */
        fun defaultRoutineEngine(stored: String?): EngineId? {
            val kind = if (stored == null) AgentKind.fromStored(null) else AgentKind.entries.firstOrNull { it.stableId == stored || it.name == stored } ?: return null
            return EngineId.entries.firstOrNull { it.stableId == kind.stableId }
        }

        internal fun modeEngineOf(kind: AgentKind): ModeMigration.Engine =
            if (kind == AgentKind.ANTIGRAVITY) ModeMigration.Engine.AGY else ModeMigration.Engine.CLAUDE
    }
}

/**
 * RV-H6a2 SHOULD 2: the queued follow-up each recovered chat turn was resumed with, by chat, so « Arrêter » removes exactly
 * that one — [CliEngineAdapter.RESUME_PROMPT] or the ORIGINAL prompt of an unacknowledged recovery — and never another turn
 * the person queued in the same chat.
 */
internal class RecoveredFollowUps {
    private val byChat = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun remember(chatId: String, followUpId: String) { byChat[chatId] = followUpId }

    /** The queued ids to remove for [chatId] (at most the one remembered; forgotten after). */
    fun dropFor(chatId: String, queuedIds: List<String>): List<String> {
        val id = byChat.remove(chatId) ?: return emptyList()
        return queuedIds.filter { it == id }
    }
}

/** F5 R3 S-R2-2: where the person's Antigravity model is kept while a routine runs on its own one. */
private class AgyModelSwapStore(app: android.app.Application) : com.jarves.mh.outlaw.run.RoutineModelSwap.Store {
    private val prefs = app.getSharedPreferences("f5_routine_model_swap", android.content.Context.MODE_PRIVATE)
    // CRITIC_F5_R3 NIT-R3-3: written at once (commit), so a kill right after begin keeps the record.
    override fun save(saved: String, applied: String) { prefs.edit().putString("saved", saved).putString("applied", applied).commit() }
    override fun load(): Pair<String, String>? {
        val s = prefs.getString("saved", null) ?: return null
        val a = prefs.getString("applied", null) ?: return null
        return s to a
    }
    override fun clear() { prefs.edit().clear().apply() }
}
