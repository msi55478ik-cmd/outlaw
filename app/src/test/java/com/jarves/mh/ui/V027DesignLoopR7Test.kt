package com.jarves.mh.ui

import androidx.compose.ui.test.hasTestTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Design loop round 7 (judges r6 + r6b, 6.6 / 6.4). Each test pins one flaw both judges saw and fails on 2198fa006. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V027DesignLoopR7Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private val main = File("src/main/java/com/jarves/mh").let { if (it.exists()) it else File("app/src/main/java/com/jarves/mh") }
    private fun src(p: String) = File(main, p).readText()

    /** Both judges: the card hid WHAT will be done behind « Détails ». It shows the action inline, and the three answers. */
    @Test fun theApprovalCardShowsTheActionInline() {
        val line = com.jarves.mh.ui.approval.ApprovalSentence.Line(what = com.jarves.mh.ui.approval.ApprovalSentence.What.INSTALL, subject = "@wave/checkout")
        compose.setContent { ScreenshotFrame(false) {
            com.jarves.mh.ui.approval.ApprovalCardV022(
                line, onAllow = {}, onRefuse = {}, extra = "Je le fais moi-même" to {},
                humanTitle = "Installer le module de paiement Wave ?", preview = listOf("@wave/checkout", "package.json"),
            )
        } }
        compose.waitForIdle()
        assertEquals(1, nodes(com.jarves.mh.ui.approval.APPROVAL_PREVIEW_TAG).size)
        compose.onNode(androidx.compose.ui.test.hasText("@wave/checkout"), useUnmergedTree = true).assertExists()
        // The third answer is a full-width button, not a link at its own width.
        val card = nodes("approval_v022").first().boundsInRoot
        val extra = nodes("approval_extra").first().boundsInRoot
        assertTrue("« Je le fais moi-même » spans the card (${extra.width} of ${card.width})", extra.width > card.width * 0.8f)
    }

    /** Both judges: the chat's card is given its module and file; the room's card its block's preview lines. */
    @Test fun bothCardsAreGivenTheirPreview() {
        assertTrue(src("ui/ChatScreen.kt").contains("ApprovalSentence.packageOf(it)"))
        val g = com.jarves.mh.outlaw.agents.BuzzGates.of("Je l’envoie ?\n```outlaw-gate\nEnvoyer le lien aux testeurs\nÀ : 40 testeurs\nObjet : La bêta\n```")!!
        assertEquals("Envoyer le lien aux testeurs", g.action)
        assertEquals(listOf("À : 40 testeurs", "Objet : La bêta"), g.preview)
        assertTrue(src("ui/buzz/BuzzGateUi.kt").contains("preview = gate.preview"))
    }

    /** Judge r6: « Refuser » had a #E5E5EA edge on the #F7F7F8 card (~1.1:1). White fill, the strong hairline. */
    @Test fun refuseReadsAsAButton() {
        val s = src("ui/approval/ApprovalCardV022.kt")
        assertFalse(s.contains("BorderStroke(1.dp, c.border),\n"))
        assertTrue(s.contains("outlinedButtonColors(containerColor = c.surfaceRaised")) // r12: the card's own surface (dark: a hole)
    }

    /** Judge r6b: « Ce que j'ai fait » floats with 26–36 dp of air. The 48 dp row gives back 12 dp above and below. */
    @Test fun theQuietLineSitsOnItsAnswer() {
        compose.setContent { ScreenshotFrame(false) {
            androidx.compose.foundation.layout.Column {
                androidx.compose.material3.Text("au-dessus", modifier = androidx.compose.ui.Modifier.testTag("r7-top"))
                androidx.compose.foundation.layout.Box(quietLineTuck().size(48.dp)) {}
                androidx.compose.material3.Text("dessous", modifier = androidx.compose.ui.Modifier.testTag("r7-bottom"))
            }
        } }
        compose.waitForIdle()
        val top = nodes("r7-top").first().boundsInRoot
        val bottom = nodes("r7-bottom").first().boundsInRoot
        assertEquals("48 dp row minus 32 dp (r8: 16 dp a side)", 16f * 2f, bottom.top - top.bottom, 1f)
        assertTrue(src("ui/v021/turn/TurnWork.kt").contains("modifier = com.jarves.mh.ui.quietLineTuck(),"))
    }

    /** Judge r6b: the empty field showed a grey disabled arrow that reads as broken. The mic alone, in every chat. */
    @Test fun anEmptyFieldShowsTheMicAlone() {
        assertEquals(com.jarves.mh.ui.voice.SendSlot.MIC_ONLY, com.jarves.mh.ui.voice.composerSendSlot(swap = false, running = false, canSend = false))
    }

    /** Both judges: « Automatique — Le moteur choisit pour toi » twice; no row read as the chosen one. */
    @Test fun theModelSheetHasOneAutomaticLineAndAMarkedChoice() {
        val s = src("ui/myagents/AgentModelPicker.kt")
        // r12 (judges r11 + r11b): ONE « Automatique », first; every engine the same group header + « Par défaut ».
        assertTrue(s.contains("PickRow(stringResource(R.string.f22m_engine_model), stringResource(R.string.f22m_engine_model_sub), selected = current.isDefault"))
        // r13 (judges r12 + r12b): « Par défaut » names the engine's current model under it.
        assertTrue(s.contains("EngineHeader(engineName, null)") && s.contains("PickRow(stringResource(R.string.f22m_default), nowModel,"))
        // r9 (judge r8): the check C65 added was a third signal; the chosen row keeps its radio and grey inset (R9Test).
    }

    /** Both judges: the viewer showed only « Aujourd'hui 09:41 » — no author, no « 1 sur N ». */
    @Test fun theViewerNamesTheSenderAndCounts() {
        assertEquals("Toi", ctx.getString(com.jarves.mh.R.string.v027e_viewer_you))
        assertEquals("2 sur 3", ctx.getString(com.jarves.mh.R.string.v027e_viewer_count, 2, 3))
        val s = src("ui/obsidian/ObsidianMedia.kt")
        assertTrue(s.contains("testTag(LIGHTBOX_AUTHOR_TAG)") && s.contains("testTag(LIGHTBOX_COUNT_TAG)"))
        assertTrue(src("ui/ChatScreen.kt").contains("com.jarves.mh.ui.obsidian.MediaAuthorColumn(mediaAuthor) {"))
    }

    /** Judge r6: Réglages' white cards on #F5F5F6 (1.04:1). A 1 dp hairline in light (Hermes); the page stays a true grey. */
    @Test fun settingsGroupsPartFromThePage() {
        compose.setContent { ScreenshotFrame(false) {
            com.jarves.mh.ui.design.ios.InsetGroupedSection { androidx.compose.material3.Text("Apparence") }
        } }
        compose.waitForIdle()
        assertEquals(1, nodes(com.jarves.mh.ui.design.ios.GROUPED_CARD_EDGE_TAG).size)
    }

    /** Both judges: the room's first message slid under the header with no veil; quiet lines started at 10 dp, not 52. */
    @Test fun theRoomHeaderVeilsAndQuietLinesHangOnTheTextColumn() {
        assertTrue(src("ui/ChatPolishB2.kt").contains(".testTag(AGENT_HEADER_VEIL_TAG)"))
        assertTrue(src("ui/ChatScreen.kt").contains("val column = Modifier.padding(start = GROUP_ROW_FACE + 12.dp)"))
    }
}

