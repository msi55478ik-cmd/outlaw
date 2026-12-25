package com.jarves.mh.mission

import org.junit.Assert.assertEquals
import org.junit.Test

class MissionProgressTest {
    @Test fun notificationLineMatchesTheSpec() {
        assertEquals("Étape 3 sur 5 · 1 min 12 s", MissionProgress.line(3, 5, 72_000))
        assertEquals("Étape 1 · 48 s", MissionProgress.line(1, null, 48_400))
        assertEquals("Étape 2 · 1 h 02 min", MissionProgress.line(2, null, 3_720_000))
        // A plan smaller than the step reached is not shown as « 6 sur 5 ».
        assertEquals("Étape 6 · 0 s", MissionProgress.line(6, 5, -10))
    }

    @Test fun englishTemplates() {
        val en = MissionProgress.Templates(stepOf = "Step %1\$d of %2\$d", step = "Step %1\$d")
        assertEquals("Step 3 of 5 · 1 min 12 s", MissionProgress.line(3, 5, 72_000, en))
    }

    @Test fun bridgeElapsedSuffixIsDropped() {
        assertEquals("Lance les tests…", MissionProgress.stripElapsed("Lance les tests… · 1:12"))
        assertEquals("Lit build.gradle", MissionProgress.stripElapsed("Lit build.gradle · 1 min 12 s"))
        assertEquals("Écrit", MissionProgress.stripElapsed("Écrit"))
    }
}
