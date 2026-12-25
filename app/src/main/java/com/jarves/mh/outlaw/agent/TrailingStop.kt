package com.jarves.mh.outlaw.agent

import com.jarves.mh.outlaw.context.CheckpointRef
import com.jarves.mh.outlaw.context.Checkpointer
import com.jarves.mh.outlaw.tool.ToolContext
import java.util.concurrent.ConcurrentHashMap

/**
 * « Stop suiveur » (scope 22, CROSS_IDEAS: the trailing stop of a trader). Each scored round (the « Vérifié » check
 * and the critic: 0 when the check fails, else the critic's 0–10) is recorded; a new best is checkpointed as « Meilleur
 * point ». When [dropsToStop] rounds in a row score below the best, the run is soft-stopped through its [RunControls]
 * entry and the person is offered « Revenir au meilleur point » ([best] + Checkpointer.restore).
 */
class TrailingStop(
    private val checkpointer: Checkpointer?,
    private val controls: RunControls?,
    private val notify: suspend (runId: String, title: String, detail: String) -> Unit = { _, _, _ -> },
    private val dropsToStop: Int = 2,
) {
    data class Best(val score: Int, val checkpoint: CheckpointRef?)

    private class State {
        var best: Best? = null
        var drops = 0
    }

    private val states = ConcurrentHashMap<String, State>()

    /** Records one round; true = the run was stopped now. */
    suspend fun record(context: ToolContext, score: Int): Boolean {
        val s = states.getOrPut(context.runId) { State() }
        val best = s.best
        if (best == null || score > best.score) {
            val ref = runCatching { checkpointer?.snapshot(context, "$BEST_LABEL (note $score/10)") }.getOrNull()
            s.best = Best(score, ref ?: best?.checkpoint)
            s.drops = 0
            return false
        }
        if (score < best.score) s.drops++ else s.drops = 0
        if (s.drops < dropsToStop) return false
        controls?.get(context.runId)?.requestStop()
        notify(
            context.runId, TITLE,
            "La note recule depuis $dropsToStop tours (meilleure : ${best.score}/10, dernière : $score/10). " +
                if (best.checkpoint != null) "« Revenir au meilleur point » est possible." else "Aucun point de sauvegarde.",
        )
        return true
    }

    fun best(runId: String): Best? = states[runId]?.best

    /** « Revenir au meilleur point »: restores the best round's checkpoint; the restored paths, or null when there is none. */
    suspend fun restoreBest(context: ToolContext): List<String>? {
        val ref = states[context.runId]?.best?.checkpoint ?: return null
        return checkpointer?.restore(context, ref)
    }

    fun forget(runId: String) { states.remove(runId) }

    private val retired = java.util.ArrayDeque<String>()

    /**
     * The run ended (H4Kit.run's finally, RV-H4 SHOULD 4): its state is freed, except the best point of the newest
     * [keepRetired] runs, which « Revenir au meilleur point » still needs after a soft stop.
     */
    fun retire(runId: String, keepRetired: Int = 16) {
        val s = states[runId] ?: return
        if (s.best?.checkpoint == null) { states.remove(runId); return }
        synchronized(retired) {
            retired.remove(runId)
            retired.addLast(runId)
            while (retired.size > keepRetired) states.remove(retired.removeFirst())
        }
    }

    companion object {
        const val TITLE = "Stop suiveur"
        const val BEST_LABEL = "Meilleur point"
    }
}
