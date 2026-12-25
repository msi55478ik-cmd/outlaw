package com.jarves.mh.ui.tools

import com.jarves.mh.model.DiffLine
import com.jarves.mh.model.DiffLineType

/** Turns `git diff` text into the diff viewer's lines (line numbers from the hunk headers). Pure. */
internal object GitDiffText {
    private val HUNK = Regex("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@")

    fun parse(text: String): List<DiffLine> {
        val out = mutableListOf<DiffLine>()
        var old = 0
        var new = 0
        var inHunk = false
        for (line in text.lineSequence()) {
            val hunk = HUNK.find(line)
            when {
                hunk != null -> {
                    old = hunk.groupValues[1].toInt()
                    new = hunk.groupValues[2].toInt()
                    inHunk = true
                    out += DiffLine(DiffLineType.INFO, line)
                }
                !inHunk -> Unit // diff --git / index / --- / +++ headers
                line.startsWith("+") -> out += DiffLine(DiffLineType.ADDITION, line.substring(1), null, new++)
                line.startsWith("-") -> out += DiffLine(DiffLineType.DELETION, line.substring(1), old++, null)
                line.startsWith("\\") -> Unit // "\\ No newline at end of file"
                line.startsWith("diff ") -> inHunk = false
                else -> out += DiffLine(DiffLineType.CONTEXT, line.removePrefix(" "), old++, new++)
            }
        }
        // A trailing empty context line is the text's final newline, not content.
        if (out.lastOrNull()?.let { it.type == DiffLineType.CONTEXT && it.text.isEmpty() } == true) out.removeAt(out.lastIndex)
        return out
    }

    /** (+additions, −deletions) of a diff text. */
    fun counts(text: String): Pair<Int, Int> {
        val lines = parse(text)
        return lines.count { it.type == DiffLineType.ADDITION } to lines.count { it.type == DiffLineType.DELETION }
    }
}
