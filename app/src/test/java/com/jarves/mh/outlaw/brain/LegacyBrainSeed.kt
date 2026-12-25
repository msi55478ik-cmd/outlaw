package com.jarves.mh.outlaw.brain

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** What a 4.2–0.1 build wrote into an agent's Mémoire (BrainSeed.memoryBlock, removed in v25), to test the migration. */
object LegacyBrainSeed {
    fun block(pack: ExpertPack): String {
        val entries = pack.core.lineSequence().map(String::trim).filter(String::isNotEmpty).map { line ->
            when {
                line.endsWith(":") -> line
                line.startsWith("- ") -> line
                else -> "- " + line.replace(Regex("^\\d+[.)]\\s*"), "")
            }
        }.take(12).toList()
        val never = pack.never.take(10).map { "- " + it.text.replace('\n', ' ').trim() }
        val habits = pack.habits.take(8).map { "- " + it.habit.replace('\n', ' ').trim() }
        return (listOf("## " + pack.role.trim()) + entries +
            (if (never.isEmpty()) emptyList() else listOf("### Jamais") + never) +
            (if (habits.isEmpty()) emptyList() else listOf("### Habitudes") + habits)).joinToString("\n")
    }

    /** Writes [pack]'s old block into [agentId]'s Mémoire (after [before]) and the seed record an old build kept. */
    fun install(root: File, agents: com.jarves.mh.outlaw.agents.PersonalAgentStore, agentId: String, pack: ExpertPack, before: String = "") {
        val b = block(pack)
        agents.setMemory(agentId, (before.trimEnd() + "\n\n" + b).trim())
        val f = File(File(root, VecuStore.safe(agentId)), BrainSeed.FILE).apply { parentFile!!.mkdirs() }
        f.writeText(JSONObject().put("pack", pack.slug).put("text", b).put("declined", JSONArray()).toString())
    }
}
