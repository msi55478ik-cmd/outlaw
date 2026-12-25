package com.jarves.mh.runtime.mausbot

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 3: answering MausBot from Outlaw. Rows as OpenMausBot (Apache-2.0) lists them at GET /api/inbox, and the
 * answer each one takes, as its own web client sends it (src/lib/card-answer.ts, src/state/store.tsx): an approval
 * is allow/deny at /api/threads/<thread>/respond, a question is « answer » with the words, a teammate's message is a
 * reply in the inbox's conversation, news is marked done.
 */
class V026MausBotAnswerTest {
    private val body = """{"botId":"chief","threadId":"inbox1","rows":[
        {"id":"a1","kind":"ask","tab":"needs-you","from":{"name":"Chief"},"origin":{"botId":"chief","threadId":"t9","title":"Projet"},"text":"Lancer rm -rf ./tmp ?","at":3,"unread":true,
         "card":{"requestId":"req-1","requestType":"permission","tool":"Bash","options":["Allow","Deny"]}},
        {"id":"q1","kind":"ask","tab":"needs-you","from":{"name":"Scout"},"origin":{"botId":"scout","threadId":"t7","title":"Site"},"text":"Quelle page ?","at":2,"unread":true,
         "card":{"requestId":"req-2","requestType":"question","options":["Home","Pricing"]}},
        {"id":"m1","kind":"message","tab":"info","from":{"name":"Cleo"},"text":"Tu m’envoies les slides ?","at":1,"unread":true,"replies":true},
        {"id":"n1","kind":"result","tab":"info","from":{"name":"MausBot"},"text":"Rapport prêt","at":0,"unread":true}
    ]}"""

    @Test fun rowsCarryWhatTheyWaitFor() {
        val view = MausBotInbox.parseView(body)
        assertEquals("chief", view.botId); assertEquals("inbox1", view.threadId)
        val (a, q, m, n) = view.rows
        assertEquals(MausBotInbox.Answer.APPROVE, a.answer); assertEquals("req-1", a.requestId); assertEquals("t9", a.threadId)
        assertEquals(MausBotInbox.Answer.QUESTION, q.answer); assertEquals(listOf("Home", "Pricing"), q.options)
        assertEquals(MausBotInbox.Answer.REPLY, m.answer)
        assertEquals(MausBotInbox.Answer.DONE, n.answer)
        assertEquals("the old reader still works", listOf("a1", "q1", "m1", "n1"), MausBotInbox.parse(body).map { it.id })
    }

    @Test fun eachAnswerGoesWhereMausBotTakesIt() {
        val view = MausBotInbox.parseView(body)
        val (a, q, m, n) = view.rows
        val allow = MausBotInbox.answerCall(view, a, "Allow")!!
        assertEquals("/api/threads/t9/respond", allow.path)
        assertEquals("allow", JSONObject(allow.json).getString("behavior")); assertEquals("req-1", JSONObject(allow.json).getString("requestId"))
        assertEquals("deny", JSONObject(MausBotInbox.answerCall(view, a, "Deny")!!.json).getString("behavior"))
        val pick = JSONObject(MausBotInbox.answerCall(view, q, "Pricing")!!.json)
        assertEquals("answer", pick.getString("behavior")); assertEquals("Pricing", pick.getString("message"))
        assertEquals("/api/threads/t7/respond", MausBotInbox.answerCall(view, q, "Pricing")!!.path)
        val reply = MausBotInbox.answerCall(view, m, "Oui, ce soir")!!
        assertEquals("/api/bots/chief/messages", reply.path)
        assertEquals("inbox1", JSONObject(reply.json).getString("threadId")); assertEquals("Oui, ce soir", JSONObject(reply.json).getString("text"))
        assertEquals("/api/inbox/n1/done", MausBotInbox.answerCall(view, n, "")!!.path)
    }

    @Test fun nothingEmptyOrOddIsSent() {
        val view = MausBotInbox.parseView(body)
        val (a, q, m) = view.rows
        assertNull("an approval only takes Allow or Deny", MausBotInbox.answerCall(view, a, "peut-être"))
        assertNull(MausBotInbox.answerCall(view, q, "   "))
        assertNull(MausBotInbox.answerCall(view, m, ""))
        assertEquals("long words are cut", 2000, JSONObject(MausBotInbox.answerCall(view, q, "x".repeat(5000))!!.json).getString("message").length)
        assertTrue("a broken answer is an empty view", MausBotInbox.parseView("{oops").rows.isEmpty())
    }

    @Test fun anAnswerIsSentOnceAndTheRowLeaves() {
        val view = MausBotInbox.parseView(body)
        val sent = mutableListOf<String>()
        val outbox = MausBotAnswers { call -> sent += call.path; 200 }
        assertEquals(MausBotAnswers.Outcome.SENT, outbox.answer(view, view.rows[1], "Home"))
        assertEquals(MausBotAnswers.Outcome.ALREADY, outbox.answer(view, view.rows[1], "Pricing"))
        assertEquals(listOf("/api/threads/t7/respond"), sent)
        assertTrue(outbox.pending(view.rows).none { it.id == "q1" })
        val refused = MausBotAnswers { 409 }
        assertEquals(MausBotAnswers.Outcome.REFUSED, refused.answer(view, view.rows[0], "Allow"))
        assertTrue("a refused answer can be tried again", refused.pending(view.rows).any { it.id == "a1" })
    }
}
