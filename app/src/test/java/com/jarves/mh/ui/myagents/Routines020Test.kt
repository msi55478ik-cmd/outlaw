package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentWake
import com.jarves.mh.outlaw.connect.MailSummary
import com.jarves.mh.outlaw.run.MailHits
import com.jarves.mh.outlaw.run.MailTrigger
import com.jarves.mh.outlaw.run.RunSpec
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.ScheduleStore
import com.jarves.mh.outlaw.run.Schedules
import com.jarves.mh.ui.ScreenshotFrame
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.ZoneId

/** OUTLAW 0.2.0 lot X: Pause / Reprendre, « Tester maintenant », the « nouveau mail » trigger, the agent's own wake-up. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Routines020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val zone = ZoneId.of("Europe/Paris")
    private val t0 = 1_800_000_000_000L

    private fun schedules(submitted: MutableList<RunSpec>, now: () -> Long = { t0 }): Schedules {
        val store = ScheduleStore(File.createTempFile("sched", ".json").apply { delete() })
        return Schedules(store, submit = { submitted += it }, projectMode = { ProjectApprovalMode.DEMANDER }, clock = now, zone = { zone })
    }

    @Test fun aRunningRoutineShowsPauseAndAPausedOneResume() {
        val toggled = mutableListOf<Pair<String, Boolean>>()
        var tested = 0
        val on = AgentRoutineUi("a", "Mails", ScheduleRepeat.DAILY, 9, 0, enabled = true)
        val off = AgentRoutineUi("b", "Factures", ScheduleRepeat.DAILY, 8, 0, enabled = false)
        compose.setContent {
            ScreenshotFrame(false) {
                AgentRoutinesSection(listOf(on, off), AgentRoutineActions(onToggle = { id, v -> toggled += id to v }, onTest = { tested++ }), onNew = {})
            }
        }
        compose.onNodeWithText("Pause").performClick()
        compose.onNodeWithText("Reprendre").performClick()
        assertEquals(listOf("a" to false, "b" to true), toggled)
        compose.onNodeWithTag(AGENT_ROUTINE_PAUSED_TAG).assertExists()
        compose.onAllNodesWithTextCount("Tester maintenant", 2)
        assertEquals(1, tested)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String, n: Int) {
        assertEquals(n, onAllNodes(androidx.compose.ui.test.hasText(text)).fetchSemanticsNodes().size)
        onAllNodes(androidx.compose.ui.test.hasText(text))[0].performClick()
    }

    @Test fun mailWordsMatchSenderOrSubjectWithoutAccents() {
        assertTrue(MailTrigger.matches("facture", "EDF <noreply@edf.fr>", "Votre Facture de mars"))
        assertTrue(MailTrigger.matches("amazon expédiée", "Amazon.fr", "Commande expediee"))
        assertFalse(MailTrigger.matches("facture", "Marc", "Dîner jeudi"))
        assertFalse(MailTrigger.matches(" ", "Marc", "Dîner"))
    }

    @Test fun aMailRoutineRunsOnlyForNewMatchingMailsAndCarriesTheirSubjects() = runBlocking {
        val submitted = mutableListOf<RunSpec>()
        var now = t0
        val s = schedules(submitted) { now }
        var hits: MailHits? = MailHits(emptyList(), 41L)
        val asked = mutableListOf<Long?>()
        s.mailCheck = { _, after, _ -> asked += after; hits }
        val r = s.add("p", "c", "Jules · Factures", "Range les factures", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.HOURLY, mailMatch = "facture")
        assertEquals("facture", r.mailMatch)
        now = r.nextAt!! + 1
        assertTrue(s.fireDue().isEmpty())
        assertEquals(41L, s.list.value.single().mailSeenUid)
        hits = MailHits(listOf("Votre facture EDF"), 42L)
        now = s.list.value.single().nextAt!! + 1
        assertEquals(1, s.fireDue().size)
        assertEquals(listOf(null, 41L), asked)
        // Gauntlet R1: the subjects (written by outsiders) arrive inside the outside-text envelope.
        val p = submitted.single().prompt
        assertTrue(p.contains("Nouveaux mails : " + com.jarves.mh.outlaw.tool.Provenance.OPEN + "mail"))
        assertTrue(p.substringAfter(com.jarves.mh.outlaw.tool.Provenance.OPEN).contains("Votre facture EDF"))
        // No mailbox: such a routine never runs blind.
        hits = null
        now = s.list.value.single().nextAt!! + 1
        assertTrue(s.fireDue().isEmpty())
    }

    @Test fun onlyMailsAfterTheLastSeenOneAreNew() {
        val list = listOf(
            MailSummary(10, "EDF", "", "Facture janvier", "Mon, 1 Jan 2029 10:00:00 +0000", true, false),
            MailSummary(12, "EDF", "", "Facture février", "Thu, 1 Feb 2029 10:00:00 +0000", false, false),
        )
        assertEquals(listOf("Facture février"), MailTrigger.newMatches(list, "facture", 10L, 0L).subjects)
        val since = java.time.ZonedDateTime.parse("2029-01-15T00:00:00Z").toInstant().toEpochMilli()
        assertEquals(listOf("Facture février"), MailTrigger.newMatches(list, "facture", null, since).subjects)
        assertEquals(12L, MailTrigger.newMatches(list, "facture", null, since).maxUid)
    }

    @Test fun theMailWordsSurviveASaveAndReload() {
        val f = File.createTempFile("sched", ".json").apply { delete() }
        val a = Schedules(ScheduleStore(f), submit = {}, projectMode = { ProjectApprovalMode.DEMANDER }, clock = { t0 }, zone = { zone })
        a.add("p", "c", "t", "x", ProjectApprovalMode.DEMANDER, 9, 0, ScheduleRepeat.DAILY, mailMatch = "facture")
        val back = ScheduleStore(f).load().single()
        assertEquals("facture", back.mailMatch)
    }

    @Test fun theWakeBlockIsParsedAndBounded() {
        assertEquals(AgentWake(120, "Voir si Marc a répondu"), AgentCards.parse("outlaw-wake", "{\"minutes\":120,\"why\":\"Voir si Marc a répondu\"}"))
        assertNull(AgentCards.parse("outlaw-wake", "{\"minutes\":5000,\"why\":\"x\"}"))
        assertNull(AgentCards.parse("outlaw-wake", "{\"minutes\":0,\"why\":\"x\"}"))
        assertTrue(AgentCards.briefHints(emptyList()).contains("outlaw-wake"))
    }

    @Test fun aWakeIsBookedOnceAndCanBeCancelled() {
        val submitted = mutableListOf<RunSpec>()
        val s = schedules(submitted)
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSharedPreferences("wakes-test", 0)
        prefs.edit().clear().commit()
        val wakes = ScheduleWakes(prefs, s, "p", "c", "jules", "Jules", now = { t0 }, zone = { zone })
        val w = AgentWake(120, "Voir si Marc a répondu")
        val at = wakes.ensure(w)
        assertNotNull(at)
        assertEquals(at, wakes.ensure(w))
        assertEquals(1, s.list.value.size)
        assertEquals(ScheduleRepeat.ONCE, s.list.value.single().repeat)
        assertEquals("jules", s.list.value.single().agentId)
        assertTrue(at!! - t0 in 119 * 60_000L..121 * 60_000L)
        wakes.cancel(w)
        assertTrue(s.list.value.isEmpty())
        assertTrue(wakes.cancelled(w))
        assertNull(wakes.ensure(w))
    }

    @Test fun theWakeLineSaysWhenAndCancels() {
        var cancelled = 0
        val fake = object : AgentWakes {
            override fun ensure(wake: AgentWake): Long? = java.time.ZonedDateTime.of(2029, 1, 1, 14, 30, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
            override fun cancel(wake: AgentWake) { cancelled++ }
            override fun cancelled(wake: AgentWake) = false
        }
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalAgentWakes provides fake) { AgentWakeLine(AgentWake(120, "x")) }
            }
        }
        compose.onNodeWithText("revient à 14:30", substring = true).assertExists()
        compose.onNodeWithTag(AGENT_WAKE_CANCEL_TAG).performClick()
        assertEquals(1, cancelled)
        compose.onNodeWithText("Retour annulé").assertExists()
    }
}
