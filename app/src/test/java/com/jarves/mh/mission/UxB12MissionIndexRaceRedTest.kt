package com.jarves.mh.mission

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * UXB12 (tuxa failure of UxBAttachChatRedTest @37375470): a reconcile pass (start-up load, or every change of the
 * project list) took a snapshot of the rows, read the disk, then replaced every row. A row written in between
 * (a chat parking on a question, an upsert, a removal) was silently lost: the « asking » chat then looked idle and
 * could be moved. A write made while the pass reads the disk is newer than what the pass read: it must win.
 * RED on 37375470 (both cases lose the write).
 */
class UxB12MissionIndexRaceRedTest {
    private lateinit var root: File
    private lateinit var chats: File
    private val now = 1_000_000L
    private val scheduler = FakeScheduler { now }
    private val projects = listOf(TranscriptSource.ProjectRef("p1", "Build"))

    @Before fun setUp() {
        root = Files.createTempDirectory("mission-race").toFile()
        chats = File(root, "chats").apply { mkdirs() }
        val dir = File(chats, "p1").apply { mkdirs() }
        File(dir, "index.json").writeText(JSONArray().put(
            JSONObject().put("id", "c1").put("title", "Question").put("createdAtMillis", 100L).put("updatedAtMillis", 200L),
        ).toString())
        File(dir, "c1.json").writeText(JSONArray().put(
            JSONObject().put("id", "m1").put("fromUser", true).put("text", "Question").put("createdAt", "2026-10-15T10:00:00Z"),
        ).toString())
    }

    @After fun tearDown() { root.deleteRecursively() }

    /** A source whose chat list read waits, once armed, until the test has written its row. */
    private inner class SlowSource : TranscriptSource {
        private val real = FileTranscriptSource(chats, { projects })
        @Volatile var armed = false
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        override fun projects() = real.projects()
        override fun chats(projectId: String) = real.chats(projectId).also {
            if (armed) { armed = false; reading.countDown(); release.await(5, TimeUnit.SECONDS) }
        }
        override fun tail(projectId: String, chatId: String) = real.tail(projectId, chatId)
    }

    private fun raceReconcile(write: (MissionIndex) -> Unit): MissionIndex {
        val src = SlowSource()
        val idx = MissionIndex(File(root, "missions.json"), src, { now }, scheduler)
        idx.load()
        src.armed = true
        val pass = Thread { idx.reconcile() }.apply { start() }
        assertTrue("the pass is reading the disk", src.reading.await(5, TimeUnit.SECONDS))
        write(idx)
        src.release.countDown()
        pass.join(5_000)
        assertTrue("the pass ended", !pass.isAlive)
        return idx
    }

    @Test fun aQuestionParkedWhileThePassReadsTheDiskIsKept() {
        val idx = raceReconcile { it.setState("c1", MissionState.Parked("ask-1"), now) }
        assertEquals("ask-1", idx.get("c1")?.pendingAskId)
        assertEquals(MissionState.Parked("ask-1"), idx.get("c1")?.state)
    }

    @Test fun anUpsertWhileThePassReadsTheDiskIsKept() {
        val idx = raceReconcile { it.upsert(MissionSummary(id = "c1", projectId = "p1", title = "Question", pendingAskId = "ask-2")) }
        assertEquals("ask-2", idx.get("c1")?.pendingAskId)
    }

    @Test fun aRowRemovedWhileThePassReadsTheDiskIsNotBroughtBack() {
        val idx = raceReconcile { it.remove("c1") }
        assertNull("removed while moving: not resurrected from the stale read", idx.get("c1"))
    }
}
