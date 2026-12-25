package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.jarves.mh.ui.v021.V021TurnFences
import com.jarves.mh.ui.v021.turn.LocalTurnSend
import com.jarves.mh.ui.v021.turn.PLAN_CARD_TAG
import com.jarves.mh.ui.v021.turn.PLAN_COMMENT_FIELD_TAG
import com.jarves.mh.ui.v021.turn.PLAN_COMMENT_SAVE_TAG
import com.jarves.mh.ui.v021.turn.PLAN_CONTINUE_TAG
import com.jarves.mh.ui.v021.turn.PLAN_PASSAGE_TAG
import com.jarves.mh.ui.v021.turn.PLAN_REVIEW_TAG
import com.jarves.mh.ui.v021.turn.PLAN_SCREEN_TAG
import com.jarves.mh.ui.v021.turn.PlanBlock
import com.jarves.mh.ui.v021.turn.PlanParse
import com.jarves.mh.ui.v021.turn.PlanReviews

/** OUTLAW 0.2.1 n°14: the plan as a document — open it, comment a passage, « Continuer » or « Relire » in one message. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021TPlanTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @org.junit.Before fun clean() = PlanReviews.reset()

    private val md = "# Ajouter le mode sombre\n\nOn lit le réglage du téléphone.\n\n- Créer `Theme.kt`\n- Brancher l’écran Réglages\n\n```kotlin\nval dark = isSystemInDarkTheme()\n```"

    @Test fun thePlanSplitsIntoPassagesAFingerCanPick() {
        val doc = PlanParse.parse(md)!!
        assertEquals("Ajouter le mode sombre", doc.title)
        assertEquals(5, doc.passages.size)
        assertEquals("Créer Theme.kt", PlanParse.plain(doc.passages[2]))
        assertTrue(doc.passages[4].startsWith("```kotlin"))
        assertTrue(V021TurnFences.handles("outlaw-plan", md))
        assertFalse(V021TurnFences.handles("outlaw-plan", "   "))
    }

    @Test fun reviewSendsEveryCommentUnderItsPassageInPlanOrder() {
        val doc = PlanParse.parse(md)!!
        val msg = PlanParse.reviewMessage("Mes remarques :", doc, mapOf(3 to "Pas maintenant", 1 to "Garde le choix manuel"))
        assertEquals("Mes remarques :\n\n> On lit le réglage du téléphone.\nGarde le choix manuel\n\n> Brancher l’écran Réglages\nPas maintenant", msg)
    }

    @Test fun continueSendsOneMessageAndTheCardSaysItContinued() {
        val sent = ArrayList<String>()
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalTurnSend provides { sent += it }) { PlanBlock(PlanParse.parse(md)!!, "m1:0") } }
        }
        compose.onNodeWithTag(PLAN_CARD_TAG).assertIsDisplayed().performClick()
        compose.onNodeWithTag(PLAN_SCREEN_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PLAN_REVIEW_TAG).assertDoesNotExist()
        compose.onNodeWithTag(PLAN_CONTINUE_TAG).performClick()
        assertEquals(listOf("Continue avec ce plan."), sent)
        compose.onNodeWithTag(PLAN_SCREEN_TAG).assertDoesNotExist()
        compose.onNodeWithText("A continué avec le plan").assertIsDisplayed()
    }

    @Test fun aLongPressCommentsAPassageAndReviewSendsThemAllAtOnce() {
        val sent = ArrayList<String>()
        compose.setContent {
            ScreenshotFrame(false) { CompositionLocalProvider(LocalTurnSend provides { sent += it }) { PlanBlock(PlanParse.parse(md)!!, "m1:0") } }
        }
        compose.onNodeWithTag(PLAN_CARD_TAG).performClick()
        compose.onNodeWithTag(PLAN_PASSAGE_TAG + 3).performTouchInput { longClick() }
        compose.onNodeWithTag(PLAN_COMMENT_FIELD_TAG).performTextInput("Pas maintenant")
        compose.onNodeWithTag(PLAN_COMMENT_SAVE_TAG).performClick()
        compose.onNodeWithText("Pas maintenant").assertIsDisplayed()
        compose.onNodeWithTag(PLAN_REVIEW_TAG).assertIsDisplayed().performClick()
        assertEquals(1, sent.size)
        assertTrue(sent.single().contains("> Brancher l’écran Réglages\nPas maintenant"))
        compose.onNodeWithText("Remarques envoyées").assertIsDisplayed()
    }

    @Test fun aReadOnlyChatOpensThePlanWithoutButtons() {
        compose.setContent { ScreenshotFrame(false) { PlanBlock(PlanParse.parse(md)!!, "m2:0") } }
        compose.onNodeWithTag(PLAN_CARD_TAG).performClick()
        compose.onNodeWithTag(PLAN_SCREEN_TAG).assertIsDisplayed()
        compose.onNodeWithTag(PLAN_CONTINUE_TAG).assertDoesNotExist()
    }
}
