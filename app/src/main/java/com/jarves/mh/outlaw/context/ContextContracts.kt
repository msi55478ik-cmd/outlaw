package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.tool.ToolContext

/** The token budget of one model call, from the model's window minus the reserve for the answer. */
data class ContextBudget(val windowTokens: Int, val reserveTokens: Int = 8_192) {
    val usableTokens: Int get() = (windowTokens - reserveTokens).coerceAtLeast(0)
}

/**
 * What the loop sends: a system prompt (rules + map + memory) and a transcript that fits [ContextBudget].
 * With a ModelProfile, [system] is passed as the profile's projectContext (the profile's shape owns the final system
 * text), and the cacheable prefix after a compaction is counted on [messages], not on the raw transcript.
 */
data class PreparedContext(val system: String, val messages: List<ModelMessage>, val estimatedTokens: Int, val compacted: Boolean)

/**
 * Context management (H5): assembles the system prompt from OUTLAW.md, the project map and the learned « vaccins »;
 * compacts the transcript when it passes ~80 % of the budget (summary of old turns + the last turns verbatim);
 * old tool outputs are elided first. Deterministic and static where possible so the provider's prompt cache holds.
 */
interface ContextManager {
    suspend fun prepare(context: ToolContext, transcript: List<ModelMessage>, budget: ContextBudget): PreparedContext
}

/** OUTLAW.md: the project's rules and memory, a plain file at the project root (also read from AGENTS.md if absent). */
interface ProjectMemory {
    suspend fun read(context: ToolContext): String
    suspend fun append(context: ToolContext, line: String)
}

/** The auto project map: a short tree + key symbols, regenerated when files change (cached by content hash). */
interface ProjectMap {
    suspend fun render(context: ToolContext, maxChars: Int): String
}

/** Shadow-git checkpoints (H5 owns the store; H6 restores on rewind). Never touches the user's own .git history. */
data class CheckpointRef(val id: String, val label: String, val createdAtMillis: Long)

interface Checkpointer {
    suspend fun snapshot(context: ToolContext, label: String): CheckpointRef
    suspend fun restore(context: ToolContext, ref: CheckpointRef): List<String>
    /** This project's checkpoints, newest first (H6 rewind list; contract v2). */
    suspend fun list(context: ToolContext): List<CheckpointRef>
}
