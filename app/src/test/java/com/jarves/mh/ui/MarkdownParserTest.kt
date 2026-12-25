package com.jarves.mh.ui

import com.jarves.mh.ui.design.SyntaxHighlighter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The incremental parser and highlighter must give exactly what a one-shot parse gives. */
class MarkdownParserTest {

    private fun legacyAsNew(raw: String): List<MarkdownBlock> {
        val legacy = LegacyMarkdown.parseMarkdown(raw)
        val open = raw.lines().count { it.trim().startsWith("```") } % 2 == 1
        return legacy.mapIndexed { index, block ->
            when (block) {
                is LegacyMarkdown.MarkdownBlock.Header -> MarkdownBlock.Header(block.level, block.text)
                is LegacyMarkdown.MarkdownBlock.CodeBlock ->
                    MarkdownBlock.CodeBlock(block.language, block.code, closed = !(open && index == legacy.lastIndex))
                is LegacyMarkdown.MarkdownBlock.BulletItem -> MarkdownBlock.BulletItem(block.depth, block.text)
                is LegacyMarkdown.MarkdownBlock.NumberedItem -> MarkdownBlock.NumberedItem(block.number, block.text)
                is LegacyMarkdown.MarkdownBlock.BlockQuote -> MarkdownBlock.BlockQuote(block.text)
                is LegacyMarkdown.MarkdownBlock.HorizontalRule -> MarkdownBlock.HorizontalRule
                is LegacyMarkdown.MarkdownBlock.Paragraph -> MarkdownBlock.Paragraph(block.text)
            }
        }
    }

    @Test
    fun streamingParseEqualsLegacyParseAtEveryCharacter() {
        val samples = listOf(
            MarkdownSamples.longAnswer(),
            "# T\r\nline one\r\nline two\r\n\r\n```kotlin\r\nval a = 1\r\n```\r\n- x\r\n",
            "para\rsecond\r\r---\r1) one\r2. two",
            "```\nunclosed\n  code",
            "text ``` not a fence\n```sh\nls\n``` trailing\nafter",
        )
        for (sample in samples) {
            val parser = IncrementalMarkdownParser()
            for (end in 0..sample.length) {
                val prefix = sample.substring(0, end)
                assertEquals("prefix of $end chars", legacyAsNew(prefix), parser.parse(prefix))
            }
        }
    }

    @Test
    fun finishedBlocksKeepTheirInstances() {
        val text = MarkdownSamples.longAnswer()
        val parser = IncrementalMarkdownParser()
        val half = parser.parse(text.substring(0, text.length / 2))
        val frozen = parser.committedCount
        assertTrue("some blocks are frozen halfway", frozen > 5)
        val full = parser.parse(text)
        for (i in 0 until frozen) assertTrue("block $i reused", half[i] === full[i])
    }

    @Test
    fun nonAppendEditFallsBackToFullParse() {
        val parser = IncrementalMarkdownParser()
        parser.parse("# A\n\npara one\n\n- item\n")
        val edited = "# B\n\npara one\n\n- item\n"
        assertEquals(parseMarkdown(edited), parser.parse(edited))
        assertEquals(legacyAsNew(edited), parser.parse(edited))
    }

    @Test
    fun streamingHighlightEqualsFullHighlightAtEveryCharacter() {
        val cases = listOf(
            "kotlin" to MarkdownSamples.KOTLIN,
            "ts" to MarkdownSamples.TYPESCRIPT,
            "bash" to MarkdownSamples.BASH,
            "python" to "def f(x):\n    \"\"\"doc\n    more\"\"\"\n    return x  # c\n",
            "" to "a = 1 # hash\nb = 'x\\\ny'\n/* block\nstill */ c(2)\n",
            "unknownlang" to "x = 1 # first\ny = 2 // flips the comment marker\n",
            "html" to "<div class=\"a\">\n<!-- c\n-->\n</div>\n",
        )
        for (dark in listOf(false, true)) for ((lang, code) in cases) {
            val hl = StreamingCodeHighlighter()
            for (end in 0..code.length) {
                val prefix = code.substring(0, end)
                val expected = LegacyMarkdown.highlightCode(prefix, lang, dark)
                val actual = hl.highlight(prefix, lang, dark)
                assertEquals("$lang prefix $end", expected.text, actual.text)
                assertEquals("$lang prefix $end spans", expected.spanStyles, actual.spanStyles)
            }
        }
    }

    @Test
    fun tokenizeMatchesLegacy() {
        for ((lang, code) in listOf("kotlin" to MarkdownSamples.KOTLIN, "ts" to MarkdownSamples.TYPESCRIPT, "sh" to MarkdownSamples.BASH, "md" to MarkdownSamples.longAnswer())) {
            assertEquals(LegacySyntaxHighlighter.tokenize(code, lang), SyntaxHighlighter.tokenize(code, lang))
        }
    }

    @Test
    fun cachedHighlightEqualsFullHighlight() {
        CodeHighlightCache.clear()
        val a = CodeHighlightCache.get(MarkdownSamples.KOTLIN, "kotlin", true)
        assertTrue(a === CodeHighlightCache.get(MarkdownSamples.KOTLIN, "kotlin", true))
        assertEquals(LegacyMarkdown.highlightCode(MarkdownSamples.KOTLIN, "kotlin", true).spanStyles, a.spanStyles)
    }

    @Test
    fun languageNames() {
        assertEquals("TypeScript", codeLanguageName("ts"))
        assertEquals("Kotlin", codeLanguageName("kotlin"))
        assertEquals("Bash", codeLanguageName("bash"))
        assertEquals("Elixir", codeLanguageName("elixir"))
        assertEquals(null, codeLanguageName("  "))
    }
}
