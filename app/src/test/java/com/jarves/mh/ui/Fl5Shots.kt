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
import com.jarves.mh.harness.AgyAccountErrors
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
 * FL5 (first real-phone result): Google's account refusal as the person sees it, in the chat (stop
 * card) and on the Agent screen, plus agy's long error text expanded. Review shots on all 8 prefixes;
 * the card's own accessibility (48 dp targets, labels, heading) is asserted here.
 */
abstract class Fl5Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun t(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }

    private val link = "https://accounts.google.com/signin/continue?sarp=1&scc=1&plt=AKgnsbtX9yQ2abcDEF3D&flowName=GlifWebSignIn"
    private val phone = "Eligibility check failed: Your current account is not eligible for Antigravity. Verify your account to continue. " +
        "Alternatively, try signing in with another personal Google account. Please verify your account in your browser to continue: $link"

    private fun auditCard() {
        val v = A11yAudit.violations(compose, requireHeading = false)
        assertTrue("$prefix: card accessibility: $v", v.isEmpty())
    }

    @Composable
    private fun Chat(messages: List<ChatMessage>, block: com.jarves.mh.harness.AgyAccountBlock? = null) {
        ChatTab(
            state = ChatTabState(
                messages = messages,
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "boutique",
                composerModel = ComposerModel(label = "Claude Sonnet 5.5", effortLabel = stringResource(R.string.chat_effort_low), mode = AgyMode.AUTO),
                chatId = "c5",
                harness = HarnessState(chatId = "c5"),
                accountBlock = block,
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, switchAccount = {}),
            listState = rememberChatEndListState(messages.size),
        )
    }

    private fun ask() = ChatMessage(fromUser = true, text = t("Crée une page d'accueil pour ma boutique.", "Create a home page for my shop.", "أنشئ صفحة رئيسية لمتجري."))

    private fun stopped(raw: String) = ChatMessage(
        fromUser = false,
        text = "",
        workItems = listOf(
            ActivityItem("Task stopped", "Google", kind = ActivityKind.STOPPED, stopReason = StopReason.ACCOUNT_NOT_ELIGIBLE, raw = raw),
        ),
    )

    @Test fun chatAccountBlock() = shot("${prefix}_fl5_chat_account_block", dark) {
        Chat(listOf(ask(), stopped(phone)))
    }.also { auditCard() }

    @Test fun chatAccountBlockNoLink() = shot("${prefix}_fl5_chat_account_block_nolink", dark) {
        Chat(listOf(ask(), stopped(phone.substringBefore(" https://"))))
    }

    @Test fun chatAccountCheckAfterSignIn() = shot("${prefix}_fl5_chat_account_check", dark) {
        Chat(emptyList(), block = AgyAccountErrors.blockOf("PERMISSION_DENIED (code 403): Verify your account to continue. $link"))
    }

    @Composable
    private fun Agent(state: AppUiState) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState(Int.MAX_VALUE)).padding(16.dp)) {
            AntigravityEngineSection(
                state = state, code = "", onCode = {}, onStartLogin = {}, onSubmitCode = {}, onLogout = {},
                onRefreshModels = {}, onOpenModelSheet = {}, onSetEffort = {}, onTest = {}, onSwitchAccount = {}, onSkipAccountCheck = {},
            )
        }
    }

    private fun signedIn() = AppUiState(
        agentKind = AgentKind.ANTIGRAVITY,
        antigravityAuth = AntigravityAuthState(AntigravityAuthStatus.SIGNED_IN, accountEmail = "awa.kone@gmail.com"),
        antigravityModels = listOf("claude-sonnet-5-5-low", "claude-sonnet-5-5-medium", "claude-sonnet-5-5-high", "gemini-3-6-flash"),
        antigravityModel = "claude-sonnet-5-5-low",
        antigravityEffort = "low",
    )

    @Test fun agentAccountBlock() = shot("${prefix}_fl5_agent_account_block", dark) {
        Agent(signedIn().copy(apiPingStatus = ApiPingStatus.FAILED, apiPingMessage = phone, antigravityAccountBlock = AgyAccountErrors.blockOf(phone)))
    }.also { auditCard() }

    @Test fun agentAccountChecking() = shot("${prefix}_fl5_agent_account_checking", dark) {
        Agent(signedIn().copy(antigravityAccountChecking = true))
    }

    private val longError = "agy: request failed: rpc error: code = Unavailable desc = upstream connect error or disconnect/reset before headers. " +
        "reset reason: connection termination. Retrying with backoff (attempt 3 of 3). See https://antigravity.google/docs/cli/reference for the " +
        "--print-timeout and --model flags; logs in /root/.gemini/antigravity-cli/log/cli-20261014.log. Last request id 7f3c2a91-44b0-4e1e-9d1a-0c2f5b8e6a10."

    @Test fun agentErrorCollapsed() = shot("${prefix}_fl5_agent_error_collapsed", dark) {
        Agent(signedIn().copy(apiPingStatus = ApiPingStatus.FAILED, apiPingMessage = longError))
    }

    @Test fun agentErrorExpanded() = shot("${prefix}_fl5_agent_error_expanded", dark) {
        Column(Modifier.padding(16.dp)) { AgyErrorText(longError, startExpanded = true) }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Fl5ShotsFrLight : Fl5Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class Fl5ShotsFrDark : Fl5Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class Fl5ShotsEnLight : Fl5Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class Fl5ShotsEnDark : Fl5Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class Fl5ShotsArLight : Fl5Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class Fl5ShotsArDark : Fl5Shots("ar_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class Fl5ShotsFrLightLargeFont : Fl5Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class Fl5ShotsFrDarkLargeFont : Fl5Shots("fr_dark_font150", true)
