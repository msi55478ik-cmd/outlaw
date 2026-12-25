package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.selfimprove.BenchManifest
import com.jarves.mh.outlaw.selfimprove.BenchPort
import com.jarves.mh.outlaw.selfimprove.BenchScore
import com.jarves.mh.outlaw.selfimprove.BenchSplit
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * The frozen bench as H4's self-improvement controller sees it ([BenchPort], owned by H4). A candidate harness folder
 * (rules/, vaccins/, skills/, tools/, OUTLAW.md) is loaded by the bench agent through HarnessLoader.forBench (lane W1),
 * exactly as production loads the live one; the active profile runs the tasks,
 * and the frozen checkers decide. Throws [BenchRefused] when a real-key run is not allowed (Wi-Fi, charger, opt-in) or
 * stopped at the data cap: a partial score is never returned, so it can never keep a change.
 */
class BenchRunnerPort(
    private val runner: BenchRunner,
    private val profile: () -> ModelProfile,
    private val agent: BenchAgent,
    private val replay: Boolean,
    private val conditions: () -> BenchConditions?,
    /** Folders the bench writes (sandboxes, judges, scores): frozen too. */
    private val frozenDirs: List<File>,
    /**
     * The agent that measures a harness folder (RV-HB W1 step 2): production = [NativeBenchAgent.withHarness], so the
     * score is the harness that ships. Default: a [NativeBenchAgent] given the folder, any other agent as it is.
     */
    private val agentFor: (File) -> BenchAgent = { dir -> (agent as? NativeBenchAgent)?.withHarness(dir) ?: agent },
) : BenchPort {
    override suspend fun manifest(): BenchManifest = BenchManifest(
        BenchTasks.BENCH_ID,
        BenchTasks.BENCH_HASH,
        BenchTasks.slice(BenchSlice.TRAIN).map { it.id },
        BenchTasks.slice(BenchSlice.HELD_OUT).map { it.id },
    )

    override suspend fun score(harnessDir: File, split: BenchSplit, maxTasks: Int): BenchScore {
        val slice = if (split == BenchSplit.HELD_OUT) BenchSlice.HELD_OUT else BenchSlice.TRAIN
        // The candidate reaches the agent through HarnessLoader.forBench (agentFor), never as files in the task project.
        val report = runner.run(profile(), slice, agentFor(harnessDir), replay, conditions(), emptyMap(), maxTasks, save = false)
        if (!report.complete) throw BenchRefused(report.results.lastOrNull { it.status == TaskStatus.SKIPPED }?.checkerOutput ?: "banc incomplet")
        val counted = report.results.filter { it.status != TaskStatus.SKIPPED }
        return BenchScore(
            benchHash = report.benchHash,
            split = split,
            passed = counted.count { it.status == TaskStatus.PASSED },
            total = counted.size,
            tokens = report.score.tokens,
            wallMs = report.millis,
            perTask = counted.associate { it.taskId to (it.status == TaskStatus.PASSED) },
        )
    }

    override fun isFrozen(path: File): Boolean {
        val p = canonical(path)
        if (p.invariantSeparatorsPath.contains("/assets/${BenchAssets.ROOT}/") || p.invariantSeparatorsPath.endsWith("/assets/${BenchAssets.ROOT}")) return true
        return frozenDirs.any { d -> val c = canonical(d); p == c || p.startsWith(c) }
    }

    companion object {
        const val MAX_OVERLAY_BYTES = 256L * 1024

        private fun canonical(f: File): File = runCatching { f.canonicalFile }.getOrDefault(f.absoluteFile)

        /**
         * The candidate folder as sandbox files: OUTLAW.md → OUTLAW.md, rules/ → .outlaw/rules/, vaccins/vaccins.md →
         * .outlaw/vaccins.md (other vaccins files → .outlaw/vaccins/), skills/ → .outlaw/skills/, tools/ → .outlaw/tools/.
         * Symlinks and anything else are ignored; more than [MAX_OVERLAY_BYTES] in total is refused.
         */
        fun overlayOf(harnessDir: File): Map<String, ByteArray> {
            val root = canonical(harnessDir)
            if (!root.isDirectory) return emptyMap()
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            root.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }.forEach { f ->
                if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return@forEach
                val rel = f.relativeTo(root).invariantSeparatorsPath
                val dest = target(rel) ?: return@forEach
                if (!OverlayPaths.allowed(dest)) return@forEach
                total += f.length()
                require(total <= MAX_OVERLAY_BYTES) { "harness overlay larger than ${MAX_OVERLAY_BYTES / 1024} kB" }
                out[dest] = f.readBytes()
            }
            return out
        }

        fun target(rel: String): String? = when {
            rel == "OUTLAW.md" -> "OUTLAW.md"
            rel == "vaccins/vaccins.md" -> ".outlaw/vaccins.md"
            rel.startsWith("rules/") || rel.startsWith("vaccins/") || rel.startsWith("skills/") || rel.startsWith("tools/") -> ".outlaw/$rel"
            else -> null
        }
    }
}
