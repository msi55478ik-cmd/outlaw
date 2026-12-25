package com.jarves.mh.session

import com.jarves.mh.runtime.FreezeConditions
import com.jarves.mh.runtime.FreezeSender
import com.jarves.mh.runtime.ProotFreezeEngine
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.0 audit A8 (Guest 28 oct. 2:08, 31 oct. 16:03 : « elle a tendance à s'arrêter… surtout quand je quitte
 * l'app »): leaving the app in the middle of a turn changes nothing for the turn — the « working » notice (the foreground
 * service that keeps the process alive) stays up, the Ubuntu is never frozen while it runs, and the result arrives as a
 * notification once it ends. Only after the turn, 2 minutes away, does the Ubuntu pause; the next turn thaws it first.
 */
class LeaveAppMidTurn020Test {
    private var t = 0L
    private var running = false
    private val log = mutableListOf<String>()
    private val engine = ProotFreezeEngine({ t }, { FreezeConditions(turnRunning = running) }, object : FreezeSender {
        override fun freeze(): Boolean { log += "STOP"; return true }
        override fun thaw() { log += "CONT" }
    })
    private val machine = BackgroundRunMachine(permissionMissing = { false }, alreadyAsked = { true })
    private val run = RunInfo("p", "c1", "Mon appli")

    @Test fun leavingMidTurnKeepsTheTurnAlive() {
        machine.onScreen(true, "c1")
        running = true; engine.onTurnStarted()
        assertEquals(listOf<RunCommand>(RunCommand.ShowWorking(run, 0)), machine.onTurnStarted(run, 0))
        // Guest leaves the app.
        assertTrue("nothing hides the working notice", machine.onScreen(false, null).isEmpty())
        engine.onVisible(false)
        for (minute in 1..30) { t = minute * 60_000L; assertFalse("no freeze at $minute min while the turn runs", engine.tick()) }
        assertEquals(run, machine.running)
        assertTrue(log.isEmpty())
        // The turn ends while Guest is away: the result comes as a notification.
        running = false
        assertEquals(listOf(RunCommand.HideWorking, RunCommand.ShowResult(run, failed = false)), machine.onTurnEnded(true))
        // Away for more than 2 minutes and no turn any more: the Ubuntu pauses; the next turn thaws it before anything starts.
        t += 1_000L; assertTrue(engine.tick())
        running = true; engine.onTurnStarted()
        assertEquals(listOf("STOP", "CONT"), log)
    }

    @Test fun theAppWiresBothHalves() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/BackgroundRuns.kt").readText()
        assertTrue(src.contains("turnRunning = runningSession != null"))
        assertTrue("going away reaches the freezer and the machine", src.contains("ProotFreezer.onVisible(visible)") && src.contains("machine.onScreen(visible, chatId)"))
        assertTrue("a turn thaws before it starts", src.contains("ProotFreezer.engine.onTurnStarted()"))
    }
}
