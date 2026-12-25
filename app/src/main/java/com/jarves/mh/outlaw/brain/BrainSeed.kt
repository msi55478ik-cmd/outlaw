package com.jarves.mh.outlaw.brain

import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * B4H2 (Guest 2026-10-29: « tu l'as pas pré-rempli ») — an agent given a Cerveau opens already experienced: its pack's
 * real cases are in its Vécu (each kept with its source, « pack:<slug>/<case id> », so it is never added twice and a
 * deleted one never comes back). v25: its pack's rules are no longer written into its Mémoire ([seedMemory]).
 * Run when the agent's Cerveau is chosen or changed, when its page opens, and once at start for every agent (the
 * upgrade of agents that had a Cerveau before this). A Cerveau change takes the old pack's seeded cases out of the Vécu
 * (the agent's own cases stay) and swaps the old pack's memory block for the new one only when the person left it as
 * it was; their own words are never touched. Idempotent; never throws.
 */
object BrainSeed {
    const val FILE = "BRAIN_SEED.json"

    data class Result(val vecuChanged: Boolean, val memoryChanged: Boolean) {
        val changed: Boolean get() = vecuChanged || memoryChanged
    }

    /** B4.3: a v1 pack (no seed flags) seeds at most this many of its cases. */
    const val SEED_MAX = 20

    /**
     * B4.3: the cases [pack]'s agent's Vécu opens with — the pack's best 15–20 as the builder flagged them (failures and
     * errors first, spread over the trade, the ones 4.2 seeded kept), not all 60–85: the rest stay in the pack and reach
     * a turn through the brief's search. A v1 pack (no flags) gives its first [SEED_MAX].
     */
    fun seedCases(pack: ExpertPack): List<BrainCase> = pack.cases.filter { it.seedPick }.ifEmpty { pack.cases.take(SEED_MAX) }

    /** Seeds [agent] for its Cerveau (or takes the seeds out when it has none). */
    fun apply(root: File, agents: PersonalAgentStore, vecu: VecuStore, agent: PersonalAgent, packs: List<ExpertPack>): Result = runCatching {
        val pack = ExpertPacks.find(packs, agent.brain)
        // An unknown slug (a pack the build no longer ships) is left as it is: nothing removed, nothing added.
        if (agent.brain != null && pack == null) return Result(false, false)
        val v = vecu.seed(agent.id, pack?.copy(cases = seedCases(pack)))
        val m = seedMemory(root, agents, agent.id, pack)
        Result(v, m)
    }.getOrDefault(Result(false, false))

    /** Every live agent at once (the upgrade pass). */
    fun applyAll(root: File, agents: PersonalAgentStore, vecu: VecuStore, packs: List<ExpertPack>): Int =
        runCatching { agents.all().count { apply(root, agents, vecu, it, packs).changed } }.getOrDefault(0)

    private data class Record(val pack: String?, val text: String?, val declined: Set<String>)

    /**
     * v25 « vrais cerveaux » (Guest 2026-10-30, looking at a Mémoire full of the pack's rules: « les faux cerveaux doivent
     * être des cerveaux »): the pack's rules are no longer written into the Mémoire — they reach the agent through its
     * brief only, and its Mémoire shows its souvenirs and what it learned. The block an earlier build wrote goes: whole
     * when the person left it as it was, line by line when they edited around it (their own lines stay). Never adds.
     */
    private fun seedMemory(root: File, agents: PersonalAgentStore, agentId: String, pack: ExpertPack?): Boolean {
        val rec = read(root, agentId)
        val old = rec.text
        if (old == null) {
            if (rec.pack != pack?.slug) write(root, agentId, Record(pack?.slug, null, rec.declined))
            return false
        }
        val memory = agents.memory(agentId)
        val next = withoutSeed(memory, old)
        val changed = next != null && next != memory
        if (changed && next != null) agents.setMemory(agentId, next)
        write(root, agentId, Record(pack?.slug, null, rec.declined))
        return changed
    }

    /**
     * [memory] without the block [old] an earlier build wrote, or null to leave it as it is. The block as written goes in
     * one piece; when the person edited inside it, only the block's own lines go — each at most once, from its heading on,
     * and only when most of them are still there (code review MUST 2: a line of theirs that happens to read the same,
     * above the block or in a Mémoire that kept few seeded lines, stays). Spacing changes only where something went.
     */
    internal fun withoutSeed(memory: String, old: String): String? {
        val at = memory.indexOf(old)
        if (at >= 0) {
            val before = memory.substring(0, at).trimEnd('\n')
            val after = memory.substring(at + old.length).trimStart('\n')
            return if (before.isEmpty()) after else if (after.isEmpty()) before + "\n" else before + "\n\n" + after
        }
        val seeded = old.lines().map(String::trim).filter(String::isNotEmpty)
        val anchor = seeded.firstOrNull() ?: return null
        val lines = memory.lines()
        val start = lines.indexOfFirst { it.trim() == anchor }
        if (start < 0) return null
        val tail = lines.drop(start).map(String::trim)
        val present = seeded.distinct().count { it in tail }
        if (present * 2 < seeded.distinct().size) return null
        val left = seeded.groupingBy { it }.eachCount().toMutableMap()
        val kept = ArrayList<String>(lines.size)
        var removed = 0
        lines.forEachIndexed { i, line ->
            val n = left[line.trim()] ?: 0
            if (i >= start && n > 0) { left[line.trim()] = n - 1; removed++ } else kept += line
        }
        if (removed == 0) return null
        return kept.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }

    private fun file(root: File, agentId: String) = File(File(root, VecuStore.safe(agentId)), FILE)

    private fun read(root: File, agentId: String): Record = runCatching {
        val f = file(root, agentId)
        if (!f.isFile) return Record(null, null, emptySet())
        val o = JSONObject(f.readText())
        val d = o.optJSONArray("declined")
        Record(
            o.optString("pack").takeIf { !o.isNull("pack") && it.isNotBlank() },
            o.optString("text").takeIf { !o.isNull("text") && it.isNotEmpty() },
            if (d == null) emptySet() else (0 until d.length()).map { d.getString(it) }.toSet(),
        )
    }.getOrDefault(Record(null, null, emptySet()))

    private fun write(root: File, agentId: String, r: Record) {
        val f = file(root, agentId)
        f.parentFile?.mkdirs()
        val o = JSONObject().put("pack", r.pack ?: JSONObject.NULL).put("text", r.text ?: JSONObject.NULL)
            .put("declined", JSONArray().apply { r.declined.sorted().forEach { put(it) } })
        val tmp = File(f.parentFile, f.name + "." + java.util.UUID.randomUUID() + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(f)) { f.writeText(o.toString()); tmp.delete() }
    }
}
