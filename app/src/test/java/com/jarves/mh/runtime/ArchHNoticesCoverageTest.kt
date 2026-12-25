package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H G3/G4 (item 26): every Linux bundle the real installer knows (read from RuntimeInstaller itself, not from its
 * source) and every shipped third-party library has an entry in THIRD_PARTY_NOTICES, talloc included, and the
 * notices carry the written offer for the PRoot/talloc source. The repo-root file and the shipped asset stay identical.
 */
class ArchHNoticesCoverageTest {
    private val assets = listOf(File("src/main/assets/licenses"), File("app/src/main/assets/licenses")).first { it.isDirectory }
    private val shipped = File(assets, "THIRD_PARTY_NOTICES.txt").readText()

    private fun installerBundleLabels(): Set<String> = RuntimeInstaller::class.java.declaredFields
        .filter { it.type.simpleName == "RuntimeBundle" }
        .map { f ->
            f.isAccessible = true
            val bundle = f.get(null)
            bundle.javaClass.getDeclaredMethod("getLabel").also { it.isAccessible = true }.invoke(bundle) as String
        }.toSet()

    @Test fun everyInstallerBundleAndDownloadHasANoticeEntry() {
        val labels = installerBundleLabels()
        assertTrue("the installer exposes its bundles: $labels", labels.containsAll(setOf("Core", "Python", "Android")))
        val missing = labels.filterNot { shipped.contains("Bundle: $it ") }
        assertTrue("bundles without a « Bundle: » notice entry: $missing", missing.isEmpty())
        val gh = RuntimeInstaller::class.java.getDeclaredField("GITHUB_CLI_VERSION").also { it.isAccessible = true }.get(null) as String
        assertTrue("GitHub CLI $gh is downloaded by the app", shipped.contains("Download: GitHub CLI"))
        assertEquals("the shipped copy is the repo-root file", File(assets, "../../../../../THIRD_PARTY_NOTICES").readText(), shipped)
    }

    @Test fun shippedLibrariesTallocAndTheSourceOfferAreNamed() {
        for (lib in listOf("zstd-jni", "Apache Commons Compress", "Haze", "Backdrop", "Material Icons")) {
            assertTrue("$lib missing", shipped.contains("Library: $lib"))
        }
        assertTrue("zstd-jni BSD notice reproduced", shipped.contains("Copyright (c) 2015-present, Luben Karavelov"))
        assertTrue("talloc has its own entry", Regex("(?m)^talloc — ").containsMatchIn(shipped))
        assertTrue("written offer for the GPL source", shipped.contains("outlaw-<version>-source.zip"))
        assertTrue(File(assets, "talloc-LGPL-3.0-or-later.txt").isFile && File(assets, "proot-GPL-2.0.txt").isFile)
    }
}
