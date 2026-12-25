package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.compose.ui.test.hasTestTag
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * v2j (Guest 2026-10-25 10:30Z): what the person sees when the phone's network cuts agy's connection — the one
 * interruption card with « Le réseau du téléphone a coupé la connexion… », and the calm « reprise automatique » line
 * while Outlaw waits for a validated network. All 7 locales (clipping), fr and ar (RTL) in light and dark.
 * Review only, no goldens (ScreenshotBase records them under build/outputs/roborazzi).
 */
abstract class V2jNetworkShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val ask = ChatMessage(fromUser = true, text = "Ajoute le bouton « Payer avec Wave » sous le total du panier.")
    private val cut = ChatMessage(
        fromUser = false,
        text = "",
        workItems = listOf(
            ActivityItem("Edit completed", "app/panier/page.tsx", kind = ActivityKind.TOOL, tool = "Edit"),
            ActivityItem(
                "Stopped", "network", kind = ActivityKind.STOPPED, stopReason = StopReason.PHONE_NETWORK,
                raw = "write tcp 10.137.241.64:60060->172.217.115.4:443: write: software caused connection abort",
            ),
        ),
    )

    /** A turn that ended after a tool with no word (agy said SUCCESS): « Réponse coupée · Reprendre », no automatic resume. */
    private val cutAfterTool = ChatMessage(
        fromUser = false,
        text = "",
        workItems = listOf(ActivityItem("Edit completed", "app/panier/page.tsx", kind = ActivityKind.TOOL, tool = "Edit")),
    )

    @Composable
    private fun Chat(networkResuming: Boolean, onStop: () -> Unit = {}, last: ChatMessage = cut) {
        ChatTab(
            state = ChatTabState(
                messages = listOf(ask, last),
                isRunning = false,
                networkResuming = networkResuming,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "boutique",
                composerModel = ComposerModel(
                    label = "Gemini 3.8 Flash",
                    effortLabel = stringResource(R.string.chat_effort_high),
                    mode = AgyMode.AUTO,
                ),
                chatId = "v2j",
                harness = HarnessState(chatId = "v2j"),
            ),
            actions = ChatTabActions(stop = onStop, retry = {}, editLast = {}, openModelSheet = {}, resume = {}),
            listState = rememberLazyListState(initialFirstVisibleItemIndex = 3),
        )
    }

    @Test fun phoneNetworkCard() {
        shot("v2j_${prefix}_phone_network_card", dark) { Chat(networkResuming = false) }
        // Outlaw 0.1.1 final, item 18: no card, no « Connexion perdue », never the engine's words.
        assertTrue("no card", compose.onAllNodes(hasTestTag(INTERRUPTION_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue("no phone-network words", compose.onAllNodes(hasText(ctx().getString(R.string.v2j_stop_phone_network), substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue("at most the one grey line", compose.onAllNodes(hasTestTag(INTERRUPTED_LINE_TAG), useUnmergedTree = true).fetchSemanticsNodes().size <= 1)
    }

    /** Outlaw 0.1.1 final, item 18: online, the retry is silent (no line); the composer's Stop still ends it. */
    @Test fun resumingLine() {
        var stops = 0
        shot("v2j_${prefix}_resuming_line", dark) { Chat(networkResuming = true, onStop = { stops++ }) }
        compose.onNodeWithTag(NETWORK_RESUME_CANCEL_TAG, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithContentDescription(ctx().getString(R.string.chat_stop), useUnmergedTree = true).performClick()
        assertEquals("the composer offers Stop while it retries", 1, stops)
    }

    /** Design R1 NIT 8: « Réponse coupée » pinned like the other two surfaces (it now shows after a SUCCESS turn ending on a tool). */
    @Test fun replyCutCard() {
        shot("v2j_${prefix}_reply_cut_card", dark) { Chat(networkResuming = false, last = cutAfterTool) }
        // Outlaw 0.1.1 final, item 18: no « Réponse coupée » card.
        assertTrue("no « Réponse coupée »", compose.onAllNodes(hasText("Réponse coupée"), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue("no card", compose.onAllNodes(hasTestTag(INTERRUPTION_CARD_TAG), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    private fun ctx() = ApplicationProvider.getApplicationContext<android.content.Context>()
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V2jNetworkShotsFrLight : V2jNetworkShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V2jNetworkShotsFrDark : V2jNetworkShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class V2jNetworkShotsArLight : V2jNetworkShots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V2jNetworkShotsArDark : V2jNetworkShots("ar_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class V2jNetworkShotsEnLight : V2jNetworkShots("en_light", false)

@Config(sdk = [35], qualifiers = "es-w360dp-h806dp-xhdpi")
class V2jNetworkShotsEsLight : V2jNetworkShots("es_light", false)

@Config(sdk = [35], qualifiers = "hi-w360dp-h806dp-xhdpi")
class V2jNetworkShotsHiLight : V2jNetworkShots("hi_light", false)

@Config(sdk = [35], qualifiers = "ru-w360dp-h806dp-xhdpi")
class V2jNetworkShotsRuLight : V2jNetworkShots("ru_light", false)

@Config(sdk = [35], qualifiers = "zh-w360dp-h806dp-xhdpi")
class V2jNetworkShotsZhLight : V2jNetworkShots("zh_light", false)
