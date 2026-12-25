package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.harness.AgyAccountErrors
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 0.4.1 FL8 (critic 5 N-M1, N-M2, minor 3): the account refusal card as the person meets it — first
 * refusal (verify leads, the key beside it, "Comment faire" folded, the host under the button), the
 * same refusal again (the key leads), "Comment faire" open, a hostile link (Google's page instead,
 * host named) and the chat with a second refusal (no scroll button on the card). Onboarding with
 * the key row open (pinned "Vérifier la clé") is FL6's fl6_onb_key_open. Review shots: fr light/dark,
 * fr 150 %, ar light.
 */
abstract class Fl8Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun t(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }

    private fun audit() {
        val v = A11yAudit.violations(compose, requireHeading = false)
        assertTrue("$prefix: refusal card accessibility: $v", v.isEmpty())
    }

    private val link = "https://accounts.google.com/signin/continue?sarp=1&scc=1&plt=AKgnsbtX9yQ2abcDEF3D"
    private val refusal = "Eligibility check failed: Your current account is not eligible for Antigravity. Verify your account to continue. " +
        "Please verify your account in your browser to continue: $link"
    private val hostile = "Eligibility check failed: Your current account is not eligible for Antigravity. Verify your account to continue: " +
        "https://accounts.google.com@accounts-google.verify-appeal.example/antigravity"

    @androidx.compose.runtime.Composable
    private fun Card(raw: String, repeated: Boolean = false, howOpen: Boolean = false) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            AccountBlockCard(
                AgyAccountErrors.blockOf(raw, repeated = repeated),
                onSwitchAccount = {},
                onRetry = {},
                logCard = "fl8",
                onUseKey = {},
                startHowOpen = howOpen,
            )
        }
    }

    @Test fun refusalFirst() = shot("${prefix}_fl8_refusal_first", dark) { Card(refusal) }.also { audit() }

    @Test fun refusalRepeated() = shot("${prefix}_fl8_refusal_repeated", dark) { Card(refusal, repeated = true) }.also { audit() }

    // agy's words inside are folded on purpose ("Afficher tout"), like FL5's own shots.
    @Test fun refusalHowOpen() = shot("${prefix}_fl8_refusal_how_open", dark) { Card(refusal, howOpen = true) }

    @Test fun refusalHostileLink() = shot("${prefix}_fl8_refusal_hostile", dark) { Card(hostile) }.also { audit() }

    @Test fun chatSecondRefusal() = shot("${prefix}_fl8_chat_refusal_repeated", dark) {
        val stop = { ActivityItem("Task stopped", "Google", kind = ActivityKind.STOPPED, stopReason = StopReason.ACCOUNT_NOT_ELIGIBLE, raw = refusal) }
        val messages = listOf(
            ChatMessage(fromUser = true, text = t("Crée une page d'accueil.", "Create a home page.", "أنشئ صفحة رئيسية.")),
            ChatMessage(fromUser = false, text = "", workItems = listOf(stop())),
            ChatMessage(fromUser = true, text = t("Crée une page d'accueil.", "Create a home page.", "أنشئ صفحة رئيسية.")),
            ChatMessage(fromUser = false, text = "", workItems = listOf(stop())),
        )
        ChatTab(
            state = ChatTabState(
                messages = messages,
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "boutique",
                composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = stringResource(R.string.chat_effort_low), mode = AgyMode.AUTO),
                chatId = "c8",
                harness = HarnessState(chatId = "c8"),
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, switchAccount = {}, useGeminiKey = {}),
            listState = rememberLazyListState(initialFirstVisibleItemIndex = 3),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Fl8ShotsFrLight : Fl8Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Fl8ShotsFrDark : Fl8Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class Fl8ShotsArLight : Fl8Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class Fl8ShotsFrLightLargeFont : Fl8Shots("fr_light_font150", false)
