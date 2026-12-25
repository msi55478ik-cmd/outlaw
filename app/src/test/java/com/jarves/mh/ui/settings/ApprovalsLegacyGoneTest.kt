package com.jarves.mh.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * beta-4 F1 (critic S-D2, carried R2–R5): the legacy approvals page (A2, « Demander / Plan / Auto » per project with its
 * own mode picker) is unreachable: ProjectsApprovalsScreen always draws the levels page, ProjectsApprovalsUi.levels is
 * never null, and no source navigates to the A2 picker.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp")
class ApprovalsLegacyGoneTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun aBareUiStillOpensTheLevelsPage() {
        // The default ProjectsApprovalsUi (what a caller that forgets the levels passes) lands on the levels page.
        compose.setContent { PocketTheme { ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals), onBack = {}) } }
        compose.waitForIdle()
        compose.onNodeWithTag("approval-global").assertExists()
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertTrue(ctx.getString(R.string.appr_default_section).isNotBlank())
    }

    @Test fun noSourceReachesTheA2Page() {
        val screen = File(main, "java/com/jarves/mh/ui/settings/ProjectsApprovalsScreen.kt").readText()
        assertFalse("the A2 picker is back", screen.contains("ApprovalModePicker"))
        assertFalse("the A2 « Auto » confirmation is back", screen.contains("s4_auto_confirm"))
        assertFalse("a null-levels branch is back", screen.contains("ui.levels?.") || screen.contains("levels == null"))
        val models = File(main, "java/com/jarves/mh/ui/settings/SettingsModels.kt").readText()
        assertTrue("levels is never null", models.contains("val levels: ApprovalLevelsUi = ApprovalLevelsUi()"))
        val callers = main.resolve("java").walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { f -> f.readText().let { it.contains("ApprovalModePicker(") || it.contains("levels = null") } }.map { it.name }.toList()
        assertTrue("A2 entry points: $callers", callers.isEmpty())
    }

    @Test fun theA2VocabularyIsGoneFromEveryLocale() {
        // Critic F1 M2: copy that named the removed modes or sent people to a page that no longer has them.
        val res = main.resolve("res")
        val gone = listOf("v21_picker_claude_mode_hint", "s4_hooks_follows_mode", "s4_auto_confirm_title", "s4_approvals_summary_item", "uxv1_dsh_not_auto_body", "uxv1_dsh_no_project_body" /* critic F1 R3 S-R3-1 */,
            "d04_onb_point_control_body")
        res.listFiles { f -> f.name == "values" || f.name.startsWith("values-") }!!.forEach { dir ->
            val xml = dir.listFiles { f -> f.extension == "xml" }!!.joinToString("\n") { it.readText() }
            gone.forEach { key -> assertFalse("${dir.name} still has $key", xml.contains("name=\"$key\"")) }
            // values-night and the other qualifier folders carry no strings (colours, styles): nothing to read there.
            if (!xml.contains("<string name=")) return@forEach
            // Critic F1 S-R2-2: in every locale (the locale's own names for the three A2 modes, read from s4_mode_*):
            // the DSH refusal and the hooks state name none of them, and no string sends people to Approbations with a
            // list of them.
            fun v(k: String) = Regex("<string name=\"$k\"[^>]*>([^<]*)</string>").find(xml)?.groupValues?.get(1)
            val modes = listOfNotNull(v("s4_mode_demander"), v("s4_mode_plan"), v("s4_mode_auto"))
            assertEquals("${dir.name} has the three mode names", 3, modes.size)
            listOf("uxv1_dsh_not_auto_title", "d6_hooks_approval_off").forEach { k ->
                val s = v(k).orEmpty()
                assertFalse("${dir.name} $k names a removed mode: $s", modes.any { s.contains(it) })
            }
            val page = v("s4_approvals_page_title")!!
            Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>").findAll(xml).filter { !it.groupValues[1].startsWith("s4_mode_") }.forEach { m ->
                val s = m.groupValues[2]
                assertFalse("${dir.name} ${m.groupValues[1]} lists the A2 modes beside $page: $s", page in s && modes.count { s.contains(it) } >= 2)
            }
        }
        val src = main.resolve("java").walkTopDown().filter { it.isFile && it.extension == "kt" }.joinToString("\n") { it.readText() }
        gone.forEach { key -> assertFalse("source still reads $key", src.contains("R.string.$key")) }
    }
}
