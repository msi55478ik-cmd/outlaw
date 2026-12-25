package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A recorded model, so the bench machinery (runner, real tools, checkers, TuningRule, tuner) runs end to end on the build
 * box and on a phone without any key (NATIVE_HARNESS.md §7.4: no sign-ups). It replays one task's recorded turns: each
 * turn's text and tool calls go through the REAL loop, gate and tools, and the REAL checker judges the files they leave.
 *
 * A recording can hold several variants; the first whose `when.systemContains` strings all appear in the run's system
 * prompt is replayed (a variant without `when` is the default). That is how a recorded "model" reacts to a profile's
 * prompt line, so a tuning candidate can really change the score. Turn n answers the request holding n assistant
 * messages; past the last turn the model ends its turn with no text.
 *
 * Format: {"task": "<id>", "variants": [{"name": "…", "when": {"systemContains": ["…"]},
 *   "turns": [{"text": "…", "calls": [{"name": "edit_file", "args": {…}}], "usage": {"in": 1200, "out": 90}}]}]}
 */
class ReplayProvider(
    override val config: ProviderConfig,
    val recording: Recording,
) : ModelProvider {
    data class Call(val name: String, val argumentsJson: String)
    data class Turn(val text: String, val calls: List<Call>, val inputTokens: Long?, val outputTokens: Long?)
    data class Variant(val name: String, val systemContains: List<String>, val turns: List<Turn>)
    data class Recording(val task: String, val variants: List<Variant>) {
        fun pick(system: String): Variant? =
            variants.firstOrNull { it.systemContains.isNotEmpty() && it.systemContains.all { s -> s in system } }
                ?: variants.firstOrNull { it.systemContains.isEmpty() }

        companion object {
            fun parse(json: String): Recording {
                val o = JSONObject(json)
                val vs = o.getJSONArray("variants")
                return Recording(o.getString("task"), (0 until vs.length()).map { i -> variant(vs.getJSONObject(i), i) })
            }

            /** Several recordings in one JSON array (one file per profile on disk). */
            fun parseAll(json: String): Map<String, Recording> {
                val arr = JSONArray(json)
                return (0 until arr.length()).map { parse(arr.getJSONObject(it).toString()) }.associateBy { it.task }
            }

            private fun variant(v: JSONObject, index: Int): Variant {
                val cond = v.optJSONObject("when")?.optJSONArray("systemContains")
                val turns = v.getJSONArray("turns")
                return Variant(
                    name = v.optString("name", "v$index"),
                    systemContains = if (cond == null) emptyList() else (0 until cond.length()).map { cond.getString(it) },
                    turns = (0 until turns.length()).map { t ->
                        val turn = turns.getJSONObject(t)
                        val calls = turn.optJSONArray("calls") ?: JSONArray()
                        val usage = turn.optJSONObject("usage")
                        Turn(
                            text = turn.optString("text", ""),
                            calls = (0 until calls.length()).map { c ->
                                val call = calls.getJSONObject(c)
                                Call(call.getString("name"), (call.optJSONObject("args") ?: JSONObject()).toString())
                            },
                            inputTokens = usage?.takeIf { it.has("in") }?.optLong("in"),
                            outputTokens = usage?.takeIf { it.has("out") }?.optLong("out"),
                        )
                    },
                )
            }
        }
    }

    /** The variant replayed by this provider (chosen on the first request), for the bench report. */
    @Volatile var variantName: String? = null
        private set

    @Volatile private var chosen: Variant? = null
    private val requestCount = java.util.concurrent.atomic.AtomicInteger(0)

    /** Requests served so far (atomic: replays may be streamed from several coroutines). */
    val requests: Int get() = requestCount.get()

    override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
        requestCount.incrementAndGet()
        val variant = chosen ?: recording.pick(request.system).also { chosen = it; variantName = it?.name }
        val step = request.messages.count { it is ModelMessage.Assistant }
        val turn = variant?.turns?.getOrNull(step)
        val inputChars = request.system.length + request.messages.sumOf { messageChars(it) }
        if (turn == null) {
            emit(ModelEvent.Usage(inputTokens = (inputChars / 4).toLong(), outputTokens = 1))
            emit(ModelEvent.TextDelta(""))
            emit(ModelEvent.Finished(FinishReason.END_TURN))
            return@flow
        }
        val outChars = turn.text.length + turn.calls.sumOf { it.name.length + it.argumentsJson.length }
        emit(ModelEvent.Usage(turn.inputTokens ?: (inputChars / 4).toLong(), turn.outputTokens ?: (outChars / 4 + 1).toLong()))
        if (turn.text.isNotEmpty()) emit(ModelEvent.TextDelta(turn.text))
        turn.calls.forEachIndexed { i, call ->
            val id = "r$step-$i"
            emit(ModelEvent.ToolCallStart(id, call.name))
            emit(ModelEvent.ToolCallArgs(id, call.argumentsJson))
            emit(ModelEvent.ToolCallEnd(id))
        }
        emit(ModelEvent.Finished(if (turn.calls.isEmpty()) FinishReason.END_TURN else FinishReason.TOOL_USE))
    }

    companion object {
        fun messageChars(m: ModelMessage): Int = when (m) {
            is ModelMessage.User -> m.text.length
            is ModelMessage.Assistant -> m.text.length + m.toolCalls.sumOf { it.name.length + it.argumentsJson.length }
            is ModelMessage.ToolReply -> m.content.length
        }
    }
}
