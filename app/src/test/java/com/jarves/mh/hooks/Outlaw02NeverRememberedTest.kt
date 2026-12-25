package com.jarves.mh.hooks

import com.jarves.mh.ui.approval.AgentIdentity
import com.jarves.mh.ui.approval.TeDemandeUiState
import com.jarves.mh.ui.approval.alwaysScopeOrNull
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Outlaw 0.2 (Guest's rule, design audit C3): the network, a push, secrets and paths outside the project are NEVER
 * remembered. No « Toujours » is offered for them (installs fetched from the internet and web searches included), the
 * card never draws it for a network ask, and a grant already stored for one is dropped when the list is read (it neither
 * answers a request nor shows on the Approbations page). RED on fee097c7 (an `npm install` could be remembered for 7 days,
 * stored push / curl grants were kept and listed, the network card drew its « 7 jours » button).
 */
class Outlaw02NeverRememberedTest {
    private val ctx = ApprovalPolicy.Context("boutique")
    private fun bash(cmd: String) = JSONObject().put("command", cmd)

    @Test fun noToujoursForAnythingThatLeavesTheProject() {
        for (cmd in listOf("npm install left-pad", "npm install lodash", "pip install requests", "git push origin main", "curl https://docs.wave.com", "rsync -a dist/ me@nas:/srv")) {
            val d = ApprovalPolicy.decide(ApprovalLevel.AUTO, "Bash", bash(cmd), ctx)
            assertFalse("$cmd (${d.kind}): never remembered", d.canAlways)
        }
        val search = ApprovalPolicy.decide(ApprovalLevel.PRUDENT, "web_search", JSONObject().put("query", "wave api"), ctx)
        assertFalse("a web search is the internet", search.canAlways)
        val inside = ApprovalPolicy.decide(ApprovalLevel.PRUDENT, "Bash", bash("npm test"), ctx)
        assertTrue("an in-project test run may still be remembered", inside.canAlways)
    }

    @Test fun storedNetworkPushAndInstallGrantsAreDroppedOnLoad() {
        val now = 1_000_000_000L
        val dir = java.nio.file.Files.createTempDirectory("o02-allow").toFile()
        try {
            val store = File(dir, "allow").apply { mkdirs() }
            val end = now + ApprovalProtocol.ALWAYS_TTL_MS
            fun e(cmd: String) = ApprovalProtocol.AllowEntry("Bash", "\"$cmd\"", cmd, "command", end)
            File(store, "boutique.txt").writeText(listOf(e("npm test"), e("git push origin main"), e("npm install left-pad"), e("curl https://docs.wave.com"), e("rsync -a dist/ me@nas:/srv"))
                .joinToString("") { it.line() + "\n" })
            val broker = ApprovalBroker(File(dir, "q"), clock = { now }, allowStore = store)
            assertEquals(listOf("npm test"), broker.allowed("boutique").map { it.display })
            assertEquals("the dropped grants leave the file", listOf("npm test"), ApprovalProtocol.parseAllow(File(store, "boutique.txt").readText()).map { it.display })
            broker.remember("boutique", e("git push origin main"))
            assertEquals("a push is never stored", listOf("npm test"), broker.allowed("boutique").map { it.display })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun theCardNeverDrawsToujoursForTheNetworkOrAPush() {
        val who = AgentIdentity("Jules", "Codex", "", "")
        assertNull(TeDemandeUiState.AskNetwork("r1", who, "boutique", 0L, "docs.wave.com", "https://docs.wave.com", alwaysScope = "docs.wave.com").alwaysScopeOrNull)
        assertNull(TeDemandeUiState.AskShell("r2", who, "boutique", 0L, "git push origin main", alwaysScope = "git push origin main", wants = ActionKind.GIT_PUSH).alwaysScopeOrNull)
        assertNull(TeDemandeUiState.AskShell("r3", who, "boutique", 0L, "npm install left-pad", alwaysScope = "npm install left-pad", wants = ActionKind.INSTALL_IN_PROOT).alwaysScopeOrNull)
        assertEquals("npm test", TeDemandeUiState.AskShell("r4", who, "boutique", 0L, "npm test", alwaysScope = "npm test", wants = ActionKind.TEST_OR_BUILD).alwaysScopeOrNull)
    }
}
