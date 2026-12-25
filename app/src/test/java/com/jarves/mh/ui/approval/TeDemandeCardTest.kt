package com.jarves.mh.ui.approval

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Behaviour of the Te demande card: one reply per tap, « Toujours » behind a confirmation, andon answer, 48 dp. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class TeDemandeCardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun show(state: TeDemandeUiState, port: FakeApprovalPort, haptics: ApprovalHaptics = ApprovalHaptics.None) {
        port.set(listOf(state))
        compose.setContent {
            ScreenshotFrame(false) {
                val s = port.asks.collectAsState().value.first()
                TeDemandeCard(s, port, haptics = haptics, reduceMotion = true)
            }
        }
    }

    @Test fun allowTapGivesOneReplyAndCollapses() {
        val port = FakeApprovalPort()
        val felt = mutableListOf<ApprovalHapticKind>()
        port.set(listOf(TeDemandeSamples.shell))
        compose.setContent {
            ScreenshotFrame(false) {
                val asks by port.asks.collectAsState()
                TeDemandeCard(asks.first(), port, haptics = { felt += it }, reduceMotion = true)
            }
        }
        compose.onNodeWithText("Autoriser").performClick()
        compose.waitForIdle()
        assertEquals(listOf("allow:${TeDemandeSamples.shell.requestId}"), port.calls)
        compose.onNodeWithTag("te_demande_answered").assertExists()
        assertTrue(ApprovalHapticKind.Confirm in felt)
    }

    @Test fun alwaysNeedsASecondConfirmation() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.shell, port)
        compose.onNodeWithTag("te_demande_always").performClick()
        assertTrue("no answer before the confirmation", port.calls.isEmpty())
        compose.onNodeWithTag("te_demande_always_confirm").assertExists()
        compose.onNodeWithText("Annuler").performClick()
        assertTrue(port.calls.isEmpty())
        compose.onNodeWithTag("te_demande_always").performClick()
        compose.onAllNodesWithText(TeDemandeSamples.shell.alwaysScope!!, substring = true)[1].assertExists()
        compose.onNodeWithTag("te_demande_always_confirm").assertExists()
    }

    @Test fun noAlwaysWhenTheGuardRefusesIt() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.shell.copy(alwaysScope = null), port)
        compose.onNodeWithTag("te_demande_always").assertDoesNotExist()
    }

    @Test fun noAlwaysForADelete() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.file.copy(delete = true, alwaysScope = "x"), port)
        compose.onNodeWithTag("te_demande_always").assertDoesNotExist()
    }

    @Test fun andonAnswerIsTypedOrPicked() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.andon, port)
        compose.onNodeWithText("La config").performClick()
        compose.onNodeWithText("Répondre").performClick()
        assertEquals(listOf("answer:${TeDemandeSamples.andon.requestId}:La config"), port.calls)
    }

    @Test fun andonFreeText() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.andon, port)
        // OutlawTextField (lane T) puts the modifier on its container; type into the editable node inside it.
        compose.onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag("te_demande_answer_field")), useUnmergedTree = true).performTextInput("Les deux, config d’abord")
        compose.onNodeWithText("Répondre").performClick()
        assertEquals(listOf("answer:${TeDemandeSamples.andon.requestId}:Les deux, config d’abord"), port.calls)
    }

    @Test fun blankAnswerSendsNothing() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.andon, port)
        compose.onNodeWithText("Répondre").performClick()
        assertTrue(port.calls.isEmpty())
    }

    @Test fun expiredOffersResumeOnly() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.expired, port)
        compose.onNodeWithText("Autoriser").assertDoesNotExist()
        compose.onNodeWithTag("te_demande_resume").performClick()
        assertEquals(listOf("resume:${TeDemandeSamples.expired.requestId}"), port.calls)
    }

    @Test fun foldRowIs48dpAndOpensTheDiff() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.file, port)
        // Copy cut (c004313d): the fold row reads « +14 lignes », no « ⋯ … de plus · Voir tout ».
        compose.onNodeWithText("+14 lignes").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("te_demande_fold").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithTag("te_demande_fold").performClick()
        assertEquals(listOf("seeAll:${TeDemandeSamples.file.requestId}"), port.calls)
    }

    @Test fun headerIsOutlawTeDemandeWithoutLetterAvatar() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.shell, port)
        compose.onNodeWithText("Outlaw te demande").assertExists()
        compose.onNodeWithText(TeDemandeSamples.agent.line()).assertExists()
        compose.onNodeWithText("B").assertDoesNotExist()
    }

    @Test fun sendingDisablesAnswers() {
        val port = FakeApprovalPort()
        show(TeDemandeSamples.shell.withPhase(AskPhase.Sending), port)
        compose.onNodeWithText("Autoriser").performClick()
        assertTrue(port.calls.isEmpty())
    }
}

