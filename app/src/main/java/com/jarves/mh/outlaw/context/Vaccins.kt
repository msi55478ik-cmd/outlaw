package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * « Vaccins » (FINAL_SCOPE item 22, NATIVE_HARNESS §10): short "don't do X" rules learned in a project and injected
 * compactly into the system prompt, so the agent stops repeating the same mistake from one run to the next.
 *
 * - [recordFailure]: the loop reports every failed tool call. The error is reduced to a signature (first line, numbers,
 *   paths, hashes and quoted values replaced), counted per project, and when the same signature recurs [threshold]
 *   times (2 by default) a one-line rule is written. Refusals by the person are NOT vaccins (the loop does not report them).
 * - [add]: a rule stated by the person, the critic or the agent (« retiens : n'utilise pas gradle, utilise ./gradlew »).
 * - [list] / [remove]: the person sees every rule and deletes any (the file is also plain Markdown they can edit).
 * - [render]: the rules for the prompt, in file order (stable), capped.
 *
 * Storage: `.outlaw/vaccins.md` in the project (one `- [v-xxxxxx] rule` per line; anything else in the file is kept as is).
 * A rule's id is a hash of its text, so the same rule is never added twice. The failure counters are Outlaw's own
 * bookkeeping and never go into the person's repository (RV-H5 MUST 4): they live under [countsRoot] (the app's files
 * dir, one file per project slug, like the shadow checkpoint repo) or, without one, in memory for this process.
 *
 * Safety: error text is reduced to a signature AND passed through [SecretRedaction] before it is counted or written,
 * rules added by hand are redacted too, and `.outlaw/` is never followed out of the project — a `.outlaw` or
 * `vaccins.md` link that resolves outside is ignored for reads and refused for writes (RV-H5 MUST 3).
 */
class Vaccins(
    private val threshold: Int = 2,
    private val maxRules: Int = 40,
    /** App-private folder for the failure counters (never inside a project); null = in memory only. */
    private val countsRoot: File? = null,
) {
    private val memoryCounts = HashMap<String, MutableMap<String, Int>>()

    data class Rule(val id: String, val text: String)

    private val lock = Mutex()

    suspend fun list(context: ToolContext): List<Rule> = withContext(Dispatchers.IO) { list0(context) }

    private fun list0(context: ToolContext): List<Rule> = file(context).let { f -> if (safe(context, f)) readRules(f) else emptyList() }

    /** True when [f] resolves inside the project (a `.outlaw` or `vaccins.md` link leaving it is never followed). */
    private fun safe(context: ToolContext, f: File): Boolean =
        ProjectFiles.inside(context.hostWorkspace, f.absoluteFile.parentFile ?: f) && (!f.exists() || ProjectFiles.inside(context.hostWorkspace, f))

    /** Adds one to [key]'s counter for this project and returns the new count (app files or memory, never the project). */
    private fun bump(context: ToolContext, key: String): Int {
        val root = countsRoot
        if (root == null) {
            val counts = memoryCounts.getOrPut(context.projectSlug) { LinkedHashMap() }
            val n = (counts[key] ?: 0) + 1
            counts[key] = n
            if (counts.size > MAX_COUNTS) counts.keys.first().let { counts.remove(it) }
            return n
        }
        val f = countsFile(root, context.projectSlug)
        val counts = readCounts(f)
        val n = (counts[key] ?: 0) + 1
        counts.remove(key)
        counts[key] = n
        writeCounts(root, f, counts)
        return n
    }

    suspend fun render(context: ToolContext, maxChars: Int): String {
        val rules = list(context)
        if (rules.isEmpty()) return ""
        val sb = StringBuilder()
        for ((i, r) in rules.withIndex()) {
            val line = "- " + r.text
            if (sb.length + line.length + 1 > maxChars) {
                sb.append("- (+${rules.size - i} more in .outlaw/vaccins.md)")
                break
            }
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(line)
        }
        return sb.toString()
    }

    /** A rule from the person, the critic or the agent; returns it (existing one when the same text is already there). */
    suspend fun add(context: ToolContext, text: String): Rule? {
        val clean = SecretRedaction.redact(text.replace(Regex("\\s+"), " ").trim()).take(MAX_RULE)
        if (clean.isEmpty()) return null
        return lock.withLock { withContext(Dispatchers.IO) { appendRule(context, clean) } }
    }

    suspend fun remove(context: ToolContext, id: String): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val f = file(context)
            if (!f.isFile || !safe(context, f)) return@withContext false
            val lines = f.readLines()
            val kept = lines.filterNot { RULE_LINE.matchEntire(it)?.groupValues?.get(1) == id }
            if (kept.size == lines.size) return@withContext false
            ProjectFiles.writeAtomic(context.hostWorkspace, f, kept.joinToString("\n") + "\n")
            true
        }
    }

    /**
     * One failed call of [toolName] with [error]: counts its signature; at [threshold] occurrences writes and returns
     * the new rule (null otherwise, and null when the rule already exists).
     */
    suspend fun recordFailure(context: ToolContext, toolName: String, error: String): Rule? = lock.withLock {
        withContext(Dispatchers.IO) {
            val sig = signature(error)
            if (sig.isEmpty()) return@withContext null
            val key = "${toolName.replace(Regex("\\s"), "_")}\t$sig"
            val n = bump(context, key)
            if (n != threshold) return@withContext null
            val text = "`$toolName` failed $n× with « $sig ». Do not repeat the same call: find the cause or take another way."
            val before = list0(context).map { it.id }.toSet()
            val rule = appendRule(context, text)
            rule?.takeIf { it.id !in before }
        }
    }

    private fun dir(context: ToolContext) = File(context.hostWorkspace, DIR)

    private fun file(context: ToolContext) = File(dir(context), FILE)

    private fun readRules(f: File): List<Rule> {
        if (!f.isFile) return emptyList()
        return runCatching { f.readLines() }.getOrDefault(emptyList()).mapNotNull { line ->
            RULE_LINE.matchEntire(line)?.let { Rule(it.groupValues[1], it.groupValues[2].trim()) }
        }
    }

    private fun appendRule(context: ToolContext, text: String): Rule? {
        val f = file(context)
        if (!safe(context, f)) return null
        val rule = Rule(idOf(text), text)
        val existing = readRules(f)
        if (existing.any { it.id == rule.id }) return rule
        val head = if (f.isFile) f.readText().trimEnd() + "\n" else HEADER
        var body = head + "- [${rule.id}] ${rule.text}\n"
        if (existing.size + 1 > maxRules) {
            // Over the cap: the oldest learned rule goes (the person's own file text stays).
            val oldest = existing.first().id
            body = body.lines().filterNot { RULE_LINE.matchEntire(it)?.groupValues?.get(1) == oldest }.joinToString("\n")
        }
        ProjectFiles.writeAtomic(context.hostWorkspace, f, body)
        return rule
    }

    private fun readCounts(f: File): MutableMap<String, Int> {
        val map = LinkedHashMap<String, Int>()
        if (!f.isFile) return map
        runCatching { f.readLines() }.getOrDefault(emptyList()).forEach { line ->
            val i = line.lastIndexOf('\t')
            if (i > 0) line.substring(i + 1).toIntOrNull()?.let { map[line.substring(0, i)] = it }
        }
        return map
    }

    private fun writeCounts(root: File, f: File, counts: Map<String, Int>) {
        root.mkdirs()
        val kept = counts.entries.toList().takeLast(MAX_COUNTS)
        ProjectFiles.writeAtomic(root, f, kept.joinToString("") { "${it.key}\t${it.value}\n" })
    }

    companion object {
        const val DIR = ".outlaw"
        const val FILE = "vaccins.md"
        /** Counter file name under [countsRoot] (prefixed with the project slug). */
        const val COUNTS = "vaccins-counts.tsv"

        fun countsFile(root: File, projectSlug: String): File = File(root, ShadowGitCheckpointer.safeSlug(projectSlug) + "-" + COUNTS)
        private const val MAX_RULE = 300
        private const val MAX_COUNTS = 500
        private const val HEADER = "# Vaccins\n\nRules Outlaw learned in this project. Delete a line to remove a rule.\n\n"
        private val RULE_LINE = Regex("^- \\[(v-[0-9a-f]{6})]\\s*(.*)$")

        fun idOf(text: String): String {
            val d = MessageDigest.getInstance("SHA-256").digest(text.lowercase().toByteArray())
            return "v-" + d.take(3).joinToString("") { "%02x".format(it) }
        }

        /** The comparable core of an error: its first meaningful line, secrets masked, variable parts replaced, ≤ 140 chars. */
        fun signature(error: String): String {
            val first = error.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return ""
            // Secrets go first, before the other masks could split a token into pieces that no longer look like a key.
            return SecretRedaction.redact(first)
                .replace(Regex("\"[^\"]{0,200}\"|'[^']{0,200}'"), "‹…›")
                .replace(Regex("(?:[A-Za-z]:)?(?:/|\\./|\\.\\./)[^\\s:,;)]+"), "‹path›")
                .replace(Regex("\\b[0-9a-f]{7,40}\\b"), "‹hash›")
                .replace(Regex("\\d+"), "N")
                .replace(Regex("\\s+"), " ")
                .replace("`", "'")
                .take(140)
        }
    }
}
