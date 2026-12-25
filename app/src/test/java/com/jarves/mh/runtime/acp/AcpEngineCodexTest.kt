package com.jarves.mh.runtime.acp

import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.engines.EngineId
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.1 (Guest « Met aussi codex dans les moteurs »): Codex through ACP, approvals always through Outlaw's gate. */
class AcpEngineCodexTest {
    private val p = AcpEngineCodex.CODEX

    @Test fun codexIsAnAcpEngineInTheListWithItsOwnRow() {
        assertEquals(p, AcpEngines.of(AgentKind.CODEX))
        assertEquals(AgentKind.CODEX, EngineId.CODEX.agent)
        assertTrue(AgentKind.CODEX.preview)
        assertEquals("codex", AgentKind.CODEX.stableId)
    }

    @Test fun itStartsWhereEveryEditAndNetworkAccessAsksAndNeverInFullAccess() {
        assertEquals("read-only", p.environment["INITIAL_AGENT_MODE"])
        assertEquals("read-only", p.planModeId)
        val all = (p.launch + p.environment.values + p.installCommand + p.loginCommand).joinToString(" ")
        AcpEngineCodex.FORBIDDEN_MODES.forEach { assertFalse(it, all.contains("INITIAL_AGENT_MODE=$it")) }
        assertFalse(all.contains("agent-full-access"))
        assertFalse(all.contains("--dangerously"))
        assertFalse(all.contains("yolo"))
        assertEquals("1", p.environment["NO_BROWSER"])
    }

    @Test fun installPinsEveryPackageWithItsIntegrityAndChecksBothVersions() {
        val lock = JSONObject(AcpEngineCodex.PACKAGE_LOCK)
        val pkgs = lock.getJSONObject("packages")
        val names = pkgs.keys().asSequence().filter { it.isNotEmpty() }.toList()
        assertTrue(names.size >= 20)
        names.forEach { n -> assertTrue("$n has no sha512", pkgs.getJSONObject(n).optString("integrity").startsWith("sha512-")) }
        assertEquals(AcpEngineCodex.VERSION, pkgs.getJSONObject("node_modules/@agentclientprotocol/codex-acp").getString("version"))
        assertEquals(AcpEngineCodex.CODEX_VERSION, pkgs.getJSONObject("node_modules/@openai/codex").getString("version"))
        assertTrue(pkgs.has("node_modules/@openai/codex-linux-arm64"))
        val i = p.installCommand
        assertTrue(i.contains("npm ci"))
        assertTrue(i.contains("--ignore-scripts"))
        assertFalse(i.contains("npm install"))
        assertTrue(i.contains("@agentclientprotocol/codex-acp ${AcpEngineCodex.VERSION}"))
        assertTrue(i.contains(AcpEngineCodex.CODEX_VERSION))
        // The previous version stays behind its link for « Revenir à la version précédente ».
        assertTrue(i.contains("ln -sfn \"${'$'}OLD\" previous"))
        assertTrue(AcpEngineCodex.ROLLBACK.contains("ln -sfn \"${'$'}P\" current"))
        // A newer version picked on « Mettre à jour » gets its lock from the registry, then npm ci checks every tarball.
        val newer = AcpEngineCodex.installScript("2.6.0")
        assertTrue(newer.contains("npm install --package-lock-only"))
        assertTrue(newer.contains("@agentclientprotocol/codex-acp 2.6.0"))
        assertFalse(newer.contains(AcpEngineCodex.PACKAGE_LOCK.take(40)))
        assertTrue(runCatching { AcpEngineCodex.installScript("2.6.0; rm -rf /") }.isFailure)
    }

    @Test fun theDeviceCodeOfChatGptSignInIsRead() {
        val out = "Follow these steps\n1. Open this link\n   \u001B[94mhttps://auth.openai.com/codex/device\u001B[0m\n2. Enter this one-time code\n   \u001B[94mWFCJ-8Z1Z6\u001B[0m\n"
        val prompt = AcpLoginOutput.parse(out)
        assertEquals("https://auth.openai.com/codex/device", prompt.url)
        assertEquals("WFCJ-8Z1Z6", prompt.code)
        // Copilot's 4-4 codes still read.
        assertEquals("AB12-CD34", AcpLoginOutput.parse("code: AB12-CD34 at https://github.com/login/device").code)
        assertTrue(p.loginCommand.endsWith("login --device-auth"))
    }
}
