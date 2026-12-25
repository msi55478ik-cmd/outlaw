package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.tools.ApprovalKind

/** Where a tool acts. [guestWorkspace] is the project path inside the PRoot Linux; [hostWorkspace] the same on Android. */
data class ToolContext(
    val runId: String,
    val projectId: String,
    val projectSlug: String,
    val hostWorkspace: java.io.File,
    val guestWorkspace: String,
)

/**
 * What one executed call produced. [content] goes back to the model (cut to LoopLimits.maxToolOutputChars by the
 * loop); [summary] is the one line the chat shows; [changedPaths] feed FilesChanged and the checkpoint (H5/H6).
 * Named ToolOutcome, not ToolResult, because com.jarves.mh.tools.ToolResult already means "repository result".
 */
data class ToolOutcome(
    val content: String,
    val summary: String,
    val isError: Boolean = false,
    val changedPaths: List<String> = emptyList(),
    /** Images the tool produced (screenshot, app test, browser); they go back in ToolReply.imagePaths. */
    val imagePaths: List<String> = emptyList(),
)

/** What the approval card shows for a call, built by the tool before it runs (diff computed, nothing written). */
data class ApprovalPreview(
    val kind: ApprovalKind,
    val summary: String,
    val commandOrPath: String,
    val diffPreview: String? = null,
    /** False for compound/destructive commands and deletes: the card hides « Toujours autoriser ». */
    val canAlwaysAllow: Boolean = true,
)

/**
 * One native tool (H3). [preview] must not change anything; [run] is called only after the gate cleared the call.
 * [run] never throws for an ordinary failure (it returns isError = true); a throw is turned into an error outcome.
 */
interface Tool {
    val spec: ToolSpec
    suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview
    suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome
}

/**
 * The tools of one run, by name. Unknown names are answered as an error to the model, never executed.
 * An interface (contract v2) so tools-on-demand (item 53) can offer a different set per step: the loop reads [specs]
 * once per step, and [get] resolves a name only if it is offered NOW (a call to a tool no longer offered is unknown).
 */
interface ToolRegistry {
    val specs: List<ToolSpec>

    operator fun get(name: String): Tool?

    companion object {
        /** The fixed registry (what `ToolRegistry(tools)` built before v2; call sites are unchanged). */
        operator fun invoke(tools: List<Tool>): ToolRegistry = StaticToolRegistry(tools)
    }
}

class StaticToolRegistry(tools: List<Tool>) : ToolRegistry {
    private val byName: Map<String, Tool> = tools.associateBy { it.spec.name }

    init {
        require(byName.size == tools.size) { "Duplicate tool name" }
    }

    override val specs: List<ToolSpec> get() = byName.values.map { it.spec }

    override operator fun get(name: String): Tool? = byName[name]
}
