package com.jarves.mh.ui.settings

import android.content.Context
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.ui.readyState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 2.2 (Guest 11:32 « trop de doublons »): every Réglages destination has exactly ONE entry in the settings tree, and
 * the removed doubles (« Serveurs MCP », « Améliorer le harness Outlaw », the « Apparence » shortcut, the hero as a
 * second way into « À propos ») have none. A very tall window composes the whole list at once.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h4000dp-xhdpi")
class V22SettingsSingleEntryTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()
    private fun s(id: Int) = ctx.getString(id)

    private fun entries(label: String): Int =
        compose.onAllNodes(hasClickAction() and hasText(label, substring = false)).fetchSemanticsNodes().size

    @Test fun eachDestinationHasExactlyOneEntry() {
        compose.setContent { S4Settings(readyState(), vault = com.jarves.mh.outlaw.vault.InMemorySecretVault(), onOpenMemorySkills = {}) }
        compose.waitForIdle()
        // v22-mcp (Guest 12:55, 8a9c007c): Connecteurs' one entry is the drawer, so Réglages draws none — and never two.
        assertEquals(s(R.string.cb2_connectors_title), if (com.jarves.mh.ui.connect.ConnectorsEntry.inSettings) 1 else 0, entries(s(R.string.cb2_connectors_title)))
        assertEquals(com.jarves.mh.ui.connect.ConnectorsEntry.Place.DRAWER, com.jarves.mh.ui.connect.ConnectorsEntry.PLACE)
        val once = listOf(
            R.string.mcpx_vault_title, // Coffre
            R.string.s4_approvals_row, // Autorisations
            R.string.settings_tools, // Outils de développement
            R.string.v2b2_memory_skills, // Mémoire et skills
            R.string.d6_st_linux, // Linux
            R.string.d6_st_about, // À propos
        )
        for (id in once) assertEquals(s(id), 1, entries(s(id)))
        val none = listOf(R.string.d6_mcp_title, R.string.uxv1_hub_self, R.string.uxv1_tab_agents)
        for (id in none) assertEquals(s(id), 0, entries(s(id)))
        // The hero is identity, not a button.
        assertEquals(0, compose.onAllNodes(hasClickAction() and hasText("Outlaw", substring = false)).fetchSemanticsNodes().size)
    }

    /** DUPLICATES #17 (root decision): Studio has ONE entry, the menu's « Studio »; its history opens from that sheet. */
    @Test fun studioIsOnlyInTheMenu() {
        fun src(p: String) = listOf(java.io.File("src/main/java/$p"), java.io.File("app/src/main/java/$p")).first { it.isFile }.readText()
        val settings = src("com/jarves/mh/ui/SettingsScreen.kt")
        assertEquals(false, "R.string.atelier_title" in settings)
        assertEquals(false, "AtelierHistoryRoute" in settings)
        val app = src("com/jarves/mh/ui/PocketDevApp.kt")
        assertEquals(1, Regex("AtelierHistoryRoute\\(").findAll(app).count())
        assertEquals(true, "onHistory = " in app)
        assertEquals(true, "STUDIO_HISTORY_TAG" in src("com/jarves/mh/ui/obsidian/ObsidianStudio.kt"))
    }

    /** DUPLICATES #21: the Moteurs page is one list; the active engine is marked in it, not repeated above it. */
    @Test fun theActiveEngineIsListedOnce() {
        val f = listOf(java.io.File("src/main/java/com/jarves/mh/ui/engines/EnginesScreen.kt"), java.io.File("app/src/main/java/com/jarves/mh/ui/engines/EnginesScreen.kt")).first { it.isFile }
        val src = f.readText()
        assertEquals(false, "engines_active" in src)
        assertEquals(1, Regex("EngineListRow\\(").findAll(src).count())
    }

    @Test fun memoryAndSkillsHasOneEntryWhenWired() {
        compose.setContent { S4Settings(readyState(), onOpenMemorySkills = {}) }
        compose.waitForIdle()
        assertEquals(1, entries(s(R.string.v2b2_memory_skills)))
    }

    /** beta-4 F3 (CRITIC_COPY_R2 S-R2-2): the « Linux » section held one row also titled « Linux » — said once. */
    @Test fun linuxIsNamedOnce() {
        compose.setContent { S4Settings(readyState(), onOpenMemorySkills = {}) }
        compose.waitForIdle()
        val n = compose.onAllNodes(hasText(s(R.string.d6_st_linux), substring = false, ignoreCase = true)).fetchSemanticsNodes().size
        assertEquals("« Linux » drawn $n times", 1, n)
    }
}
