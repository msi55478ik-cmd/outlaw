package com.jarves.mh.v2arch.coordinator

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Item 1 — the unified coordinator. One per engine bridge; every RuntimeEvent the bridge emits passes through [accept]
 * before the chat sees it (VmRunHost wires it, one call site). It returns the events the chat renders — text cleaned,
 * raw JSON payloads removed, tool details made human — and publishes the same turn as typed [CoordinatorEvent]s on
 * [CoordinatorHub] for the 2.0 surfaces (telemetry gauge, activity rows, review card).
 *
 * Pure apart from the hub; deterministic for the tests.
 */
class EngineCoordinator(
    val adapter: EngineAdapter,
    private val publish: (CoordinatorEvent) -> Unit = CoordinatorHub::emit,
    /** The model the chat runs this engine on (for the context-window gauge); "" when unknown. */
    private val modelOf: () -> String = { "" },
    private val reportedUsage: (String) -> TurnUsage? = TelemetryHub::reportedTurn,
    /** For the run starting with this session id: the engine's own last context report to carry over (agy), or null. */
    private val contextSeedOf: (String) -> Long? = { null },
) {
    constructor(engine: AgentKind, modelOf: () -> String = { "" }, contextSeedOf: (String) -> Long? = { null }) :
        this(EngineAdapter.forEngine(engine), modelOf = modelOf, contextSeedOf = contextSeedOf)

    private class Lane {
        val text = StreamSanitizer()
        val json = JsonBlockFilter()
        val thinking = StreamSanitizer()
        val openCards = ArrayDeque<Pair<String, ToolKind>>()
        var outChars = 0L
        var seq = 0
    }

    private val lanes = HashMap<String, Lane>()
    private fun lane(id: String) = lanes.getOrPut(id) { Lane() }

    fun accept(event: RuntimeEvent): List<RuntimeEvent> {
        val id = event.sessionId
        return when (event) {
            is RuntimeEvent.SessionStarted -> {
                lanes.remove(id)
                runCatching { TelemetryHub.turnStarting(id, modelOf(), contextSeedOf(id)) }
                listOf(event)
            }
            is RuntimeEvent.AssistantDelta -> {
                val l = lane(id)
                val t = l.json.feed(l.text.feed(event.text))
                text(id, l, t)
            }
            is RuntimeEvent.ThinkingDelta -> {
                val t = lane(id).thinking.feed(event.text)
                if (t.isEmpty()) emptyList() else {
                    publish(CoordinatorEvent.ThinkingDelta(id, t))
                    listOf(RuntimeEvent.ThinkingDelta(id, t))
                }
            }
            is RuntimeEvent.ToolStarted -> {
                val l = lane(id)
                val flushed = flushText(id, l)
                val detail = adapter.detail(event.toolName, event.detail)
                val kind = adapter.kind(event.toolName, event.detail)
                val card = "$id#${++l.seq}"
                l.openCards.addLast(card to kind)
                publish(CoordinatorEvent.ToolCardStart(id, card, kind, event.toolName, title(event.toolName, detail)))
                flushed + RuntimeEvent.ToolStarted(id, event.toolName, detail)
            }
            is RuntimeEvent.ToolProgress -> listOf(RuntimeEvent.ToolProgress(id, event.toolName, adapter.detail(event.toolName, event.detail)))
            is RuntimeEvent.ToolCompleted -> {
                val l = lane(id)
                val summary = adapter.summary(event.summary)
                val kind = adapter.kind(event.toolName)
                val open = l.openCards.lastOrNull { it.second == kind } ?: l.openCards.lastOrNull()
                if (open != null) {
                    l.openCards.remove(open)
                    publish(CoordinatorEvent.ToolCardEnd(id, open.first, open.second, summary.take(200), event.failed))
                }
                listOf(RuntimeEvent.ToolCompleted(id, event.toolName, summary, event.failed))
            }
            is RuntimeEvent.ToolRequested -> {
                // The approval request itself travels unchanged (security data: the card, « Toujours », the broker);
                // only the typed event carries a cleaned, human summary.
                val r = event.request
                publish(CoordinatorEvent.ApprovalPending(id, r.approvalId, approvalSummary(r)))
                flushText(id, lane(id)) + event
            }
            is RuntimeEvent.FilesChanged -> {
                event.changes.forEach { c -> MediaTypes.mimeOf(c.path)?.let { publish(CoordinatorEvent.MediaArtifactReady(id, c.path, it)) } }
                listOf(event)
            }
            is RuntimeEvent.RuntimeLog -> listOf(RuntimeEvent.RuntimeLog(id, StreamSanitizer.clean(event.title), StreamSanitizer.clean(event.detail)))
            is RuntimeEvent.SessionCompleted -> {
                val l = lane(id)
                val out = flushText(id, l)
                publish(CoordinatorEvent.Done(id, reportedUsage(id) ?: TurnUsage(outputTokens = estimateTokens(l.outChars))))
                lanes.remove(id)
                out + event
            }
            is RuntimeEvent.SessionFailed -> {
                val out = flushText(id, lane(id))
                lanes.remove(id)
                // The reason travels unchanged (the chat classifies its words); the typed error is cleaned.
                publish(CoordinatorEvent.Error(id, StreamSanitizer.clean(event.reason)))
                out + event
            }
            else -> listOf(event)
        }
    }

    private fun text(id: String, l: Lane, t: String): List<RuntimeEvent> {
        if (t.isEmpty()) return emptyList()
        l.outChars += t.length
        publish(CoordinatorEvent.Stream(id, t))
        return listOf(RuntimeEvent.AssistantDelta(id, t))
    }

    private fun flushText(id: String, l: Lane): List<RuntimeEvent> {
        val t = l.json.feed(l.text.flush()) + l.json.flush()
        val th = l.thinking.flush()
        val out = ArrayList<RuntimeEvent>(2)
        if (th.isNotEmpty()) { publish(CoordinatorEvent.ThinkingDelta(id, th)); out += RuntimeEvent.ThinkingDelta(id, th) }
        out += text(id, l, t)
        return out
    }

    private fun title(tool: String, detail: String): String {
        val name = tool.trim().ifEmpty { "outil" }
        return if (detail.isBlank()) name else "$name · ${detail.lineSequence().first().take(80)}"
    }

    private fun approvalSummary(r: com.jarves.mh.model.ToolRequest): String {
        val what = r.commandPreview?.takeIf { it.isNotBlank() }?.let { adapter.detail(r.toolName, it) }
            ?: r.affectedPaths.firstOrNull() ?: StreamSanitizer.clean(r.explanation)
        return title(r.toolName, what)
    }

    companion object {
        /** ≈ 4 characters per token: the estimate used only when an engine reports no usage. */
        fun estimateTokens(chars: Long): Long = (chars + 3) / 4
    }
}

/** Process-wide stream of the typed events (the 2.0 surfaces collect it; never blocks an engine). */
object CoordinatorHub {
    private val flow = MutableSharedFlow<CoordinatorEvent>(extraBufferCapacity = 512, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<CoordinatorEvent> = flow.asSharedFlow()

    fun emit(e: CoordinatorEvent) {
        flow.tryEmit(e)
        TelemetryHub.onEvent(e)
    }
}

object MediaTypes {
    private val MIME = mapOf(
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "gif" to "image/gif",
        "svg" to "image/svg+xml", "mp4" to "video/mp4", "webm" to "video/webm", "mov" to "video/quicktime",
        "mp3" to "audio/mpeg", "wav" to "audio/wav", "ogg" to "audio/ogg", "m4a" to "audio/mp4",
    )

    /** The media mime of [path] by extension, or null for a non-media file. */
    fun mimeOf(path: String): String? = MIME[path.substringAfterLast('/').substringAfterLast('.', "").lowercase()]
}
