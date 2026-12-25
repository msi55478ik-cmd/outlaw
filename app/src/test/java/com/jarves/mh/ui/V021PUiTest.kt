package com.jarves.mh.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.TaskSchedule
import com.jarves.mh.ui.connect.CONNECT_SEARCH_TAG
import com.jarves.mh.ui.v021.V021PluginFences
import com.jarves.mh.ui.v021.plugins.AUTOMATION_CANCEL_TAG
import com.jarves.mh.ui.v021.plugins.AUTOMATION_CREATE_TAG
import com.jarves.mh.ui.v021.plugins.AUTOMATION_EDIT_TAG
import com.jarves.mh.ui.v021.plugins.AUTOMATION_RUN_TAG
import com.jarves.mh.ui.v021.plugins.AutomationCard
import com.jarves.mh.ui.v021.plugins.AutomationDraft
import com.jarves.mh.ui.v021.plugins.AutomationHost
import com.jarves.mh.ui.v021.plugins.AutomationResult
import com.jarves.mh.ui.v021.plugins.LocalV021PluginHost
import com.jarves.mh.ui.v021.plugins.PLUGIN_PAGE_ADD_TAG
import com.jarves.mh.ui.v021.plugins.PLUGIN_TAB_ACCOUNTS_TAG
import com.jarves.mh.ui.v021.plugins.PROPOSAL_ADD_TAG
import com.jarves.mh.ui.v021.plugins.PROPOSAL_LATER_TAG
import com.jarves.mh.ui.v021.plugins.Plugin
import com.jarves.mh.ui.v021.plugins.PluginCatalog
import com.jarves.mh.ui.v021.plugins.PluginPage
import com.jarves.mh.ui.v021.plugins.PluginProposal
import com.jarves.mh.ui.v021.plugins.PluginProposalCard
import com.jarves.mh.ui.v021.plugins.PluginStatus
import com.jarves.mh.ui.v021.plugins.PluginsScreen
import com.jarves.mh.ui.v021.plugins.V021PluginHost
import com.jarves.mh.ui.v021.plugins.pluginAddTag
import com.jarves.mh.ui.v021.plugins.pluginPromptTag
import com.jarves.mh.ui.v021.plugins.pluginRowTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.1 lane P: the Plugins screen, a plugin's page, and the two in-thread cards, by what the person taps. */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021PUiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun theCatalogueAddsOpensAndSearches() {
        val added = mutableListOf<String>()
        val opened = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                PluginsScreen(PluginCatalog.load(LocalContext.current), SHOT_STATUS, onOpen = { opened += it.id }, onAdd = { added += it.id }, onBack = {}, backLabel = "Discussion")
            }
        }
        compose.onNodeWithText("À la une").assertIsDisplayed()
        compose.onNodeWithTag(pluginAddTag("linear")).assertIsDisplayed().performClick()
        assertEquals(listOf("linear"), added)
        compose.onNodeWithTag(pluginRowTag("notion")).assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Ajouté"), useUnmergedTree = true)[0].assertIsDisplayed()
        compose.onNodeWithTag(pluginRowTag("linear")).performClick()
        assertEquals(listOf("linear"), opened)
        compose.onNodeWithTag(CONNECT_SEARCH_TAG).performTextInput("deploiement")
        compose.onNodeWithTag(pluginRowTag("netlify")).assertIsDisplayed()
        compose.onNodeWithTag(pluginRowTag("linear")).assertDoesNotExist()
    }

    @Test fun aPluginPageOffersItsExampleRequestsAndItsAccount() {
        val prompts = mutableListOf<String>()
        var adds = 0
        var disconnects = 0
        var plugin: Plugin? = null
        var status by androidx.compose.runtime.mutableStateOf(PluginStatus.AVAILABLE)
        compose.setContent {
            ScreenshotFrame(false) {
                val p = PluginCatalog.byId(PluginCatalog.load(LocalContext.current), "linear")!!.also { plugin = it }
                PluginPage(p, status, onAdd = { adds++ }, onEnable = {}, onDisable = {}, onRemove = { disconnects++ }, onReconnect = {}, onPrompt = { prompts += it }, onSite = {}, onBack = {}, backLabel = "Plugins")
            }
        }
        compose.onNodeWithText("Par Linear").assertIsDisplayed()
        compose.onNodeWithTag(PLUGIN_PAGE_ADD_TAG).performClick()
        assertEquals(1, adds)
        status = PluginStatus.ACTIVE
        compose.onNodeWithTag(PLUGIN_TAB_ACCOUNTS_TAG).performClick()
        compose.onNodeWithText("Connecté").assertIsDisplayed()
        compose.onNodeWithText("Déconnecter").performClick()
        compose.onNodeWithText("À propos").performClick()
        compose.onNodeWithTag(pluginPromptTag(0)).performScrollTo().performClick()
        assertEquals(listOf(plugin!!.prompts[0]), prompts)
        assertEquals(1, disconnects)
    }

    @Test fun theAgentsProposalAddsOnlyOnTheTapAndCanWait() {
        val added = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                val host = V021PluginHost(PluginCatalog.load(LocalContext.current), { PluginStatus.AVAILABLE }, add = { added += it.id }, open = null)
                CompositionLocalProvider(LocalV021PluginHost provides host) {
                    androidx.compose.foundation.layout.Column {
                        V021PluginFences.Render("outlaw-plugin", """{"id":"linear","why":"Pour lire tes tickets."}""", "m1:0")
                        V021PluginFences.Render("outlaw-plugin", """{"id":"notion","why":"Tes notes sont là."}""", "m1:1")
                    }
                }
            }
        }
        compose.onNodeWithText("Linear aiderait pour ça").assertIsDisplayed()
        assertTrue("nothing added by the agent itself", added.isEmpty())
        compose.onAllNodes(androidx.compose.ui.test.hasTestTag(PROPOSAL_ADD_TAG))[0].performClick()
        assertEquals(listOf("linear"), added)
        compose.onAllNodes(androidx.compose.ui.test.hasTestTag(PROPOSAL_LATER_TAG))[1].performClick()
        compose.onNodeWithText("Notion\u00a0: pas maintenant").assertIsDisplayed()
    }

    @Test fun withoutTheChatsHostTheCardHasNoButton() {
        compose.setContent { ScreenshotFrame(false) { PluginProposalCard(PluginProposal("linear", "Pour lire tes tickets."), "m", null) } }
        compose.onNodeWithText("Linear aiderait pour ça").assertIsDisplayed()
        compose.onNodeWithTag(PROPOSAL_ADD_TAG).assertDoesNotExist()
    }

    @Test fun anAutomationIsCreatedOnlyOnCreerThenRunsNow() {
        var created by androidx.compose.runtime.mutableStateOf<TaskSchedule?>(null)
        var creates = 0
        var runs = 0
        compose.setContent {
            ScreenshotFrame(false) {
                val host = AutomationHost(
                    find = { o -> created?.takeIf { it.origin == o } },
                    create = { d, o ->
                        creates++
                        TaskSchedule("s1", "p", "c", d.title, d.prompt, ProjectApprovalMode.DEMANDER, d.hour, d.minute, d.repeat, origin = o)
                            .also { created = it }.let { AutomationResult.Created(it) }
                    },
                    runNow = { runs++; true }, edit = null, engineLabel = "Antigravity",
                )
                AutomationCard(AutomationDraft("Résumé des PR", "Résume mes PR ouvertes", ScheduleRepeat.DAILY, 8, 0), "m1:0", host)
            }
        }
        compose.onNodeWithText("Nouvelle automatisation").assertIsDisplayed()
        compose.onNodeWithText("Chaque jour à 08:00").assertIsDisplayed()
        compose.onNodeWithText("Sur Antigravity").assertIsDisplayed()
        assertEquals(0, creates)
        compose.onNodeWithTag(AUTOMATION_CREATE_TAG).performClick()
        compose.waitForIdle()
        assertEquals(1, creates)
        compose.onNodeWithText("Automatisation créée").assertIsDisplayed()
        compose.onNodeWithTag(AUTOMATION_EDIT_TAG).assertDoesNotExist()
        compose.onNodeWithTag(AUTOMATION_RUN_TAG).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(1, runs)
        compose.onNodeWithText("Lancée").assertIsDisplayed()
    }

    @Test fun annulerCreatesNothing() {
        var creates = 0
        compose.setContent {
            ScreenshotFrame(false) {
                AutomationCard(
                    AutomationDraft("Tests", "Lance les tests", ScheduleRepeat.WEEKLY, 9, 15, 1), "m2:0",
                    AutomationHost({ null }, { _, _ -> creates++; AutomationResult.Failed }, { false }, edit = {}, engineLabel = null),
                )
            }
        }
        compose.onNodeWithText("Chaque lundi à 09:15").assertIsDisplayed()
        compose.onNodeWithTag(AUTOMATION_CANCEL_TAG).performClick()
        compose.onNodeWithText("Automatisation non créée").assertIsDisplayed()
        assertEquals(0, creates)
    }
}
