package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane L 0.4 chunk L5: background runs — the one-time notification ask while a run starts, and a
 * message typed in one chat that waits behind another chat's run (one run at a time).
 */
abstract class ChatL5Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun t(fr: String, en: String, ar: String) = when { prefix.startsWith("ar") -> ar; prefix.startsWith("fr") -> fr; else -> en }

    @Composable
    private fun Chat(
        messages: List<ChatMessage>,
        isRunning: Boolean = false,
        queued: List<QueuedFollowUp> = emptyList(),
        waitingBehind: String? = null,
        notificationAsk: Boolean = false,
    ) {
        ChatTab(
            state = ChatTabState(
                messages = messages,
                isRunning = isRunning,
                taskStartedAtMillis = if (isRunning) System.currentTimeMillis() - 4_000 else null,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "boutique",
                composerModel = ComposerModel(
                    label = "Gemini 3.8 Flash",
                    effortLabel = androidx.compose.ui.res.stringResource(R.string.chat_effort_high),
                    mode = AgyMode.AUTO,
                ),
                queuedFollowUps = queued,
                chatId = "c2",
                harness = HarnessState(chatId = "c2"),
                waitingBehindChat = waitingBehind,
                notificationAsk = notificationAsk,
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
            listState = rememberChatEndListState(messages.size),
        )
    }

    private val ask = ChatMessage(fromUser = true, text = t("Ajoute un panier persistant à la boutique.", "Add a persistent cart to the shop.", "أضف سلة دائمة إلى المتجر."))
    private val earlier = listOf(
        ChatMessage(fromUser = true, text = t("Liste les routes de l’API.", "List the API routes.", "اعرض مسارات الـ API.")),
        ChatMessage(fromUser = false, text = t("Il y a 4 routes : `/products`, `/cart`, `/checkout` et `/wave/callback`.", "There are 4 routes: `/products`, `/cart`, `/checkout` and `/wave/callback`.", "هناك 4 مسارات: `/products` و`/cart` و`/checkout` و`/wave/callback`.")),
    )

    @Test fun notificationAsk() = shot("${prefix}_l5_notification_ask", dark) {
        Chat(listOf(ask), isRunning = true, notificationAsk = true)
    }

    @Test fun queuedBehindOtherChat() = shot("${prefix}_l5_queued_behind_other_chat", dark) {
        Chat(
            earlier,
            queued = listOf(
                QueuedFollowUp(
                    projectId = "p1",
                    prompt = t("Ajoute le paiement Wave sur la route /checkout.", "Add Wave payment to the /checkout route.", "أضف الدفع عبر Wave إلى المسار /checkout."),
                    attachments = emptyList(),
                    chatId = "c2",
                ),
            ),
            waitingBehind = t("Page panier", "Cart page", "صفحة السلة"),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ChatL5ShotsFrLight : ChatL5Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ChatL5ShotsFrDark : ChatL5Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ChatL5ShotsEnLight : ChatL5Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ChatL5ShotsEnDark : ChatL5Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ChatL5ShotsFrLightLargeFont : ChatL5Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ChatL5ShotsFrDarkLargeFont : ChatL5Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ChatL5ShotsArLight : ChatL5Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ChatL5ShotsArDark : ChatL5Shots("ar_dark", true)
