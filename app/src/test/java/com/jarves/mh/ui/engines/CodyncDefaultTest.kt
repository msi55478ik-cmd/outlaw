package com.jarves.mh.ui.engines

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.runtime.codync.CodyncLaunch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ENG-C: Codync is off by default (« expérimental »), hidden unless the app passes it, and nothing installs or opens while off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CodyncDefaultTest {
    @Test fun offByDefault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(CodyncPrefs.enabled(context))
        assertFalse(CodyncUi().enabled)
        assertNull(ExperimentalEnginesUi().codync)
        CodyncPrefs.setEnabled(context, true)
        assertTrue(CodyncPrefs.enabled(context))
        CodyncPrefs.setEnabled(context, false)
        assertFalse(CodyncPrefs.enabled(context))
        // Separate switch: turning Codync on never turns MausBot on.
        CodyncPrefs.setEnabled(context, true)
        assertFalse(MausBotPrefs.enabled(context))
    }

    @Test fun gates() {
        assertFalse(CodyncGates.canInstall(false))
        assertTrue(CodyncGates.canInstall(true))
        assertNull(CodyncGates.launchLine(enabled = false, installed = true))
        assertNull(CodyncGates.launchLine(enabled = true, installed = false))
        assertEquals(CodyncLaunch.command(), CodyncGates.launchLine(enabled = true, installed = true))
    }
}
