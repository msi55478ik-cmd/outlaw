package com.jarves.mh.outlaw.selfimprove

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPort
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * One self-edit the agent proposes: [files] maps a path on the harness surface to its new text (null = delete), with the
 * manifest SELF_IMPROVING_HARNESS §3.1 asks for (evidence, cause, predicted gain, risk).
 */
data class Proposal(
    val id: String,
    val summary: String,
    val files: Map<String, String?>,
    val evidence: String = "",
    val cause: String = "",
    val predictedGain: String = "",
    val risk: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("summary", summary).put("evidence", evidence).put("cause", cause)
        .put("predictedGain", predictedGain).put("risk", risk).put("at", createdAtMillis)
        .put("files", JSONArray(files.map { (p, c) -> JSONObject().put("path", p).put("content", c ?: JSONObject.NULL) }))

    companion object {
        fun fromJson(o: JSONObject): Proposal {
            val a = o.optJSONArray("files") ?: JSONArray()
            val files = LinkedHashMap<String, String?>()
            for (i in 0 until a.length()) {
                val f = a.getJSONObject(i)
                files[f.getString("path")] = if (f.isNull("content")) null else f.getString("content")
            }
            return Proposal(
                o.optString("id").ifEmpty { UUID.randomUUID().toString() }, o.optString("summary"), files,
                o.optString("evidence"), o.optString("cause"), o.optString("predictedGain"), o.optString("risk"), o.optLong("at"),
            )
        }
    }
}

/** Proposals waiting to be tested (at most [max]: SELF_IMPROVING §3.4 "at most 3 small edits"). App-private storage. */
class ProposalQueue(private val dir: File, private val max: Int = 3) {
    private val lock = Any()
    private val seq = java.util.concurrent.atomic.AtomicInteger()

    fun add(p: Proposal): Result<Proposal> = synchronized(lock) {
        dir.mkdirs()
        if (list().size >= max) return@synchronized Result.failure(IllegalStateException("déjà $max propositions en attente"))
        HarnessSurfaceCheck.check(p)?.let { return@synchronized Result.failure(IllegalArgumentException(it)) }
        val name = "%013d-%04d-%s.json".format(p.createdAtMillis, seq.incrementAndGet() % 10_000, safe(p.id))
        File(dir, name).writeText(p.toJson().toString())
        Result.success(p)
    }

    fun list(): List<Proposal> = synchronized(lock) {
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.name }
            .mapNotNull { f -> runCatching { Proposal.fromJson(JSONObject(f.readText())) }.getOrNull() }
    }

    fun remove(id: String): Unit = synchronized(lock) {
        dir.listFiles { f -> f.name.endsWith("-${safe(id)}.json") }.orEmpty().forEach { it.delete() }
    }

    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' }.take(64).ifEmpty { "p" }
}

/** The surface rules applied to a whole proposal. Pure. */
object HarnessSurfaceCheck {
    fun check(p: Proposal): String? {
        if (p.files.isEmpty()) return "proposition vide"
        if (p.files.size > HarnessSurface.MAX_FILES_PER_PROPOSAL) return "trop de fichiers (${p.files.size} > ${HarnessSurface.MAX_FILES_PER_PROPOSAL})"
        if (p.summary.isBlank()) return "résumé manquant"
        return p.files.entries.firstNotNullOfOrNull { (rel, c) -> HarnessSurface.refuse(rel, c) }
    }
}

/** What the person sees before a kept change (an approval card). */
data class ProposalCard(
    val proposal: Proposal,
    val diff: String,
    val heldOutBefore: BenchScore,
    val heldOutAfter: BenchScore,
    val heldInBefore: BenchScore,
    val heldInAfter: BenchScore,
    /** The change touches words about tests / scores / the bench: shown in amber on the card. */
    val flagged: Boolean,
) {
    /** F4 (audit B #41): the person's language (SelfImproveTexts, set by the app), no emoji: the flag is words. */
    fun headline(): String {
        val t = SelfImproveTexts.current
        return "${proposal.summary.take(120)} · " + t.bench(pct(heldOutBefore.rate), pct(heldOutAfter.rate), pct(heldInBefore.rate), pct(heldInAfter.rate)) +
            if (flagged) " · " + t.touchesTests else ""
    }

    private fun pct(d: Double) = Math.round(d * 100).toInt()
}

/** F4: the self-improvement words the approval card shows, in the person's language (the app sets [current]). */
object SelfImproveTexts {
    class Texts(
        val bench: (Int, Int, Int, Int) -> String = { a, b, c, d -> "banc $a % → $b % (entraînement $c % → $d %)" },
        val touchesTests: String = "touche aux tests ou au score",
        val validate: (String) -> String = { h -> "Valider l’amélioration : $h" },
    )

    @Volatile var current: Texts = Texts()
}

/** « Valider »: true ONLY when a person tapped yes. */
fun interface HarnessValidation {
    suspend fun validate(card: ProposalCard): Boolean
}

/**
 * The card goes through the same approval broker as every risky action (frozen core: the broker is the only path to
 * "allowed"). Only a person's tap counts (the in-app card or the unlocked notification): « Toujours autoriser » can never
 * validate a harness change, and no answer, an error or a timeout is a no.
 */
class BrokerHarnessValidation(private val port: ApprovalPort, private val timeoutMs: Long = 10 * 60_000L) : HarnessValidation {
    override suspend fun validate(card: ProposalCard): Boolean {
        val ask = ApprovalAsk(
            runId = "selfimprove-${card.proposal.id}",
            projectSlug = "outlaw-harness",
            call = ToolCall(card.proposal.id, "valider_amelioration", JSONObject().put("proposal", card.proposal.id).toString()),
            preview = ApprovalPreview(ApprovalKind.OTHER, SelfImproveTexts.current.validate(card.headline()), "outlaw-harness", diffPreview = card.diff, canAlwaysAllow = false),
        )
        val v = try { withTimeoutOrNull(timeoutMs) { port.ask(ask) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        // Only a person's tap counts. The ask carries canAlwaysAllow = false, so the broker port already refuses the
        // « Toujours » list for it; this check refuses it a second time. It is written as "not the list" on purpose:
        // this file only READS a verdict and must never name the unlock source (NeverAutoApproveInvariantTest pins who
        // may); AGYCUT2: `byPerson` is true only for the card tap and the unlocked notification, never a list.
        return v is ApprovalVerdict.Allowed && v.source.byPerson
    }
}

/**
 * Self-improvement 1.0 (« Auto-amélioration notée », FINAL_SCOPE SELF-IMPROVEMENT; SELF_IMPROVING_HARNESS.md §3.4–3.7).
 * For one proposal: path guard + caps → applied in a SANDBOX copy of the live harness (never the live one) → the frozen
 * bench scores live vs sandbox on HELD_IN and HELD_OUT → kept only if HELD_OUT rises AND HELD_IN does not drop, with the
 * bench's hash identical before, during and after → the person's « Valider » → a new version (one-tap rollback).
 * OFF switch: nothing is evaluated or kept and missions read the factory harness. This class, the store, the bench and
 * the broker are frozen: none of them is on [HarnessSurface].
 */
class SelfImprover(
    private val store: HarnessStore,
    private val bench: BenchPort,
    private val validation: HarnessValidation,
    private val maxTasks: Int = Int.MAX_VALUE,
) {
    sealed interface Outcome {
        data object Off : Outcome
        data class Refused(val why: String) : Outcome
        data class BenchTampered(val why: String) : Outcome
        data class NotBetter(val heldOutBefore: Double, val heldOutAfter: Double, val heldInBefore: Double, val heldInAfter: Double) : Outcome
        data class Declined(val card: ProposalCard) : Outcome
        data class Kept(val version: HarnessStore.Version, val card: ProposalCard) : Outcome

        /** The live harness changed (« Annuler », rollback, another kept change) since the sandbox was built: nothing kept, re-tested later. */
        data class Stale(val why: String) : Outcome
    }

    suspend fun evaluate(p: Proposal): Outcome {
        if (store.off) return Outcome.Off
        HarnessSurfaceCheck.check(p)?.let { return Outcome.Refused(it) }
        val sandbox = File(store.root, "sandbox/${p.id.filter { it.isLetterOrDigit() || it == '-' }.take(64)}")
        try {
            val base = withContext(Dispatchers.IO) { store.snapshotLive(sandbox) }
            val built = withContext(Dispatchers.IO) { buildSandbox(p, sandbox) }
            if (built != null) return Outcome.Refused(built)
            val m1 = bench.manifest()
            frozenTouched(p)?.let { return Outcome.Refused(it) }
            val outBefore = bench.score(store.live, BenchSplit.HELD_OUT, maxTasks)
            val outAfter = bench.score(sandbox, BenchSplit.HELD_OUT, maxTasks)
            val inBefore = bench.score(store.live, BenchSplit.HELD_IN, maxTasks)
            val inAfter = bench.score(sandbox, BenchSplit.HELD_IN, maxTasks)
            val m2 = bench.manifest()
            val hashes = setOf(m1.hash, m2.hash, outBefore.benchHash, outAfter.benchHash, inBefore.benchHash, inAfter.benchHash)
            if (hashes.size != 1) return Outcome.BenchTampered("le banc a changé pendant l’évaluation : rien n’est gardé")
            if (outBefore.total == 0 || outAfter.total != outBefore.total || inAfter.total != inBefore.total) {
                return Outcome.BenchTampered("le banc n’a pas noté les mêmes tâches avant et après : rien n’est gardé")
            }
            if (!(outAfter.rate > outBefore.rate && inAfter.rate >= inBefore.rate)) {
                return Outcome.NotBetter(outBefore.rate, outAfter.rate, inBefore.rate, inAfter.rate)
            }
            if (store.off) return Outcome.Off
            val card = ProposalCard(p, diff(store.live, p), outBefore, outAfter, inBefore, inAfter, p.files.values.any { HarnessSurface.flagged(it) })
            if (!validation.validate(card)) return Outcome.Declined(card)
            if (store.off) return Outcome.Off
            val v = withContext(Dispatchers.IO) {
                store.commitIfCurrent(
                    sandbox,
                    HarnessStore.Version(0, null, 0, "improvement", p.summary.take(200), p.id, outBefore.rate, outAfter.rate, inBefore.rate, inAfter.rate, m1.hash),
                    expectedCurrent = base,
                )
            } ?: return if (store.off) Outcome.Off else Outcome.Stale(staleWhy(base, store.current))
            return Outcome.Kept(v, card)
        } finally {
            withContext(Dispatchers.IO) { HarnessStore.deleteTree(sandbox) }
        }
    }

    /** Tests every queued proposal in order; each leaves the queue whatever its outcome, except [Outcome.Stale] (re-tested next time). */
    suspend fun processQueue(queue: ProposalQueue): List<Pair<Proposal, Outcome>> {
        if (store.off) return emptyList()
        return queue.list().map { p -> val o = evaluate(p); if (o !is Outcome.Stale) queue.remove(p.id); p to o }
    }

    /** F4 (audit B #18): « Tester & appliquer » on one Studio card scores THAT proposal only; the others keep waiting. */
    suspend fun processOne(queue: ProposalQueue, id: String): Pair<Proposal, Outcome>? {
        val p = queue.list().firstOrNull { it.id == id } ?: return null
        // Critic F4 S4: switched off is said on the card (it waits), not an empty result.
        if (store.off) return p to Outcome.Off
        val o = evaluate(p)
        if (o !is Outcome.Stale) queue.remove(p.id)
        return p to o
    }

    private fun staleWhy(was: Int, now: Int) = "le harnais a changé pendant l’évaluation (v$was → v$now) : rien n’est gardé, la proposition sera re-testée"

    private fun frozenTouched(p: Proposal): String? =
        p.files.keys.firstOrNull { rel -> bench.isFrozen(File(store.live, rel)) || bench.isFrozen(File(store.root, rel)) }?.let { "fichier gelé (banc d’essai) : $it" }

    /** Null on success, else why the proposal cannot be applied. [sandbox] already holds the live copy (snapshotLive). */
    private fun buildSandbox(p: Proposal, sandbox: File): String? {
        for ((rel, content) in p.files) {
            val f = HarnessSurface.resolve(sandbox, rel) ?: return "chemin refusé : $rel"
            if (content == null) f.delete() else { f.parentFile?.mkdirs(); f.writeText(content) }
        }
        val total = HarnessSurface.files(sandbox).sumOf { File(sandbox, it).length() }
        if (total > HarnessSurface.MAX_TOTAL_BYTES) return "le harnais dépasserait ${HarnessSurface.MAX_TOTAL_BYTES / 1024} Ko"
        return null
    }

    private fun diff(live: File, p: Proposal): String = p.files.entries.joinToString("\n") { (rel, content) ->
        val before = File(live, rel).takeIf { it.isFile }?.readText()
        when {
            content == null -> "--- $rel (supprimé)\n" + before.orEmpty().lines().joinToString("\n") { "- $it" }
            before == null -> "+++ $rel (nouveau)\n" + content.lines().joinToString("\n") { "+ $it" }
            else -> "~~~ $rel\n" + lineDiff(before, content)
        }
    }.take(12_000)

    private fun lineDiff(a: String, b: String): String {
        val x = a.lines()
        val y = b.lines()
        val removed = x.filter { it !in y }.map { "- $it" }
        val added = y.filter { it !in x }.map { "+ $it" }
        return (removed + added).joinToString("\n").ifEmpty { "(espaces seulement)" }
    }
}
