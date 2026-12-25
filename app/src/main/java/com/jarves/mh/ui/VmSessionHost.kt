package com.jarves.mh.ui

import kotlinx.coroutines.flow.first
import android.app.Application
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.runtime.CheckpointStore
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.session.ChatSession
import com.jarves.mh.session.ChatSessionHost
import com.jarves.mh.session.SessionManagerHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import java.io.File

/**
 * The app side of every [ChatSession] (0.4 L5): settings, runtimes, files, network, strings and
 * the chat list, reached through [MainViewModel]. Also the [com.jarves.mh.session.ChatSessionManager]'s
 * storage for the send queue.
 */
internal class VmSessionHost(vm: MainViewModel) : VmPart(vm), ChatSessionHost, SessionManagerHooks {
    /** B4.4 D: every engine learns the outlaw-ui format in a chat's first message. */
    override fun conversationNote(): String? = com.jarves.mh.outlaw.smartui.SmartUi.NOTE

    // C8: a failed write (disk full) no longer kills the app; the chat shows a sticky banner until a write works again.
    private val transcriptWriter = TranscriptWriter(
        save = { projectId, chatId, messages -> vm.preferences.saveMessages(projectId, chatId, messages) },
        onSaved = { ok, error ->
            if (!ok) android.util.Log.w("Outlaw", "transcript not saved: ${error?.javaClass?.simpleName}")
            if (_state.value.transcriptSaveFailed == ok) _state.update { it.copy(transcriptSaveFailed = !ok) }
        },
        debounceMs = TRANSCRIPT_WRITE_DEBOUNCE_MS,
        // Code critic r2 N-S2: a deleted chat's failed snapshot is dropped, never written back as an orphan file.
        // Code critic r3 M1: a read-only look at the index (never mkdirs, never migrates), and « unknown » keeps the chat.
        exists = TranscriptWriter.listedOrUnknown { projectId, chatId -> vm.preferences.chatListed(projectId, chatId) },
        // Code critic r3 S1: the base of a direct append, read by the writer itself (the only writer of the file).
        load = { projectId, chatId -> vm.preferences.loadRecentMessages(projectId, chatId).messages },
    )

    /**
     * Code critic r3 N6 / r4 M1: a message of the person's in [projectId] is still on its way to disk (or failed), so the
     * project is not empty even though its files say so.
     */
    fun transcriptHoldsUserMessage(projectId: String): Boolean = transcriptWriter.holdsUserMessage(projectId)

    /** Code critic r4 N1: the project's chats are being deleted; nothing the writer holds for it is written any more. */
    fun forgetTranscripts(projectId: String) = transcriptWriter.forget(projectId)

    init {
        // H6a: in the RunHost's chat scope, not viewModelScope: a turn that outlives the view model keeps its transcript.
        transcriptWriter.start(vm.runHost.chatScope, Dispatchers.IO)
    }

    override fun app(): AppUiState = _state.value
    override fun str(id: Int, vararg args: Any): String = vm.str(id, *args)
    override fun plural(id: Int, count: Int, vararg args: Any): String = vm.plural(id, count, *args)
    override fun agentTitle(kind: AgentKind): String = kind.localizedTitle(getApplication())
    override fun providerTitle(kind: ProviderKind): String = kind.localizedTitle(getApplication())
    override fun toast(text: String) = _state.update { it.copy(toastMessage = text) }
    override fun french() = AppStrings.context(getApplication()).resources.configuration.locales[0].language == "fr"

    override fun runtime(): RuntimeBridge = vm.activeRuntime()
    override fun activeProcessId(): Int? = vm.antigravityRuntime.activeProcessId()
    override fun awaitingApproval(project: Project): Boolean = vm.toolBackends.awaitingApproval(project)
    // Critic 5 m11: fails closed, like the approval guard below (checkProjectTrust asks on an error).
    override suspend fun projectTrustNeeded(project: Project): Boolean =
        runCatching { vm.toolBackends.checkProjectTrust(project) != null }.getOrDefault(true)
    // 0.4.3: fails closed too: an error here refuses the Claude turn.
    override suspend fun claudeApprovalProblem(project: Project): String? =
        runCatching { vm.toolBackends.checkClaudeApprovals() }.getOrElse { it.message ?: "approval broker check failed" }
    override suspend fun approvalGuardProblem(project: Project): String? =
        runCatching { vm.toolBackends.checkApprovalGuard(project) }.getOrElse { it.message ?: "approval guard check failed" }
    override suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String {
        val s = _state.value
        // RV-H8b MUST 1: on the native « Outlaw » engine the side call (the /compact summary) runs on its own key, not agy.
        return routeSideQuery(
            s.agentKind,
            outlaw = { vm.outlaw.sideQuery(project.id, prompt) },
            agy = {
                val (model, effort) = com.jarves.mh.runtime.AgyEffort.sideCall(s.antigravityModel, s.antigravityEffort, effortCap, s.antigravityModels)
                vm.antigravityRuntime.sideQuery(project.id, project.slug, prompt, null, modelOverride = model, effortOverride = effort).text
            },
        )
    }
    override fun onSignInProblem() = vm.loadAntigravityModels(silent = true)
    override fun onAccountNotEligible(raw: String) = vm.noteAccountNotEligible(raw)
    override fun onAccountWorks() = vm.noteAccountWorks()
    override fun logDiagnostics(what: String) {
        com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "task", what)
    }
    override fun rotateApiKey(providerKind: String, failed: MutableSet<String>): Pair<String, String>? {
        val credentials = vm.vault.credentials(providerKind)
        val active = credentials.firstOrNull { it.isActive } ?: return null
        failed += active.id
        val next = credentials.firstOrNull { it.id !in failed } ?: return null
        if (!vm.vault.activate(providerKind, next.id)) return null
        _state.update { it.copy(activeApiKeyName = next.name) }
        return active.name to next.name
    }

    override fun online(): Boolean = vm.reachability.online.value
    override fun recheckNetwork() = vm.reachability.recheck()
    override fun noteTraffic() = vm.reachability.noteTraffic()
    override fun freshAgentConnection(reason: String) {
        runCatching { vm.antigravityRuntime.restartForFreshConnection(reason) }
    }

    override suspend fun awaitNetwork(timeoutMs: Long): Boolean {
        vm.reachability.recheck()
        // Android's validated flag (ConnectivityManager callback) AND the monitor's real 204 probe / traffic.
        return kotlinx.coroutines.withTimeoutOrNull(timeoutMs) {
            kotlinx.coroutines.flow.combine(vm.reachability.validatedState, vm.reachability.online) { v, o -> v && o }
                .first { it }
        } ?: false
    }

    override fun holdForResume(key: String, agent: AgentKind, waitingNetwork: Boolean) =
        com.jarves.mh.runtime.RuntimeExecutionService.hold(
            getApplication(), key, com.jarves.mh.runtime.RuntimeExecutionService.agentName(agent), waitingNetwork,
        )
    override fun releaseResumeHold(key: String) = com.jarves.mh.runtime.RuntimeExecutionService.release(getApplication(), key)

    override fun saveTranscript(projectId: String, chatId: String, messages: List<ChatMessage>) {
        transcriptWriter.offer(projectId, chatId, messages)
    }
    override fun appendToSavedChat(projectId: String, chatId: String, message: ChatMessage) {
        // Code critic r3 S1: through the transcript writer, in order after every snapshot of the chat; a full disk keeps
        // it pending (banner up) instead of crashing (C8) or racing the writer's own saves.
        transcriptWriter.append(projectId, chatId, message)
    }
    override fun conversationId(projectId: String, chatId: String) =
        vm.preferences.loadAgentConversation(AgentKind.ANTIGRAVITY, projectId, chatId)
    override fun saveConversationId(projectId: String, chatId: String, id: String?) =
        vm.preferences.saveAgentConversation(AgentKind.ANTIGRAVITY, projectId, chatId, id)
    override fun contextTokens(projectId: String, chatId: String) = vm.preferences.chatContextTokens(projectId, chatId)
    override fun saveContextTokens(projectId: String, chatId: String, tokens: Long?) = vm.preferences.saveChatContextTokens(projectId, chatId, tokens)
    override fun compactSnooze(projectId: String, chatId: String) = vm.preferences.compactSnooze(projectId, chatId)
    override fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?) = vm.preferences.saveCompactSnooze(projectId, chatId, turns)
    override fun saveProjectSettings(autoReview: Boolean) = vm.setProjectAutoReview(autoReview)

    override fun workspaceRoot(project: Project): File = vm.projectWorkspaceRoot(project)
    override fun guestRoot(project: Project): String = vm.projectGuestRoot(project)
    override fun checkpointStore(project: Project) =
        CheckpointStore(File(getApplication<Application>().filesDir, "turn-checkpoints/${project.id}"))

    /** Runs [command] in the project inside the Linux guest; (exit code, output tail, timed out). */
    override suspend fun runVerifyCommand(project: Project, command: String): Triple<Int, String, Boolean> = vm.runVerifyCommand(project, command)

    override fun noteDetectedVerifyCommand(projectId: String, command: String) =
        _state.update { if (it.activeProject?.id == projectId && it.detectedVerifyCommand == null) it.copy(detectedVerifyCommand = command) else it }
    override fun projectFilesChanged(projectId: String, paths: List<String>) {
        if (paths.isNotEmpty()) vm.files.invalidateFolderMetadata(projectId, paths)
        vm.refreshProjectFiles()
    }
    override fun touchProject(projectId: String) = vm.touchProject(projectId)
    override fun previewStarted(url: String) = _state.update {
        // 0.2 item 1: a new address opens the Aperçu by itself (WorkspaceScreen watches previewOpenSeq).
        val fresh = !it.previewReady || it.previewUrl != url
        it.copy(previewReady = true, previewUrl = url, previewOpenSeq = if (fresh) it.previewOpenSeq + 1 else it.previewOpenSeq)
    }
    override fun previewFilesChanged() = _state.update { if (it.previewReady) it.copy(previewReloadSeq = it.previewReloadSeq + 1) else it }

    override fun titleChatFromPrompt(projectId: String, chatId: String, prompt: String) {
        if (_state.value.activeProject?.id != projectId) return
        val now = System.currentTimeMillis()
        // OUTLAW 0.2.2 E: a greeting never names the chat; the first real request does (3–6 words), and it also retitles
        // a chat an earlier version named after a greeting.
        val title = com.jarves.mh.harness.SmartTitles.fromPrompt(prompt)
        _state.update { current ->
            val chats = current.projectChats.map { chat ->
                if (chat.id == chatId) {
                    val greetingTitled = chat.titleSource == com.jarves.mh.model.ChatTitleSource.PROMPT && com.jarves.mh.harness.SmartTitles.isGreeting(chat.title)
                    val fresh = title != null && (chat.titleSource == com.jarves.mh.model.ChatTitleSource.DEFAULT || greetingTitled)
                    chat.copy(
                        title = if (fresh) title!! else chat.title,
                        titleSource = if (fresh) com.jarves.mh.model.ChatTitleSource.PROMPT else chat.titleSource,
                        updatedAtMillis = now,
                    )
                } else chat
            }.sortedByDescending { it.updatedAtMillis }
            current.copy(projectChats = chats)
        }
        saveChatList(projectId, _state.value.projectChats)
    }
    override fun chatNeedsTitle(projectId: String, chatId: String) =
        _state.value.projectChats.firstOrNull { it.id == chatId }?.titleSource == com.jarves.mh.model.ChatTitleSource.PROMPT
    override fun saveGeneratedTitle(projectId: String, chatId: String, title: String) {
        val current = _state.value
        if (current.activeProject?.id != projectId) return
        val chats = current.projectChats.map { chat ->
            if (chat.id == chatId && chat.titleSource == com.jarves.mh.model.ChatTitleSource.PROMPT) {
                chat.copy(title = title, titleSource = com.jarves.mh.model.ChatTitleSource.GENERATED)
            } else chat
        }
        if (chats == current.projectChats) return
        _state.update { it.copy(projectChats = chats) }
        saveChatList(projectId, chats)
    }

    /**
     * Code critic r7 M1: every send (and a generated title after a turn) rewrites the chat list. On a full disk that
     * write threw on the main thread and crashed the app before the person's message reached the session. The new
     * title and order stay in the app's state; the next list save that works writes them. The chats are already in
     * the index, so the transcript writer's « is this chat still listed? » answer is unchanged.
     */
    private fun saveChatList(projectId: String, chats: List<com.jarves.mh.model.ProjectChat>) {
        try {
            vm.preferences.saveProjectChats(projectId, chats)
        } catch (e: java.io.IOException) {
            android.util.Log.w("Outlaw", "chat list not saved: ${e.javaClass.simpleName}")
            // Code critic r8 N3: no TranscriptEvents.saved here on purpose: nothing was saved, so the mission index keeps
            // the title it has; the next list save that works refreshes it.
        }
    }
    override fun autoTitlesAllowed(): Boolean = runCatching {
        val cm = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
        cm != null && !cm.isActiveNetworkMetered
    }.getOrDefault(false)

    override fun send(session: ChatSession, prompt: String) { vm.sendIn(session, prompt) }
    override fun stop(session: ChatSession) = vm.stopIn(session)
    override fun enqueue(item: QueuedFollowUp) = vm.sessions.enqueue(item)
    override fun routineHoldsEngine(): Boolean = vm.sessions.routineHoldsEngine()
    override fun deferStart(projectId: String, chatId: String, start: () -> Unit) {
        vm.sessions.deferStart(projectId, chatId, start)
        // CRITIC_F5_R3 SHOULD-R3-3: a « Reprendre » tapped during a routine says it waits, like a send does.
        _state.update { it.copy(toastMessage = str(R.string.f5_chat_engine_busy)) }
    }
    override fun turnStarted(session: ChatSession) {
        vm.sessions.onTurnStarted(session)
        vm.onTurnStarted(session)
    }
    override fun turnEnded(session: ChatSession, completed: Boolean) {
        vm.sessions.onTurnEnded(session)
        vm.onTurnEnded(session, completed)
        vm.toolBackends.runEnded(session.project)
    }

    // SessionManagerHooks
    /** The recent part only (1.0 memory, 0.4 L8); older messages are paged in by the session. */
    override fun loadMessages(projectId: String, chatId: String): List<ChatMessage> {
        // Code critic r5 S2: the chat's newest snapshot is not on disk yet (debounce, full disk): the file is stale, and a
        // session opened on it would overwrite the person's unsaved messages with its next snapshot. Start from it.
        // Code critic r6 N2: without the archived prefix it may carry (paged-in messages), so the session starts with
        // exactly the recent part the file will hold and « Messages précédents » pages in what is really older.
        transcriptWriter.pendingTranscript(projectId, chatId)?.let { return vm.preferences.withoutArchived(projectId, chatId, it) }
        // Code critic r5 S1(b): the writer is asked BEFORE the file is read. A save landing between the two reads is then
        // in the file (read after it) or still in this list (read before it), never in neither.
        val appended = transcriptWriter.pendingAppends(projectId, chatId)
        val loaded = vm.preferences.loadRecentMessages(projectId, chatId).messages
        // C9: the chat file could not be read (set aside as .corrupt-…): say so once.
        if (vm.preferences.takeDamagedNotice(projectId, chatId)) toast(str(R.string.rob_chat_damaged))
        // Code critic r4 S1: a card appended to this chat and not on disk yet (debounce, full disk) is shown and kept: the
        // session's next snapshot carries it, and the writer's id check does not add it twice.
        val pending = appended.filter { a -> loaded.none { it.id == a.id } }
        return if (pending.isEmpty()) loaded else loaded + pending
    }
    override fun olderMessageCount(projectId: String, chatId: String): Int = vm.preferences.archivedCount(projectId, chatId)
    override fun loadOlderMessages(projectId: String, chatId: String, endExclusive: Int, limit: Int): List<ChatMessage> =
        vm.preferences.loadArchivedPage(projectId, chatId, endExclusive, limit)
    override fun archiveMessages(projectId: String, chatId: String, messages: List<ChatMessage>) =
        vm.preferences.archiveMessages(projectId, chatId, messages)
    override fun capToolOutputs(projectId: String, chatId: String, messages: List<ChatMessage>): List<ChatMessage> =
        vm.preferences.capToolOutputs(projectId, chatId, messages)
    override fun loadQueue(): String? = vm.preferences.queuedSends
    override fun saveQueue(encoded: String) {
        vm.preferences.queuedSends = encoded
    }
    override fun externalBusy(): Boolean = _state.value.let { it.androidBuildRunning || it.projectTerminalRunning }
    override fun chatTitle(projectId: String, chatId: String): String? =
        _state.value.projectChats.firstOrNull { it.id == chatId }?.title
    override fun chatDeleted(projectId: String, chatId: String): Boolean = vm.isMissionDeleted(chatId)
    override fun sentInBackground(chatTitle: String) = toast(str(R.string.l5_sent_in_other_chat, chatTitle))
    override fun sessionsChanged() = vm.onSessionsChanged()
    override fun useEngine(engine: TurnEngine?): Boolean = vm.useTurnEngine(engine)

    private companion object {
        const val TRANSCRIPT_WRITE_DEBOUNCE_MS = 500L
    }
}

/** PB1-12 (RV-H8c S2): which engine writes a side call (the /compact summary): the native « Outlaw » engine on its own key, else agy. */
internal suspend fun routeSideQuery(kind: AgentKind, outlaw: suspend () -> String, agy: suspend () -> String): String =
    if (kind == AgentKind.OUTLAW) outlaw() else agy()
