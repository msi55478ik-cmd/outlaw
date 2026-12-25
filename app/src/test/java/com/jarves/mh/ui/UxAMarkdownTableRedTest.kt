package com.jarves.mh.ui

import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * UX-A red-first guard, old-API only (it also compiles against 3f049946, where tables were prose):
 * no row of a well-formed table may reach the answer as a paragraph of raw pipe text.
 */
class UxAMarkdownTableRedTest {
    @Test
    fun noTableRowIsLeftAsRawPipeProse() {
        val blocks = parseMarkdown("Comparatif :\n\n| Moteur | Prix |\n|---|---:|\n| Codex | 20 € |\n")
        assertFalse(blocks.toString(), blocks.any { it is MarkdownBlock.Paragraph && it.text.contains("| Codex |") })
    }
}
