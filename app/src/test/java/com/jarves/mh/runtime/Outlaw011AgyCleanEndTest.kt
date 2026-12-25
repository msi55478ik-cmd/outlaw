package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 A (Guest 2026-10-31, engine « antigravity »): every turn ended on « Connexion perdue ». agy streamed its
 * whole answer, then exited 0 / closed its output without a `result` line, and the bridge treated that as a dropped
 * connection (its last words « …: EOF » read as the network). A clean exit after the answer is a normal end.
 * Reached by reflection so this fails red (not uncompilable) before the fix.
 */
class Outlaw011AgyCleanEndTest {
    private fun endedNormally(exit: Int, userStop: Boolean, answered: Boolean, toolOpen: Boolean): Boolean {
        val m = Class.forName("com.jarves.mh.runtime.AntigravityRuntimeBridgeKt").declaredMethods.first { it.name == "agyEndedNormally" }
        m.isAccessible = true
        return m.invoke(null, exit, userStop, answered, toolOpen) as Boolean
    }

    @Test fun anAnswerThenExitZero_isANormalEnd_neverAConnectionLost() {
        assertEquals("text streamed, then exit 0", true, endedNormally(0, userStop = false, answered = true, toolOpen = false))
    }

    @Test fun realDropsStayDrops() {
        assertEquals("no answer at all", false, endedNormally(0, userStop = false, answered = false, toolOpen = false))
        assertEquals("a crash after text", false, endedNormally(1, userStop = false, answered = true, toolOpen = false))
        assertEquals("killed by a signal", false, endedNormally(137, userStop = false, answered = true, toolOpen = false))
        assertEquals("a step still running", false, endedNormally(0, userStop = false, answered = true, toolOpen = true))
        assertEquals("the person stopped it", false, endedNormally(0, userStop = true, answered = true, toolOpen = false))
    }

    @Test fun theBridgeEndsTheTurnThroughThatRule() {
        val src = listOf(File("src/main/java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"), File("app/src/main/java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"))
            .first { it.exists() }.readText()
        assertTrue(src.contains("agyEndedNormally(exit, userStopRequested, assistantTextSeen, activeToolName != null)"))
    }
}
