package com.jarves.mh.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.4 L5 step 2: the background-run state machine, with fakes for the permission and the "asked once" flag. */
class BackgroundRunMachineTest {
    private val a = RunInfo("p1", "c1", "Page panier")
    private val b = RunInfo("p1", "c2", "API Wave")

    private fun machine(permissionMissing: Boolean = false, asked: Boolean = false) =
        BackgroundRunMachine(permissionMissing = { permissionMissing }, alreadyAsked = { asked })

    @Test fun aRunShowsTheOngoingNotification_withItsChatAndTheQueue() {
        val m = machine()
        m.onScreen(visible = true, chatId = "c1")
        assertEquals(listOf(RunCommand.ShowWorking(a, 2)), m.onTurnStarted(a, 2))
        assertEquals(listOf(RunCommand.ShowWorking(a, 1)), m.onQueueChanged(1))
        assertTrue("same count: nothing to redraw", m.onQueueChanged(1).isEmpty())
        assertEquals(listOf(RunCommand.ShowWorking(a.copy(chatTitle = "Panier v2"), 1)), m.onTitleChanged("c1", "Panier v2"))
        assertTrue(m.onTitleChanged("c2", "Autre").isEmpty())
    }

    @Test fun lookingAtTheChat_noResultNotification() {
        val m = machine()
        m.onScreen(visible = true, chatId = "c1")
        m.onTurnStarted(a, 0)
        assertEquals(listOf(RunCommand.HideWorking), m.onTurnEnded(completed = true))
        assertNull(m.running)
    }

    @Test fun inTheBackground_theResultIsShown_andClearedWhenTheChatOpens() {
        val m = machine()
        m.onScreen(visible = true, chatId = "c1")
        m.onTurnStarted(a, 0)
        assertTrue(m.onScreen(visible = false, chatId = "c1").isEmpty())
        assertEquals(listOf(RunCommand.HideWorking, RunCommand.ShowResult(a, failed = false)), m.onTurnEnded(completed = true))
        // Back in the app on another chat: the result stays; opening c1 clears it.
        assertTrue(m.onScreen(visible = true, chatId = "c2").isEmpty())
        assertEquals(listOf(RunCommand.ClearResult("c1")), m.onChatShown("c1"))
        assertTrue(m.onChatShown("c1").isEmpty())
    }

    @Test fun anotherChatOnScreen_aFailureIsShown() {
        val m = machine()
        m.onScreen(visible = true, chatId = "c2")
        m.onTurnStarted(a, 0)
        assertEquals(listOf(RunCommand.HideWorking, RunCommand.ShowResult(a, failed = true)), m.onTurnEnded(completed = false))
    }

    @Test fun aNewRunInTheSameChat_clearsItsOldResult() {
        val m = machine()
        m.onScreen(visible = false, chatId = null)
        m.onTurnStarted(a, 0)
        m.onTurnEnded(completed = true)
        assertEquals(listOf(RunCommand.ShowWorking(a, 0), RunCommand.ClearResult("c1")), m.onTurnStarted(a, 0))
    }

    @Test fun runsFollowEachOther_oneAtATime() {
        val m = machine()
        m.onScreen(visible = false, chatId = "c1")
        m.onTurnStarted(a, 1)
        m.onTurnEnded(completed = true)
        assertEquals(listOf(RunCommand.ShowWorking(b, 0)), m.onTurnStarted(b, 0))
        assertEquals(b, m.running)
        assertEquals(listOf(RunCommand.HideWorking, RunCommand.ShowResult(b, failed = false)), m.onTurnEnded(completed = true))
        assertTrue("no run: nothing to end", m.onTurnEnded(completed = true).isEmpty())
    }

    @Test fun thePermission_isAskedOnlyWhenMissing_notYetAsked_andOnScreen() {
        val missing = machine(permissionMissing = true)
        missing.onScreen(visible = true, chatId = "c1")
        assertEquals(RunCommand.AskNotificationPermission, missing.onTurnStarted(a, 0).last())

        val askedBefore = machine(permissionMissing = true, asked = true)
        askedBefore.onScreen(visible = true, chatId = "c1")
        assertTrue(RunCommand.AskNotificationPermission !in askedBefore.onTurnStarted(a, 0))

        val granted = machine(permissionMissing = false)
        assertTrue(RunCommand.AskNotificationPermission !in granted.onTurnStarted(a, 0))

        val background = machine(permissionMissing = true)
        background.onScreen(visible = false, chatId = null)
        assertTrue("never from the background (a queued drain)", RunCommand.AskNotificationPermission !in background.onTurnStarted(a, 0))
    }
}
