package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.runtime.acp.AcpEngineGemini
import com.jarves.mh.ui.engines.AcpKeyCard
import com.jarves.mh.ui.engines.GEMINI_MODEL_PICKER_TAG
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * v22-gem: Gemini CLI's engine card (Coffre key + the CLI's own model list) and a Gemini chat turn. The turn's tool rows
 * carry the titles Gemini CLI 0.65.0 sent in the captured ACP run (fixtures under resources/gemini/).
 */
abstract class GeminiEngineShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun tr(fr: String, en: String, ar: String) = when (java.util.Locale.getDefault().language) { "ar" -> ar; "en" -> en; else -> fr }

    @Test fun engineCardWithModelPicker() {
        val n = "${prefix}_gemini_engine_card"
        shot(n, dark) {
            Box(Modifier.padding(16.dp)) {
                AcpKeyCard(AgentKind.GEMINI_CLI, AcpAuthActions(geminiModel = "gemini-3-flash-preview"))
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
        val rows = compose.onNodeWithTag(GEMINI_MODEL_PICKER_TAG, useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(rows.size.height > 0)
        AcpEngineGemini.MODELS.filter { it != AcpEngineGemini.AUTO_MODEL }.forEach { id ->
            assertTrue(id, compose.onAllNodes(androidx.compose.ui.test.hasText(id), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        }
        // Critic R1 N4/M2: « auto » shows as a word, and the card carries no helper sentence or version.
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText(AcpEngineGemini.AUTO_MODEL), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText(AcpEngineGemini.VERSION, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    @Test fun geminiChatTurn() {
        val n = "${prefix}_gemini_chat_turn"
        val messages = listOf(
            ChatMessage(fromUser = true, text = tr("Liste les fichiers du projet et lis le README.", "List the project files and read the README.", "اعرض ملفات المشروع واقرأ README.")),
            ChatMessage(
                fromUser = false,
                text = tr("Le projet contient trois fichiers ; le README décrit la page panier.", "The project has three files; the README describes the cart page.", "يحتوي المشروع على ثلاثة ملفات، ويصف README صفحة السلة."),
                thinking = "**Listing files**\nI will list the directory, then read README.md.",
                workedMillis = 4_000,
                workItems = listOf(
                    ActivityItem("list_directory", ".", kind = ActivityKind.TOOL, tool = "list_directory"),
                    ActivityItem("read_file", "README.md", kind = ActivityKind.TOOL, tool = "read_file"),
                ),
            ),
        )
        shot(n, dark) {
            WorkspaceScreen(
                state = workspaceState().copy(
                    agentKind = AgentKind.GEMINI_CLI,
                    themeMode = if (dark) com.jarves.mh.ui.theme.AppThemeMode.DARK else com.jarves.mh.ui.theme.AppThemeMode.LIGHT,
                ).withChat { copy(messages = messages) },
            )
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class GeminiEngineShotsFrLight : GeminiEngineShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class GeminiEngineShotsFrDark : GeminiEngineShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class GeminiEngineShotsArLight : GeminiEngineShots("ar_light", false)

/** CRITIC_COPY MUST-1: the key card and the turn at 150 % text too (« Enregistrer la clé », the model rows, the size). */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class GeminiEngineShotsFrFont150 : GeminiEngineShots("fr_light_font150", false)
