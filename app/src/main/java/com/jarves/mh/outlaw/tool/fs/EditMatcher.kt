package com.jarves.mh.outlaw.tool.fs

/**
 * Finds the text an edit replaces, with fallback matchers tried in a fixed order (exact → trailing whitespace →
 * indentation-flexible → unicode-normalised quotes and dashes), the way OpenCode's edit tool and Gemini CLI's edit
 * corrector recover a near-miss from the model — but never silently: the result names the matcher that hit, and a
 * match that is not unique is an error listing the candidate line numbers (no guess between two places).
 * Text is LF-normalised by the caller.
 */
object EditMatcher {
    enum class Strategy(val label: String) {
        EXACT("exact"),
        TRAILING_WHITESPACE("ignoring trailing spaces"),
        INDENTATION("ignoring indentation"),
        NORMALIZED("ignoring quote/dash style"),
    }

    sealed interface Result {
        /** [ranges]: character ranges in the original text (one unless replace_all). */
        data class Found(val ranges: List<IntRange>, val strategy: Strategy) : Result
        data class Ambiguous(val lines: List<Int>, val strategy: Strategy) : Result
        data class NotFound(val nearest: List<Int>) : Result
    }

    fun find(text: String, oldString: String, replaceAll: Boolean = false): Result {
        if (oldString.isEmpty()) return Result.NotFound(emptyList())
        // 1. exact
        val exact = allIndexes(text, oldString)
        if (exact.isNotEmpty()) {
            return if (exact.size == 1 || replaceAll) Result.Found(exact.map { it until it + oldString.length }, Strategy.EXACT)
            else Result.Ambiguous(exact.map { lineOf(text, it) }, Strategy.EXACT)
        }
        // 2-4. line-window matchers
        val lineNormalizers = listOf(
            Strategy.TRAILING_WHITESPACE to { s: String -> s.trimEnd() },
            Strategy.INDENTATION to { s: String -> s.trim() },
            Strategy.NORMALIZED to { s: String -> normalizeUnicode(s).trim() },
        )
        val fileLines = text.split('\n')
        val starts = lineStarts(text)
        val wanted = oldString.trimEnd('\n').split('\n')
        for ((strategy, norm) in lineNormalizers) {
            val target = wanted.map(norm)
            if (target.all { it.isEmpty() }) continue
            val hits = ArrayList<Int>()
            var i = 0
            while (i + target.size <= fileLines.size) {
                var ok = true
                for (k in target.indices) if (norm(fileLines[i + k]) != target[k]) { ok = false; break }
                if (ok) hits += i
                i++
            }
            if (hits.isEmpty()) continue
            if (hits.size > 1 && !replaceAll) return Result.Ambiguous(hits.map { it + 1 }, strategy)
            val ranges = hits.map { h ->
                val from = starts[h]
                val lastLine = h + target.size - 1
                val to = starts[lastLine] + fileLines[lastLine].length
                // Keep the trailing newline of the block when the model's old_string had one.
                val end = if (oldString.endsWith("\n") && to < text.length) to + 1 else to
                from until end
            }
            return Result.Found(ranges, strategy)
        }
        return Result.NotFound(nearestLines(fileLines, wanted.firstOrNull { it.isNotBlank() }?.trim().orEmpty()))
    }

    /**
     * For a non-exact match, the replacement is re-indented by the difference between the file's first matched line
     * and the model's first old line, so a block the model wrote with the wrong indentation lands aligned.
     */
    fun adaptIndent(matched: String, oldString: String, newString: String): String {
        val fileIndent = matched.lineSequence().firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' || it == '\t' }.orEmpty()
        val modelIndent = oldString.lineSequence().firstOrNull { it.isNotBlank() }?.takeWhile { it == ' ' || it == '\t' }.orEmpty()
        if (fileIndent == modelIndent) return newString
        return newString.split('\n').joinToString("\n") { line ->
            when {
                line.isBlank() -> line
                line.startsWith(modelIndent) -> fileIndent + line.removePrefix(modelIndent)
                else -> line
            }
        }
    }

    fun normalizeUnicode(s: String): String = s
        .replace('\u2018', '\'').replace('\u2019', '\'').replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2013', '-').replace('\u2014', '-').replace('\u00A0', ' ').replace("\u2026", "...")

    private fun allIndexes(text: String, needle: String): List<Int> {
        val out = ArrayList<Int>()
        var at = text.indexOf(needle)
        while (at >= 0) {
            out += at
            at = text.indexOf(needle, at + needle.length)
        }
        return out
    }

    private fun lineStarts(text: String): IntArray {
        val starts = ArrayList<Int>()
        starts += 0
        text.forEachIndexed { i, c -> if (c == '\n') starts += i + 1 }
        return starts.toIntArray()
    }

    fun lineOf(text: String, index: Int): Int = text.substring(0, index.coerceIn(0, text.length)).count { it == '\n' } + 1

    private fun nearestLines(fileLines: List<String>, first: String): List<Int> {
        if (first.isEmpty()) return emptyList()
        val key = first.lowercase()
        val words = key.split(Regex("\\W+")).filter { it.length > 2 }.toSet()
        return fileLines.withIndex()
            .map { (i, l) ->
                val ll = l.lowercase()
                val score = if (ll.contains(key)) 100 else words.count { ll.contains(it) }
                i + 1 to score
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(3)
            .map { it.first }
            .sorted()
    }
}
