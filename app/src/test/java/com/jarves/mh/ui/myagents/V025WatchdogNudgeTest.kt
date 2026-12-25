package com.jarves.mh.ui.myagents

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentTalk
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * 0.2.5 ROOT STEER 2 — the team watchdog's relaunch (and a ticket the person gives an agent) is NOT agent-to-agent talk:
 * « Les agents peuvent s’écrire entre eux » off stops only what one agent sends another; a system nudge (no sending
 * agent) still reaches the agent.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V025WatchdogNudgeTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    @After fun tearDown() = AgentTalk.set(ctx, true)

    @Test fun theToggleStopsOnlyAgentToAgentNeverASystemNudge() {
        AgentTalk.set(ctx, false)
        assertFalse(AgentTalk.relayAllowed(ctx, fromAgent = true))
        assertTrue(AgentTalk.relayAllowed(ctx, fromAgent = false))
        AgentTalk.set(ctx, true)
        assertTrue(AgentTalk.relayAllowed(ctx, fromAgent = true))
    }

    @Test fun dispatchGatesOnTheSenderNotOnTheToggleAlone() {
        val head = File(main, "java/com/jarves/mh/ui/myagents/AgentCardsBridge.kt").readText()
            .substringAfter("fun dispatchDelegation(").substringBefore("for (name in d.to)")
        assertTrue(head, head.contains("AgentTalk.relayAllowed(") && head.contains("fromAgent = from != null"))
        // The watchdog's ping sends as the system (no sending agent).
        val wd = File(main, "java/com/jarves/mh/ui/myagents/TeamWork025.kt").readText().substringAfter("teamWatchdogPass(app,")
        assertTrue(wd.substringBefore("}").contains("dispatchDelegation(viewModel, store, null,"))
    }
}
