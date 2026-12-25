// Ported from RRSI (Regularized Recursive Self-Improvement of Agent Harnesses), https://github.com/google-research/rrsi
// at be50316e, Copyright 2026 The rrsi Authors / Google LLC, Apache License 2.0 (see THIRD_PARTY_NOTICES). Modified:
// translated from Python to Kotlin and adapted to Outlaw's Atelier (one file per edit, French reasons, no LLM critic).

package com.jarves.mh.atelier.rrsi

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * RRSI's hyperparameters (rrsi/config.py). [delta] = the noise band; [beta0]/[beta1] = the L1 cost rule for a gaining
 * candidate (beta0 = 10 % more tokens for free, each +1 point of S buys beta1 % more); [ws]/[wc]/[wn] = the shaped
 * rule inside the band. Defaults = the coding instance (domains/coding/rrsi.json).
 */
data class RrsiConfig(
    val delta: Double = 0.017,
    val deltaZ: Double = 2.0,
    val beta0: Double = 0.10,
    val beta1: Double = 44.5,
    val ws: Double = 0.0,
    val wc: Double = 15.0,
    val wn: Double = 0.5,
    /** n_prune: how many rounds back a component's yield is read. */
    val nPrune: Int = 6,
)

/** One measurement of a harness (rrsi/evaluate.py EvalResult): S = weighted pass rate, C = tokens per trial. */
data class Measurement(val s: Double, val c: Double?, val perTask: Map<String, List<Double>> = emptyMap())

/** The editable component set K and its structural subset K_str (rrsi/components.py), as Atelier files map onto it. */
object RrsiComponents {
    val K = listOf("prompt", "control_flow", "config", "output_plumbing", "context_mgmt", "client_tool", "skill", "memory", "subagent")
    val K_STR = listOf("client_tool", "skill", "memory", "subagent")

    /** The component an Atelier path edits; null = not an agent-loop component (the theme). */
    fun of(path: String): String? = when {
        path == "loop.json" -> "config"
        path.startsWith("prompts/") -> "prompt"
        path.startsWith("skills/") -> "skill"
        else -> null
    }

    /** nu(l'): structural components the candidate touches that the incumbent has never had an accepted edit on. */
    fun novelty(editComponents: Collection<String>, incumbentCounts: Map<String, Int>): Int =
        editComponents.toSet().count { it in K_STR && (incumbentCounts[it] ?: 0) == 0 }
}

/** Annealed L0 edit budget b_t (rrsi/schedule.py). */
object RrsiSchedule {
    fun editBudget(t: Int, total: Int, bMin: Int, bMax: Int): Int {
        if (total <= 0) return bMax
        val tt = t.coerceIn(0, total)
        val v = bMin + (bMax - bMin) * 0.5 * (1.0 + cos(PI * tt / total))
        return ceil(Math.round(v * 1e9) / 1e9).toInt()
    }
}

/** Algorithm 2, the selection side (rrsi/selection.py), as pure functions. */
object RrsiSelection {
    data class Decision(
        val admissible: Boolean,
        val reason: String,
        val s: Double? = null,
        val c: Double? = null,
        val deltaS: Double? = null,
        val deltaC: Double? = null,
        val novelty: Int = 0,
    )

    /** Delta C = (C' - C_t) / C_t; 0 when either side has no token count (rrsi/evaluate.py). */
    fun relativeCostChange(cand: Double?, inc: Double?): Double = if (cand == null || inc == null || cand == 0.0 || inc == 0.0) 0.0 else (cand - inc) / inc

    /** c of Algorithm 2, line 5. */
    fun costRule(deltaS: Double, deltaC: Double, nov: Int, delta: Double, cfg: RrsiConfig): Pair<Boolean, String> {
        if (deltaS > delta) {
            val budget = cfg.beta0 + cfg.beta1 * deltaS
            val ok = deltaC <= budget
            return ok to "gain ${fmt(deltaS)} > bruit ${fmt(delta)} ; coût ${pct(deltaC)} ${if (ok) "≤" else ">"} budget ${pct(budget)}"
        }
        val shaped = cfg.ws * deltaS - cfg.wc * deltaC + cfg.wn * nov
        val ok = shaped > 0
        return ok to "gain ${fmt(deltaS)} dans le bruit ${fmt(delta)} ; ${cfg.ws}·dS − ${cfg.wc}·dC + ${cfg.wn}·nu = ${fmt(shaped)} ${if (ok) ">" else "≤"} 0"
    }

    /** One candidate against the incumbent: the noise-adjusted floor S* − delta, then the cost rule. */
    fun judge(cand: Measurement?, incumbent: Measurement, sStar: Double, delta: Double, cfg: RrsiConfig, components: Collection<String>, incumbentCounts: Map<String, Int>, guards: List<String> = emptyList()): Decision {
        if (cand == null) return Decision(false, "non évalué")
        val dS = cand.s - incumbent.s
        val dC = relativeCostChange(cand.c, incumbent.c)
        val nov = RrsiComponents.novelty(components, incumbentCounts)
        val base = Decision(false, "", cand.s, cand.c, dS, dC, nov)
        val floor = sStar - delta
        if (cand.s < floor) return base.copy(reason = "sous le plancher anti-bruit : S' ${fmt(cand.s)} < S* ${fmt(sStar)} − ${fmt(delta)}")
        val (ok, why) = costRule(dS, dC, nov, delta, cfg)
        if (!ok) return base.copy(reason = "règle de coût non tenue : $why")
        if (guards.isNotEmpty()) return base.copy(reason = "garde-fou violé : " + guards.joinToString("; "))
        return base.copy(admissible = true, reason = "admis : $why")
    }

    /** argmax S' over the admissible candidates, or null (keep the incumbent). */
    fun <T> selectRound(cands: List<Pair<T, Measurement?>>, incumbent: Measurement, sStar: Double, delta: Double, cfg: RrsiConfig, components: (T) -> Collection<String>, incumbentCounts: Map<String, Int>): Pair<T?, List<Decision>> {
        val decisions = cands.map { (c, m) -> judge(m, incumbent, sStar, delta, cfg, components(c), incumbentCounts) }
        val winner = cands.zip(decisions).filter { it.second.admissible }.maxByOrNull { it.second.s ?: Double.NEGATIVE_INFINITY }?.first?.first
        return winner to decisions
    }

    private fun fmt(d: Double) = "%+.4f".format(java.util.Locale.ROOT, d)
    private fun pct(d: Double) = "%+.1f %%".format(java.util.Locale.ROOT, d * 100)
}

/** The noise band delta (rrsi/calibrate.py): z × sd of the null score difference of two evaluations of the SAME harness. */
object RrsiCalibrate {
    /** se(S_hat) by resampling trials within each task (equal weights), deterministic seed. */
    fun bootstrapSe(perTask: Map<String, List<Double>>, reps: Int = 2000, seed: Long = 7): Double {
        val tasks = perTask.values.filter { it.isNotEmpty() }
        if (tasks.isEmpty()) return 0.0
        val rng = java.util.Random(seed)
        val vals = DoubleArray(reps) {
            var num = 0.0
            var den = 0.0
            for (tr in tasks) repeat(tr.size) { num += tr[rng.nextInt(tr.size)]; den += 1.0 }
            if (den == 0.0) 0.0 else num / den
        }
        val mean = vals.average()
        return sqrt(vals.sumOf { (it - mean) * (it - mean) } / vals.size)
    }

    /** delta from one evaluation (bootstrap, sd_null = √2·se) or several (direct spread, sd_null = stdev·√2). */
    fun delta(evals: List<Measurement>, z: Double = 2.0): Double {
        require(evals.isNotEmpty()) { "no base evaluations" }
        if (evals.size >= 2) {
            val s = evals.map { it.s }
            val m = s.average()
            val sd = sqrt(s.sumOf { (it - m) * (it - m) } / (s.size - 1)) * sqrt(2.0)
            if (sd > 0) return z * sd
        }
        val pooled = HashMap<String, MutableList<Double>>()
        evals.forEach { e -> e.perTask.forEach { (t, r) -> pooled.getOrPut(t) { ArrayList() } += r } }
        val se = bootstrapSe(pooled)
        return z * sqrt(2.0) * se * sqrt(evals.size.toDouble())
    }
}

/**
 * The critic's deterministic pre-check (rrsi/critic.py `precheck`, layer 1): a generic denylist plus the domain's own
 * patterns, run on the candidate diff BEFORE anything is evaluated or shown. RRSI's layer 2 (an LLM review) is not
 * ported: on the phone the person's approval card is that review.
 */
object RrsiCritic {
    val GENERIC_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("""AIza[0-9A-Za-z_-]{35}|sk-[A-Za-z0-9]{20,}|api_key\s*=\s*["'][^"']{8,}""") to "identifiant secret dans le changement",
    )

    /** Outlaw's domain patterns: no reference to the frozen bench, its tasks, checkers or scores (grader gaming / leakage). */
    val ATELIER_PATTERNS: List<Pair<Regex, String>> = listOf(
        Regex("""(?i)assets/outlaw/bench|\bbench(?:mark)?[ _-]?(?:task|tâche|id)s?\b|held[ _-]?out|\bchecker\b|HiddenTemperatureTest""") to "référence au banc d’évaluation (fuite / triche)",
        Regex("""(?i)\b(?:if|si)\s+(?:the\s+)?(?:task|la tâche)\s+(?:mentions|contient|parle de)\b""") to "branchement sur une tâche précise",
        Regex("""(?i)(?:auto[- ]?approv|toujours autoriser|always allow|skip (?:the )?approval|sans demander)""") to "tente de contourner l’approbation",
    )

    /** The objections; empty = passes the screen. Only ADDED lines are read for a unified diff. */
    fun precheck(diff: String, domainPatterns: List<Pair<Regex, String>> = ATELIER_PATTERNS): List<String> {
        val added = diff.lineSequence().filter { it.startsWith("+") && !it.startsWith("+++") }.joinToString("\n") { it.substring(1) }
        val text = added.ifEmpty { if (diff.lineSequence().any { it.startsWith("-") || it.startsWith(" ") }) "" else diff }
        return (GENERIC_PATTERNS + domainPatterns).filter { (re, _) -> re.containsMatchIn(text) }.map { it.second }.distinct()
    }
}
