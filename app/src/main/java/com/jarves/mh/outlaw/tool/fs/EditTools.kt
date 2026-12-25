package com.jarves.mh.outlaw.tool.fs

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.IgnoreRules
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.File

/**
 * What an edit will do, computed without writing (the approval card's diff) and then applied by run().
 * One plan type for every edit style, so preview, reply, per-hunk review and checkpoints share one diff.
 */
data class EditPlan(val changes: List<FileChange>, val note: String = "") {
    data class FileChange(val file: File, val rel: String, val before: TextFile, val after: String?, val movedFrom: String? = null) {
        val diff: String get() = DiffEngine.unified(before.text, after.orEmpty(), rel)
    }

    val diff: String get() = changes.joinToString("") { c -> (c.movedFrom?.let { "rename ${it} → ${c.rel}\n" }.orEmpty()) + c.diff }
}

/** Base of the WRITE tools: plan → preview (diff, nothing written) → run (write atomically, reply with the diff + checks). */
abstract class EditTool(
    ignoreFor: (File) -> IgnoreRules,
    private val postCheck: PostEditCheck,
) : FileTool(ignoreFor) {
    /** The plan, or an error outcome for the model (bad args, no match, ambiguous, outside the project). */
    protected abstract fun plan(call: ToolCall, ws: Workspace): Result<EditPlan>

    /** A tool whose call is not an edit (str_replace_editor view) answers here instead. */
    protected open suspend fun nonEdit(call: ToolCall, context: ToolContext): ToolOutcome? = null

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val ws = workspace(context)
        val plan = plan(call, ws).getOrElse {
            return ApprovalPreview(ApprovalKind.FILE_EDIT, "${spec.name}: ${it.message}", spec.name, diffPreview = null)
        }
        val paths = plan.changes.joinToString(", ") { it.rel }
        val (add, del) = DiffEngine.stats(plan.diff)
        return ApprovalPreview(
            kind = ApprovalKind.FILE_EDIT,
            summary = "Modifier $paths (+$add −$del)",
            commandOrPath = paths,
            diffPreview = plan.diff,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        nonEdit(call, context)?.let { return it }
        val ws = workspace(context)
        val plan = plan(call, ws).getOrElse { return toolError(spec.name, it.message ?: "edit failed") }
        val written = ArrayList<String>()
        try {
            for (c in plan.changes) {
                if (c.after == null) continue
                if (c.after.length > TextFile.MAX_EDIT_BYTES) return toolError(spec.name, "${c.rel} would exceed 2 MB")
            }
            for (c in plan.changes) {
                when {
                    c.after != null -> writeAtomically(c.file, c.before.encode(c.after))
                    else -> com.jarves.mh.runtime.GuestQuiet.writing(c.file) { c.file.delete() }   // critic F4 S2
                }
                written += c.rel
                c.movedFrom?.let { from -> (ws.resolve(from, forWrite = true) as? Workspace.Resolved.Ok)?.file?.let { f -> com.jarves.mh.runtime.GuestQuiet.writing(f) { f.delete() } }; written += from }
            }
        } catch (e: Exception) {
            return toolError(spec.name, "write failed after ${written.size} file(s): ${e.message}")
        }
        val diff = plan.diff
        val (add, del) = DiffEngine.stats(diff)
        val check = postCheck.check(plan.changes.filter { it.after != null }.map { it.rel }, context)
        val content = buildString {
            append(if (plan.note.isNotEmpty()) plan.note + "\n" else "")
            append(if (diff.isBlank()) "no change (the content was already like this)" else diff.trimEnd())
            if (!check.isNullOrBlank()) append("\n\nchecks after the edit found problems:\n").append(check)
        }
        return ToolOutcome(
            content = content,
            summary = "${spec.name} ${plan.changes.joinToString(", ") { it.rel }} (+$add −$del)",
            changedPaths = written.distinct(),
        )
    }

    protected fun resolveOrFail(ws: Workspace, path: String?): Workspace.Resolved.Ok {
        if (path.isNullOrBlank()) throw IllegalArgumentException("path is missing")
        return when (val r = ws.resolve(path, forWrite = true)) {
            is Workspace.Resolved.Refused -> throw IllegalArgumentException(r.message)
            is Workspace.Resolved.Ok -> r
        }
    }

    /** One old→new replacement on [before], through the matcher cascade; the note says which matcher hit when not exact. */
    protected fun replace(rel: String, before: TextFile, oldString: String, newString: String, replaceAll: Boolean): Pair<String, String> {
        val old = oldString.replace("\r\n", "\n")
        val new = newString.replace("\r\n", "\n")
        if (old == new) throw IllegalArgumentException("old and new text are identical; nothing to change")
        return when (val m = EditMatcher.find(before.text, old, replaceAll)) {
            is EditMatcher.Result.NotFound -> throw IllegalArgumentException(
                "the text to replace was not found in $rel" +
                    (if (m.nearest.isNotEmpty()) "; similar lines: ${m.nearest.joinToString(", ")} (read the file again and copy the exact text)" else "; read the file again"),
            )
            is EditMatcher.Result.Ambiguous -> throw IllegalArgumentException(
                "the text to replace appears ${m.lines.size} times in $rel (lines ${m.lines.joinToString(", ")}); add surrounding lines to make it unique, or set replace_all",
            )
            is EditMatcher.Result.Found -> {
                val sb = StringBuilder(before.text)
                m.ranges.sortedByDescending { it.first }.forEach { r ->
                    val matched = before.text.substring(r.first, r.last + 1)
                    val repl = if (m.strategy == EditMatcher.Strategy.EXACT) new else EditMatcher.adaptIndent(matched, old, new)
                    sb.replace(r.first, r.last + 1, repl)
                }
                val note = if (m.strategy == EditMatcher.Strategy.EXACT) "" else "matched ${m.strategy.label}"
                sb.toString() to note
            }
        }
    }
}

/** write_file: creates or replaces a whole file. WRITE. */
class WriteFileTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load, postCheck: PostEditCheck = PostEditCheck.NONE) : EditTool(ignoreFor, postCheck) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Create a file or replace its whole content. Prefer the edit tool to change part of an existing file.",
        parametersSchema = objectSchema(listOf("file_path" to stringProp("File path, relative to the project"), "content" to stringProp("The complete new content")), listOf("file_path", "content")),
        access = ToolAccess.WRITE,
    )

    override fun plan(call: ToolCall, ws: Workspace): Result<EditPlan> = runCatching {
        val args = Args.parse(call.argumentsJson) ?: throw IllegalArgumentException("arguments are not a JSON object")
        val r = resolveOrFail(ws, args.str("file_path") ?: args.str("path"))
        val content = args.str("content") ?: throw IllegalArgumentException("content is missing")
        if (r.file.isDirectory) throw IllegalArgumentException("${r.rel} is a folder")
        val before = TextFile.read(r.file)
        EditPlan(listOf(EditPlan.FileChange(r.file, r.rel, before, content.replace("\r\n", "\n"))))
    }

    companion object { const val NAME = "write_file" }
}

/** edit_file (EditStyle.OLD_NEW_STRING, Gemini CLI `replace` shape): replace an exact, unique piece of text. WRITE. */
class EditFileTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load, postCheck: PostEditCheck = PostEditCheck.NONE) : EditTool(ignoreFor, postCheck) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Replace text in a file. old_string must match the file exactly (with enough context to be unique); " +
            "set replace_all to change every occurrence. An empty old_string on a missing file creates it.",
        parametersSchema = objectSchema(
            listOf(
                "file_path" to stringProp("File path, relative to the project"),
                "old_string" to stringProp("Exact text to replace"),
                "new_string" to stringProp("Replacement text"),
                "replace_all" to boolProp("Replace every occurrence"),
            ),
            listOf("file_path", "old_string", "new_string"),
        ),
        access = ToolAccess.WRITE,
    )

    override fun plan(call: ToolCall, ws: Workspace): Result<EditPlan> = runCatching {
        val args = Args.parse(call.argumentsJson) ?: throw IllegalArgumentException("arguments are not a JSON object")
        val r = resolveOrFail(ws, args.str("file_path") ?: args.str("path"))
        val old = args.str("old_string") ?: throw IllegalArgumentException("old_string is missing")
        val new = args.str("new_string") ?: throw IllegalArgumentException("new_string is missing")
        val before = TextFile.read(r.file)
        if (!before.existed) {
            if (old.isNotEmpty()) throw IllegalArgumentException("${r.rel} does not exist")
            return@runCatching EditPlan(listOf(EditPlan.FileChange(r.file, r.rel, before, new.replace("\r\n", "\n"))))
        }
        if (old.isEmpty()) throw IllegalArgumentException("old_string is empty but ${r.rel} exists; give the text to replace")
        val (after, note) = replace(r.rel, before, old, new, args.bool("replace_all") == true)
        EditPlan(listOf(EditPlan.FileChange(r.file, r.rel, before, after)), note)
    }

    companion object { const val NAME = "edit_file" }
}

/**
 * str_replace_editor (EditStyle.STR_REPLACE, the Claude text-editor shape): `command` = view | create | str_replace |
 * insert. The tool is declared WRITE (its widest effect), but each call is classified on its own ([accessFor], RV-H3b
 * MUST 1): exactly `"command": "view"` is READ (no card in « Demander », allowed in Plan) and run() then only reads;
 * every other call (create, str_replace, insert, an unknown or missing command, unparsable arguments) is WRITE.
 * insert takes `insert_text` (Claude text_editor_20250728) or `new_str` (older shape) — MUST 2.
 */
class StrReplaceEditorTool(
    ignoreFor: (File) -> IgnoreRules = IgnoreRules::load,
    postCheck: PostEditCheck = PostEditCheck.NONE,
    private val reader: ReadFileTool = ReadFileTool(ignoreFor),
) : EditTool(ignoreFor, postCheck), CallAccess {
    /** Exact match only: the same parse run() dispatches on, so a READ-cleared call can only view. */
    override fun accessFor(call: ToolCall): ToolAccess =
        if (isView(call)) ToolAccess.READ else ToolAccess.WRITE

    private fun isView(call: ToolCall): Boolean = Args.parse(call.argumentsJson)?.str("command") == "view"

    override val spec = ToolSpec(
        name = NAME,
        description = "View, create and edit files. command: view (path, view_range), create (path, file_text), " +
            "str_replace (path, old_str unique, new_str), insert (path, insert_line, insert_text).",
        parametersSchema = objectSchema(
            listOf(
                "command" to enumProp("Operation", listOf("view", "create", "str_replace", "insert")),
                "path" to stringProp("File path, relative to the project"),
                "file_text" to stringProp("Content for create"),
                "old_str" to stringProp("Exact text to replace (str_replace)"),
                "new_str" to stringProp("New text (str_replace; also accepted for insert)"),
                "insert_text" to stringProp("Text to insert (insert)"),
                "insert_line" to intProp("Insert after this line; 0 = at the top (insert)"),
                "view_range" to """{"type":"array","items":{"type":"integer"},"description":"[start, end] lines for view; end -1 = to the end"}""",
            ),
            listOf("command", "path"),
        ),
        access = ToolAccess.WRITE,
    )

    override suspend fun nonEdit(call: ToolCall, context: ToolContext): ToolOutcome? {
        if (!isView(call)) return null
        val args = Args.parse(call.argumentsJson) ?: return null
        val range = args.intList("view_range").orEmpty()
        val start = range.getOrNull(0)?.coerceAtLeast(1) ?: 1
        val end = range.getOrNull(1)?.takeIf { it > 0 }
        val json = org.json.JSONObject().put("path", args.str("path").orEmpty()).put("offset", start)
        if (end != null) json.put("limit", (end - start + 1).coerceAtLeast(1))
        val path = args.str("path").orEmpty()
        val r = workspace(context).resolve(path)
        if (r is Workspace.Resolved.Ok && r.file.isDirectory) {
            return ListDirTool().run(call.copy(argumentsJson = org.json.JSONObject().put("path", path).toString()), context)
        }
        return reader.run(call.copy(argumentsJson = json.toString()), context)
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val args = Args.parse(call.argumentsJson)
        if (args != null && isView(call)) return ApprovalPreview(ApprovalKind.OTHER, "Lire ${args.str("path").orEmpty()}", args.str("path").orEmpty())
        return super.preview(call, context)
    }

    override fun plan(call: ToolCall, ws: Workspace): Result<EditPlan> = runCatching {
        val args = Args.parse(call.argumentsJson) ?: throw IllegalArgumentException("arguments are not a JSON object")
        val command = args.str("command") ?: throw IllegalArgumentException("command is missing (view, create, str_replace, insert)")
        val r = resolveOrFail(ws, args.str("path"))
        val before = TextFile.read(r.file)
        when (command) {
            "create" -> {
                val text = args.str("file_text") ?: throw IllegalArgumentException("file_text is missing")
                EditPlan(listOf(EditPlan.FileChange(r.file, r.rel, before, text.replace("\r\n", "\n"))))
            }
            "str_replace" -> {
                if (!before.existed) throw IllegalArgumentException("${r.rel} does not exist (use create)")
                val (after, note) = replace(r.rel, before, args.str("old_str") ?: throw IllegalArgumentException("old_str is missing"), args.str("new_str").orEmpty(), false)
                EditPlan(listOf(EditPlan.FileChange(r.file, r.rel, before, after)), note)
            }
            "insert" -> {
                if (!before.existed) throw IllegalArgumentException("${r.rel} does not exist (use create)")
                val line = args.int("insert_line") ?: throw IllegalArgumentException("insert_line is missing")
                val text = (args.str("insert_text") ?: args.str("new_str") ?: throw IllegalArgumentException("insert_text (or new_str) is missing")).replace("\r\n", "\n")
                val lines = before.text.split('\n').toMutableList()
                val trailing = before.text.endsWith("\n")
                if (trailing) lines.removeAt(lines.size - 1)
                if (line < 0 || line > lines.size) throw IllegalArgumentException("insert_line $line is outside 0..${lines.size}")
                lines.addAll(line, text.removeSuffix("\n").split('\n'))
                EditPlan(listOf(EditPlan.FileChange(r.file, r.rel, before, lines.joinToString("\n") + if (trailing || before.text.isEmpty()) "\n" else "")))
            }
            "view" -> throw IllegalArgumentException("view does not change files")
            else -> throw IllegalArgumentException("unknown command '$command' (view, create, str_replace, insert)")
        }
    }

    companion object { const val NAME = "str_replace_editor" }
}

/**
 * apply_patch (EditStyle.APPLY_PATCH, the Codex V4A shape): several files in one call, all-or-nothing. Deleting a
 * file is refused here (delete_file asks separately, it is DESTRUCTIVE); add, update and move are WRITE.
 */
class ApplyPatchTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load, postCheck: PostEditCheck = PostEditCheck.NONE) : EditTool(ignoreFor, postCheck) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Edit files with a patch: *** Begin Patch, then *** Add File: <path> (lines with +), *** Update File: <path> " +
            "(optional *** Move to: <path>, @@ context, lines with ' ', '-', '+'), then *** End Patch. Use delete_file to delete.",
        parametersSchema = objectSchema(listOf("input" to stringProp("The whole patch text")), listOf("input")),
        access = ToolAccess.WRITE,
    )

    override fun plan(call: ToolCall, ws: Workspace): Result<EditPlan> = runCatching {
        val args = Args.parse(call.argumentsJson)
        val text = args?.str("input") ?: args?.str("patch") ?: call.argumentsJson.takeIf { it.contains("*** Begin Patch") }
            ?: throw IllegalArgumentException("input is missing (the patch text)")
        val ops = try { ApplyPatch.parse(text) } catch (e: ApplyPatch.PatchError) { throw IllegalArgumentException("invalid patch: ${e.message}") }
        val changes = ArrayList<EditPlan.FileChange>()
        val touched = HashSet<String>()
        for (op in ops) {
            val r = resolveOrFail(ws, op.path)
            if (!touched.add(r.rel)) throw IllegalArgumentException("${r.rel} appears twice in the patch")
            when (op) {
                is ApplyPatch.Op.Delete -> throw IllegalArgumentException("the patch deletes ${r.rel}; deleting is done with delete_file (the person is asked)")
                is ApplyPatch.Op.Add -> {
                    if (r.file.exists()) throw IllegalArgumentException("${r.rel} already exists (use *** Update File)")
                    changes += EditPlan.FileChange(r.file, r.rel, TextFile.read(r.file), op.content)
                }
                is ApplyPatch.Op.Update -> {
                    if (!r.file.isFile) throw IllegalArgumentException("${r.rel} does not exist (use *** Add File)")
                    val before = TextFile.read(r.file)
                    val after = try { ApplyPatch.applyUpdate(before.text, op.chunks, r.rel) } catch (e: ApplyPatch.PatchError) { throw IllegalArgumentException(e.message) }
                    if (op.moveTo != null) {
                        val dest = resolveOrFail(ws, op.moveTo)
                        if (dest.file.exists()) throw IllegalArgumentException("cannot move to ${dest.rel}: it exists")
                        if (!touched.add(dest.rel)) throw IllegalArgumentException("${dest.rel} appears twice in the patch")
                        changes += EditPlan.FileChange(dest.file, dest.rel, TextFile("", before.crlf, false), after, movedFrom = r.rel)
                    } else {
                        changes += EditPlan.FileChange(r.file, r.rel, before, after)
                    }
                }
            }
        }
        EditPlan(changes)
    }

    companion object { const val NAME = "apply_patch" }
}
