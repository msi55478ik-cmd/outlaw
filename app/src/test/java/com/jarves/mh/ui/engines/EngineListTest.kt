package com.jarves.mh.ui.engines

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyAccountBlock
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.runtime.AgyPin
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.ui.AcpAuthUiState
import com.jarves.mh.ui.AgyKeyUi
import com.jarves.mh.ui.AppUiState
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Lane S1 « Moteurs »: the one engine list, every row's state read from fakes of the real controllers' state. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class EngineListTest {
    private fun key(alias: String, status: KeyStatus) = ProviderKey(alias, ProviderId.GEMINI, "Perso", "1234", ProviderId.GEMINI.defaultBaseUrl, status)
    private fun rows(inputs: EngineInputs) = buildEngineRows(inputs).associateBy { it.id }

    @Test fun allElevenEnginesInScreenOrder() {
        val list = buildEngineRows(EngineInputs(AppUiState()))
        assertEquals(
            listOf(
                EngineId.OUTLAW, EngineId.ANTIGRAVITY, EngineId.CLAUDE_CODE, EngineId.DEEPSEEK, EngineId.OPENCODE, EngineId.CURSOR, EngineId.COPILOT,
                // v2e: the two engines Guest asked for, « expérimental ».
                EngineId.HERMES, EngineId.OPENCLAW,
                // v22-gem (merged in beta 4, cf3809fb): Gemini CLI, « expérimental » too.
                EngineId.GEMINI_CLI,
                // 0.2.1 (Guest « ajoute codex »).
                EngineId.CODEX,
            ),
            list.map { it.id },
        )
        assertEquals(listOf("Outlaw", "Antigravity", "Claude Code", "DeepSeek", "OpenCode", "Cursor", "Copilot", "Hermes Agent", "OpenClaw", "Gemini CLI", "Codex"), list.map { it.id.brand })
        assertTrue(list.filter { it.id == EngineId.HERMES || it.id == EngineId.OPENCLAW || it.id == EngineId.GEMINI_CLI }.all { it.preview && !it.installed })
        // Every chat engine of the app has its row (nothing hidden, nothing invented).
        assertEquals(AgentKind.entries.toSet(), list.mapNotNull { it.id.agent }.toSet())
    }

    @Test fun nothingInstalledNothingConnectedButOutlawIsBuiltIn() {
        val r = rows(EngineInputs(AppUiState(agentKind = AgentKind.OUTLAW)))
        val outlaw = r.getValue(EngineId.OUTLAW)
        assertTrue(outlaw.builtIn); assertTrue(outlaw.installed); assertTrue(outlaw.active)
        assertNull(outlaw.pinnedVersion)
        assertEquals(EngineConnection.TO_CONNECT, outlaw.connection)
        listOf(EngineId.ANTIGRAVITY, EngineId.CLAUDE_CODE, EngineId.DEEPSEEK, EngineId.OPENCODE, EngineId.CURSOR, EngineId.COPILOT, EngineId.HERMES, EngineId.OPENCLAW).forEach {
            val row = r.getValue(it)
            assertFalse("$it installed", row.installed)
            assertFalse("$it active", row.active)
        }
        assertEquals(EngineConnection.NOT_APPLICABLE, r.getValue(EngineId.OPENCODE).connection)
    }

    @Test fun outlawKeysDecideItsConnection() {
        fun conn(keys: List<ProviderKey>, shared: Boolean = false) =
            rows(EngineInputs(AppUiState(), outlawKeys = keys, outlawSharedGemini = shared)).getValue(EngineId.OUTLAW).connection
        assertEquals(EngineConnection.CONNECTED, conn(listOf(key("g:1", KeyStatus.OK))))
        assertEquals(EngineConnection.CONNECTED, conn(listOf(key("g:1", KeyStatus.INVALID), key("g:2", KeyStatus.UNREACHABLE))))
        assertEquals(EngineConnection.KEY_REFUSED, conn(listOf(key("g:1", KeyStatus.INVALID), key("g:2", KeyStatus.INVALID))))
        assertEquals(EngineConnection.CONNECTED, conn(listOf(key("g:1", KeyStatus.INVALID)), shared = true))
        assertEquals(EngineConnection.CONNECTED, conn(emptyList(), shared = true))
        assertEquals(EngineConnection.TO_CONNECT, conn(emptyList()))
    }

    @Test fun antigravity403IsAccountBlockedUntilTheGeminiKeyIsOn() {
        val installed = mapOf(AgentKind.ANTIGRAVITY to AgyPin.VERSION)
        val block = AgyAccountBlock(url = null, raw = "403 VALIDATION_REQUIRED")
        fun agy(s: AppUiState) = rows(EngineInputs(s)).getValue(EngineId.ANTIGRAVITY)
        val blocked = agy(AppUiState(agentKind = AgentKind.ANTIGRAVITY, installedAgentVersions = installed, antigravityAccountBlock = block))
        assertEquals(EngineConnection.ACCOUNT_BLOCKED, blocked.connection)
        assertTrue(blocked.active); assertTrue(blocked.installed)
        assertEquals(AgyPin.VERSION, blocked.pinnedVersion)
        val keyMode = agy(AppUiState(installedAgentVersions = installed, antigravityAccountBlock = block, agyKey = AgyKeyUi(active = true, savedHint = "abcd")))
        assertEquals(EngineConnection.CONNECTED, keyMode.connection)
        val signedIn = agy(AppUiState(installedAgentVersions = installed, antigravityAuth = AntigravityAuthState(status = AntigravityAuthStatus.SIGNED_IN, accountEmail = "a@b.c")))
        assertEquals(EngineConnection.CONNECTED, signedIn.connection)
        assertEquals(EngineConnection.TO_CONNECT, agy(AppUiState(installedAgentVersions = installed)).connection)
    }

    @Test fun acpEnginesConnectedByTokenOrLiveSignIn() {
        val s = AppUiState(installedAgentVersions = mapOf(AgentKind.CURSOR to AcpEngines.CURSOR_VERSION, AgentKind.COPILOT to AcpEngines.COPILOT_VERSION))
        val r = rows(EngineInputs(s, acpHasToken = { it == AgentKind.CURSOR }))
        // F2 (audit B #29): a pasted token nothing tried yet is « Clé enregistrée », not « Connecté » (still usable).
        assertEquals(EngineConnection.KEY_SAVED, r.getValue(EngineId.CURSOR).connection)
        assertEquals(EngineConnection.TO_CONNECT, r.getValue(EngineId.COPILOT).connection)
        assertTrue(r.getValue(EngineId.CURSOR).preview)
        val live = rows(EngineInputs(s, acp = AcpAuthUiState(agent = AgentKind.COPILOT, signedIn = true)))
        assertEquals(EngineConnection.CONNECTED, live.getValue(EngineId.COPILOT).connection)
        assertEquals(AcpEngines.COPILOT_VERSION, live.getValue(EngineId.COPILOT).pinnedVersion)
    }

    @Test fun providerEnginesFollowTheirProfileAndUpdatesAreOffered() {
        val s = AppUiState(
            agentKind = AgentKind.CLAUDE_CODE,
            installedAgentVersions = mapOf(AgentKind.CLAUDE_CODE to "2.1.200", AgentKind.DEEPSEEK_HARNESS to RuntimeInstaller.DSH_VERSION),
            agentUpdates = mapOf(AgentKind.CLAUDE_CODE to AgentUpdateInfo("2.1.200", RuntimeInstaller.CLAUDE_BUNDLED_VERSION)),
            agentUpdating = AgentKind.DEEPSEEK_HARNESS,
        )
        val r = rows(EngineInputs(s, providerConfigured = { it == AgentKind.CLAUDE_CODE }))
        val claude = r.getValue(EngineId.CLAUDE_CODE)
        assertEquals(EngineConnection.CONNECTED, claude.connection)
        assertEquals("2.1.200", claude.version)
        assertEquals(RuntimeInstaller.CLAUDE_BUNDLED_VERSION, claude.updateTo)
        assertTrue(claude.active)
        val dsh = r.getValue(EngineId.DEEPSEEK)
        assertEquals(EngineConnection.TO_CONNECT, dsh.connection)
        assertTrue(dsh.updating)
        assertNull(dsh.updateTo)
    }

    @Test fun openCodeRowReadsTheToolState() {
        val r = rows(EngineInputs(AppUiState(openCodeInstalled = true, openCodeVersion = "1.18.0", openCodeUpdateVersion = RuntimeInstaller.OPENCODE_VERSION)))
        val oc = r.getValue(EngineId.OPENCODE)
        assertTrue(oc.installed)
        assertEquals("1.18.0", oc.version)
        assertEquals(RuntimeInstaller.OPENCODE_VERSION, oc.updateTo)
        assertTrue(rows(EngineInputs(AppUiState(openCodeInstalling = true))).getValue(EngineId.OPENCODE).installing)
    }

    @Test fun installingIsShownOnTheRightRowOnly() {
        val r = rows(EngineInputs(AppUiState(agentInstalling = AgentKind.COPILOT)))
        assertEquals(listOf(EngineId.COPILOT), r.values.filter { it.installing }.map { it.id })
    }

    @Test fun theUpstreamAgentScreenTitleIsGone() {
        val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val users = root.walkTopDown().filter { it.isFile && it.extension == "kt" && it.readText().contains("R.string.agent_screen_title") }.toList()
        assertEquals(emptyList<File>(), users)
    }
}
