package com.jarves.mh.ui.connect

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertAll
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.SettingsScreen
import com.jarves.mh.ui.engines.BACK_LINK_TAG
import com.jarves.mh.ui.readyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v22-mcp R4 (critic R3 S-1): the agent page's « Boîte mail » row opens Connecteurs FROM that agent (not the chat's door),
 * and Connecteurs opened that way names the page back returns to: the agent's name (« Agents » when unknown), never
 * « Discussion » or « Réglages ». The drawer/chat path keeps « Discussion » (V22ConnecteursBackLabelComposeTest).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w800dp-h806dp-night-xhdpi")
class V22ConnecteursFromAgentComposeTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val ctx get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun str(id: Int) = ctx.getString(id)

    private fun backLinks(label: String) = compose.onAllNodesWithTag(BACK_LINK_TAG).also {
        assertTrue("a back link is drawn", it.fetchSemanticsNodes().isNotEmpty())
        it.assertAll(hasText(label))
    }

    private fun connecteurs(fromAgent: String?, connector: String? = null, onBack: () -> Unit) = compose.setContent {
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
                connectorsFromAgent = fromAgent,
                connectorsInitial = connector,
            )
        }
    }

    /** F2 (critic R4 N-5): the tapped connector (« Associer » on a chat card) opens on its own page, not the list. */
    @Test fun openedForOneConnector_itsOwnPageShows() {
        connecteurs(null, connector = com.jarves.mh.outlaw.connect.ConnectorId.NOTION.name) {}
        compose.waitForIdle()
        assertTrue("its page (Connecter), not the catalog", compose.onAllNodesWithTag("connector_connect").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun theAgentPagesMailRow_opensConnecteursFromThatAgent_notThroughTheChatsDoor() {
        val fromAgent = ArrayList<String>()
        var chatDoor = 0
        compose.setContent {
            ScreenshotFrame(true) {
                CompositionLocalProvider(
                    LocalOpenConnectors provides { _ -> chatDoor++ },
                    LocalOpenConnectorsFromAgent provides { name -> fromAgent += name },
                ) { AgentMailboxSection("agent-lea", preview = AgentMailboxUi(), agentName = "Léa") }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("agent_mail_connect").performClick()
        compose.waitForIdle()
        // F2 (critic R4 N-1): the page passes the name it shows, no second read of the agent store
        assertEquals(listOf("Léa"), fromAgent)
        assertEquals("the chat's door (« Discussion ») is not used from the agent page", 0, chatDoor)
    }

    @Test fun openedFromTheAgentPage_theBackLinkNamesTheAgent_andGoesBack() {
        var backs = 0
        connecteurs("Léa") { backs++ }
        compose.waitForIdle()
        backLinks("Léa")
        compose.onAllNodesWithText(str(R.string.tab_chat)).assertCountEquals(0)
        compose.onAllNodesWithText(str(R.string.cb2_back_settings)).assertCountEquals(0)
        backLinks("Léa").onFirst().performClick()
        compose.waitForIdle()
        assertEquals(1, backs)
    }

    @Test fun openedFromAnAgentWithNoName_theBackLinkReadsAgents() {
        connecteurs("") {}
        compose.waitForIdle()
        assertEquals("Agents", str(R.string.v2_agents_title))
        backLinks(str(R.string.v2_agents_title))
        compose.onAllNodesWithText(str(R.string.tab_chat)).assertCountEquals(0)
    }

    @Test fun fromTheDrawer_itStillReadsDiscussion() {
        connecteurs(null) {}
        compose.waitForIdle()
        backLinks(str(R.string.tab_chat))
    }
}
