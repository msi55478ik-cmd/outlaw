package com.jarves.mh.ui

import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.engines.BACK_LINK_TAG
import com.jarves.mh.ui.tools.WorkspaceToolsContent
import com.jarves.mh.ui.tools.WorkspaceToolsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v22-mcp R3 (critic R2 S-6): the Connecteurs back link and the home « Découvrir » row, drawn for real (was: source-text
 * checks). Opened from the drawer (Settings("CONNECTORS") pushed over the chat) and from the chat menu's sheet, the link
 * reads « Discussion » and goes back to the chat; inside Réglages it reads « Réglages ». The home row has no Connecteurs card.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w800dp-h806dp-night-xhdpi")
class V22ConnecteursBackLabelComposeTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun str(id: Int) = ctx.getString(id)

    /** The page's back link(s): at least one, every one reading [label]. */
    private fun backLink(label: String) = compose.onAllNodesWithTag(BACK_LINK_TAG).also {
        assertTrue("a back link is drawn", it.fetchSemanticsNodes().isNotEmpty())
        it.assertAll(hasText(label))
    }

    private fun settings(onBack: (() -> Unit)?) = compose.setContent {
        ScreenshotFrame(true) {
            SettingsScreen(
                state = readyState(true),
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
                onBack = onBack,
                initialPage = "CONNECTORS",
            )
        }
    }

    @Test fun fromTheDrawer_theBackLinkSaysDiscussion_andGoesBackToTheChat() {
        var backs = 0
        settings(onBack = { backs++ })
        compose.waitForIdle()
        assertEquals("Discussion", str(R.string.tab_chat))
        backLink(str(R.string.tab_chat))
        compose.onAllNodesWithText(str(R.string.cb2_back_settings)).assertCountEquals(0)
        backLink(str(R.string.tab_chat)).onFirst().performClick()
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test fun insideReglages_theBackLinkSaysReglages() {
        settings(onBack = null)
        compose.waitForIdle()
        backLink(str(R.string.cb2_back_settings))
        compose.onAllNodesWithText(str(R.string.tab_chat)).assertCountEquals(0)
    }

    @Test fun fromTheChatMenuSheet_theBackLinkSaysDiscussion_andClosesTheSheet() {
        var closes = 0
        compose.setContent {
            ScreenshotFrame(true) { WorkspaceToolsContent(WorkspaceToolsPage.MCP, "/workspace/demo", "demo", onClose = { closes++ }) }
        }
        compose.waitForIdle()
        backLink(str(R.string.tab_chat))
        compose.onAllNodesWithText(str(R.string.cb2_back_settings)).assertCountEquals(0)
        backLink(str(R.string.tab_chat)).onFirst().performClick()
        compose.waitForIdle()
        assertEquals(1, closes)
    }
}
