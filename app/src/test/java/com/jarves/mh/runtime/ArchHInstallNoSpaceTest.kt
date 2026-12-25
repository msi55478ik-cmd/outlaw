package com.jarves.mh.runtime

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowStatFs

/**
 * G9: the real installer's storage check (the one the core install and every stack overlay run first) refuses a
 * bundle that does not fit, before anything is written, with a message in the user's language; a bundle that fits
 * passes; a partial download already on disk counts as written. Free space comes from StatFs (Robolectric's shadow).
 * New API: red on b71660fc by construction (removed from the redarchh step).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class ArchHInstallNoSpaceTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val mb = 1024L * 1024

    private fun freeSpace(bytes: Long) {
        ShadowStatFs.reset()
        val blocks = (bytes / 4096).toInt()
        ShadowStatFs.registerStats(context.filesDir, blocks + 1_000_000, blocks, blocks)
    }

    @Test
    fun aFullPhoneIsRefusedBeforeAnyByteIsWritten() {
        freeSpace(300 * mb)
        val installer = RuntimeInstaller(context)
        val error = assertThrows(InstallNoSpace::class.java) {
            installer.requireSpaceForBundle("core-test.tar.zst", 200 * mb, 400 * mb)
        }
        assertEquals(200 * mb + 400 * mb + DiskSpace.MARGIN_BYTES, error.neededBytes)
        assertTrue(error.freeBytes < error.neededBytes)
        assertTrue("French message: ${error.message}", error.message!!.startsWith("Pas assez de stockage libre"))
        assertTrue(error.message!!.contains("750 Mo"))
        assertFalse("nothing downloaded", File(context.cacheDir, "runtime-downloads/core-test.tar.zst").exists())
    }

    @Test
    fun aBundleThatFitsPasses() {
        freeSpace(2_000 * mb)
        RuntimeInstaller(context).requireSpaceForBundle("core-test.tar.zst", 200 * mb, 400 * mb)
    }

    @Test
    fun aPartialDownloadOnDiskCountsAsWritten() {
        freeSpace(500 * mb)
        val installer = RuntimeInstaller(context)
        val downloads = installer.javaClass.getDeclaredField("downloads").apply { isAccessible = true }.get(installer) as File
        downloads.mkdirs()
        java.io.RandomAccessFile(File(downloads, "stack-test.tar.zst.part"), "rw").use { it.setLength(150 * mb) }
        // 300 MB download, 150 MB already there: 150 + 150 margin = 300 MB needed, 500 free.
        installer.requireSpaceForBundle("stack-test.tar.zst", 300 * mb, 0)
        File(downloads, "stack-test.tar.zst.part").delete()
    }
}
