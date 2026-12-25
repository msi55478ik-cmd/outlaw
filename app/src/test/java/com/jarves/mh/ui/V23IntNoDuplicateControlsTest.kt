package com.jarves.mh.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v23-int (F1 × F3): F1's Agents page (root decision 10-27) carries the « Auto-amélioration » switch and the DeepSeek
 * Harness / OpenCode interface rows. F3's copy C had moved both onto the engine pages when it removed the hub. After the
 * merge each control lives once: on the Agents page, not again on the Outlaw / DeepSeek / OpenCode engine pages.
 */
class V23IntNoDuplicateControlsTest {
    private fun src(p: String) = listOf(java.io.File("src/main/java/$p"), java.io.File("app/src/main/java/$p")).first { it.isFile }.readText()

    @Test fun selfImproveSwitchIsOnlyOnTheAgentsPage() {
        assertTrue(src("com/jarves/mh/ui/agents/AgentsHubScreen.kt").contains("onSetSelfImprove"))
        assertFalse(src("com/jarves/mh/ui/engines/EnginesScreen.kt").contains("OutlawSelfImproveCard("))
        assertFalse(src("com/jarves/mh/ui/OutlawSelfImproveCard.kt").contains("fun OutlawSelfImproveCard("))
    }

    @Test fun webInterfaceEntryIsOnlyOnTheAgentsPage() {
        assertTrue(src("com/jarves/mh/ui/agents/AgentsHubScreen.kt").contains("ui.onOpenWebUi(EngineId.DEEPSEEK)"))
        assertFalse(src("com/jarves/mh/ui/engines/EnginesScreen.kt").contains("onOpenWebUi"))
    }
}
