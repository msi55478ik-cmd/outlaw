package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.testing.FakeProvider
import com.jarves.mh.outlaw.testing.PassthroughContext
import java.io.File
import java.util.Collections

/** Lane H4 test fixtures (own file; H1's fakes are reused, not changed). */
class H4Port(private val answer: suspend (ApprovalAsk) -> ApprovalVerdict = { ApprovalVerdict.Allowed(AllowSource.CARD_TAP) }) : ApprovalPort {
    val asks: MutableList<ApprovalAsk> = Collections.synchronizedList(mutableListOf())
    override suspend fun ask(ask: ApprovalAsk): ApprovalVerdict { asks += ask; return answer(ask) }
}

object H4 {
    fun ctx(root: File = File("unused-host-dir"), runId: String = "run-1") = ToolContext(runId, "p1", "demo", root, root.absolutePath)

    fun input(
        ctx: ToolContext = ctx(),
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        prompt: String = "Fais le travail",
        limits: LoopLimits = LoopLimits(),
    ) = RunInput(ctx.runId, ctx, mode, ProviderConfig(ProviderId.GEMINI, "gemini-flash", "k1"), prompt, limits = limits)

    fun turn() = FakeProvider.turn()

    fun say(text: String): List<ModelEvent> = turn().text(text).finish(FinishReason.END_TURN)

    fun call(id: String, name: String, args: String): List<ModelEvent> = turn().toolCall(id, name, args).finish(FinishReason.TOOL_USE)

    fun loop(
        provider: ModelProvider,
        tools: ToolRegistry,
        port: ApprovalPort,
        mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        verified: VerifiedGate? = null,
        options: LoopOptions = LoopOptions(),
    ) = OutlawAgentLoop(
        provider, tools, ToolGate(port, 5_000), { mode }, PassthroughContext(), null, verified,
        RetryPolicy(maxAttempts = 2, jitterRatio = 0.0), options = options.copy(sleep = {}),
    )

    /** Child loops with one scripted provider per kind; records the registries and providers each child got. */
    class Children(
        private val port: ApprovalPort,
        private val mode: ProjectApprovalMode = ProjectApprovalMode.DEMANDER,
        scripts: Map<SubAgentKind, List<List<ModelEvent>>> = emptyMap(),
        private val delayMs: Long = 0,
    ) : ChildLoopFactory {
        private val providers = scripts.mapValues { (_, t) -> FakeProvider(t) }.toMutableMap()
        val tools = Collections.synchronizedList(mutableListOf<Pair<SubAgentKind, List<String>>>())
        val configs = Collections.synchronizedList(mutableListOf<ProviderConfig>())
        @Volatile var running = 0
        @Volatile var maxRunning = 0

        fun provider(kind: SubAgentKind) = providers[kind]

        override fun create(kind: SubAgentKind, tools: ToolRegistry, provider: ProviderConfig): AgentLoop {
            this.tools += kind to tools.specs.map { it.name }
            configs += provider
            val inner = loop(providers.getValue(kind), tools, port, mode)
            return object : AgentLoop {
                override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult {
                    synchronized(this@Children) { running++; maxRunning = maxOf(maxRunning, running) }
                    try {
                        if (delayMs > 0) kotlinx.coroutines.delay(delayMs)
                        return inner.run(input, emit)
                    } finally {
                        synchronized(this@Children) { running-- }
                    }
                }
            }
        }
    }

    fun registry(vararg tools: Tool) = ToolRegistry(tools.toList())
}
