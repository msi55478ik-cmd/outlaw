package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.context.ShadowGitCheckpointer
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The change the critic reviews. */
fun interface DiffSource {
    suspend fun diff(context: ToolContext, changedPaths: List<String>): String
}

/**
 * The change as the files the run changed, read in-process (RV-H4 MUST 1): NO git and no other command ever runs in
 * the project for the critic. The project's own `.git/config` / `.gitattributes` can make a plain `git diff` or
 * `git ls-files` execute commands (core.fsmonitor, filter drivers, diff textconv), so the project's git is never
 * called on this READ path. [CheckpointDiffSource] gives the real unified diff from H5's app-owned shadow repository.
 * Clipped for 4G and the critic's context.
 */
class WorkspaceDiffSource(private val maxChars: Int = 24_000) : DiffSource {
    override suspend fun diff(context: ToolContext, changedPaths: List<String>): String = withContext(Dispatchers.IO) {
        val root = context.hostWorkspace
        SubAgentReports.clip(changedPaths.distinct().joinToString("") { fileBlock(root, it) }, maxChars)
    }

    private fun fileBlock(root: File, rel: String): String {
        val f = File(root, rel)
        val inside = runCatching { f.canonicalPath.startsWith(root.canonicalPath + File.separator) }.getOrDefault(false)
        if (!inside) return ""
        val body = if (f.isFile && f.length() < 200_000) runCatching { f.readText() }.getOrDefault("(unreadable)") else "(deleted or too big)"
        return "\n=== $rel (current content) ===\n$body\n"
    }
}

/**
 * The run's real unified diff, from H5's [ShadowGitCheckpointer] (an app-owned `--git-dir`, an empty dedicated git
 * config, no hooks: the project's `.git` and its config are never read). The base is the run's FIRST checkpoint (the
 * loop snapshots « Avant <outil> » before each write), found among the checkpoints taken since [startOf] the run. No
 * checkpoint (nothing written through the loop, git missing) → [fallback], the changed files' current text.
 */
class CheckpointDiffSource(
    private val checkpointer: ShadowGitCheckpointer,
    private val startOf: (runId: String) -> Long?,
    private val fallback: DiffSource = WorkspaceDiffSource(),
    /** Checkpoint ids that existed when the run started (a previous run's « Avant … » of the same second is not a base). */
    private val existedBefore: (runId: String) -> Set<String> = { emptySet() },
    private val maxChars: Int = 24_000,
) : DiffSource {
    override suspend fun diff(context: ToolContext, changedPaths: List<String>): String {
        val start = startOf(context.runId)
        if (start != null) {
            val floor = start / 1000 * 1000
            val patch = try {
                // list() is newest first: the last one taken since the run started is the run's first checkpoint.
                val old = existedBefore(context.runId)
                val base = checkpointer.list(context).filter {
                    it.createdAtMillis >= floor && it.id.startsWith(ShadowGitCheckpointer.GIT_PREFIX) && !it.label.startsWith(TrailingStop.BEST_LABEL) && it.id !in old
                }.lastOrNull()
                if (base == null) "" else checkpointer.patch(context, base, maxChars)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            if (patch.isNotBlank()) return SubAgentReports.clip(patch, maxChars)
        }
        return fallback.diff(context, changedPaths)
    }
}

/** One critic finding after Find → Verify → Dedupe. */
data class CriticFinding(val severity: String, val where: String, val text: String, val status: String = "UNCHECKED") {
    val blocking: Boolean get() = severity != "low" && status in setOf("CONFIRMED", "PLAUSIBLE", "UNCHECKED")
}

data class CriticReview(
    val score: Int?,
    val findings: List<CriticFinding>,
    val refuted: Int,
    /** False when the critic did not produce a usable verdict (failed run, no SCORE, nothing parseable): never an approval. */
    val usable: Boolean,
)

/**
 * The critic (scope 22, NATIVE_HARNESS §9 HX0b): a SECOND agent, a separate child run with the CRITIC role (optionally on
 * a second provider, diff only), reviews the change; its findings go through a fact-checker child that refutes the
 * ones the code contradicts (Find → Verify → Dedupe, RI2); duplicates are merged. The main agent never grades itself:
 * the review is parsed from the children's answers, and an unusable review approves nothing.
 */
class CriticLoop(
    private val runner: OutlawSubAgentRunner,
    private val criticProvider: ProviderConfig? = null,
    private val verifyFindings: Boolean = true,
) {
    suspend fun review(parent: RunInput, diff: String, emit: suspend (EngineEvent) -> Unit): CriticReview {
        if (diff.isBlank()) return CriticReview(null, emptyList(), 0, usable = false)
        val find = runner.spawnKind(
            parent, SubAgentKind.CRITIC,
            "The request was:\n${parent.prompt.take(2_000)}\n\nThe change:\n$diff",
            emit, criticProvider,
        )
        val score = CriticParsing.score(find.summary)
        var found = CriticParsing.findings(find.summary)
        val usable = find.end in OK_ENDS && (score != null || found.isNotEmpty())
        if (!usable) return CriticReview(score, found, 0, usable = false)
        var refuted = 0
        if (verifyFindings && found.isNotEmpty()) {
            val claims = found.joinToString("\n") { "- [${it.where}] ${it.text}" }
            val check = runner.spawnKind(
                parent, SubAgentKind.FACT_CHECKER,
                "Each line claims a problem in this change. Check each one against the code.\n$claims\n\nThe change:\n$diff",
                emit,
            )
            val verdicts = CriticParsing.claims(check.summary)
            if (check.end in OK_ENDS && verdicts.size == found.size) {
                found = found.mapIndexed { i, f -> f.copy(status = verdicts[i]) }
                refuted = found.count { it.status == "REFUTED" }
                found = found.filter { it.status != "REFUTED" }
            }
        }
        return CriticReview(score, CriticParsing.dedupe(found), refuted, usable = true)
    }

    companion object {
        private val OK_ENDS = setOf(RunEnd.DONE, RunEnd.VERIFIED, RunEnd.UNVERIFIED)
    }
}

/** Parsing and dedupe of critic answers. Pure. */
object CriticParsing {
    private val findingLine = Regex("""^FINDING\|\s*(high|medium|low)\s*\|([^|]*)\|(.+)$""", RegexOption.IGNORE_CASE)
    private val scoreLine = Regex("""^SCORE\|\s*(\d{1,2})""", RegexOption.IGNORE_CASE)
    private val claimLine = Regex("""^CLAIM\|\s*(CONFIRMED|PLAUSIBLE|NEEDS_EVIDENCE|REFUTED)\s*\|""", RegexOption.IGNORE_CASE)

    private fun lines(text: String) = text.lines().map { it.trim().trimStart('-', '*', ' ') }

    fun score(text: String): Int? = lines(text).firstNotNullOfOrNull { scoreLine.find(it)?.groupValues?.get(1)?.toIntOrNull() }?.coerceIn(0, 10)

    fun findings(text: String): List<CriticFinding> = lines(text).mapNotNull { l ->
        findingLine.find(l)?.let { m -> CriticFinding(m.groupValues[1].lowercase(), m.groupValues[2].trim(), m.groupValues[3].trim()) }
    }

    fun claims(text: String): List<String> = lines(text).mapNotNull { claimLine.find(it)?.groupValues?.get(1)?.uppercase() }

    /** Same file, lines within 3 of each other and ≥ 60 % shared words = one finding (the most severe is kept). */
    fun dedupe(findings: List<CriticFinding>): List<CriticFinding> {
        val out = mutableListOf<CriticFinding>()
        for (f in findings.sortedBy { rank(it.severity) }) {
            if (out.none { same(it, f) }) out += f
        }
        return out
    }

    private fun rank(s: String) = when (s) { "high" -> 0; "medium" -> 1; else -> 2 }

    private fun same(a: CriticFinding, b: CriticFinding): Boolean {
        val (fa, la) = where(a.where)
        val (fb, lb) = where(b.where)
        if (fa != fb) return false
        if (la != null && lb != null && kotlin.math.abs(la - lb) > 3) return false
        val wa = words(a.text)
        val wb = words(b.text)
        if (wa.isEmpty() || wb.isEmpty()) return false
        return wa.intersect(wb).size.toDouble() / wa.union(wb).size >= 0.6
    }

    private fun where(w: String): Pair<String, Int?> {
        val i = w.lastIndexOf(':')
        return if (i > 0) w.substring(0, i).trim() to w.substring(i + 1).trim().takeWhile { it.isDigit() }.toIntOrNull() else w.trim() to null
    }

    private fun words(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}_]+")).filter { it.length > 2 }.toSet()

    fun render(findings: List<CriticFinding>): String =
        findings.joinToString("\n") { "- [${it.severity}] ${it.where}: ${it.text}${if (it.status != "UNCHECKED") " (${it.status.lowercase()})" else ""}" }
}

/**
 * The « Vérifié » gate with the critic (scope 13 + 22): the real check first ([inner], the [ShellVerifiedGate]); on a
 * pass, or when the project has no check, the critic reviews the diff. Blocking findings (high/medium, not refuted)
 * come back as a Failed verdict, so the loop runs a bounded fix round with them; the critic stops blocking after
 * [maxRounds] reviews or once its score reaches [bar]. The verdict is never better than [inner]'s: no check = never
 * VERIFIED, whatever the critic says. Each scored round feeds [trailing] (stop suiveur).
 */
class CriticVerifiedGate(
    private val inner: VerifiedGate,
    private val critic: CriticLoop,
    private val hub: SubAgentHub,
    private val evidence: RunEvidence,
    private val diffs: DiffSource,
    private val trailing: TrailingStop? = null,
    private val bar: Int = 9,
    private val maxRounds: Int = 3,
) : VerifiedGate {
    private val rounds = ConcurrentHashMap<String, Int>()

    /** Frees the run's round counter (H4Kit.run's finally, RV-H4 SHOULD 4). */
    fun forget(runId: String) { rounds.remove(runId) }

    override suspend fun verify(context: ToolContext): VerifyVerdict {
        val base = inner.verify(context)
        val parent = hub[context.runId]
        if (base is VerifyVerdict.Failed) {
            trailing?.record(context, 0)
            return base
        }
        if (parent == null || (base !is VerifyVerdict.Passed && base != VerifyVerdict.NoCheck)) return base
        val n = rounds.merge(context.runId, 1) { a, b -> a + b } ?: 1
        if (n > maxRounds) return base
        val review = critic.review(parent.input, diffs.diff(context, evidence.changedPaths(context.runId)), parent.emit)
        if (!review.usable) {
            parent.emit(EngineEvent.Note(context.runId, "Critique", "Pas d’avis exploitable : le critique n’a rien approuvé"))
            return base
        }
        val blocking = review.findings.filter { it.blocking }
        val score = review.score ?: if (blocking.isEmpty()) 10 else 5
        parent.emit(
            EngineEvent.Note(
                context.runId, "Critique",
                "Note $score/10 · ${blocking.size} point(s) bloquant(s)" + if (review.refuted > 0) " · ${review.refuted} réfuté(s)" else "",
            ),
        )
        val stop = trailing?.record(context, score) ?: false
        if (stop) return base
        if (blocking.isNotEmpty() && score < bar && n < maxRounds) {
            return VerifyVerdict.Failed(
                "critique",
                "A second agent reviewed your change (score $score/10). Fix these points, or explain in one line why one is wrong:\n" +
                    CriticParsing.render(blocking),
            )
        }
        return base
    }
}
