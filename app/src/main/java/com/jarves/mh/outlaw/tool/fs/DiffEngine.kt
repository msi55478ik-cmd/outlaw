package com.jarves.mh.outlaw.tool.fs

/**
 * The one diff engine behind every edit style (str_replace, apply_patch, old/new string, write_file): the approval
 * card, the tool reply, per-hunk review (item 24, H8) and checkpoints all read the same unified diff, whichever shape
 * the model used. Line-based: common prefix and suffix are trimmed, the middle is diffed with an LCS table when it is
 * small enough (else shown as one replace), then grouped into hunks with [context] lines around each change.
 */
object DiffEngine {
    data class Hunk(val oldStart: Int, val oldCount: Int, val newStart: Int, val newCount: Int, val lines: List<String>)

    private const val MAX_LCS_CELLS = 4_000_000L

    fun unified(oldText: String, newText: String, path: String, context: Int = 3): String {
        if (oldText == newText) return ""
        val hunks = hunks(oldText, newText, context)
        if (hunks.isEmpty()) return ""
        val header = if (oldText.isEmpty()) "--- /dev/null\n+++ b/$path\n" else if (newText.isEmpty()) "--- a/$path\n+++ /dev/null\n" else "--- a/$path\n+++ b/$path\n"
        return header + hunks.joinToString("") { h ->
            "@@ -${h.oldStart},${h.oldCount} +${h.newStart},${h.newCount} @@\n" + h.lines.joinToString("") { "$it\n" }
        }
    }

    /** (+added, -removed) line counts of a unified diff. */
    fun stats(diff: String): Pair<Int, Int> {
        var add = 0
        var del = 0
        diff.lineSequence().forEach {
            if (it.startsWith("+") && !it.startsWith("+++")) add++
            if (it.startsWith("-") && !it.startsWith("---")) del++
        }
        return add to del
    }

    fun hunks(oldText: String, newText: String, context: Int = 3): List<Hunk> {
        val a = splitLines(oldText)
        val b = splitLines(newText)
        val ops = ops(a, b)
        val result = ArrayList<Hunk>()
        var i = 0
        while (i < ops.size) {
            if (ops[i].type == ' ') { i++; continue }
            var start = i
            var back = 0
            while (start > 0 && ops[start - 1].type == ' ' && back < context) { start--; back++ }
            var end = i
            var lastChange = i
            while (end < ops.size) {
                if (ops[end].type != ' ') lastChange = end
                else if (end - lastChange > context * 2) break
                end++
            }
            val stop = minOf(ops.size, lastChange + 1 + context)
            val slice = ops.subList(start, stop)
            val oldStart = slice.firstOrNull { it.type != '+' }?.oldIndex ?: (slice.first().oldIndex)
            val newStart = slice.firstOrNull { it.type != '-' }?.newIndex ?: (slice.first().newIndex)
            val oldCount = slice.count { it.type != '+' }
            val newCount = slice.count { it.type != '-' }
            result += Hunk(
                oldStart = if (oldCount == 0) oldStart else oldStart + 1,
                oldCount = oldCount,
                newStart = if (newCount == 0) newStart else newStart + 1,
                newCount = newCount,
                lines = slice.map { "${it.type}${it.text}" },
            )
            i = stop
        }
        return result
    }

    private data class Op(val type: Char, val text: String, val oldIndex: Int, val newIndex: Int)

    private fun ops(a: List<String>, b: List<String>): List<Op> {
        var pre = 0
        while (pre < a.size && pre < b.size && a[pre] == b[pre]) pre++
        var suf = 0
        while (suf < a.size - pre && suf < b.size - pre && a[a.size - 1 - suf] == b[b.size - 1 - suf]) suf++
        val out = ArrayList<Op>(a.size + b.size)
        for (k in 0 until pre) out += Op(' ', a[k], k, k)
        val am = a.subList(pre, a.size - suf)
        val bm = b.subList(pre, b.size - suf)
        if (am.size.toLong() * bm.size.toLong() <= MAX_LCS_CELLS) {
            lcsOps(am, bm, pre, pre, out)
        } else {
            am.forEachIndexed { k, s -> out += Op('-', s, pre + k, pre) }
            bm.forEachIndexed { k, s -> out += Op('+', s, pre + am.size, pre + k) }
        }
        for (k in 0 until suf) out += Op(' ', a[a.size - suf + k], a.size - suf + k, b.size - suf + k)
        return out
    }

    private fun lcsOps(a: List<String>, b: List<String>, aOff: Int, bOff: Int, out: MutableList<Op>) {
        val n = a.size
        val m = b.size
        val table = Array(n + 1) { IntArray(m + 1) }
        for (x in n - 1 downTo 0) for (y in m - 1 downTo 0) {
            table[x][y] = if (a[x] == b[y]) table[x + 1][y + 1] + 1 else maxOf(table[x + 1][y], table[x][y + 1])
        }
        var x = 0
        var y = 0
        while (x < n && y < m) {
            when {
                a[x] == b[y] -> { out += Op(' ', a[x], aOff + x, bOff + y); x++; y++ }
                table[x + 1][y] >= table[x][y + 1] -> { out += Op('-', a[x], aOff + x, bOff + y); x++ }
                else -> { out += Op('+', b[y], aOff + x, bOff + y); y++ }
            }
        }
        while (x < n) { out += Op('-', a[x], aOff + x, bOff + y); x++ }
        while (y < m) { out += Op('+', b[y], aOff + x, bOff + y); y++ }
    }

    /** Lines without their terminator; a missing final newline is marked like diff does. */
    private fun splitLines(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val lines = text.split('\n').toMutableList()
        if (lines.last().isEmpty()) lines.removeAt(lines.size - 1) else lines[lines.size - 1] = lines.last() + "\n\\ No newline at end of file"
        return lines
    }
}
