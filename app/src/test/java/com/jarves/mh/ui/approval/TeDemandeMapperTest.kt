package com.jarves.mh.ui.approval

import com.jarves.mh.hooks.AndonProtocol
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.NotificationPermissionPlan
import com.jarves.mh.hooks.NotificationPermissionPlan.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TeDemandeMapperTest {
    private val agent = TeDemandeSamples.agent

    private fun pending(tool: String, args: String) =
        ApprovalProtocol.parseRequest("momo-api__1-2.json", """{"toolCall":{"name":"$tool","args":$args}}""", 1000L)!!

    @Test fun commandMapsToAskShellWithTheGuard() {
        val s = TeDemandeMapper.fromPending(pending("run_command", """{"CommandLine":"npm test"}"""), agent) as TeDemandeUiState.AskShell
        assertEquals("npm test", s.command)
        assertEquals("npm test", s.alwaysScope)
        assertEquals(AskKind.SHELL, s.kind)
        val risky = TeDemandeMapper.fromPending(pending("run_command", """{"CommandLine":"rm -rf build"}"""), agent) as TeDemandeUiState.AskShell
        assertNull("I5 guard: no « Toujours » for destructive", risky.alwaysScope)
    }

    @Test fun editMapsToAskFileWithFold() {
        val new = (1..50).joinToString("\\n") { "line $it" }
        val s = TeDemandeMapper.fromPending(pending("replace_file_content", """{"TargetFile":"app/src/A.kt","TargetContent":"old","ReplacementContent":"$new"}"""), agent) as TeDemandeUiState.AskFile
        assertEquals("src/", s.scope)
        assertEquals(TeDemandeUiState.PREVIEW_LINES, s.preview.size)
        assertTrue("51 diff lines, 40 kept by the protocol, 6 shown → the rest behind Voir tout", s.moreLines == 51 - 6)
        assertEquals(1, s.files.single().removed)
    }

    @Test fun networkShowsTheSiteFirst() {
        val s = TeDemandeMapper.fromPending(pending("read_url_content", """{"Url":"https://www.docs.wave.com/a?b=1"}"""), agent) as TeDemandeUiState.AskNetwork
        assertEquals("docs.wave.com", s.site)
        assertEquals("https://www.docs.wave.com/a?b=1", s.url)
    }

    @Test fun questionAndExpired() {
        val q = AndonProtocol.parse("momo-api__q1.json", """{"type":"question","question":"Q ?","options":["a","a","b","c","d","e"]}""", 5L)!!
        val s = TeDemandeMapper.fromQuestion(q, agent)
        assertEquals(listOf("a", "b", "c", "d"), s.options)
        val e = TeDemandeMapper.expired(pending("run_command", """{"CommandLine":"npm test"}"""), agent, ExpiredReason.AppKilled)
        assertEquals("npm test", e.what)
        assertEquals(AskKind.EXPIRED, e.kind)
    }

    @Test fun samplesCoverEveryAcceptanceState() {
        assertEquals(
            listOf("ask_file", "ask_shell", "ask_network", "ask_trust", "ask_mcp_data", "ask_andon", "ask_expired"),
            TeDemandeSamples.all.map { it.kind.stateName },
        )
    }

    @Test fun notificationPermissionPerFlavor() {
        // Play (target 36) on Android 13: runtime request first, then settings.
        assertEquals(Action.REQUEST_RUNTIME, NotificationPermissionPlan.next(33, 36, granted = false, channelCreated = false, askedBefore = false, missionStarting = false))
        assertEquals(Action.OPEN_SETTINGS, NotificationPermissionPlan.next(33, 36, granted = false, channelCreated = true, askedBefore = true, missionStarting = false))
        // Sideload (target 28, the itel) on Android 13: channel at first mission start → system prompt; denied → settings.
        assertEquals(Action.NONE, NotificationPermissionPlan.next(33, 28, granted = false, channelCreated = false, askedBefore = false, missionStarting = false))
        assertEquals(Action.CREATE_CHANNEL_FOR_SYSTEM_PROMPT, NotificationPermissionPlan.next(33, 28, granted = false, channelCreated = false, askedBefore = false, missionStarting = true))
        assertEquals(Action.OPEN_SETTINGS, NotificationPermissionPlan.next(33, 28, granted = false, channelCreated = true, askedBefore = false, missionStarting = false))
        assertEquals(Action.NONE, NotificationPermissionPlan.next(33, 28, granted = true, channelCreated = true, askedBefore = false, missionStarting = true))
    }
}
