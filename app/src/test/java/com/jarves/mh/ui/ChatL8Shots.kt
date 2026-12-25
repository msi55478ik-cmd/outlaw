package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.session.AppRestore
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * I4 (0.4.0-rc1): L8's chat states for the review matrix — the restored chat whose run died while a
 * command waited for the person's OK ("Attendait ton autorisation"), and a long chat whose older
 * messages sit on disk behind the "Messages précédents (N)" button. Review only, no goldens.
 */
abstract class ChatL8Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun t(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }

    @Composable
    private fun Chat(messages: List<ChatMessage>, older: Int = 0, firstIndex: Int = messages.size + 2) {
        ChatTab(
            state = ChatTabState(
                messages = messages,
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "boutique",
                composerModel = ComposerModel(
                    label = "Gemini 3.8 Flash",
                    effortLabel = stringResource(R.string.chat_effort_high),
                    mode = AgyMode.AUTO,
                ),
                chatId = "c8",
                harness = HarnessState(chatId = "c8"),
                olderMessages = older,
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, loadOlder = if (older > 0) ({}) else null, resume = {}),
            listState = rememberLazyListState(initialFirstVisibleItemIndex = firstIndex),
        )
    }

    private fun ask() = ChatMessage(
        fromUser = true,
        text = t("Supprime le dossier build et relance les tests.", "Delete the build folder and rerun the tests.", "احذف مجلد build وأعد تشغيل الاختبارات."),
    )

    @Test fun restoreWaitingApproval() = shot("${prefix}_l8_restore_waiting_approval", dark) {
        val waiting = listOf(ActivityItem(stringResource(R.string.l8_restore_waiting_approval), "rm -rf build/"))
        val interrupted = ActivityItem(stringResource(R.string.vm_task_interrupted), stringResource(R.string.vm_task_interrupted_detail))
        Chat(AppRestore.withWaitingApprovals(listOf(ask()), waiting, interrupted))
    }

    @Test fun olderMessages() = shot("${prefix}_l8_older_messages", dark) {
        val recent = listOf(
            ChatMessage(fromUser = true, text = t("Où en est la page panier ?", "Where is the cart page at?", "ما وضع صفحة السلة؟")),
            ChatMessage(
                fromUser = false,
                text = t(
                    "Le panier est persistant et les tests passent. Il reste le paiement Wave sur `/checkout`.",
                    "The cart is persistent and the tests pass. Wave payment on `/checkout` is left.",
                    "السلة محفوظة والاختبارات ناجحة. يتبقى الدفع عبر Wave في `/checkout`.",
                ),
            ),
        )
        Chat(recent, older = 340, firstIndex = 0)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatL8ShotsFrLight : ChatL8Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatL8ShotsFrDark : ChatL8Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL8ShotsEnLight : ChatL8Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatL8ShotsEnDark : ChatL8Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatL8ShotsFrLightLargeFont : ChatL8Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatL8ShotsFrDarkLargeFont : ChatL8Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatL8ShotsArLight : ChatL8Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatL8ShotsArDark : ChatL8Shots("ar_dark", true)
