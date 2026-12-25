package com.jarves.mh.ui.engines

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.jarves.mh.runtime.mausbot.MausBotAnswers
import com.jarves.mh.runtime.mausbot.MausBotInbox
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.2.6 item 3: answering MausBot from Outlaw's « À traiter » (Allow / Deny, a choice or words, a reply, Done). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "fr")
class V026MausBotInAppTest {
    @get:Rule val compose = createComposeRule()

    private val view = MausBotInbox.parseView(V026MausBotRows.BODY)
    private val answered = mutableListOf<Pair<String, String>>()

    private fun show(outcomes: Map<String, MausBotAnswers.Outcome> = emptyMap()) = compose.setContent {
        PocketTheme { Column(Modifier.fillMaxSize().background(com.jarves.mh.ui.theme.OutlawTheme.colors.background).padding(16.dp)) {
            MausBotInboxList(MausBotInbox.needsYou(view.rows), onAnswer = { r, w -> answered += r.id to w }, outcomes = outcomes)
        } }
    }

    @Test fun anApprovalIsAllowedHere() {
        show()
        compose.onNodeWithTag(MAUSBOT_ANSWER_TAG + "a1_allow", useUnmergedTree = true).performClick()
        assertEquals(listOf("a1" to MausBotInbox.APPROVE_ALLOW), answered)
    }

    @Test fun aQuestionTakesAChoiceOrWords() {
        show()
        compose.onNodeWithTag(MAUSBOT_ANSWER_TAG + "q1_Pricing", useUnmergedTree = true).performClick()
        compose.onNodeWithTag(MAUSBOT_ANSWER_FIELD_TAG + "q1", useUnmergedTree = true).performTextInput("La page tarifs, en bleu")
        compose.onNodeWithTag(MAUSBOT_ANSWER_SEND_TAG + "q1", useUnmergedTree = true).performClick()
        assertEquals(listOf("q1" to "Pricing", "q1" to "La page tarifs, en bleu"), answered)
    }

    @Test fun aSentAnswerSaysSoAndARefusedOneCanBeTriedAgain() {
        show(mapOf("a1" to MausBotAnswers.Outcome.SENT, "q1" to MausBotAnswers.Outcome.REFUSED))
        compose.onNodeWithText("Envoyé à", substring = true, useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(MAUSBOT_ANSWER_TAG + "a1_allow"), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Pas envoyé", substring = true, useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(MAUSBOT_ANSWER_TAG + "q1_Pricing"), useUnmergedTree = true).assertExists()
    }

    @Test fun theMausBotSheetAnswersThroughTheServer() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui/engines/MausBotEngine.kt").readText()
        assertTrue("the sheet sends answers to MausBot", "MausBotInboxPoller.answerInBackground" in src && "MausBotInboxPoller.outcomes" in src)
    }
}

/** Rows as OpenMausBot lists them (see V026MausBotAnswerTest), shared with the item-3 shots. */
object V026MausBotRows {
    const val BODY = """{"botId":"chief","threadId":"inbox1","rows":[
        {"id":"a1","kind":"ask","tab":"needs-you","from":{"name":"Chief"},"origin":{"botId":"chief","threadId":"t9"},"text":"Lancer « npm run deploy » sur le site ?","at":3,"unread":true,"card":{"requestId":"req-1","requestType":"permission","tool":"Bash","options":["Allow","Deny"]}},
        {"id":"q1","kind":"ask","tab":"needs-you","from":{"name":"Scout"},"origin":{"botId":"scout","threadId":"t7"},"text":"Quelle page refaire d’abord ?","at":2,"unread":true,"card":{"requestId":"req-2","options":["Home","Pricing"]}},
        {"id":"m1","kind":"message","tab":"info","from":{"name":"Cléo"},"text":"Tu m’envoies les slides avant vendredi ?","at":1,"unread":true,"replies":true},
        {"id":"n1","kind":"result","tab":"info","from":{"name":"MausBot"},"text":"Ton rapport du matin est prêt.","at":0,"unread":true}
    ]}"""
}
