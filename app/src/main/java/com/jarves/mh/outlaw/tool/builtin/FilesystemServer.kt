package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.DiffEngine
import com.jarves.mh.outlaw.tool.fs.TextFile
import com.jarves.mh.outlaw.tool.fs.Workspace
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringArrayProp
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.writeAtomically
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * Built-in « Fichiers » (filesystem): scoped to the open project's root ONLY. Every path goes through
 * [Workspace.resolve] (normalisation, `..`, absolute paths and symlinks that leave the project are refused, ignored
 * secret files refused) — the same guard the native file tools use. Reads are free; write/edit/move/mkdir ask.
 */
object FilesystemServer {
    const val ID = "filesystem"
    private const val MAX_READ = 256 * 1024

    fun tools(): List<Tool> = listOf(ReadText(), ReadMultiple(), ListDir(), Search(), Info(), Allowed(), Write(), Edit(), Mkdir(), Move())

    internal fun ws(context: ToolContext) = Workspace.of(context)

    /** Resolves [path] inside the project, or the refusal message. */
    internal fun resolve(context: ToolContext, path: String?, forWrite: Boolean): Pair<File?, String> {
        if (path.isNullOrBlank()) return null to "path is missing"
        return when (val r = ws(context).resolve(path, forWrite)) {
            is Workspace.Resolved.Ok -> {
                if (forWrite && Workspace.isControlFile(r.rel)) null to "${r.rel} is an Outlaw control file; it cannot be changed by a tool"
                else r.file to r.rel
            }
            is Workspace.Resolved.Refused -> null to r.message
        }
    }

    private fun readCapped(f: File): String? {
        if (TextFile.isBinary(f)) return null
        val bytes = f.inputStream().use { s -> readUpTo(s, MAX_READ + 1) }
        val text = String(bytes, Charsets.UTF_8)
        return if (bytes.size > MAX_READ) text.take(MAX_READ) + "\n…(cut at ${MAX_READ / 1024} KB; use head/tail)" else text
    }

    class ReadText : BuiltinTool(ID, "read_text_file", "Read a text file of the project (optionally only the first `head` or last `tail` lines).",
        objectSchema(listOf("path" to stringProp("Path inside the project"), "head" to intProp("First N lines"), "tail" to intProp("Last N lines")), listOf("path")), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"path":"README.md"}""")
            val (f, rel) = resolve(context, a.str("path"), false)
            if (f == null) return err(rel)
            if (!f.isFile) return err("$rel is not a file")
            val head = a.int("head"); val tail = a.int("tail")
            if (head != null && tail != null) return err("give head or tail, not both")
            val text = readCapped(f) ?: return err("$rel is a binary file")
            val out = when {
                head != null -> text.lineSequence().take(head.coerceAtLeast(0)).joinToString("\n")
                tail != null -> text.lines().takeLast(tail.coerceAtLeast(0)).joinToString("\n")
                else -> text
            }
            return ToolOutcome(out, "lu : $rel")
        }
    }

    class ReadMultiple : BuiltinTool(ID, "read_multiple_files", "Read several project text files at once (a failing path does not stop the others).",
        objectSchema(listOf("paths" to stringArrayProp("Paths inside the project")), listOf("paths")), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val paths = args(call)?.strList("paths")?.takeIf { it.isNotEmpty() } ?: return bad("paths is missing", """{"paths":["a.kt","b.kt"]}""")
            val out = paths.take(20).joinToString("\n---\n") { p ->
                val (f, rel) = resolve(context, p, false)
                when {
                    f == null -> "$p: error: $rel"
                    !f.isFile -> "$rel: error: not a file"
                    else -> "$rel:\n" + (readCapped(f) ?: "error: binary file")
                }
            }
            return ToolOutcome(out, "lu : ${paths.size} fichier(s)")
        }
    }

    class ListDir : BuiltinTool(ID, "list_directory", "List a project directory: [DIR] and [FILE] entries.",
        objectSchema(listOf("path" to stringProp("Directory inside the project (\".\" = root)"))), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val (d, rel) = resolve(context, args(call)?.str("path") ?: ".", false)
            if (d == null) return err(rel)
            if (!d.isDirectory) return err("$rel is not a directory")
            val w = ws(context)
            val lines = (d.listFiles() ?: emptyArray()).sortedBy { it.name }.mapNotNull { f ->
                val childRel = if (rel.isEmpty() || rel == ".") f.name else "$rel/${f.name}"
                if (w.resolve(childRel) !is Workspace.Resolved.Ok) null else (if (f.isDirectory) "[DIR] " else "[FILE] ") + f.name
            }
            return ToolOutcome(lines.joinToString("\n").ifEmpty { "(empty)" }, "dossier : ${rel.ifEmpty { "." }}")
        }
    }

    class Search : BuiltinTool(ID, "search_files", "Find project files whose path matches a pattern (glob `*`/`?`, or a plain substring).",
        objectSchema(listOf("path" to stringProp("Start directory"), "pattern" to stringProp("e.g. *.kt or Login")), listOf("pattern")), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"pattern":"*.kt"}""")
            val pattern = a.str("pattern")?.takeIf { it.isNotBlank() } ?: return bad("pattern is missing", """{"pattern":"*.kt"}""")
            val (d, rel) = resolve(context, a.str("path") ?: ".", false)
            if (d == null) return err(rel)
            val rx = globRegex(pattern)
            val hits = ArrayList<String>()
            ws(context).walk(d, limit = 5000, includeDirs = true) { _, r -> if (hits.size < 200 && (rx.containsMatchIn(r.substringAfterLast('/')) || (!pattern.any { it == '*' || it == '?' } && r.contains(pattern, ignoreCase = true)))) hits += r }
            return ToolOutcome(hits.joinToString("\n").ifEmpty { "no match" }, "recherche : ${hits.size}")
        }
    }

    internal fun globRegex(glob: String): Regex {
        if (glob.none { it == '*' || it == '?' }) return Regex(Regex.escape(glob), RegexOption.IGNORE_CASE)
        val sb = StringBuilder("^")
        glob.forEach { ch -> when (ch) { '*' -> sb.append(".*"); '?' -> sb.append('.'); else -> sb.append(Regex.escape(ch.toString())) } }
        return Regex(sb.append('$').toString(), RegexOption.IGNORE_CASE)
    }

    class Info : BuiltinTool(ID, "get_file_info", "Size, type and modification time of a project path.",
        objectSchema(listOf("path" to stringProp("Path inside the project")), listOf("path")), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val (f, rel) = resolve(context, args(call)?.str("path"), false)
            if (f == null) return err(rel)
            if (!f.exists()) return err("$rel does not exist")
            val o = JSONObject().put("path", rel).put("type", if (f.isDirectory) "directory" else "file").put("size", f.length())
                .put("modified", java.time.Instant.ofEpochMilli(f.lastModified()).toString())
            return ToolOutcome(o.toString(), "infos : $rel")
        }
    }

    class Allowed : BuiltinTool(ID, "list_allowed_directories", "The only directory these tools may touch: the open project.", objectSchema(emptyList()), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome =
            ToolOutcome(context.guestWorkspace.ifBlank { context.hostWorkspace.path }, "dossiers autorisés")
    }

    class Write : BuiltinTool(ID, "write_file", "Create or overwrite a project text file (asks first, with the diff).",
        objectSchema(listOf("path" to stringProp("Path inside the project"), "content" to stringProp("Whole new content")), listOf("path", "content")), ToolAccess.WRITE) {
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
            val a = args(call)
            val (f, rel) = resolve(context, a?.str("path"), true)
            val old = f?.takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }.orEmpty()
            val diff = if (f != null) DiffEngine.unified(old, a?.str("content").orEmpty(), rel) else null
            return ApprovalPreview(ApprovalKind.FILE_EDIT, "Fichiers · écrire", rel, diffPreview = diff)
        }

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"path":"a.txt","content":"…"}""")
            val content = a.str("content") ?: return bad("content is missing", """{"path":"a.txt","content":"…"}""")
            val (f, rel) = resolve(context, a.str("path"), true)
            if (f == null) return err(rel)
            if (f.isDirectory) return err("$rel is a directory")
            f.parentFile?.mkdirs()
            writeAtomically(f, content)
            return ToolOutcome("wrote $rel (${content.length} chars)", "écrit : $rel", changedPaths = listOf(rel))
        }
    }

    /** edits: [{oldText, newText}] — each oldText must appear exactly once (applied in order). */
    internal fun applyEdits(text: String, edits: JSONArray): Pair<String?, String> {
        var cur = text
        for (i in 0 until edits.length()) {
            val e = edits.optJSONObject(i) ?: return null to "edit ${i + 1} is not an object"
            val old = e.optString("oldText"); val new = e.optString("newText")
            if (old.isEmpty()) return null to "edit ${i + 1}: oldText is empty"
            val first = cur.indexOf(old)
            if (first < 0) return null to "edit ${i + 1}: oldText not found"
            if (cur.indexOf(old, first + 1) >= 0) return null to "edit ${i + 1}: oldText appears more than once; add context"
            cur = cur.substring(0, first) + new + cur.substring(first + old.length)
        }
        return cur to ""
    }

    class Edit : BuiltinTool(ID, "edit_file", "Replace exact text in a project file: edits [{oldText,newText}] (each oldText unique). dryRun returns the diff only.",
        objectSchema(listOf("path" to stringProp("Path inside the project"), "edits" to """{"type":"array","items":{"type":"object","properties":{"oldText":{"type":"string"},"newText":{"type":"string"}},"required":["oldText","newText"]}}""", "dryRun" to boolProp("Only show the diff")), listOf("path", "edits")), ToolAccess.WRITE) {
        private fun plan(call: ToolCall, context: ToolContext): Triple<File?, String, String?> {
            val o = runCatching { JSONObject(call.argumentsJson) }.getOrNull() ?: return Triple(null, "arguments are not a JSON object", null)
            val (f, rel) = resolve(context, o.optString("path").ifBlank { null }, true)
            if (f == null) return Triple(null, rel, null)
            if (!f.isFile) return Triple(null, "$rel is not a file", null)
            val edits = o.optJSONArray("edits") ?: return Triple(null, "edits is missing", null)
            val (next, why) = applyEdits(f.readText(), edits)
            return if (next == null) Triple(null, why, null) else Triple(f, rel, next)
        }

        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
            val (f, rel, next) = plan(call, context)
            return ApprovalPreview(ApprovalKind.FILE_EDIT, "Fichiers · modifier", rel, diffPreview = if (f != null && next != null) DiffEngine.unified(f.readText(), next, rel) else null)
        }

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val (f, rel, next) = plan(call, context)
            if (f == null || next == null) return err(rel)
            val diff = DiffEngine.unified(f.readText(), next, rel)
            if (runCatching { JSONObject(call.argumentsJson).optBoolean("dryRun") }.getOrDefault(false)) return ToolOutcome(diff, "aperçu : $rel")
            writeAtomically(f, next)
            return ToolOutcome(diff, "modifié : $rel", changedPaths = listOf(rel))
        }
    }

    class Mkdir : BuiltinTool(ID, "create_directory", "Create a project directory (and its parents).",
        objectSchema(listOf("path" to stringProp("Directory inside the project")), listOf("path")), ToolAccess.WRITE) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val (f, rel) = resolve(context, args(call)?.str("path"), true)
            if (f == null) return err(rel)
            if (f.isFile) return err("$rel is a file")
            f.mkdirs()
            return ToolOutcome("created $rel", "dossier créé : $rel", changedPaths = listOf(rel))
        }
    }

    class Move : BuiltinTool(ID, "move_file", "Move or rename a project file/directory (the destination must not exist).",
        objectSchema(listOf("source" to stringProp("From"), "destination" to stringProp("To")), listOf("source", "destination")), ToolAccess.WRITE) {
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
            val a = args(call)
            return ApprovalPreview(ApprovalKind.FILE_EDIT, "Fichiers · déplacer", "${a?.str("source")} → ${a?.str("destination")}", canAlwaysAllow = false)
        }

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return bad("arguments are not a JSON object", """{"source":"a","destination":"b"}""")
            val (src, srel) = resolve(context, a.str("source"), true)
            if (src == null) return err(srel)
            val (dst, drel) = resolve(context, a.str("destination"), true)
            if (dst == null) return err(drel)
            if (!src.exists()) return err("$srel does not exist")
            if (dst.exists()) return err("$drel already exists")
            dst.parentFile?.mkdirs()
            // F4: a move waits while a Godot start holds the project quiet (GuestQuiet).
            if (!com.jarves.mh.runtime.GuestQuiet.writing(src, dst) { src.renameTo(dst) }) return err("could not move $srel")
            return ToolOutcome("moved $srel → $drel", "déplacé : $srel → $drel", changedPaths = listOf(srel, drel))
        }
    }
}
