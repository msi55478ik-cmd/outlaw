package com.jarves.mh.ui.engines

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** ENG-M: MausBot is off by default (« expérimental »), and install/open do nothing while it is off. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExperimentalEnginesDefaultTest {
    @Test fun offByDefault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertFalse(MausBotPrefs.enabled(context))
        assertFalse(ExperimentalEnginesUi().enabled)
        MausBotPrefs.setEnabled(context, true)
        assertTrue(MausBotPrefs.enabled(context))
        MausBotPrefs.setEnabled(context, false)
        assertFalse(MausBotPrefs.enabled(context))
    }
}
