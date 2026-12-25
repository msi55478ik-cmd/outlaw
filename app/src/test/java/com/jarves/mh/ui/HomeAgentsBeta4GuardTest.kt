package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.agents.AGENTS_HUB_SELF_SWITCH_TAG
import com.jarves.mh.ui.obsidian.PROJECT_PILL_TAG
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * beta-4 F1 guard (Guest 2026-10-27 01:34–01:42, his beta-3 captures: « Enlève », « Et les phrases enlève ça »,
 * « ça fait quoi ici »). The empty home is the mark, « Que construit-on ? » and the composer « Message »: no project pill,
 * no « Linux prêt », no suggestion rows. The engine « Agents » page has one bar, no helper sentences, no info-only or
 * duplicate rows, and « Auto-amélioration » is a working switch.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class HomeAgentsBeta4GuardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }

    @Test fun theEmptyHomeIsTheMarkTheTitleAndTheComposerOnly() {
        compose.setContent { ScreenshotFrame(true) { Beta4EmptyHome() } }
        compose.waitForIdle()
        val t = texts()
        assertTrue("the title stays: $t", t.any { it.contains("Que construit-on") })
        // 0.2.0 audit A1 (Guest 31 oct. 10:47, again 1er nov. 16:20): the one centre pill is the engine's name, as in a chat.
        assertEquals("one centre pill on the home: the engine", 1, compose.onAllNodes(hasTestTag(PROJECT_PILL_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue("it names the engine: $t", t.any { it.contains("Opus 5.5") })
        listOf("Sans projet", "Linux prêt", "Linux", "Trouve ce qui casse le build", "Auto-amélioration Outlaw", "Ajouter des tests", "Demande à Outlaw").forEach { gone ->
            assertFalse("« $gone » is back on the empty home: $t", t.any { it.contains(gone) })
        }
        assertTrue("the composer's placeholder is « Message »: $t", t.contains("Message"))
    }

    @Test fun theAppsHomeDrawsNoPillAndTheBareIdleCanvas() {
        val app = File(main, "java/com/jarves/mh/ui/PocketDevApp.kt").readText()
        val home = app.substringAfter("private fun PosteRoute(").substringBefore("private fun ProjectsRoute(")
        // 0.2.0 audit A1: the pill shows only as the engine's name and opens the model sheet — never the project menu.
        assertTrue("the home's pill is the engine's", home.contains("showPill = homeModelLabel != null") && home.contains("modelLabel = homeModelLabel"))
        assertTrue("it opens the model sheet, not the project menu", home.contains("onModel = { showModelSheet = true }") && home.contains("EngineModelSheet("))
        // 0.2 item 3 added « Créer une appli »; Guest 12:14 (0.2.3, x-refs/guest-1214) took that pill away again: the idle
        // canvas takes only busy — still no project, Linux state, prompts, and no app-creation pill.
        assertTrue("the home's idle canvas takes no project, Linux state or prompts", home.contains("ObsidianIdleHero(busy = ui.running != null)"))
        val idle = File(main, "java/com/jarves/mh/ui/obsidian/ObsidianHome.kt").readText()
        listOf("obs_linux_ready", "obs_bento_linux_wait", "QuickAction", "onPrompt", "projectName").forEach { gone ->
            assertFalse("ObsidianHome.kt uses $gone again", idle.contains(gone))
        }
    }

    @Test fun theComposerPlaceholderIsMessageInEveryLocale() {
        val res = File(main, "res")
        // Critic F1 S9: the word itself, per locale, and never « … Outlaw ».
        mapOf(
            "values" to "Message", "values-fr" to "Message", "values-ar" to "رسالة", "values-es" to "Mensaje",
            "values-hi" to "संदेश", "values-ru" to "Сообщение", "values-zh" to "消息",
        ).forEach { (dir, word) ->
            val all = res.resolve(dir).listFiles { f -> f.name.endsWith(".xml") }!!.joinToString("\n") { it.readText() }
            fun v(name: String) = Regex("<string name=\"$name\"[^>]*>(.*?)</string>").find(all)?.groupValues?.get(1)
            val message = v("f22h_composer_hint")
            assertEquals("$dir: the chat's composer hint", word, message)
            assertFalse("$dir: no composer hint names Outlaw", listOf(message, v("d7_composer_hint"), v("m_verre_preview_hint")).any { it.orEmpty().contains("Outlaw") })
            assertEquals("$dir: the home/chat composer hint", message, v("d7_composer_hint"))
            assertEquals("$dir: the glass preview's composer hint", message, v("m_verre_preview_hint"))
        }
    }

    @Test fun theAgentsPageHasNoHelperSentencesNoInfoRowsAndNoDuplicates() {
        compose.setContent { ScreenshotFrame(true) { Beta4AgentsHub() } }
        compose.waitForIdle()
        val seen = mutableSetOf<String>()
        listOf("Moteurs", "Interfaces web", "Mémoire et skills", "Auto-amélioration").forEach { s ->
            compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(s))
            seen += texts()
        }
        listOf(
            "Agents spécialisés", "Explorateur", "Vérificateur", "Critique", "Travailleur", "Outils et connecteurs", "Coffre à clés",
            "Ubuntu 24.04", "Lit le projet", "Lance les vérifications", "Un second regard", "Fait une sous-tâche", "Tes clés",
            "sessions passées", "Ouvre un projet", "L’app du moteur", "les lance tout seul", "propose des changements", "harness",
            "page du moteur", "Ouvrir son interface", "Les autres moteurs sont optionnels",
        ).forEach { gone -> assertFalse("« $gone » is on the Agents page: $seen", seen.any { it.contains(gone) }) }
        // One bar: the back link is the page's own (the RouteFrame bar above it is gone from PocketDevApp's agents route).
        assertTrue(seen.contains("Retour"))
        val app = File(main, "java/com/jarves/mh/ui/PocketDevApp.kt").readText()
        val agents = app.substringAfter("agents = {").substringBefore("hermes = {")
        assertFalse("no RouteFrame/TabOrPushedFrame around the Agents page", agents.contains("TabOrPushedFrame(") || agents.contains("RouteFrame("))
    }

    @Test fun autoAmeliorationIsTheRealSwitch() {
        val writes = mutableListOf<Boolean>()
        compose.setContent { ScreenshotFrame(true) { Beta4AgentsHub(selfImproveOff = true, onSetSelfImprove = { writes += it }) } }
        compose.waitForIdle()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(AGENTS_HUB_SELF_SWITCH_TAG))
        val node = compose.onNode(hasTestTag(AGENTS_HUB_SELF_SWITCH_TAG), useUnmergedTree = true)
        val cfg = node.fetchSemanticsNode().config
        assertEquals(androidx.compose.ui.semantics.Role.Switch, cfg[SemanticsProperties.Role])
        assertEquals(androidx.compose.ui.state.ToggleableState.Off, cfg[SemanticsProperties.ToggleableState])
        node.performClick()
        assertEquals(listOf(true), writes)
        // Wired to the store the Studio's self-improvement reads: on = not off.
        val app = File(main, "java/com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue(app.contains("onSetSelfImprove = { on -> selfImprove?.setOff(!on) }"))
    }
}
