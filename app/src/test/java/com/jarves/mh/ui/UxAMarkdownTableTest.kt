package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** UX-A: a Markdown table in an answer is a real table block, also while it streams. */
class UxAMarkdownTableTest {

    private val answer = "Voici le comparatif :\n" +
        "| Modèle | Prix | Vitesse |\n" +
        "|:---|:---:|---:|\n" +
        "| Éco | 1 € | **rapide** |\n" +
        "| Max | 9 € |\n" +
        "\nC’est tout."

    private val table = MarkdownBlock.Table(
        header = listOf("Modèle", "Prix", "Vitesse"),
        alignments = listOf(TableAlign.START, TableAlign.CENTER, TableAlign.END),
        rows = listOf(listOf("Éco", "1 €", "**rapide**"), listOf("Max", "9 €", "")),
    )

    @Test
    fun aPipeTableIsATableBlockBetweenItsParagraphs() {
        assertEquals(
            listOf(MarkdownBlock.Paragraph("Voici le comparatif :"), table, MarkdownBlock.Paragraph("C’est tout.")),
            parseMarkdown(answer),
        )
    }

    @Test
    fun streamingGivesTheOneShotResultAtEveryCharacter() {
        val parser = IncrementalMarkdownParser()
        for (n in 1..answer.length) {
            val prefix = answer.substring(0, n)
            assertEquals("prefix of $n chars", parseMarkdown(prefix), parser.parse(prefix))
        }
    }

    @Test
    fun pipesWithoutADelimiterRowStayProse() {
        assertEquals(
            listOf(MarkdownBlock.Paragraph("| pas | un tableau |\nsuite")),
            parseMarkdown("| pas | un tableau |\nsuite"),
        )
        // An escaped pipe is a literal pipe inside a cell.
        assertEquals(listOf("a|b", "c"), splitTableRow("| a\\|b | c |"))
    }
}
