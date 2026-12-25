package com.jarves.mh.outlaw.testing

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ToolDialect
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A scripted provider for every native-harness lane's tests (contract HX0). Each call to [stream] plays the next
 * scripted turn, exactly as an SSE parser would emit it (text in chunks, tool-call arguments in fragments), and
 * records the request it was given. Running past the script fails loudly instead of inventing an answer.
 */
class FakeProvider(
    turns: List<List<ModelEvent>>,
    override val config: ProviderConfig = ProviderConfig(ProviderId.GEMINI, "fake-model", "fake-key"),
) : ModelProvider {
    private val script = ArrayDeque(turns)
    val requests = mutableListOf<ModelRequest>()
    val remaining: Int get() = script.size

    override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
        requests += request
        val turn = script.removeFirstOrNull()
            ?: error("FakeProvider: no scripted turn left for request #${requests.size}")
        turn.forEach { emit(it) }
    }

    /** Builds one turn the way a streamed answer arrives. */
    class Turn {
        private val events = mutableListOf<ModelEvent>()

        fun text(text: String, chunk: Int = 4): Turn = apply {
            text.chunked(chunk.coerceAtLeast(1)).forEach { events += ModelEvent.TextDelta(it) }
        }

        fun thinking(text: String): Turn = apply { events += ModelEvent.ThinkingDelta(text) }

        /** [signature]: provider state bound to the call (Gemini thoughtSignature), streamed as a ProviderState. */
        fun toolCall(id: String, name: String, argumentsJson: String, fragments: Int = 2, signature: String? = null): Turn = apply {
            events += ModelEvent.ToolCallStart(id, name)
            if (signature != null) events += ModelEvent.ProviderState(id, OpaqueBlock(ToolDialect.GEMINI_FUNCTIONS, "signature", signature))
            val size = (argumentsJson.length + fragments - 1) / fragments.coerceAtLeast(1)
            argumentsJson.chunked(size.coerceAtLeast(1)).forEach { events += ModelEvent.ToolCallArgs(id, it) }
            events += ModelEvent.ToolCallEnd(id)
        }

        /** Provider-opaque reasoning state (Anthropic signed thinking, OpenAI encrypted reasoning) that must round-trip. */
        fun opaque(kind: String, payload: String, dialect: ToolDialect = ToolDialect.ANTHROPIC_MESSAGES): Turn = apply {
            events += ModelEvent.ProviderState(null, OpaqueBlock(dialect, kind, payload))
        }

        fun usage(input: Long, output: Long, cachedInput: Long = 0, cacheWrite: Long = 0, reasoning: Long = 0): Turn = apply {
            events += ModelEvent.Usage(input, output, cachedInput, cacheWrite, reasoning)
        }

        fun finish(reason: FinishReason): List<ModelEvent> = events + ModelEvent.Finished(reason)

        fun fail(error: ProviderError): List<ModelEvent> = events + ModelEvent.Failed(error)
    }

    companion object {
        fun turn(): Turn = Turn()
    }
}
