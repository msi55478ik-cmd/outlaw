package com.jarves.mh.ui

/**
 * C11 (whole-app audit, SHOULD): the saved terminal history is bounded as a whole (~1 MB of text), not only per line.
 * The newest lines keep their output first; older lines keep the end of theirs, then only their command.
 */
internal object TerminalHistoryBudget {
    const val BUDGET_CHARS: Int = 1_000_000

    fun trim(lines: List<TerminalOutputLine>, perLineMax: Int, budget: Int = BUDGET_CHARS): List<TerminalOutputLine> {
        var left = budget
        val kept = ArrayList<TerminalOutputLine>(lines.size)
        for (line in lines.asReversed()) {
            val room = minOf(perLineMax, left).coerceAtLeast(0)
            val output = if (line.output.length <= room) line.output else line.output.takeLast(room)
            left -= output.length + line.command.length
            kept += if (output === line.output) line else line.copy(output = output)
        }
        return kept.asReversed()
    }
}
