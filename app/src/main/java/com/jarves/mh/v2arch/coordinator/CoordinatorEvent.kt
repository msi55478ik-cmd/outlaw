package com.jarves.mh.v2arch.coordinator

/**
 * Outlaw 2.0 (Guest spec m:26723598, item 1): the ONE typed event stream every engine's output is normalized into.
 * Claude Code, the DeepSeek harness, Antigravity (agy), the ACP engines (Cursor, Copilot) and Outlaw's own native engine
 * all reach the UI through [EngineCoordinator], which emits these values beside the (sanitized) RuntimeEvent stream the
 * chat already renders. No raw JSON payload and no broken UTF-8 sequence ever travels in a field of these events.
 */
sealed interface CoordinatorEvent {
    /** The engine session the event belongs to (the RuntimeEvent session id). */
    val sessionId: String

    /** Reasoning text, clean. */
    data class ThinkingDelta(override val sessionId: String, val text: String) : CoordinatorEvent

    /** A tool card opens: [cardId] pairs it with its [ToolCardEnd]; [title] is human (« Lire · Main.kt »), never JSON. */
    data class ToolCardStart(
        override val sessionId: String,
        val cardId: String,
        val tool: ToolKind,
        val rawTool: String,
        val title: String,
    ) : CoordinatorEvent

    data class ToolCardEnd(
        override val sessionId: String,
        val cardId: String,
        val tool: ToolKind,
        val summary: String,
        val failed: Boolean,
    ) : CoordinatorEvent

    /** Answer text, clean. */
    data class Stream(override val sessionId: String, val text: String) : CoordinatorEvent

    /** The turn ended; [usage] is the engine's own count when it reported one, else an estimate (see [TurnUsage.estimated]). */
    data class Done(override val sessionId: String, val usage: TurnUsage) : CoordinatorEvent

    /** An image / video / audio file the turn produced, ready to preview. */
    data class MediaArtifactReady(override val sessionId: String, val path: String, val mime: String) : CoordinatorEvent

    /** A tool call waits for the person (the « Demander » card); [id] is the approval id the broker answers. */
    data class ApprovalPending(override val sessionId: String, val id: String, val summary: String) : CoordinatorEvent

    data class Error(override val sessionId: String, val message: String) : CoordinatorEvent
}

/** Token counts of one turn. [estimated] = counted from the streamed text (CLI engines that report nothing). */
data class TurnUsage(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val estimated: Boolean = true,
)

/** What a tool does, engine-independent (drives the card icon and the activity row colour). */
enum class ToolKind { READ, WRITE, SHELL, SEARCH, WEB, MCP, AGENT, OTHER }
