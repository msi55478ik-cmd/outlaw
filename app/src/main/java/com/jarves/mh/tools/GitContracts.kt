package com.jarves.mh.tools

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Porcelain status of one path. */
enum class GitFileStatus { MODIFIED, ADDED, DELETED, RENAMED, UNTRACKED, CONFLICTED }

/**
 * One changed path. A path modified both in the index and the work tree appears twice, once with
 * [staged] = true and once with false, as `git status` shows it.
 */
data class GitFileChange(
    val path: String,
    val status: GitFileStatus,
    val staged: Boolean,
    val oldPath: String? = null,
    val additions: Int? = null,
    val deletions: Int? = null,
)

/**
 * Working-tree state of the project's repository.
 *
 * @property branch current branch, or null when HEAD is detached ([detachedAt] then holds the short hash).
 * @property upstream e.g. "origin/main", or null when the branch tracks nothing.
 * @property hasRemote false when `git remote` is empty (pull/push then fail with GIT_NO_REMOTE).
 * @property conflicted true while a merge/rebase is stopped on conflicts.
 */
data class GitStatus(
    val branch: String?,
    val upstream: String? = null,
    val ahead: Int = 0,
    val behind: Int = 0,
    val files: List<GitFileChange> = emptyList(),
    val hasRemote: Boolean = true,
    val detachedAt: String? = null,
    val conflicted: Boolean = false,
) {
    val staged: List<GitFileChange> get() = files.filter { it.staged }
    val unstaged: List<GitFileChange> get() = files.filter { !it.staged }
    val clean: Boolean get() = files.isEmpty()
}

/**
 * One history entry. [timeMillis] is the author date; the UI words it relatively ("il y a 2 h") in the
 * user's language, so the backend does not format it.
 */
data class GitCommit(
    val hash: String,
    val subject: String,
    val author: String,
    val timeMillis: Long,
) {
    val shortHash: String get() = hash.take(7)
}

data class GitBranch(val name: String, val current: Boolean, val remote: Boolean = false)

/** Pull or push. */
enum class GitSyncOp { PULL, PUSH }

/** Streamed progress of a pull/push; ends with exactly one [Done] or [Failed]. */
sealed interface GitSyncEvent {
    /** [percent] is null while git reports no percentage (e.g. "Connexion…"). */
    data class Progress(val op: GitSyncOp, val phase: String, val percent: Int? = null) : GitSyncEvent
    data class Done(val op: GitSyncOp, val status: GitStatus) : GitSyncEvent
    data class Failed(val op: GitSyncOp, val error: ToolError) : GitSyncEvent
}

/** The Git panel's whole state. */
data class GitPanelState(
    val loading: Boolean = false,
    val status: GitStatus? = null,
    val history: List<GitCommit> = emptyList(),
    /** Last pull/push progress while one runs; null when idle. */
    val sync: GitSyncEvent.Progress? = null,
    /** Last failure (status, commit or sync) until the user dismisses it or retries. */
    val error: ToolError? = null,
)

/**
 * Backend for the Git panel of one project. [state] is updated by every call; the UI never parses
 * git output. Errors map to GIT_NO_REMOTE, AUTH_REQUIRED, GIT_CONFLICT, GIT_REJECTED, NETWORK,
 * GIT_NOTHING_TO_COMMIT, GIT_NOT_A_REPO or OTHER.
 */
interface GitRepository {
    val state: StateFlow<GitPanelState>

    suspend fun status(): ToolResult<GitStatus>

    /** Unified diff of one path (index vs HEAD when [staged], else work tree vs index). */
    suspend fun diff(path: String, staged: Boolean): ToolResult<String>

    suspend fun stage(paths: List<String>): ToolResult<GitStatus>
    suspend fun unstage(paths: List<String>): ToolResult<GitStatus>

    /** Commits the index; [message] is already trimmed and non-empty. */
    suspend fun commit(message: String): ToolResult<GitCommit>

    suspend fun log(limit: Int = 30): ToolResult<List<GitCommit>>
    suspend fun branches(): ToolResult<List<GitBranch>>
    suspend fun checkout(branch: String): ToolResult<GitStatus>

    /** Cold flows: collecting starts the operation; cancelling the collector aborts it. */
    fun pull(): Flow<GitSyncEvent>
    fun push(): Flow<GitSyncEvent>

    /** Clears [GitPanelState.error]. */
    fun dismissError()
}
