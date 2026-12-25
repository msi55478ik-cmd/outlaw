package com.jarves.mh.session

import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.runtime.CheckpointStore
import com.jarves.mh.runtime.RuntimeBridge
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.QueuedFollowUp
import java.io.File

/**
 * What a [ChatSession] needs from the app around it (0.4 L5). The view model implements it for
 * real; unit tests pass a fake. Everything app-wide (settings, runtimes, files, network, the send
 * queue, strings) is reached through here, so a session never touches another chat's state.
 */
internal interface ChatSessionHost {
    /** v21: what local Stops left behind, shared by every chat (tests give each host its own). */
    val stoppedRuns: StoppedRuns get() = StoppedRuns.APP
    /** App-wide state: agent, sign-in, mode, provider, verify settings, chats of the project. */
    fun app(): AppUiState
    fun str(id: Int, vararg args: Any): String
    fun plural(id: Int, count: Int, vararg args: Any): String
    fun agentTitle(kind: com.jarves.mh.model.AgentKind): String
    fun providerTitle(kind: com.jarves.mh.model.ProviderKind): String
    fun toast(text: String)
    fun french(): Boolean

    // Runtime
    fun runtime(): RuntimeBridge
    /** PID of agy's process for the running turn (Valider watchdog), or null. */
    fun activeProcessId(): Int?
    /** A PreToolUse approval of this project waits on the person (approval mode): not a stall. */
    fun awaitingApproval(project: Project): Boolean = false
    /** R4-M4: null when an agy turn may start here; else why the approval guard could not be put back. */
    suspend fun approvalGuardProblem(project: Project): String? = null
    /** 0.4.3: null when a Claude Code turn may start (its approval broker is up); else why not. */
    suspend fun claudeApprovalProblem(project: Project): String? = null
    /** Minor 9: the project's own hooks (they run when agy starts) are not trusted yet. */
    suspend fun projectTrustNeeded(project: Project): Boolean = false
    suspend fun sideQuery(project: Project, prompt: String, effortCap: String): String
    /** agy said the account may need a new sign-in: let agy itself confirm (never sign out here). */
    fun onSignInProblem()
    /** FL5: Google refused the account (agy's whole words); the Agent screen shows the same card. Never signs out. */
    fun onAccountNotEligible(raw: String) {}
    /** FL5: an agy turn completed: Google accepts the account now (the card goes away). */
    fun onAccountWorks() {}
    fun logDiagnostics(what: String)
    /**
     * A non-agy run failed on its API key: activates the next key not in [failed] and returns
     * (old name, new name), or null when there is none.
     */
    fun rotateApiKey(providerKind: String, failed: MutableSet<String>): Pair<String, String>?

    // Network
    fun online(): Boolean
    fun recheckNetwork()
    fun noteTraffic()
    /** beta2: suspends until the network is validated again (true), or [timeoutMs] passed (false). */
    suspend fun awaitNetwork(timeoutMs: Long): Boolean = online()
    /**
     * b4h1: keeps the app's foreground service and wake lock between a dropped turn and its automatic resume (Android
     * cuts a background app's network); [releaseResumeHold] with the same key lets go.
     */
    fun holdForResume(key: String, agent: com.jarves.mh.model.AgentKind, waitingNetwork: Boolean) {}
    fun releaseResumeHold(key: String) {}

    /**
     * beta2: ends the engine's process tree so the next turn dials a fresh connection (agy kept reusing one dead HTTP/2
     * socket after the 4G / IPv6 path changed). Called before every automatic network retry and on « Reprendre »; returns
     * at once. No-op for engines that start a new process per turn.
     */
    fun freshAgentConnection(reason: String) {}

    // Persistence
    fun saveTranscript(projectId: String, chatId: String, messages: List<ChatMessage>)
    fun appendToSavedChat(projectId: String, chatId: String, message: ChatMessage)
    fun conversationId(projectId: String, chatId: String): String?
    fun saveConversationId(projectId: String, chatId: String, id: String?)
    fun contextTokens(projectId: String, chatId: String): Long?
    fun saveContextTokens(projectId: String, chatId: String, tokens: Long?)
    fun compactSnooze(projectId: String, chatId: String): Int?
    fun saveCompactSnooze(projectId: String, chatId: String, turns: Int?)
    fun saveProjectSettings(autoReview: Boolean)

    /** 1.0 memory (0.4 L8): how many older messages of the chat stay on disk only. */
    fun olderMessageCount(projectId: String, chatId: String): Int = 0
    /** Archived messages [endExclusive - limit, endExclusive), counted from the chat's first message. */
    fun loadOlderMessages(projectId: String, chatId: String, endExclusive: Int, limit: Int): List<ChatMessage> = emptyList()
    /** Moves the oldest shown messages to the archive (already archived ones are skipped). */
    fun archiveMessages(projectId: String, chatId: String, messages: List<ChatMessage>) {}
    /** Long finished tool outputs cut to their tail in memory, the whole text kept on disk. */
    fun capToolOutputs(projectId: String, chatId: String, messages: List<ChatMessage>): List<ChatMessage> = messages

    // Workspace
    fun workspaceRoot(project: Project): File
    fun guestRoot(project: Project): String
    fun checkpointStore(project: Project): CheckpointStore
    suspend fun runVerifyCommand(project: Project, command: String): Triple<Int, String, Boolean>
    fun noteDetectedVerifyCommand(projectId: String, command: String)
    /** The agent changed these files (empty = unknown): refresh the file browser. */
    fun projectFilesChanged(projectId: String, paths: List<String>)
    fun touchProject(projectId: String)
    /** The agent started a dev server (web preview tab). */
    fun previewStarted(url: String)
    /** 0.2: the agent changed project files while a preview is open (it reloads). */
    fun previewFilesChanged() {}

    // Chat list
    /** A person's prompt names a chat that still has its default title. */
    fun titleChatFromPrompt(projectId: String, chatId: String, prompt: String)
    fun chatNeedsTitle(projectId: String, chatId: String): Boolean
    fun saveGeneratedTitle(projectId: String, chatId: String, title: String)
    fun autoTitlesAllowed(): Boolean

    // The manager (queue, one run at a time, background service)
    /** "Corriger" and other harness sends: goes through the same gate as the composer. */
    fun send(session: ChatSession, prompt: String)
    /** Stop, as if the person tapped Stop in that chat (its queued messages are dropped). */
    fun stop(session: ChatSession)
    fun enqueue(item: QueuedFollowUp)

    /**
     * F5 R3 N-M3: true while a routine holds the open engine's CLI bridge. Every turn start (the composer, the verify
     * loop's fix turn, Renvoyer/Modifier, the Reprendre paths) then waits instead of opening a second session on it.
     */
    fun routineHoldsEngine(): Boolean = false

    /**
     * B4.4 D « Interface intelligente »: what every engine is taught at the start of a conversation (the app: the
     * outlaw-ui note, SmartUi.NOTE), folded into the first message's brief. Null = nothing (hosts that do not teach it).
     */
    fun conversationNote(): String? = null

    /**
     * F5 R3 N-M3: runs [start] when the routine lets the bridge go (the send queue's next drain) — unless Stop was tapped in
     * that chat or it was deleted meanwhile (CRITIC_F5_R3 MUST-R3-1).
     */
    fun deferStart(projectId: String, chatId: String, start: () -> Unit) { start() }
    fun turnStarted(session: ChatSession)
    /** A turn of [session] ended ([completed] = agy finished it; false = failed or stopped). */
    fun turnEnded(session: ChatSession, completed: Boolean)
}
