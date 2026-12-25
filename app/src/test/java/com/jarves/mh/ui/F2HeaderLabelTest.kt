package com.jarves.mh.ui

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.obsidian.HEADER_WRAP_TAG
import com.jarves.mh.ui.obsidian.ISLAND_TAG
import com.jarves.mh.ui.obsidian.headerWrapsTrailing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 item 2 (beta-3 merge): at 150 % text the chat header's live label (« ● Réflexion ») was not drawn beside
 * Antigravity's /usage gauge and the timer (only TalkBack read it). The run's trailing extras now wrap under the bar at
 * large text, so the label is visible and whole. The real WorkspaceScreen of the chat_running shot (agy, running).
 */
@RunWith(AndroidJUnit4::class)
abstract class F2HeaderLabelTest(private val expectWrap: Boolean) {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun running() {
        compose.setContent {
            ScreenshotFrame(true) {
                WorkspaceScreen(
                    state = workspaceState().withChat {
                        copy(
                            messages = listOf(ChatMessage(fromUser = true, text = "Ajoute aussi Orange Money.")),
                            isRunning = true,
                            liveThinking = true,
                            liveProcess = listOf(ActivityItem("Read completed", "lib/paiement.ts")),
                            taskStartedAtMillis = System.currentTimeMillis() - 12_000,
                        )
                    },
                )
            }
        }
        compose.waitForIdle()
    }

    /**
     * Was « the live label is drawn whole beside the usage gauge ». Design loop r1 C2 (judge r0: a timer, a status island
     * and a context ring in the header = machinery) made the header calm: while it works, nothing live sits in the bar —
     * the quiet work line in the thread says so — and nothing in the header is cut.
     */
    @Test fun theLiveLabelIsDrawnWholeBesideTheUsageGauge() {
        running()
        val island = compose.onAllNodes(hasText("Réflexion") and hasAnyAncestor(hasTestTag(ISLAND_TAG)), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals("no live island in the calm header", 0, island.size)
        val cut = A11yAudit.truncations(compose).filter { "Réflexion" in it }
        assertTrue("not cut: $cut", cut.isEmpty())
    }

    /** Critic N4: a live header whose second line would hold nothing (no gauge, timer or build button) adds no band. */
    @Test fun anEmptySecondLineTakesNoHeight() {
        compose.setContent {
            ScreenshotFrame(true) {
                com.jarves.mh.ui.obsidian.ObsidianHeader(
                    projectName = "paiement", branch = null, onMenu = {}, onPill = {}, onNew = null,
                    island = com.jarves.mh.ui.obsidian.IslandState(com.jarves.mh.ui.obsidian.IslandState.Kind.THINKING),
                )
            }
        }
        compose.waitForIdle()
        val rows = compose.onAllNodes(hasTestTag(HEADER_WRAP_TAG), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(if (expectWrap) 1 else 0, rows.size)
        rows.forEach { assertEquals("no empty band under the bar", 0f, it.size.height.toFloat(), 0f) }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class F2HeaderLabel150Test : F2HeaderLabelTest(expectWrap = true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class F2HeaderLabel100Test : F2HeaderLabelTest(expectWrap = false)

class F2HeaderWrapRuleTest {
    @Test fun onlyLargeTextDuringARunWraps() {
        assertTrue(headerWrapsTrailing(1.5f, live = true))
        assertTrue(headerWrapsTrailing(1.3f, live = true))
        assertFalse(headerWrapsTrailing(1.15f, live = true))
        assertFalse("idle: the bar keeps one line", headerWrapsTrailing(2f, live = false))
    }
}
