/*
 * Portions adapted from OpenAI Codex CLI (https://github.com/openai/codex, codex-rs/apply-patch: parser.rs,
 * seek_sequence.rs, lib.rs at 16e578dd1dda), Copyright 2025 OpenAI, licensed under the Apache License, Version 2.0
 * (http://www.apache.org/licenses/LICENSE-2.0). Ported to Kotlin and changed for Outlaw: deletes are refused here
 * (delete_file is a separate DESTRUCTIVE tool), the patch is applied all-or-nothing, paths are confined to the project.
 * See THIRD_PARTY_NOTICES.
 */
package com.jarves.mh.outlaw.tool.fs

/**
 * The V4A patch format (`*** Begin Patch` … `*** End Patch`) that OpenAI models are trained to emit through
 * `apply_patch`. [parse] turns the text into file operations; [applyUpdate] applies the chunks of one file with
 * context seeking of decreasing strictness (exact → trailing whitespace → trimmed → unicode-normalised).
 */
object ApplyPatch {
    sealed interface Op {
        val path: String
        data class Add(override val path: String, val content: String) : Op
        data class Delete(override val path: String) : Op
        data class Update(override val path: String, val moveTo: String?, val chunks: List<Chunk>) : Op
    }

    data class Chunk(val context: String?, val oldLines: List<String>, val newLines: List<String>, val endOfFile: Boolean)

    class PatchError(message: String) : Exception(message)

    private const val BEGIN = "*** Begin Patch"
    private const val END = "*** End Patch"
    private const val ADD = "*** Add File: "
    private const val DELETE = "*** Delete File: "
    private const val UPDATE = "*** Update File: "
    private const val MOVE = "*** Move to: "
    private const val EOF = "*** End of File"

    fun parse(patchText: String): List<Op> {
        val lines = unwrap(patchText).split('\n').map { it.removeSuffix("\r") }
        val first = lines.indexOfFirst { it.trim() == BEGIN }
        if (first < 0) throw PatchError("the patch must start with '$BEGIN'")
        val last = lines.indexOfLast { it.trim() == END }
        if (last <= first) throw PatchError("the patch must end with '$END'")
        val body = lines.subList(first + 1, last)
        val ops = ArrayList<Op>()
        var i = 0
        while (i < body.size) {
            val line = body[i]
            when {
                line.isBlank() -> i++
                line.startsWith(ADD) -> {
                    val path = line.removePrefix(ADD).trim()
                    i++
                    val content = StringBuilder()
                    while (i < body.size && !body[i].startsWith("*** ")) {
                        val l = body[i]
                        if (!l.startsWith("+")) throw PatchError("line ${first + 2 + i}: every line of an added file starts with '+'")
                        content.append(l.substring(1)).append('\n')
                        i++
                    }
                    ops += Op.Add(path, content.toString())
                }
                line.startsWith(DELETE) -> { ops += Op.Delete(line.removePrefix(DELETE).trim()); i++ }
                line.startsWith(UPDATE) -> {
                    val path = line.removePrefix(UPDATE).trim()
                    i++
                    var moveTo: String? = null
                    if (i < body.size && body[i].startsWith(MOVE)) { moveTo = body[i].removePrefix(MOVE).trim(); i++ }
                    val chunks = ArrayList<Chunk>()
                    while (i < body.size && (!body[i].startsWith("*** ") || body[i] == EOF)) {
                        var context: String? = null
                        if (body[i].startsWith("@@")) {
                            context = body[i].removePrefix("@@").trim().ifEmpty { null }
                            i++
                        }
                        val old = ArrayList<String>()
                        val new = ArrayList<String>()
                        var eof = false
                        var sawLine = false
                        while (i < body.size) {
                            val l = body[i]
                            if (l == EOF) { eof = true; i++; break }
                            if (l.startsWith("@@") || l.startsWith("*** ")) break
                            when {
                                l.isEmpty() -> { old += ""; new += "" }
                                l[0] == ' ' -> { old += l.substring(1); new += l.substring(1) }
                                l[0] == '-' -> old += l.substring(1)
                                l[0] == '+' -> new += l.substring(1)
                                else -> throw PatchError("line ${first + 2 + i}: '$l' — chunk lines start with ' ', '-' or '+'")
                            }
                            sawLine = true
                            i++
                        }
                        if (!sawLine && context == null && !eof) break
                        chunks += Chunk(context, old, new, eof)
                    }
                    if (chunks.isEmpty() && moveTo == null) throw PatchError("'$UPDATE$path' has no change")
                    ops += Op.Update(path, moveTo, chunks)
                }
                else -> throw PatchError("line ${first + 2 + i}: unexpected '$line' (expected '$ADD', '$UPDATE', '$DELETE' or '$END')")
            }
        }
        if (ops.isEmpty()) throw PatchError("the patch changes no file")
        return ops
    }

    /** New content of a file after [chunks]; [original] is LF text. Throws [PatchError] naming the context not found. */
    fun applyUpdate(original: String, chunks: List<Chunk>, path: String): String {
        val lines = original.split('\n').toMutableList()
        val hadFinalNewline = original.endsWith("\n")
        if (hadFinalNewline) lines.removeAt(lines.size - 1)
        val replacements = ArrayList<Triple<Int, Int, List<String>>>()
        var index = 0
        for (chunk in chunks) {
            chunk.context?.let { ctx ->
                val at = seek(lines, listOf(ctx), index, false)
                    ?: throw PatchError("$path: context '@@ $ctx' not found")
                index = at + 1
            }
            if (chunk.oldLines.isEmpty()) {
                // Pure insertion: at the end of the file, or right after the context line.
                val at = if (chunk.context == null) lines.size else index
                replacements += Triple(at, 0, chunk.newLines)
                continue
            }
            var pattern = chunk.oldLines
            var newLines = chunk.newLines
            var found = seek(lines, pattern, index, chunk.endOfFile)
            if (found == null && pattern.lastOrNull() == "") {
                pattern = pattern.dropLast(1)
                if (newLines.lastOrNull() == "") newLines = newLines.dropLast(1)
                found = seek(lines, pattern, index, chunk.endOfFile)
            }
            if (found == null) {
                throw PatchError("$path: could not find the lines to change:\n" + chunk.oldLines.take(6).joinToString("\n") { "  $it" })
            }
            replacements += Triple(found, pattern.size, newLines)
            index = found + pattern.size
        }
        // RV-H3 MUST 7 (Codex order): ascending by start (stable, so file order breaks ties), applied in reverse — for
        // equal starts the LATER chunk is applied first and an earlier pure insertion is never removed by it.
        replacements.sortedBy { it.first }.asReversed().forEach { (start, count, repl) ->
            repeat(count) { lines.removeAt(start) }
            lines.addAll(start, repl)
        }
        val text = lines.joinToString("\n")
        return if (hadFinalNewline || original.isEmpty()) "$text\n" else text
    }

    /** Index of [pattern] in [lines] at or after [start] (from the end first when [eof]); null when absent. */
    fun seek(lines: List<String>, pattern: List<String>, start: Int, eof: Boolean): Int? {
        if (pattern.isEmpty()) return start
        if (pattern.size > lines.size) return null
        val normalizers: List<(String) -> String> = listOf(
            { it },
            { it.trimEnd() },
            { it.trim() },
            { EditMatcher.normalizeUnicode(it).trim() },
        )
        val lastStart = lines.size - pattern.size
        val searchFrom = if (eof && lastStart >= start) lastStart else start
        for (norm in normalizers) {
            val target = pattern.map(norm)
            for (i in searchFrom..lastStart) if (matchesAt(lines, target, i, norm)) return i
            if (eof && searchFrom != start) for (i in start until searchFrom) if (matchesAt(lines, target, i, norm)) return i
        }
        return null
    }

    private fun matchesAt(lines: List<String>, target: List<String>, at: Int, norm: (String) -> String): Boolean {
        for (k in target.indices) if (norm(lines[at + k]) != target[k]) return false
        return true
    }

    /** Accepts the patch inside a heredoc (`apply_patch <<'EOF'`) or a markdown fence, as models sometimes send it. */
    private fun unwrap(text: String): String {
        var t = text.trim().replace("\r\n", "\n")
        if (t.startsWith("```")) t = t.substringAfter('\n').substringBeforeLast("```").trim()
        if (t.startsWith("apply_patch") || t.startsWith("<<")) {
            val begin = t.indexOf(BEGIN)
            val end = t.lastIndexOf(END)
            if (begin >= 0 && end > begin) t = t.substring(begin, end + END.length)
        }
        return t
    }
}
