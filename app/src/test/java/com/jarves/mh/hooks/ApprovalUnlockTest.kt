package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ADR 0007 §2/§3/§7 + WORK_BREAKDOWN §3 A: swipe-lock → no allow without a dismiss; secure lock + dismiss cancelled
 * → no allow; request expired during unlock → no allow; card/notification double tap → one reply.
 */
class ApprovalUnlockTest {
    private val tmp: File = Files.createTempDirectory("a-unlock").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val data = File(tmp, "data").apply { mkdirs() }
    private val dir = File(data, "files/rootfs/root/.outlaw/approvals").apply { File(this, "requests").mkdirs() }

    private fun request(id: String, ageMs: Long = 0) = File(dir, "requests/$id.json").apply {
        writeText("""{"toolCall":{"name":"run_command","args":{"CommandLine":"npm test"}}}""")
        setLastModified(System.currentTimeMillis() - ageMs)
    }

    private fun reply(id: String): JSONObject? = File(dir, "replies/$id.json").takeIf { it.exists() }?.let { JSONObject(it.readText()) }

    private fun req(id: String) = UnlockApproval.Request.from(id, dir.path, 7, data.path)!!

    @Test fun swipeOnlyLockCountsAsLocked() {
        assertTrue(UnlockApproval.isLocked(keyguardLocked = true, deviceLocked = false))
        assertTrue(UnlockApproval.isLocked(keyguardLocked = false, deviceLocked = true))
        assertFalse(UnlockApproval.isLocked(keyguardLocked = false, deviceLocked = false))
    }

    @Test fun dismissCancelledOrErrorWritesNothing() {
        request("p__1")
        assertFalse(UnlockApproval.apply(req("p__1"), UnlockApproval.Result.Cancelled, System.currentTimeMillis(), broker = null))
        assertFalse(UnlockApproval.apply(req("p__1"), UnlockApproval.Result.Error, System.currentTimeMillis(), broker = null))
        assertNull(reply("p__1"))
    }

    @Test fun dismissSucceededOnALiveRequestAllowsOnce() {
        request("p__2")
        assertTrue(UnlockApproval.apply(req("p__2"), UnlockApproval.Result.Succeeded, System.currentTimeMillis(), broker = null))
        assertEquals("allow", reply("p__2")?.getString("decision"))
        assertEquals(AllowSource.UNLOCKED_NOTIFICATION.reason, reply("p__2")?.getString("reason"))
    }

    @Test fun requestExpiredDuringUnlockWritesNothing() {
        request("p__3", ageMs = 30_000)
        val unlockEndsAt = System.currentTimeMillis() + ApprovalProtocol.WAIT_SECONDS * 1000L
        assertFalse(UnlockApproval.apply(req("p__3"), UnlockApproval.Result.Succeeded, unlockEndsAt, broker = null))
        assertNull(reply("p__3"))
    }

    @Test fun hookExitedDuringUnlockWritesNothing() {
        val f = request("p__4")
        f.delete() // the hook's trap removed it (agy stopped)
        assertFalse(UnlockApproval.apply(req("p__4"), UnlockApproval.Result.NotLocked, System.currentTimeMillis(), broker = null))
        assertNull(reply("p__4"))
    }

    @Test fun cardThenNotificationDoubleTapGivesOneReply() {
        request("p__5")
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        assertTrue(broker.answer("p__5", allow = false, reason = "card refuse"))
        assertFalse(UnlockApproval.apply(req("p__5"), UnlockApproval.Result.Succeeded, System.currentTimeMillis(), broker))
        assertFalse(ApprovalAnswers.deny(dir, "p__5", broker))
        assertEquals("deny", reply("p__5")?.getString("decision"))
        assertEquals("card refuse", reply("p__5")?.getString("reason"))
    }

    @Test fun notificationThenCardDoubleTapGivesOneReply() {
        request("p__6")
        val broker = ApprovalBroker(dir)
        broker.pollOnce()
        assertTrue(UnlockApproval.apply(req("p__6"), UnlockApproval.Result.NotLocked, System.currentTimeMillis(), broker))
        assertFalse(broker.answer("p__6", allow = false))
        assertFalse(broker.isPending("p__6"))
        assertEquals("allow", reply("p__6")?.getString("decision"))
    }

    @Test fun unlockRequestRejectsForeignDirsAndUnsafeIds() {
        assertNull(UnlockApproval.Request.from("p__1", "/sdcard/evil", 1, data.path))
        assertNull(UnlockApproval.Request.from("p__1", File(data, "../outside").path, 1, data.path))
        assertNull(UnlockApproval.Request.from("../../x__y", dir.path, 1, data.path))
        assertNull(UnlockApproval.Request.from(null, dir.path, 1, data.path))
        assertNull(UnlockApproval.Request.from("p__1", dir.path, 1, null))
    }
}
