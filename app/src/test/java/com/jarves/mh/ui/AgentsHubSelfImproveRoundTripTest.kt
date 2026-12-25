package com.jarves.mh.ui

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.selfimprove.HarnessStore
import com.jarves.mh.outlaw.selfimprove.HarnessValidation
import com.jarves.mh.outlaw.selfimprove.ProposalQueue
import com.jarves.mh.outlaw.selfimprove.SelfImproveController
import com.jarves.mh.outlaw.selfimprove.SelfImprover
import com.jarves.mh.outlaw.selfimprove.StubBenchPort
import com.jarves.mh.ui.agents.AGENTS_HUB_SELF_SWITCH_TAG
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * beta-4 F1 (critic F1 S7): the Agents page's Auto-amélioration switch is a real control — a tap goes to the
 * controller, the store keeps it (a fresh HarnessStore on the same folder reads it back) and the switch shows it.
 * The wiring is AgentsHubRoute's: onSetSelfImprove = { on -> selfImprove.setOff(!on) }.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h1400dp")
class AgentsHubSelfImproveRoundTripTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val dir: File = Files.createTempDirectory("f1self").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After fun clean() { scope.cancel(); dir.deleteRecursively() }

    /** The controller works on Dispatchers.IO: wait for its state off the frame clock, then let the page settle once. */
    private fun awaitState(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!done() && System.currentTimeMillis() < until) Thread.sleep(20)
        assertTrue("the controller's state did not arrive", done())
        compose.waitForIdle()
    }

    @Test fun theSwitchWritesTheStoreAndShowsIt() {
        val factory = File(dir, "factory").apply { mkdirs() }
        val store = HarnessStore(File(dir, "h"), factory)
        store.off = true
        val bench = StubBenchPort(File(dir, "bench").apply { mkdirs() })
        val c = SelfImproveController(store, ProposalQueue(File(dir, "q")), SelfImprover(store, bench, HarnessValidation { true }), scope)
        compose.setContent {
            val s by c.state.collectAsState()
            ScreenshotFrame(dark = true) { Beta4AgentsHub(selfImproveOff = s.off, onSetSelfImprove = { on -> c.setOff(!on) }) }
        }
        awaitState { c.state.value.off }
        compose.onNodeWithTag(AGENTS_HUB_SELF_SWITCH_TAG).performScrollTo().assertIsOff()

        compose.onNodeWithTag(AGENTS_HUB_SELF_SWITCH_TAG).performClick()
        awaitState { !c.state.value.off }
        compose.onNodeWithTag(AGENTS_HUB_SELF_SWITCH_TAG).assertIsOn()
        assertFalse("the store keeps « on »", HarnessStore(File(dir, "h"), factory).off)

        compose.onNodeWithTag(AGENTS_HUB_SELF_SWITCH_TAG).performClick()
        awaitState { c.state.value.off }
        compose.onNodeWithTag(AGENTS_HUB_SELF_SWITCH_TAG).assertIsOff()
        assertTrue("the store keeps « off »", HarnessStore(File(dir, "h"), factory).off)
    }
}
