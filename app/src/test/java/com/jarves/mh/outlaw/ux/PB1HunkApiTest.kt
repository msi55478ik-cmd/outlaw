package com.jarves.mh.outlaw.ux

import com.jarves.mh.hooks.AllowReplyWriter
import com.jarves.mh.hooks.AllowSource
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.ApprovalVerdict
import com.jarves.mh.outlaw.tool.BrokerApprovalPort
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.DiffEngine
import com.jarves.mh.tools.ApprovalKind
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Lane PB1-1: the new API (the reviewed diff travels with the selection). */
class PB1HunkApiTest {
    private val root: File = Files.createTempDirectory("pb1api").toFile()
    private val old = (1..30).joinToString("\n") { "line $it" } + "\n"
    private val new = old.replace("line 3\n", "LINE THREE\n").replace("line 25\n", "LINE 25\nadded\n")

    private inner class FakeWrite(private val newText: String) : Tool {
        override val spec = ToolSpec("write_file", "w", "{}", ToolAccess.WRITE)
        override suspend fun preview(call: ToolCall, context: ToolContext) =
            ApprovalPreview(ApprovalKind.FILE_EDIT, "w", "a.txt", DiffEngine.unified(File(root, "a.txt").readText(), newText, "a.txt"))
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            File(root, "a.txt").writeText(newText)
            return ToolOutcome("wrote a.txt", "a.txt", changedPaths = listOf("a.txt"))
        }
    }

    @Test fun anUnchangedFileStillGetsExactlyTheKeptHunk() = runBlocking {
        File(root, "a.txt").writeText(old)
        val tool = HunkReviewTool(FakeWrite(new))
        val call = ToolCall("pb1c2", "write_file", "{}")
        val ctx = ToolContext("pb1run2", "p1", "proj", root, "/workspace/proj")
        HunkSelections.put("pb1run2", "pb1c2", listOf("h2"), tool.preview(call, ctx).diffPreview)
        tool.run(call, ctx)
        val now = File(root, "a.txt").readText()
        assertTrue("added" in now && "LINE 25" in now)
        assertFalse("LINE THREE" in now)
    }

    @Test fun aSubsetWithoutTheReviewedDiffWritesNothing() = runBlocking {
        File(root, "a.txt").writeText(old)
        val out = HunkReviewTool(FakeWrite(new), reviewed = { _, _ -> null }) { _, _ -> listOf("h1") }
            .run(ToolCall("pb1c3", "write_file", "{}"), ToolContext("r3", "p1", "proj", root, "/workspace/proj"))
        assertEquals(old, File(root, "a.txt").readText())
        assertTrue(out.isError)
    }

}
