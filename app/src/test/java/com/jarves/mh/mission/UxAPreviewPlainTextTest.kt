package com.jarves.mh.mission

import org.junit.Assert.assertEquals
import org.junit.Test

/** UXA A4 (UX_CHAT #2): [FileTranscriptSource.plainPreview] on its own — what it removes and what it keeps. */
class UxAPreviewPlainTextTest {
    private fun p(s: String) = FileTranscriptSource.plainPreview(s)

    @Test
    fun removesMarkdownMarksButKeepsTheWords() {
        assertEquals("a b c", p("> a **b** _c_"))
        assertEquals("étape 2 faite", p("2. étape 2 *faite*"))
        assertEquals("2 * 3 = 6", p("2 * 3 = 6"))
        assertEquals("snake_case_name", p("snake_case_name"))
        assertEquals("[pas un lien]", p("[pas un lien]"))
        assertEquals("", p("   "))
    }
}
