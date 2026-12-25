package com.jarves.mh.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextOverflow
import com.jarves.mh.ui.design.ellipsisIsIntended

/**
 * 0.4 D8: the accessibility audit itself. The screens are audited inside every audited screenshot
 * ([A11yAudit.AUDITED], run by ScreenshotBase.shot on all 8 prefixes); this class proves the walker catches what
 * it claims to and lets the kit's own controls through.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class A11yAuditTest {
    // B0: the v2 rule (StandardTestDispatcher) changes timing; migrating is test work, not a mechanical bump.
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun flagsIconButtonWithoutLabel() {
        compose.setContent { ScreenshotFrame(false) { Column { IconButton(onClick = {}) { Icon(Icons.Default.Close, null) } } } }
        val v = A11yAudit.violations(compose, requireHeading = false)
        assertEquals(listOf("no label"), v.map { it.substringBefore(":") })
    }

    @Test fun flagsSmallTarget() {
        compose.setContent { ScreenshotFrame(false) { Column { Box(Modifier.size(width = 120.dp, height = 24.dp).clickable {}) { Text("Lien") } } } }
        val v = A11yAudit.violations(compose, requireHeading = false)
        assertTrue(v.toString(), v.filterNot { it.startsWith("cut text") }.single().startsWith("small target 120x24 dp"))
    }

    @Test fun flagsScreenWithoutHeading() {
        compose.setContent { ScreenshotFrame(false) { Text("Pas de titre") } }
        assertEquals(listOf("no heading on screen"), A11yAudit.violations(compose))
    }

    @Test fun kitControlsPass() {
        compose.setContent {
            ScreenshotFrame(false) {
                Column {
                    Text("Réglages", Modifier.semantics { heading() })
                    // Material's 40 dp IconButton sits in a 48 dp interactive box: it passes with a label.
                    IconButton(onClick = {}) { Icon(Icons.Default.Close, "Fermer") }
                    com.jarves.mh.ui.design.PrimaryButton("Mettre à jour", onClick = {})
                    com.jarves.mh.ui.design.ListRow(title = "Linux", value = "Ubuntu 24.04", onClick = {})
                    com.jarves.mh.ui.design.SegmentedChoice(listOf("Clair", "Sombre"), "Clair", { it }, {})
                }
            }
        }
        assertEquals(emptyList<String>(), A11yAudit.violations(compose))
    }

    /** FD4: a Text cut by an ellipsis, or clipped past its box, is a violation; a marked file name on one line is not. */
    @Test fun flagsCutText() {
        compose.setContent {
            ScreenshotFrame(false) {
                // A Box first: the frame's Surface passes its min width down, which would widen a plain width(120.dp).
                Box { Column(Modifier.width(120.dp)) {
                    Text("Abonnement Claude Pro ou Max", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("npm install @wave/checkout-sdk --save", maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                    Text("components/ThemeToggle.tsx", Modifier.ellipsisIsIntended(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Court")
                } }
            }
        }
        val v = A11yAudit.truncations(compose)
        val all = compose.onAllNodes(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        assertEquals("$v / ${all.size} text nodes", 2, v.size)
        assertTrue(v.toString(), v[0].contains("ellipsized") && v[0].contains("Abonnement"))
        assertTrue(v.toString(), v[1].contains("npm install"))
    }

    @Test fun auditCoversTheBriefScreens() {
        val needed = listOf(
            "screen_projects", "screen_chat", "chat_running", "fl2_stop_unreachable", "fl1_diff_pending", "d6_approval_command",
            "drawer_default", "model_sheet", "screen_settings", "d5_files", "d5_terminal", "d6_git_dirty", "d5_onb_language",
        )
        assertEquals(emptyList<String>(), needed - A11yAudit.AUDITED.toSet())
    }
}
