package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.tool.ToolContext

/**
 * System prompt assembly for native runs (NATIVE_HARNESS.md §4, §7.3, §10). Lane H1.
 *
 * Layout, always in this order and with no timestamps, counters or random ids, so the prefix is BYTE-IDENTICAL from one
 * step to the next and from one run to the next in the same project (provider prompt caches: Anthropic breakpoints,
 * OpenAI prompt_cache_key, Gemini/DeepSeek implicit prefix caches — the biggest 4G saving, HARNESS_ALL 39):
 *
 *   1. the model family's own prompt ([ModelProfile.systemPrompt], written by H2 from that lab's published guide),
 *      or [OUTLAW_BASE] when no profile is known;
 *   2. [harnessSection]: Outlaw's rules that hold for every model (phone + PRoot, approvals, refusals, verification);
 *   3. the role section for sub-agents (explorer / verifier / critic / worker);
 *   4. the project context from the ContextManager (OUTLAW.md / AGENTS.md, map, vaccins) — H5 keeps it stable.
 *
 * Text written for Outlaw; no proprietary prompt was copied (see THIRD_PARTY_NOTICES: none used here).
 */
object SystemPrompt {
    /** Used only when no ModelProfile is registered for the provider (tests, a manual model id). */
    const val OUTLAW_BASE: String =
        "You are Outlaw, a coding agent that runs inside an Android phone app. You work in the person's project by calling " +
            "tools: read before you edit, make small precise changes, run the project's checks when you can, and say plainly " +
            "what you did and what you could not verify. Answer in the language the person writes in."

    /** Section 2: rules every model gets. Stable for a given (mode at start, guest workspace). */
    fun harnessSection(context: ToolContext, startMode: ProjectApprovalMode): String = buildString {
        append("# Environment\n")
        append("- Device: an Android phone (about 4 GB of RAM). Commands run in a Linux userland (arm64, PRoot), slower than a PC.\n")
        append("- Project root: ").append(context.guestWorkspace).append(" — stay inside it; never touch other projects.\n")
        append("- The network is often slow mobile data: avoid large downloads, prefer targeted reads (line ranges, grep) over whole files.\n")
        append("- The person reads on a small screen: keep messages short, lead with the result.\n")
        append("\n# Approvals\n")
        append("- Some tool calls wait for the person's approval. A reply that starts with \"refused:\" means the action did NOT happen.\n")
        append("- After a refusal, do not retry the same action; continue another way or ask the person.\n")
        append("- Anything that leaves the phone (web, network MCP, git push) always needs the person's yes.\n")
        append(com.jarves.mh.outlaw.tool.Provenance.PROMPT_LINE) // 0.2.0 O4
        append("- ").append(modeLine(startMode)).append('\n')
        append("\n# Working loop\n")
        append("- Plan briefly, act with tools, observe each result, verify (tests, build, lint) before saying it works.\n")
        append("- Never claim tests pass unless a tool result in this run shows it.\n")
        append("- Independent read-only lookups may be requested together in one step.\n")
        append("- When the task is done, stop calling tools and give a short summary: what changed, how it was checked, what is left.")
    }

    fun modeLine(mode: ProjectApprovalMode): String = when (mode) {
        ProjectApprovalMode.DEMANDER -> "Mode « Demander »: every edit and every command is shown to the person first."
        ProjectApprovalMode.AUTO -> "Mode « Auto »: edits and commands in the project run without asking; network and destructive actions still ask."
        ProjectApprovalMode.PLAN -> "Mode « Plan »: read only. Edits and commands are refused; produce a clear step-by-step plan instead."
    }

    fun roleSection(role: AgentRole): String = when (role) {
        AgentRole.MAIN -> ""
        AgentRole.EXPLORER -> "# Role: explorer\nAnswer one question about the project using read-only tools. Return a short factual answer with file paths and line numbers."
        AgentRole.VERIFIER -> "# Role: verifier\nRun the project's checks and judge the change against the request. Report pass or fail with the exact evidence; never edit."
        AgentRole.CRITIC -> "# Role: critic\nReview the diff as a strict senior reviewer. List concrete findings (file:line, why, fix). Never edit."
        AgentRole.WORKER -> "# Role: worker\nDo only the sub-task you were given, inside its files, then report what changed and how it was checked."
    }

    /**
     * Sections 2–4 joined: the part that goes after the profile prompt. [ModelProfile.shape] appends it to
     * the profile's own prompt; without a profile [full] puts [OUTLAW_BASE] in front.
     */
    fun projectPart(context: ToolContext, startMode: ProjectApprovalMode, role: AgentRole, managedContext: String): String =
        listOf(harnessSection(context, startMode), roleSection(role), managedContext.trim())
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

    /** The whole system prompt (what the wire carries), for a profile or the base prompt. */
    fun full(profile: ModelProfile?, projectPart: String): String {
        val head = profile?.systemPrompt ?: OUTLAW_BASE
        return if (projectPart.isEmpty()) head else head + "\n\n" + projectPart
    }
}
