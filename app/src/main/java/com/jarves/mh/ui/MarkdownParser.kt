package com.jarves.mh.ui

/**
 * Markdown blocks for chat answers, parsed line by line.
 *
 * Streaming answers grow by a few characters per token. [IncrementalMarkdownParser] keeps every
 * block that can no longer change (a finished heading, list item, quote, rule, closed code fence or
 * a paragraph closed by a blank line) and re-parses only the text after the last such point, so the
 * cost of a token is the size of the open block, not the size of the whole answer (critique M4).
 * The result is exactly what a full parse of the same text gives; MarkdownParserTest checks this
 * at every token boundary.
 */
internal sealed interface MarkdownBlock {
    data class Header(val level: Int, val text: String) : MarkdownBlock
    /** [closed] is false only for a fence still waiting for its closing ``` (a streaming answer). */
    data class CodeBlock(val language: String, val code: String, val closed: Boolean = true) : MarkdownBlock
    data class BulletItem(val depth: Int, val text: String) : MarkdownBlock
    data class NumberedItem(val number: String, val text: String) : MarkdownBlock
    data class BlockQuote(val text: String) : MarkdownBlock
    object HorizontalRule : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    /**
     * UX-A: a GitHub-style table (a header row, a delimiter row such as `|---|:-:|`, then body rows).
     * Every row has exactly [header].size cells: short rows are padded with "", long rows are cut.
     */
    data class Table(
        val header: List<String>,
        val alignments: List<TableAlign>,
        val rows: List<List<String>>,
    ) : MarkdownBlock
    /** UxA A3: a line made only of images (`![alt](src)`, one or more): shown as a row of thumbnails. */
    data class Images(val images: List<MarkdownImage>) : MarkdownBlock
}

/** UxA A3: one image of an image-only line; [src] is a web address or a path inside the project. */
internal data class MarkdownImage(val alt: String, val src: String)

private val IMAGE_TOKEN = Regex("""!\[([^\]\n]*)]\(\s*<?([^)\s>]+)>?(?:\s+"[^"\n]*")?\s*\)""")

/**
 * UxA A3: the images of [trimmed] when the line holds nothing but images and spaces, else null (an image in the
 * middle of a sentence stays text). An unfinished `![alt](src` while streaming is not an image yet.
 */
internal fun parseImageLine(trimmed: String): List<MarkdownImage>? {
    if (!trimmed.startsWith("![")) return null
    val images = ArrayList<MarkdownImage>()
    var at = 0
    for (match in IMAGE_TOKEN.findAll(trimmed)) {
        if (trimmed.substring(at, match.range.first).isNotBlank()) return null
        images += MarkdownImage(match.groupValues[1].trim(), match.groupValues[2])
        at = match.range.last + 1
    }
    if (images.isEmpty() || trimmed.substring(at).isNotBlank()) return null
    return images
}

internal enum class TableAlign { START, CENTER, END }

private val TABLE_DELIMITER_CELL = Regex("^:?-+:?$")

/** Cells of one table line: the outer pipes are dropped and `\|` stays a literal pipe. */
internal fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.substring(1)
    if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
    val cells = ArrayList<String>()
    val cell = StringBuilder()
    var i = 0
    while (i < s.length) {
        val ch = s[i]
        if (ch == '\\' && i + 1 < s.length && s[i + 1] == '|') {
            cell.append('|')
            i += 2
            continue
        }
        if (ch == '|') {
            cells.add(cell.toString().trim())
            cell.setLength(0)
        } else {
            cell.append(ch)
        }
        i++
    }
    cells.add(cell.toString().trim())
    return cells
}

/** The alignments of a delimiter row, or null when [line] is not one for [columns] columns. */
internal fun tableDelimiter(line: String, columns: Int): List<TableAlign>? {
    val cells = splitTableRow(line)
    if (cells.size != columns) return null
    return cells.map { c ->
        if (!TABLE_DELIMITER_CELL.matches(c)) return null
        val left = c.startsWith(":")
        val right = c.endsWith(":")
        when {
            left && right -> TableAlign.CENTER
            right -> TableAlign.END
            else -> TableAlign.START
        }
    }
}

/** A line that can belong to a table: it starts with a pipe and has at least one more. */
private fun isTableLine(trimmed: String): Boolean = trimmed.startsWith("|") && trimmed.indexOf('|', 1) > 0

private val ORDERED_ITEM = Regex("^([0-9]+[.)])\\s+(.*)")

/** One-shot parse (a finished message, a file preview). */
internal fun parseMarkdown(raw: String): List<MarkdownBlock> = IncrementalMarkdownParser().parse(raw)

/**
 * Parser with a stable prefix cache. Not thread-safe: one instance per rendered message.
 * [parse] accepts any text; if it does not extend the previous one, the cache is dropped.
 * Whether it extends the previous one is checked on a sample of the frozen prefix (see
 * [samePrefix]), so a token costs O(open block), not O(answer).
 */
internal class IncrementalMarkdownParser {
    private var source: String = ""
    /** Offset in [source] of the first character after the committed (final) blocks; a line start. */
    private var committedEnd = 0
    private val committed = ArrayList<MarkdownBlock>()
    private var last: List<MarkdownBlock> = emptyList()

    /** Number of blocks currently frozen (for tests). */
    val committedCount: Int get() = committed.size

    fun parse(raw: String): List<MarkdownBlock> {
        if (raw === source) return last
        if (raw.length < committedEnd || !samePrefix(raw, source, committedEnd)) {
            committedEnd = 0
            committed.clear()
        }
        source = raw
        val state = LineState()
        val tail = ArrayList<MarkdownBlock>()
        var start = committedEnd
        val len = raw.length
        while (true) {
            var end = start
            while (end < len && raw[end] != '\n' && raw[end] != '\r') end++
            val line = raw.substring(start, end)
            state.feed(line, tail)
            if (end >= len) break
            val next = if (raw[end] == '\r' && end + 1 < len && raw[end + 1] == '\n') end + 2 else end + 1
            // A '\n'-terminated line in a clean state: everything parsed so far is final.
            if (raw[next - 1] == '\n' && state.isClean) {
                committed.addAll(tail)
                tail.clear()
                committedEnd = next
            }
            start = next
        }
        state.finish(tail)
        val result = ArrayList<MarkdownBlock>(committed.size + tail.size)
        result.addAll(committed)
        result.addAll(tail)
        last = result
        return result
    }

    /** The original line rules, unchanged; only the driver above is incremental. */
    private class LineState {
        var inCodeBlock = false
        var codeLang = ""
        val codeLines = ArrayList<String>()
        val paragraph = ArrayList<String>()
        /** UX-A: pipe lines held until we know whether they are a table (a delimiter row follows) or prose. */
        val tableLines = ArrayList<String>()
        var tableAligns: List<TableAlign>? = null

        val isClean: Boolean get() = !inCodeBlock && paragraph.isEmpty() && tableLines.isEmpty()

        /** Closes the pending pipe lines: a table when the delimiter row was seen, else plain paragraph lines. */
        private fun flushTable(out: MutableList<MarkdownBlock>) {
            if (tableLines.isEmpty()) return
            val aligns = tableAligns
            if (aligns != null) {
                flushParagraph(out)
                val header = splitTableRow(tableLines[0])
                val rows = tableLines.drop(2).map { line ->
                    val cells = splitTableRow(line)
                    List(header.size) { k -> cells.getOrElse(k) { "" } }
                }
                out.add(MarkdownBlock.Table(header, aligns, rows))
            } else {
                paragraph.addAll(tableLines)
            }
            tableLines.clear()
            tableAligns = null
        }

        /** True when [line] was taken by the table logic. */
        private fun feedTable(line: String, trimmed: String, out: MutableList<MarkdownBlock>): Boolean {
            if (tableLines.isEmpty()) {
                if (!isTableLine(trimmed)) return false
                tableLines.add(line)
                return true
            }
            if (tableAligns == null) {
                // Second line: a table only if it is the delimiter row for the header's columns.
                val aligns = if (tableLines.size == 1) tableDelimiter(trimmed, splitTableRow(tableLines[0]).size) else null
                if (aligns != null) {
                    tableAligns = aligns
                    tableLines.add(line)
                    return true
                }
                paragraph.addAll(tableLines)
                tableLines.clear()
                if (isTableLine(trimmed)) {
                    tableLines.add(line)
                    return true
                }
                return false
            }
            if (isTableLine(trimmed) || (trimmed.isNotEmpty() && trimmed.contains('|') && !trimmed.startsWith("```"))) {
                tableLines.add(line)
                return true
            }
            flushTable(out)
            return false
        }

        private fun flushParagraph(out: MutableList<MarkdownBlock>) {
            if (paragraph.isNotEmpty()) {
                val text = paragraph.joinToString("\n").trim()
                if (text.isNotEmpty()) out.add(MarkdownBlock.Paragraph(text))
                paragraph.clear()
            }
        }

        fun feed(line: String, out: MutableList<MarkdownBlock>) {
            val trimmed = line.trim()
            if (!inCodeBlock && feedTable(line, trimmed, out)) return
            if (trimmed.startsWith("```")) {
                if (inCodeBlock) {
                    out.add(MarkdownBlock.CodeBlock(codeLang, codeLines.joinToString("\n")))
                    codeLines.clear()
                    codeLang = ""
                    inCodeBlock = false
                } else {
                    flushParagraph(out)
                    inCodeBlock = true
                    codeLang = trimmed.removePrefix("```").trim()
                }
                return
            }
            if (inCodeBlock) {
                codeLines.add(line)
                return
            }
            if (trimmed.isEmpty()) {
                flushParagraph(out)
                return
            }
            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                flushParagraph(out)
                out.add(MarkdownBlock.HorizontalRule)
                return
            }
            if (trimmed.startsWith("#")) {
                flushParagraph(out)
                val level = trimmed.takeWhile { it == '#' }.length
                out.add(MarkdownBlock.Header(level, trimmed.drop(level).trim()))
                return
            }
            if (trimmed.startsWith(">")) {
                flushParagraph(out)
                out.add(MarkdownBlock.BlockQuote(trimmed.removePrefix(">").trim()))
                return
            }
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
                flushParagraph(out)
                val indent = line.takeWhile { it.isWhitespace() }.length / 2
                out.add(MarkdownBlock.BulletItem(indent, trimmed.substring(2).trim()))
                return
            }
            val images = parseImageLine(trimmed)
            if (images != null) {
                flushParagraph(out)
                out.add(MarkdownBlock.Images(images))
                return
            }
            if (trimmed[0].isDigit()) {
                val match = ORDERED_ITEM.find(trimmed)
                if (match != null) {
                    flushParagraph(out)
                    out.add(MarkdownBlock.NumberedItem(match.groupValues[1], match.groupValues[2]))
                    return
                }
            }
            paragraph.add(line)
        }

        fun finish(out: MutableList<MarkdownBlock>) {
            flushTable(out)
            if (inCodeBlock) out.add(MarkdownBlock.CodeBlock(codeLang, codeLines.joinToString("\n"), closed = false))
            flushParagraph(out)
        }
    }
}

/**
 * True when [a] and [b] agree on their first [length] characters, checked on a fixed sample: the
 * first 32, the last 96 before [length] and 64 evenly spaced positions. A full compare would make
 * every token cost O(answer) again (8 µs per token at 8 k chars on the JVM, measured). The only
 * texts a chat message is replaced with are its own continuation, a shorter restart (caught by
 * the length check) or a different message (caught by the sample with overwhelming odds).
 */
internal fun samePrefix(a: String, b: String, length: Int): Boolean {
    if (length == 0) return true
    if (a.length < length || b.length < length) return false
    val head = minOf(32, length)
    for (i in 0 until head) if (a[i] != b[i]) return false
    val tailStart = maxOf(head, length - 96)
    for (i in tailStart until length) if (a[i] != b[i]) return false
    val stride = maxOf(1, length / 64)
    var i = stride / 2
    while (i < length) {
        if (a[i] != b[i]) return false
        i += stride
    }
    return true
}
