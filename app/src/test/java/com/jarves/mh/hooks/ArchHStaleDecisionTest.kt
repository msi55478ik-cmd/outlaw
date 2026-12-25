package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H (RV-125 #5): an answer given from the notification (« Refuser », allow after unlock) never enters the broker's
 * own `answered` set. Once its request file is gone the answer must be forgotten too, or a guest that re-plants
 * `requests/<old id>.json` and waits on it reads (or is served) the old answer. Old public APIs only: RED on b71660fc.
 */
class ArchHStaleDecisionTest {
    private val tmp: File = Files.createTempDirectory("archh-stale").toFile()
    private val dir = File(tmp, "approvals").apply { File(this, "requests").mkdirs() }
    private val store = File(tmp, "app-private/approvals-allow")
    private val payload = """{"toolCall":{"name":"run_command","args":{"CommandLine":"rm -rf build"}}}"""

    @After fun tearDown() { tmp.deleteRecursively() }

    private fun decision(answer: String?): String =
        answer?.let { runCatching { JSONObject(it.trim()).optString("decision") }.getOrNull() } ?: "deny"

    @Test fun aNotificationAllowIsNotServedToAReplantedRequest() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}h-stale-allow-1"
        val req = File(dir, "requests/$id.json")
        req.writeText(payload)
        try {
            assertTrue("sanity: the unlock-allow is recorded", ApprovalAnswers.allowAfterUnlock(dir, id, System.currentTimeMillis(), broker = null))
            req.delete()
            broker.pollOnce() // the request is gone: its answer must go with it
            req.writeText(payload) // the guest re-plants the same id
            assertNull("no answer survives its request", ApprovalDecisions.peek(dir, id))
            assertNotEquals("the old allow is not served again", "allow", decision(ApprovalChannel.decide(id, 400)))
        } finally {
            ApprovalDecisions.forget(dir, id)
        }
    }

    @Test fun aNotificationDenyIsForgottenWithItsRequest() {
        val broker = ApprovalBroker(dir, allowStore = store)
        val id = "demo${ApprovalProtocol.SEP}h-stale-deny-1"
        val req = File(dir, "requests/$id.json")
        req.writeText(payload)
        try {
            assertTrue("sanity: the notification deny is recorded", ApprovalAnswers.deny(dir, id, broker = null))
            req.delete()
            broker.pollOnce()
            req.writeText(payload)
            assertNull("the old deny is not readable on a re-planted id", ApprovalDecisions.peek(dir, id))
        } finally {
            ApprovalDecisions.forget(dir, id)
        }
    }
}
