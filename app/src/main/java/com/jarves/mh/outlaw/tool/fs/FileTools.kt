package com.jarves.mh.outlaw.tool.fs

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.IgnoreRules
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext

/** Shared by the file tools: per-call workspace (the project's `.outlawignore` is re-read, it is one small file). */
abstract class FileTool(private val ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : Tool {
    protected fun workspace(context: ToolContext): Workspace = Workspace.of(context, ignoreFor(context.hostWorkspace))

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(kind = ApprovalKind.OTHER, summary = spec.name, commandOrPath = OutputClip.oneLine(call.argumentsJson, 200))
}

/**
 * read_file: one file or several in one step (HARNESS_ALL 101: fewer round trips on 4G), with line numbers, an optional
 * 1-based [offset] and [limit], size caps and binary detection. READ.
 */
class ReadFileTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : FileTool(ignoreFor) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Read text files of the project with line numbers. Pass `path`, or `paths` to read several files in one call. " +
            "Use offset/limit (1-based lines) for big files.",
        parametersSchema = objectSchema(
            listOf(
                "path" to stringProp("File path, relative to the project"),
                "paths" to stringArrayProp("Several file paths to read at once"),
                "offset" to intProp("First line to read (1-based)"),
                "limit" to intProp("Maximum number of lines"),
            ),
        ),
        access = ToolAccess.READ,
    )

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val paths = (args.strList("paths").orEmpty() + listOfNotNull(args.str("path"))).distinct()
        if (paths.isEmpty()) return badArgs(NAME, "no path given", EXPECTED)
        if (paths.size > MAX_FILES) return badArgs(NAME, "at most $MAX_FILES files per call", EXPECTED)
        val ws = workspace(context)
        val offset = (args.int("offset") ?: 1).coerceAtLeast(1)
        val limit = (args.int("limit") ?: DEFAULT_LIMIT).coerceIn(1, MAX_LINES)
        val parts = paths.map { p -> readOne(ws, p, offset, limit) }
        val content = if (parts.size == 1) parts[0].second else parts.joinToString("\n\n") { "==> ${it.first} <==\n${it.second}" }
        val failed = parts.count { it.third }
        return ToolOutcome(
            content = OutputClip.clip(content, MAX_CHARS),
            summary = if (paths.size == 1) "read ${paths[0]}" else "read ${paths.size} files",
            isError = failed == parts.size,
        )
    }

    /** (path, text, isError) */
    private fun readOne(ws: Workspace, path: String, offset: Int, limit: Int): Triple<String, String, Boolean> {
        val file = when (val r = ws.resolve(path)) {
            is Workspace.Resolved.Refused -> return Triple(path, "error: ${r.message}", true)
            is Workspace.Resolved.Ok -> r.file
        }
        if (file.isDirectory) return Triple(path, "error: $path is a directory (use list_dir)", true)
        if (!file.isFile) return Triple(path, "error: $path does not exist", true)
        if (TextFile.isBinary(file)) return Triple(path, "binary file, ${file.length()} bytes (not shown)", false)
        if (file.length() > MAX_FILE_BYTES) {
            return Triple(path, file.bufferedReader().useLines { readRange(it, offset, limit, null) }, false)
        }
        val lines = file.readText().replace("\r\n", "\n").split('\n').let { if (it.lastOrNull() == "") it.dropLast(1) else it }
        return Triple(path, readRange(lines.asSequence(), offset, limit, lines.size), false)
    }

    private fun readRange(lines: Sequence<String>, offset: Int, limit: Int, total: Int?): String {
        val sb = StringBuilder()
        var n = 0
        var last = offset - 1
        lines.drop(offset - 1).take(limit).forEachIndexed { i, line ->
            val no = offset + i
            sb.append(no.toString().padStart(6)).append('\t').append(if (line.length > MAX_LINE_CHARS) line.take(MAX_LINE_CHARS) + " …[line cut]" else line).append('\n')
            n++
            last = no
        }
        if (n == 0) return if (total == 0) "(empty file)" else "(no lines at offset $offset${total?.let { "; the file has $it lines" }.orEmpty()})"
        if (total != null && last < total) sb.append("… ${total - last} more lines (use offset=${last + 1})\n")
        return sb.toString().trimEnd('\n')
    }

    companion object {
        const val NAME = "read_file"
        const val MAX_FILES = 10
        const val DEFAULT_LIMIT = 2_000
        const val MAX_LINES = 5_000
        const val MAX_LINE_CHARS = 2_000
        const val MAX_CHARS = 60_000
        const val MAX_FILE_BYTES = 4L * 1024 * 1024
        private const val EXPECTED = """{"path": "src/Main.kt"} or {"paths": ["a.kt", "b.kt"], "offset": 1, "limit": 200}"""
    }
}

/** list_dir: a directory tree (dirs end with `/`), noise dirs and ignored files left out. READ. */
class ListDirTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : FileTool(ignoreFor) {
    override val spec = ToolSpec(
        name = NAME,
        description = "List files and folders of the project (folders end with /). Skips .git, build, node_modules and ignored files.",
        parametersSchema = objectSchema(
            listOf("path" to stringProp("Folder, relative to the project (default: the project root)"), "depth" to intProp("How many levels (default 2)")),
        ),
        access = ToolAccess.READ,
    )

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"path": "src", "depth": 2}""")
        val ws = workspace(context)
        val path = args.str("path")?.ifBlank { null } ?: "."
        val dir = when (val r = ws.resolve(path)) {
            is Workspace.Resolved.Refused -> return toolError(NAME, r.message)
            is Workspace.Resolved.Ok -> r.file
        }
        if (!dir.isDirectory) return toolError(NAME, "$path is not a folder")
        val depth = (args.int("depth") ?: 2).coerceIn(1, 8)
        val out = ArrayList<String>()
        val truncated = ws.walk(dir, MAX_ENTRIES, maxDepth = depth, includeDirs = true) { f, rel -> out += if (f.isDirectory) "$rel/" else rel }
        val body = if (out.isEmpty()) "(empty folder)" else out.joinToString("\n")
        return ToolOutcome(
            content = body + if (truncated) "\n… more entries not shown (list a subfolder)" else "",
            summary = "listed ${if (path == ".") "the project" else path} (${out.size})",
        )
    }

    companion object {
        const val NAME = "list_dir"
        const val MAX_ENTRIES = 500
    }
}

/** glob: files whose project-relative path matches a glob (double star crosses folders), newest first. READ. */
class GlobTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : FileTool(ignoreFor) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Find files by glob pattern, e.g. **/*.kt or app/src/**/Main*.kt. Newest first.",
        parametersSchema = objectSchema(listOf("pattern" to stringProp("Glob pattern"), "path" to stringProp("Folder to search in (default: project root)")), listOf("pattern")),
        access = ToolAccess.READ,
    )

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"pattern": "**/*.kt"}""")
        val pattern = args.str("pattern")?.trim()?.ifEmpty { null } ?: return badArgs(NAME, "pattern is missing", """{"pattern": "**/*.kt"}""")
        val ws = workspace(context)
        val base = when (val r = ws.resolve(args.str("path")?.ifBlank { null } ?: ".")) {
            is Workspace.Resolved.Refused -> return toolError(NAME, r.message)
            is Workspace.Resolved.Ok -> r.file
        }
        val baseRel = ws.lexicalRel(base).let { if (it == "." || it.isEmpty()) "" else "$it/" }
        val p = pattern.removePrefix("./")
        val regex = Regex(IgnoreRules.globToRegex(if (p.contains('/')) p else "**/$p"))
        val hits = ArrayList<File>()
        val truncated = ws.walk(base, MAX_SCAN) { f, rel -> if (regex.matches(rel.removePrefix(baseRel))) hits += f }
        val sorted = hits.sortedByDescending { it.lastModified() }
        val shown = sorted.take(MAX_RESULTS).map { ws.lexicalRel(it) }
        val more = sorted.size - shown.size
        val body = if (shown.isEmpty()) "no file matches $pattern" else shown.joinToString("\n")
        return ToolOutcome(
            content = body + (if (more > 0) "\n… $more more" else "") + if (truncated) "\n(search stopped after $MAX_SCAN files)" else "",
            summary = "glob $pattern: ${sorted.size}",
        )
    }

    companion object {
        const val NAME = "glob"
        const val MAX_RESULTS = 200
        const val MAX_SCAN = 20_000
    }
}

/**
 * grep: regex search over the project's text files, in-process (the same results with or without ripgrep inside the
 * Linux env, and it honours `.outlawignore`). Capped matches, long lines cut. READ.
 */
class GrepTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : FileTool(ignoreFor) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Search file contents with a regular expression. Returns path:line: text. Use `glob` to limit files (e.g. *.kt).",
        parametersSchema = objectSchema(
            listOf(
                "pattern" to stringProp("Regular expression"),
                "path" to stringProp("File or folder to search (default: project root)"),
                "glob" to stringProp("Only files matching this glob"),
                "ignore_case" to boolProp("Case-insensitive"),
                "max_results" to intProp("Maximum matches (default 100)"),
            ),
            listOf("pattern"),
        ),
        access = ToolAccess.READ,
    )

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val expected = """{"pattern": "fun main", "glob": "*.kt"}"""
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", expected)
        val pattern = args.str("pattern")?.ifEmpty { null } ?: return badArgs(NAME, "pattern is missing", expected)
        val regex = runCatching {
            if (args.bool("ignore_case") == true) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
        }.getOrElse { return badArgs(NAME, "invalid regular expression: ${it.message?.lineSequence()?.firstOrNull()}", expected) }
        val ws = workspace(context)
        val base = when (val r = ws.resolve(args.str("path")?.ifBlank { null } ?: ".")) {
            is Workspace.Resolved.Refused -> return toolError(NAME, r.message)
            is Workspace.Resolved.Ok -> r.file
        }
        val globRegex = args.str("glob")?.trim()?.ifEmpty { null }?.let { g -> Regex(IgnoreRules.globToRegex(if (g.contains('/')) g else "**/$g")) }
        val max = (args.int("max_results") ?: 100).coerceIn(1, 500)
        val out = ArrayList<String>()
        var files = 0
        var total = 0
        // SHOULD 9: the model's regex runs in-process — honour Stop between files and cap the whole search in time.
        val job = currentCoroutineContext()[Job]
        val deadline = System.nanoTime() + TIME_BUDGET_MS * 1_000_000
        var timedOut = false
        ws.walk(base, MAX_FILES, shouldStop = {
            if (job?.isActive == false) throw CancellationException("grep stopped")
            (System.nanoTime() > deadline).also { if (it) timedOut = true }
        }) { f, rel ->
            if (globRegex != null && !globRegex.matches(rel)) return@walk
            if (f.length() > MAX_FILE_BYTES || TextFile.isBinary(f)) return@walk
            var hit = false
            runCatching {
                f.bufferedReader().useLines { seq ->
                    seq.forEachIndexed { i, line ->
                        // RV-H3b SHOULD 5: the budget and Stop are also checked INSIDE a match (catastrophic regex).
                        if (regex.containsMatchIn(BudgetedChars(line, deadline, job))) {
                            total++
                            hit = true
                            if (out.size < max) out += "$rel:${i + 1}: ${if (line.length > 300) line.take(300) + " …" else line.trim()}"
                        }
                    }
                }
            }.onFailure { if (it is BudgetedChars.OutOfBudget) timedOut = true }
            if (hit) files++
        }
        val body = if (out.isEmpty()) "no match for /$pattern/" else out.joinToString("\n")
        return ToolOutcome(
            content = OutputClip.clip(
                body + (if (total > out.size) "\n… ${total - out.size} more matches (narrow the pattern or the path)" else "") +
                    (if (timedOut) "\n(search stopped after ${TIME_BUDGET_MS / 1000} s; narrow the path or the glob)" else ""),
                30_000,
            ),
            summary = "grep /$pattern/: $total in $files files",
        )
    }

    /** A line as the regex engine reads it: every 1024 reads, past the deadline or after Stop, the match is abandoned. */
    internal class BudgetedChars(private val s: CharSequence, private val deadline: Long, private val job: Job?) : CharSequence {
        class OutOfBudget : RuntimeException("grep time budget exceeded")

        private var reads = 0
        override val length: Int get() = s.length

        override fun get(index: Int): Char {
            if ((++reads and 1023) == 0 && (System.nanoTime() > deadline || job?.isActive == false)) throw OutOfBudget()
            return s[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = BudgetedChars(s.subSequence(startIndex, endIndex), deadline, job)

        override fun toString(): String = s.toString()
    }

    companion object {
        const val NAME = "grep"
        const val MAX_FILES = 20_000
        const val MAX_FILE_BYTES = 2L * 1024 * 1024
        const val TIME_BUDGET_MS = 20_000L
    }
}

/** delete_file: removes one file (never a folder). DESTRUCTIVE: asks in Demander and Auto, refused in Plan, no « Toujours ». */
class DeleteFileTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : FileTool(ignoreFor) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Delete one file of the project. The person is always asked first.",
        parametersSchema = objectSchema(listOf("path" to stringProp("File to delete")), listOf("path")),
        access = ToolAccess.DESTRUCTIVE,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val path = Args.parse(call.argumentsJson)?.str("path").orEmpty()
        return ApprovalPreview(kind = ApprovalKind.FILE_DELETE, summary = "Supprimer $path", commandOrPath = path, canAlwaysAllow = false)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val path = Args.parse(call.argumentsJson)?.str("path")?.ifBlank { null } ?: return badArgs(NAME, "path is missing", """{"path": "old/File.kt"}""")
        val file = when (val r = workspace(context).resolve(path, forWrite = true)) {
            is Workspace.Resolved.Refused -> return toolError(NAME, r.message)
            is Workspace.Resolved.Ok -> r.file
        }
        if (file.isDirectory) return toolError(NAME, "$path is a folder; only files are deleted")
        if (!file.exists()) return toolError(NAME, "$path does not exist")
        // Critic F4 S2: a delete is a write the Godot quiet window waits out.
        if (!com.jarves.mh.runtime.GuestQuiet.writing(file) { file.delete() }) return toolError(NAME, "could not delete $path")
        return ToolOutcome(content = "deleted $path", summary = "deleted $path", changedPaths = listOf(path))
    }

    companion object { const val NAME = "delete_file" }
}
