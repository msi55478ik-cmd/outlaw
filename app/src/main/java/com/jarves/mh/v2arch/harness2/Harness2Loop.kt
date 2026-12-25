package com.jarves.mh.v2arch.harness2

import java.io.File

/**
 * Outlaw 2.0 item 4 — the Propose → Probe → Compose loop of Studio Harness², one iteration at a time:
 * 1. [propose]: the agent's candidate edit (1 or 2 harness files — the edit budget), reviewed by [HarnessCritic]; a refused
 *    candidate is logged (rejected) and never probed;
 * 2. [probe]: the bench result of the candidate (pass / fail + token delta), logged;
 * 3. [apply] / [rollback]: the person's « Appliquer » / « Rollback » on the Studio diff card. Apply writes the files and keeps
 *    the previous versions in `.outlaw-harness/.rollback/<timestamp>/`; Rollback restores them exactly (a file that did not
 *    exist is removed again). A failed probe can still be rolled back but not applied.
 * Every step appends one line to `ledger.jsonl` {timestamp, component, hypothesis, diff_summary, probe_status, token_delta}.
 */
class Harness2Loop(
    private val projectDir: File,
    private val projectName: String? = projectDir.name,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val ledger = HarnessLedger(projectDir)
    private val root get() = File(projectDir, HarnessBrick.DIR)

    data class Proposal(val hypothesis: String, val files: Map<String, String>)

    data class Candidate(val id: Long, val hypothesis: String, val changes: List<FileChange>) {
        val component: String get() = changes.mapNotNull { HarnessBrick.of(it.path)?.path }.distinct().joinToString("+")
        val diffSummary: String get() = changes.joinToString(", ") { "${it.path} +${it.added} −${it.removed}" }
    }

    sealed interface State {
        data object Idle : State
        data class Proposed(val candidate: Candidate) : State
        data class Probed(val candidate: Candidate, val passed: Boolean, val tokenDelta: Int?) : State
        data class Applied(val candidate: Candidate, val backup: File) : State
    }

    var state: State = State.Idle
        private set

    sealed interface ProposeResult {
        data class Accepted(val candidate: Candidate) : ProposeResult
        data class Rejected(val reasons: List<String>) : ProposeResult
    }

    fun propose(p: Proposal): ProposeResult {
        val now = clock()
        val reasons = mutableListOf<String>()
        if (p.files.isEmpty() || p.files.size > MAX_FILES) reasons += "budget : ${p.files.size} fichier(s) par itération (1 à $MAX_FILES)"
        val changes = p.files.map { (rel, after) ->
            val path = rel.trim().removePrefix("./").removePrefix(HarnessBrick.DIR + "/")
            val f = File(root, path)
            if (!f.canonicalPath.startsWith(root.canonicalPath + File.separator)) reasons += "$rel : hors de ${HarnessBrick.DIR}"
            FileChange(path, if (f.isFile) f.readText() else "", after)
        }
        if (reasons.isEmpty()) reasons += HarnessCritic.review(changes, projectName)
        val cand = Candidate(now, p.hypothesis.trim(), changes)
        if (reasons.isNotEmpty()) {
            ledger.append(LedgerEntry(now, cand.component.ifEmpty { "?" }, cand.hypothesis, reasons.joinToString(" ; ").take(400), "rejected", null))
            return ProposeResult.Rejected(reasons)
        }
        ledger.append(LedgerEntry(now, cand.component, cand.hypothesis, cand.diffSummary, "pending", null))
        state = State.Proposed(cand)
        return ProposeResult.Accepted(cand)
    }

    fun probe(passed: Boolean, tokenDelta: Int?): Boolean {
        val cand = (state as? State.Proposed)?.candidate ?: return false
        ledger.append(LedgerEntry(clock(), cand.component, cand.hypothesis, cand.diffSummary, if (passed) "pass" else "fail", tokenDelta))
        state = State.Probed(cand, passed, tokenDelta)
        return true
    }

    /** « Appliquer »: only a candidate whose probe passed. */
    fun apply(): Boolean {
        val probed = state as? State.Probed ?: return false
        if (!probed.passed) return false
        val cand = probed.candidate
        val now = clock()
        val backup = File(root, ".rollback/$now")
        for (c in cand.changes) {
            val f = File(root, c.path)
            val saved = File(backup, c.path)
            saved.parentFile?.mkdirs()
            if (f.isFile) f.copyTo(saved, overwrite = true) else File(backup, c.path + ABSENT).apply { parentFile?.mkdirs(); writeText("") }
            f.parentFile?.mkdirs()
            f.writeText(c.after)
        }
        ledger.append(LedgerEntry(now, cand.component, cand.hypothesis, cand.diffSummary, "applied", probed.tokenDelta))
        state = State.Applied(cand, backup)
        return true
    }

    /** « Rollback »: after Apply, restores the previous files; before it, drops the candidate. */
    fun rollback(): Boolean {
        val now = clock()
        when (val s = state) {
            is State.Applied -> {
                for (c in s.candidate.changes) {
                    val f = File(root, c.path)
                    val saved = File(s.backup, c.path)
                    when {
                        saved.isFile -> saved.copyTo(f, overwrite = true)
                        File(s.backup, c.path + ABSENT).isFile -> f.delete()
                    }
                }
                ledger.append(LedgerEntry(now, s.candidate.component, s.candidate.hypothesis, s.candidate.diffSummary, "rolled_back", null))
            }
            is State.Proposed, is State.Probed -> {
                val cand = if (s is State.Proposed) s.candidate else (s as State.Probed).candidate
                ledger.append(LedgerEntry(now, cand.component, cand.hypothesis, cand.diffSummary, "rolled_back", null))
            }
            State.Idle -> return false
        }
        state = State.Idle
        return true
    }

    companion object {
        /** Edit budget: 1 to 2 files per iteration. */
        const val MAX_FILES = 2
        private const val ABSENT = ".absent"
    }
}
