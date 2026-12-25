package com.jarves.mh.ui.engines

import com.jarves.mh.runtime.mausbot.MausBotFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * ENGM6-a (DR-ENGM2 SHOULD-1): what the stopped/failed MausBot screen offers. Only the pinned integrity failure leads to
 * « Réinstaller » / « Désinstaller » (retrying would start the same mismatched files and fail the same way); every
 * transient failure keeps « Réessayer »; no failure at all is « Démarrer ».
 */
class MausBotRecoveryTest {
    @Test
    fun theIntegrityFailureOffersReinstallNotRetry() {
        assertEquals(MausBotRecovery.REINSTALL, mausBotRecovery(MausBotFailure.PATCH_MISMATCH))
    }

    @Test
    fun everyOtherFailureIsTransientAndKeepsRetry() {
        MausBotFailure.entries.filter { it != MausBotFailure.PATCH_MISMATCH }.forEach {
            assertEquals("$it", MausBotRecovery.RETRY, mausBotRecovery(it))
        }
    }

    @Test
    fun noFailureIsStart() {
        assertEquals(MausBotRecovery.START, mausBotRecovery(null))
    }
}
