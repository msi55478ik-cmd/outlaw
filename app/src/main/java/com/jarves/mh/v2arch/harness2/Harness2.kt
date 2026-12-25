package com.jarves.mh.v2arch.harness2

import com.jarves.mh.atelier.rrsi.RrsiCritic
import java.io.File

/**
 * Outlaw 2.0 item 4 — Studio Harness² : the agent harness of a project lives in `/workspace/<proj>/.outlaw-harness/` as
 * eight bricks, improved by a Propose → Probe → Compose loop (RRSI) with one ledger line per attempt.
 */
enum class HarnessBrick(val path: String, val directory: Boolean, val prompt: Boolean) {
    SYSTEM_PROMPT("system_prompt.md", false, true),
    GUARDRAILS("guardrails.yaml", false, true),
    MEMORY("memory.json", false, false),
    SKILLS("skills", true, true),
    TOOL_GUIDANCE("tool_guidance.md", false, true),
    SCRIPTS("scripts", true, false),
    SUBAGENTS("subagents", true, true),
    PLUGINS("plugins", true, false),
    ;

    companion object {
        const val DIR = ".outlaw-harness"
        const val LEDGER = "ledger.jsonl"

        /** The brick a harness-relative path belongs to (« skills/review/SKILL.md » → SKILLS), or null. */
        fun of(rel: String): HarnessBrick? {
            val r = rel.trim().removePrefix("./").removePrefix("$DIR/")
            return entries.firstOrNull { b -> if (b.directory) r == b.path || r.startsWith(b.path + "/") else r == b.path }
        }

        /**
         * Creates the missing bricks with neutral starters; never overwrites a file the person or the agent wrote.
         * Returns the paths created (harness-relative).
         */
        fun scaffold(projectDir: File): List<String> {
            val root = File(projectDir, DIR)
            val made = mutableListOf<String>()
            for (b in entries) {
                val f = File(root, b.path)
                if (f.exists()) continue
                if (b.directory) {
                    if (f.mkdirs()) made += b.path + "/"
                } else {
                    f.parentFile?.mkdirs()
                    f.writeText(starter(b))
                    made += b.path
                }
            }
            File(root, "plugins/ui").let { if (!it.exists() && it.mkdirs()) made += "plugins/ui/" }
            return made
        }

        private fun starter(b: HarnessBrick): String = when (b) {
            SYSTEM_PROMPT -> "# Harness\n\nWork in small verified steps. Read before you edit. Run the checks before you say done.\n"
            GUARDRAILS -> "# Rules the agent never breaks (checked by Outlaw Studio)\nnever:\n  - delete files outside the project\n  - commit secrets\n"
            MEMORY -> "{\"facts\": []}\n"
            TOOL_GUIDANCE -> "# Tool guidance\n\nPrefer outlaw-batch for several reads at once.\n"
            else -> ""
        }
    }
}

/** One ledger line (`ledger.jsonl`): exactly the fields of the Harness² spec. */
data class LedgerEntry(
    val timestamp: Long,
    val component: String,
    val hypothesis: String,
    val diffSummary: String,
    /** pending | pass | fail | rejected | applied | rolled_back */
    val probeStatus: String,
    val tokenDelta: Int?,
) {
    fun toJson(): String = buildString {
        append("{\"timestamp\":").append(timestamp)
        append(",\"component\":").append(Json.str(component))
        append(",\"hypothesis\":").append(Json.str(hypothesis))
        append(",\"diff_summary\":").append(Json.str(diffSummary))
        append(",\"probe_status\":").append(Json.str(probeStatus))
        append(",\"token_delta\":").append(tokenDelta?.toString() ?: "null")
        append("}")
    }

    companion object {
        fun parse(line: String): LedgerEntry? {
            val ts = Regex(""""timestamp"\s*:\s*(\d+)""").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: return null
            val delta = Regex(""""token_delta"\s*:\s*(-?\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull()
            return LedgerEntry(
                ts, Json.field(line, "component") ?: return null, Json.field(line, "hypothesis").orEmpty(),
                Json.field(line, "diff_summary").orEmpty(), Json.field(line, "probe_status") ?: "pending", delta,
            )
        }
    }
}

/** The project's `ledger.jsonl` (append-only). The last [INJECT] entries are injected into the agent's turn tail. */
class HarnessLedger(projectDir: File) {
    val file = File(File(projectDir, HarnessBrick.DIR), HarnessBrick.LEDGER)

    @Synchronized
    fun append(e: LedgerEntry) {
        file.parentFile?.mkdirs()
        file.appendText(e.toJson() + "\n")
    }

    fun all(): List<LedgerEntry> = if (!file.isFile) emptyList() else file.readLines().mapNotNull { LedgerEntry.parse(it) }

    fun last(n: Int = INJECT): List<LedgerEntry> = all().takeLast(n)

    /** The block injected at the end of the turn (never into the frozen prefix): one line per recent attempt. */
    fun injection(n: Int = INJECT): String {
        val recent = last(n)
        if (recent.isEmpty()) return ""
        return buildString {
            append("[Outlaw Studio · last ").append(recent.size).append(" harness attempts]\n")
            recent.forEach { e ->
                append("- ").append(e.component).append(": ").append(e.hypothesis.replace('\n', ' ').trim().take(120))
                append(" → ").append(e.probeStatus)
                e.tokenDelta?.let { append(" (").append(if (it > 0) "+" else "").append(it).append(" tok)") }
                append('\n')
            }
        }
    }

    companion object {
        const val INJECT = 5
    }
}

/**
 * The leakage + bloat critic, run on a proposal before anything is probed. Prompt bricks must stay portable (no project or
 * device paths: they would leak one project's layout into every session) and small (system_prompt.md ≤ 250 tokens).
 * RRSI's deterministic pre-check (secrets, test tampering…) runs on the diff too.
 */
object HarnessCritic {
    const val SYSTEM_PROMPT_MAX_TOKENS = 250
    /** A prompt brick may not grow more than this share in one iteration (bloat). */
    const val MAX_GROWTH = 0.5

    private val PATHS = listOf(
        Regex("""/workspace/[A-Za-z0-9._-]+"""), Regex("""/root/"""), Regex("""/home/[A-Za-z0-9._-]+"""),
        Regex("""/data/(data|user)/"""), Regex("""/sdcard\b"""), Regex("""/storage/emulated"""), Regex("""[A-Za-z]:\\Users\\"""),
    )

    fun estimateTokens(text: String): Int = (text.length + 3) / 4

    /** The reasons a proposal is refused (empty = it may be probed). */
    fun review(changes: List<FileChange>, projectName: String? = null): List<String> {
        val out = mutableListOf<String>()
        for (c in changes) {
            val brick = HarnessBrick.of(c.path)
            if (brick == null) { out += "${c.path} : hors des 8 briques de .outlaw-harness"; continue }
            if (brick.prompt) {
                PATHS.firstOrNull { it.containsMatchIn(c.after) }?.let { r ->
                    out += "${c.path} : chemin de projet dans un prompt global (${r.find(c.after)!!.value})"
                }
                if (projectName != null && projectName.length >= 3 && Regex("""\b${Regex.escape(projectName)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(c.after) &&
                    !Regex("""\b${Regex.escape(projectName)}\b""", RegexOption.IGNORE_CASE).containsMatchIn(c.before)
                ) out += "${c.path} : nom du projet dans un prompt global"
                val before = estimateTokens(c.before)
                val after = estimateTokens(c.after)
                if (before >= 40 && after > before * (1 + MAX_GROWTH)) out += "${c.path} : gonflement (+${after - before} tokens)"
            }
            if (brick == HarnessBrick.SYSTEM_PROMPT && estimateTokens(c.after) > SYSTEM_PROMPT_MAX_TOKENS) {
                out += "system_prompt.md : ${estimateTokens(c.after)} tokens (max $SYSTEM_PROMPT_MAX_TOKENS)"
            }
            out += RrsiCritic.precheck(c.unifiedDiff()).map { "${c.path} : $it" }
        }
        return out
    }
}

/** One file of a proposal (harness-relative path, content before and after). */
data class FileChange(val path: String, val before: String, val after: String) {
    val added: Int get() = LineDiff.counts(before, after).first
    val removed: Int get() = LineDiff.counts(before, after).second

    /** A minimal unified diff (« +line » / « -line ») for the critic and the Studio card. */
    fun unifiedDiff(): String = LineDiff.lines(before, after).joinToString("\n") { (k, l) -> "$k$l" }
}

/** Line diff by longest common subsequence (harness files are small; capped for safety). */
object LineDiff {
    private const val MAX = 600

    fun lines(before: String, after: String): List<Pair<Char, String>> {
        val a = if (before.isEmpty()) emptyList() else before.trimEnd('\n').split('\n')
        val b = if (after.isEmpty()) emptyList() else after.trimEnd('\n').split('\n')
        if (a.size > MAX || b.size > MAX) return a.map { '-' to it } + b.map { '+' to it }
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
            dp[i][j] = if (a[i] == b[j]) dp[i + 1][j + 1] + 1 else maxOf(dp[i + 1][j], dp[i][j + 1])
        }
        val out = mutableListOf<Pair<Char, String>>()
        var i = 0
        var j = 0
        while (i < a.size && j < b.size) {
            when {
                a[i] == b[j] -> { out += ' ' to a[i]; i++; j++ }
                dp[i + 1][j] >= dp[i][j + 1] -> { out += '-' to a[i]; i++ }
                else -> { out += '+' to b[j]; j++ }
            }
        }
        while (i < a.size) out += '-' to a[i++]
        while (j < b.size) out += '+' to b[j++]
        return out
    }

    fun counts(before: String, after: String): Pair<Int, Int> =
        lines(before, after).let { l -> l.count { it.first == '+' } to l.count { it.first == '-' } }
}

internal object Json {
    fun str(s: String): String = buildString {
        append('"')
        for (c in s) when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c.code < 0x20) append(String.format("\\u%04x", c.code)) else append(c)
        }
        append('"')
    }

    fun field(json: String, key: String): String? =
        Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json)?.groupValues?.get(1)?.let(::unescape)

    private fun unescape(s: String): String = com.jarves.mh.v2arch.coordinator.JsonText.unescape(s)
}
