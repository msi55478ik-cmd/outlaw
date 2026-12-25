package com.jarves.mh.outlaw.selfimprove

import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File

/**
 * The ONE way a harness directory becomes what a native agent sees (RV-H4 MUST 4): the rules/, vaccins/, OUTLAW.md and
 * skills/ index rendered into the system block ([HarnessPrompt.render], one block per run), `load_skill` over the
 * directory and the kept `tools/<name>.sh|py|js` script tools ([HarnessScriptTool.load]).
 *
 * Production: [com.jarves.mh.outlaw.agent.H4Kit] builds every native run's tools and context with it over
 * [HarnessStore.activeDir]. The bench: [BenchPort.score] (HB's BenchPortImpl) MUST build its agent with [forBench] over
 * the `harnessDir` it is given — NOT copy the candidate into the task project as `.outlaw/…` files, which no production
 * code reads — so the held-out score measures exactly the harness that ships, and a rule/skill/tool/vaccin proposal can
 * move it. Pure over the directory; nothing here writes.
 */
object HarnessLoader {
    /** The harness's own tools over [dir]: `load_skill`, plus the kept script tools when [scripts] (false = OFF switch). */
    fun harnessTools(dir: () -> File, exec: LinuxExec, scripts: Boolean = true): List<Tool> =
        listOf<Tool>(LoadSkillTool(dir)) + if (scripts) HarnessScriptTool.load(dir(), exec) else emptyList()

    /** [base] then [extra]; a name already in [base] wins (a harness tool never shadows a built-in one). */
    fun merge(base: ToolRegistry, extra: List<Tool>): ToolRegistry {
        val names = base.specs.map { it.name }.toMutableSet()
        val all = base.specs.mapNotNull { base[it.name] }.toMutableList()
        for (t in extra) if (names.add(t.spec.name)) all += t
        return ToolRegistry(all)
    }

    /** The system block of a run whose registry is [tools]: H4's rules (only for tools it has) + the harness at [dir]. */
    fun block(dir: File?, version: Int?, tools: ToolRegistry): String =
        HarnessPrompt.render(dir, version, tools.specs.map { it.name }.toSet())

    /** H5's [inner] context with the harness block in front, rendered once per run (see [HarnessContextManager]). */
    fun context(inner: ContextManager, tools: ToolRegistry, dir: () -> File?, version: () -> Int?): HarnessContextManager =
        HarnessContextManager(inner) { block(dir(), version(), tools) }

    data class Agent(val tools: ToolRegistry, val context: HarnessContextManager)

    /**
     * What [BenchPort.score] MUST use for each bench task: [base] = the bench agent's built-in tools (the same
     * DefaultTools production gives a run), [inner] = H5's context manager over the task project, [harnessDir] = the
     * directory it was asked to score (live or a sandboxed candidate). Same calls as production; no proposal tool.
     * RV-H4c SHOULD 4: production also gives a run H4's spawn_agent / note_side_quest / ask_user and the Gardien wrap
     * (H4Kit.tools); the bench agent has no person and no sub-agent hub, so they are left out unless passed in
     * [extra] — the rules block then names only the tools the bench agent really has. The bench task project carries
     * no `.outlaw/…` overlay (BenchRunnerPort passes none), so nothing is loaded twice.
     */
    fun forBench(base: ToolRegistry, inner: ContextManager, harnessDir: File, exec: LinuxExec, version: Int? = null, extra: List<Tool> = emptyList()): Agent {
        val tools = merge(base, harnessTools({ harnessDir }, exec) + extra)
        return Agent(tools, context(inner, tools, { harnessDir }, { version }))
    }
}
