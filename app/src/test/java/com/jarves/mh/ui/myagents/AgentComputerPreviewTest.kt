package com.jarves.mh.ui.myagents

import com.jarves.mh.ui.TerminalOutputLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Brief R4 « Ordinateur »: the computer card's live screen is the tail of the agent's terminal. */
class AgentComputerPreviewTest {
    @Test fun theScreenShowsTheLastCommandsAndTheirOutputNewestLast() {
        val lines = listOf(
            TerminalOutputLine(command = "ls", output = "app\nbuild.gradle\n"),
            TerminalOutputLine(command = "./gradlew test", output = "BUILD SUCCESSFUL in 41s\n\n"),
        )
        assertEquals(listOf("$ ls", "app", "build.gradle", "$ ./gradlew test", "BUILD SUCCESSFUL in 41s"), computerPreview(lines))
    }

    @Test fun itKeepsOnlyTheLastLinesAndNothingWhenTheTerminalIsEmpty() {
        val long = List(20) { TerminalOutputLine(command = "echo $it", output = "$it") }
        val p = computerPreview(long, max = 8)
        assertEquals(8, p.size)
        assertEquals("19", p.last())
        assertTrue(computerPreview(emptyList()).isEmpty())
    }

    @Test fun aKeyTypedInTheTerminalIsMaskedOnTheCard() {
        val p = computerPreview(listOf(TerminalOutputLine(command = "export OPENAI_API_KEY=sk-proj-AbCdEf1234567890GhIjKlMnOpQr", output = "")))
        assertEquals(1, p.size)
        assertTrue(p[0], "AbCdEf1234567890GhIjKlMnOpQr" !in p[0])
    }

    /** Code critic B1 R5 NIT 7: a key's body never shows, even once its BEGIN line has scrolled out of the tail. */
    @Test fun aPrivateKeyBodyIsMaskedWholeEvenWithoutItsBeginLine() {
        val body = List(12) { "MIIEowIBAAKCAQEA" + "q+/Zx".repeat(8) + it }
        val key = (listOf("-----BEGIN RSA PRIVATE KEY-----") + body + "-----END RSA PRIVATE KEY-----").joinToString("\n")
        val p = computerPreview(listOf(TerminalOutputLine(command = "cat id_rsa", output = key)))
        assertEquals(8, p.size)
        assertTrue(p.toString(), p.none { "q+/Zx" in it })
        assertEquals("-----END RSA PRIVATE KEY-----", p.last())
    }

    @Test fun aHugeOutputCostsOnlyItsLastLines() {
        val huge = (0 until 200_000).joinToString("\n") { "line $it" }
        val p = computerPreview(listOf(TerminalOutputLine(command = "seq", output = huge)))
        assertEquals((199_992 until 200_000).map { "line $it" }, p)
    }
}
