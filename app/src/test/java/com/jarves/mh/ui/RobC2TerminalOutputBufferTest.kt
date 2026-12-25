package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** C2 (whole-app audit): the terminal's live output is bounded, sanitised per chunk, and keeps split accents whole. */
class RobC2TerminalOutputBufferTest {
    @Test fun onlyTheLastMaxCharactersAreKept() {
        val b = TerminalOutputBuffer(max = 1_000)
        repeat(5_000) { b.appendText("ligne $it\n") }
        val t = b.text()
        assertEquals(1_000, t.length)
        assertTrue(t.endsWith("ligne 4999\n"))
    }

    @Test fun aLongStreamStaysLinear() {
        // 64 MB through a 200 000-char buffer: re-sanitising the whole text on every chunk would take minutes.
        val b = TerminalOutputBuffer(max = 200_000)
        val chunk = ("\u001B[32mok\u001B[0m compile step ".repeat(500) + "\n").toByteArray()
        val start = System.nanoTime()
        var total = 0L
        while (total < 64L * 1024 * 1024) { b.append(chunk, chunk.size); total += chunk.size }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("took $ms ms", ms < 20_000)
        assertTrue(b.text().length <= 200_000)
        assertFalse(b.text().contains('\u001B'))
    }

    /** Code critic r3 S2: a complete ESC % / # / * / + sequence is removed and never holds back what follows. */
    @Test fun aCompleteThreeCharEscapeShowsWhatFollowsAtOnce() {
        val b = TerminalOutputBuffer(max = 1_000)
        b.appendText("\u001b%Gok")
        assertEquals("ok", b.text())
        val c = TerminalOutputBuffer(max = 1_000)
        c.appendText("a\u001b#8b\u001b+Bc\u001b*0d")
        assertEquals("abcd", c.text())
        // Code critic r4 N5: with intermediates (ESC % / F) or another final (ESC # A), still removed whole.
        val d = TerminalOutputBuffer(max = 1_000)
        d.appendText("a\u001b%/Fb\u001b#Ac")
        assertEquals("abc", d.text())
    }

    /** Code critic r3 S2: « ESC % » alone at the end of a read is held, and released by the next read. */
    @Test fun aCutThreeCharEscapeIsHeldUntilTheNextChunk() {
        val b = TerminalOutputBuffer(max = 1_000)
        b.appendText("Password\u001b%")
        assertEquals("Password", b.text())
        b.appendText("G: ")
        assertEquals("Password: ", b.text())
    }

    /** Code critic r1 N6: a complete two-character escape never holds back the text after it. */
    @Test fun aShortEscapeDoesNotFreezeWhatFollows() {
        val b = TerminalOutputBuffer(max = 1_000)
        b.appendText("a\u001B=bonjour")
        assertTrue(b.text(), b.text().contains("bonjour"))
    }

    @Test fun anAccentSplitAcrossTwoReadsStaysWhole() {
        val b = TerminalOutputBuffer(max = 1_000)
        val bytes = "Réussi à 100 %".toByteArray()
        val cut = bytes.indexOfFirst { it.toInt() and 0xFF == 0xC3 } + 1 // inside « é »
        b.append(bytes.copyOfRange(0, cut), cut)
        b.append(bytes.copyOfRange(cut, bytes.size), bytes.size - cut)
        assertEquals("Réussi à 100 %", b.text())
    }

    @Test fun anEscapeSequenceSplitAcrossTwoReadsIsStillRemoved() {
        val b = TerminalOutputBuffer(max = 1_000)
        b.appendText("avant \u001B[3")
        b.appendText("2mvert\u001B[0m après")
        assertEquals("avant vert après", b.text())
    }

    @Test fun theProjectMarkerIsFoundEvenWhenSplitAndItsLineIsKeptApart() {
        val marker = "__POCKETDEV_CWD_abc__"
        val b = TerminalOutputBuffer(max = 1_000, marker = marker)
        b.appendText("sortie\n__POCKETDEV_")
        assertFalse(b.markerSeen)
        b.appendText("CWD_abc__/workspace/p/src\n")
        b.finish()
        assertTrue(b.markerSeen)
        assertEquals("sortie\n", b.text())
        assertEquals("/workspace/p/src", b.afterMarker().lineSequence().first())
    }

    @Test fun aHeldBackTailIsShownAtTheEnd() {
        val b = TerminalOutputBuffer(max = 1_000, marker = "__M__")
        b.appendText("fin _")
        b.finish()
        assertEquals("fin _", b.text())
    }

    @Test fun recentGivesTheEndForPromptDetection() {
        val b = TerminalOutputBuffer(max = 10_000)
        b.appendText("x".repeat(9_000) + "Do you want to continue? [Y/n]")
        assertTrue(b.recent(500).endsWith("[Y/n]"))
        assertEquals(500, b.recent(500).length)
    }
}
