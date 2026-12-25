package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** 0.4 L6: Linux base selection (new vs existing install), opt-in upgrade carry-over and rollback. */
class LinuxBaseUpgradeTest {
    @get:Rule val temp = TemporaryFolder()

    private val focal = LinuxBase.FOCAL.rootfsVersion
    private val noble = LinuxBase.NOBLE.rootfsVersion

    // --- selection ---------------------------------------------------------------------------

    @Test fun newInstallGetsUbuntu2404() {
        assertEquals(RootfsPlan.FreshInstall(LinuxBase.NOBLE), LinuxBasePlanner.plan(false, false, false, null))
        assertEquals(LinuxBase.NOBLE, LinuxBase.CURRENT)
    }

    @Test fun offlineFlavourStillInstallsItsEmbedded2004() {
        assertEquals(
            RootfsPlan.FreshInstall(LinuxBase.FOCAL),
            LinuxBasePlanner.plan(false, false, false, null, freshBase = LinuxBase.FOCAL),
        )
    }

    @Test fun existing2004InstallIsKeptNotForced() {
        assertEquals(RootfsPlan.Keep(LinuxBase.FOCAL), LinuxBasePlanner.plan(true, true, true, focal))
        assertEquals(RootfsPlan.Keep(LinuxBase.NOBLE), LinuxBasePlanner.plan(true, true, true, "$noble\n"))
    }

    @Test fun brokenOrUnknownRootIsRebuiltOnTheCurrentBase() {
        assertEquals(RootfsPlan.Rebuild(LinuxBase.NOBLE), LinuxBasePlanner.plan(true, false, true, focal))
        assertEquals(RootfsPlan.Rebuild(LinuxBase.NOBLE), LinuxBasePlanner.plan(true, true, false, focal))
        assertEquals(RootfsPlan.Rebuild(LinuxBase.NOBLE), LinuxBasePlanner.plan(true, true, true, "ubuntu-18.04"))
        assertEquals(RootfsPlan.Rebuild(LinuxBase.NOBLE), LinuxBasePlanner.plan(true, true, true, null))
    }

    @Test fun upgradeOfferedOnlyForAWorking2004InstallThatCanDownload() {
        assertTrue(LinuxBasePlanner.upgradeAvailable(installed = true, rootfsMarker = focal))
        assertFalse(LinuxBasePlanner.upgradeAvailable(installed = true, rootfsMarker = noble))
        assertFalse(LinuxBasePlanner.upgradeAvailable(installed = false, rootfsMarker = focal))
        assertFalse(LinuxBasePlanner.upgradeAvailable(installed = true, rootfsMarker = focal, canDownload = false))
        assertFalse(LinuxBasePlanner.upgradeAvailable(installed = true, rootfsMarker = null))
    }

    @Test fun coreToolsAndMaintenanceMarkersArePerBase() {
        assertTrue(LinuxBasePlanner.coreToolsSupported(LinuxBase.FOCAL, "core-bundle-2026.09.5"))
        assertTrue(LinuxBasePlanner.coreToolsSupported(LinuxBase.FOCAL, "core-bundle-2026.09.4"))
        assertFalse(LinuxBasePlanner.coreToolsSupported(LinuxBase.NOBLE, "core-bundle-2026.09.5"))
        assertTrue(LinuxBasePlanner.coreToolsSupported(LinuxBase.NOBLE, "core-bundle-2026.10.1\n"))
        assertFalse(LinuxBasePlanner.coreToolsSupported(null, "core-bundle-2026.10.1"))
        // Our 24.04 bundle ships its maintenance marker: a fresh install must not pay 37 MB of apt indexes.
        assertFalse(LinuxBasePlanner.maintenanceNeeded(LinuxBase.NOBLE, "ubuntu-maintenance-v2"))
        assertTrue(LinuxBasePlanner.maintenanceNeeded(LinuxBase.NOBLE, "ubuntu-maintenance-v1"))
        assertFalse(LinuxBasePlanner.maintenanceNeeded(LinuxBase.FOCAL, "ubuntu-maintenance-v1"))
    }

    @Test fun stacksInTheSystemTreeAreReappliedAndroidAndWebAreNot() {
        assertEquals(listOf("PYTHON", "PHP"), LinuxBasePlanner.stacksToReapply(setOf("WEB", "PHP", "ANDROID", "PYTHON")))
        assertEquals(emptyList<String>(), LinuxBasePlanner.stacksToReapply(setOf("WEB", "ANDROID")))
    }

    @Test fun spaceCheckCoversBothRootsAndTheDownload() {
        val need = LinuxBasePlanner.requiredFreeBytes(73_519_889L, 397_639_680L)
        assertTrue(need > 73_519_889L + 397_639_680L)
        assertTrue(need < 900L * 1024 * 1024)
    }

    // --- carry-over --------------------------------------------------------------------------

    @Test fun carryListKeepsHomeAgentsAndGlobalNpmToolsButNotNpmItself() {
        val old = focalRoot("old")
        val new = nobleRoot("new")
        val paths = RootfsCarryOver.paths(old, new)
        assertTrue("root" in paths)
        assertTrue("opt" in paths)
        assertTrue(".pocket-agy-version" in paths)
        assertTrue("usr/local/lib/nodejs/node-v24.19.0-linux-arm64/lib/node_modules/typescript" in paths)
        assertTrue("usr/local/bin/tsc" in paths)
        assertFalse(paths.any { it.endsWith("node_modules/npm") })
        assertFalse("usr/local/bin/node" in paths)
        assertFalse(".pocket-claude-version" in paths) // not installed in the old root
    }

    @Test fun noGlobalNpmCarryAcrossDifferentNodeBuilds() {
        val old = focalRoot("old")
        val new = nobleRoot("new", node = "node-v26.0.0-linux-arm64")
        val paths = RootfsCarryOver.paths(old, new)
        assertFalse(paths.any { "node_modules" in it })
        assertFalse("usr/local/bin/tsc" in paths)
        assertTrue("root" in paths)
    }

    // --- upgrade swap ------------------------------------------------------------------------

    @Test fun upgradeSwapsBaseAndKeepsLoginAgyAndProjectsTools() {
        val layout = layout()
        RootfsRepair.swap(layout.rootfs, layout.staging, layout.backup, ::valid, RootfsCarryOver::paths) { null }
        assertEquals(noble, marker(layout.rootfs))
        assertEquals("token", File(layout.rootfs, "root/.gemini/oauth_creds.json").readText())
        assertTrue(File(layout.rootfs, "root/.local/bin/agy").isFile)
        assertEquals("1.3.4", File(layout.rootfs, ".pocket-agy-version").readText())
        assertTrue(File(layout.rootfs, "opt/jdk/bin/java").isFile)
        assertTrue(File(layout.rootfs, "usr/local/lib/nodejs/node-v24.19.0-linux-arm64/lib/node_modules/typescript/package.json").isFile)
        assertEquals("new npm", File(layout.rootfs, "usr/local/lib/nodejs/node-v24.19.0-linux-arm64/lib/node_modules/npm/v").readText())
        assertEquals("24.04 git", File(layout.rootfs, "usr/bin/git").readText())
        assertFalse(layout.backup.exists())
        assertFalse(layout.staging.exists())
    }

    @Test fun failedHealthCheckRollsBackToTheUntouched2004Root() {
        val layout = layout()
        var checkedRoot: String? = null
        try {
            RootfsRepair.swap(layout.rootfs, layout.staging, layout.backup, ::valid, RootfsCarryOver::paths) { root ->
                checkedRoot = marker(root)
                "agy --version exited 139"
            }
            fail("expected a health-check failure")
        } catch (expected: RootfsRepair.HealthCheckFailed) {
            assertEquals("agy --version exited 139", expected.message)
        }
        assertEquals(noble, checkedRoot) // the check ran inside the new root, with the home already carried
        assertEquals(focal, marker(layout.rootfs))
        assertEquals("20.04 git", File(layout.rootfs, "usr/bin/git").readText())
        assertEquals("token", File(layout.rootfs, "root/.gemini/oauth_creds.json").readText())
        assertTrue(File(layout.rootfs, "opt/jdk/bin/java").isFile)
        assertEquals("1.3.4", File(layout.rootfs, ".pocket-agy-version").readText())
        assertTrue(File(layout.rootfs, "usr/local/lib/nodejs/node-v24.19.0-linux-arm64/lib/node_modules/typescript/package.json").isFile)
        assertTrue(Files.isSymbolicLink(File(layout.rootfs, "usr/local/bin/tsc").toPath()))
        assertFalse(layout.backup.exists())
        assertFalse(layout.staging.exists())
    }

    @Test fun validationFailureAfterCarryAlsoRollsBack() {
        val layout = layout()
        var calls = 0
        val flaky: (File) -> Boolean = { root -> calls++; calls < 2 && valid(root) } // staging ok, active not
        runCatching {
            RootfsRepair.swap(layout.rootfs, layout.staging, layout.backup, flaky, RootfsCarryOver::paths) { null }
        }.onSuccess { fail("expected a validation failure") }
        assertEquals(focal, marker(layout.rootfs))
        assertEquals("token", File(layout.rootfs, "root/.gemini/oauth_creds.json").readText())
        assertFalse(layout.backup.exists())
    }

    @Test fun processDeathMidCarryFinishesTheCarryOnNextLaunch() {
        val layout = layout()
        // Simulate death after the swap renamed the roots and carried only the home.
        check(layout.rootfs.renameTo(layout.backup))
        check(layout.staging.renameTo(layout.rootfs))
        RootfsRepair.carryOver(layout.backup, layout.rootfs, listOf("root"))
        RootfsRepair.reconcileInterruptedSwap(layout.rootfs, layout.staging, layout.backup, ::valid, RootfsCarryOver::paths)
        assertEquals(noble, marker(layout.rootfs))
        assertEquals("token", File(layout.rootfs, "root/.gemini/oauth_creds.json").readText())
        assertTrue(File(layout.rootfs, "opt/jdk/bin/java").isFile)
        assertEquals("1.3.4", File(layout.rootfs, ".pocket-agy-version").readText())
        assertFalse(layout.backup.exists())
    }

    @Test fun deleteTreeNeverFollowsSymlinksOutOfTheRoot() {
        val outside = temp.newFolder("sdcard")
        File(outside, "photo.jpg").writeText("keep me")
        val root = temp.newFolder("doomed")
        File(root, "root").mkdirs()
        Files.createSymbolicLink(File(root, "root/sd").toPath(), outside.toPath())
        Files.createSymbolicLink(File(root, "abs").toPath(), outside.toPath().toAbsolutePath())
        assertTrue(RootfsRepair.deleteTree(root))
        assertFalse(root.exists())
        assertEquals("keep me", File(outside, "photo.jpg").readText())
    }

    // --- fixtures ----------------------------------------------------------------------------

    private data class Layout(val rootfs: File, val staging: File, val backup: File)

    private fun layout(): Layout {
        val rootfs = focalRoot("ubuntu")
        val staging = nobleRoot("ubuntu.installing")
        return Layout(rootfs, staging, File(temp.root, "ubuntu.repair-backup"))
    }

    private fun focalRoot(name: String): File = File(temp.root, name).apply {
        write(this, ".pocket-rootfs-version", focal)
        write(this, "usr/bin/bash", "bash")
        write(this, "usr/bin/git", "20.04 git")
        write(this, "root/.gemini/oauth_creds.json", "token")
        write(this, "root/.local/bin/agy", "agy")
        write(this, ".pocket-agy-version", "1.3.4")
        write(this, "opt/jdk/bin/java", "java")
        node(this, "node-v24.19.0-linux-arm64", npm = "old npm")
        write(this, "usr/local/lib/nodejs/node-v24.19.0-linux-arm64/lib/node_modules/typescript/package.json", "{}")
        Files.createSymbolicLink(
            File(this, "usr/local/bin/tsc").toPath(),
            File("../lib/nodejs/current/lib/node_modules/typescript/bin/tsc").toPath(),
        )
    }

    private fun nobleRoot(name: String, node: String = "node-v24.19.0-linux-arm64"): File = File(temp.root, name).apply {
        write(this, ".pocket-rootfs-version", noble)
        write(this, "usr/bin/bash", "bash")
        write(this, "usr/bin/git", "24.04 git")
        write(this, "root/.profile", "fresh")
        write(this, "opt/pocketdev/.keep", "")
        node(this, node, npm = "new npm")
    }

    private fun node(root: File, dir: String, npm: String) {
        write(root, "usr/local/lib/nodejs/$dir/bin/node", "node")
        write(root, "usr/local/lib/nodejs/$dir/lib/node_modules/npm/v", npm)
        Files.createSymbolicLink(File(root, "usr/local/lib/nodejs/current").toPath(), File("/usr/local/lib/nodejs/$dir").toPath())
        File(root, "usr/local/bin").mkdirs()
        Files.createSymbolicLink(File(root, "usr/local/bin/node").toPath(), File("/usr/local/lib/nodejs/current/bin/node").toPath())
    }

    private fun write(root: File, relative: String, text: String) {
        File(root, relative).apply { parentFile?.mkdirs() }.writeText(text)
    }

    private fun marker(root: File): String = File(root, ".pocket-rootfs-version").readText().trim()

    private fun valid(root: File): Boolean =
        File(root, "usr/bin/bash").isFile && LinuxBase.fromRootfsMarker(File(root, ".pocket-rootfs-version").readText()) != null
}
