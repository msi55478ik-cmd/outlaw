package com.jarves.mh.tools

/**
 * Outcome of one backend operation behind the 0.4 tools UI (MCP, hooks, Git).
 *
 * Contract (lane D UI ↔ lane L backend): repositories never throw for expected failures; they return
 * [Err] with a typed [ToolError] the UI can phrase in the user's language. Unexpected exceptions may
 * still propagate and are shown as [ToolErrorKind.OTHER].
 */
sealed interface ToolResult<out T> {
    data class Ok<out T>(val value: T) : ToolResult<T>
    data class Err(val error: ToolError) : ToolResult<Nothing>
}

/** Typed failure. [message] is a short machine-side summary; [detail] is raw output for a "Détails" fold. */
data class ToolError(
    val kind: ToolErrorKind,
    val message: String = "",
    val detail: String? = null,
)

/** Every failure the tools UI knows how to explain. Backends map their own errors onto these. */
enum class ToolErrorKind {
    /** The Linux environment is not installed or not running. */
    RUNTIME_UNAVAILABLE,
    /** No internet, DNS failure, or a timeout on the network. */
    NETWORK,
    /** The operation needs credentials (token, SSH key, OAuth). */
    AUTH_REQUIRED,
    /** The command or binary to start does not exist. */
    COMMAND_NOT_FOUND,
    /** The operation did not answer in time (local, not network). */
    TIMEOUT,
    /** The input failed validation; [ToolError.message] names the field. */
    INVALID_INPUT,
    /** Git: the project has no remote configured. */
    GIT_NO_REMOTE,
    /** Git: merge/rebase conflict in the working tree. */
    GIT_CONFLICT,
    /** Git: the remote has commits the local branch lacks (push rejected, non fast-forward). */
    GIT_REJECTED,
    /** Git: commit with nothing staged. */
    GIT_NOTHING_TO_COMMIT,
    /** Git: the project directory is not a Git repository. */
    GIT_NOT_A_REPO,
    /** Anything else; show [ToolError.detail]. */
    OTHER,
}

inline fun <T> ToolResult<T>.onOk(block: (T) -> Unit): ToolResult<T> { if (this is ToolResult.Ok) block(value); return this }
fun <T> ToolResult<T>.valueOrNull(): T? = (this as? ToolResult.Ok)?.value
fun ToolResult<*>.errorOrNull(): ToolError? = (this as? ToolResult.Err)?.error
