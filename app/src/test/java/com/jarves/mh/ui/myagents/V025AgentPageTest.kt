package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ApprovalHistory
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 item 4 (ORDERS_025, Guest's « Bluey » screenshots x-refs/guest-bluey-1257/1-5.jpg): the agent page is ✕ + share on
 * top, the round avatar with its pencil, the name, « en ligne », then ONE pill of five icon tabs — Activité · Approbations ·
 * Ordinateur · Tâches planifiées · Identité — each wired to what already exists (runs, the approvals log, the browser,
 * the routines, the soul and memory files).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025AgentPageTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val agent = com.jarves.mh.outlaw.agents.PersonalAgent(id = "a1", name = "Bluey", role = "Assistant")

    private fun r(id: String, repeat: ScheduleRepeat) = AgentRoutineUi(id, "Tâche $id", repeat, 9, 0, true)

    @Test fun routinesGroupDailyIntervalWeeklyOnceInThatOrder() {
        val groups = AgentPage025.routineGroups(listOf(r("w", ScheduleRepeat.WEEKLY), r("h", ScheduleRepeat.HOURLY), r("d", ScheduleRepeat.DAILY), r("wd", ScheduleRepeat.WEEKDAYS), r("o", ScheduleRepeat.ONCE)))
        assertEquals(listOf(AgentPage025.Group.DAILY, AgentPage025.Group.INTERVAL, AgentPage025.Group.WEEKLY, AgentPage025.Group.ONCE), groups.map { it.first })
        assertEquals(listOf("d", "wd"), groups.first().second.map { it.id })
        assertTrue(AgentPage025.routineGroups(emptyList()).isEmpty())
    }

    @Test fun approvalsAreTheAgentsOwnNewestFirst() {
        val dir = File(System.getProperty("java.io.tmpdir"), "v025-appr-" + System.nanoTime()).apply { mkdirs() }
        ApprovalHistory.record(dir, ApprovalHistory.Entry(1_000L, "bluey", "Ouvrir sncf-connect.com ?", ApprovalHistory.Outcome.ALLOWED, "network"))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(2_000L, "other", "Installer lodash ?", ApprovalHistory.Outcome.REFUSED))
        ApprovalHistory.record(dir, ApprovalHistory.Entry(3_000L, "bluey", "Envoyer le mail ?", ApprovalHistory.Outcome.REFUSED, "mail"))
        val mine = AgentPage025.approvals(dir, "bluey")
        assertEquals(listOf("Envoyer le mail ?", "Ouvrir sncf-connect.com ?"), mine.map { it.what })
    }

    @Test fun headerAndFiveIconTabs() {
        var tab = AgentTab025.ACTIVITY
        var closed = 0
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    AgentPage025Header(agent, running = false, onClose = { closed++ }, onShare = {}, onEdit = {})
                    AgentPage025Tabs(tab) { tab = it }
                }
            }
        }
        compose.onNode(hasTestTag(P25_CLOSE_TAG)).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, closed)
        compose.onNode(hasTestTag(P25_SHARE_TAG)).assertExists()
        compose.onNode(hasTestTag(P25_EDIT_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("en ligne"), useUnmergedTree = true).assertExists()
        listOf("Activité", "Approbations", "Ordinateur", "Tâches planifiées", "Identité").forEach {
            compose.onNode(hasContentDescription(it), useUnmergedTree = true).assertHeightIsAtLeast(48.dp)
        }
        compose.onNode(hasTestTag(P25_TAB_TAG + "computer"), useUnmergedTree = true).performClick()
        assertEquals(AgentTab025.COMPUTER, tab)
    }

    @Test fun computerOpensTheBrowserAndIdentityHasSoulAndMemory() {
        var opened = 0
        var soul = 0
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    AgentComputer025(agent, onOpenBrowser = { opened++ })
                    AgentIdentity025(agent, onModify = {}, onOpenSoul = { soul++ }, onOpenMemory = {})
                }
            }
        }
        compose.onNode(hasTestTag(P25_OPEN_BROWSER_TAG), useUnmergedTree = true).performClick()
        assertEquals(1, opened)
        compose.onNode(hasText("SOUL"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("SOUVENIR"), useUnmergedTree = true).assertExists()
        assertEquals(2, compose.onAllNodes(hasText("ACCÉDER AVEC SOIN"), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onNode(hasTestTag(P25_SOUL_TAG), useUnmergedTree = true).performClick()
        assertEquals(1, soul)
        compose.onNode(hasText("Modifier"), useUnmergedTree = true).assertExists()
    }

    @Test fun approvalsRowSaysTheOutcomeAndTheDay() {
        val at = java.time.LocalDate.of(2026, 10, 29).atTime(10, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        compose.setContent {
            ScreenshotFrame(false) { AgentApprovals025(listOf(ApprovalHistory.Entry(at, "bluey", "Ouvrir sncf-connect.com ?", ApprovalHistory.Outcome.ALLOWED, "network"))) }
        }
        compose.onNode(hasText("Historique des approbations"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Approuvé", substring = true), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("29", substring = true), useUnmergedTree = true).assertExists()
    }

    @Test fun thePageIsWiredInTheAgentScreen() {
        val src = File(main, "com/jarves/mh/ui/myagents/MyAgentsScreen.kt").readText()
        val detail = src.substringAfter("fun AgentDetailScreen(")
        listOf("AgentPage025Header(", "AgentPage025Tabs(", "AgentActivity025(", "AgentApprovals025(", "AgentComputer025(", "AgentScheduled025(", "AgentIdentity025(").forEach {
            assertTrue(it, detail.contains(it))
        }
    }

    @Test fun lineageAndRoutinePanel() {
        var tested = ""
        var toggled: Pair<String, Boolean>? = null
        val r = AgentRoutineUi("r1", "Revue de presse", ScheduleRepeat.DAILY, 8, 0, true)
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    AgentLineage025(agent, running = true, subagents = listOf(Lineage025("Chercheur", Lineage025.State.DONE)))
                    RoutinePanel025(r, AgentRoutineActions(onTest = { tested = it }, onToggle = { id, on -> toggled = id to on }), onDone = {})
                }
            }
        }
        compose.onNode(hasText("Lignée"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Au travail"), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("Chercheur"), useUnmergedTree = true).assertExists()
        compose.onNode(hasTestTag(P25_ROUTINE_TEST_TAG), useUnmergedTree = true).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("r1", tested)
        compose.onNode(hasTestTag(P25_ROUTINE_PAUSE_TAG), useUnmergedTree = true).performClick()
        assertEquals("r1" to false, toggled)
    }
}
