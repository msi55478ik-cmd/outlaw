package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.obsidian.BENTO_TILE_TAG
import com.jarves.mh.ui.obsidian.DRAWER_NEW_CHAT_TAG
import com.jarves.mh.ui.obsidian.DRAWER_SEARCH_BUTTON_TAG
import com.jarves.mh.ui.obsidian.DRAWER_SEARCH_TAG
import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerUi
import com.jarves.mh.ui.obsidian.LOGO_TAG
import com.jarves.mh.ui.obsidian.ObsidianDrawerContent
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import com.jarves.mh.ui.poste.PosteComposer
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
 * 2.1 « finesse » (Guest 2026-10-25 15:47Z « L’interface doit être plus fine comparée à celle de ChatGPT », and his
 * ChatGPT references of 15:51Z for the home, the drawer and the settings). Layout facts, measured on the reference phone
 * (itel, 360 × 806 dp, xhdpi = 2 px per dp): a calm home (small mark, quick actions as 48 dp single-line rows low on the
 * page), one composer capsule holding the « + », the drawer's destinations as plain rows, its search behind a glyph and
 * « Nouvelle discussion » at its foot, and Réglages' rows without colour tiles, section titles in sentence case and the
 * identity centred.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class FinesseV21Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val px = 2f // xhdpi
    private fun nodes(tag: String) = compose.onAllNodes(hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNodes()
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { n -> n.config[SemanticsProperties.Text].map { it.text } }
    private fun screenHeight() = compose.onRoot().fetchSemanticsNode().size.height.toFloat()

    @Test fun homeIsACalmCanvas() {
        compose.setContent { ScreenshotFrame(true) { ObsidianIdleHero() } }
        compose.waitForIdle()
        val logo = nodes(LOGO_TAG).single().boundsInRoot
        assertTrue("the mark is small (≤ 44 dp): ${logo.width / px} dp", logo.width / px <= 44f)
        // beta-4 (Guest 2026-10-27 01:37 « Enlève »): no quick actions, no status line — the mark and the title only.
        assertFalse(texts().any { it.contains("Compile et lance") })
        val code = File(main, "java/com/jarves/mh/ui/obsidian/ObsidianHome.kt").readText()
        assertFalse("no colour tile on the home", code.contains("RowIconTile("))
        assertFalse("no halo behind the mark", code.contains("radialGlow("))
        assertFalse("no glass card on the home", code.contains("obsidianGlass("))
    }

    @Test fun composerIsOneCapsuleWithThePlusInside() {
        compose.setContent { ScreenshotFrame(true) { PosteComposer("outlaw-web", { true }) } }
        compose.waitForIdle()
        val plus = nodes(COMPOSER_PLUS_TAG).single().boundsInRoot
        val field = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
        val composer = nodes(OBSIDIAN_COMPOSER_TAG).single().boundsInRoot
        // Inside the same capsule: the field starts right after the « + » (no gap of a separate disc and its spacer).
        assertTrue("field ${field.left / px} dp starts right after « + » ${plus.right / px} dp", (field.left - plus.right) / px in -1f..4f)
        assertTrue("« + » keeps a 48 dp target", plus.width / px >= 47.5f && plus.height / px >= 47.5f)
        assertTrue("slim capsule (≤ 56 dp): ${composer.height / px}", composer.height / px <= 56f)
    }

    private val drawerUi = DrawerUi(
        groups = listOf(
            com.jarves.mh.ui.poste.RecentGroup(ChatAge.TODAY, listOf(
                com.jarves.mh.ui.poste.PosteRow(
                    missionId = "m1", projectId = "p1", title = "Panier hors ligne", status = com.jarves.mh.ui.poste.RowStatus.Stopped,
                    tone = com.jarves.mh.ui.poste.RowTone.Neutral, age = ChatAge.TODAY, projectName = "boutique", engine = "Antigravity",
                    updatedAt = 1_792_920_600_000L - 5 * 60_000L,
                ),
            )),
        ),
        proposals = 2, linuxReady = true, agentCount = 6, now = 1_792_920_600_000L,
    )

    @Test fun drawerIsPlainRowsSearchBehindAGlyphNewChatAtTheFoot() {
        compose.setContent { ScreenshotFrame(true) { ObsidianDrawerContent(drawerUi, DrawerActions()) } }
        compose.waitForIdle()
        val tiles = nodes(BENTO_TILE_TAG)
        // 2.2 (DUPLICATES #5): Moteurs and Studio — Linux lives in Réglages. 0.2.3 (Guest 12:14, x-refs/guest-1214): Studio
        // left the drawer, Moteurs stays; each remaining destination is still a plain row.
        assertEquals(1, tiles.size)
        tiles.forEach { assertTrue("destination ${it.boundsInRoot} is a plain row (48–56 dp), not a widget card", it.boundsInRoot.height / px in 47.5f..56f) }
        // ChatGPT: the chats are title-only rows; the project and the age are for TalkBack.
        assertFalse("no « il y a » line under the chat title: ${texts()}", texts().any { it.startsWith("il y a") || it.contains("boutique") })
        // The search is a glyph at the top; its field opens on a tap.
        assertTrue(nodes(DRAWER_SEARCH_TAG).isEmpty())
        compose.onNodeWithTag(DRAWER_SEARCH_BUTTON_TAG, useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertEquals(1, nodes(DRAWER_SEARCH_TAG).size)
        // 0.2.5 (Guest 11:16, refs ChatGPT / Gemini): the new-chat glyph sits at the top beside the search (V025DrawerTest).
        val newChat = nodes(DRAWER_NEW_CHAT_TAG).single().boundsInRoot
        assertTrue("new chat at the top: ${newChat.top} of ${screenHeight()}", newChat.bottom < screenHeight() * 0.15f)
        assertTrue("new chat keeps a 48 dp target", newChat.height / px >= 47.5f)
        // A slim chat row is still a 48 dp target (critic R1 M4).
        val chat = compose.onAllNodes(androidx.compose.ui.test.hasText("Panier hors ligne")).fetchSemanticsNodes().first().boundsInRoot
        assertTrue("chat row ${chat.height / px} dp ≥ 48", chat.height / px >= 47.5f)
    }

    /** Integrator steer 18:3xZ (beta2 design critic R2 S5): the slim chrome discs keep 48 dp touch targets. */
    @Test fun slimHeaderButtonsKeep48dpTouchTargets() {
        val agent = com.jarves.mh.outlaw.agents.PersonalAgent(id = "a1", name = "Jules", role = "r", mascot = com.jarves.mh.outlaw.agents.AgentMascot.JULES.name)
        compose.setContent {
            ScreenshotFrame(true) {
                androidx.compose.foundation.layout.Column {
                    com.jarves.mh.ui.obsidian.ObsidianHeader(projectName = "outlaw-web", branch = null, onMenu = {}, onPill = {}, onNew = {})
                    AgentChatHeader(agent, running = false, verb = ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {}, actions = AgentHeaderActions(onComputer = {}))
                }
            }
        }
        compose.waitForIdle()
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val menu = compose.onAllNodes(androidx.compose.ui.test.hasContentDescription(ctx.getString(com.jarves.mh.R.string.obs_open_drawer)), useUnmergedTree = true)
            .fetchSemanticsNodes().first().boundsInRoot
        val targets = mapOf(
            "≡" to menu,
            "⋯" to nodes(com.jarves.mh.ui.obsidian.HEADER_MORE_TAG).first().boundsInRoot,
            "‹" to nodes(AGENT_HEADER_BACK_TAG).single().boundsInRoot,
            "computer" to nodes(AGENT_CHAT_HEADER_TAG).single().boundsInRoot,
        )
        targets.forEach { (name, b) -> assertTrue("$name touch target ${b.width / px} × ${b.height / px} dp ≥ 48", b.width / px >= 47.5f && b.height / px >= 47.5f) }
        // The visual stays slim: the agent header's discs use the 40 dp finesse token, no 44 dp disc left.
        val header = File(main, "java/com/jarves/mh/ui/ChatPolishB2.kt").readText().substringAfter("fun AgentChatHeader(").substringBefore("internal fun verbRes")
        assertFalse("no 44 dp disc in the agent header", header.contains("size = 44.dp"))
    }

    @Test fun settingsRowsHaveThinIconsSentenceCaseTitlesAndACentredIdentity() {
        compose.setContent {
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
                )
            }
        }
        compose.waitForIdle()
        assertTrue("the grouped rows draw thin glyphs", nodes(com.jarves.mh.ui.design.ROW_THIN_ICON_TAG).isNotEmpty())
        val listCode = File(main, "java/com/jarves/mh/ui/design/Components.kt").readText()
        val tileBranch = listCode.substringAfter("icon != null && tiles ->").substringBefore("icon != null ->")
        assertFalse("no colour tile in a grouped row", tileBranch.contains("RowIconTile("))
        // Section titles in sentence case (no capitals): no text node is an all-caps French word of 4+ letters.
        val caps = texts().filter { t -> t.length >= 4 && t.any { it.isLetter() } && t == t.uppercase() && t != t.lowercase() && t.none { it.isDigit() } }
        assertTrue("no all-caps section title: $caps", caps.isEmpty())
        // Outlaw 0.1.1 final (Guest): no Outlaw logo / name at the top of Réglages any more.
        assertTrue("no « Outlaw » identity cell", compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("Outlaw"))), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }
}
