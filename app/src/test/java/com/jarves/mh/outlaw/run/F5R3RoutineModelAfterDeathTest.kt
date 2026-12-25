package com.jarves.mh.outlaw.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * F5 R3 S-R2-2 (CRITIC_F5_R2): the app dies during an Antigravity routine that set its own model; at the next start the
 * person's own model comes back — unless they picked another one since. Red on cffdb3b7: nothing outlived the process,
 * so the routine's model silently became the person's.
 */
class F5R3RoutineModelAfterDeathTest {
    private class Mem : RoutineModelSwap.Store {
        var pair: Pair<String, String>? = null
        override fun save(saved: String, applied: String) { pair = saved to applied }
        override fun load(): Pair<String, String>? = pair
        override fun clear() { pair = null }
    }

    @Test fun aProcessDeathMidRoutineGivesThePersonTheirModelBack() {
        val disk = Mem()
        var model = "gemini-3-pro"
        RoutineModelSwap({ model }, { model = it }, disk).begin("gemini-3-flash")
        assertEquals("gemini-3-flash", model)
        // The process dies here: no end(). A new process starts with the routine's model still set.
        RoutineModelSwap({ model }, { model = it }, disk).restoreAfterRestart()
        assertEquals("gemini-3-pro", model)
        assertNull("done once", disk.pair)
    }

    @Test fun aModelThePersonPickedSinceIsKept() {
        val disk = Mem()
        var model = "gemini-3-pro"
        RoutineModelSwap({ model }, { model = it }, disk).begin("gemini-3-flash")
        model = "gemini-3-flash-lite"
        RoutineModelSwap({ model }, { model = it }, disk).restoreAfterRestart()
        assertEquals("gemini-3-flash-lite", model)
        assertNull(disk.pair)
    }

    @Test fun aNormalEndLeavesNothingBehind() {
        val disk = Mem()
        var model = "gemini-3-pro"
        val swap = RoutineModelSwap({ model }, { model = it }, disk)
        swap.begin("gemini-3-flash")
        swap.end()
        assertEquals("gemini-3-pro", model)
        assertNull(disk.pair)
    }
}
