package com.jarves.mh.ui

import com.jarves.mh.harness.forPerson
import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.harness.CompactionTurn
import com.jarves.mh.harness.ContextCompaction
import com.jarves.mh.harness.ContextSummary
import com.jarves.mh.harness.HistoryPreamble
import com.jarves.mh.harness.ReviewFileDiff
import com.jarves.mh.harness.TurnReviewer
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.DiffLineType
import com.jarves.mh.model.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import com.jarves.mh.outlaw.context.IdleCompactionPolicy
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the chat shows of the 0.3 summary and reviewer passes (part of ChatSessionState). */
data class HarnessState(
    /** A "Résumer et continuer" call is running for [chatId]. */
    val compacting: Boolean = false,
    /** The diff card whose turn is being reviewed right now. */
    val reviewingMessageId: String? = null,
    /** The last review that failed: diff card id and the reason, shown on that card. */
    val reviewError: Pair<String, String>? = null,
    /** agy's own words behind [reviewError], for "Copier le journal" only (R2-M4). */
    val reviewErrorRaw: String? = null,
    /** Per project, off by default: review every turn that changed files on its own. */
    val autoReview: Boolean = false,
    /** The chat the two values below belong to. */
    val chatId: String? = null,
    /** agy's last reported context size in this chat's current conversation. */
    val contextTokens: Long? = null,
    /** Turn count at the last "Plus tard" on the summary suggestion. */
    val snoozedAtTurns: Int? = null,
    /** "Relancer en Auto" was tapped: what a rerun would undo, shown in a confirm dialog (N-M1). */
    val rerunPreview: RerunPreview? = null,
)

/** N-M5: side calls never inherit the chat's effort (Max on a long context costs minutes and quota). */
internal const val SIDE_EFFORT_SUMMARY = "medium"

/** 0.2.1 /btw: how long a side question waits for the running step to end. */
internal const val BTW_WAIT_MILLIS = 15L * 60 * 1000
internal const val SIDE_EFFORT_REVIEW = "medium"
internal const val SIDE_EFFORT_TITLE = "low"

/** The files the stalled turn changed so far (they go back), and whether a restore point exists. */
data class RerunPreview(val files: List<String>, val hasCheckpoint: Boolean)

/** The chat's buttons for the summary and reviewer passes; the view model implements them. */
internal interface ChatHarnessActions {
    fun compact()

    /**
     * 0.2.1 /btw (Antigravity's side question): answers [question] in a read-only side call fed the conversation so far,
     * without stopping the work (one Antigravity at a time: it starts as soon as the running step ends) and outside the
     * history — [onAnswer] gets the text, or null when no answer came.
     */
    fun btw(question: String, onAnswer: (String?) -> Unit) = onAnswer(null)
    fun cancelCompaction()
    fun undoCompaction()
    fun snoozeCompactHint()
    fun review(messageId: String)
    fun cancelReview()
    fun fixFromReview(messageId: String)
    fun setAutoReview(enabled: Boolean)
    fun reviewAll(messageId: String) = review(messageId)

    /** The "Relancer en Auto" confirm dialog (the view model overrides these). */
    fun confirmRerunInAuto() {}
    fun cancelRerunInAuto() {}
}

/** What the harness needs from the app. */
internal interface HarnessHost {
    fun french(): Boolean
    fun canUseAgy(): Boolean
    /**
     * RV-H8b MUST 1: « Résumer et continuer » (and /compact) can run: Antigravity signed in, or the native « Outlaw »
     * engine (its summary is a side call on the person's own key — [sideQuery] routes it). Default: Antigravity only.
     */
    fun canCompact(): Boolean = canUseAgy()
    /**
     * F5 (AUDIT A P0 #3): « Relire » can run — the same side call as [canCompact] (Antigravity signed in, or the native
     * « Outlaw » engine). A tap it cannot serve says why ([reviewUnavailable]) instead of doing nothing.
     */
    fun canReview(): Boolean = canCompact()
    fun reviewUnavailable(): String = ""
    /** F5: every file of the card was put back, so there is nothing to read. */
    fun reviewNothing(): String = ""
    fun conversationId(projectId: String, chatId: String): String?
    fun saveConversationId(projectId: String, chatId: String, id: String?)
    /**
     * One read-only agy call beside the chat, always in a NEW conversation (never written into the
     * chat's own one: N-M5), at no more than [effortCap] whatever effort the chat uses.
     */
    suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String
    fun persistMessages()
    fun contextTokens(projectId: String, chatId: String): Long?
    fun saveContextTokens(projectId: String, chatId: String, tokens: Long?)
    fun compactSnooze(projectId: String, chatId: String): Int?
    fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?)
    fun saveProjectSettings()
    fun send(prompt: String)
    fun toast(text: String)

    /** Minor 3: true while [chatId]'s title is still the first message cut (not generated, not default). */
    fun chatNeedsTitle(projectId: String, chatId: String): Boolean = false

    /**
     * Minor 10: a generated title costs a cold agy start and a model call. Only on an unmetered
     * network (Wi-Fi); on mobile data the first-prompt title stays.
     */
    fun autoTitlesAllowed(): Boolean = true

    /** Saves a generated title, unless the title changed meanwhile (the view model checks). */
    fun saveGeneratedTitle(projectId: String, chatId: String, title: String) {}
    /** IDEAS-1b (1): the phone's conditions for « compaction au repos »; null = no idle compaction (tests, other hosts). */
    fun deviceConditions(): kotlinx.coroutines.flow.StateFlow<com.jarves.mh.outlaw.run.DeviceConditions>? = null
    fun idleCompactionEnabled(): Boolean = false
    /** The one-line notice after an idle compaction (« Conversation compactée au repos (Wi-Fi ou en charge) »). */
    fun idleCompactedNotice(): String = ""
    fun summaryFailed(reason: String): String

    /** PB1-5: why /compact did nothing while a run (or a summary / review) is going, in the person's language. */
    fun compactBusy(): String = com.jarves.mh.outlaw.ux.EngineTexts.current.compactBusy

    /** R2-M2: a side call's failure in the person's language (never agy's English sentence). */
    fun failureText(e: Throwable): String = e.message.orEmpty()
    suspend fun fileDiff(messageId: String, path: String): List<com.jarves.mh.model.DiffLine>
}

/** What "Copier le journal" carries for a failed side call: agy's sentence and its own words. */
internal fun sideFailureLog(e: Throwable): String = com.jarves.mh.runtime.agyFailureOf(e)
    .let { listOf(it.message, it.raw).filter(String::isNotBlank).distinct().joinToString("\n") }
    .take(4_000)

/** "Résumer et continuer" is offered: agy signed in, idle, and a person turn since the last summary. */
internal fun AppUiState.canCompact(): Boolean =
    agentKind == com.jarves.mh.model.AgentKind.ANTIGRAVITY &&
        agyReady &&
        !isRunning && verifyRunning == null && !harness.compacting && harness.reviewingMessageId == null &&
        com.jarves.mh.harness.CompactionAdvisor.measure(messages.compactionTurns()).turns > 0

/** F5 (AUDIT A P0 #3): « Relire » runs on the same side call as the summary: Antigravity signed in, or Outlaw. */
internal fun AppUiState.canReview(): Boolean =
    (agentKind == com.jarves.mh.model.AgentKind.ANTIGRAVITY && agyReady) || agentKind == com.jarves.mh.model.AgentKind.OUTLAW

/** Messages as the pure compaction logic sees them. */
internal fun List<ChatMessage>.compactionTurns(): List<CompactionTurn> = map { m ->
    CompactionTurn(
        fromUser = m.fromUser,
        text = m.text,
        extraChars = m.workItems.sumOf { (it.output?.length ?: 0) + it.detail.length } + m.thinking.length,
        summary = m.contextSummary != null,
        system = m.welcome || m.auto || m.verify != null || m.changes != null,
    )
}

/**
 * The preamble for a turn that starts a new agy conversation: the latest summary and what came
 * after it when the chat has one, else the compact history (Edit/Retry, B1).
 */
internal fun freshConversationPreamble(kept: List<ChatMessage>): String? =
    ContextCompaction.preamble(kept.compactionTurns())
        ?: HistoryPreamble.build(
            kept.filter { !it.welcome && !it.auto && it.verify == null && it.changes == null }
                .map { HistoryPreamble.Turn(it.fromUser, it.text) },
        )

/**
 * "Résumer et continuer" and the reviewer pass (0.3), next to the turn machinery: each is one
 * read-only agy call (plan mode) that never runs while a turn runs and is cancelled the moment the
 * person sends, switches chat or leaves the project. Results live in the chat's messages, so they
 * survive process death.
 */
internal class ChatHarness(
    private val state: MutableStateFlow<ChatSessionState>,
    private val scope: CoroutineScope,
    private val host: HarnessHost,
    private val clock: () -> Long = System::currentTimeMillis,
    /** IDEAS-1b (1): the wait before the idle policy is first asked (tests shorten it; the policy still checks [clock]). */
    private val idleDelayMs: Long = IdleCompactionPolicy.IDLE_MS,
) : ChatHarnessActions {
    private var compactJob: Job? = null
    private var reviewJob: Job? = null
    private var autoReviewJob: Job? = null
    private var idleJob: Job? = null

    private fun busy(s: ChatSessionState) = s.isRunning || s.verifyRunning != null || s.harness.compacting || s.harness.reviewingMessageId != null

    /** Reloads the per-chat values (tokens, snooze) after the active chat changed. */
    fun onChatChanged() {
        cancelAll()
        titleAttempts = 0
        val s = state.value
        val projectId = s.project?.id
        val chatId = s.chatId
        state.update {
            it.copy(
                harness = it.harness.copy(
                    chatId = chatId,
                    contextTokens = if (projectId != null && chatId != null) host.contextTokens(projectId, chatId) else null,
                    snoozedAtTurns = if (projectId != null && chatId != null) host.compactSnooze(projectId, chatId) else null,
                    compacting = false,
                    reviewingMessageId = null,
                ),
            )
        }
    }

    /** agy reported its context size after a turn of the active chat. */
    fun onUsage(projectId: String, tokens: Long) {
        val s = state.value
        val chatId = s.chatId ?: return
        if (s.project?.id != projectId) return
        host.saveContextTokens(projectId, chatId, tokens)
        state.update { it.copy(harness = it.harness.copy(chatId = chatId, contextTokens = tokens)) }
        scheduleIdleCompaction()
    }

    /**
     * IDEAS-1b (1) « compaction au repos » (policy IDEAS1-c): after a turn of the active chat, wait
     * [IdleCompactionPolicy.IDLE_MS]; then compact ONLY on Wi-Fi or while charging (never on 4G on battery, offline, in
     * power-save, while busy, or when the person turned it off). While it waits for Wi-Fi/charging it re-decides on every
     * change of the phone's conditions. A turn starting, a chat switch or leaving the project cancels it (cancelAll).
     */
    internal fun scheduleIdleCompaction() {
        idleJob?.cancel()
        idleJob = null
        val conditions = host.deviceConditions() ?: return
        if (!host.idleCompactionEnabled()) return
        val s0 = state.value
        val projectId = s0.project?.id ?: return
        val chatId = s0.chatId ?: return
        val since = clock()
        idleJob = scope.launch {
            kotlinx.coroutines.delay(idleDelayMs)
            while (true) {
                val s = state.value
                if (s.project?.id != projectId || s.chatId != chatId) return@launch
                val tokens = (s.harness.contextTokens ?: 0L).coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
                val now = conditions.value
                when (IdleCompactionPolicy.decide(host.idleCompactionEnabled(), clock() - since, tokens, busy(s), now)) {
                    IdleCompactionPolicy.Verdict.COMPACT -> { startCompaction(idle = true); return@launch }
                    IdleCompactionPolicy.Verdict.WAIT_IDLE -> kotlinx.coroutines.delay((IdleCompactionPolicy.IDLE_MS - (clock() - since)).coerceAtLeast(1_000L))
                    IdleCompactionPolicy.Verdict.WAIT_WIFI_OR_CHARGING -> conditions.first { it != now }
                    IdleCompactionPolicy.Verdict.SKIP -> return@launch
                }
            }
        }
    }

    /** A turn is about to start: nothing of ours may run beside it. */
    fun onTurnStarting() = cancelAll()

    fun cancelAll() {
        idleJob?.cancel()
        idleJob = null
        titleJob?.cancel()
        titleJob = null
        autoReviewJob?.cancel()
        autoReviewJob = null
        if (compactJob?.isActive == true) cancelCompaction()
        if (reviewJob?.isActive == true) cancelReview()
    }

    // ------------------------------------------------------------------ Résumer et continuer

    override fun compact() = startCompaction(idle = false)

    override fun btw(question: String, onAnswer: (String?) -> Unit) {
        val project = state.value.project ?: return onAnswer(null)
        scope.launch {
            val idle = withTimeoutOrNull(BTW_WAIT_MILLIS) { state.first { !busy(it) } }
            if (idle == null) return@launch onAnswer(null)
            val transcript = freshConversationPreamble(idle.messages)
            val answer = runCatching { host.sideQuery(project, com.jarves.mh.ui.v021.BtwPrompt.prompt(host.french(), question, transcript), SIDE_EFFORT_TITLE) }.getOrNull()
            onAnswer(answer?.trim()?.takeIf(String::isNotEmpty))
        }
    }

    /** [idle] = IDEAS-1b (1): started by the idle timer — silent when it cannot run or fails, one notice when it worked. */
    private fun startCompaction(idle: Boolean) {
        val s = state.value
        val project = s.project ?: return
        val chatId = s.chatId ?: return
        // PB1-5 (RV-H8c S1): /compact typed while a run is going is never swallowed silently — the person is told.
        if (busy(s)) {
            if (!idle) host.toast(host.compactBusy())
            return
        }
        val turns = s.messages.compactionTurns()
        // RV-H8b MUST 1: never a silent no-op (/compact swallows the typed text): say that nothing was summarized.
        if (!host.canCompact() || turns.none { it.fromUser && !it.system }) {
            if (!idle) host.toast(host.summaryFailed(""))
            return
        }
        val oldConversation = host.conversationId(project.id, chatId)
        // N-M5: the summary runs as a side conversation fed the transcript inline; the chat's own agy
        // conversation never sees "summarize everything", so Annuler resumes it clean.
        val transcript = freshConversationPreamble(s.messages)
        val prompt = ContextCompaction.prompt(host.french(), transcript)
        val covered = com.jarves.mh.harness.CompactionAdvisor.measure(turns).turns
        state.update { it.copy(harness = it.harness.copy(compacting = true)) }
        compactJob = scope.launch {
            try {
                val answer = host.sideQuery(project, prompt, SIDE_EFFORT_SUMMARY)
                val summary = ContextCompaction.cleanSummary(answer) ?: throw IllegalStateException("")
                val now = state.value
                if (now.project?.id != project.id || now.chatId != chatId || now.isRunning) return@launch
                val message = ChatMessage(
                    fromUser = false,
                    text = summary,
                    contextSummary = ContextSummary(oldConversation, covered, clock()),
                )
                // The next turn starts a NEW agy conversation; startPrompt adds the summary preamble.
                host.saveConversationId(project.id, chatId, null)
                host.saveContextTokens(project.id, chatId, null)
                host.saveCompactSnooze(project.id, chatId, null)
                state.update {
                    it.copy(
                        messages = it.messages + message,
                        harness = it.harness.copy(compacting = false, contextTokens = null, snoozedAtTurns = null),
                    )
                }
                host.persistMessages()
                if (idle) host.idleCompactedNotice().takeIf { it.isNotBlank() }?.let(host::toast)
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.jarves.mh.outlaw.ux.BudgetParkedException) {
                // PB1-12 (RV-H8c S2): the native engine's budget parked the summary call — say so, not « résumé impossible ».
                if (!idle) host.toast(host.summaryFailed(e.message.orEmpty()))
            } catch (e: Throwable) {
                if (!idle) host.toast(host.summaryFailed(host.failureText(e)))
            } finally {
                state.update { it.copy(harness = it.harness.copy(compacting = false)) }
            }
        }
    }

    override fun cancelCompaction() {
        compactJob?.cancel()
        compactJob = null
        state.update { it.copy(harness = it.harness.copy(compacting = false)) }
    }

    /** Takes the latest summary back while no new turn followed it: the old conversation resumes. */
    override fun undoCompaction() {
        val s = state.value
        val project = s.project ?: return
        val chatId = s.chatId ?: return
        if (s.isRunning || s.harness.compacting) return
        if (!ContextCompaction.canUndo(s.messages.compactionTurns())) return
        val index = s.messages.indexOfLast { it.contextSummary != null }
        val summary = s.messages[index].contextSummary ?: return
        host.saveConversationId(project.id, chatId, summary.previousConversationId)
        // Undo is a "not now": the suggestion waits a few turns counted from NOW (minor 5), not from
        // the turns the summary covered, so it cannot pop back on the very next turn.
        val remaining = s.messages.filterIndexed { i, _ -> i != index }
        val turnsNow = com.jarves.mh.harness.CompactionAdvisor.measure(remaining.compactionTurns()).turns
        state.update { current ->
            current.copy(
                messages = current.messages.filterIndexed { i, _ -> i != index },
                harness = current.harness.copy(chatId = chatId, snoozedAtTurns = turnsNow),
            )
        }
        host.saveCompactSnooze(project.id, chatId, turnsNow)
        host.persistMessages()
    }

    override fun snoozeCompactHint() {
        val s = state.value
        val project = s.project ?: return
        val chatId = s.chatId ?: return
        val turns = com.jarves.mh.harness.CompactionAdvisor.measure(s.messages.compactionTurns()).turns
        host.saveCompactSnooze(project.id, chatId, turns)
        state.update { it.copy(harness = it.harness.copy(chatId = chatId, snoozedAtTurns = turns)) }
    }

    // ------------------------------------------------------------------ Titre

    private var titleJob: Job? = null
    private var titleAttempts = 0

    /**
     * Minor 3: after the first answer, one low-effort side call names the chat in 3-5 words. Never
     * blocks: it runs only while the chat is idle, a new turn cancels it, and on any failure the
     * prompt-cut title stays (at most 2 tries per chat per session).
     */
    private fun maybeTitle() {
        val s = state.value
        val project = s.project ?: return
        val chatId = s.chatId ?: return
        if (busy(s) || titleJob?.isActive == true) return
        if (!host.chatNeedsTitle(project.id, chatId) || !host.autoTitlesAllowed()) return
        // OUTLAW 0.2.2 E: the agent's hidden ```outlaw-title wins, once (a GENERATED title is never replaced).
        s.messages.lastOrNull { !it.fromUser && it.text.contains(com.jarves.mh.harness.SmartTitles.LANG) }
            ?.let { com.jarves.mh.harness.SmartTitles.fromFence(it.text) }
            ?.let { host.saveGeneratedTitle(project.id, chatId, it); return }
        if (!host.canUseAgy() || titleAttempts >= 2) return
        // Never from a greeting: the first real request names the chat.
        val first = s.messages.firstOrNull { it.fromUser && !it.auto && it.text.isNotBlank() && !com.jarves.mh.harness.SmartTitles.isGreeting(it.text) } ?: return
        val answer = s.messages.lastOrNull { !it.fromUser && it.text.isNotBlank() && !it.welcome } ?: return
        titleAttempts++
        titleJob = scope.launch {
            val raw = runCatching {
                withTimeoutOrNull(TITLE_TIMEOUT_MILLIS) {
                    host.sideQuery(project, com.jarves.mh.harness.ChatTitles.prompt(first.text, answer.text, host.french()), SIDE_EFFORT_TITLE)
                }
            }.getOrNull() ?: return@launch
            val title = com.jarves.mh.harness.ChatTitles.clean(raw) ?: return@launch
            host.saveGeneratedTitle(project.id, chatId, title)
        }
    }

    // ------------------------------------------------------------------ Relire

    /** After a finished turn: queue an automatic review of its diff card when the project wants one. */
    fun afterTurn(planTurn: Boolean) {
        val s = state.value
        if (!s.harness.autoReview || planTurn || !host.canReview()) {
            maybeTitle()
            return
        }
        val lastUser = s.messages.indexOfLast { it.fromUser }
        val card = s.messages.withIndex().lastOrNull { (i, m) -> i > lastUser && m.changes != null && m.review == null }?.value
            ?: run { maybeTitle(); return }
        autoReviewJob?.cancel()
        autoReviewJob = scope.launch {
            // Never beside a turn or a verify run: wait until the chat is idle (a fix turn cancels this).
            val idle = withTimeoutOrNull(AUTO_REVIEW_WAIT_MILLIS) { state.first { !busy(it) } } ?: return@launch
            if (idle.messages.any { it.id == card.id && it.review == null }) review(card.id)
        }
    }

    override fun review(messageId: String) = startReview(messageId, full = false)

    /** "Relire tout": the same pass without the default 12k-character diff budget (minor 9). */
    override fun reviewAll(messageId: String) = startReview(messageId, full = true)

    private fun startReview(messageId: String, full: Boolean) {
        val s = state.value
        val project = s.project ?: return
        if (busy(s)) return
        val index = s.messages.indexOfFirst { it.id == messageId }
        val card = s.messages.getOrNull(index)?.changes ?: return
        // F5 (AUDIT A P0 #3): never a silent tap — the card says why it cannot read the changes here.
        if (!host.canReview()) {
            state.update { it.copy(harness = it.harness.copy(reviewError = messageId to host.reviewUnavailable(), reviewErrorRaw = null)) }
            return
        }
        val request = s.messages.take(index).lastOrNull { it.fromUser }?.text
        state.update { it.copy(harness = it.harness.copy(reviewingMessageId = messageId, reviewError = null)) }
        reviewJob = scope.launch {
            try {
                // v22-dupimg (critic R1 S9): « Relire » reviews the person's files, not the app's own (cards saved before the filter).
                val files = card.forPerson().files.filter { it.decision != com.jarves.mh.harness.FileDecision.REVERTED }.map { file ->
                    val lines = if (file.binary) emptyList() else host.fileDiff(messageId, file.path).map { line ->
                        when (line.type) {
                            DiffLineType.ADDITION -> "+" + line.text
                            DiffLineType.DELETION -> "-" + line.text
                            DiffLineType.CONTEXT -> " " + line.text
                            DiffLineType.INFO -> line.text
                        }
                    }
                    ReviewFileDiff(file.path, lines, binary = file.binary, deleted = file.kind == com.jarves.mh.harness.FileChangeKind.DELETED)
                }
                if (files.isEmpty()) {
                    state.update { it.copy(harness = it.harness.copy(reviewError = messageId to host.reviewNothing(), reviewErrorRaw = null)) }
                    return@launch
                }
                val diff = TurnReviewer.unifiedDiff(files, maxChars = if (full) TurnReviewer.MAX_DIFF_CHARS else TurnReviewer.DEFAULT_DIFF_CHARS)
                val french = host.french()
                // A fresh conversation: the reviewer must not inherit the author's reasoning.
                val answer = host.sideQuery(project, TurnReviewer.prompt(diff, request, french), SIDE_EFFORT_REVIEW)
                val review = TurnReviewer.parse(answer, clock(), diff.truncated)
                state.update { current ->
                    current.copy(messages = current.messages.map { if (it.id == messageId) it.copy(review = review) else it })
                }
                host.persistMessages()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                state.update {
                    it.copy(harness = it.harness.copy(reviewError = messageId to host.failureText(e), reviewErrorRaw = sideFailureLog(e)))
                }
            } finally {
                state.update {
                    if (it.harness.reviewingMessageId == messageId) it.copy(harness = it.harness.copy(reviewingMessageId = null)) else it
                }
            }
        }
    }

    override fun cancelReview() {
        reviewJob?.cancel()
        reviewJob = null
        state.update { it.copy(harness = it.harness.copy(reviewingMessageId = null)) }
    }

    /** "Corriger": the findings become the next prompt, sent like one the person typed. */
    override fun fixFromReview(messageId: String) {
        val s = state.value
        if (s.isRunning) return
        val review = s.messages.firstOrNull { it.id == messageId }?.review ?: return
        host.send(TurnReviewer.fixPrompt(review, host.french()))
    }

    override fun setAutoReview(enabled: Boolean) {
        state.update { it.copy(harness = it.harness.copy(autoReview = enabled)) }
        host.saveProjectSettings()
    }

    companion object {
        /** An auto review waits at most this long for a verify run or fix turn to finish. */
        const val AUTO_REVIEW_WAIT_MILLIS = 10 * 60_000L
        const val TITLE_TIMEOUT_MILLIS = 90_000L
    }
}
