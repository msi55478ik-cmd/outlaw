package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.3: the live work notification carries a progress bar (OpenMausBot notch, AGENT_SCREENS_023 #23), with its Stop. */
class LiveWorkProgress023Test {
    @Test fun aCountedTurnShowsStepOfTotalElseAMovingBar() {
        assertEquals(Triple(5, 3, false), LiveWorkNotice.progress(3, 5))
        assertEquals(Triple(0, 0, true), LiveWorkNotice.progress(null, null))
        assertEquals(Triple(0, 0, true), LiveWorkNotice.progress(7, 5))
    }

    @Test fun theServiceSetsTheBarOnTheAgentsNotification() {
        val f = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val src = File(f, "com/jarves/mh/runtime/RuntimeExecutionService.kt").readText()
        assertTrue(src.contains("LiveWorkNotice.progress(live?.step, live?.stepCount)") && src.contains("builder.setProgress(max, at, moving)"))
    }
}
