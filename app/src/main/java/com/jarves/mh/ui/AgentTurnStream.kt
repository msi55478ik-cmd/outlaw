package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import androidx.compose.runtime.Immutable
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.RuntimeEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The part of a turn that grows token by token, kept out of [ChatSessionState] (M4): the assistant
 * message being written (its id is final; it joins `ChatSessionState.messages` whole when the segment
 * ends) and the thinking text not yet folded into `ChatSessionState.liveThinkingText`.
 */
@Immutable
data class LiveStream(
    val message: ChatMessage? = null,
    val thinking: String = "",
) {
    companion object {
        val EMPTY = LiveStream()
    }
}

/** Runs [block] once after [delayMs] on the thread that feeds the stream (the main thread in the app). */
fun interface StreamScheduler {
    fun schedule(delayMs: Long, block: () -> Unit)
}

/**
 * Coalesces `AssistantDelta` / `ThinkingDelta` events (M4). On a T606 an agent can emit hundreds of
 * deltas per second; 0.2 copied the 140-field [ChatSessionState] and re-rendered the chat for each one.
 *
 * - The first delta of a segment goes through [AgentTurnReducer] once (it may close a work segment
 *   and creates the message); the message is then held here, not in `state.messages`.
 * - Later deltas append to a buffer; [live] is republished at most every [intervalMs].
 * - [flush] puts the finished message (and pending thinking) into [state] in one update. The view
 *   model calls it before every other runtime event, on stop and on chat switches, so everything
 *   else in the app sees the same state as before, just with fewer intermediate copies.
 *
 * Not thread-safe by design: the view model feeds it from the main thread.
 */
internal class AgentTurnStream(
    private val state: MutableStateFlow<ChatSessionState>,
    private val reducer: AgentTurnReducer,
    private val scheduler: StreamScheduler,
    private val planMode: () -> Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    private val intervalMs: Long = DEFAULT_INTERVAL_MS,
    /** Called after each [live] publication (the view model persists from here, throttled). */
    private val onPublish: () -> Unit = {},
) {
    private val _live = MutableStateFlow(LiveStream.EMPTY)
    val live: StateFlow<LiveStream> = _live.asStateFlow()

    private var message: ChatMessage? = null
    private val text = StringBuilder()
    private var thinkingOpen = false
    private val thinking = StringBuilder()
    private var publishPending = false
    private var lastPublishAt = Long.MIN_VALUE / 2

    /** True while a message or thinking is buffered here and not yet in [state]. */
    val hasPending: Boolean get() = message != null || thinking.isNotEmpty()

    /** The message being written with all text received so far (for persistence), or null. */
    fun inFlightMessage(): ChatMessage? = message?.copy(text = text.toString())

    /**
     * Takes a text or thinking delta; returns false for any other event (the caller must then
     * [flush] and reduce it). A delta for another session or a stopped run is dropped, as before.
     */
    fun accept(event: RuntimeEvent): Boolean {
        when (event) {
            is RuntimeEvent.AssistantDelta -> {
                if (!accepts(event.sessionId)) return true
                if (thinkingOpen) flushThinking()
                if (message == null) {
                    val reduced = reducer.reduce(state.value, event, planMode())
                    val created = reduced.messages.lastOrNull() ?: return true
                    state.value = reduced.copy(messages = reduced.messages.dropLast(1))
                    message = created
                    text.setLength(0)
                    text.append(created.text)
                    publish()
                } else {
                    text.append(event.text)
                    schedulePublish()
                }
                return true
            }
            is RuntimeEvent.ThinkingDelta -> {
                if (!accepts(event.sessionId)) return true
                if (message != null) flushText()
                if (!thinkingOpen) {
                    // Opens the live "thinking" state once; the text itself streams through [live].
                    state.value = reducer.reduce(state.value, event, planMode())
                    thinkingOpen = true
                    publish()
                } else {
                    thinking.append(event.text)
                    if (thinking.length > 2 * AgentTurnReducer.MAX_THINKING_CHARS) {
                        thinking.delete(0, thinking.length - AgentTurnReducer.MAX_THINKING_CHARS)
                    }
                    schedulePublish()
                }
                return true
            }
            else -> return false
        }
    }

    /** Moves everything buffered into [state]: pending thinking first, then the finished message. */
    fun flush() {
        if (thinkingOpen) flushThinking()
        if (message != null) flushText()
    }

    private fun accepts(sessionId: String): Boolean {
        val current = state.value
        return current.isRunning && (current.activeSessionId == null || current.activeSessionId == sessionId)
    }

    private fun flushText() {
        val finished = message?.copy(text = text.toString()) ?: return
        message = null
        text.setLength(0)
        val current = state.value
        state.value = current.copy(messages = current.messages + finished)
        // The UI hides a live message whose id is already in the list, so no frame shows it twice.
        _live.value = LiveStream(message = null, thinking = thinking.toString())
    }

    private fun flushThinking() {
        thinkingOpen = false
        if (thinking.isNotEmpty()) {
            val pending = thinking.toString()
            thinking.setLength(0)
            val current = state.value
            // Same fold as the reducer's ThinkingDelta branch (the segment was opened by the first delta).
            state.value = current.copy(
                liveThinkingText = (current.liveThinkingText + pending).takeLast(AgentTurnReducer.MAX_THINKING_CHARS),
            )
        }
        _live.value = LiveStream(message = inFlightMessage(), thinking = "")
    }

    private fun schedulePublish() {
        if (publishPending) return
        publishPending = true
        val wait = (lastPublishAt + intervalMs - clock()).coerceAtLeast(0L)
        scheduler.schedule(wait) {
            publishPending = false
            publish()
        }
    }

    private fun publish() {
        lastPublishAt = clock()
        _live.value = LiveStream(message = inFlightMessage(), thinking = thinking.toString())
        onPublish()
    }

    companion object {
        /** ~15 text updates per second: smooth to read, cheap for a Mali-G57 and the markdown cache. */
        const val DEFAULT_INTERVAL_MS = 64L
    }
}
