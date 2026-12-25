package com.jarves.mh.runtime.mausbot

import android.app.Notification
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.2.6 item 3: a MausBot notification answers from where it is (actions, a typed reply), through Outlaw's receiver. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class V026MausBotNotifyTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val view = MausBotInbox.parseView("""{"botId":"chief","threadId":"inbox1","rows":[
        {"id":"a1","kind":"ask","tab":"needs-you","from":{"name":"Chief"},"origin":{"botId":"chief","threadId":"t9"},"text":"Lancer le script ?","at":3,"unread":true,"card":{"requestId":"req-1","requestType":"permission","tool":"Bash","options":["Allow","Deny"]}},
        {"id":"q1","kind":"ask","tab":"needs-you","from":{"name":"Scout"},"origin":{"botId":"scout","threadId":"t7"},"text":"Quelle page ?","at":2,"unread":true,"card":{"requestId":"req-2","options":["Home","Pricing"]}},
        {"id":"q2","kind":"ask","tab":"needs-you","from":{"name":"Scout"},"text":"Quelle couleur ?","at":2,"unread":true,"card":{"requestId":"req-3","options":["Rouge","Vert","Bleu","Noir"]}},
        {"id":"m1","kind":"message","tab":"info","from":{"name":"Cleo"},"text":"Les slides ?","at":1,"unread":true,"replies":true},
        {"id":"n1","kind":"result","tab":"info","from":{"name":"MausBot"},"text":"Rapport prêt","at":0,"unread":true}
    ]}""")
    private fun row(id: String) = view.rows.first { it.id == id }
    private fun titles(n: Notification) = (0 until NotificationCompat.getActionCount(n)).map { NotificationCompat.getAction(n, it)!!.title.toString() }
    private fun typed(n: Notification) = (0 until NotificationCompat.getActionCount(n)).mapNotNull { NotificationCompat.getAction(n, it)!!.remoteInputs?.firstOrNull() }

    @After fun reset() { MausBotInboxPoller.resetForTest() }

    @Test fun anApprovalAllowsOrDeniesFromTheNotification() {
        val n = MausBotInboxPoller.buildNotification(ctx, row("a1"))
        assertEquals(listOf(ctx.getString(R.string.v026_mausbot_allow), ctx.getString(R.string.v026_mausbot_deny)), titles(n))
        assertTrue(typed(n).isEmpty())
    }

    @Test fun aQuestionOffersItsChoicesAndAReply() {
        val n = MausBotInboxPoller.buildNotification(ctx, row("q1"))
        assertEquals(listOf("Home", "Pricing", ctx.getString(R.string.v026_mausbot_reply)), titles(n))
        assertEquals(MausBotAnswerReceiver.KEY_TEXT, typed(n).single().resultKey)
        val many = MausBotInboxPoller.buildNotification(ctx, row("q2"))
        assertEquals("more than two choices: the reply carries them", listOf(ctx.getString(R.string.v026_mausbot_reply)), titles(many))
        assertEquals(listOf("Rouge", "Vert", "Bleu", "Noir"), typed(many).single().choices!!.map { it.toString() })
    }

    @Test fun aMessageTakesAReplyAndNewsIsDone() {
        assertEquals(listOf(ctx.getString(R.string.v026_mausbot_reply)), titles(MausBotInboxPoller.buildNotification(ctx, row("m1"))))
        assertEquals(listOf(ctx.getString(R.string.v026_mausbot_done)), titles(MausBotInboxPoller.buildNotification(ctx, row("n1"))))
    }

    @Test fun theReceiverReadsATapOrTypedWords() {
        val tap = Intent().putExtra(MausBotAnswerReceiver.EXTRA_ROW, "a1").putExtra(MausBotAnswerReceiver.EXTRA_WORDS, "Allow")
        assertEquals("a1" to "Allow", MausBotAnswerReceiver.answerOf(tap))
        val reply = Intent().putExtra(MausBotAnswerReceiver.EXTRA_ROW, "m1")
        RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder(MausBotAnswerReceiver.KEY_TEXT).build()), reply, android.os.Bundle().apply { putCharSequence(MausBotAnswerReceiver.KEY_TEXT, "Ce soir") })
        assertEquals("m1" to "Ce soir", MausBotAnswerReceiver.answerOf(reply))
        assertNull(MausBotAnswerReceiver.answerOf(Intent()))
    }

    @Test fun anAnswerFromOutlawReachesMausBotOnceAndClearsItsRow() {
        val sent = mutableListOf<String>()
        MausBotInboxPoller.seedForTest(view) { call -> sent += call.path + " " + call.json; 200 }
        assertEquals(MausBotAnswers.Outcome.SENT, MausBotInboxPoller.answer(ctx, "q1", "Pricing"))
        assertEquals(MausBotAnswers.Outcome.ALREADY, MausBotInboxPoller.answer(ctx, "q1", "Home"))
        assertEquals(1, sent.size)
        assertTrue(sent.single(), sent.single().startsWith("/api/threads/t7/respond") && "Pricing" in sent.single())
        assertTrue(MausBotInboxPoller.rows.value.none { it.id == "q1" })
        assertEquals(MausBotAnswers.Outcome.SENT, MausBotInboxPoller.outcomes.value["q1"])
    }

    @Test fun aRefusedAnswerSaysSoAndStays() {
        MausBotInboxPoller.seedForTest(view) { 409 }
        assertEquals(MausBotAnswers.Outcome.REFUSED, MausBotInboxPoller.answer(ctx, "a1", "Allow"))
        assertTrue(MausBotInboxPoller.rows.value.any { it.id == "a1" })
        assertEquals(MausBotAnswers.Outcome.REFUSED, MausBotInboxPoller.outcomes.value["a1"])
        assertNotNull(MausBotInboxPoller.buildNotification(ctx, row("a1"), refused = true).extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test fun theReceiverIsPrivate() {
        val info = ctx.packageManager.getReceiverInfo(android.content.ComponentName(ctx, MausBotAnswerReceiver::class.java), 0)
        assertEquals(false, info.exported)
    }
}
