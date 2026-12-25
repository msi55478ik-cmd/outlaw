package com.jarves.mh.harness

import org.json.JSONArray
import org.json.JSONObject

/**
 * Reviewer pass (0.3): after a turn that changed files, a second agy call in `--mode plan` reads
 * that turn's unified diff and answers with a verdict and findings. Prompt building, diff
 * truncation and a tolerant parser live here; pure logic, no Android.
 */
enum class ReviewVerdict { OK, FIX, UNKNOWN }

private val RAW_OK = Regex(
    "(?i)(rien à corriger|rien a corriger|aucun problème|aucun probleme|aucune erreur|tout est bon|c\'est bon|" +
        "lgtm|looks good|no issues|no problems|nothing to fix|no changes needed|verdict\\s*:?\\s*ok\\b)",
)
private val RAW_FIX = Regex("(?i)((?<!rien )(?<!rien )à corriger|(?<!rien )a corriger|bug|erreur :|problème :|should fix|must fix|needs? (a )?fix|verdict\\s*:?\\s*(fix|à corriger))")

data class ReviewFinding(
    val file: String?,
    val line: Int?,
    val text: String,
    val severity: String? = null,
) {
    /** "src/app.ts:42" or just the path, or null. */
    val location: String? get() = file?.let { if (line != null) "$it:$line" else it }
}

data class TurnReview(
    val verdict: ReviewVerdict,
    val findings: List<ReviewFinding>,
    /** agy's answer as written; shown when parsing found no structure. */
    val raw: String,
    val createdAtMillis: Long = 0L,
    /** The diff was cut to fit; the card says the review saw part of it. */
    val truncated: Boolean = false,
) {
    /** Nothing structured came back: the card shows [raw] instead of a verdict. */
    val unstructured: Boolean get() = verdict == ReviewVerdict.UNKNOWN && findings.isEmpty()

    /** Minor 4: an unparsed answer that reads as "nothing to fix" offers nothing to send back. */
    val rawSaysOk: Boolean get() = unstructured && RAW_OK.containsMatchIn(raw) && !RAW_FIX.containsMatchIn(raw)

    /** Minor 3: a review that saw only part of the diff never shows a green "OK". */
    val partialOk: Boolean get() = truncated && verdict == ReviewVerdict.OK && findings.isEmpty()

    /** "Corriger" (parsed findings) or "Envoyer à l'agent" (raw text) is worth offering. */
    val worthSending: Boolean get() = verdict == ReviewVerdict.FIX || findings.isNotEmpty() || (unstructured && !rawSaysOk && raw.isNotBlank())

    fun toJson(): JSONObject = JSONObject()
        .put("verdict", verdict.name)
        .put("raw", raw.take(TurnReviewer.MAX_RAW_CHARS))
        .put("at", createdAtMillis)
        .put("truncated", truncated)
        .put("findings", JSONArray().apply {
            findings.forEach { f ->
                put(JSONObject().put("text", f.text).apply {
                    f.file?.let { put("file", it) }
                    f.line?.let { put("line", it) }
                    f.severity?.let { put("sev", it) }
                })
            }
        })

    companion object {
        fun fromJson(o: JSONObject): TurnReview? = runCatching {
            val arr = o.optJSONArray("findings") ?: JSONArray()
            TurnReview(
                verdict = runCatching { ReviewVerdict.valueOf(o.optString("verdict")) }.getOrDefault(ReviewVerdict.UNKNOWN),
                findings = (0 until arr.length()).map { i ->
                    val f = arr.getJSONObject(i)
                    ReviewFinding(
                        file = f.optString("file").takeIf { it.isNotBlank() },
                        line = if (f.has("line")) f.optInt("line") else null,
                        text = f.optString("text"),
                        severity = f.optString("sev").takeIf { it.isNotBlank() },
                    )
                },
                raw = o.optString("raw"),
                createdAtMillis = o.optLong("at", 0L),
                truncated = o.optBoolean("truncated", false),
            )
        }.getOrNull()
    }
}

/** One file's diff as unified-diff lines (" ", "+", "-", "@@" headers), already computed by the app. */
data class ReviewFileDiff(val path: String, val lines: List<String>, val binary: Boolean = false, val deleted: Boolean = false)

object TurnReviewer {
    /** Whole diff sent to agy: about 8 k tokens, which a phone on slow 4G sends in seconds. */
    const val MAX_DIFF_CHARS = 32_000

    /** What one "Relire" sends by default over 4G (minor 9); "Relire tout" goes up to [MAX_DIFF_CHARS]. */
    const val DEFAULT_DIFF_CHARS = 12_000
    /** One file never takes more than this many diff lines, so one generated file can't hide the rest. */
    const val MAX_FILE_LINES = 400
    const val MAX_FINDINGS = 20
    const val MAX_RAW_CHARS = 6_000

    data class Diff(val text: String, val truncated: Boolean, val omittedFiles: List<String>)

    /**
     * Joins the per-file diffs into one unified diff, smallest-first is NOT applied: files keep the
     * card's order. Each file is capped at [MAX_FILE_LINES]; once [maxChars] is reached the remaining
     * files are listed by name only.
     */
    fun unifiedDiff(files: List<ReviewFileDiff>, maxChars: Int = MAX_DIFF_CHARS, maxFileLines: Int = MAX_FILE_LINES): Diff {
        val out = StringBuilder()
        val omitted = mutableListOf<String>()
        var truncated = false
        for (file in files) {
            val block = buildString {
                appendLine("--- a/${file.path}")
                appendLine(if (file.deleted) "+++ /dev/null" else "+++ b/${file.path}")
                when {
                    file.binary -> appendLine("Binary file changed")
                    else -> {
                        file.lines.take(maxFileLines).forEach { appendLine(it) }
                        if (file.lines.size > maxFileLines) {
                            truncated = true
                            appendLine("… ${file.lines.size - maxFileLines} more diff lines in this file not shown")
                        }
                    }
                }
            }
            if (out.length + block.length > maxChars) {
                // Keep at least part of the first file so the review always has something to read.
                if (out.isEmpty()) out.append(block.take(maxChars)).append("\n… cut\n") else omitted += file.path
                truncated = true
                continue
            }
            out.append(block)
        }
        if (omitted.isNotEmpty()) out.append("… not shown (too large): ").append(omitted.joinToString(", ")).append('\n')
        return Diff(out.toString().trimEnd(), truncated, omitted)
    }

    /** The reviewer request (plan mode: read-only). The answer language follows the app's. */
    fun prompt(diff: Diff, request: String?, french: Boolean): String = buildString {
        appendLine("You are a strict code reviewer. Review ONLY the changes in this diff, made by an AI coding agent in this project. You may read project files for context; do not modify anything and do not run commands.")
        request?.trim()?.takeIf { it.isNotEmpty() }?.let {
            appendLine("The person had asked: \"${it.take(600)}\"")
        }
        appendLine("Look for bugs, crashes, broken behaviour, security problems, missing pieces of the request and clear mistakes. Ignore style nits.")
        if (diff.truncated) appendLine("The diff below was cut to fit; say nothing about what you cannot see.")
        appendLine()
        appendLine("```diff")
        appendLine(diff.text)
        appendLine("```")
        appendLine()
        appendLine("Answer in exactly this format, nothing before it:")
        appendLine("VERDICT: OK   (or VERDICT: FIX when something must be corrected)")
        appendLine("FINDINGS:")
        appendLine("- [high|medium|low] path/to/file.ext:LINE — what is wrong and how to fix it")
        appendLine("Use the new file's line numbers. With no findings, write \"FINDINGS: none\".")
        append(if (french) "Write the findings in French (tutoiement), keep VERDICT/FINDINGS and paths as is." else "Write the findings in English.")
    }

    private val verdictLine = Regex("""(?im)^\W*(?:verdict|verdetto|veredicto)\s*[:：-]\s*\**\s*([^\n*]+)""")
    private val bullet = Regex("""^\s*(?:[-*•–]|\d+[.)])\s+(.*)$""")
    private val severity = Regex("""^\[?\s*(high|medium|low|haute|moyenne|basse|élevée|critique|critical|major|minor)\s*]?\s*[:\-–—]?\s*""", RegexOption.IGNORE_CASE)
    private val location = Regex("""`?([A-Za-z0-9_.\-/\\]+\.[A-Za-z0-9]{1,8}|[A-Za-z0-9_\-]+/[A-Za-z0-9_.\-/]+)`?(?:\s*[:#]\s*L?(\d{1,6})|\s+L(\d{1,6}))?(?:[-–]\d+)?`?""")

    /**
     * Tolerant parser. Accepts "VERDICT: OK/FIX/À corriger/LGTM…", bullets or numbered findings with
     * an optional [severity] and a file:line anywhere in the line. When nothing matches, the verdict
     * is UNKNOWN with no findings, and the card shows the raw answer.
     */
    fun parse(answer: String, nowMillis: Long = 0L, truncated: Boolean = false): TurnReview {
        val raw = answer.trim()
        var verdict = verdictLine.find(raw)?.groupValues?.get(1)?.let(::verdictOf) ?: ReviewVerdict.UNKNOWN
        val findings = mutableListOf<ReviewFinding>()
        val findingsStart = Regex("""(?im)^\W*(?:findings|problèmes|constats|remarques)\s*[:：]?""").find(raw)?.range?.last
        val body = if (findingsStart != null) raw.substring(findingsStart + 1) else raw
        for (rawLine in body.lines()) {
            val m = bullet.matchEntire(rawLine) ?: continue
            var text = m.groupValues[1].trim().trim('*').trim()
            if (text.isEmpty() || text.equals("none", true) || text.equals("aucun", true) || text.equals("aucune", true)) continue
            val sev = severity.find(text)?.takeIf { it.range.first == 0 }
            val sevWord = sev?.groupValues?.get(1)?.lowercase()
            if (sev != null) text = text.substring(sev.range.last + 1).trim()
            val loc = location.find(text)?.takeIf { it.range.first <= 4 }
            val file = loc?.groupValues?.get(1)?.takeIf { it.contains('.') || it.contains('/') }
            val line = loc?.let { (it.groupValues[2].ifEmpty { it.groupValues[3] }).toIntOrNull() }
            if (loc != null && file != null) {
                text = text.substring(loc.range.last + 1).trim().trimStart(':', '—', '–', '-', ' ').trim()
            }
            if (text.isEmpty()) continue
            findings += ReviewFinding(file, line, text, sevWord?.let(::normalSeverity))
            if (findings.size >= MAX_FINDINGS) break
        }
        if (findingsStart == null && verdict == ReviewVerdict.UNKNOWN && findings.none { it.file != null }) {
            // Free text with incidental bullets: no structure we can trust.
            findings.clear()
        }
        if (verdict == ReviewVerdict.UNKNOWN && findingsStart != null) {
            verdict = if (findings.isEmpty()) ReviewVerdict.OK else ReviewVerdict.FIX
        }
        if (verdict == ReviewVerdict.UNKNOWN && findings.isNotEmpty()) verdict = ReviewVerdict.FIX
        return TurnReview(verdict, findings, raw.take(MAX_RAW_CHARS), nowMillis, truncated)
    }

    private fun verdictOf(word: String): ReviewVerdict {
        val w = word.trim().lowercase()
        return when {
            w.startsWith("ok") || w.startsWith("lgtm") || w.startsWith("pass") || w.startsWith("approve") || w.startsWith("bon") || w.startsWith("valid") -> ReviewVerdict.OK
            w.startsWith("fix") || w.startsWith("à corriger") || w.startsWith("a corriger") || w.startsWith("corriger") ||
                w.startsWith("needs") || w.startsWith("change") || w.startsWith("fail") || w.startsWith("reject") || w.startsWith("ko") -> ReviewVerdict.FIX
            else -> ReviewVerdict.UNKNOWN
        }
    }

    private fun normalSeverity(word: String): String = when (word) {
        "high", "haute", "élevée", "critique", "critical", "major" -> "high"
        "medium", "moyenne" -> "medium"
        else -> "low"
    }

    /** The next prompt "Corriger" sends: the findings, in the app's language. */
    fun fixPrompt(review: TurnReview, french: Boolean): String = buildString {
        appendLine(if (french) "Corrige ces points relevés par la relecture :" else "Fix these issues found in review:")
        if (review.findings.isEmpty()) {
            append(review.raw.take(3_000))
        } else {
            review.findings.forEach { f ->
                append("- ")
                f.location?.let { append(it).append(" — ") }
                appendLine(f.text)
            }
        }
    }.trimEnd()
}
