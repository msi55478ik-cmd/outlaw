package com.jarves.mh.hooks

import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.4 L8: background approval notifications — the planner's mapping and the notification's answer path. */
class ApprovalNoticesTest {
    private val tmp: File = Files.createTempDirectory("l8notice").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private fun pending(id: String, slug: String = "demo", cmd: String = "npm install") = ApprovalProtocol.Pending(
        ApprovalRequest(id = id, tool = "run_command", kind = ApprovalKind.COMMAND, summary = "", commandOrPath = cmd, createdAt = 1L),
        slug, null,
    )

    private val target: (String) -> ApprovalTarget? = { slug -> if (slug == "demo") ApprovalTarget("p1", "c7") else null }

    @Test fun visibleAppPostsNothing() {
        val planner = ApprovalNoticePlanner()
        assertEquals(emptyList<ApprovalNoticeCommand>(), planner.update(listOf(pending("demo__a")), appVisible = true, target))
    }

    @Test fun backgroundPostsOncePerRequestWithChatTarget() {
        val planner = ApprovalNoticePlanner()
        val first = planner.update(listOf(pending("demo__a")), appVisible = false, target)
        assertEquals(1, first.size)
        val post = first.single() as ApprovalNoticeCommand.Post
        assertEquals("demo__a", post.notice.requestId)
        assertEquals("npm install", post.notice.shortCommand)
        assertEquals("p1", post.notice.projectId)
        assertEquals("c7", post.notice.chatId)
        assertEquals(ApprovalNoticePlanner.notificationId("demo__a"), post.notice.notificationId)
        // Same list again: nothing new (no re-alert).
        assertEquals(emptyList<ApprovalNoticeCommand>(), planner.update(listOf(pending("demo__a")), appVisible = false, target))
        // A second request: only it is posted.
        val second = planner.update(listOf(pending("demo__a"), pending("demo__b")), appVisible = false, target)
        assertEquals(listOf("demo__b"), second.map { (it as ApprovalNoticeCommand.Post).notice.requestId })
    }

    @Test fun answeredOrRunEndedCancels() {
        val planner = ApprovalNoticePlanner()
        planner.update(listOf(pending("demo__a"), pending("demo__b")), appVisible = false, target)
        // demo__a answered in the app (or the run ended: denyAll empties the list).
        val cmds = planner.update(listOf(pending("demo__b")), appVisible = false, target)
        assertEquals(listOf(ApprovalNoticeCommand.Cancel("demo__a", ApprovalNoticePlanner.notificationId("demo__a"))), cmds)
        val end = planner.update(emptyList(), appVisible = false, target)
        assertEquals(listOf("demo__b"), end.map { (it as ApprovalNoticeCommand.Cancel).requestId })
        assertTrue(planner.postedIds.isEmpty())
    }

    @Test fun comingBackToTheAppCancelsAll() {
        val planner = ApprovalNoticePlanner()
        planner.update(listOf(pending("demo__a")), appVisible = false, target)
        val cmds = planner.update(listOf(pending("demo__a")), appVisible = true, target)
        assertEquals(1, cmds.size)
        assertTrue(cmds.single() is ApprovalNoticeCommand.Cancel)
    }

    @Test fun answeredFromNotificationIsForgotten() {
        val planner = ApprovalNoticePlanner()
        planner.update(listOf(pending("demo__a")), appVisible = false, target)
        assertEquals("demo__a", planner.answered("demo__a")?.requestId)
        assertEquals(null, planner.answered("demo__a"))
        // The broker's list catches up: nothing more to cancel.
        assertEquals(emptyList<ApprovalNoticeCommand>(), planner.update(emptyList(), appVisible = false, target))
    }

    @Test fun unknownProjectFallsBackToRequestProject() {
        val planner = ApprovalNoticePlanner()
        val post = planner.update(listOf(pending("x__a", slug = "other")), appVisible = false, target).single() as ApprovalNoticeCommand.Post
        assertEquals(null, post.notice.chatId)
    }

    @Test fun shortCommandIsOneShortLine() {
        assertEquals("npm run build", ApprovalNoticePlanner.shortCommand("  npm   run\tbuild \n&& echo done"))
        assertEquals("Main.kt", ApprovalNoticePlanner.shortCommand("/workspace/demo/src/Main.kt"))
        val long = ApprovalNoticePlanner.shortCommand("x".repeat(200))
        assertEquals(ApprovalNoticePlanner.SHORT_CHARS, long.length)
        assertTrue(long.endsWith("\u2026"))
    }

    @Test fun notificationIdsStayApartFromRunAndResultIds() {
        listOf("a", "demo__1", "zzz".repeat(30)).forEach {
            val id = ApprovalNoticePlanner.notificationId(it)
            assertTrue(id in 2_000_000 until 3_000_000)
        }
    }

    @Test fun answerWithoutBrokerWritesTheReplyFile() {
        val dir = File(tmp, "approvals")
        File(dir, "requests").mkdirs()
        File(dir, "requests/demo__a.json").writeText("{}")
        assertTrue(ApprovalAnswers.allowAfterUnlock(dir, "demo__a", System.currentTimeMillis(), broker = null))
        val reply = JSONObject(File(dir, "replies/demo__a.json").readText())
        assertEquals("allow", reply.getString("decision"))
        assertEquals(AllowSource.UNLOCKED_NOTIFICATION.reason, reply.getString("reason"))
        // Gone (agy stopped): nothing written, false.
        assertFalse(ApprovalAnswers.deny(dir, "demo__zz", broker = null))
        assertFalse(File(dir, "replies/demo__zz.json").exists())
    }

    @Test fun answerGoesThroughTheLiveBroker() {
        val dir = File(tmp, "approvals")
        File(dir, "requests").mkdirs()
        val body = """{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf build"}}}"""
        File(dir, "requests/demo__b.json").writeText(body)
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        assertTrue(broker.isPending("demo__b"))
        assertTrue(ApprovalAnswers.deny(dir, "demo__b", broker = broker))
        assertFalse(broker.isPending("demo__b"))
        val reply = JSONObject(File(dir, "replies/demo__b.json").readText())
        assertEquals(JSONObject(ApprovalProtocol.denyJson(ApprovalAnswers.REASON_DENY)).toString(), reply.toString())
    }
}
