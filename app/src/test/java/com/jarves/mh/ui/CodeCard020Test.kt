package com.jarves.mh.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.jarves.mh.ui.design.TokenKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.0 (carried): code blocks are anthracite cards in agent and group chats only; every colour on them is AA. */
class CodeCard020Test {
    private fun ratio(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05; val lb = b.luminance() + 0.05
        return (maxOf(la, lb) / minOf(la, lb)).toDouble()
    }

    @Test fun tokens() {
        assertEquals(Color(0xFF1E2024), CodeCard.FILL)
        assertEquals(Color(0xFFE8E8E8), CodeCard.INK)
    }

    @Test fun everyColourOnTheCardIsAA() {
        val inks = TokenKind.entries.mapNotNull { syntaxColor(it, dark = true) } + listOf(CodeCard.INK, CodeCard.META, CodeCard.DONE)
        inks.forEach { c -> assertTrue("$c on the card: " + ratio(c, CodeCard.FILL), ratio(c, CodeCard.FILL) >= 4.5) }
    }

    @Test fun agentSideOnly() {
        assertTrue(CodeCard.applies(agentChat = true, groupChat = false))
        assertTrue(CodeCard.applies(agentChat = false, groupChat = true))
        assertFalse("the code chat keeps its cream box", CodeCard.applies(agentChat = false, groupChat = false))
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val md = File(main, "java/com/jarves/mh/ui/MarkdownText.kt").readText()
        assertTrue("highlighted with the dark palette on the card", md.contains("val codeDark = dark || anthracite"))
    }
}
