package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.outlaw.tool.fs.DiffEngine
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Scope 24 — per-hunk review. A WRITE preview's unified diff is split into hunks with stable ids (`h1`, `h2`, … in
 * diff order, across files). The approval card lets the person keep a subset; [com.jarves.mh.hooks.AllowReplyWriter]
 * (still the only allow sink) records it and the native port hands it here through [HunkSelections]. The tool runs,
 * then every rejected hunk is reverted and the model is told which ones were.
 */
object HunkSelections {
    private val byCall = ConcurrentHashMap<String, List<String>>()
    private val reviewedByCall = ConcurrentHashMap<String, String>()
    private fun key(runId: String, callId: String) = "$runId\u0000$callId"

    /**
     * [reviewedDiff] is the unified diff the card showed (ApprovalAsk.preview.diffPreview): the kept ids name hunks of
     * THAT diff, never of a diff re-computed later (PB1-1 / RV-H8 SHOULD 1).
     */
    fun put(runId: String, callId: String, hunks: List<String>, reviewedDiff: String? = null) {
        if (byCall.size > 1024) { byCall.clear(); reviewedByCall.clear() }
        val k = key(runId, callId)
        byCall[k] = hunks.toList()
        if (reviewedDiff != null) reviewedByCall[k] = reviewedDiff else reviewedByCall.remove(k)
    }

    /** The kept ids for one call, removed on read; null = the whole change was allowed (card « Autoriser », Auto). */
    fun take(runId: String, callId: String): List<String>? = byCall.remove(key(runId, callId))

    /** The diff the person reviewed for that selection, removed on read; null = unknown. */
    fun takeReviewed(runId: String, callId: String): String? = reviewedByCall.remove(key(runId, callId))
}

/** One hunk of a reviewed change. [id] is what the card and the reply file carry. */
data class ReviewHunk(val id: String, val path: String, val header: String, val lines: List<String>) {
    val added: Int get() = lines.count { it.startsWith("+") }
    val removed: Int get() = lines.count { it.startsWith("-") }
}

object HunkReview {
    private val HEADER = Regex("""^@@ -(\d+),(\d+) \+(\d+),(\d+) @@""")

    /** The hunks of a unified diff (as DiffEngine.unified and EditPlan.diff print it), ids in order. */
    fun parse(diff: String?): List<ReviewHunk> {
        if (diff.isNullOrBlank()) return emptyList()
        val out = ArrayList<ReviewHunk>()
        var path = ""
        var header: String? = null
        var lines = ArrayList<String>()
        fun flush() {
            header?.let { out += ReviewHunk("h${out.size + 1}", path, it, lines) }
            header = null
            lines = ArrayList()
        }
        for (l in diff.split('\n')) {
            when {
                l.startsWith("+++ ") -> { flush(); path = l.removePrefix("+++ ").removePrefix("b/").let { if (it == "/dev/null") path else it } }
                l.startsWith("--- ") -> { flush(); path = l.removePrefix("--- ").removePrefix("a/") }
                l.startsWith("rename ") -> flush()
                HEADER.containsMatchIn(l) -> { flush(); header = l }
                header != null && (l.startsWith(" ") || l.startsWith("+") || l.startsWith("-") || l.startsWith("\\")) -> lines += l
            }
        }
        flush()
        return out
    }

    /**
     * [oldText] with only the hunks of DiffEngine.hunks(old, new) whose 0-based index is in [keep] applied. Keeping
     * every hunk gives [newText]; keeping none gives [oldText].
     */
    fun applySubset(oldText: String, newText: String, keep: Set<Int>): String {
        if (oldText == newText) return oldText
        val hunks = DiffEngine.hunks(oldText, newText)
        if (keep.containsAll(hunks.indices.toList())) return newText
        if (keep.isEmpty() || hunks.isEmpty()) return oldText
        val old = split(oldText)
        val out = ArrayList<String>(old.size + 16)
        var pos = 0
        hunks.forEachIndexed { i, h ->
            val start = if (h.oldCount == 0) h.oldStart else h.oldStart - 1
            while (pos < start && pos < old.size) out += old[pos++]
            if (i in keep) {
                h.lines.forEach { if (!it.startsWith("-")) out += it.substring(1) }
            } else {
                h.lines.forEach { if (!it.startsWith("+")) out += it.substring(1) }
            }
            pos = start + h.oldCount
        }
        while (pos < old.size) out += old[pos++]
        return join(out)
    }

    /** Same files, headers and lines, in the same order: the ids of one name exactly the hunks of the other. */
    fun sameHunks(a: List<ReviewHunk>, b: List<ReviewHunk>): Boolean =
        a.size == b.size && a.zip(b).all { (x, y) -> x.path == y.path && x.header == y.header && x.lines == y.lines }

    private const val NO_EOL = "\n\\ No newline at end of file"

    private fun split(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n').toMutableList()
        if (lines.last().isEmpty()) lines.removeAt(lines.size - 1) else lines[lines.size - 1] = lines.last() + NO_EOL
        return lines
    }

    private fun join(lines: List<String>): String {
        if (lines.isEmpty()) return ""
        val sb = StringBuilder()
        lines.forEachIndexed { i, l ->
            if (l.endsWith(NO_EOL)) {
                sb.append(l.removeSuffix(NO_EOL))
                if (i < lines.size - 1) sb.append('\n')
            } else sb.append(l).append('\n')
        }
        return sb.toString()
    }
}

/**
 * Wraps one WRITE tool (write_file, edit_file, apply_patch, str_replace_editor…). preview is the inner tool's; run
 * applies the whole change, then — when the person kept only some hunks — rewrites each touched file with the kept
 * hunks only. A file whose diff no longer matches the card is restored entirely (nothing the person did not see is
 * ever written). Access, schema and name are the inner tool's: the gate decides exactly as before.
 */
class HunkReviewTool(
    private val inner: Tool,
    /** The diff the card showed for the selection (PB1-1); a subset whose reviewed diff is unknown writes nothing. */
    private val reviewed: (runId: String, callId: String) -> String? = HunkSelections::takeReviewed,
    private val selections: (runId: String, callId: String) -> List<String>? = HunkSelections::take,
) : Tool, CallAccess {
    override val spec = inner.spec
    override fun accessFor(call: ToolCall) = inner.accessFor(call)
    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = inner.preview(call, context)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val kept = selections(context.runId, call.id)
        val reviewedDiff = reviewed(context.runId, call.id)
        if (kept == null) return inner.run(call, context)
        // PB1-1 (RV-H8 SHOULD 1): the ids the person kept name hunks of the diff the CARD showed. The change is applied
        // only while the diff it would make now is exactly that one; a file that changed since the card (other hunks,
        // shifted ids) or an unknown card writes nothing.
        val current = HunkReview.parse(inner.preview(call, context).diffPreview)
        val card = if (reviewedDiff == null) null else HunkReview.parse(reviewedDiff)
        if (card == null || !HunkReview.sameHunks(card, current)) {
            return ToolOutcome(
                if (card == null) {
                    "The change the person reviewed is unknown here, so their partial approval cannot be applied safely; nothing was written. Propose the change again."
                } else {
                    "The file(s) changed after the person reviewed this change: the hunks they kept no longer name the same lines, so nothing was written. Re-read the file(s) and propose the change again."
                },
                EngineTexts.current.hunksStale,
                isError = true,
            )
        }
        if (card.isEmpty()) return inner.run(call, context)
        val keptSet = kept.toSet()
        if (card.all { it.id in keptSet }) return inner.run(call, context)
        val rejected = card.filter { it.id !in keptSet }
        if (rejected.size == card.size) {
            return ToolOutcome(
                "The person rejected every hunk of this change (${card.joinToString { it.id }}); nothing was written.",
                EngineTexts.current.let { t -> t.fmt(t.hunksAllRejected, card.size) },
            )
        }
        val paths = card.map { it.path }.distinct()
        val before = paths.associateWith { rel -> fileOf(context, rel)?.let { f -> if (f.isFile) f.readText() else "" } }
        // RV-H8 SHOULD 2: a file the change CREATED whose hunks were all rejected is removed again, never left empty.
        val existed = paths.associateWith { rel -> fileOf(context, rel)?.isFile == true }
        val outcome = inner.run(call, context)
        if (outcome.isError) return outcome
        val notes = ArrayList<String>()
        for (rel in paths) {
            val f = fileOf(context, rel) ?: continue
            val old = before[rel] ?: continue
            val now = if (f.isFile) f.readText() else ""
            val fileHunks = card.filter { it.path == rel }
            val actual = DiffEngine.hunks(old, now)
            if (actual.size != fileHunks.size || actual.zip(fileHunks).any { (a, c) -> a.lines != c.lines }) {
                restore(f, old, existed[rel] == true)
                notes += "$rel: the change no longer matched the reviewed diff, file restored"
                continue
            }
            val keepIdx = fileHunks.withIndex().filter { it.value.id in keptSet }.map { it.index }.toSet()
            val result = HunkReview.applySubset(old, now, keepIdx)
            if (result != now || (result.isEmpty() && existed[rel] != true)) restore(f, result, existed[rel] == true)
        }
        val msg = buildString {
            append(outcome.content)
            append("\n\nThe person kept hunks ").append(card.filter { it.id in keptSet }.joinToString { it.id })
            append(" and REJECTED ").append(rejected.joinToString { "${it.id} (${it.path} ${it.header})" })
            append(". The rejected hunks were reverted; do not re-apply them unless asked.")
            notes.forEach { append("\n").append(it) }
        }
        return outcome.copy(content = msg, summary = outcome.summary + " · " + EngineTexts.current.let { t -> t.fmt(t.hunksSomeRejected, rejected.size) })
    }

    private fun restore(f: File, text: String, existed: Boolean = true) {
        if (text.isEmpty() && !existed) { f.delete(); return }
        if (text.isEmpty() && !f.exists()) return
        f.parentFile?.mkdirs()
        f.writeText(text)
    }

    private fun fileOf(context: ToolContext, rel: String): File? {
        if (rel.isBlank()) return null
        val root = context.hostWorkspace.canonicalFile
        val f = File(root, rel).canonicalFile
        return if (f.path.startsWith(root.path + File.separator)) f else null
    }

    companion object {
        /** The tools whose previews carry a reviewable diff. */
        val WRITE_TOOLS = setOf("write_file", "edit_file", "apply_patch", "str_replace_editor", "replace", "multi_edit")

        fun wrapAll(tools: List<Tool>): List<Tool> = tools.map { if (it.spec.name in WRITE_TOOLS) HunkReviewTool(it) else it }

        /** After an Auto run: revert the rejected hunks of one file of the run's checkpoint diff. */
        fun revertRejected(file: File, checkpointText: String, keepIdx: Set<Int>): String {
            val now = if (file.isFile) file.readText() else ""
            val result = HunkReview.applySubset(checkpointText, now, keepIdx)
            if (result != now) { file.parentFile?.mkdirs(); file.writeText(result) }
            return result
        }
    }
}
