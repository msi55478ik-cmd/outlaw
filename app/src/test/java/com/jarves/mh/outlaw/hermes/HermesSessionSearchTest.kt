package com.jarves.mh.outlaw.hermes

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class HermesSessionSearchTest {
    private val tmp: File = Files.createTempDirectory("hm1-ss").toFile()
    private val docs = mutableListOf(
        SessionDoc("run-a", "p1", "Fix the login crash", 1_000L) { listOf(ModelMessage.User("the login screen crashes on rotation"), ModelMessage.Assistant("Fixed: saved state in LoginViewModel")) },
        SessionDoc("run-b", "p1", "Add dark theme", 2_000L) { listOf(ModelMessage.User("add a dark theme toggle"), ModelMessage.ToolReply("t1", "write_file", "wrote Theme.kt", isError = false)) },
        SessionDoc("run-c", "p2", "Other project", 3_000L) { listOf(ModelMessage.User("login crash in another app")) },
    )
    private val source = SessionSource { docs.toList() }

    @Test fun indexesIncrementallySearchesAndForgetsDeletedSessions() {
        val idx = SessionIndex(File(tmp, "s.db"))
        assertEquals(3, idx.sync(source))
        assertEquals(0, idx.sync(source)) // unchanged → nothing re-indexed
        val hits = idx.search("login crash", "p1")
        assertEquals(listOf("run-a"), hits.map { it.sessionId })
        assertTrue(hits.single().snippet.lowercase().contains("login"))
        assertEquals(2, idx.search("login crash", null).size)
        docs[1] = docs[1].copy(mtime = 2_500L)
        assertEquals(1, idx.sync(source))
        docs.removeAt(0)
        idx.sync(source)
        assertEquals(2, idx.sessionCount())
        assertTrue(idx.search("login crash", "p1").isEmpty())
        idx.close()
    }

    @Test fun boundedNumberOfSessions() {
        val idx = SessionIndex(File(tmp, "b.db"), maxSessions = 2)
        idx.sync(source)
        assertEquals(2, idx.sessionCount())
        idx.close()
    }

    @Test fun toolReturnsSnippetsForTheProject() = runBlocking {
        val idx = SessionIndex(File(tmp, "t.db"))
        val tool = SessionSearchTool(idx, source)
        val ctx = ToolContext("live", "p1", "proj", tmp, "/root/proj")
        val out = tool.run(ToolCall("c1", "session_search", """{"query":"dark theme"}"""), ctx)
        assertFalse(out.content, out.isError)
        assertTrue(out.content, out.content.contains("Add dark theme"))
        assertFalse(out.content.contains("Other project"))
        idx.close()
    }
}
