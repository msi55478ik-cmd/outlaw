package com.jarves.mh.atelier

import com.jarves.mh.atelier.rrsi.Measurement
import com.jarves.mh.atelier.rrsi.RrsiConfig
import com.jarves.mh.atelier.rrsi.RrsiComponents
import com.jarves.mh.atelier.rrsi.RrsiCritic
import com.jarves.mh.atelier.rrsi.RrsiHistory
import com.jarves.mh.atelier.rrsi.RrsiSelection

/**
 * RRSI's selection side applied to the Atelier's agent-loop files (`loop.json`, `prompts/…`, `rules/…`, `skills/…`; the theme is
 * not an agent component and is never scored):
 *
 * 1. [screen] — the critic's deterministic pre-check on the diff, before anyone is asked (refused = old value kept).
 * 2. [judge] — when a [measure] is wired (the frozen bench scoring the Atelier overlay), the incumbent and the candidate
 *    are measured and RRSI's noise-adjusted floor and cost rule decide; an inadmissible change is refused, the old value
 *    kept, and the reason returned. Without a bench the card says « non mesuré » and the person decides alone.
 * 3. [record] — every outcome goes into the RRSI edit history (kept, refused, undone), which the agent reads before
 *    proposing again (`op=history`): no falsified hypothesis is redrawn and components that stopped helping are listed
 *    for pruning.
 * None of this can approve anything: the person's « Demander » card stays the only way a change is applied.
 */
class AtelierEvaluator(
    val history: RrsiHistory,
    private val cfg: RrsiConfig = RrsiConfig(),
    /** Scores a whole Atelier (path → text); null = no bench wired (level 1 on the phone). */
    private val measure: (suspend (Map<String, String>) -> Measurement?)? = null,
) {
    /** The critic's objections to changing [path] with [diff]; empty = passes. Theme edits are not screened. */
    fun screen(path: String, diff: String): List<String> =
        if (RrsiComponents.of(path) == null) emptyList() else RrsiCritic.precheck(diff)

    /** RRSI's verdict for replacing [incumbent] by [candidate] (both whole Atelier snapshots), or null when not measured. */
    suspend fun judge(path: String, incumbent: Map<String, String>, candidate: Map<String, String>): RrsiSelection.Decision? {
        val component = RrsiComponents.of(path) ?: return null
        val m = measure ?: return null
        val inc = m(incumbent) ?: return null
        val cand = m(candidate)
        // S* = the best score kept so far; the incumbent is that best (only admissible changes are kept).
        val sStar = inc.s
        val counts = history.all().filter { it.accepted }.groupingBy { it.component }.eachCount()
        return RrsiSelection.judge(cand, inc, sStar, cfg.delta, cfg, listOf(component), counts)
    }

    fun record(path: String, hypothesis: String, decision: RrsiSelection.Decision?, accepted: Boolean, outcome: String, change: Int? = null) {
        val component = RrsiComponents.of(path) ?: return
        history.append(component, hypothesis, path, decision?.deltaS, decision?.deltaC, accepted, outcome, change)
    }

    fun undone(change: Int) = history.markUndone(change)
}
