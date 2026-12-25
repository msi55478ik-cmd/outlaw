package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.selfimprove.ProposalQueue
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpHost
import com.jarves.mh.outlaw.tool.mcp.OutlawMcpServer
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.ToolCall
import org.json.JSONObject

/**
 * Lane W1: what the « Outlaw » engine's factory wires into every native run on top of H3's tools (NATIVE_HARNESS §6):
 * H4's kit (sub-agents, critic, fact-checker, « Vérifié », goal mode, Gardien) over the person's harness ([harness],
 * [proposals]: the self-improvement store, app-private and outside every PRoot bind), the `ask_user` andon ([askUser]:
 * a question card per project), H7's dev tools ([deferred], offered behind `tool_search`), live shell output
 * ([progress]) and the person's own « Vérifié » command ([verifyCommand]).
 *
 * Defaults give a kit with no harness store and no question host (tests); production builds every piece
 * (ui/OutlawEngineWiring). Nothing here allows a tool call: every piece goes through the same ToolGate.
 */
class NativeHarnessParts(
    val harness: HarnessStore? = null,
    val proposals: ProposalQueue? = null,
    /** The question card for one project (`ask_user`); null = no andon tool (the rules then never name it). */
    val askUser: ((ToolContext) -> OutlawMcpHost)? = null,
    /** MCPX-A6: the vault card bridge behind `request_secret` (null = no such tool). */
    val secretRequester: com.jarves.mh.outlaw.vault.SecretRequester? = null,
    /** Extra tools behind `tool_search` (H7's DevTools.forApp(...).tools(), MCP servers). Read once per run. */
    val deferred: () -> List<Tool> = { emptyList() },
    /** Live shell output of one call of one run (the chat's « sortie en direct »). */
    val progress: ((runId: String, callId: String, chunk: String) -> Unit)? = null,
    /** The person's « Vérifié » command for a project (null = detected from the project). */
    val verifyCommand: (projectId: String) -> String? = { null },
    val useCritic: Boolean = true,
    val guardian: Boolean = true,
    val criticProvider: ProviderConfig? = null,
)

/** H4Kit.run around the native loop: the sub-agent hub, the fact-checker on the stream and the per-run cleanup. */
internal class KitLoop(private val kit: H4Kit, private val inner: AgentLoop, private val tools: ToolRegistry) : AgentLoop {
    override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult = kit.run(inner, input, tools, emit)
}

/**
 * OutlawMcpServer's `ask_user` for the native loop with the card bound to the CALLING run's project (the server's
 * host has no project; a question card does). Same name, schema and READ access as the server's tool.
 */
class NativeAskUserTool(private val hostFor: (ToolContext) -> OutlawMcpHost) : Tool {
    private val template: Tool = OutlawMcpServer(NoHost).nativeTools().first { it.spec.name == NAME }
    override val spec = template.spec
    override suspend fun preview(call: ToolCall, context: ToolContext) = template.preview(call, context)
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome =
        OutlawMcpServer(hostFor(context)).nativeTools().first { it.spec.name == NAME }.run(call, context)

    private object NoHost : OutlawMcpHost {
        override suspend fun askUser(question: String, choices: List<String>): String? = null
        override suspend fun showCard(title: String, body: String) = Unit
        override fun dataBudget(): JSONObject = JSONObject()
        override suspend fun waitForWifi(timeoutMs: Long): Boolean = false
    }

    companion object { const val NAME = "ask_user" }
}

/**
 * RV-H1b SHOULD 8: the context window a model really has (the budget compaction plans against). Conservative: an
 * unknown model gets 128k; a reserve of 8k is kept by ContextBudget itself.
 */
object ContextWindows {
    fun tokensFor(config: ProviderConfig): Int {
        val m = config.model.lowercase()
        return when (config.id) {
            ProviderId.GEMINI -> if (m.startsWith("gemini-1.0") || m.contains("gemma")) 32_000 else 1_000_000
            ProviderId.ANTHROPIC -> 200_000
            ProviderId.OPENAI -> when {
                m.startsWith("gpt-4.1") -> 1_000_000
                m.startsWith("gpt-5") -> 272_000
                m.startsWith("o3") || m.startsWith("o4") -> 200_000
                else -> 128_000
            }
            ProviderId.DEEPSEEK -> 64_000
            ProviderId.META -> 1_000_000 // Muse Spark 1,048,576, kept conservative
            else -> when {
                m.contains("gemini") -> 1_000_000
                m.contains("claude") -> 200_000
                else -> 128_000
            }
        }
    }
}
