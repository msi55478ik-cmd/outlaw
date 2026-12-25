package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AUDIT A P1 #24: « Autoriser » tapped after the hook stopped waiting cleared the card like a success, though nothing was
 * written (no answer = refused). Red on beta 3: the broker kept no trace of the late allow.
 */
class F5LateApprovalTest {
    private val tmp: File = Files.createTempDirectory("f5-late").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }

    private fun request(id: String) = File(dir, "requests/$id.json").apply {
        writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"npm publish"}}}""")
    }

    @Test fun aLateAllowIsKeptAsTooLateNotAsDone() {
        val f = request("p__1")
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        assertEquals(listOf("p__1"), broker.pending.value.map { it.request.id })
        f.delete() // the hook's wait ran out (its trap removed the request): that is a refusal
        assertFalse(broker.answer("p__1", allow = true))
        assertTrue(broker.pending.value.isEmpty())
        assertEquals(listOf("p__1"), broker.late.value.map { it.id })
        assertFalse(File(dir, "replies/p__1.json").exists())
        broker.dismissLate("p__1")
        assertTrue(broker.late.value.isEmpty())
    }

    @Test fun anAllowInTimeOrALateRefusalLeavesNoLine() {
        request("p__2")
        val f3 = request("p__3")
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        assertTrue(broker.answer("p__2", allow = true))
        f3.delete()
        broker.answer("p__3", allow = false)
        assertTrue(broker.late.value.isEmpty())
    }

    @Test fun theRepositoryShowsOnlyItsProjectsLateLines() {
        val f = request("p__4")
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        f.delete()
        broker.answer("p__4", allow = true)
        assertEquals("p", broker.late.value.single().slug)
    }
}
