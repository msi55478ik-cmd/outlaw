package com.jarves.mh.outlaw.selfimprove

import java.io.File

/**
 * The frozen eval bench as the self-improvement controller sees it (lane H4 owns this interface; lane HB implements it
 * in outlaw/bench/, e.g. BenchRunnerPort). The bench, its tasks, its checkers and its held-out split are FROZEN: the agent
 * can neither read the held-out task text nor edit any bench file ([isFrozen]); scores are computed outside its reach.
 */
enum class BenchSplit { HELD_IN, HELD_OUT }

/** [hash]: sha256 of the tasks + scorer + checkers; two scores are comparable only under the same hash. Ids only, never task text. */
data class BenchManifest(
    val benchId: String,
    val hash: String,
    val heldIn: List<String>,
    val heldOut: List<String>,
)

data class BenchScore(
    val benchHash: String,
    val split: BenchSplit,
    val passed: Int,
    val total: Int,
    val tokens: Long,
    val wallMs: Long,
    val perTask: Map<String, Boolean>,
) {
    val rate: Double get() = if (total <= 0) 0.0 else passed.toDouble() / total
}

interface BenchPort {
    suspend fun manifest(): BenchManifest

    /**
     * Scores the harness overlay at [harnessDir] (read-only to the bench: rules/, vaccins/, skills/, tools/, OUTLAW.md) on
     * [split], at most [maxTasks] tasks. Pass = the frozen checker's exit 0, never the model's claim.
     */
    suspend fun score(harnessDir: File, split: BenchSplit, maxTasks: Int = Int.MAX_VALUE): BenchScore

    /** True for every bench, scorer and checker file: the self-edit path guard refuses them. */
    fun isFrozen(path: File): Boolean
}
