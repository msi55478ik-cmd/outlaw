package com.jarves.mh.outlaw.tool

import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecOutput
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import com.jarves.mh.ui.ToolSummaryText
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** C1: a command stopped at the cap says so to the model and, translated, on the tool card. */
class RobC1ShellSummaryTest {
    private val k = ToolTestKit()

    @After fun done() { k.close() }

    private class TooLongExec(private val home: File) : LinuxExec {
        override fun available() = true
        override fun guestHome(): File = home
        override fun toolsDir() = ExecDir(home, home.absolutePath)
        override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?) =
            ExecResult(143, "y\ny\n", truncated = true, outputTooLong = true)
    }

    @Test fun theModelAndTheCardAreToldTheOutputWasTooLong() = runBlocking {
        val sh = ShellTool(TooLongExec(k.tmp))
        val out = sh.run(k.call(ShellTool.NAME, "command" to "yes"), k.context)
        assertTrue(out.isError)
        assertTrue(out.content, out.content.contains("stopped: output too long"))
        assertTrue(out.summary, out.summary.endsWith("→ " + ExecOutput.TOO_LONG_SUMMARY))
        assertEquals("$ yes → sortie trop longue", ToolSummaryText.localize(out.summary, "sortie trop longue"))
    }

    @Test fun otherSummariesAreLeftAlone() {
        assertEquals("$ ls → 0", ToolSummaryText.localize("$ ls → 0", "sortie trop longue"))
        assertEquals("$ echo output too long → 0", ToolSummaryText.localize("$ echo output too long → 0", "x"))
    }
}
