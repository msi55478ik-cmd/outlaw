package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.ui.myagents.AgentRoutineActions
import com.jarves.mh.ui.myagents.AgentRoutineUi
import com.jarves.mh.ui.myagents.LocalChatAgent
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 builder #6 goldens: the layout pass (fr light, fr dark, Arabic RTL under the fr_dark prefix). */
internal val V022F_GOLDEN_SHOTS = listOf("agent_empty", "agent_chat", "agent_page", "settings", "appearance", "scheduled")
    .flatMap { listOf("_v022f_$it", "_v022f_ar_$it") }.toSet()

internal fun ScreenshotBase.v022fGolden(name: String) {
    if (V022F_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

abstract class V022fShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v022f_$tag$s"
    private fun golden(name: String, content: @Composable () -> Unit) { shot(name, dark, checkContrast = true, content = content); v022fGolden(name) }
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Ton bras droit", mascot = AgentMascot.JULES.name)

    @Composable
    private fun AgentThread(messages: List<ChatMessage>) {
        CompositionLocalProvider(LocalChatAgent provides jules) { agentChatShot {
            Column(Modifier.fillMaxSize()) {
                val c = OutlawTheme.colors
                AgentChatHeader(
                    jules, false, ChatPolish.Verb.CHECKS, onBack = {}, backLabel = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.action_back), onName = {},
                    modifier = com.jarves.mh.ui.motion.ChatEdgeToEdge.headerFade(c.background),
                    actions = AgentHeaderActions(onComputer = {}, onOpenPage = {}),
                )
                Box(Modifier.weight(1f)) {
                    ChatTab(
                        state = ChatTabState(
                            messages = messages, isRunning = false,
                            agentKind = com.jarves.mh.model.AgentKind.ANTIGRAVITY, projectName = "photos",
                            chatId = "v022f", harness = HarnessState(chatId = "v022f"),
                        ),
                        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}),
                        listState = rememberChatEndListState(messages.size),
                    )
                }
            }
        }}
    }

    /** Claude / Gemini: the agent's avatar and one sentence, centred. */
    @Test fun agentEmpty() = golden(n("agent_empty")) { AgentThread(emptyList()) }

    /** The person's bubble is emerald in Jules's chat (it was his blue). */
    @Test fun agentChat() = golden(n("agent_chat")) {
        AgentThread(listOf(
            ChatMessage(fromUser = true, text = "Tu peux relire ma PR sur le paiement ?"),
            ChatMessage(fromUser = false, text = "Oui. Deux points : le montant n’est pas vérifié côté serveur, et le test du remboursement manque."),
            ChatMessage(fromUser = true, text = "Corrige les deux, merci"),
        ))
    }

    /** Hark video 2: centred avatar, name, status, then round icon tabs. */
    @Test fun agentPage() = golden(n("agent_page")) {
        com.jarves.mh.ui.myagents.AgentDetailScreen(
            com.jarves.mh.ui.myagents.AgentDetailUi(jules, "", emptyList(), running = false),
            com.jarves.mh.ui.myagents.AgentDetailActions(),
        )
    }

    /** Hark video 2 + ChatGPT: grouped Réglages, small grey capitals, Lucide icons, Apparence as a row. */
    @Test fun settings() = golden(n("settings")) {
        SettingsScreen(
            state = readyState(dark),
            onSaveProvider = { _, _ -> },
            onDiscoverModels = { _, _ -> error("unused") },
            onValidateProvider = { _, _, _ -> error("unused") },
            onSetThemeMode = {},
            onPing = {},
            onClearTerminal = {},
            getSavedApiKey = { "" },
            getSavedApiKeys = { emptyList() },
            onAddApiKey = { _, _, _ -> emptyList() },
            onActivateApiKey = { _, _ -> emptyList() },
            onRemoveApiKey = { _, _ -> emptyList() },
        )
    }

    /** Hark « Apparence »: the thread's preview, the theme's colours, the text size. */
    @Test fun appearance() = golden(n("appearance")) {
        Column(Modifier.fillMaxSize().background(com.jarves.mh.ui.settings.SettingsIosColors.groupedBackground), verticalArrangement = Arrangement.Top) {
            com.jarves.mh.ui.settings.AppearanceBubblesPreview()
            com.jarves.mh.ui.settings.SettingsGlassTitle(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.d6_st_theme))
            com.jarves.mh.ui.settings.SettingsGlassGroup { com.jarves.mh.ui.settings.ThemePreviewPicker(com.jarves.mh.ui.theme.AppThemeMode.SYSTEM, {}) }
            com.jarves.mh.ui.settings.SettingsGlassTitle(androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.d6_st_text_size))
            com.jarves.mh.ui.settings.SettingsGlassGroup { com.jarves.mh.ui.settings.TextSizeSliderRow() }
        }
    }

    /** ChatGPT « Planifiées »: Actives / En pause / Terminées. */
    @Test fun scheduled() = golden(n("scheduled")) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            com.jarves.mh.ui.myagents.AgentRoutinesSection(
                listOf(
                    AgentRoutineUi("a", "Trier les factures", ScheduleRepeat.DAILY, 8, 0, enabled = true, mailMatch = "facture"),
                    AgentRoutineUi("b", "Résumé du lundi", ScheduleRepeat.WEEKLY, 9, 0, enabled = false),
                    AgentRoutineUi("c", "Relancer le devis", ScheduleRepeat.ONCE, 10, 0, enabled = true, nextAt = null),
                ),
                AgentRoutineActions(onAdd = { _, _, _, _, _, _ -> null }), onNew = {}, segmented = true,
            )
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022fShotsFrLight : V022fShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V022fShotsFrDark : V022fShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V022fShotsArDark : V022fShots("fr_dark", true, "ar_")
