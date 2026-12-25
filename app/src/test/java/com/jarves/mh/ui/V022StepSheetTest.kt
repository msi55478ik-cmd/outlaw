package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.obsidian.ToolFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import com.jarves.mh.ui.v022.StepSummary as S

/**
 * 0.2.2 item 1 (builder #3): the plain-language steps sheet behind « A travaillé › » keeps what the step cards did —
 * an external tool by its readable name, a failed step with its reason in plain words and « Réessayer » — and adds
 * the Grok / ChatGPT details: reads faded, « verbe · objet → résultat », sub-agents and memory as one-line chips.
 */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V022StepSheetTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private fun t(tool: String, detail: String = "", output: String? = null, failed: Boolean = false, command: Boolean = false) =
        ActivityItem(title = tool, detail = detail, kind = ActivityKind.TOOL, tool = tool, output = output, failed = failed, isCommand = command)

    @Test fun anExternalToolKeepsItsReadableName() {
        val r = S.of(t("mcp__github__create_issue", "{\"title\":\"Bug\"}"))
        assertEquals(S.Kind.USED_TOOL, r.kind)
        assertEquals("GitHub", r.arg)
        assertEquals("create issue", r.sub)
        val g = S.of(t("call_mcp_tool", "{\"ServerName\":\"google_drive\",\"ToolName\":\"list_files\"}"))
        assertEquals("Google Drive", g.arg)
        assertEquals("list files", g.sub)
        assertEquals(S.Kind.USED_TOOL, S.of(t("mcp__weather_x__now")).kind)
        assertEquals("Weather x", S.of(t("mcp__weather_x__now")).arg)
    }

    @Test fun aFailedStepKeepsItsPlainReasonAndIsNeverGrouped() {
        val ok = t("Bash", "cat app/A.kt", output = "a\nb")
        val ko = t("Bash", "cat app/B.kt", output = "cat: app/B.kt: No such file or directory", failed = true)
        val rows = S.rows(listOf(ok, ko))
        assertEquals(2, rows.size)
        assertFalse(rows[0].failed)
        assertTrue(rows[1].failed)
        assertEquals(ToolFailure.Reason.NOT_FOUND, rows[1].reason)
    }

    @Test fun readsCarryTheirResultAndFade() {
        val r = S.of(t("Bash", "sed -n 1,2000p /workspace/quiet-lovelace/app/main.py", output = (1..1331).joinToString("\n") { "l$it" }))
        assertEquals(S.Kind.READ_FILE, r.kind)
        assertEquals("main.py", r.arg)
        assertEquals(1331, r.lines)
        assertTrue(S.isQuiet(r))
        assertFalse(S.isQuiet(S.of(t("Write", "app/Main.kt"))))
        assertEquals(S.Kind.READ_FILE, S.of(t("view_file", "/workspace/x/app/Main.kt")).kind)
        assertEquals(S.Kind.EDITED_FILE, S.of(t("replace_file_content", "/workspace/x/app/Main.kt")).kind)
    }

    @Test fun subAgentsAndMemoryAreOneLineChips() {
        val sub = S.of(t("Task", "Vérifier les traductions"))
        assertEquals(S.Kind.SUBAGENT, sub.kind)
        assertEquals("Vérifier les traductions", sub.arg)
        assertEquals(S.Kind.MEMORY, S.of(t("mcp__memory__create_entities", "{}")).kind)
        assertEquals(S.Kind.MEMORY, S.of(t("Write", "/workspace/x/.outlaw/memory/notes.md")).kind)
        assertTrue(S.isChip(S.Kind.SUBAGENT) && S.isChip(S.Kind.MEMORY) && !S.isChip(S.Kind.READ_FILE))
    }

    @Test fun theSheetShowsTheToolNameTheReasonAndRetry() {
        var retried = 0
        val items = listOf(
            t("mcp__github__create_issue", "{\"title\":\"Bug\"}"),
            t("Bash", "./build.sh", output = "bash: ./build.sh: Permission denied", failed = true, command = true),
            t("Bash", "sed -n 1,80p app/main.py", output = "a\nb\nc"),
        )
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.v022.WorkStepsSheet(items, "A travaillé 12 s", onRetry = { retried++ }) {} } }
        compose.onNodeWithText("GitHub").assertIsDisplayed()
        compose.onNodeWithText("create issue").assertIsDisplayed()
        compose.onNodeWithText("Accès refusé", substring = true).assertIsDisplayed()
        compose.onNodeWithText("A lu main.py · 3 lignes").assertIsDisplayed()
        compose.onNodeWithText("Réessayer").performClick()
        assertEquals(1, retried)
    }
}
