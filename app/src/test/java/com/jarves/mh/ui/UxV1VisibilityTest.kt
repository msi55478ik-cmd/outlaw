package com.jarves.mh.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcp
import com.jarves.mh.outlaw.tool.builtin.BuiltinMcpSettings
import com.jarves.mh.runtime.DshWebFailure
import com.jarves.mh.runtime.DshWebServer
import com.jarves.mh.ui.agents.AGENTS_HUB_TAG
import com.jarves.mh.ui.agents.AgentsHubScreen
import com.jarves.mh.ui.agents.AgentsHubUi
import com.jarves.mh.ui.engines.EngineDownloads
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EngineInputs
import com.jarves.mh.ui.engines.buildEngineRows
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.poste.PosteUiState
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.theme.PocketTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * UXV1 (Guest, 2026-10-23: « rien n'a changé, je ne vois pas les fonctionnalités »): what 1.3.1 hid is now on screen.
 * Red on a617b11d: Réglages said « Aucun serveur » with 8 built-in MCP servers on (P-UXV1-1), there was no Agents tab,
 * no « Découvrir » row, no download size/time before installing an engine, and no way to open DeepSeek Harness's own UI.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxV1VisibilityTest {
    @Suppress("DEPRECATION")
    @get:Rule val rule = createComposeRule()

    private fun main(p: String) = File(listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }, p)

    @Test fun builtInsAreOnByDefaultAndCountedFromTheSameFileAsTheAgent() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        File(ctx.filesDir, "outlaw/mcp_builtin.json").delete()
        assertTrue(BuiltinMcpSettings.countOn(ctx) in 1..BuiltinMcp.ids.size)
        // v22-mcp (Guest 11:24 « Il se répète encore »): Réglages has no « Serveurs MCP » row any more — the built-ins
        // are always on (no page) and Connecteurs is the one entry point; the old page lands on Connecteurs.
        val settings = main("java/com/jarves/mh/ui/SettingsScreen.kt").readText()
        assertFalse(settings.contains("page = SettingsPage.MCP"))
        assertTrue(settings.contains("SettingsPage.CONNECTORS, SettingsPage.MCP ->"))
    }

    @Test fun engineDownloadsAreKnownBeforeInstalling() {
        assertNull(EngineDownloads.bytes(EngineId.OUTLAW))
        assertEquals(60, EngineDownloads.megabytes(EngineDownloads.bytes(EngineId.OPENCODE)!!))
        assertEquals(2, EngineDownloads.minutesOn4g(EngineDownloads.bytes(EngineId.OPENCODE)!!))
        EngineId.entries.filter { it != EngineId.OUTLAW }.forEach { id ->
            val b = EngineDownloads.bytes(id)
            if (b != null) assertTrue("$id size", b > 1_000_000L)
        }
        assertEquals(1, EngineDownloads.minutesOn4g(EngineDownloads.bytes(EngineId.DEEPSEEK)!!))
    }

    @Test fun agentsHubShowsEnginesInterfacesMemoryAndSelfImprovement() {
        // Hosted the way the app hosts it (a full-size surface). r1–r3e ran out of heap here: scroll-to-node brought the lower
        // rows into view by a few px and the large title's snap took the list back to the top, so it scrolled again forever.
        // The snap now answers only a drag (LargeTitleScaffold; UxALargeTitleShortListRedTest).
        rule.setContent {
            ScreenshotFrame(dark = true) {
                AgentsHubScreen(AgentsHubUi(engines = buildEngineRows(EngineInputs(state = AppUiState())), selfImproveOff = false))
            }
        }
        rule.onNodeWithTag(AGENTS_HUB_TAG).assertExists()
        // beta-4: « Agents spécialisés » (info-only) and « Outils et connecteurs » (Réglages' Coffre / Linux) are gone.
        listOf("Moteurs", "Interfaces web", "Mémoire et skills", "Auto-amélioration").forEach { t ->
            rule.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasText(t))
            rule.onNodeWithText(t).assertExists()
        }
    }

    /** Outlaw 0.1.1 final (Guest): the home has no « Découvrir » row any more — not in the code, not in the strings. */
    @Test fun homeHasNoDiscoverRow() {
        rule.setContent { PocketTheme { PosteScreen(state = PosteUiState(), actions = PosteActions()) } }
        rule.onNodeWithText("Découvrir").assertDoesNotExist()
        assertFalse(main("java/com/jarves/mh/ui/PocketDevApp.kt").readText().contains("posteDiscover("))
        assertFalse(File(main("java/com/jarves/mh/ui/poste"), "PosteDiscover.kt").exists())
        assertFalse(main("res/values-fr/strings.xml").readText().contains("uxv1_discover_title"))
    }

    /** beta-4 F3 (AUDIT B #2): « Code source » opened a zip that was never published (404); the row is gone. */
    @Test fun noSourceRowToA404() {
        val settings = main("java/com/jarves/mh/ui/SettingsScreen.kt").readText()
        assertFalse(settings.contains("R.string.d6_st_source)"))
        assertFalse(settings.contains("-source.zip"))
    }

    /** UXV1: the runtime download shows a measured speed and time left, never before 2 s of samples. */
    @Test fun downloadRateIsMeasuredNotGuessed() {
        val r = com.jarves.mh.ui.firstrun.TransferRate()
        r.sample(0L, 0L)
        assertNull(r.bytesPerSecond())
        r.sample(500_000L, 1_000L)
        assertNull("1 s of samples is not enough", r.bytesPerSecond())
        r.sample(1_000_000L, 2_000L)
        assertEquals(500_000L, r.bytesPerSecond())
        val ui = com.jarves.mh.ui.firstrun.RuntimeDownloadUi(com.jarves.mh.ui.firstrun.DownloadPhase.DOWNLOADING, 1_000_000L, 61_000_000L, 0.01f, 500_000L)
        assertEquals(120L, ui.secondsLeft)
        r.sample(10L, 3_000L) // restart: the counter went back
        assertNull(r.bytesPerSecond())
    }

    /** AUDIT_GAPS G17: a half-typed brief on the chat-first home is on disk (it survives the process being killed). */
    @Test fun homeBriefDraftIsKeptOnDisk() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = com.jarves.mh.session.RestoreStore(ctx)
        store.saveDraft(com.jarves.mh.ui.poste.POSTE_DRAFT_KEY, "")
        rule.setContent { PocketTheme { com.jarves.mh.ui.poste.PosteComposer(projectName = null, onSend = { true }) } }
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("Corrige le bug du menu")
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals("Corrige le bug du menu", store.draft(com.jarves.mh.ui.poste.POSTE_DRAFT_KEY))
    }

    /** UXV1: the Linux download screen says speed + time left and can be stopped. */
    @Test fun runtimeDownloadShowsSpeedTimeLeftAndStop() {
        var stopped = false
        val ui = com.jarves.mh.ui.firstrun.RuntimeDownloadUi(com.jarves.mh.ui.firstrun.DownloadPhase.DOWNLOADING, 88_000_000L, 212_000_000L, 0.4f, 1_200_000L)
        rule.setContent { PocketTheme { com.jarves.mh.ui.firstrun.FirstRunRuntimeStep(ui, 212_000_000L, {}, onStop = { stopped = true }) } }
        rule.onNodeWithTag(com.jarves.mh.ui.firstrun.DOWNLOAD_RATE_TAG).assertExists()
        rule.onNodeWithText("~2\u00a0min restantes", substring = true).assertExists()
        rule.onNodeWithText("Arrêter le téléchargement").performClick()
        assertTrue(stopped)
    }

    @Test fun dshWebOpensOnlyInstalledInAnAutoProjectAndNeverLogsTheToken() {
        // F5 (beta 4): gated on the approval level — Libre (the old Auto's meaning) opens it, every other level refuses.
        assertEquals(DshWebFailure.NOT_INSTALLED, DshWebServer.refusal(false, "p", com.jarves.mh.hooks.ApprovalLevel.LIBRE))
        assertEquals(DshWebFailure.NO_PROJECT, DshWebServer.refusal(true, null, null))
        com.jarves.mh.hooks.ApprovalLevel.entries.filter { it != com.jarves.mh.hooks.ApprovalLevel.LIBRE }.forEach { l ->
            assertEquals("« $l » must refuse (never auto-approve)", DshWebFailure.NOT_AUTO, DshWebServer.refusal(true, "p", l))
        }
        assertNull(DshWebServer.refusal(true, "p", com.jarves.mh.hooks.ApprovalLevel.LIBRE))
        assertEquals("http://127.0.0.1:4100/?token=abc", DshWebServer.parseUrlLine("dsh web: http://127.0.0.1:4100/?token=abc", 4100))
        assertNull("another port", DshWebServer.parseUrlLine("dsh web: http://127.0.0.1:9999/?token=abc", 4100))
        assertNull("not loopback", DshWebServer.parseUrlLine("dsh web: http://192.168.1.4:4100/?token=abc", 4100))
        assertFalse(DshWebServer.masked("dsh web: http://127.0.0.1:4100/?token=s3cr3t&x=1").contains("s3cr3t"))
        val src = main("java/com/jarves/mh/runtime/DshWebServer.kt").readText()
        assertFalse("the web UI must not force auto-approve", src.lines().any { "DSH_PERMISSION_MODE\" to" in it })
        assertFalse("no log line may carry the URL", Regex("""Log\.[a-z]\([^)]*url""", RegexOption.IGNORE_CASE).containsMatchIn(src))
    }
}
