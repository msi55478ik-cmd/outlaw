package com.jarves.mh.outlaw.brain

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** One case of an agent's own Vécu: a failure it met, why, and the fix that was verified (tests or the person). */
data class VecuCase(
    val id: String,
    val problem: String,
    val cause: String,
    val fix: String,
    val createdAt: Long,
    /** How it was verified: [VERIFY_TESTS] (red then green) or [VERIFY_PERSON] (the person said it worked). */
    val verifiedBy: String,
    /** The chat message that proved the fix (so a chat read twice adds nothing). */
    val sourceId: String,
    /** B4H2: a seeded pack case's own title ("" for the agent's own cases). */
    val title: String = "",
    /** B4H2: « <pack slug>/<case id> » for a case seeded from the agent's Cerveau; null for a case of its own. */
    val seed: String? = null,
) {
    fun asBrainCase(): BrainCase = BrainCase(id = id, title = problem, symptom = problem, cause = cause, fix = fix, own = true)

    companion object {
        const val VERIFY_TESTS = "tests"
        const val VERIFY_PERSON = "person"
        /** B4H2: a real case of the agent's Cerveau, seeded into its Vécu (see [BrainSeed]). */
        const val VERIFY_PACK = "pack"
    }
}

/**
 * Each agent's Vécu on the device: filesDir/outlaw-agents/<id>/VECU.json, beside its MEMORY.md. Capped at [MAX] cases
 * (the oldest goes), deduplicated (same proof, or nearly the same problem and fix), scrubbed of secrets on write and on
 * read, every field bounded. Writes are whole-file and atomic. Never throws to the caller: an unreadable file is empty.
 */
class VecuStore(private val root: File, private val clock: () -> Long = System::currentTimeMillis) {

    // Synchronized (critic R2 S-R2-3): a rewrite-on-read never writes a snapshot older than a concurrent add or delete.
    @Synchronized
    fun list(agentId: String): List<VecuCase> = runCatching {
        val f = file(agentId)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText())
        var dirty = false
        val cases = (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                VecuCase(
                    id = o.getString("id"),
                    problem = clean(o.optString("problem")),
                    cause = clean(o.optString("cause")),
                    fix = clean(o.optString("fix")),
                    createdAt = o.optLong("createdAt"),
                    verifiedBy = o.optString("verifiedBy").takeIf { it == VecuCase.VERIFY_PERSON || it == VecuCase.VERIFY_PACK } ?: VecuCase.VERIFY_TESTS,
                    sourceId = o.optString("sourceId"),
                    title = clean(o.optString("title")),
                    seed = o.optString("seed").takeIf { !o.isNull("seed") && it.isNotBlank() },
                ).takeIf { it.problem.isNotEmpty() && it.fix.isNotEmpty() }
                    .also { c -> if (c == null || c.problem != o.optString("problem") || c.cause != o.optString("cause") || c.fix != o.optString("fix")) dirty = true }
            }.getOrNull()
        }
        // Critic S4: a case saved before the scrubber learned a shape keeps it on disk no longer than this read.
        if (dirty) rewrite(agentId, cases)
        cases
    }.getOrDefault(emptyList())

    @Synchronized
    private fun rewrite(agentId: String, cases: List<VecuCase>) = write(agentId, cases)

    fun count(agentId: String): Int = list(agentId).size

    /** Saves [draft] unless it repeats a case already kept; true when a new case was written. */
    @Synchronized
    fun add(agentId: String, draft: VecuDraft): Boolean {
        val problem = clean(draft.problem)
        val fix = clean(draft.fix)
        if (problem.isEmpty() || fix.isEmpty()) return false
        val tombs = gone(agentId)
        if (draft.sourceId.take(80) in tombs) return false
        // Critic R2: a twin proof of a deleted case (same problem and fix, another message) is refused too.
        if (tombs.any { it.startsWith(TEXT_TOMB) && isDuplicate(it.removePrefix(TEXT_TOMB), "$problem $fix") }) return false
        val current = list(agentId)
        if (current.any { it.sourceId == draft.sourceId || isDuplicate(it.problem + " " + it.fix, "$problem $fix") }) return false
        val case = VecuCase(UUID.randomUUID().toString(), problem, clean(draft.cause), fix, clock(), draft.verifiedBy, draft.sourceId.take(80))
        // B4H2: the cap is on the agent's own cases; the seeded pack cases (a pack has at most ~20) are never pushed out.
        write(agentId, current.filter { it.seed != null } + (current.filter { it.seed == null } + case).takeLast(MAX))
        return true
    }

    /**
     * B4H2: puts [pack]'s cases in [agentId]'s Vécu ([BrainSeed]): each once (by its « slug/id »), never one the person
     * deleted; another pack's seeded cases go (a Cerveau change; none when [pack] is null), the agent's own cases stay.
     * True when the file changed.
     */
    @Synchronized
    fun seed(agentId: String, pack: ExpertPack?): Boolean {
        val current = list(agentId)
        // B4.3: only the pack's seed cases stay seeded (4.2 seeded all of a v1 pack; a v2 pack seeds its best 15–20).
        val keys = pack?.let { p -> p.cases.map { p.slug + "/" + it.id }.toSet() }.orEmpty()
        val kept = current.filter { it.seed == null || it.seed in keys }
        val have = kept.mapNotNull { it.seed }.toSet()
        val tombs = gone(agentId).toSet()
        val slug = pack?.slug.orEmpty()
        val added = pack?.cases.orEmpty().mapNotNull { c ->
            val key = "$slug/" + c.id
            if (key in have || SEED_TOMB + key in tombs) return@mapNotNull null
            VecuCase(
                id = UUID.randomUUID().toString(), problem = clean(c.symptom.ifBlank { c.title }), cause = clean(c.cause), fix = clean(c.fix),
                createdAt = clock(), verifiedBy = VecuCase.VERIFY_PACK, sourceId = SEED_TOMB + key, title = clean(c.title), seed = key,
            ).takeIf { it.problem.isNotEmpty() && it.fix.isNotEmpty() }
        }
        if (added.isEmpty() && kept.size == current.size) return false
        // The list shows newest first: the pack's cases sit under the agent's own, in the pack's order.
        write(agentId, added.asReversed() + kept.filter { it.seed != null } + kept.filter { it.seed == null })
        return true
    }

    /** B4H2: the « <slug>/<case id> » of every seeded case the person deleted. */
    fun goneSeeds(agentId: String): Set<String> =
        gone(agentId).filter { it.startsWith(SEED_TOMB) }.map { it.removePrefix(SEED_TOMB) }.toSet()

    @Synchronized
    fun delete(agentId: String, caseId: String): Boolean {
        val current = list(agentId)
        val next = current.filterNot { it.id == caseId }
        if (next.size == current.size) return false
        // The proof of a deleted case is remembered, so re-reading the same chat never brings it back (critic M1).
        val deleted = current.filter { it.id == caseId }
        val proofs = (gone(agentId) + deleted.map { it.sourceId }.filter { it.isNotEmpty() } + deleted.map { TEXT_TOMB + it.problem + " " + it.fix })
            .distinct().takeLast(GONE_MAX)
        atomicWrite(goneFile(agentId), JSONArray().apply { proofs.forEach { put(it) } }.toString())
        write(agentId, next)
        return true
    }

    private fun gone(agentId: String): List<String> = runCatching {
        val f = goneFile(agentId)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).map { arr.getString(it) }
    }.getOrDefault(emptyList())

    private fun goneFile(agentId: String) = File(File(root, safe(agentId)), GONE_FILE)

    private fun write(agentId: String, cases: List<VecuCase>) {
        val f = file(agentId)
        f.parentFile?.mkdirs()
        val json = JSONArray().apply {
            cases.forEach { c ->
                put(
                    JSONObject().put("id", c.id).put("problem", c.problem).put("cause", c.cause).put("fix", c.fix)
                        .put("createdAt", c.createdAt).put("verifiedBy", c.verifiedBy).put("sourceId", c.sourceId)
                        .apply { if (c.title.isNotEmpty()) put("title", c.title); c.seed?.let { put("seed", it) } },
                )
            }
        }.toString()
        atomicWrite(f, json)
    }

    /** Whole-file write through a tmp name unique to this write, so two writers never share one tmp file (critic S8). */
    private fun atomicWrite(f: File, text: String) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + "." + UUID.randomUUID() + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    private fun file(agentId: String) = File(File(root, safe(agentId)), FILE)

    companion object {
        const val FILE = "VECU.json"
        const val MAX = 40
        const val FIELD_MAX = 240
        const val GONE_FILE = "VECU_GONE.json"
        private const val TEXT_TOMB = "text:"
        /** B4H2: a seeded case's proof (its sourceId), « seed:<slug>/<case id> ». */
        const val SEED_TOMB = "seed:"
        const val GONE_MAX = 400

        fun clean(s: String): String = SecretScrub.scrub(s.replace("`", "").replace(Regex("\\s+"), " ").trim()).let { if (it.length > FIELD_MAX) BrainBrief.takeWhole(it, FIELD_MAX - 1) + "…" else it }

        /** Same id rule as the agent store: letters, digits and dashes only. */
        fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' }.ifEmpty { "x" }

        /** Nearly the same case: the two share at least 80 % of their terms (Jaccard over [CaseSearch.tokens]). */
        fun isDuplicate(a: String, b: String): Boolean {
            val x = CaseSearch.tokens(a).toSet()
            val y = CaseSearch.tokens(b).toSet()
            if (x.isEmpty() || y.isEmpty()) return a.trim().equals(b.trim(), ignoreCase = true)
            return (x intersect y).size.toDouble() / (x union y).size >= 0.8
        }
    }
}
