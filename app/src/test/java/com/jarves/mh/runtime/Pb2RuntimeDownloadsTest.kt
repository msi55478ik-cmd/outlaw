package com.jarves.mh.runtime

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** PB2-13 (RV-S2 S3) and PB2-4 (AU1) on the real installer / build command. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class Pb2RuntimeDownloadsTest {
    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val dir = File(context.cacheDir, "runtime-downloads")
    @After fun clean() { dir.deleteRecursively() }

    /** An OpenCode / stack-bundle leftover is not a runtime download: « Reprendre » is not offered for it. */
    @Test fun leftoversOfOtherDownloadsDoNotCountAsAPendingRuntimeDownload() {
        dir.mkdirs()
        File(dir, "opencode-1.2.3-linux-arm64.tar.gz.part").writeBytes(ByteArray(4096))
        File(dir, "pocketdev-android-arm64-2026.09.1.tar.zst.part").writeBytes(ByteArray(2048))
        assertEquals(0L, RuntimeInstaller(context).pendingDownloadBytes())
        File(dir, "outlaw-core-arm64-2026.10.1.tar.zst.part").writeBytes(ByteArray(1000))
        assertEquals(1000L, RuntimeInstaller(context).pendingDownloadBytes())
    }

    /** The Gradle init script applied to the person's builds carries Outlaw's name, not the upstream app's. */
    @Test fun androidBuildsUseOutlawsInitScript() {
        val root = File(context.cacheDir, "pb2-proj").apply { mkdirs() }
        val cmd = androidGradleCommand(root, "assembleDebug")
        assertTrue(cmd, cmd.contains("/root/.gradle/init.d/outlaw-android.gradle"))
        assertFalse(cmd, cmd.contains("pocketdev"))
        root.deleteRecursively()
    }
}
