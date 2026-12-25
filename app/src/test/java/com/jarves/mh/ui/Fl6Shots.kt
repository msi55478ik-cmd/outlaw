package com.jarves.mh.ui

import com.jarves.mh.ui.engines.*

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * FL6: agy's Gemini API-key mode as the person sees it — the collapsed fallback row under the Google
 * sign-in, the key field (empty, checking, OK, error) on the Agent screen and in onboarding, and the
 * account refusal card's third action. Review shots on 8 prefixes (fr/en/ar light+dark, fr at 150 %).
 */
abstract class Fl6Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun t(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }
    private val lang get() = prefix.substringBefore('_')

    private fun audit() {
        val v = A11yAudit.violations(compose, requireHeading = false)
        assertTrue("$prefix: key UI accessibility: $v", v.isEmpty())
    }

    private fun base(status: AntigravityAuthStatus = AntigravityAuthStatus.SIGNED_OUT) = AppUiState(
        agentKind = AgentKind.ANTIGRAVITY,
        antigravityAuth = AntigravityAuthState(status, accountEmail = if (status == AntigravityAuthStatus.SIGNED_IN) "awa.kone@gmail.com" else null),
    )

    @Composable
    private fun Agent(state: AppUiState) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            AntigravityEngineSection(
                state = state, code = "", onCode = {}, onStartLogin = {}, onSubmitCode = {}, onLogout = {},
                onRefreshModels = {}, onOpenModelSheet = {}, onSetEffort = {}, onTest = {}, onSwitchAccount = {}, onSkipAccountCheck = {},
            )
        }
    }

    private val rawError = "AGY_ERROR: {\"status\":\"INVALID_ARGUMENT\",\"code\":400,\"message\":\"API key not valid. Please pass a valid API key.\",\"reason\":\"API_KEY_INVALID\"}"

    @Test fun agentCollapsed() = shot("${prefix}_fl6_agent_key_collapsed", dark) {
        Agent(base(AntigravityAuthStatus.SIGNED_IN).copy(antigravityModels = listOf("claude-sonnet-5-5-low"), antigravityModel = "claude-sonnet-5-5-low"))
    }.also { audit() }

    @Test fun agentEmpty() = shot("${prefix}_fl6_agent_key_empty", dark) {
        Agent(base().copy(agyKey = AgyKeyUi(expanded = true)))
    }.also { audit() }

    @Test fun agentVerifying() = shot("${prefix}_fl6_agent_key_verifying", dark) {
        Agent(base().copy(agyKey = AgyKeyUi(expanded = true, verify = AgyKeyVerify.VERIFYING)))
    }

    @Test fun agentOk() = shot("${prefix}_fl6_agent_key_ok", dark) {
        Agent(
            base().copy(
                agyKey = AgyKeyUi(active = true, savedHint = "x7Qa", verify = AgyKeyVerify.OK),
                antigravityModels = listOf("gemini-3.8-flash-low", "gemini-3.8-flash-medium", "gemini-3.8-flash-high"),
                antigravityModel = "gemini-3.8-flash-medium",
                antigravityEffort = "medium",
            ),
        )
    }.also { audit() }

    @Test fun agentError() = shot("${prefix}_fl6_agent_key_error", dark) {
        Agent(
            base().copy(
                agyKey = AgyKeyUi(
                    expanded = true,
                    savedHint = null,
                    verify = AgyKeyVerify.ERROR,
                    error = t(
                        "Google refuse cette clé. Vérifie-la ou crées-en une nouvelle.",
                        "Google rejects this key. Check it or create a new one.",
                        "ترفض Google هذا المفتاح. تحقّق منه أو أنشئ مفتاحًا جديدًا.",
                    ),
                    errorRaw = rawError,
                ),
            ),
        )
    } // agy's words are collapsed on purpose (AgyErrorText, "Afficher tout"), so no cut-text audit here.





    private val link = "https://accounts.google.com/signin/continue?sarp=1&scc=1&plt=AKgnsbtX9yQ2abcDEF3D"
    private val refusal = "Eligibility check failed: Your current account is not eligible for Antigravity. Verify your account to continue. " +
        "Please verify your account in your browser to continue: $link"

    @Test fun chatRefusalThirdAction() = shot("${prefix}_fl6_chat_refusal_key", dark) {
        val messages = listOf(
            ChatMessage(fromUser = true, text = t("Crée une page d'accueil.", "Create a home page.", "أنشئ صفحة رئيسية.")),
            ChatMessage(
                fromUser = false,
                text = "",
                workItems = listOf(ActivityItem("Task stopped", "Google", kind = ActivityKind.STOPPED, stopReason = StopReason.ACCOUNT_NOT_ELIGIBLE, raw = refusal)),
            ),
        )
        ChatTab(
            state = ChatTabState(
                messages = messages,
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "boutique",
                composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = stringResource(R.string.chat_effort_low), mode = AgyMode.AUTO),
                chatId = "c6",
                harness = HarnessState(chatId = "c6"),
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, switchAccount = {}, useGeminiKey = {}),
            listState = rememberChatEndListState(messages.size),
        )
    }

    // The refusal card alone, scrolled to its actions: the third action under "Changer de compte".
    @Test fun refusalCardActions() = shot("${prefix}_fl6_refusal_card_actions", dark) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(16.dp)) {
            AccountBlockCard(
                com.jarves.mh.harness.AgyAccountErrors.blockOf(refusal),
                onSwitchAccount = {},
                onRetry = {},
                logCard = "fl6",
                onUseKey = {},
            )
        }
    } // FL5's own shots audit this card; agy's words in it are collapsed on purpose.

    // The chat's key dialog content (the Dialog window itself is not captured by onRoot).
    @Test fun keyDialog() = shot("${prefix}_fl6_key_dialog", dark) {
        Column(Modifier.padding(16.dp)) { GeminiKeyPanel(AgyKeyUi(expanded = true), AgyKeyActions(), onDismiss = {}) }
    }.also { audit() }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Fl6ShotsFrLight : Fl6Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Fl6ShotsFrDark : Fl6Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class Fl6ShotsEnLight : Fl6Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class Fl6ShotsEnDark : Fl6Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class Fl6ShotsArLight : Fl6Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class Fl6ShotsArDark : Fl6Shots("ar_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class Fl6ShotsFrLightLargeFont : Fl6Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class Fl6ShotsFrDarkLargeFont : Fl6Shots("fr_dark_font150", true)
