package com.jarves.mh.ui.engines

import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.OpenRouterKeyCheck
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 / audit C #42 (P1): Hermes Agent and OpenClaw showed « Connecté » for any pasted text. Their OpenRouter key is now
 * asked of OpenRouter first (GET /api/v1/key) and saved only when it is accepted; a refusal says « Clé refusée », no
 * answer says so too. A pasted Cursor / Copilot token (it cannot be checked here) reads « Clé enregistrée ».
 */
@RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
@Config(sdk = [35])
class F2EngineKeyCheckTest {
    private val original = OpenRouterKeyCheck.status
    @After fun restore() { OpenRouterKeyCheck.status = original }

    @Test fun onlyAKeyOpenRouterAcceptsIsOk() {
        val asked = mutableListOf<String>()
        OpenRouterKeyCheck.status = { k -> asked += k; if (k == "sk-or-good") 200 else 401 }
        assertEquals(OpenRouterKeyCheck.Result.OK, OpenRouterKeyCheck.check("sk-or-good"))
        assertEquals(OpenRouterKeyCheck.Result.REFUSED, OpenRouterKeyCheck.check("bonjour"))
        assertEquals(listOf("sk-or-good", "bonjour"), asked)
        OpenRouterKeyCheck.status = { 403 }
        assertEquals(OpenRouterKeyCheck.Result.REFUSED, OpenRouterKeyCheck.check("x"))
    }

    @Test fun noAnswerIsNotAccepted() {
        OpenRouterKeyCheck.status = { throw java.net.UnknownHostException("openrouter.ai") }
        assertEquals(OpenRouterKeyCheck.Result.UNREACHABLE, OpenRouterKeyCheck.check("sk-or-x"))
        OpenRouterKeyCheck.status = { 502 }
        assertEquals(OpenRouterKeyCheck.Result.UNREACHABLE, OpenRouterKeyCheck.check("sk-or-x"))
    }

    @Test fun itAppliesToHermesAndOpenClawOnly() {
        assertEquals(setOf(AgentKind.HERMES_AGENT, AgentKind.OPENCLAW), AgentKind.entries.filter { OpenRouterKeyCheck.applies(it) }.toSet())
    }

    @Test fun aSavedCursorTokenIsCléEnregistréeAndStillUsable() {
        val s = AppUiState(installedAgentVersions = mapOf(AgentKind.CURSOR to AcpEngines.CURSOR_VERSION))
        val row = buildEngineRows(EngineInputs(s, acpHasToken = { it == AgentKind.CURSOR })).first { it.id == EngineId.CURSOR }
        assertEquals(EngineConnection.KEY_SAVED, row.connection)
        assertEquals(com.jarves.mh.ui.picker.PickerAction.USE, com.jarves.mh.ui.picker.pickerActionOf(row))
    }
}
