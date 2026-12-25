package com.jarves.mh.ui

import com.jarves.mh.harness.AgyMode
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Lane N acceptance: the 0.4 send-queue file format stays unchanged in 0.5 (ADR 0009 round 2). A file written by
 * 0.4.3 decodes, re-encodes with exactly the same keys and values, and decodes to the same queue.
 */
class SendQueueStoreRoundTripTest {
    /** Verbatim shape of a 0.4.3 `send_queue` value (two items: one with an attachment and a mode, one rc1 item). */
    private val v043 = """
        [{"id":"q1","project":"p1","chat":"c1","prompt":"Corrige le build","mode":"plan","preamble":"",
          "attachments":[{"id":"a1","name":"log.txt","path":"attachments/log.txt","mime":"text/plain","size":120}]},
         {"id":"q2","project":"p1","chat":"","prompt":"Ajoute un test","mode":"","preamble":"Résumé de la discussion…","attachments":[]}]
    """.trimIndent()

    private val itemKeys = setOf("id", "project", "chat", "prompt", "mode", "preamble", "attachments")
    private val attachmentKeys = setOf("id", "name", "path", "mime", "size")

    @Test fun a043FileRoundTripsUnchanged() {
        val decoded = SendQueueStore.decode(v043)
        assertEquals(2, decoded.size)
        assertEquals(AgyMode.PLAN, decoded[0].modeOverride)
        assertEquals("c1", decoded[0].chatId)
        assertEquals(null, decoded[1].chatId)
        assertEquals("Résumé de la discussion…", decoded[1].historyPreamble)

        val encoded = SendQueueStore.encode(decoded)
        val original = JSONArray(v043)
        val again = JSONArray(encoded)
        assertEquals(original.length(), again.length())
        for (i in 0 until original.length()) {
            val a = original.getJSONObject(i)
            val b = again.getJSONObject(i)
            assertEquals(itemKeys, b.keys().asSequence().toSet())
            for (k in itemKeys - "attachments") assertEquals("item $i key $k", a.get(k).toString(), b.get(k).toString())
            val aa = a.getJSONArray("attachments")
            val ba = b.getJSONArray("attachments")
            assertEquals(aa.length(), ba.length())
            for (j in 0 until aa.length()) {
                assertEquals(attachmentKeys, ba.getJSONObject(j).keys().asSequence().toSet())
                for (k in attachmentKeys) assertEquals(aa.getJSONObject(j).get(k).toString(), ba.getJSONObject(j).get(k).toString())
            }
        }
        assertEquals(decoded, SendQueueStore.decode(encoded))
    }

    @Test fun damagedEntriesAreSkippedNotFatal() {
        val raw = """[{"id":"ok","project":"p","prompt":"x"},{"project":"p"},"nope"]"""
        assertEquals(listOf("ok"), SendQueueStore.decode(raw).map { it.id })
        assertEquals(emptyList<QueuedFollowUp>(), SendQueueStore.decode("{oops"))
    }
}
