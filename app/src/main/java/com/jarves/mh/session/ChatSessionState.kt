package com.jarves.mh.session

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.ui.HarnessState
import com.jarves.mh.ui.QueuedFollowUp
import com.jarves.mh.ui.welcomeChatMessage

/**
 * Everything ONE chat shows and owns (0.4 L5): its transcript, the turn in progress, its queue,
 * its verify/summary/review state. Held by that chat's [ChatSession]; the screen reads the open
 * chat's copy as `AppUiState.chat`. Moved out of AppUiState, which keeps app-wide state only.
 */
data class ChatSessionState(
    /** The project and chat this state belongs to (fixed for a session; null only in the empty placeholder). */
    val project: Project? = null,
    val chatId: String? = null,
    /** The agent the chat's turns run with (the app's selected agent, fixed when a turn starts). */
    val agentKind: AgentKind = AgentKind.CLAUDE_CODE,
    val messages: List<ChatMessage> = listOf(
        welcomeChatMessage(),
    ),
    val pendingAttachments: List<ChatAttachment> = emptyList(),
    val pendingApproval: ToolRequest? = null,
    val activity: List<ActivityItem> = emptyList(),
    val liveProcess: List<ActivityItem> = emptyList(),
    val liveThinking: Boolean = false,
    val activeThinkingBlockId: Long? = null,
    val taskStartedAtMillis: Long? = null,
    val taskFinishedAtMillis: Long? = null,
    val workSegmentStartedAtMillis: Long? = null,
    val currentTaskRequest: String? = null,
    val isRunning: Boolean = false,
    val queuedFollowUps: List<QueuedFollowUp> = emptyList(),
    val activeSessionId: String? = null,
    /** Valider: a command has been waiting ~45 s with no output, perhaps for a consent agy cannot ask here. */
    val reviewStalled: Boolean = false,
    /** beta2: an Antigravity turn dropped on the network; Outlaw waits for the line and resumes by itself. */
    val networkResuming: Boolean = false,
    /** beta2 « @ »: other agent sessions the person mentioned in the message being typed (a reference for the engine). */
    val pendingSessionRefs: List<com.jarves.mh.ui.mention.SessionEntry> = emptyList(),
    /** The command being run right now, for the live "Verifying…" row. */
    val verifyRunning: String? = null,
    /** "Résumer et continuer" and the reviewer pass (0.3, ChatHarness). */
    val harness: HarnessState = HarnessState(),
    /** Reasoning streamed during the current work segment (agy thinking_delta). */
    val liveThinkingText: String = "",
    /** 1.0 memory (0.4 L8): messages of this chat still on disk only (older than [messages]). */
    val olderCount: Int = 0,
    /** True once older messages were paged back in; the next turn start trims them out again. */
    val pagedIn: Boolean = false,
    /** H8: the native harness's live todo list (« outlaw.todo »), suggested replies and end-of-run recap. */
    val uxTodo: List<com.jarves.mh.outlaw.ux.TodoItem> = emptyList(),
    val uxSuggestions: List<String> = emptyList(),
    val uxRecap: String? = null,
    /**
     * F5 (AUDIT A P0 #2): the last « Restaurer ici » of this chat, until the next message or « Annuler la restauration ».
     * Null = nothing to undo.
     */
    val restoreUndo: RestoreUndo? = null,
)

/** A restore that can be undone: [safetyId] is the « Before restore » snapshot, [count] the files the restore changed. */
data class RestoreUndo(val safetyId: String, val count: Int)
