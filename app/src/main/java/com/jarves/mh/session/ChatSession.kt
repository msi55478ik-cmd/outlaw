package com.jarves.mh.session

import com.jarves.mh.runtime.acp.asksThroughBroker
import android.os.SystemClock
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.ContextCompaction
import com.jarves.mh.harness.ReviewWatchdog
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.runtime.CheckpointStore
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.ui.agyReady
import com.jarves.mh.ui.AgentTurnReducer
import com.jarves.mh.ui.AgentTurnStream
import com.jarves.mh.ui.ChatHarness
import com.jarves.mh.ui.ChatHarnessActions
import com.jarves.mh.ui.HarnessHost
import com.jarves.mh.ui.LiveStream
import com.jarves.mh.ui.QueuedFollowUp
import com.jarves.mh.ui.RerunPreview
import com.jarves.mh.ui.TurnCheckpointHost
import com.jarves.mh.ui.TurnCheckpoints
import com.jarves.mh.ui.TurnRef
import com.jarves.mh.ui.TurnStrings
import com.jarves.mh.ui.VerifyHost
import com.jarves.mh.ui.VerifyLoop
import com.jarves.mh.ui.compactionTurns
import com.jarves.mh.ui.freshConversationPreamble
import com.jarves.mh.ui.welcomeChatMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One chat (0.4 L5): its transcript, the turn running in it, and everything that turn leaves
 * behind (diff cards, verify, summary, review). A session lives as long as its project is open,
 * so a turn keeps running when the person opens another chat; [ChatSessionManager] lets only one
 * session run a turn at a time and routes runtime events to it.
 *
 * Moved out of MainViewModel: the turn state machine around [AgentTurnReducer], streaming
 * ([AgentTurnStream]), checkpoints/undo ([TurnCheckpoints]), the verify loop ([VerifyLoop]),
 * summary/review ([ChatHarness]), edit/retry, the Valider watchdog and persistence.
 */
internal class ChatSession(
    val project: Project,
    val chatId: String,
    initialMessages: List<ChatMessage>,
    private val host: ChatSessionHost,
    private val scope: CoroutineScope,
    private val streamScheduler: (Long, () -> Unit) -> Unit = { delayMs, block -> scope.launch { delay(delayMs); block() } },
    private val clock: () -> Long = System::currentTimeMillis,
    private val elapsed: () -> Long = { SystemClock.elapsedRealtime() },
    /** How long Stop waits for the engine to end the turn before ending it here (tests pass a short one). */
    private val stopGraceMs: Long = STOP_GRACE_MS,
) {
    private val _state = MutableStateFlow(
        ChatSessionState(
            project = project,
            chatId = chatId,
            agentKind = host.app().agentKind,
            messages = initialMessages.ifEmpty { listOf(welcomeChatMessage()) },
            olderCount = host.olderMessageCount(project.id, chatId),
        ),
    )
    val state: StateFlow<ChatSessionState> = _state.asStateFlow()

    /** Changes this chat's state (attachments, queue snapshot…) from the view model. */
    fun update(transform: (ChatSessionState) -> ChatSessionState) = _state.update(transform)

    val turnReducer = AgentTurnReducer(object : TurnStrings {
        override fun str(id: Int, vararg args: Any): String = host.str(id, *args)
        override fun agentTitle(kind: AgentKind): String = host.agentTitle(kind)
        override fun providerTitle(kind: ProviderKind): String = host.providerTitle(kind)
    }, clock)

    private var lastStreamPersistAtMillis = 0L

    /** Batches token deltas (M4): the answer being written lives in [live], not in [state]. */
    private val turnStream = AgentTurnStream(
        state = _state,
        reducer = turnReducer,
        scheduler = { delayMs, block -> streamScheduler(delayMs, block) },
        planMode = { turnPlanMode },
        clock = clock,
        onPublish = {
            // A process kill mid-answer keeps what was on screen ~2 s ago, without a write per token.
            val now = elapsed()
            // Minor 8: a long chat is saved less often while streaming.
            val interval = if (_state.value.messages.size > LONG_CHAT_MESSAGES) STREAM_PERSIST_INTERVAL_LONG_MS else STREAM_PERSIST_INTERVAL_MS
            if (now - lastStreamPersistAtMillis >= interval) {
                lastStreamPersistAtMillis = now
                persistMessages(includeLiveProcess = true)
            }
        },
    )

    /** The assistant message being streamed and the live thinking text. */
    val live: StateFlow<LiveStream> get() = turnStream.live

    /** Applies buffered deltas to [state] (before any other change, on stop and when the chat is hidden). */
    fun flush() = turnStream.flush()

    /** FL4 R4-M5: the turn's after-snapshot (Défaire) is still being written. */
    fun hasPendingWork(): Boolean = turnFinalizeJob?.isActive == true

    private val turnCheckpoints = TurnCheckpoints(_state, scope, object : TurnCheckpointHost {
        override fun workspaceRoot(project: Project) = host.workspaceRoot(project)
        override fun checkpointStore(project: Project) = host.checkpointStore(project)
        override fun persistMessages() = this@ChatSession.persistMessages()
        override fun projectFilesChanged(projectId: String, paths: List<String>) = host.projectFilesChanged(projectId, paths)
        override fun conflictMessage(count: Int) = host.plural(R.plurals.l03_diff_conflict, count, count)
        override fun appendToSavedChat(projectId: String, chatId: String, message: ChatMessage) =
            host.appendToSavedChat(projectId, chatId, message)
        override fun logFailure(what: String, error: Throwable) = host.logDiagnostics("$what: ${error.message}")
        override fun toast(text: String) = host.toast(text)
    })

    private val verifyLoop = VerifyLoop(_state, scope, object : VerifyHost {
        override fun workspaceRoot(project: Project) = host.workspaceRoot(project)
        override suspend fun runCommand(project: Project, command: String) = host.runVerifyCommand(project, command)
        override fun persistMessages() = this@ChatSession.persistMessages()
        override fun verifyEnabled() = host.app().verifyEnabled
        override fun verifyCommand() = host.app().verifyCommand
        override fun noteDetectedCommand(command: String) = host.noteDetectedVerifyCommand(project.id, command)
        override fun startAutoFix(project: Project, prompt: String, attempt: Int, max: Int) = startPrompt(
            prompt, emptyList(), auto = true,
            autoKind = AutoKind.VERIFY_FIX, autoAttempt = attempt, autoMax = max,
        )
    })

    /** "Résumer et continuer" and the reviewer pass, beside the turn machinery (0.3). */
    private val chatHarness: ChatHarness = ChatHarness(_state, scope, object : HarnessHost {
        override fun french() = host.french()
        override fun canUseAgy() = host.app().let {
            it.agentKind == AgentKind.ANTIGRAVITY && it.agyReady
        }
        // RV-H8b MUST 1: the native « Outlaw » engine compacts too (its next turn's history starts at the summary:
        // OutlawRuntimeBridge.historyFor); host.sideQuery writes the summary with the engine's own side call on the person's key.
        override fun canCompact() = host.app().let {
            (it.agentKind == AgentKind.ANTIGRAVITY && it.agyReady) || it.agentKind == AgentKind.OUTLAW
        }
        override fun reviewUnavailable() = host.str(R.string.f5_review_unavailable)
        override fun reviewNothing() = host.str(R.string.f5_review_nothing)
        override fun conversationId(projectId: String, chatId: String) = host.conversationId(projectId, chatId)
        override fun saveConversationId(projectId: String, chatId: String, id: String?) = host.saveConversationId(projectId, chatId, id)
        override suspend fun sideQuery(project: Project, prompt: String, effortCap: String) = host.sideQuery(project, prompt, effortCap)
        override fun persistMessages() = this@ChatSession.persistMessages()
        override fun contextTokens(projectId: String, chatId: String) = host.contextTokens(projectId, chatId)
        override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) = host.saveContextTokens(projectId, chatId, tokens)
        override fun compactSnooze(projectId: String, chatId: String) = host.compactSnooze(projectId, chatId)
        override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) = host.saveCompactSnooze(projectId, chatId, turns)
        override fun saveProjectSettings() = host.saveProjectSettings(_state.value.harness.autoReview)
        override fun send(prompt: String) = host.send(this@ChatSession, prompt)
        override fun toast(text: String) = host.toast(text)
        override fun deviceConditions() = com.jarves.mh.outlaw.run.Autonomy.conditions
        override fun idleCompactionEnabled() = com.jarves.mh.outlaw.context.IdleCompactionSettings.enabled
        override fun idleCompactedNotice() = host.str(R.string.ideas_idle_compacted)
        override fun summaryFailed(reason: String) =
            if (reason.isBlank()) host.str(R.string.l4_summary_failed) else host.str(R.string.l4_summary_failed_reason, reason)
        override suspend fun fileDiff(messageId: String, path: String) = turnCheckpoints.fileDiff(messageId, path)
        override fun autoTitlesAllowed() = host.autoTitlesAllowed()
        override fun failureText(e: Throwable): String {
            val failure = com.jarves.mh.runtime.agyFailureOf(e)
            return turnReducer.typedFailureText(failure.reason, failure.message)
        }
        override fun chatNeedsTitle(projectId: String, chatId: String) = host.chatNeedsTitle(projectId, chatId)
        override fun saveGeneratedTitle(projectId: String, chatId: String, title: String) = host.saveGeneratedTitle(projectId, chatId, title)
    })

    /** The chat's summary/review buttons (ChatTab). */
    val harnessActions: ChatHarnessActions = object : ChatHarnessActions by chatHarness {
        override fun confirmRerunInAuto() = this@ChatSession.confirmRerunInAuto()
        override fun cancelRerunInAuto() = _state.update { it.copy(harness = it.harness.copy(rerunPreview = null)) }
    }

    /** agy reported its context size after a turn of this chat. */
    fun onUsage(tokens: Long) = chatHarness.onUsage(project.id, tokens)

    /** The chat came on screen: per-chat harness values and expired restore points. */
    fun onShown() {
        chatHarness.onChatChanged()
        turnCheckpoints.refreshExpired()
    }

    /** The project closes: summary/review calls stop. */
    fun cancelSideWork() = chatHarness.cancelAll()

    /** Per project, off by default (model sheet): review every turn that changed files. */
    fun setAutoReview(enabled: Boolean) = _state.update { it.copy(harness = it.harness.copy(autoReview = enabled)) }

    // -------------------------------------------------------------------------------------
    // The turn
    // -------------------------------------------------------------------------------------

    /** Mode of the turn that is running (or last ran), fixed when it started. */
    @Volatile var turnMode: AgyMode = AgyMode.AUTO
        private set
    /** REVIEW_A item 4: this turn's one-turn override for Claude Code, handed to its bridge at each start (retries too). */
    @Volatile private var claudeTurnOverride: AgyMode? = null
    private val turnPlanMode: Boolean get() = turnMode.isPlan

    val isRunning: Boolean get() = _state.value.isRunning
    /** Edit/Retry is restoring files before it resends (counts as busy for the send gate). */
    @Volatile var resendInFlight = false
        private set

    private var pendingRestoreNote: String? = null
    private var pendingHistoryPreamble: String? = null
    private var filesChangedThisTask = false
    /** 0.2 item 1: the last server address this chat's agent started (the same one is not announced twice). */
    private var lastPreviewUrl: String? = null

    private fun previewFrom(e: RuntimeEvent): String? = when (e) {
        is RuntimeEvent.ToolStarted -> com.jarves.mh.ui.preview.PreviewDetect.fromCommand(e.detail) ?: com.jarves.mh.ui.preview.PreviewDetect.fromText(e.detail)
        is RuntimeEvent.ToolProgress -> com.jarves.mh.ui.preview.PreviewDetect.fromText(e.detail)
        is RuntimeEvent.ToolCompleted -> if (e.failed) null else com.jarves.mh.ui.preview.PreviewDetect.fromText(e.summary)
        else -> null
    }
    private var autoFixTurn = false
    private var currentTurn: TurnRef? = null
    private var turnFinalizeJob: Job? = null
    /** v2j: the last turn ended on agy's SUCCESS result (never auto-resumed, whatever its last step was). */
    @Volatile private var lastTurnSucceeded = false
    private var reviewWatchdog: Job? = null
    /** Set by "Relancer en Auto": once the stopped turn has ended, it is replayed in this mode. */
    private var rerunAfterStop: AgyMode? = null
    private var activeRuntimeRequest: RuntimeRetryRequest? = null
    private val failedApiKeyIds = mutableSetOf<String>()
    /** hf2: the job that runs this turn's pre-start steps and then the engine's start; Stop cancels it before the engine. */
    private var turnStartJob: Job? = null
    /** hf2: true once this turn reached the engine's start (Stop then asks the engine first). */
    @Volatile private var engineStarted = false
    /** hf2: engine sessions this chat ended itself after a Stop the engine did not answer; their late events are dropped. */
    /** v21 (STOP critic R1 M1): shared by every chat of the app — a stopped run's events reach whichever chat owns the next turn. */
    private val stopped: StoppedRuns get() = host.stoppedRuns
    /** v21 (hf2 critic M2): the turn this chat ended itself, and the session id its engine start returned. */
    @Volatile private var locallyStoppedTurn: TurnRef? = null
    @Volatile private var startedSession: Pair<TurnRef, String>? = null

    /** The session id this chat's current engine start returned (null until it returned); tests wait on it. */
    internal val startedSessionId: String? get() = startedSession?.second
    /**
     * v21 (hf2 critic M2): see [StoppedRuns.pendingUnknown] — a local stop whose engine session id was unknown.
     */

    private class RuntimeRetryRequest(
        val runtime: RuntimeBridge,
        val prompt: String,
        val history: List<ChatMessage>,
        val provider: ProviderProfile,
    )

    /** A queued item that came from Edit/Retry carries its fresh-conversation preamble. */
    fun useHistoryPreamble(preamble: String) {
        pendingHistoryPreamble = preamble
    }

    /**
     * RV_UXB1 M1: the agy mode a turn runs in. A free chat (a QUICK_PROJECT container) is always « Demander »: agy never
     * runs it in Auto (`--dangerously-skip-permissions`), whatever the screen holds, an old stored value or a one-turn
     * override says. Read from this session’s own project, so it holds even before the project list is loaded.
     */
    internal fun agyTurnMode(agentKind: AgentKind, antigravityMode: AgyMode, modeOverride: AgyMode?): AgyMode = when {
        agentKind != AgentKind.ANTIGRAVITY -> AgyMode.AUTO
        project.kind == com.jarves.mh.model.ProjectKind.QUICK_PROJECT -> com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER.agyMode
        else -> modeOverride ?: antigravityMode
    }

    fun startPrompt(
        prompt: String,
        attachments: List<ChatAttachment>,
        auto: Boolean = false,
        modeOverride: AgyMode? = null,
        autoKind: AutoKind? = null,
        autoAttempt: Int = 0,
        autoMax: Int = 0,
        /** hf2: an agent's brief around [prompt]: the engine gets it, the bubble never shows it. */
        wrap: com.jarves.mh.model.PromptWrap? = null,
    ) {
        if (host.routineHoldsEngine()) {
            // F5 R3 N-M3: a routine holds this engine's bridge — no second session on it. A turn the person asked for
            // (Renvoyer/Modifier) waits on the send queue like a typed message; an automatic one keeps its kind and waits too.
            if (!auto) {
                host.enqueue(QueuedFollowUp(projectId = project.id, prompt = prompt, attachments = attachments, modeOverride = modeOverride, chatId = chatId,
                    historyPreamble = pendingHistoryPreamble.also { pendingHistoryPreamble = null }, wrap = wrap))
            } else {
                host.deferStart(project.id, chatId) { startPrompt(prompt, attachments, auto, modeOverride, autoKind, autoAttempt, autoMax, wrap) }
            }
            return
        }
        turnStream.flush()
        trimToWindow()
        val app = host.app()
        // The mode is fixed per turn: a one-turn override never touches the saved per-project mode.
        turnMode = agyTurnMode(app.agentKind, app.antigravityMode, modeOverride)
        // REVIEW_A item 4: Claude Code gets the one-turn override too (« Exécuter le plan » leaves plan mode).
        claudeTurnOverride = if (app.agentKind.asksThroughBroker) modeOverride else null
        // Sending again keeps whatever the last turn left waiting for Garder/Annuler (Valider).
        // An automatic fix turn (verify loop) never decides for the person.
        if (!auto) turnCheckpoints.keepAllPending()
        reviewWatchdog?.cancel()
        // A summary or a review never runs beside a turn: sending cancels them.
        chatHarness.onTurnStarting()
        val turnRef = TurnRef(project.id, chatId, turnMode)
        currentTurn = turnRef
        filesChangedThisTask = false
        autoFixTurn = auto
        if (!auto) verifyLoop.onUserRequest()
        val requestText = prompt.trim().ifBlank { host.str(R.string.l5_attachments_only_prompt) }
        // B4.4 D « Interface intelligente »: every engine is taught the outlaw-ui format in the chat's first message (kept
        // in its brief, so a rebuilt history carries it too) and when a new engine conversation starts from a summary.
        val firstOfConversation = _state.value.messages.none { it.fromUser } || pendingHistoryPreamble != null
        val note = if (!auto && firstOfConversation) host.conversationNote() else null
        val noted = if (note != null) com.jarves.mh.outlaw.smartui.SmartUi.withNote(wrap, note) else wrap
        // 0.1.1 groups: the next member sees what the others already answered, whatever engine it runs on.
        // 0.2.4: a group room turn carries the room itself (recent messages by name): no « Déjà répondu » on top.
        val groupSoFar = if (noted?.silent == true && noted.speaker != null && !noted.before.contains(com.jarves.mh.outlaw.agents.BuzzRoom.MARK)) {
            com.jarves.mh.outlaw.agents.GroupThread.soFar(_state.value.messages, com.jarves.mh.outlaw.agents.GroupThread.nameOf)
        } else null
        @Suppress("NAME_SHADOWING")
        val wrap = if (groupSoFar != null && noted != null) noted.copy(before = noted.before + groupSoFar) else noted
        if (!auto) host.titleChatFromPrompt(project.id, chatId, prompt.trim().ifBlank { host.str(R.string.md_chat_title_attachments) })
        // 0.1.1 groups: the next member's copy of the person's group message carries no bubble of its own.
        val groupTurn = wrap?.silent == true
        val userMessage = ChatMessage(
            fromUser = true, text = prompt.trim(), attachments = attachments, auto = auto || groupTurn,
            autoKind = if (groupTurn) com.jarves.mh.model.AutoKind.GROUP_TURN else autoKind, autoAttempt = autoAttempt, autoMax = autoMax, brief = wrap,
        )
        _state.update {
            val startedAt = clock()
            com.jarves.mh.ui.v022.ActiveTime.mark(startedAt)
            it.copy(
                agentKind = app.agentKind,
                messages = it.messages + userMessage,
                pendingAttachments = emptyList(),
                isRunning = true,
                // F4 (audit C #32): no invented « Compréhension de ta demande · Préparation d’un plan sûr » and no template
                // « L’utilisateur demande : … » as reasoning: the Think line has no text until the engine streams its own.
                liveProcess = listOf(ActivityItem("Think", "", false, kind = ActivityKind.THINK)),
                liveThinking = true,
                activeThinkingBlockId = null,
                taskStartedAtMillis = startedAt,
                taskFinishedAtMillis = null,
                workSegmentStartedAtMillis = startedAt,
                currentTaskRequest = requestText,
                // F5: a new message ends the undo offer (undoing after it would roll back this turn's work too).
                restoreUndo = null,
            )
        }
        host.turnStarted(this)
        host.touchProject(project.id)
        persistMessages()
        // hf2: the engine sees each person's message as it was sent (an agent's brief + what they typed), exactly once:
        // in this turn's prompt for the new message, in the history for earlier ones. The chat keeps the typed text.
        val history = engineHistory(_state.value.messages) // includes all messages up to now
        val restoreNote = pendingRestoreNote
        pendingRestoreNote = null
        // After "Résumer et continuer" the chat has no agy conversation: the turn starts a new one,
        // carrying the summary (and the turns since) as its preamble.
        val historyPreamble = pendingHistoryPreamble ?: summaryPreambleForNewConversation(history.dropLast(1))
        pendingHistoryPreamble = null
        // beta2 « @ »: the sessions still mentioned in the text leave as a reference block (engine side only).
        val sessionRefs = if (auto) emptyList() else _state.value.pendingSessionRefs.filter { prompt.contains("@" + it.name) }
        if (!auto && _state.value.pendingSessionRefs.isNotEmpty()) _state.update { it.copy(pendingSessionRefs = emptyList()) }
        val engineRequest = wrap?.around(requestText) ?: requestText
        val baseText = listOfNotNull(historyPreamble, restoreNote, engineRequest, com.jarves.mh.ui.mention.Mentions.referencesBlock(sessionRefs))
            .joinToString("\n\n")
        val runtimePrompt = if (attachments.isEmpty()) baseText else buildString {
            appendLine(baseText)
            appendLine()
            appendLine("<attached_files>")
            attachments.forEach { attachment ->
                appendLine(com.jarves.mh.ui.obsidian.ChatMediaB2.promptLine(attachment, host.guestRoot(project)))
            }
            appendLine("These files were explicitly attached by the user. Inspect them only as needed for the request.")
            appendLine("</attached_files>")
        }
        failedApiKeyIds.clear()
        activeRuntimeRequest = RuntimeRetryRequest(
            runtime = host.runtime(),
            prompt = runtimePrompt,
            // The history keeps each message's engineText: Claude/dsh/ACP fingerprint it for --resume and warm reuse
            // (STOP critic R1 M2). The Outlaw engine drops the current message itself (OutlawRuntimeBridge.historyFor).
            history = history,
            provider = app.provider,
        )
        engineStarted = false
        turnStartJob = scope.launch {
            // The previous turn's after-snapshot must land before this turn's before-snapshot.
            turnFinalizeJob?.join()
            // v21 (hf2 critic M1): a stopped turn's engine start is cancelled; it winds down (the bridge kills its
            // process) before this turn's engine starts, so two runs never overlap.
            // In ANY chat (STOP critic R1 M1): the slot is free once the stopped turn ended locally, so the queue or the
            // person may start another chat's turn at once. Past the cap the turn is refused, never a second engine.
            // STOP critic R2 M1: whatever way the previous run ended (a local stop, agy answering the Stop itself, the
            // notification's Stop, a normal end), its engine start may still be unwinding (agy, Claude, dsh, ACP: the
            // whole body, until its process is gone and its cleanup ran). This start waits for it, so two bodies of those
            // bridges never overlap. (Outlaw native returns from its start at once and keeps its runs per id by design.)
            stopped.windingDown?.let { old ->
                val waitStartedAt = System.currentTimeMillis()
                if (kotlinx.coroutines.withTimeoutOrNull(STOPPED_START_WIND_DOWN_MS) { old.join() } == null) {
                    host.logDiagnostics("a stopped run is still winding down after ${(System.currentTimeMillis() - waitStartedAt) / 1000} s: turn refused, the run is stopped again")
                    // STOP critic R3 S2: never refuse forever — the lingering start is cancelled (its bridge kills its
                    // process) and the engine is asked to stop, so the next try usually finds it gone (not a body stuck in
                    // non-process work under NonCancellable, e.g. a long snapshot walk).
                    old.cancel()
                    scope.launch { runCatching { host.runtime().stopActiveSession() } }
                    onRuntimeEvent(RuntimeEvent.SessionFailed(GUARD_SESSION_ID, host.str(R.string.v21_stop_still_winding_down), com.jarves.mh.model.StopReason.UNKNOWN))
                    return@launch
                }
            }
            // This turn's start is now the one the next start waits for (registered only once the wait is over, so a
            // refused turn never hides a run that is still winding down).
            stopped.windingDown = coroutineContext[kotlinx.coroutines.Job]
            // Snapshot the project before the agent touches it, so this turn can be undone later.
            val checkpointId = turnCheckpoints.snapshotBeforeTurn(project, prompt.trim().take(80))
            turnRef.checkpointId = checkpointId
            if (checkpointId != null) {
                _state.update { s -> s.copy(messages = s.messages.map { if (it.id == userMessage.id) it.copy(checkpointId = checkpointId) else it }) }
                persistMessages()
            }
            activeRuntimeRequest?.let { request -> startRuntime(request) }
        }
    }

    private suspend fun startRuntime(request: RuntimeRetryRequest) {
        // R4-M4: in approval mode agy never starts without its guard.
        if (host.app().agentKind == AgentKind.ANTIGRAVITY) {
            host.approvalGuardProblem(project)?.let { problem ->
                host.logDiagnostics("approval guard missing, turn refused: $problem")
                onRuntimeEvent(RuntimeEvent.SessionFailed(GUARD_SESSION_ID, host.str(R.string.fl4_guard_failed), com.jarves.mh.model.StopReason.UNKNOWN, problem))
                return
            }
            // Minor 9: the project's own hooks start with agy; they run only once the person trusts them.
            if (host.projectTrustNeeded(project)) {
                onRuntimeEvent(RuntimeEvent.SessionFailed(GUARD_SESSION_ID, host.str(R.string.fl4_trust_needed), com.jarves.mh.model.StopReason.UNKNOWN))
                return
            }
        }
        // 0.4.3: Claude Code asks the person through the approval broker; without one it never starts.
        // L6: the ACP engines (Cursor, Copilot) ask through the same broker: no broker, no turn.
        if (host.app().agentKind.asksThroughBroker) {
            host.claudeApprovalProblem(project)?.let { problem ->
                host.logDiagnostics("claude approvals unavailable, turn refused: $problem")
                onRuntimeEvent(RuntimeEvent.SessionFailed(GUARD_SESSION_ID, host.str(R.string.rel043_claude_approvals_unavailable), com.jarves.mh.model.StopReason.UNKNOWN, problem))
                return
            }
        }
        // hf2: from here a Stop goes through the engine; before it, Stop ends the turn here (nothing to stop yet).
        engineStarted = true
        val turn = currentTurn
        // v21 (hf2 critic M2): any session the stopped run announces from now on is this turn's engine, not that run's.
        stopped.pendingUnknown = false
        (request.runtime as? com.jarves.mh.runtime.ClaudeRuntimeBridge)?.overrideNextTurn(project.id, claudeTurnOverride)
        (request.runtime as? com.jarves.mh.runtime.AcpRuntimeBridge)?.overrideNextTurn(project.id, claudeTurnOverride)
        (request.runtime as? com.jarves.mh.outlaw.agent.OutlawRuntimeBridge)?.overrideNextTurn(project.id, claudeTurnOverride)
        // v2k: one warm engine process on the phone: another engine's warm session goes before this turn starts.
        com.jarves.mh.runtime.WarmCliSessions.turnStarting(request.runtime)
        val sid = request.runtime.startSession(project.id, project.slug, project.kind, request.prompt, request.history, request.provider)
        // v21 (hf2 critic M2): a turn this chat already ended itself has nothing more to hear from this session.
        // Only reached when the start returned (Claude, ACP, dsh, Outlaw): a cancelled agy start throws instead, and agy
        // announces its id with SessionStarted first — that path is pendingUnknown's (STOP critic R1 S1).
        if (turn == null || currentTurn !== turn || locallyStoppedTurn === turn) stopped.abandoned += sid
        else startedSession = turn to sid
    }

    /** The summary preamble when this chat's next agy turn starts a new conversation after a summary. */
    private fun summaryPreambleForNewConversation(before: List<ChatMessage>): String? {
        if (host.app().agentKind != AgentKind.ANTIGRAVITY) return null
        if (before.none { it.contextSummary != null }) return null
        if (host.conversationId(project.id, chatId) != null) return null
        return ContextCompaction.preamble(before.compactionTurns())
    }

    /** hf2: the messages as the engine knows them: a wrapped message's text is its [ChatMessage.engineText]. */
    private fun engineHistory(messages: List<ChatMessage>): List<ChatMessage> = engineHistoryOf(messages)

    /**
     * Edit / Retry (critique B1). The replaced turn and everything after it leave the chat, the
     * project files go back to that turn's pre-turn checkpoint, and agy starts a NEW conversation
     * (the saved conversation id is cleared) with the kept turns as a compact preamble, so the agent
     * never sees the deleted turn. Without a checkpoint the files stay as they are; the chat screen
     * says so in its confirm dialog before calling this. [canStart] is the app-wide gate (nothing
     * else running, signed in); it is checked by the caller.
     */
    fun resend(replacement: String?, modeOverride: AgyMode? = null) {
        val current = _state.value
        if (current.isRunning || resendInFlight) return
        val index = current.messages.indexOfLast { it.fromUser && !it.auto }
        if (index < 0) return
        val last = current.messages[index]
        val text = replacement?.trim() ?: last.text
        if (text.isBlank() && last.attachments.isEmpty()) return
        val kept = current.messages.take(index)
        resendInFlight = true
        scope.launch {
            try {
                // An expired restore point (N-M6) was announced in the confirm dialog: files stay as they are.
                val checkpointId = last.checkpointId?.takeUnless { last.checkpointExpired }
                if (checkpointId != null) {
                    val restored = turnCheckpoints.restore(project, checkpointId)
                    if (restored.isFailure) {
                        // Never resend onto a tree the first attempt half-modified.
                        host.toast(restoreFailureMessage(restored.exceptionOrNull(), R.string.l03_retry_restore_failed))
                        return@launch
                    }
                    host.projectFilesChanged(project.id, emptyList())
                }
                host.saveConversationId(project.id, chatId, null)
                pendingRestoreNote = null
                // The kept turns, or the latest summary and what followed it ("Résumer et continuer").
                pendingHistoryPreamble = if (host.app().agentKind == AgentKind.ANTIGRAVITY) freshConversationPreamble(engineHistory(kept)) else null
                _state.update { it.copy(messages = it.messages.take(index)) }
                persistMessages()
                if (!host.online()) {
                    // N-M2: Retry/Edit go through the send queue too; it leaves when the network is back.
                    host.enqueue(
                        QueuedFollowUp(
                            projectId = project.id,
                            prompt = text.ifBlank { host.str(R.string.l5_attachments_only_prompt) },
                            attachments = last.attachments,
                            modeOverride = modeOverride,
                            chatId = chatId,
                            historyPreamble = pendingHistoryPreamble.also { pendingHistoryPreamble = null },
                            // hf2: Modifier / Renvoyer keep the agent's brief around the (edited) typed text.
                            wrap = last.brief,
                        ),
                    )
                    host.recheckNetwork()
                } else {
                    startPrompt(text, last.attachments, modeOverride = modeOverride, wrap = last.brief)
                }
            } finally {
                resendInFlight = false
            }
        }
    }

    /**
     * After Android killed the app mid-task: same agy conversation, asked to pick up where it stopped. AGYCUT: also
     * « Reprendre » after an Antigravity turn dropped ([AgyDropRecovery]), with [droppedPrompt].
     */
    fun resumeInterruptedTask(prompt: String, droppedPrompt: String = prompt) {
        val current = _state.value
        if (current.isRunning) return
        val dropped = AgyDropRecovery.isDropNotice(current.messages, current.agentKind)
        if (current.messages.lastOrNull()?.fromUser != true && !dropped) return
        // beta2: « Reprendre » restarts agy first, so it cannot go back through a dead connection.
        if (current.agentKind == AgentKind.ANTIGRAVITY && com.jarves.mh.runtime.AgyFreshConnection.beforeResume(manual = true, networkDrop = false)) {
            host.freshAgentConnection("manual resume")
        }
        startPrompt(if (dropped) droppedPrompt else prompt, emptyList(), auto = true, autoKind = AutoKind.RESUME)
    }

    /**
     * AGYCUT: an Antigravity turn that dropped (stream gone, or closed right after a tool with no word) is resumed once
     * in the same agy conversation; the stop stays visible above it. True when the resume was started (or a newer
     * turn already took over), so the finished-turn steps wait for the resumed turn.
     */
    private suspend fun autoResumeAfterDrop(): Boolean {
        // v2j: a turn agy closed with SUCCESS is never resumed by itself (see AgyDropRecovery.shouldAutoResume).
        if (!AgyDropRecovery.shouldAutoResume(_state.value.agentKind, _state.value.messages, succeeded = lastTurnSucceeded)) return false
        val network = AgyDropRecovery.isNetworkDrop(_state.value.messages)
        // b4h1 (Guest 2026-10-28 20:29:57 → 20:30:00 « network is unreachable »): the dropped turn already let the foreground
        // service go, and a backgrounded app between two turns has its network cut by Android. Hold it until the resumed
        // turn holds it itself (or the resume is given up).
        val holdKey = "resume:$chatId"
        host.holdForResume(holdKey, _state.value.agentKind, waitingNetwork = network)
        try {
            return resumeAfterDrop(network)
        } finally {
            host.releaseResumeHold(holdKey)
        }
    }

    private suspend fun resumeAfterDrop(network: Boolean): Boolean {
        if (network) {
            // beta2: the line dropped. One calm status line (« Connexion perdue — reprise automatique… ») instead of an
            // error card; back off 2 s / 5 s / 10 s (v2j), and only resume once Android says the network is validated again.
            // b4h1: a resumed turn that died offline (ENETUNREACH) did not spend its attempt.
            val attempt = AgyDropRecovery.countedResumesInARow(_state.value.messages)
            _state.update { it.copy(networkResuming = true) }
            try {
                delay(AgyDropRecovery.networkRetryDelayMs(attempt))
                val back = host.awaitNetwork(AgyDropRecovery.NETWORK_WAIT_MAX_MS)
                val now = _state.value
                if (now.isRunning) return true
                if (!back || !AgyDropRecovery.shouldAutoResume(now.agentKind, now.messages, succeeded = lastTurnSucceeded)) {
                    host.logDiagnostics("agy turn dropped on the network: no validated network after ${AgyDropRecovery.NETWORK_WAIT_MAX_MS / 1000} s, waiting for the person")
                    return false
                }
                host.logDiagnostics("agy turn dropped on the network: automatic resume ${attempt + 1}/${AgyDropRecovery.NETWORK_RETRY_MAX}")
                // beta2: a fresh agy (and a fresh connection) before the retry, never the dead socket again.
                if (com.jarves.mh.runtime.AgyFreshConnection.beforeResume(manual = false, networkDrop = true)) host.freshAgentConnection("network retry")
                startPrompt(host.str(R.string.agycut_resume_prompt), emptyList(), auto = true, autoKind = AutoKind.RESUME)
                return true
            } finally {
                _state.update { it.copy(networkResuming = false) }
            }
        }
        delay(AgyDropRecovery.AUTO_RESUME_DELAY_MS)
        val now = _state.value
        if (now.isRunning) return true
        if (!AgyDropRecovery.shouldAutoResume(now.agentKind, now.messages, succeeded = lastTurnSucceeded)) return false
        host.logDiagnostics("agy turn dropped (${AgyDropRecovery.dropOf(now.messages)}): resuming the same conversation once")
        startPrompt(host.str(R.string.agycut_resume_prompt), emptyList(), auto = true, autoKind = AutoKind.RESUME)
        return true
    }

    /**
     * STOP critic R2 S2: true when [onRuntimeEvent] will drop [event] as a stopped run's (an abandoned session, or the
     * first announcement after a stop with no known id). Read BEFORE the event is handed over (it consumes that state),
     * so the run journal never records a stopped run's words into the next turn's run.
     */
    fun dropsAsStopped(event: RuntimeEvent): Boolean =
        event.sessionId in stopped.abandoned || (stopped.pendingUnknown && event is RuntimeEvent.SessionStarted)

    fun onRuntimeEvent(received: RuntimeEvent) {
        // Outlaw 0.1.1 C (Guest 2026-10-31): « le réseau du téléphone a coupé — bascule Wi-Fi/4G » only when the phone
        // really is offline; online, the cut was on the way to the engine's servers (same retry, plain « Connexion perdue »).
        val event = if (received is RuntimeEvent.SessionFailed && received.kind == com.jarves.mh.model.StopReason.PHONE_NETWORK && host.online()) {
            received.copy(kind = com.jarves.mh.model.StopReason.NETWORK)
        } else received
        // hf2: a session this chat already ended itself (Stop the engine did not answer) has nothing more to say here.
        if (event.sessionId in stopped.abandoned) return
        // v21 (hf2 critic M2): the stopped run announcing itself after a local stop with no known id.
        if (stopped.pendingUnknown && event is RuntimeEvent.SessionStarted) {
            stopped.pendingUnknown = false
            stopped.abandoned += event.sessionId
            return
        }
        // N-M2: bytes from agy are proof the line works (a failed run is not).
        if (event !is RuntimeEvent.SessionFailed) host.noteTraffic()
        // M4: text/thinking deltas are batched by turnStream and never copy the state per token.
        if (turnStream.accept(event)) {
            if (_state.value.isRunning) onReviewWatchdogEvent(event)
            return
        }
        // Any other event sees the state exactly as if every delta had been applied one by one.
        turnStream.flush()
        val terminalEventForActiveSession =
            (event is RuntimeEvent.SessionCompleted || event is RuntimeEvent.SessionFailed) &&
                _state.value.isRunning &&
                (
                    _state.value.activeSessionId == event.sessionId ||
                        // v21 (hf2 critic M2): with no session known yet, after a local stop in this chat only this turn's
                        // engine (started) or Outlaw's own local endings can end the turn — the stopped run's late word
                        // before this engine starts cannot. (A restored chat, no local stop, is unchanged.)
                        (
                            _state.value.activeSessionId == null &&
                                (engineStarted || locallyStoppedTurn == null || event.sessionId in LOCAL_SESSION_IDS)
                            )
                    )
        if (event is RuntimeEvent.SessionFailed && _state.value.agentKind == AgentKind.ANTIGRAVITY) {
            // FL5: agy's whole words (the verification link included), not only the short reason.
            host.logDiagnostics("task failed: ${event.reason}" + (event.raw?.takeIf { it != event.reason }?.let { "\n$it" } ?: ""))
            if (event.kind == com.jarves.mh.model.StopReason.ACCOUNT_NOT_ELIGIBLE) host.onAccountNotEligible(event.raw ?: event.reason)
            // A failed task never signs the account out by itself (0.1.1 did, on words found in agy's
            // log, which looped sign-in). If agy reported a sign-in problem, ask agy to confirm.
            if (event.reason == com.jarves.mh.runtime.ANTIGRAVITY_SIGN_IN_ERROR) host.onSignInProblem()
        }
        // FL5: a completed agy turn proves Google accepts the account now.
        if (event is RuntimeEvent.SessionCompleted && terminalEventForActiveSession && _state.value.agentKind == AgentKind.ANTIGRAVITY) {
            host.onAccountWorks()
        }
        if (event is RuntimeEvent.SessionFailed && retryWithNextApiKey(event)) return
        _state.update { current -> turnReducer.reduce(current, event, turnPlanMode) }
        // 0.2.5 item 6 (Hermes): the run's model and tokens go under the answer it ended with.
        if (event is RuntimeEvent.SessionCompleted || event is RuntimeEvent.SessionFailed) {
            com.jarves.mh.harness.ReplyStats.take(event.sessionId)?.let { u ->
                if (terminalEventForActiveSession) _state.update { it.copy(messages = com.jarves.mh.harness.ReplyStats.stamp(it.messages, u)) }
            }
        }
        if (event is RuntimeEvent.PreviewStarted) host.previewStarted(event.url)
        // 0.2 item 1: the agent's own server opens the Aperçu (its command, or the address it printed); its edits reload it.
        previewFrom(event)?.let { url -> if (url != lastPreviewUrl) { lastPreviewUrl = url; host.previewStarted(url) } }
        if (event is RuntimeEvent.FilesChanged && event.changes.isNotEmpty()) host.previewFilesChanged()
        if (event is RuntimeEvent.SessionFailed && terminalEventForActiveSession) {
            turnReducer.authFailureToast(event, _state.value.agentKind)?.let(host::toast)
        }
        if (terminalEventForActiveSession) {
            // A failed run may be the line going dead: re-probe so the banner and the queue know.
            if (event is RuntimeEvent.SessionFailed) host.recheckNetwork()
            activeRuntimeRequest = null
            failedApiKeyIds.clear()
            host.turnEnded(this, completed = event is RuntimeEvent.SessionCompleted)
        }
        if (event is RuntimeEvent.FilesChanged && event.changes.isNotEmpty()) filesChangedThisTask = true
        if (_state.value.isRunning && !terminalEventForActiveSession) onReviewWatchdogEvent(event)
        if (terminalEventForActiveSession) {
            reviewWatchdog?.cancel()
            if (_state.value.reviewStalled) _state.update { it.copy(reviewStalled = false) }
            val finishedTurn = currentTurn
            currentTurn = null
            val rerunMode = rerunAfterStop
            rerunAfterStop = null
            val completed = event is RuntimeEvent.SessionCompleted
            lastTurnSucceeded = completed
            turnFinalizeJob = scope.launch {
                recordTurnChanges(finishedTurn)
                when {
                    rerunMode != null -> resend(null, modeOverride = rerunMode)
                    autoResumeAfterDrop() -> Unit
                    completed -> {
                        verifyLoop.afterTurn(filesChanged = filesChangedThisTask, wasAutoFix = autoFixTurn, planTurn = turnPlanMode)
                        chatHarness.afterTurn(planTurn = finishedTurn?.mode?.isPlan == true)
                    }
                }
            }
        }
        if (event is RuntimeEvent.FilesChanged || event is RuntimeEvent.SessionCompleted) {
            host.projectFilesChanged(project.id, if (event is RuntimeEvent.FilesChanged) event.paths else emptyList())
            host.touchProject(project.id)
        }
        // Save every visible reasoning/tool transition, not only assistant text and final results.
        // If Android kills the process, the last displayed timeline is restored as an interrupted
        // work block rather than disappearing.
        persistMessages(includeLiveProcess = true)
    }

    private fun retryWithNextApiKey(event: RuntimeEvent.SessionFailed): Boolean {
        val current = _state.value
        if (current.agentKind == AgentKind.ANTIGRAVITY) return false
        if (!current.isRunning || current.activeSessionId != event.sessionId) return false
        if (!isApiKeyFailure(event.reason)) return false
        val request = activeRuntimeRequest ?: return false
        val (oldName, nextName) = host.rotateApiKey(request.provider.kind.name, failedApiKeyIds) ?: return false
        host.toast(host.str(R.string.vm_key_switched_toast, oldName, nextName))
        _state.update {
            it.copy(
                activeSessionId = null,
                liveProcess = it.liveProcess + ActivityItem(host.str(R.string.vm_api_key_switched), host.str(R.string.vm_using_key, nextName), true),
            )
        }
        // v21 (hf2 critic S6): the relaunch is this turn's start job again, so a Stop in this window cancels it.
        engineStarted = false
        // STOP critic R3 S1: the relaunch waits for the failed key's body (its tail clears the bridge's fields) and is
        // then the start the next turn waits for — the same rule as startPrompt. No self-join: the old body only emits.
        val previous = turnStartJob
        turnStartJob = scope.launch {
            previous?.join()
            delay(300)
            stopped.windingDown = coroutineContext[kotlinx.coroutines.Job]
            startRuntime(request)
        }
        return true
    }

    /** Stop: ends the turn (and a running verify). False when nothing was running. */
    fun stop(): Boolean {
        turnStream.flush()
        verifyLoop.cancel()
        // v2j: Stop while Outlaw waits to resume a cut turn (backoff, validated network) cancels that resume.
        if (!_state.value.isRunning && _state.value.networkResuming) {
            turnFinalizeJob?.cancel()
            _state.update { it.copy(networkResuming = false) }
            host.logDiagnostics("agy turn dropped on the network: automatic resume cancelled by Stop")
            return true
        }
        if (!_state.value.isRunning) return false
        val turn = currentTurn
        val startJob = turnStartJob
        if (!engineStarted && startJob?.isActive == true) {
            // hf2 (Guest 15:42Z « ça ne s'arrête pas »): the engine was not started yet (snapshot, approval guard, trust
            // check…), so no engine holds this turn and asking one to stop did nothing. The start is cancelled (the engine
            // is never launched afterwards) and the turn ends here.
            // STOP critic R3 M1: windingDown is NOT set here. A start registers itself once its own wait is over (before
            // anything that can launch an engine), so either it is already the one the next start waits for, or it is
            // still waiting on an earlier run — and overwriting windingDown would drop that earlier run.
            startJob.cancel()
            endTurnHere("stop before the engine started", engineMayRun = false)
            return true
        }
        // STOP critic R2 M1: the engine may answer the Stop itself (agy does) and end the turn while its start (agy: the
        // whole run) is still unwinding — the next start, in any chat, waits for this job, which registered itself in
        // stopped.windingDown before it could launch the engine (startPrompt, the key relaunch).
        scope.launch {
            // Bridge-wide on purpose: the turn slot is app-wide (one turn at a time), so the bridge's active session is
            // this turn's, and agy may hold no session id for it yet (STOP critic R1 N1).
            host.runtime().stopActiveSession()
            // hf2: an engine that had no session for this turn (or never answers the stop) must not leave the chat on
            // « Réflexion » forever: past a short grace, the turn ends here.
            delay(stopGraceMs)
            if (turn != null && currentTurn === turn && _state.value.isRunning) {
                // v21 (hf2 critic M1): the engine's start is cancelled whether or not it began — for agy it holds the whole
                // run, and its cancellation is what kills the process (StoppableStart onStop). No zombie run is left.
                if (startJob?.isActive == true) startJob.cancel()
                val sid = sessionIdOf(turn)
                endTurnHere("stop: the engine did not end the turn within ${stopGraceMs / 1000} s")
                // v21 (hf2 critic S5): stop THIS run's session only — never whatever another chat started meanwhile.
                if (sid != null) runCatching { host.runtime().stopSession(sid) }
            }
        }
        return true
    }

    /** hf2: ends the running turn as « Stopped by user » without the engine (it had no session for it, or stayed mute). */
    private fun endTurnHere(why: String, engineMayRun: Boolean = true) {
        host.logDiagnostics("$why -> turn ended by Outlaw")
        val turn = currentTurn
        locallyStoppedTurn = turn
        val sid = sessionIdOf(turn)
        // 0.2.3 (the V21StopNoZombie race): with no id at all, the first session announced before the next start is the
        // stopped run's. That mark goes in BEFORE the turn is seen ended: the end below makes isRunning false for every
        // observer at once, and a late « SessionStarted » arriving in between was taken for the next turn's engine.
        if (sid == null && engineMayRun) stopped.pendingUnknown = true
        onRuntimeEvent(RuntimeEvent.SessionFailed(_state.value.activeSessionId ?: LOCAL_STOP_SESSION_ID, "Stopped by user", com.jarves.mh.model.StopReason.USER))
        // v21 (hf2 critic M2): the run's session is abandoned even when its SessionStarted was never processed (its id
        // came back from the engine start). After the end event, which carries that same id and must not be dropped.
        if (sid != null) stopped.abandoned += sid
    }

    /** The engine session of [turn]: the one the chat saw start, else the id its engine start returned. */
    private fun sessionIdOf(turn: TurnRef?): String? =
        _state.value.activeSessionId ?: startedSession?.takeIf { turn != null && it.first === turn }?.second

    /**
     * 0.2.0 Q3: the person wrote a new message while an approval card was open — the card closes as a REFUSAL (never an
     * allow), through the same answer path the run journal records. True when there was a card to close.
     */
    fun supersedeApproval(): Boolean {
        val request = _state.value.pendingApproval ?: return false
        scope.launch { host.runtime().respondToApproval(request, false) }
        return true
    }

    fun answerApproval(approved: Boolean) {
        val request = _state.value.pendingApproval ?: return
        scope.launch { host.runtime().respondToApproval(request, approved) }
    }

    // -------------------------------------------------------------------------------------
    // B2: turn diffs, Garder/Annuler (Valider) and Undo (Auto)
    // -------------------------------------------------------------------------------------

    /** After a turn: the diff card (see TurnCheckpoints.recordTurn). */
    private suspend fun recordTurnChanges(turn: TurnRef?) {
        if (turnCheckpoints.recordTurn(turn)) filesChangedThisTask = true
        turnCheckpoints.refreshExpired()
    }

    /** Garder: the file (or every waiting file when [path] is null) stays as the agent left it. */
    fun keepTurnChanges(messageId: String, path: String?) = turnCheckpoints.keep(messageId, path)

    /** Annuler: puts the file (or all of the turn's files) back as before the turn. */
    fun revertTurnChanges(messageId: String, path: String?) {
        turnCheckpoints.apply(messageId, path, revert = true)
    }

    /** Rétablir (undo of Annuler): writes the turn's version of the file back. */
    fun reapplyTurnChanges(messageId: String, path: String?) {
        turnCheckpoints.apply(messageId, path, revert = false)
    }

    /** The unified diff of one file of a turn, read from the turn's checkpoints (for the viewer). */
    suspend fun loadTurnFileDiff(messageId: String, path: String): List<DiffLine> = turnCheckpoints.fileDiff(messageId, path)

    /** Puts the project files back as they were just before [messageId] ran (0.3 checkpoints). */
    fun restoreCheckpoint(messageId: String) {
        val message = _state.value.messages.firstOrNull { it.id == messageId } ?: return
        val checkpointId = message.checkpointId ?: return
        scope.launch {
            val result = turnCheckpoints.restore(project, checkpointId)
            result.onSuccess { restored ->
                val count = restored.written.size + restored.deleted.size
                pendingRestoreNote = "Note: the user restored the project files to the state before their message \"" +
                    message.text.take(120) + "\" ($count files changed back). Re-read files before editing; earlier edits after that point are gone."
                // F5 (AUDIT A P0 #2): the dialog promises the restore can be undone — the chat now offers it (the bar
                // above the composer) from the « Before restore » snapshot, until the next message.
                val safety = restored.safetyId
                if (safety != null) _state.update { it.copy(restoreUndo = RestoreUndo(safety, count)) }
                else host.toast(host.str(R.string.chat_restored, count))
                host.projectFilesChanged(project.id, emptyList())
            }.onFailure { error ->
                host.toast(restoreFailureMessage(error, R.string.l03_restore_failed_generic))
            }
        }
    }

    /**
     * F5 (AUDIT A P0 #2) « Annuler la restauration »: puts the files back as they were just before the last restore (its
     * « Before restore » snapshot). Offered until the next message is sent; a pruned snapshot says « expired ».
     */
    fun undoRestore() {
        val undo = _state.value.restoreUndo ?: return
        _state.update { it.copy(restoreUndo = null) }
        scope.launch {
            turnCheckpoints.restore(project, undo.safetyId).onSuccess { back ->
                val count = back.written.size + back.deleted.size
                pendingRestoreNote = "Note: the user undid their last restore: the project files are back as they were just before it " +
                    "($count files). Re-read files before editing."
                host.toast(host.str(R.string.f5_restore_undone, count))
                host.projectFilesChanged(project.id, emptyList())
            }.onFailure { error ->
                host.toast(restoreFailureMessage(error, R.string.l03_restore_failed_generic))
            }
        }
    }

    /** Closes the « Annuler la restauration » bar without undoing. */
    fun dismissRestoreUndo() = _state.update { it.copy(restoreUndo = null) }

    /** N-M6: a localized reason, never a raw exception text or checkpoint id. */
    private fun restoreFailureMessage(error: Throwable?, generic: Int): String {
        if (error is CheckpointStore.CheckpointExpiredException) {
            turnCheckpoints.refreshExpired()
            return host.str(R.string.l03_checkpoint_expired_toast)
        }
        error?.let { host.logDiagnostics("restore failed: ${it.message}") }
        return host.str(generic)
    }

    /** Runs the check now, from the sheet or the "Verify" action; no auto-fix on a manual run. */
    fun runVerifyNow() = verifyLoop.runNow()

    // -------------------------------------------------------------------------------------
    // Valider watchdog
    // -------------------------------------------------------------------------------------

    /**
     * Valider runs agy with `--mode accept-edits`, which has no way to ask the person for a
     * command's consent here. If the run goes TRULY quiet after such a tool starts (no event, an
     * idle process tree, no build/install process alive: N-M1), ask "still running?" and offer to
     * rerun the turn in Auto, behind a confirm that shows what that loses.
     */
    private fun onReviewWatchdogEvent(event: RuntimeEvent) {
        if (turnMode != AgyMode.REVIEW) return
        reviewWatchdog?.cancel()
        if (_state.value.reviewStalled) _state.update { it.copy(reviewStalled = false, harness = it.harness.copy(rerunPreview = null)) }
        val (tool, detail) = when (event) {
            is RuntimeEvent.ToolStarted -> event.toolName to event.detail
            is RuntimeEvent.ToolProgress -> event.toolName to event.detail
            else -> return
        }
        val threshold = ReviewWatchdog.thresholdMs(ReviewWatchdog.classify(tool, detail)) ?: return
        reviewWatchdog = scope.launch {
            val tracker = ReviewWatchdog.Tracker(threshold, elapsed())
            while (true) {
                delay(ReviewWatchdog.CHECK_EVERY_MS)
                if (!_state.value.isRunning || turnMode != AgyMode.REVIEW) return@launch
                val sample = withContext(Dispatchers.IO) {
                    host.activeProcessId()?.let { pid -> runCatching { com.jarves.mh.runtime.ProcessActivity.sampleCommands(pid) }.getOrNull() }
                }
                val longAlive = sample?.let { ReviewWatchdog.runsLongProcess(it.names) } ?: false
                if (tracker.observe(elapsed(), sample?.cpuTicks, longAlive, awaitingApproval = host.awaitingApproval(project))) {
                    _state.update { it.copy(reviewStalled = true) }
                    return@launch
                }
            }
        }
    }

    /**
     * "Relancer en Auto" (step 1 of 2): never reverts on one tap. Reads what the stalled turn has
     * changed so far and asks for confirmation (HarnessState.rerunPreview, dialog in ChatScreen).
     */
    fun rerunStalledTurnInAuto() {
        if (!_state.value.isRunning) return
        val checkpointId = currentTurn?.checkpointId
        scope.launch {
            val files = if (checkpointId == null) emptyList() else withContext(Dispatchers.IO) {
                runCatching { host.checkpointStore(project).diff(checkpointId, host.workspaceRoot(project)) }.getOrDefault(emptyList())
            }
            if (!_state.value.isRunning) return@launch
            _state.update { it.copy(harness = it.harness.copy(rerunPreview = RerunPreview(files, hasCheckpoint = checkpointId != null))) }
        }
    }

    /** Step 2, after the dialog: stops the turn, puts its files back, and replays it once in Auto. */
    private fun confirmRerunInAuto() {
        _state.update { it.copy(reviewStalled = false, harness = it.harness.copy(rerunPreview = null)) }
        if (!_state.value.isRunning) return
        rerunAfterStop = AgyMode.AUTO
        host.stop(this)
    }

    /** "Attendre": hides the card; it comes back if the run stays quiet after the next command. */
    fun dismissReviewStall() {
        _state.update { it.copy(reviewStalled = false, harness = it.harness.copy(rerunPreview = null)) }
    }

    // -------------------------------------------------------------------------------------
    // Persistence
    // -------------------------------------------------------------------------------------

    /**
     * 1.0 memory (0.4 L8): at a turn's start (the reader is at the bottom, sending) the chat keeps its last
     * [RECENT_WINDOW] messages in memory; older ones — fresh ones archived, paged-in ones already on disk — leave.
     */
    internal fun trimToWindow() {
        // Finished tool cards of earlier turns keep only their tail in memory.
        val capped = host.capToolOutputs(project.id, chatId, _state.value.messages)
        if (capped !== _state.value.messages) _state.update { it.copy(messages = capped) }
        val current = _state.value
        val msgs = current.messages
        val excess = msgs.size - RECENT_WINDOW
        if (excess <= 0 || (excess <= RECENT_SLACK && !current.pagedIn)) return
        val leaving = msgs.subList(0, excess).toList()
        // Code critic r6 M2: on a full disk the archive chunk cannot be written: the chat stays whole in memory (trimmed
        // at a later turn) instead of the send crashing the app.
        try {
            host.archiveMessages(project.id, chatId, leaving)
        } catch (e: java.io.IOException) {
            runCatching { android.util.Log.w("Outlaw", "archive waits for space: ${e.javaClass.simpleName}") } // r7 N2: class only
            return
        }
        _state.update {
            it.copy(messages = it.messages.drop(leaving.size), olderCount = host.olderMessageCount(project.id, chatId), pagedIn = false)
        }
        persistMessages(includeLiveProcess = false)
    }

    /** "Messages précédents": the previous page from disk, put back above what is shown. */
    fun loadOlder(): Job? {
        val older = _state.value.olderCount
        if (older <= 0) return null
        return scope.launch {
            val page = withContext(Dispatchers.IO) { host.loadOlderMessages(project.id, chatId, older, OLDER_PAGE) }
            if (page.isEmpty()) return@launch
            _state.update { st ->
                val shown = st.messages.mapTo(HashSet()) { m -> m.id }
                st.copy(messages = page.filterNot { it.id in shown } + st.messages, olderCount = (st.olderCount - page.size).coerceAtLeast(0), pagedIn = true)
            }
        }
    }

    fun persistMessages(includeLiveProcess: Boolean = true) {
        val current = _state.value
        val liveItems = if (includeLiveProcess) {
            AgentTurnReducer.boundWork(current.liveProcess)
                .map(turnReducer::boundedActivityItem)
                .filterNot(turnReducer::isNoisyRuntimeItem)
        } else {
            emptyList()
        }
        // The answer being streamed is saved too (throttled by turnStream), so a kill keeps it.
        val timeline = turnStream.inFlightMessage()?.let { current.messages + it } ?: current.messages
        val messages = if (liveItems.isEmpty() && !current.liveThinking) {
            timeline
        } else {
            val startedAt = current.workSegmentStartedAtMillis ?: current.taskStartedAtMillis ?: clock()
            timeline + ChatMessage(
                id = "interrupted-${current.activeSessionId ?: chatId}",
                fromUser = false,
                text = "",
                workItems = liveItems.map { it.copy(isComplete = true) } + ActivityItem(
                    host.str(R.string.vm_task_interrupted),
                    host.str(R.string.vm_task_interrupted_detail),
                ),
                workedMillis = com.jarves.mh.ui.v022.ActiveTime.elapsed(startedAt, clock()), // 0.2.2 A3-10: active time only
            )
        }
        host.saveTranscript(project.id, chatId, messages)
    }

    companion object {
        /** The failure event's session id when the approval guard refuses a turn (agy never started). */
        const val GUARD_SESSION_ID = "approval-guard"
        /** hf2: the failure event's session id when Stop ended a turn no engine session held. */
        const val LOCAL_STOP_SESSION_ID = "local-stop"
        /** v21: Outlaw's own terminal events (no engine session behind them). */
        /**
         * The ids of the endings Outlaw writes itself (guards, refusals, a local stop). INVARIANT (STOP critic R1 N3): every
         * ending raised before the engine started MUST use one of these ids — after a local stop, a SessionFailed with any
         * other id and no known session is taken for the stopped run's late word and dropped, which would leave the chat
         * on « Réflexion ».
         */
        private val LOCAL_SESSION_IDS = setOf(GUARD_SESSION_ID, LOCAL_STOP_SESSION_ID)
        /** hf2: how long Stop waits for the engine to end the turn before ending it here. */
        const val STOP_GRACE_MS = 4_000L
        /** v21: how long a new turn waits for a stopped turn's cancelled engine start to wind down. */
        const val STOPPED_START_WIND_DOWN_MS = 5_000L
        private const val STREAM_PERSIST_INTERVAL_MS = 2_000L
        private const val STREAM_PERSIST_INTERVAL_LONG_MS = 5_000L
        private const val LONG_CHAT_MESSAGES = 150
        const val RECENT_WINDOW = com.jarves.mh.data.AppPreferences.RECENT_WINDOW
        const val RECENT_SLACK = com.jarves.mh.data.AppPreferences.RECENT_SLACK
        const val OLDER_PAGE = com.jarves.mh.data.AppPreferences.OLDER_PAGE

        /**
         * hf2: the messages as the engine knows them. A wrapped message is replayed as its [ChatMessage.engineText], but a
         * brief goes once per context (hf2 critic S3): when a LATER message carries the same brief again (the recovered
         * follow-up of an interrupted agent turn, which resends the original prompt with its brief), the earlier bubble
         * is replayed as what was typed. Depends only on the messages after it, so a turn's history fingerprint is the
         * same at its end and at the next turn's start (Claude --resume, warm reuse) — except when the new message carries
         * that same brief again (a recovery): then the fingerprint differs on purpose, and the engine gets the whole
         * history with the brief once.
         */
        internal fun engineHistoryOf(messages: List<ChatMessage>): List<ChatMessage> {
            if (messages.none { it.brief != null }) return messages
            return messages.mapIndexed { i, m ->
                val brief = m.brief
                when {
                    brief == null -> m
                    (i + 1 until messages.size).any { messages[it].brief == brief } -> m.copy(brief = null)
                    else -> m.copy(text = m.engineText, brief = null)
                }
            }
        }

        internal fun isApiKeyFailure(reason: String): Boolean {
            val value = reason.lowercase()
            return "api key" in value || "authentication" in value || "user not found" in value ||
                "http 401" in value || "http 403" in value || "http 429" in value ||
                "expired" in value || "quota" in value || "rate limit" in value
        }
    }
}

/**
 * v21 (STOP critic R1 M1): what a local Stop leaves behind, shared by every chat of the app — the engine's events go to
 * whichever chat owns the next turn, so a stopped run's late words must be recognised there too.
 */
internal class StoppedRuns {
    /**
     * Engine sessions a chat ended itself; their late events are dropped in every chat. Bounded (STOP critic R1 N2): the
     * oldest ids go first — a run stopped [ABANDONED_MAX] stops ago has long finished speaking.
     */
    val abandoned: MutableSet<String> = java.util.Collections.synchronizedSet(
        object : LinkedHashSet<String>() {
            override fun add(element: String): Boolean {
                val added = super.add(element)
                while (size > ABANDONED_MAX) remove(first())
                return added
            }
        },
    )
    /** A local stop whose session id was never known: the first SessionStarted before the next engine start is that run's. */
    @Volatile var pendingUnknown = false
    /**
     * The latest engine start (any chat), registered by the start itself once its own wait is over. It may still be
     * winding down after its turn ended — a stopped run until its process is gone, any run until its cleanup ran — and
     * the next start waits for it (≤ [ChatSession.STOPPED_START_WIND_DOWN_MS]). Only a start writes it; a Stop never does.
     */
    @Volatile var windingDown: Job? = null

    companion object {
        /** The app's one instance (a process has one set of engines). */
        val APP = StoppedRuns()
        const val ABANDONED_MAX = 64
    }
}
