package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ChangeItem
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.EngineEventMapping
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.runtime.recentWithinCharacterBudget
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/** Everything one native run needs, built per turn by the app's wiring (H2 provider + H3 tools + H5 context + H4 gates). */
data class NativeRun(
    val loop: AgentLoop,
    val context: ToolContext,
    val startMode: ProjectApprovalMode,
    val config: ProviderConfig,
    val limits: LoopLimits = LoopLimits(),
)

/**
 * Builds the loop for one turn. Throws [NativeRunUnavailable] with a person-readable reason when the engine cannot start
 * (no key yet → « Ajoute une clé dans Clés & moteurs »); the bridge turns it into a typed SessionFailed.
 */
fun interface NativeRunFactory {
    suspend fun prepare(runId: String, projectId: String, projectSlug: String, projectKind: ProjectKind, provider: ProviderProfile, controls: RunControls, andon: Andon): NativeRun
}

class NativeRunUnavailable(message: String, val kind: StopReason = StopReason.AUTH) : Exception(message)

/** The person's tap on an approval, forwarded to the ApprovalBroker (production: `{ id, ok -> broker.answer(id, ok) }`). */
fun interface ApprovalAnswerSink {
    fun answer(approvalId: String, approved: Boolean): Boolean
}

/**
 * The native engine behind today's [RuntimeBridge] call path (NATIVE_HARNESS.md §4, §6; lane H1): ChatSession calls
 * startSession exactly as for agy / Claude / dsh, and receives the same [RuntimeEvent] stream, so AgentTurnReducer, the Fil
 * and the notifications render native runs with no special case.
 *
 * - The approval card comes from the broker (native asks map to ToolProgress, never ToolRequested). [respondToApproval]
 *   only forwards a person's tap to the broker; the bridge never allows anything by itself.
 * - [steer] queues words for the next tool boundary; [stopSession] = soft stop + coroutine cancel (the PRoot child is
 *   killed by LinuxExec's cancellation); [emergencyStop] pulls the andon for every native run.
 * - FAILED runs carry a typed [StopReason] (AUTH, QUOTA, NETWORK, MODEL_UNAVAILABLE) so the existing failure cards apply.
 * Runs are launched on [scope]; H6 moves that scope to the app-level RunHost so backing out of the app keeps them alive.
 */
class OutlawRuntimeBridge(
    private val scope: CoroutineScope,
    private val factory: NativeRunFactory,
    private val answers: ApprovalAnswerSink,
    private val onUsage: (projectId: String, inputTokens: Long) -> Unit = { _, _ -> },
    /** Builds the chat's change list (diff lines) from the checkpoint store; default = paths only. */
    private val changes: suspend (ToolContext, List<String>) -> List<ChangeItem> = { _, paths -> paths.distinct().map { ChangeItem(it, 0, 0) } },
    /** The broker's setActive(true/false) while a native run is live in a project (§5). */
    private val onRunActive: (projectId: String, active: Boolean) -> Unit = { _, _ -> },
    val controls: RunControls = RunControls(),
    val andon: Andon = Andon(),
    private val newRunId: () -> String = { "outlaw-" + UUID.randomUUID().toString() },
    private val historyChars: Int = MAX_HISTORY_CHARS,
    /** Where runs execute: never the caller's Main dispatcher (loop, clipping, compaction, diff building are CPU work). */
    private val runContext: CoroutineContext = Dispatchers.Default,
    /**
     * Steering a run accepted but never gave the model (it ended first: time/step limit, failure, stop). The composer
     * offers these words again as a new message (RV-H1b MUST): accepted words are never silently lost.
     */
    private val onUnreadSteering: (runId: String, text: String) -> Unit = { _, _ -> },
) : RuntimeBridge {
    private val _events = MutableSharedFlow<RuntimeEvent>(replay = 0, extraBufferCapacity = 256)
    override val events: Flow<RuntimeEvent> = _events.asSharedFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    /** Results by run, the newest [MAX_RESULTS] kept (several projects can run at once; one run never wipes another's). */
    private val results = object : LinkedHashMap<String, RunResult>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RunResult>?): Boolean = size > MAX_RESULTS
    }

    /** Unread steering by run, the newest [MAX_RESULTS] kept (see [onUnreadSteering]). */
    private val unread = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_RESULTS
    }

    /** Steering a parked run kept for its resume, by run, until the run's end is forwarded. */
    private val kept = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean = size > MAX_RESULTS
    }

    /** The words a recent run accepted but never read (null when none): the composer puts them back for a new message. */
    fun unreadSteering(runId: String): String? = synchronized(unread) { unread[runId] }

    /** The result of a recent run (the Vérifié badge reads [RunResult.end]). */
    fun resultOf(runId: String): RunResult? = synchronized(results) { results[runId] }

    @OptIn(DelicateCoroutinesApi::class) // CoroutineStart.ATOMIC, used on purpose (see below)
    override suspend fun startSession(
        projectId: String,
        projectSlug: String,
        projectKind: ProjectKind,
        prompt: String,
        conversationHistory: List<ChatMessage>,
        provider: ProviderProfile,
    ): String {
        val runId = newRunId()
        // 0.2.6 item 1: an agent working in its own copy of the project — its brief (this turn's or an earlier one in the
        // chat) names the copy; the run's scope is that folder.
        com.jarves.mh.outlaw.agents.AgentCopies.bindRun(runId, conversationHistory.joinToString("\n") { it.engineText } + "\n" + prompt)
        if (andon.isPulled) andon.reset()
        val history = historyFor(conversationHistory, prompt)
        // ATOMIC: a stop that lands before the body is dispatched still runs it, so the chat turn gets its start and its
        // end (prepare/the loop see the cancellation and close the turn as a user stop) instead of no event at all.
        val job = scope.launch(runContext, start = CoroutineStart.ATOMIC) {
            val run = try {
                factory.prepare(runId, projectId, projectSlug, projectKind, provider, controls, andon)
            } catch (e: CancellationException) {
                // Stopped while the engine was being prepared: the chat turn still gets its start and its end.
                withContext(NonCancellable) {
                    _events.emit(RuntimeEvent.SessionStarted(runId))
                    _events.emit(RuntimeEvent.SessionFailed(runId, "Mission arrêtée.", StopReason.USER, "cancelled before start"))
                }
                throw e
            } catch (e: NativeRunUnavailable) {
                _events.emit(RuntimeEvent.SessionStarted(runId))
                _events.emit(RuntimeEvent.SessionFailed(runId, e.message.orEmpty(), e.kind, e.message))
                return@launch
            } catch (e: Exception) {
                _events.emit(RuntimeEvent.SessionStarted(runId))
                _events.emit(
                    RuntimeEvent.SessionFailed(
                        runId, e.message?.let(ErrorText::scrub) ?: "Le moteur Outlaw n’a pas pu démarrer", StopReason.UNKNOWN, ErrorText.scrub(e.toString()),
                    ),
                )
                return@launch
            }
            onRunActive(projectId, true)
            // 0.2.5 item 6: this run's tokens are summed for the answer it ends with (model · tokens under the reply).
            com.jarves.mh.harness.ReplyStats.start(runId, run.config.model)
            try {
                // HF126 LT-2: the photos attached to this message go to the model as (downscaled) images.
                val attached = conversationHistory.lastOrNull { it.fromUser }?.attachments.orEmpty()
                val images = runCatching { AttachedImages.forTurn(run.context.hostWorkspace, attached) }
                    .getOrElse { AttachedImages.Prepared(emptyList(), attached.filter { it.mimeType.startsWith("image/") }.map { it.displayName }) }
                val input = RunInput(
                    runId = runId,
                    context = run.context,
                    startMode = run.startMode,
                    provider = run.config,
                    prompt = AttachedImages.note(images.skipped)?.let { prompt + "\n\n" + it } ?: prompt,
                    history = history,
                    limits = run.limits,
                    imagePaths = images.paths,
                    // beta3 4: one chat = one immutable prefix (its first message's id names it).
                    sessionKey = projectId + ":" + (conversationHistory.firstOrNull()?.id ?: runId),
                )
                val result = run.loop.run(input) { event -> forward(projectId, run.context, event) }
                synchronized(results) { results[runId] = result }
            } finally {
                onRunActive(projectId, false)
            }
        }
        jobs[runId] = job
        job.invokeOnCompletion { jobs.remove(runId, job) }
        return runId
    }

    private suspend fun forward(projectId: String, context: ToolContext, event: EngineEvent) {
        // 0.2.5 item 7: the same run as an AG-UI stream (.outlaw/agui/<run>.jsonl), for any AG-UI client; never blocks the run.
        runCatching { com.jarves.mh.outlaw.agui.AgUiLog.write(context.hostWorkspace, projectId, event) }
        when (event) {
            is EngineEvent.FilesChanged -> {
                val items = try { changes(context, event.paths) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    event.paths.distinct().map { ChangeItem(it, 0, 0) }
                }
                if (items.isNotEmpty()) _events.emit(RuntimeEvent.FilesChanged(event.runId, items))
            }
            is EngineEvent.UsageReport -> {
                onUsage(projectId, event.inputTokens)
                com.jarves.mh.harness.ReplyStats.add(event.runId, event.inputTokens, event.outputTokens)
                // 2.0 item 2: real per-step counts feed the session telemetry (tok/s, context gauge).
                com.jarves.mh.v2arch.coordinator.TelemetryHub.reportStepUsage(event.runId, event.inputTokens, event.outputTokens)
            }
            is EngineEvent.Note -> {
                if (event.title == OutlawAgentLoop.UNREAD_STEERING_TITLE) handBack(event.runId, event.detail)
                // Kept for a resume (PARKED): remembered until the run ends; this call path hands them back (no resume yet).
                if (event.title == OutlawAgentLoop.STEERING_KEPT_TITLE) synchronized(kept) { kept[event.runId] = event.detail }
                EngineEventMapping.toRuntime(event).forEach { _events.emit(it) }
            }
            is EngineEvent.RunEnded -> when (event.end) {
                RunEnd.FAILED -> _events.emit(
                    RuntimeEvent.SessionFailed(event.runId, humanFailure(event.error, event.detail), EngineEventMapping.stopReasonFor(event.error), event.detail),
                )
                RunEnd.PARKED -> {
                    // The contract keeps a parked run open (RunHost resumes it, H6). This legacy call path has no resume yet,
                    // so after the "parked" line the turn is closed with the reason, instead of a chat waiting forever, and
                    // the steering the run kept for that resume is handed back whole as unread (RV-H1c SHOULD 2): never lost.
                    synchronized(kept) { kept.remove(event.runId) }?.let { handBack(event.runId, it) }
                    EngineEventMapping.toRuntime(event).forEach { _events.emit(it) }
                    _events.emit(
                        RuntimeEvent.SessionFailed(
                            event.runId, event.detail,
                            // RV-H8b MUST 2: a budget park is the person's own cap, never typed as the provider's quota.
                            if (event.error == ProviderErrorKind.BUDGET) null else EngineEventMapping.stopReasonFor(event.error) ?: StopReason.QUOTA,
                            event.detail,
                        ),
                    )
                }
                else -> EngineEventMapping.toRuntime(event).forEach { _events.emit(it) }
            }
            else -> EngineEventMapping.toRuntime(event).forEach { _events.emit(it) }
        }
    }

    /**
     * Lane W1 (RV-H1b SHOULD 6): a shell call's live output as the chat's « sortie en direct » line (the factory's
     * DefaultTools.Config.progress). Never blocks the tool: a full buffer drops the chunk, the final output still lands.
     */
    fun toolProgress(runId: String, callId: String, chunk: String) {
        if (chunk.isBlank()) return
        // SEC12 (RV-MCPX S-9): vault values are masked BEFORE the last-N cut (a cut secret is masked too), so a key a
        // command echoes never reaches the live card, its notification or a log line — the final output already was.
        val line = com.jarves.mh.outlaw.vault.VaultMask.maskFragment(com.jarves.mh.outlaw.vault.VaultMask.maskFragment(chunk).takeLast(PROGRESS_CHARS))
        _events.tryEmit(RuntimeEvent.ToolProgress(runId, "shell", ErrorText.scrub(line)))
    }

    private fun handBack(runId: String, text: String) {
        synchronized(unread) { unread[runId] = text }
        try { onUnreadSteering(runId, text) } catch (e: Exception) { /* the words stay in unreadSteering() */ }
    }

    private val turnOverrides = ConcurrentHashMap<String, com.jarves.mh.harness.AgyMode>()

    /** The person's one-turn mode pick (« Plan » for this turn…) for [projectId]'s next run, like Claude's and the ACP bridges'. */
    fun overrideNextTurn(projectId: String, mode: com.jarves.mh.harness.AgyMode?) {
        if (mode == null) turnOverrides.remove(projectId) else turnOverrides[projectId] = mode
    }

    /** Read once by the factory when it prepares that run (the start mode can only be made stricter by the loop). */
    fun takeTurnOverride(projectId: String): com.jarves.mh.harness.AgyMode? = turnOverrides.remove(projectId)

    /** Queues [text] for the run's next tool boundary (HARNESS_ALL 38). False when the run is not live. */
    fun steer(runId: String, text: String): Boolean = controls[runId]?.steer(text) ?: false

    fun liveRuns(): Set<String> = jobs.keys.toSet()

    override suspend fun respondToApproval(request: ToolRequest, approved: Boolean) {
        // A person's tap only; nothing here decides. Unknown or already-answered ids are a no-op in the broker.
        answers.answer(request.approvalId, approved)
    }

    override suspend fun stopSession(sessionId: String) {
        controls[sessionId]?.requestStop()
        jobs[sessionId]?.cancel()
    }

    override suspend fun stopActiveSession() {
        controls.all().forEach { it.requestStop() }
        jobs.values.toList().forEach { it.cancel() }
    }

    /** The andon cord (scope 22): every native run stops now, the current shell is killed, nothing more is asked. */
    fun emergencyStop(why: String = "Arrêt d’urgence") {
        andon.pull(why)
        controls.all().forEach { it.requestStop() }
        jobs.values.toList().forEach { it.cancel() }
    }

    private fun historyFor(messages: List<ChatMessage>, prompt: String): List<ModelMessage> {
        // ChatSession usually passes the history WITH the new prompt last; the loop adds the prompt itself.
        // v21 (hf2 critic S2 / STOP critic R1 M2): the current message is this turn's prompt — also when the prompt carries
        // more than the message (attachments, @session refs, a restore note, a preamble), so the brief is never sent twice.
        val trimmed = if (messages.lastOrNull()?.let { it.fromUser && (it.text == prompt || (it.text.isNotBlank() && prompt.contains(it.text))) } == true) messages.dropLast(1) else messages
        // RV-H8b MUST 1 (/compact, « Résumer et continuer »): the history starts at the chat's latest summary — the summary
        // first (the context manager's own header), then only the turns after it; the folded turns are never sent again.
        val lastSummary = trimmed.indexOfLast { it.contextSummary != null }
        val summary = trimmed.getOrNull(lastSummary)?.text?.takeIf { it.isNotBlank() }
        val after = if (lastSummary >= 0) trimmed.drop(lastSummary + 1) else trimmed
        val recent = after.filter { it.text.isNotBlank() }
            .recentWithinCharacterBudget(historyChars)
            .map { if (it.fromUser) ModelMessage.User(it.text) else ModelMessage.Assistant(it.text) }
        return com.jarves.mh.outlaw.context.OutlawContextManager.withSummary(summary, recent)
    }

    companion object {
        /** The tail of one live-output chunk the chat shows. */
        const val PROGRESS_CHARS = 600

        const val MAX_HISTORY_CHARS = 24_000
        const val MAX_RESULTS = 16

        /** The sentence the chat shows for a failed native run; [detail] keeps the provider's own words for diagnostics. */
        fun humanFailure(kind: ProviderErrorKind?, detail: String): String = when (kind) {
            ProviderErrorKind.AUTH -> "Clé refusée par le fournisseur. Vérifie-la dans « Clés & moteurs »."
            ProviderErrorKind.QUOTA -> "Quota du fournisseur épuisé pour cette clé."
            ProviderErrorKind.RATE_LIMIT -> "Trop de requêtes : le fournisseur limite cette clé, réessaie dans un moment."
            ProviderErrorKind.NETWORK, ProviderErrorKind.SERVER -> "Réseau ou serveur indisponible après plusieurs essais."
            ProviderErrorKind.MODEL_UNAVAILABLE -> "Ce modèle n’est pas disponible pour cette clé."
            ProviderErrorKind.BAD_REQUEST -> "Le fournisseur a refusé la requête."
            ProviderErrorKind.CONTEXT_TOO_LONG -> "La conversation est trop longue pour ce modèle, même résumée."
            ProviderErrorKind.CANCELLED -> "Mission arrêtée."
            ProviderErrorKind.BUDGET -> detail.ifBlank { com.jarves.mh.outlaw.ux.BudgetGuard.PARK_TEXT }
            null -> detail.ifBlank { "Le moteur Outlaw s’est arrêté." }
        }

        /**
         * Best-effort native config for a provider profile saved by the 0.5 screens (the new app's « Clés & moteurs », H2,
         * replaces this). Null when the profile has no HTTPS API the native engine speaks (Claude subscription login).
         */
        fun configFor(profile: ProviderProfile): ProviderConfig? = when (profile.kind) {
            ProviderKind.ANTHROPIC -> ProviderConfig(ProviderId.ANTHROPIC, profile.model, ProviderId.ANTHROPIC.stableId)
            ProviderKind.LLM_ROUTER -> ProviderConfig(ProviderId.OPENROUTER, profile.model, ProviderId.OPENROUTER.stableId)
            ProviderKind.DEEPSEEK -> ProviderConfig(ProviderId.DEEPSEEK, profile.model, ProviderId.DEEPSEEK.stableId)
            ProviderKind.CLAUDE -> null
            else -> profile.baseUrl.takeIf { it.isNotBlank() }?.let {
                ProviderConfig(ProviderId.OPENAI_COMPATIBLE, profile.model, "custom:" + profile.kind.name.lowercase(), it)
            }
        }
    }
}
