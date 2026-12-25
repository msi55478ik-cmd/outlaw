package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.run.PlusToolsRegistry
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolRegistry
import java.io.File

/**
 * The Hermes Agent features ported natively (lane HM1; Hermes Agent © Nous Research, MIT — see THIRD_PARTY_NOTICES):
 * bounded memory with a frozen snapshot, self-improving skills behind « Demander », session search. One instance per
 * app, state under [root] (app-private).
 */
/** The app's kit, for the « Mémoire » UI (set by OutlawEngineWiring). */
object HermesLive {
    @Volatile
    var kit: HermesKit? = null
}

class HermesKit(
    private val root: File,
    private val sessions: SessionSource? = null,
    private val curateEvery: Int = 10,
    /**
     * F4: true for a chat started with no project (the hidden quick container the home screen makes). Its memory and
     * skill writes go to the global store by default, so what it learns is still there in the next chat.
     */
    private val isQuickChat: (projectId: String) -> Boolean = { false },
) {
    companion object {
        /** F4: the store id of the memory and skills that are not tied to a project. */
        const val GLOBAL_ID = "_global"

        /** F4: the global skills root (skills in its .outlaw/skills), app-private under the kit's state dir. */
        fun globalRootIn(kitRoot: File): File = File(kitRoot, "global")
    }

    val memory = BoundedMemoryStore(File(root, "memory"))
    val usage = SkillUsage(File(root, "skills"))

    /** F4: where global skills live (never inside a project tree, so no guest process can plant one). */
    val globalRoot: File = globalRootIn(root)

    /**
     * F4: the store a write lands in. [asked] is the tool's `scope` argument ("global" | "project"); with none, a quick chat
     * writes to the global store and a project to its own.
     */
    fun scopeFor(context: ToolContext, asked: String?): HermesScope = when (asked?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        ?: if (isQuickChat(context.projectId)) "global" else "project") {
        "global" -> HermesScope(GLOBAL_ID, globalRoot, global = true)
        else -> HermesScope(context.projectId, context.hostWorkspace, global = false)
    }

    /**
     * F4: the frozen block a run starts with: the global memory first (every chat sees it, with or without a project), then
     * the project's own.
     */
    fun snapshotFor(projectId: String): String {
        val global = memory.snapshot(GLOBAL_ID, global = true)
        val own = if (projectId == GLOBAL_ID) "" else memory.snapshot(projectId)
        return listOf(global, own).filter { it.isNotEmpty() }.joinToString("\n\n")
    }
    val curator = SkillCurator(usage)
    val index: SessionIndex by lazy { SessionIndex(File(root, "sessions.db")) }

    /** Proposals the curator made automatically every [curateEvery] sessions (shown in the UI; never applied alone). */
    @Volatile
    var pendingProposals: Map<String, List<SkillCurator.Proposal>> = emptyMap()
        private set

    /**
     * HM1e (RV-HM1 MUST): [guard] wraps each Hermes tool exactly like every other tool of the run (the project's DENY
     * rules, then the Gardien in Auto); the factory passes it (see hermesToolsGuarded). Never call this unguarded
     * from a run.
     */
    fun tools(base: ToolRegistry, guard: (Tool) -> Tool): ToolRegistry {
        val extra = buildList {
            add(MemoryTool(memory, ::scopeFor))
            add(SkillWriteTool(SkillWriteTool.Op.CREATE, usage, ::scopeFor))
            add(SkillWriteTool(SkillWriteTool.Op.PATCH, usage, ::scopeFor))
            add(SkillWriteTool(SkillWriteTool.Op.DELETE, usage, ::scopeFor))
            sessions?.let { add(SessionSearchTool(index, it)) }
        }
        return HermesGuardRegistry(PlusToolsRegistry(base, extra.map(guard)), usage, globalRoot)
    }

    fun context(inner: ContextManager): ContextManager = MemoryContextManager(inner, { c -> snapshotFor(c.projectId) }) { c ->
        val n = usage.sessionStarted(c.projectId)
        if (curateEvery > 0 && n % curateEvery == 0) {
            val p = runCatching { curator.propose(c.hostWorkspace, c.projectId) }.getOrDefault(emptyList())
            pendingProposals = pendingProposals + (c.projectId to p)
        }
    }
}

/** F4: one memory/skills store: [id] keys the memory and usage files, [root] holds the skills (.outlaw/skills). */
data class HermesScope(val id: String, val root: File, val global: Boolean)
