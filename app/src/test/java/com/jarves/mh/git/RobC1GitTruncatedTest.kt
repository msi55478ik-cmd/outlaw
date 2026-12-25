package com.jarves.mh.git

import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import com.jarves.mh.tools.impl.ExecOutput
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * C1 (code critic r2 N-S3): git output that was read head+tail (over the memory cap) is never parsed spliced: status,
 * log and branches say « output too long » instead of showing a list with a fake entry in the middle.
 */
class RobC1GitTruncatedTest {
    private val dir = ExecDir(File("."), "/workspace/p")

    /** Answers every command with exit 0 and a long, clipped output (as ExecOutput.read leaves it). */
    private val exec = object : LinuxExec {
        override fun available() = true
        override fun guestHome(): File? = null
        override fun toolsDir() = dir
        override suspend fun run(
            argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?,
        ) = ExecResult(0, LinuxExec.ERR_MARK + "1 .M N... 100644 100644 100644 a b src/a.kt\u0000[… 3 MB omitted …]", truncated = true)
    }

    private fun <T> assertTooLong(r: ToolResult<T>) {
        assertTrue("$r", r is ToolResult.Err)
        assertEquals("output too long", (r as ToolResult.Err).error.message)
    }

    @Test fun statusLogAndBranchesRefuseAClippedOutput() = runBlocking {
        val repo = LinuxGitRepository(exec, dir)
        assertTooLong(repo.status())
        assertTooLong(repo.log(50))
        assertTooLong(repo.branches())
    }

    /** Answers every command with [result], as runSplit's wrapper prints it (stderr, the marker, stdout). */
    private fun execAnswering(result: ExecResult) = object : LinuxExec {
        override fun available() = true
        override fun guestHome(): File? = null
        override fun toolsDir() = dir
        override suspend fun run(
            argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?,
        ) = result
    }

    /** Code critic r3 S3: a command that FAILED and whose stdout was cut keeps its real reason (stderr comes first, whole). */
    @Test fun aFailingCommandWhoseOutputWasCutKeepsItsReason() = runBlocking {
        val repo = LinuxGitRepository(
            execAnswering(ExecResult(128, "fatal: not a git repository (or any of the parent directories): .git\n" +
                LinuxExec.ERR_MARK + "1 .M N... a b src/a.kt\u0000[… 3 MB omitted …]", truncated = true)),
            dir,
        )
        val r = repo.status()
        assertTrue("$r", r is ToolResult.Err)
        assertEquals(ToolErrorKind.GIT_NOT_A_REPO, (r as ToolResult.Err).error.kind)
    }

    /** Code critic r3 S3: « output too long » carries a detail the screen shows in the person's language. */
    @Test fun aClippedOutputCarriesTheTooLongDetail() = runBlocking {
        val r = LinuxGitRepository(exec, dir).log(50)
        assertTrue("$r", r is ToolResult.Err)
        val detail = (r as ToolResult.Err).error.detail
        assertNotNull(detail)
        assertEquals(ExecOutput.TOO_LONG_SUMMARY, detail)
    }
}
