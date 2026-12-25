package com.jarves.mh.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

/** Code critic B1 R3 S5: the engine « Auto » → Libre path never sets Libre before the one-time warning was confirmed. */
class LibreWarningGateTest {
    @Test fun theEngineAutoPickShowsTheWarningFirst_andOnlyJaiComprisSetsLibre() {
        // First pick: the warning, nothing set.
        assertEquals(LibreWarningGate.Step.SHOW_WARNING, LibreWarningGate.onEngineAutoPick(warned = false))
        // « Annuler » (or back): nothing changes.
        assertEquals(LibreWarningGate.Step.NOTHING, LibreWarningGate.onWarningAnswer(ok = false))
        // « J’ai compris »: Libre.
        assertEquals(LibreWarningGate.Step.SET_LIBRE, LibreWarningGate.onWarningAnswer(ok = true))
        // Once confirmed, the next pick sets Libre without the warning.
        assertEquals(LibreWarningGate.Step.SET_LIBRE, LibreWarningGate.onEngineAutoPick(warned = true))
        // Libre keeps the approval hook (the hard-deny list still applies).
        assertEquals(ProjectApprovalMode.DEMANDER, ApprovalChoice.LIBRE.mode)
        assertEquals(true, ApprovalChoice.LIBRE.mode.approvalHook)
    }
}
