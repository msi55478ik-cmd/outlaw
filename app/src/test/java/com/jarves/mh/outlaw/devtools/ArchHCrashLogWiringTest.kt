package com.jarves.mh.outlaw.devtools

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * G16 wiring: the real Application (OutlawApplication.onCreate, which Robolectric runs) installs the crash handler on
 * filesDir/outlaw/crash, and the real one-tap bug report carries the newest crash (classes and frames, no message).
 * New API: red on b71660fc by construction (removed from the redarchh step).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArchHCrashLogWiringTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theApplicationInstallsTheHandlerAndTheBugReportCarriesTheCrashWithoutItsMessage() = runBlocking {
        val h = Thread.getDefaultUncaughtExceptionHandler()
        assertTrue("installed by OutlawApplication: $h", h is CrashLog.Handler)
        h as CrashLog.Handler
        assertEquals(File(context.filesDir, CrashLog.DIR).canonicalPath, h.dir.canonicalPath)

        h.record(Thread.currentThread(), UnsupportedOperationException("PROMPT-IN-CRASH sk-ant-api03-WIRINGSECRET"))
        val report = BugReporter(context, vaultSecrets = { emptyList() }).create(note = null)
        assertTrue(report.text, report.text.contains("## Derniers plantages"))
        assertTrue(report.text, report.text.contains("java.lang.UnsupportedOperationException"))
        assertTrue(report.text, report.text.contains("ArchHCrashLogWiringTest"))
        assertFalse(report.text, report.text.contains("PROMPT-IN-CRASH"))
        assertFalse(report.text, report.text.contains("WIRINGSECRET"))
    }
}
