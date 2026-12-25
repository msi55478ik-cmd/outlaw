package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.context.Checkpointer
import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.context.ShadowGitCheckpointer
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.selfimprove.HarnessContextManager
import com.jarves.mh.outlaw.selfimprove.HarnessLoader
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.selfimprove.ProposalQueue
import com.jarves.mh.outlaw.selfimprove.ProposeHarnessChangeTool
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.PermissionRules
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * Lane H4 in one place, for H1b's NativeRunFactory. Per app: one kit. Per native run:
 * ```
 * val run = kit.prepare(input.context.hostWorkspace, input.runId, personVerifyCommand)
 * val tools = kit.tools(baseRegistry)                     // + spawn_agent, note_side_quest, ask_user?, harness tools; Gardien in Auto
 * val loop = OutlawAgentLoop(provider, tools, gate, modes, kit.context(contextManager, tools), checkpointer, run.verifiedGate,
 *     options = LoopOptions(goalFor = { GoalMode.fromPrompt(it.prompt) }, goalCheck = run.goalCheck, controls = controls))
 * kit.run(loop, input, tools, emit)                       // sub-agent hub + fact-checker + cleanup
 * ```
 * [childLoops] builds a child OutlawAgentLoop over the given tools with the SAME gate and modes (and the given provider),
 * so a sub-agent never has another path to "allowed"; its context manager is H5's wrapped by
 * `kit.context(inner, childTools)` — bound to the CHILD's registry, so the rules block never names spawn_agent, ask_user
 * or note_side_quest, which a child does not have (RV-H4c SHOULD 1).
 * [askUser]: the andon tool (`ask_user`, OutlawMcpServer's native tool over the app's question-card host); the system
 * block names it only when it is given (RV-H4 MUST 3). [rules]: the project's DENY rules, applied to the goal and
 * « Vérifié » check commands too. The harness (tools + system block) is loaded through [HarnessLoader], the same
 * loader the bench must use (RV-H4 MUST 4). With a [ShadowGitCheckpointer] the critic reads the run's real diff from
 * the app-owned shadow repository; the project's own git is never run for it (RV-H4 MUST 1).
 */
class H4Kit(
    private val exec: LinuxExec,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
    private val childLoops: ChildLoopFactory,
    private val checkpointer: Checkpointer? = null,
    private val controls: RunControls? = null,
    val harness: HarnessStore? = null,
    val proposals: ProposalQueue? = null,
    maxParallel: Int = 2,
    criticProvider: ProviderConfig? = null,
    private val useCritic: Boolean = true,
    private val guardian: Boolean = true,
    private val askUser: Tool? = null,
    /** MCPX-A6: `request_secret` (the in-chat vault card); parent runs only, like [askUser]. */
    private val requestSecret: Tool? = null,
    private val rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val hub = SubAgentHub()
    val evidence = RunEvidence()
    val sideQuests = SideQuests()
    private val gates = ConcurrentHashMap<String, ShellVerifiedGate>()
    private val overrides = ConcurrentHashMap<String, Boolean>()
    private val critics = ConcurrentHashMap<String, CriticVerifiedGate>()
    private val starts = ConcurrentHashMap<String, Long>()
    /** The shadow checkpoints that existed when each run started: never the run's diff base (RV-H4c SHOULD 2). */
    private val before = ConcurrentHashMap<String, Set<String>>()
    private val contexts: MutableSet<HarnessContextManager> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    val runner = OutlawSubAgentRunner(
        loops = childLoops,
        maxParallel = maxParallel,
        verifyTool = { parent -> gates[RunEvidence.rootOf(parent.runId)]?.checksTool() },
        toolsOf = { parent -> hub[parent.runId]?.tools ?: ToolRegistry(emptyList()) },
        controls = controls,
    )
    val critic = CriticLoop(runner, criticProvider)
    val trailing = TrailingStop(checkpointer, controls, notify = { runId, title, detail -> hub[runId]?.emit?.invoke(EngineEvent.Note(runId, title, detail)) })

    data class RunPieces(val plan: VerifyPlan?, val verifiedGate: VerifiedGate, val goalCheck: GoalCheck)

    /** Fixes the run's check BEFORE it starts (H1 deferred 8b) and builds its gate and goal checker. */
    fun prepare(projectRoot: File, runId: String, personVerifyCommand: String? = null): RunPieces {
        val plan = VerifyPlan.detect(projectRoot, personVerifyCommand)
        val shell = ShellVerifiedGate(exec, plan, gate, modes, evidence, overridden = { overrides[runId] == true }, rules = rules, guardian = guardian)
        gates[runId] = shell
        val verified: VerifiedGate = if (useCritic) {
            CriticVerifiedGate(shell, critic, hub, evidence, diffSource(), trailing).also { critics[runId] = it }
        } else {
            shell
        }
        return RunPieces(plan, verified, GoalMode(exec, gate, modes, plan, hub, runner, evidence, rules = rules, guardian = guardian))
    }

    /** The critic's diff: never the project's git (RV-H4 MUST 1). */
    private fun diffSource(): DiffSource {
        val cp = checkpointer as? ShadowGitCheckpointer ?: return WorkspaceDiffSource()
        return CheckpointDiffSource(cp, startOf = { starts[RunEvidence.rootOf(it)] }, existedBefore = { before[RunEvidence.rootOf(it)].orEmpty() })
    }

    /** The person's « Terminer sans vérifier » for a live run. */
    fun finishWithoutVerifying(runId: String) { overrides[runId] = true }

    /** The run's registry: [base] + H4's tools (+ the harness's kept tools), each wrapped by the Gardien (Auto only). */
    fun tools(base: ToolRegistry): ToolRegistry {
        val extra = mutableListOf<Tool>(SpawnAgentTool(runner, hub), NoteSideQuestTool(sideQuests))
        // v2f: hand a project file to the person (a card under the answer).
        extra += com.jarves.mh.outlaw.tool.builtin.SendFileTool()
        askUser?.let { extra += it }
        requestSecret?.let { extra += it }
        val h = harness
        if (h != null && !h.off) {
            proposals?.let { extra += ProposeHarnessChangeTool(it, h) }
            extra += HarnessLoader.harnessTools({ h.activeDir() }, exec, scripts = true)
        } else if (h != null) {
            extra += HarnessLoader.harnessTools({ h.activeDir() }, exec, scripts = false)
        }
        val reg = HarnessLoader.merge(base, extra)
        return if (guardian) Guardian.guard(reg, gate, modes) else reg
    }

    /**
     * H5's context manager with H4's working rules and the active harness in front (rendered once per run), through
     * [HarnessLoader]. [tools] is the run's registry: a rule naming a tool appears only when that tool is in it.
     */
    fun context(inner: ContextManager, tools: ToolRegistry): ContextManager {
        val h = harness
        val cm = HarnessLoader.context(inner, tools, { h?.activeDir() }, { h?.takeIf { !it.off }?.current })
        contexts += cm
        return cm
    }

    /** Runs [loop] with the sub-agent hub registered and the fact-checker on the event stream; cleans up after. */
    suspend fun run(loop: AgentLoop, input: RunInput, tools: ToolRegistry, emit: suspend (EngineEvent) -> Unit): RunResult {
        val checked = FactCheckingEmitter(evidence, emit)
        starts[input.runId] = clock()
        (checkpointer as? ShadowGitCheckpointer)?.let { cp ->
            before[input.runId] = try { cp.list(input.context).map { it.id }.toSet() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptySet() }
        }
        try {
            return hub.run(loop, input, tools, checked::emit)
        } finally {
            // RV-H4 SHOULD 4: every per-run map is freed here (the best point of recent runs stays for « Revenir »).
            runner.forget(input.runId)
            gates.remove(input.runId)
            overrides.remove(input.runId)
            evidence.forget(input.runId)
            starts.remove(input.runId)
            before.remove(input.runId)
            critics.remove(input.runId)?.forget(input.runId)
            trailing.retire(input.runId)
            synchronized(contexts) { contexts.toList() }.forEach { it.forget(input.runId) }
        }
    }
}
