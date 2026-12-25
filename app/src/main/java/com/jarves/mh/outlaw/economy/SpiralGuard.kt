/*
 * Portions adapted from Microsoft TokenEconomizer (https://github.com/microsoft/TokenEconomizer, main of 2026-10-31;
 * paper arXiv 2610.22732), Copyright the TokenEconomizer authors, licensed under the Apache License, Version 2.0
 * (http://www.apache.org/licenses/LICENSE-2.0). Ported to Kotlin and changed for Outlaw: the loop guard runs without the paid model judge (TokenEconomizer's own no-judge fallback: the strict heuristic plus the per-project envelope), on Outlaw's neutral tool names, and only ever redirects — it never stops a run.
 * See THIRD_PARTY_NOTICES.
 */
package com.jarves.mh.outlaw.economy

import org.json.JSONObject
import java.security.MessageDigest

/**
 * TokenEconomizer's failure-loop guard (tokeneconomizer/loopguard/state.py + rules.py): one fold per finished tool call
 * — edits per file, error outputs, verification runs, and how often a failure repeats one seen before (stagnation, the
 * signal that separates a loop from a hard but productive grind). [check] answers the redirect text when the run looks
 * stuck (run a while AND churn or scatter AND sustained errors AND repeated identical failures) and, once this project
 * has an envelope (how long its runs usually last when they end well), only past it. The redirect mirrors the agent's
 * own actions back and never tells it to stop; after one, a fresh segment starts so the agent gets a fair window.
 */
class SpiralGuard(
    private val envelope: Double? = null,
    private val thresholds: Thresholds = Thresholds(),
    private val maxNudges: Int = 2,
) {
    /** loopguard/rules.py DEFAULT_THRESHOLDS (the "default" level). */
    data class Thresholds(
        val minTurns: Int = 20,
        val editChurn: Int = 4,
        val distinctEditFiles: Int = 3,
        val errorOutputs: Int = 6,
        val stagnation: Double = 0.20,
    )

    class State {
        var turns = 0
        val editCounts = LinkedHashMap<String, Int>()
        var errorOutputs = 0
        var testRuns = 0
        val failSigs = HashMap<String, Int>()
        var repeatedFailSigs = 0
        val editChurn: Int get() = editCounts.values.maxOrNull() ?: 0
        val distinctEditFiles: Int get() = editCounts.size
        val stagnation: Double get() = failSigs.values.sum().let { t -> if (t == 0) 0.0 else repeatedFailSigs.toDouble() / t }
    }

    var state = State()
        private set
    var nudges = 0
        private set
    /** Every tool call of the run (not reset by a nudge): what the envelope learns from. */
    var totalTurns = 0
        private set

    /** Folds one finished call; returns the redirect to add to its reply, or null. */
    fun record(tool: String, argumentsJson: String, content: String, isError: Boolean): String? {
        totalTurns++
        val s = state
        s.turns++
        val args = runCatching { JSONObject(argumentsJson) }.getOrNull()
        val canon = canon(tool)
        if (canon == "edit") {
            editTarget(args)?.let { b -> s.editCounts[b] = (s.editCounts[b] ?: 0) + 1 }
        }
        if (canon == "bash") {
            val cmd = args?.optString("command").orEmpty()
            if (TEST_RUN.containsMatchIn(cmd)) s.testRuns++
        }
        // state.py: an output can be a failing one only when the call failed (Outlaw always knows: a non-zero exit or a
        // tool error); a file read back full of `assert` is not a failure.
        if (isError && content.isNotEmpty() && ERR.containsMatchIn(content)) {
            s.errorOutputs++
            failureSig(content)?.let { sig ->
                if (sig in s.failSigs) s.repeatedFailSigs++
                s.failSigs[sig] = (s.failSigs[sig] ?: 0) + 1
            }
        }
        if (nudges >= maxNudges || !isStuck(s)) return null
        if (envelope != null && totalTurns < envelope) return null
        val text = nudgeText(s)
        nudges++
        state = State()
        return text
    }

    fun isStuck(s: State): Boolean {
        val t = thresholds
        if (s.turns < t.minTurns) return false
        val churny = s.editChurn >= t.editChurn || s.distinctEditFiles >= t.distinctEditFiles
        val noisy = s.errorOutputs >= t.errorOutputs
        val repeating = s.stagnation >= t.stagnation
        return churny && noisy && repeating
    }

    companion object {
        /** rules.py nudge_text, word for word apart from the « [Outlaw] » prefix. */
        fun nudgeText(s: State): String {
            val busiest = s.editCounts.maxByOrNull { it.value }?.key ?: "one file"
            return "[Outlaw] Process check (automated): so far you've made ${s.editCounts.values.sum()} edits across " +
                "${s.distinctEditFiles} file(s) (most to `$busiest`) and run ${s.testRuns} verification(s), and the same failure " +
                "has recurred ${s.repeatedFailSigs} time(s) without the tests going green. This looks like a repetitive loop. " +
                "Do NOT stop — instead step back and try a MATERIALLY DIFFERENT hypothesis: re-read the failing test's " +
                "expectation, consider a different file or root cause than the ones you've been editing, and verify the new " +
                "hypothesis directly before editing again."
        }

        private val CANON = mapOf(
            "shell" to "bash", "bash" to "bash", "run_shell_command" to "bash",
            "read_file" to "view", "grep" to "grep", "glob" to "glob", "list_dir" to "view", "search_code" to "grep",
            "apply_patch" to "edit", "edit_file" to "edit", "replace" to "edit", "str_replace_editor" to "edit",
            "str_replace_based_edit_tool" to "edit", "write_file" to "edit",
        )
        fun canon(tool: String): String = CANON[tool] ?: tool

        /** state.py TEST_RUN_RE, with the other ecosystems Outlaw projects run (gradle, npm, cargo, go). */
        private val TEST_RUN = Regex(
            """(runtests(\.py)?|\bpytest\b|py\.test|manage\.py\s+test|python\s+-m\s+unittest|\btox\b|\bnox\b|\btrial\b|python\d?\s+-c\b|""" +
                """gradlew?\b.*\btest|\bnpm\s+(run\s+)?test|\byarn\s+test|\bpnpm\s+test|\bcargo\s+test|\bgo\s+test|\bjest\b|\bvitest\b)""",
            RegexOption.IGNORE_CASE,
        )
        /** state.py ERR_RE. */
        private val ERR = Regex(
            """(Traceback \(most recent call last\)|\b\w*Error\b|\bFAILED\b|\bassert\b|Exception|errors during collection|""" +
                """^# fail [1-9]|^not ok \d|\b[1-9]\d* (?:failing|failures?)\b|Failures: [1-9]|^--- FAIL: |^FAIL\t|^FAIL$)""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
        )

        private val VOLATILE = Regex("""0x[0-9a-f]+|\d+|/\S+""")
        private val PATCH_FILE = Regex("""\*\*\* (?:Update|Add) File: (\S+)""")

        /** state.py _failure_sig: the first error line, numbers/addresses/paths dropped, hashed. */
        fun failureSig(text: String): String? {
            val first = text.lineSequence().firstOrNull { ERR.containsMatchIn(it) } ?: return null
            val norm = first.replace(VOLATILE, "").trim()
            return MessageDigest.getInstance("MD5").digest(norm.toByteArray()).joinToString("") { "%02x".format(it) }.take(10)
        }

        private fun editTarget(args: JSONObject?): String? {
            args ?: return null
            val p = listOf("path", "file_path", "filePath").map { args.optString(it) }.firstOrNull { it.isNotBlank() }
                ?: PATCH_FILE.find(args.optString("input"))?.groupValues?.get(1)
            // The path as given (`a/Foo.kt` and `b/Foo.kt` are two files), without a leading `./`.
            return p?.trim()?.removePrefix("./")?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        }
    }
}

/**
 * loopguard/envelope.py: a percentile of how long this project's runs last when they end well (the agent stopped on its
 * own and no check failed). Only such runs feed it; it is trusted once it has [minSamples].
 */
object Envelope {
    const val PCT = 90
    const val MIN_SAMPLES = 5
    const val MARGIN = 1.25
    const val KEEP = 50

    /** p[PCT] × [MARGIN] of [samples], or null under [MIN_SAMPLES]. */
    fun of(samples: List<Int>): Double? {
        if (samples.size < MIN_SAMPLES) return null
        val sorted = samples.sorted()
        val idx = ((PCT / 100.0) * (sorted.size - 1)).let { kotlin.math.ceil(it).toInt() }.coerceIn(0, sorted.size - 1)
        return sorted[idx] * MARGIN
    }
}
