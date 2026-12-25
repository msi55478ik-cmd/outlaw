package com.jarves.mh.atelier

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor

/**
 * What a native run reads from the Atelier when it STARTS (never mid-run): the loop settings, a profile's prompt
 * override, and the `outlaw_config` tool. Production: [Atelier.runConfig]; null in the factory = the shipped behaviour.
 */
interface AtelierRunConfig {
    fun loop(): LoopConfig
    /** The Atelier text of `prompts/<file>.md`, or null (the shipped prompt). */
    fun prompt(promptFile: String): String?
    /** `outlaw_config` (and anything else the Atelier gives a run). */
    fun tools(): List<Tool>
    fun applyPrompt(profile: ModelProfile, promptFile: String): ModelProfile =
        prompt(promptFile)?.let { profile.copy(systemPrompt = it.trim()) } ?: profile

    /**
     * [base] with `outlaw_config` added, `tools.deny` removed and `tools.ask` made to ask in every mode. Only ever
     * stricter: a denied tool is not offered (a call to it is « unknown tool »), an « ask » tool is gated as NETWORK.
     * `outlaw_config` itself can never be denied away from the person's control, nor loosened: its writes stay DESTRUCTIVE.
     */
    fun registry(base: ToolRegistry): ToolRegistry {
        val loop = loop()
        val names = base.specs.map { it.name }.toMutableSet()
        val all = base.specs.mapNotNull { base[it.name] }.toMutableList()
        tools().forEach { t -> if (names.add(t.spec.name)) all += t }
        val kept = all.filter { it.spec.name !in loop.deniedTools || it.spec.name == AtelierOps.TOOL_NAME }
            .map { t -> if (t.spec.name in loop.askTools) AlwaysAsk(t) else t }
        return ToolRegistry(kept)
    }
}

/** A tool the person asked to always confirm (`tools.ask`): every call is gated as NETWORK (asks in every mode). */
class AlwaysAsk(private val inner: Tool) : Tool by inner, CallAccess {
    override fun accessFor(call: ToolCall): ToolAccess = when (inner.accessFor(call)) {
        ToolAccess.DESTRUCTIVE -> ToolAccess.DESTRUCTIVE
        else -> ToolAccess.NETWORK
    }
}
