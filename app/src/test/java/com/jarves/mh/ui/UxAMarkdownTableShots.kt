package com.jarves.mh.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Test
import org.robolectric.annotation.Config

private const val UXA_TABLE_ANSWER = "Les trois moteurs, côte à côte :\n\n" +
    "| Moteur | Prix / mois | Hors ligne | Remarque |\n" +
    "|:---|---:|:---:|:---|\n" +
    "| Claude Code | 20 € | non | le plus solide pour un gros projet Android |\n" +
    "| Codex | 20 € | non | `--full-auto` reste désactivé |\n" +
    "| DeepSeek Harness | 0 € | **oui** | expérimental |\n\n" +
    "Je te conseille Claude Code pour commencer."

/** UX-A goldens: a table in a chat answer (before UX-A it rendered as raw pipe text). */
abstract class UxAMarkdownTableShots(private val prefix: String, private val dark: Boolean, private val variant: String = "") : ScreenshotBase() {
    @Test fun table() {
        if (variant.isNotEmpty()) return // the bare MarkdownText golden stays fr light / fr dark
        shot("${prefix}_uxa_table", dark) {
            MarkdownText(markdown = UXA_TABLE_ANSWER, modifier = Modifier.fillMaxWidth().padding(16.dp))
        }
    }

    /** DRFIX2 (DR-UXA MUST 5): the same answer inside the real chat screen (bubble, inset, composer). */
    @Test fun tableInChat() = shot("${prefix}_uxa${variant}_table_chat", dark) {
        ChatTab(
            state = ChatTabState(
                messages = listOf(
                    ChatMessage(fromUser = true, text = "Compare les trois moteurs en un tableau."),
                    ChatMessage(fromUser = false, text = UXA_TABLE_ANSWER),
                ),
                agentKind = AgentKind.CLAUDE_CODE,
                projectName = "boutique",
                composerModel = ComposerModel(label = "Claude Sonnet", effortLabel = "Élevé", mode = AgyMode.AUTO),
                chatId = "uxa-table",
            ),
            actions = ChatTabActions(retry = {}, openModelSheet = {}),
            listState = rememberLazyListState(),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAMarkdownTableShotsFrLight : UxAMarkdownTableShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class UxAMarkdownTableShotsFrDark : UxAMarkdownTableShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class UxAMarkdownTableShotsFont150 : UxAMarkdownTableShots("fr_light", false, "_font150")

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class UxAMarkdownTableShotsAr : UxAMarkdownTableShots("fr_light", false, "_ar")
