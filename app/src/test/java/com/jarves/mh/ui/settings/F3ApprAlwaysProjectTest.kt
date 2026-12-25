package com.jarves.mh.ui.settings

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * beta-4 F3 (r2 goldens, held back as a bug): « Toujours autorisé » lists the rules of EVERY project, so each row must say
 * which project it applies to. The v22-copy merge (52422581) dropped the row's project subtitle with the other
 * subtitles; the project is a live value, not a helper line, so it comes back as the row's value.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h2400dp-xhdpi")
class F3ApprAlwaysProjectTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()

    private val levels = ApprovalLevelsUi(
        global = ApprovalLevel.AUTO,
        choices = mapOf("p1" to ApprovalChoice.AUTO),
        followsDefault = setOf("p1"),
        always = listOf(
            AlwaysRuleRow("boutique-abidjan", "boutique-abidjan", "npm test", family = "npm"),
            AlwaysRuleRow("notes", "notes", "rsync -av dist/ me@nas:/srv/www/"),
        ),
    )

    private fun inRow(tag: String, text: String) =
        compose.onAllNodes(hasText(text, substring = true) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true).fetchSemanticsNodes().size

    @Test fun eachAlwaysRuleNamesItsProject() {
        compose.setContent { ScreenshotFrame(false) { ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals.take(3), levels = levels), onBack = {}) } }
        compose.waitForIdle()
        assertEquals("the npm rule says boutique-abidjan", 1, inRow("approval-always-boutique-abidjan-0", "boutique-abidjan"))
        assertEquals("the rsync rule says notes", 1, inRow("approval-always-notes-1", "notes"))
        // …and only its own project.
        assertEquals(0, inRow("approval-always-notes-1", "boutique-abidjan"))
    }
}
