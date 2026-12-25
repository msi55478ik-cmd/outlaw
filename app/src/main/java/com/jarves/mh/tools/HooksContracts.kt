package com.jarves.mh.tools

import kotlinx.coroutines.flow.StateFlow

/**
 * agy hook events (keys of `.agents/hooks.json`). [PRE_TOOL_USE] and [POST_TOOL_USE] are grouped by a
 * tool-name matcher; the others are flat handler lists, so [HookRule.matcher] is ignored for them.
 */
enum class HookEvent(val agyKey: String, val hasMatcher: Boolean) {
    PRE_TOOL_USE("PreToolUse", true),
    POST_TOOL_USE("PostToolUse", true),
    SESSION_START("SessionStart", false),
    PRE_INVOCATION("PreInvocation", false),
    POST_INVOCATION("PostInvocation", false),
    STOP("Stop", false),
}

/**
 * One handler in a project's `.agents/hooks.json`.
 *
 * @property matcher regex over the tool name (e.g. "run_command"); "" or "*" matches every tool.
 * @property command shell line run with `sh -c`, cwd = the `.agents/` directory.
 * @property timeoutSeconds agy's per-handler timeout (default 30); hooks are synchronous.
 * @property managed true for the rule Outlaw itself installs for approval mode; the UI shows it
 *   read-only and toggles it only through [HooksRepository.setApprovalMode].
 */
data class HookRule(
    val id: String,
    val event: HookEvent,
    val matcher: String = "",
    val command: String,
    val timeoutSeconds: Int = 30,
    val enabled: Boolean = true,
    val managed: Boolean = false,
)

/** What a pending tool call wants to do, for the approval card's icon and wording. */
enum class ApprovalKind { COMMAND, FILE_EDIT, FILE_DELETE, NETWORK, OTHER }

/**
 * A tool call held by the approval hook until the user answers in the chat.
 *
 * @property tool agy's tool name (e.g. "run_command", "write_file").
 * @property summary one human sentence from the backend (may be empty; the UI then words it from [kind]).
 * @property commandOrPath the shell command or the file path, shown in mono, left-to-right.
 * @property diffPreview unified diff for file edits, if the backend can compute it before the write.
 * @property createdAt epoch millis; the card shows how long the agent has been waiting.
 */
data class ApprovalRequest(
    val id: String,
    val tool: String,
    val kind: ApprovalKind,
    val summary: String,
    val commandOrPath: String,
    val diffPreview: String? = null,
    val createdAt: Long,
    val projectId: String? = null,
    /** FL4 minor 3: false for compound/destructive commands and deletes; the card must hide "Toujours autoriser". */
    val canAlwaysAllow: Boolean = true,
)

/** The user's answer on an approval card. [ALWAYS_ALLOW] = allow and remember for this project. */
enum class ApprovalDecision { ALLOW, DENY, ALWAYS_ALLOW }

/** The hooks screen's whole state for one project. */
data class HooksState(
    val loading: Boolean = false,
    val rules: List<HookRule> = emptyList(),
    /** "Demander avant les commandes": the managed PreToolUse hook is installed and enabled. */
    val approvalMode: Boolean = false,
    /** Commands/paths the user chose "Toujours autoriser" for, per project; shown so they can be revoked. */
    val alwaysAllowed: List<String> = emptyList(),
    /** B4.4 C: whole days left of each [alwaysAllowed] grant (a grant ends after seven days; ended ones are not listed). */
    val alwaysAllowedDaysLeft: Map<String, Int> = emptyMap(),
    val error: ToolError? = null,
    /** OUTLAW 0.2.2 B2: the project (= agent space) these grants belong to; keys the « Autorisations » history. */
    val projectKey: String? = null,
)

/**
 * Backend for hooks and approvals of the active project. [pendingApprovals] drives the inline
 * approval cards in the chat; answering one must unblock the waiting hook within a second.
 */
private val NO_LATE: StateFlow<List<ApprovalRequest>> = kotlinx.coroutines.flow.MutableStateFlow(emptyList())

interface HooksRepository {
    val state: StateFlow<HooksState>
    val pendingApprovals: StateFlow<List<ApprovalRequest>>

    /** F5 (AUDIT A P1 #24): « Autoriser » taps that came after the hook stopped waiting (the action was refused). */
    val lateApprovals: StateFlow<List<ApprovalRequest>> get() = NO_LATE

    /** Closes a « trop tard » line. */
    fun dismissLate(id: String) {}

    suspend fun addRule(rule: HookRule): ToolResult<HookRule>
    suspend fun updateRule(rule: HookRule): ToolResult<HookRule>
    suspend fun removeRule(id: String): ToolResult<Unit>

    /** Installs or removes the managed PreToolUse approval hook. */
    suspend fun setApprovalMode(enabled: Boolean): ToolResult<Unit>

    /** RV-S4 MUST-1: what « Réessayer » runs after a failed load: re-read and re-apply, never write a mode. */
    suspend fun retry(): ToolResult<Unit> = ToolResult.Ok(Unit)

    /** Lets the held tool call run; [remember] adds it to [HooksState.alwaysAllowed] for this project. */
    suspend fun approve(id: String, remember: Boolean = false): ToolResult<Unit>

    /** Refuses the held tool call; agy receives `decision: "deny"` with [reason] if given. */
    suspend fun deny(id: String, reason: String? = null): ToolResult<Unit>

    /** Removes one "Toujours autoriser" entry. */
    suspend fun forget(alwaysAllowed: String): ToolResult<Unit>
}
